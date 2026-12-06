package com.droidsign.app.authentication

import android.util.Base64
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.TimeUnit
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Real implementation of Apple's GrandSlam (GSA) sign-in: SRP-6a key exchange,
 * then a trusted-device push notification with a 6-digit code, matching the
 * flow the Apple ID app itself uses and the same flow AltServer/SideStore use
 * for free-tier development signing.
 *
 * This is a reverse-engineered, unofficial protocol. It is NOT part of any
 * public Apple API, and Apple can change it or flag unusual clients at any
 * time. This implementation has been checked for internal correctness (the
 * SRP math is verified locally) but could not be tested against Apple's real
 * servers from this environment, which has no network access. Treat failures
 * here as "needs a field-name or endpoint adjustment", not necessarily "the
 * approach is wrong" — and avoid testing against an Apple ID you can't afford
 * to have temporarily locked while this is debugged.
 */
internal class GsaAuthClient(private val anisetteServerUrl: String) {

    companion object {
        private const val GSA_URL = "https://gsa.apple.com/grandslam/GsService2"
        private const val TRUSTED_DEVICE_URL = "https://gsa.apple.com/auth/verify/trusteddevice"
        private const val VALIDATE_URL = "https://gsa.apple.com/grandslam/GsService2/validate"

        // Identifies this client to Apple the same way the reference implementation does
        // (as a Mac running Xcode's auth kit) — this is the specific client signature known
        // to be accepted by the GSA endpoint for development-certificate sign-in.
        private const val USER_AGENT = "akd/1.0 CFNetwork/978.0.7 Darwin/18.7.0"
        private const val CLIENT_INFO = "<MacBookPro18,3> <Mac OS X;13.4.1;22F8> <com.apple.AOSKit/282 (com.apple.dt.Xcode/3594.4.19)>"
        private const val XCODE_USER_AGENT = "Xcode"
        private const val XCODE_VERSION = "11.2 (11B41)"
        private const val APP_INFO = "com.apple.gs.xcode.auth"
    }

    private val http = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .build()

    data class LoginChallenge(
        val username: String,
        val dsid: String,
        val idmsToken: String
    )

    data class LoginSuccess(val appleId: String, val dsid: String)

    // ---- step 1: username + password -> triggers the push to the trusted device ----
    fun beginSignIn(appleId: String, password: String, deviceUdid: String, localUserId: String): LoginChallenge {
        val anisette = AnisetteClient.fetch(anisetteServerUrl)
        val cpd = buildCpd(anisette, deviceUdid, localUserId)
        val srp = AppleSrp(appleId)

        val initResp = request(
            mapOf(
                "A2k" to unsignedBytes(srp.publicA),
                "ps" to listOf("s2k", "s2k_fo"),
                "u" to appleId,
                "o" to "init"
            ),
            cpd
        )
        val sp = initResp["sp"] as? String
            ?: throw AppleAuthException(statusMessage(initResp) ?: "Apple did not accept this Apple ID.")
        if (sp != "s2k" && sp != "s2k_fo") {
            throw AppleAuthException("Apple asked for an authentication method this app doesn't support yet ($sp).")
        }
        val salt = initResp["s"] as? ByteArray ?: throw AppleAuthException("Apple's response was missing a salt.")
        val iterations = (initResp["i"] as? Long)?.toInt() ?: throw AppleAuthException("Apple's response was missing iteration count.")
        val bBytes = initResp["B"] as? ByteArray ?: throw AppleAuthException("Apple's response was missing B.")
        val challenge = initResp["c"] as? String ?: throw AppleAuthException("Apple's response was missing a challenge id.")

        val processedPassword = encryptPassword(password, salt, iterations, sp)
        val m1 = srp.processChallenge(salt, bBytes, processedPassword)

        val completeResp = request(
            mapOf("c" to challenge, "M1" to m1, "u" to appleId, "o" to "complete"),
            cpd
        )
        val m2 = completeResp["M2"] as? ByteArray
            ?: throw AppleAuthException(statusMessage(completeResp) ?: "Apple rejected the password.")
        if (!srp.verifySession(m2)) {
            throw AppleAuthException("Apple's server proof didn't match. This should not happen with a correct password; treat it as a failed login.")
        }

        val spdBytes = completeResp["spd"] as? ByteArray
            ?: throw AppleAuthException("Signed in, but Apple's response had no account data (spd) to continue with.")
        val spd = decryptSpd(srp.getSessionKey(), spdBytes) as? Map<*, *>
            ?: throw AppleAuthException("Could not read Apple's account data after decrypting it.")

        val dsid = (spd["adsid"] ?: spd["dsid"] ?: spd["DsPrsId"])?.toString()
            ?: throw AppleAuthException("Apple's account data didn't include an account id (adsid). The protocol may have changed.")
        val idmsToken = (spd["GsIdmsToken"] ?: spd["idmsToken"])?.toString()
            ?: throw AppleAuthException("Apple's account data didn't include a session token (GsIdmsToken). The protocol may have changed.")

        triggerTrustedDevice(dsid, idmsToken, cpd)
        return LoginChallenge(appleId, dsid, idmsToken)
    }

    // ---- step 2: the 6-digit code the user received ----
    fun submitCode(challenge: LoginChallenge, code: String, deviceUdid: String, localUserId: String): LoginSuccess {
        val anisette = AnisetteClient.fetch(anisetteServerUrl)
        val cpd = buildCpd(anisette, deviceUdid, localUserId)

        val identityToken = Base64.encodeToString(
            "${challenge.dsid}:${challenge.idmsToken}".toByteArray(Charsets.UTF_8),
            Base64.NO_WRAP
        )
        val headers = baseXcodeHeaders(identityToken, cpd) + mapOf("security-code" to code)

        val req = Request.Builder().url(VALIDATE_URL).get()
        headers.forEach { (k, v) -> req.addHeader(k, v) }
        http.newCall(req.build()).execute().use { resp ->
            if (!resp.isSuccessful) {
                throw AppleAuthException("Apple rejected that code (HTTP ${resp.code}). Double-check the 6 digits and try again.")
            }
        }
        return LoginSuccess(challenge.username, challenge.dsid)
    }

    // ---------------- internals ----------------

    private fun triggerTrustedDevice(dsid: String, idmsToken: String, cpd: Map<String, Any?>) {
        val identityToken = Base64.encodeToString("$dsid:$idmsToken".toByteArray(Charsets.UTF_8), Base64.NO_WRAP)
        val req = Request.Builder().url(TRUSTED_DEVICE_URL).get()
        baseXcodeHeaders(identityToken, cpd).forEach { (k, v) -> req.addHeader(k, v) }
        try {
            http.newCall(req.build()).execute().close()
        } catch (_: Exception) {
            // Best-effort, matching the reference implementation: we don't fail hard here,
            // since Apple's response to this particular call is just an HTML page, not data
            // we need. If the push never arrives the person can still ask to resend.
        }
    }

    private fun baseXcodeHeaders(identityToken: String, cpd: Map<String, Any?>): Map<String, String> {
        val headers = LinkedHashMap<String, String>()
        headers["User-Agent"] = XCODE_USER_AGENT
        headers["Accept"] = "text/x-xml-plist"
        headers["Accept-Language"] = "en-us"
        headers["X-Apple-Identity-Token"] = identityToken
        headers["X-Apple-App-Info"] = APP_INFO
        headers["X-Xcode-Version"] = XCODE_VERSION
        headers["X-MMe-Client-Info"] = CLIENT_INFO
        for ((k, v) in cpd) {
            if (k.startsWith("X-Apple-") || k == "X-Mme-Device-Id") headers[k] = v.toString()
        }
        return headers
    }

    private fun request(params: Map<String, Any?>, cpd: Map<String, Any?>): Map<*, *> {
        val body = mapOf(
            "Header" to mapOf("Version" to "1.0.1"),
            "Request" to (cpd + params)
        )
        val req = Request.Builder()
            .url(GSA_URL)
            .addHeader("Content-Type", "text/x-xml-plist")
            .addHeader("Accept", "*/*")
            .addHeader("User-Agent", USER_AGENT)
            .addHeader("X-MMe-Client-Info", CLIENT_INFO)
            .post(PlistCodec.encodeXml(body).toRequestBody("text/x-xml-plist".toMediaType()))
            .build()

        http.newCall(req).execute().use { resp ->
            val bytes = resp.body?.bytes() ?: throw AppleAuthException("Apple's server sent back an empty response.")
            val decoded = PlistCodec.decode(bytes) as? Map<*, *>
                ?: throw AppleAuthException("Apple's response could not be read as a property list.")
            return decoded["Response"] as? Map<*, *> ?: decoded
        }
    }

    private fun statusMessage(resp: Map<*, *>): String? {
        val status = resp["Status"] as? Map<*, *> ?: return null
        val em = status["em"] as? String
        val ec = status["ec"]
        return if (em != null) "Apple said: $em" else if (ec != null) "Apple returned error code $ec." else null
    }

    private fun buildCpd(anisette: Map<String, String>, deviceUdid: String, localUserId: String): Map<String, Any?> {
        val cpd = LinkedHashMap<String, Any?>()
        cpd["bootstrap"] = true
        cpd["icscrec"] = true
        cpd["pbe"] = false
        cpd["prkgen"] = true
        cpd["svct"] = "iCloud"
        cpd.putAll(generateMetaHeaders())
        cpd.putAll(anisette) // anisette server's values win where they overlap
        // Keep OUR identity stable across the two login steps and across app runs,
        // regardless of what the anisette server itself reports for these two fields.
        cpd["X-Mme-Device-Id"] = deviceUdid.uppercase()
        cpd["X-Apple-I-MD-LU"] = Base64.encodeToString(
            localUserId.uppercase().toByteArray(Charsets.UTF_8), Base64.NO_WRAP
        )
        return cpd
    }

    private fun generateMetaHeaders(): Map<String, String> {
        val now = Date()
        val iso = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US).apply {
            timeZone = TimeZone.getTimeZone("UTC")
        }.format(now)
        val locale = Locale.getDefault().toString().ifBlank { "en_US" }
        return mapOf(
            "X-Apple-I-Client-Time" to iso,
            "X-Apple-I-TimeZone" to TimeZone.getDefault().id,
            "loc" to locale,
            "X-Apple-Locale" to locale
        )
    }

    private fun unsignedBytes(v: java.math.BigInteger): ByteArray {
        val b = v.toByteArray()
        return if (b.size > 1 && b[0] == 0.toByte()) b.copyOfRange(1, b.size) else b
    }

    /** Apple's "s2k"/"s2k_fo" password pre-processing, applied before SRP's own x derivation. */
    private fun encryptPassword(password: String, salt: ByteArray, iterations: Int, protocol: String): ByteArray {
        var p = MessageDigest.getInstance("SHA-256").digest(password.toByteArray(Charsets.UTF_8))
        if (protocol == "s2k_fo") {
            p = p.joinToString("") { String.format("%02x", it) }.toByteArray(Charsets.UTF_8)
        }
        return pbkdf2Sha256(p, salt, iterations, 32)
    }

    private fun pbkdf2Sha256(password: ByteArray, salt: ByteArray, iterations: Int, keyLenBytes: Int): ByteArray {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(password, "HmacSHA256"))
        val hLen = mac.macLength
        val blocks = (keyLenBytes + hLen - 1) / hLen
        val out = ByteArray(blocks * hLen)
        for (i in 1..blocks) {
            val blockIndex = byteArrayOf(
                (i shr 24).toByte(), (i shr 16).toByte(), (i shr 8).toByte(), i.toByte()
            )
            var u = mac.doFinal(salt + blockIndex)
            val t = u.copyOf()
            for (j in 2..iterations) {
                mac.reset()
                u = mac.doFinal(u)
                for (k in t.indices) t[k] = (t[k].toInt() xor u[k].toInt()).toByte()
            }
            System.arraycopy(t, 0, out, (i - 1) * hLen, hLen)
        }
        return out.copyOf(keyLenBytes)
    }

    private fun decryptSpd(sessionKey: ByteArray, encrypted: ByteArray): Any? {
        val key = hmacSha256(sessionKey, "extra data key:")
        val iv = hmacSha256(sessionKey, "extra data iv:").copyOf(16)
        val cipher = Cipher.getInstance("AES/CBC/PKCS5Padding")
        cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), IvParameterSpec(iv))
        val plain = cipher.doFinal(encrypted)
        return PlistCodec.decode(plain)
    }

    private fun hmacSha256(key: ByteArray, message: String): ByteArray {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(key, "HmacSHA256"))
        return mac.doFinal(message.toByteArray(Charsets.UTF_8))
    }
}
