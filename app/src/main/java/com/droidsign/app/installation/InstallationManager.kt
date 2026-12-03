package com.droidsign.app.installation

import com.droidsign.app.certificates.CertificateManager
import com.droidsign.app.database.DroidSignDao
import com.droidsign.app.database.IpaRecord
import com.droidsign.app.database.InstalledAppRecord
import com.droidsign.app.ipa_signer.IpaSignerEngine
import com.droidsign.app.ipa_signer.SigningOutcome
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class InstallProgressState(
    val stage: String = "Idle",
    val fraction: Float = 0f,
    val logMessage: String = "No active installation.",
    val isError: Boolean = false
)

class InstallationManager(
    private val dao: DroidSignDao,
    private val signerEngine: IpaSignerEngine,
    private val certificateManager: CertificateManager
) {
    private val _progress = MutableStateFlow(InstallProgressState())
    val progress: StateFlow<InstallProgressState> = _progress.asStateFlow()

    suspend fun runInstallPipeline(
        ipa: IpaRecord,
        targetUdid: String,
        transport: String
    ) {
        _progress.value = InstallProgressState(
            stage = "Inspecting & Signing",
            fraction = 0.25f,
            logMessage = "Validating ${ipa.appName} (${ipa.bundleId}) for $targetUdid via $transport..."
        )

        when (val signed = signerEngine.prepareSignedPackage(ipa)) {
            is SigningOutcome.Failed -> {
                _progress.value = InstallProgressState(
                    stage = "Signing Failed",
                    fraction = 0f,
                    logMessage = signed.errorMessage,
                    isError = true
                )
                return
            }
            is SigningOutcome.ReadyForInstall -> {
                _progress.value = InstallProgressState(
                    stage = "Device Service Transfer",
                    fraction = 0.65f,
                    logMessage = "${signed.notes} Direct AFC/installation_proxy wire transfer over $transport requires completed usbmuxd/lockdownd protocol session."
                )

                // Track signed record & 7-day Personal Team expiration window in Room
                val now = System.currentTimeMillis()
                dao.upsertInstalledApp(
                    InstalledAppRecord(
                        bundleId = ipa.bundleId,
                        appName = ipa.appName,
                        version = ipa.version,
                        deviceUdid = targetUdid,
                        transportUsed = transport,
                        signedAtMs = now,
                        expiresAtMs = certificateManager.calculatePersonalTeamExpiryMs(now)
                    )
                )

                _progress.value = InstallProgressState(
                    stage = "Staged (Protocol Pending)",
                    fraction = 1.0f,
                    logMessage = "Signed artifact staged at ${signed.signedIpaPath}. Connect completed usbmuxd/installation_proxy client to push to iOS."
                )
            }
        }
    }
}
