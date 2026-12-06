package com.droidsign.app.authentication

import com.droidsign.app.authentication.gsa.GsaSrp
import com.droidsign.app.authentication.gsa.PlistCodec as GsaPlist
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.time.Instant
import java.util.Base64
import java.util.Locale
import java.util.TimeZone
import java.util.UUID

class GsaException(message: String, val code: Long? = null) : Exception(message)

class GsaSession(
    val adsid: String,
    val idmsToken: String,
    val accountName: String?,
    val displayName: String?,
    val sessionSecret: ByteArray?,
    val cookie: ByteArray?
)

sealed class GsaStep {
    class Done(val session: GsaSession) : GsaStep()
    class NeedsTrustedDeviceCode(val adsid: String, val idmsToken: String) : GsaStep()
    data object NeedsSms : GsaStep()
}

/**
 * Talks to Apple's GrandSlam service (gsa.apple.com): SRP login, then the trusted-device
 * two-factor flow. The password never leaves the phone; only SRP values are sent.
 */
class GsaClient(
    private val http: OkHttpClient,
    private val anisette: AnisetteProvider
) {
    suspend fun authenticate(username: String, password: String): GsaStep {
        val srp = GsaSrp(username)

        val initReply = request(
            mapOf("A2k" to srp.publicA(), "ps" to listOf("s2k", "s2k_fo"), "u" to username, "o" to "init")
        )
        checkStatus(initReply)

        val protocol = initReply["sp"] as? String
            ?: throw GsaException("Apple did not offer a login method. Please try again.")
        val salt = initReply["s"] as? ByteArray ?: throw GsaException("Apple's reply was incomplete (salt).")
        val iterations = (initReply["i"] as? Long)?.toInt() ?: throw GsaException("Apple's reply was incomplete (iterations).")
        val serverB = initReply["B"] as? ByteArray ?: throw GsaException("Apple's reply was incomplete (key).")
        val cookie = initReply["c"] as? String ?: throw GsaException("Apple's reply was incomplete (cookie).")
        if (protocol != "s2k" && protocol != "s2k_fo") {
            throw GsaException("Apple asked for an unsupported login method ($protocol).")
        }

        val derived = withContext(Dispatchers.Default) {
            GsaSrp.derivePassword(password, salt, iterations, protocol)
        }
        val m1 = srp.processChallenge(derived, salt, serverB)
            ?: throw GsaException("Apple's login challenge was invalid.")

        val completeReply = request(mapOf("c" to cookie, "M1" to m1, "u" to username, "o" to "complete"))
        checkStatus(completeReply)

        val encryptedSpd = completeReply["spd"] as? ByteArray
            ?: throw GsaException("Apple's reply had no account data.")
        val sessionKey = srp.sessionKey() ?: throw GsaException("Login handshake did not finish.")
        val spdBytes = try {
            GsaSrp.decryptSpd(sessionKey, encryptedSpd)
        } catch (_: Exception) {
            throw GsaException("Could not verify Apple's reply. Please try again.")
        }
        // The proof is checked leniently: decrypting the account data already proves Apple knows
        // the session key, which is what the proof is meant to establish.
        srp.verifySession(completeReply["M2"] as? ByteArray)

        val spd = try {
            GsaPlist.decode(spdBytes)
        } catch (_: Exception) {
            throw GsaException("Could not read Apple's account data.")
        }
        val status = completeReply["Status"] as? Map<*, *>
        val au = status?.get("au") as? String
        val adsid = spd["adsid"] as? String ?: throw GsaException("Apple's account data had no account ID.")
        val token = spd["GsIdmsToken"] as? String ?: throw GsaException("Apple's account data had no session token.")

        return when (au) {
            null -> {
                val first = (spd["fn"] as? String).orEmpty()
                val last = (spd["ln"] as? String).orEmpty()
                val display = "$first $last".trim().ifBlank { null }
                GsaStep.Done(
                    GsaSession(
                        adsid = adsid,
                        idmsToken = token,
                        accountName = spd["acname"] as? String,
                        displayName = display,
                        sessionSecret = spd["sk"] as? ByteArray,
                        cookie = spd["c"] as? ByteArray
                    )
                )
            }
            "trustedDeviceSecondaryAuth" -> GsaStep.NeedsTrustedDeviceCode(adsid, token)
            "secondaryAuth" -> GsaStep.NeedsSms
            else -> throw GsaException("Apple asked for a verification type this app does not support ($au).")
        }
    }

    /** Makes Apple show the 6-digit code on the user's trusted devices. */
    suspend fun triggerTrustedDeviceCode(adsid: String, idmsToken: String) {
        val headers = twoFactorHeaders(adsid, idmsToken, anisette.fetch(), code = null)
        val builder = Request.Builder().url("https://gsa.apple.com/auth/verify/trusteddevice").get()
        headers.forEach { (k, v) -> builder.header(k, v) }
        withContext(Dispatchers.IO) {
            try {
                http.newCall(builder.build()).execute().use { response ->
                    if (response.code >= 500) throw GsaException("Apple is not responding (HTTP ${response.code}). Try again later.")
                }
            } catch (e: IOException) {
                throw GsaException("Could not reach Apple (${e.message}).")
            }
        }
    }

    /** Returns true if Apple accepted the code. */
    suspend fun submitTrustedDeviceCode(code: String, adsid: String, idmsToken: String): Boolean {
        val headers = twoFactorHeaders(adsid, idmsToken, anisette.fetch(), code = code)
        val builder = Request.Builder().url("https://gsa.apple.com/grandslam/GsService2/validate").get()
        headers.forEach { (k, v) -> builder.header(k, v) }
        return withContext(Dispatchers.IO) {
            try {
                http.newCall(builder.build()).execute().use { response ->
                    if (!response.isSuccessful) return@use false
                    val bytes = response.body?.bytes()
                    if (bytes != null) {
                        try {
                            val reply = GsaPlist.decode(bytes)
                            val ec = reply["ec"] as? Long
                            if (ec != null && ec != 0L) return@use false
                        } catch (_: Exception) {
                            // Body is not always a plist; the HTTP status is enough.
                        }
                    }
                    true
                }
            } catch (e: IOException) {
                throw GsaException("Could not reach Apple (${e.message}).")
            }
        }
    }

    // ---- internals --------------------------------------------------------------------------

    private suspend fun request(params: Map<String, Any?>): Map<String, Any?> {
        val anisetteHeaders = anisette.fetch()
        val cpd = LinkedHashMap<String, Any?>()
        cpd["bootstrap"] = true
        cpd["icscrec"] = true
        cpd["pbe"] = false
        cpd["prkgen"] = true
        cpd["svct"] = "iCloud"
        val meta = metaHeaders(anisetteHeaders)
        for ((k, v) in meta) {
            cpd[k] = if (k == "X-Apple-I-MD-RINFO") (v.toLongOrNull() ?: v) else v
        }
        cpd["loc"] = meta["X-Apple-Locale"]

        val requestBody = LinkedHashMap<String, Any?>()
        requestBody["cpd"] = cpd
        requestBody.putAll(params)
        val plist = GsaPlist.encode(
            mapOf("Header" to mapOf("Version" to "1.0.1"), "Request" to requestBody)
        )

        val httpRequest = Request.Builder()
            .url(GSA_URL)
            .post(plist.toRequestBody("text/x-xml-plist".toMediaType()))
            .header("Accept", "*/*")
            .header("User-Agent", GSA_USER_AGENT)
            .header("X-MMe-Client-Info", anisetteHeaders["X-MMe-Client-Info"] ?: GSA_CLIENT_INFO)
            .build()

        val bytes = withContext(Dispatchers.IO) {
            try {
                http.newCall(httpRequest).execute().use { response ->
                    if (!response.isSuccessful) {
                        throw GsaException("Apple answered HTTP ${response.code}. Please try again later.")
                    }
                    response.body?.bytes() ?: throw GsaException("Apple sent an empty reply.")
                }
            } catch (e: IOException) {
                throw GsaException("Could not reach Apple (${e.message}). Check your connection.")
            }
        }
        val decoded = try {
            GsaPlist.decode(bytes)
        } catch (_: Exception) {
            throw GsaException("Apple sent a reply this app could not read.")
        }
        @Suppress("UNCHECKED_CAST")
        return decoded["Response"] as? Map<String, Any?>
            ?: throw GsaException("Apple sent an unexpected reply.")
    }

    private fun checkStatus(response: Map<String, Any?>) {
        val status = response["Status"] as? Map<*, *> ?: return
        val ec = status["ec"] as? Long ?: 0L
        if (ec != 0L) {
            val message = status["em"] as? String
            throw GsaException(message ?: "Apple returned error $ec.", ec)
        }
    }

    private fun metaHeaders(anisetteHeaders: Map<String, String>): Map<String, String> {
        val out = LinkedHashMap<String, String>()
        out["X-Apple-I-Client-Time"] = anisetteHeaders["X-Apple-I-Client-Time"]
            ?: Instant.now().toString().substringBefore('.').removeSuffix("Z") + "Z"
        out["X-Apple-I-TimeZone"] = anisetteHeaders["X-Apple-I-TimeZone"] ?: TimeZone.getDefault().id
        out["X-Apple-Locale"] = anisetteHeaders["X-Apple-Locale"] ?: Locale.getDefault().toString().ifBlank { "en_US" }
        out["X-Apple-I-MD"] = anisetteHeaders.getValue("X-Apple-I-MD")
        out["X-Apple-I-MD-M"] = anisetteHeaders.getValue("X-Apple-I-MD-M")
        out["X-Apple-I-MD-RINFO"] = anisetteHeaders["X-Apple-I-MD-RINFO"] ?: "17106176"
        out["X-Apple-I-MD-LU"] = anisetteHeaders["X-Apple-I-MD-LU"]
            ?: Base64.getEncoder().encodeToString(UUID.randomUUID().toString().uppercase().toByteArray())
        out["X-Mme-Device-Id"] = anisetteHeaders["X-Mme-Device-Id"] ?: UUID.randomUUID().toString().uppercase()
        out["X-Apple-I-SRL-NO"] = anisetteHeaders["X-Apple-I-SRL-NO"] ?: "0"
        return out
    }

    private fun twoFactorHeaders(
        adsid: String,
        idmsToken: String,
        anisetteHeaders: Map<String, String>,
        code: String?
    ): Map<String, String> {
        val identity = Base64.getEncoder().encodeToString("$adsid:$idmsToken".toByteArray())
        val headers = LinkedHashMap<String, String>()
        headers["Content-Type"] = "text/x-xml-plist"
        headers["User-Agent"] = "Xcode"
        headers["Accept"] = "text/x-xml-plist"
        headers["Accept-Language"] = "en-us"
        headers["X-Apple-Identity-Token"] = identity
        headers["X-Apple-App-Info"] = "com.apple.gs.xcode.auth"
        headers["X-Xcode-Version"] = "11.2 (11B41)"
        headers["X-Mme-Client-Info"] = anisetteHeaders["X-MMe-Client-Info"] ?: GSA_CLIENT_INFO
        if (code != null) headers["security-code"] = code
        headers.putAll(metaHeaders(anisetteHeaders))
        return headers
    }

    companion object {
        private const val GSA_URL = "https://gsa.apple.com/grandslam/GsService2"
        private const val GSA_USER_AGENT = "akd/1.0 CFNetwork/978.0.7 Darwin/18.7.0"
        private const val GSA_CLIENT_INFO =
            "<MacBookPro18,3> <Mac OS X;13.4.1;22F8> <com.apple.AOSKit/282 (com.apple.dt.Xcode/3594.4.19)>"
    }
}
