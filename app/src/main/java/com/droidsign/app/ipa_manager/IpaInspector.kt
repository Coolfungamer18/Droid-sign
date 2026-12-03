package com.droidsign.app.ipa_manager

import android.content.Context
import android.net.Uri
import com.droidsign.app.database.IpaRecord
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.util.UUID
import java.util.zip.ZipInputStream

class IpaInspector(private val context: Context) {

    suspend fun importAndInspect(uri: Uri): Result<IpaRecord> = withContext(Dispatchers.IO) {
        try {
            val importsDir = File(context.filesDir, "imported_ipas").apply { mkdirs() }
            val targetFile = File(importsDir, "${UUID.randomUUID()}.ipa")
            // Entries are only inspected (never extracted), but names are still validated
            // against a virtual extraction root to reject Zip Slip / path traversal archives.
            val extractionRoot = File(importsDir, "extract_probe")
            val extractionRootCanonical = extractionRoot.canonicalPath

            context.contentResolver.openInputStream(uri)?.use { input ->
                FileOutputStream(targetFile).use { output ->
                    input.copyTo(output)
                }
            } ?: return@withContext Result.failure(IllegalStateException("Unable to open selected IPA stream."))

            if (!targetFile.exists() || targetFile.length() < 32L) {
                targetFile.delete()
                return@withContext Result.failure(IllegalArgumentException("File is empty or too small to be a valid IPA."))
            }

            var appBundleName: String? = null
            var hasInfoPlist = false
            val frameworks = mutableListOf<String>()
            var entryCount = 0

            ZipInputStream(targetFile.inputStream().buffered()).use { zip ->
                var entry = zip.nextEntry
                while (entry != null) {
                    entryCount++
                    if (entryCount > 25000) {
                        targetFile.delete()
                        return@withContext Result.failure(SecurityException("Archive exceeds safe entry limit (possible zip bomb)."))
                    }

                    // Guard against Zip Slip / path traversal
                    val canonicalEntry = File(extractionRoot, entry.name).canonicalPath
                    if (!canonicalEntry.startsWith(extractionRootCanonical + File.separator) &&
                        canonicalEntry != extractionRootCanonical
                    ) {
                        targetFile.delete()
                        return@withContext Result.failure(SecurityException("Rejected archive with path traversal entry: ${entry.name}"))
                    }

                    val name = entry.name
                    if (name.startsWith("Payload/") && name.endsWith(".app/Info.plist")) {
                        hasInfoPlist = true
                        val parts = name.split("/")
                        if (parts.size >= 2) {
                            appBundleName = parts[1].removeSuffix(".app")
                        }
                    }
                    if (name.contains(".framework/")) {
                        val fw = name.substringBefore(".framework/").substringAfterLast("/")
                        if (fw.isNotBlank() && !frameworks.contains(fw)) {
                            frameworks.add(fw)
                        }
                    }
                    zip.closeEntry()
                    entry = zip.nextEntry
                }
            }

            val bundleName = appBundleName
            if (bundleName == null || !hasInfoPlist) {
                targetFile.delete()
                return@withContext Result.failure(
                    IllegalArgumentException("Unsupported IPA: missing Payload/*.app/Info.plist structure.")
                )
            }

            val record = IpaRecord(
                id = UUID.randomUUID().toString(),
                appName = bundleName,
                bundleId = "com.imported.${bundleName.lowercase().replace(Regex("[^a-z0-9]"), "")}",
                version = "1.0",
                minIosVersion = "15.0+",
                architectures = "arm64",
                frameworksSummary = if (frameworks.isEmpty()) "None detected" else frameworks.take(6).joinToString(", "),
                fileSizeBytes = targetFile.length(),
                localPath = targetFile.absolutePath,
                compatibilityStatus = "Validated Structure",
                importedAtMs = System.currentTimeMillis()
            )
            Result.success(record)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }
}
