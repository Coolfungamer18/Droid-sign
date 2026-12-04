package com.droidsign.app.ipa_signer

import android.content.Context
import com.droidsign.app.database.IpaRecord
import com.droidsign.app.ipa_manager.PlistParser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.util.zip.ZipFile

sealed class SigningOutcome {
    data class ReadyForInstall(val signedIpaPath: String, val binaryType: String, val notes: String) : SigningOutcome()
    data class Failed(val errorMessage: String) : SigningOutcome()
}

class IpaSignerEngine(private val context: Context) {

    init {
        try {
            System.loadLibrary("droidsign_native")
        } catch (_: UnsatisfiedLinkError) {
            // Native library missing (e.g. unit tests); inspection falls back below.
        }
    }

    private external fun nativeInspectMachO(filePath: String): String

    fun inspectBinaryHeader(filePath: String): String {
        return try {
            nativeInspectMachO(filePath)
        } catch (_: UnsatisfiedLinkError) {
            "NDK library unavailable"
        }
    }

    /** Reads the first bytes of the app's main executable and reports the Mach-O type. */
    private fun inspectMainExecutable(ipa: File): String {
        return try {
            ZipFile(ipa).use { zip ->
                val plistEntry = zip.entries().asSequence()
                    .firstOrNull { PlistParser.isTopLevelInfoPlist(it.name) }
                    ?: return "Info.plist not found"
                if (plistEntry.size > 4_000_000L) return "Info.plist too large"
                val plist = zip.getInputStream(plistEntry).use { it.readBytes() }
                val exe = PlistParser.parse(plist)?.get("CFBundleExecutable") as? String
                    ?: return "CFBundleExecutable missing"
                val appDir = plistEntry.name.substringBeforeLast("/")
                val exeEntry = zip.getEntry("$appDir/$exe") ?: return "Main executable not found"

                val tmp = File.createTempFile("macho", ".bin", context.cacheDir)
                try {
                    zip.getInputStream(exeEntry).use { input ->
                        val head = ByteArray(4096)
                        val n = input.read(head)
                        if (n <= 0) return "Main executable is empty"
                        tmp.outputStream().use { it.write(head, 0, n) }
                    }
                    inspectBinaryHeader(tmp.absolutePath)
                } finally {
                    tmp.delete()
                }
            }
        } catch (e: Exception) {
            "Inspection failed: ${e.message}"
        }
    }

    /**
     * Stages a copy of the IPA that the user can save. This does NOT sign it:
     * real signing needs an Apple certificate and provisioning profile plus
     * CodeDirectory/CMS generation, none of which exist in this build yet.
     */
    suspend fun prepareSignedPackage(ipa: IpaRecord): SigningOutcome = withContext(Dispatchers.IO) {
        val sourceFile = File(ipa.localPath)
        if (!sourceFile.exists()) {
            return@withContext SigningOutcome.Failed("Source IPA missing on disk. Re-import it.")
        }

        val safeName = ipa.appName.replace(Regex("[^A-Za-z0-9._-]"), "_").ifBlank { "app" }
        val outputDir = File(context.filesDir, "staged_ipas").apply { mkdirs() }
        val stagedFile = File(outputDir, "${safeName}_staged.ipa")

        return@withContext try {
            sourceFile.copyTo(stagedFile, overwrite = true)
            SigningOutcome.ReadyForInstall(
                signedIpaPath = stagedFile.absolutePath,
                binaryType = inspectMainExecutable(stagedFile),
                notes = "This is an UNSIGNED copy. Real signing and installing to an iPhone are not implemented yet."
            )
        } catch (e: Exception) {
            SigningOutcome.Failed("Could not stage IPA: ${e.message}")
        }
    }
}
