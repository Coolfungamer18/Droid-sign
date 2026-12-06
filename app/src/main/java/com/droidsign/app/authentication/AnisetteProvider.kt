package com.droidsign.app.authentication

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.IOException

/**
 * Apple's login servers expect "anisette" headers that identify a device. Android cannot
 * generate them, so they are fetched from an anisette server (default: SideStore's public
 * one). The server only ever sees this request; it never receives your Apple ID or password.
 */
class AnisetteProvider(
    private val http: OkHttpClient,
    private val baseUrl: () -> String
) {
    suspend fun fetch(): Map<String, String> = withContext(Dispatchers.IO) {
        val url = baseUrl().trim().trimEnd('/')
        if (!(url.startsWith("https://") || url.startsWith("http://"))) {
            throw GsaException("The anisette server address must start with https://. Check Settings.")
        }
        val request = Request.Builder().url(url).header("Accept", "application/json").build()
        try {
            http.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    throw GsaException("The anisette server answered HTTP ${response.code}. Try another server in Settings.")
                }
                val text = response.body?.string().orEmpty()
                val json = try {
                    JSONObject(text)
                } catch (_: Exception) {
                    throw GsaException("The anisette server sent an unexpected reply. Try another server in Settings.")
                }
                val out = LinkedHashMap<String, String>()
                for (key in json.keys()) out[key] = json.optString(key)
                if (!out.containsKey("X-Apple-I-MD") || !out.containsKey("X-Apple-I-MD-M")) {
                    throw GsaException("The anisette server reply is incomplete. Try another server in Settings.")
                }
                out
            }
        } catch (e: IOException) {
            throw GsaException("Could not reach the anisette server (${e.message}). Check your connection or pick another server in Settings.")
        }
    }
}
