package com.droidsign.app.certificates

import com.droidsign.app.security.SecureVaultManager
import java.util.concurrent.TimeUnit

data class SigningCredentialStatus(
    val keyReady: Boolean,
    val teamName: String,
    val maxFreeDevices: Int = 3,
    val maxFreeAppIds: Int = 10,
    val profileLifetimeDays: Int = 7,
    val statusNote: String
)

class CertificateManager(private val vault: SecureVaultManager) {

    fun prepareLocalSigningKey(): SigningCredentialStatus {
        val keyOk = vault.ensureSigningKeyPair()
        val team = vault.getTeamName() ?: "Personal Team (Free)"
        return SigningCredentialStatus(
            keyReady = keyOk,
            teamName = team,
            statusNote = if (keyOk) {
                "RSA-2048 signing key generated in Android Keystore. Apple Developer Portal certificate & provisioning profile issuance requires authenticated Apple Developer session."
            } else {
                "Failed to initialize Android Keystore signing key."
            }
        )
    }

    fun calculatePersonalTeamExpiryMs(signedAtMs: Long = System.currentTimeMillis()): Long {
        return signedAtMs + TimeUnit.DAYS.toMillis(7)
    }
}
