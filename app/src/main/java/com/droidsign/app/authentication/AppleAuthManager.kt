package com.droidsign.app.authentication

import com.droidsign.app.security.SecureVaultManager

sealed class AuthResult {
    data class Authenticated(val appleId: String, val teamName: String) : AuthResult()
    /** Apple accepted the password and sent a code to the user's trusted device. */
    data class TwoFactorRequired(val message: String) : AuthResult()
    /** The feature is not built yet. Nothing was sent to Apple. */
    data class NotAvailable(val reason: String) : AuthResult()
    data class Error(val reason: String) : AuthResult()
}

/**
 * Two-step Apple ID sign-in:
 *   1. beginSignIn(appleId, password)  -> Apple verifies the password and pushes a code
 *                                          to the user's trusted device
 *   2. submitVerificationCode(code)    -> Apple verifies the code and returns a session
 *
 * The real calls (Apple GrandSlam SRP login, anisette headers, trusted-device code
 * request) are NOT implemented yet, so both steps report NotAvailable instead of
 * pretending to succeed. The UI flow is already wired to this API.
 */
class AppleAuthManager(private val vault: SecureVaultManager) {

    private var pendingAppleId: String? = null

    suspend fun beginSignIn(appleId: String, password: String): AuthResult {
        val id = appleId.trim()
        if (!id.contains("@") || password.isBlank()) {
            return AuthResult.Error("Enter a valid Apple ID email and password.")
        }
        pendingAppleId = null
        return AuthResult.NotAvailable(
            "Apple sign-in is not implemented in this build yet. Nothing was sent to Apple, " +
                "so no code will arrive on your device."
        )
    }

    suspend fun submitVerificationCode(code: String): AuthResult {
        if (pendingAppleId == null) {
            return AuthResult.Error("Start by entering your Apple ID and password.")
        }
        val trimmed = code.trim()
        if (trimmed.length != 6 || !trimmed.all { it.isDigit() }) {
            return AuthResult.Error("The verification code must be 6 digits.")
        }
        return AuthResult.NotAvailable("Apple code verification is not implemented in this build yet.")
    }

    fun isSessionActive(): Boolean = !vault.getSessionToken().isNullOrBlank()

    fun signOut() {
        pendingAppleId = null
        vault.eraseAllCredentialsAndKeys()
    }
}
