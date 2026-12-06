package com.droidsign.app.certificates

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.util.Base64

data class PublicCert(
    val id: String,
    val name: String,
    val team: String,
    val type: String,
    val expiresAt: String?,
    val notes: String,
    val hasProfile: Boolean
)

data class ImportedCert(
    val id: String,
    val name: String,
    val team: String,
    val type: String,
    val expiresAt: String?,
    val hasProfile: Boolean,
    val password: String
)

/** Reads the public certificate list from, and downloads bundles from, a DroidSign certificate server. */
class CertServerClient(private val http: OkHttpClient) {

    private fun apiUrl(baseUrl: String, path: String): String {
        val base = baseUrl.trim().trimEnd('/')
        if (!(base.startsWith("https://") || base.startsWith("http://"))) {
            throw IOException("The certificate server address must start with https://")
        }
        return "$base/api/v1$path"
    }

    private fun get(url: String): JSONObject {
        val request = Request.Builder().url(url).header("Accept", "application/json").build()
        http.newCall(request).execute().use { response ->
            val text = response.body?.string().orEmpty()
            if (!response.isSuccessful) {
                val message = try {
                    JSONObject(text).optString("error")
                } catch (_: Exception) {
                    ""
                }
                throw IOException(message.ifBlank { "Server answered HTTP ${response.code}" })
            }
            return try {
                JSONObject(text)
            } catch (_: Exception) {
                throw IOException("The server sent an unexpected reply")
            }
        }
    }

    suspend fun list(baseUrl: String): Result<List<PublicCert>> = withContext(Dispatchers.IO) {
        runCatching {
            val json = get(apiUrl(baseUrl, "/certificates"))
            val array = json.optJSONArray("certificates") ?: throw IOException("No certificate list in reply")
            val out = ArrayList<PublicCert>()
            for (i in 0 until array.length()) {
                val o = array.getJSONObject(i)
                out.add(
                    PublicCert(
                        id = o.getString("id"),
                        name = o.optString("name"),
                        team = o.optString("team"),
                        type = o.optString("type"),
                        expiresAt = if (o.isNull("expires_at")) null else o.optString("expires_at"),
                        notes = o.optString("notes"),
                        hasProfile = o.optBoolean("has_profile")
                    )
                )
            }
            out
        }
    }

    suspend fun download(baseUrl: String, id: String, store: ImportedCertStore): Result<ImportedCert> =
        withContext(Dispatchers.IO) {
            runCatching {
                if (!Regex("^[0-9a-f]{32}$").matches(id)) throw IOException("Bad certificate id")
                val json = get(apiUrl(baseUrl, "/certificates/$id/bundle"))
                val p12 = Base64.getMimeDecoder().decode(json.getString("p12_base64"))
                val profile = if (json.isNull("profile_base64")) null
                else Base64.getMimeDecoder().decode(json.getString("profile_base64"))
                store.save(
                    ImportedCert(
                        id = id,
                        name = json.optString("name"),
                        team = json.optString("team"),
                        type = json.optString("type"),
                        expiresAt = if (json.isNull("expires_at")) null else json.optString("expires_at"),
                        hasProfile = profile != null,
                        password = json.optString("password")
                    ),
                    p12,
                    profile
                )
            }
        }
}

/** Certificates downloaded to this phone, kept in app-private storage. */
class ImportedCertStore(filesDir: File) {
    private val root = File(filesDir, "certs")

    fun list(): List<ImportedCert> {
        val dirs = root.listFiles { f -> f.isDirectory } ?: return emptyList()
        return dirs.mapNotNull { dir ->
            try {
                val meta = JSONObject(File(dir, "meta.json").readText())
                ImportedCert(
                    id = meta.getString("id"),
                    name = meta.optString("name"),
                    team = meta.optString("team"),
                    type = meta.optString("type"),
                    expiresAt = if (meta.isNull("expires_at")) null else meta.optString("expires_at"),
                    hasProfile = meta.optBoolean("has_profile"),
                    password = meta.optString("password")
                )
            } catch (_: Exception) {
                null
            }
        }.sortedBy { it.name.lowercase() }
    }

    fun save(cert: ImportedCert, p12: ByteArray, profile: ByteArray?): ImportedCert {
        val dir = File(root, cert.id).apply { mkdirs() }
        File(dir, "cert.p12").writeBytes(p12)
        val profileFile = File(dir, "profile.mobileprovision")
        if (profile != null) profileFile.writeBytes(profile) else profileFile.delete()
        val meta = JSONObject()
            .put("id", cert.id)
            .put("name", cert.name)
            .put("team", cert.team)
            .put("type", cert.type)
            .put("expires_at", cert.expiresAt ?: JSONObject.NULL)
            .put("has_profile", profile != null)
            .put("password", cert.password)
        File(dir, "meta.json").writeText(meta.toString())
        return cert
    }

    fun delete(id: String) {
        if (Regex("^[0-9a-f]{32}$").matches(id)) File(root, id).deleteRecursively()
    }
}
