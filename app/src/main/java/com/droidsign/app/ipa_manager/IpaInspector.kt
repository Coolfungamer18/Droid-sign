package com.droidsign.app.ipa_manager

import android.content.Context
import android.net.Uri
import com.droidsign.app.database.IpaRecord
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.util.UUID
import java.util.zip.ZipInputStream

class IpaInspector(private val context: Context) {

    suspend fun importAndInspect(uri: Uri): Result<IpaRecord> = withContext(Dispatchers.IO) {
        val importsDir = File(context.filesDir, "imported_ipas").apply { mkdirs() }
        val targetFile = File(importsDir, "${UUID.randomUUID()}.ipa")
        try {
            val input = context.contentResolver.openInputStream(uri)
                ?: return@withContext Result.failure(IllegalStateException("Unable to open selected file."))
            input.use { i -> FileOutputStream(targetFile).use { o -> i.copyTo(o) } }

            val result = inspect(targetFile)
            if (result.isFailure) targetFile.delete()
            result
        } catch (e: Exception) {
            targetFile.delete()
            Result.failure(e)
        }
    }

    private fun readLimited(stream: InputStream, limit: Int): ByteArray {
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(8192)
        var total = 0
        while (true) {
            val n = stream.read(buffer)
            if (n < 0) break
            total += n
            if (total > limit) throw IllegalArgumentException("Info.plist is unreasonably large.")
            out.write(buffer, 0, n)
        }
        return out.toByteArray()
    }

    private fun inspect(file: File): Result<IpaRecord> {
        if (file.length() < 32L) {
            return Result.failure(IllegalArgumentException("File is empty or too small to be an IPA."))
        }
        file.inputStream().use { s ->
            val magic = ByteArray(2)
            if (s.read(magic) != 2 || magic[0] != 'P'.code.toByte() || magic[1] != 'K'.code.toByte()) {
                return Result.failure(IllegalArgumentException("Not a valid IPA (a zip archive was expected)."))
            }
        }

        var bundleFolder: String? = null
        var plistBytes: ByteArray? = null
        val frameworks = mutableListOf<String>()
        var entryCount = 0

        ZipInputStream(file.inputStream().buffered()).use { zip ->
            var entry = zip.nextEntry
            while (entry != null) {
                entryCount++
                if (entryCount > 25000) {
                    return Result.failure(SecurityException("Archive exceeds safe entry limit (possible zip bomb)."))
                }
                val name = entry.name
                if (name.startsWith("/") || name.split("/").any { it == ".." }) {
                    return Result.failure(SecurityException("Rejected archive with unsafe path: $name"))
                }

                if (PlistParser.isTopLevelInfoPlist(name) && plistBytes == null) {
                    bundleFolder = name.split("/")[1].removeSuffix(".app")
                    plistBytes = readLimited(zip, 4_000_000)
                }
                if (name.contains(".framework/")) {
                    val fw = name.substringBefore(".framework/").substringAfterLast("/")
                    if (fw.isNotBlank() && !frameworks.contains(fw)) frameworks.add(fw)
                }
                zip.closeEntry()
                entry = zip.nextEntry
            }
        }

        val bytes = plistBytes
        val folder = bundleFolder
        if (bytes == null || folder == null) {
            return Result.failure(IllegalArgumentException("Unsupported IPA: missing Payload/<App>.app/Info.plist."))
        }
        val plist = PlistParser.parse(bytes)
            ?: return Result.failure(IllegalArgumentException("Could not read Info.plist."))

        val bundleId = plist["CFBundleIdentifier"] as? String
        if (bundleId.isNullOrBlank()) {
            return Result.failure(IllegalArgumentException("Info.plist has no CFBundleIdentifier."))
        }
        val appName = (plist["CFBundleDisplayName"] as? String)?.takeIf { it.isNotBlank() }
            ?: (plist["CFBundleName"] as? String)?.takeIf { it.isNotBlank() }
            ?: folder
        val version = (plist["CFBundleShortVersionString"] as? String)?.takeIf { it.isNotBlank() }
            ?: (plist["CFBundleVersion"] as? String)?.takeIf { it.isNotBlank() }
            ?: "Unknown"
        val minIos = (plist["MinimumOSVersion"] as? String)?.takeIf { it.isNotBlank() } ?: "Unknown"
        val caps = plist["UIRequiredDeviceCapabilities"] as? List<*>
        val arch = if (caps != null && caps.contains("arm64")) "arm64 (declared)" else "Not declared"

        return Result.success(
            IpaRecord(
                id = UUID.randomUUID().toString(),
                appName = appName,
                bundleId = bundleId,
                version = version,
                minIosVersion = minIos,
                architectures = arch,
                frameworksSummary = if (frameworks.isEmpty()) "None detected" else frameworks.take(6).joinToString(", "),
                fileSizeBytes = file.length(),
                localPath = file.absolutePath,
                compatibilityStatus = "Structure OK (unsigned)",
                importedAtMs = System.currentTimeMillis()
            )
        )
    }
}
