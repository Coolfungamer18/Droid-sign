package com.droidsign.app.installation

import com.droidsign.app.database.IpaRecord
import com.droidsign.app.ipa_signer.IpaSignerEngine
import com.droidsign.app.ipa_signer.SigningOutcome
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File

data class InstallProgressState(
    val stage: String = "Idle",
    val fraction: Float = 0f,
    val logMessage: String = "No active job.",
    val isError: Boolean = false,
    val stagedPath: String? = null,
    val stagedName: String? = null
)

class InstallationManager(private val signerEngine: IpaSignerEngine) {

    private val _progress = MutableStateFlow(InstallProgressState())
    val progress: StateFlow<InstallProgressState> = _progress.asStateFlow()

    fun reset() {
        _progress.value = InstallProgressState()
    }

    suspend fun stageIpa(ipa: IpaRecord) {
        _progress.value = InstallProgressState(
            stage = "Staging",
            fraction = 0.4f,
            logMessage = "Preparing ${ipa.appName} (${ipa.bundleId})..."
        )

        when (val outcome = signerEngine.prepareSignedPackage(ipa)) {
            is SigningOutcome.Failed -> {
                _progress.value = InstallProgressState(
                    stage = "Failed",
                    logMessage = outcome.errorMessage,
                    isError = true
                )
            }
            is SigningOutcome.ReadyForInstall -> {
                _progress.value = InstallProgressState(
                    stage = "Staged (not signed)",
                    fraction = 1f,
                    logMessage = "${outcome.notes} Main executable: ${outcome.binaryType}.",
                    stagedPath = outcome.signedIpaPath,
                    stagedName = File(outcome.signedIpaPath).name
                )
            }
        }
    }
}
