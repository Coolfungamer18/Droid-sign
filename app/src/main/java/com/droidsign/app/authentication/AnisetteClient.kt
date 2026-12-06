package com.droidsign.app.authentication

import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/**
 * Fetches "anisette" data: a rotating one-time-password and machine identifier that
 * Apple's servers require alongside SRP, proving the request comes from a device
 * Apple has provisioned. Android cannot generate this itself (it requires Apple's
 * own provisioning library), so this talks to a community-run "anisette-v3" server
 * instead — the same approach used by AltServer and SideStore.
 *
 * This means the anisette server operator can see your device's provisioning
 * identifiers on every request. It never sees your Apple ID password: that stays
 * on-device and is only ever sent to Apple as an SRP proof, never in the clear.
 */
internal object AnisetteClient {

    /** A short list of community anisette-v3 servers. Any one works; pick any that's up. */
    val KNOWN_SERVERS = listOf(
        "https://ani.sidestore.io",
        "https://ani.sidestore.app",
        "https://ani.npeg.us"
    )

    private val client = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(10, TimeUnit.SECONDS)
        .build()

    /** Returns the raw header map the server gives us (keys like "X-Apple-I-MD", etc). */
    fun fetch(serverUrl: String): Map<String, String> {
        val request = Request.Builder().url(serverUrl.trimEnd('/') + "/").get().build()
        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) {
                throw AppleAuthException("Anisette server returned HTTP ${response.code}. Try a different server.")
            }
            val body = response.body?.string()
                ?: throw AppleAuthException("Anisette server returned an empty response.")
            val json = try {
                JSONObject(body)
            } catch (e: Exception) {
                throw AppleAuthException("Anisette server returned something that wasn't JSON.")
            }
            val out = LinkedHashMap<String, String>()
            val keys = json.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                out[k] = json.get(k).toString()
            }
            return out
        }
    }
}

internal class AppleAuthException(message: String) : Exception(message)
