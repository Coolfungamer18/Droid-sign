package com.droidsign.app.authentication

import com.droidsign.app.security.SecureVaultManager
import java.io.IOException
import java.util.Base64

sealed class AuthResult {
    data class Authenticated(val appleId: String, val teamName: String) : AuthResult()
    /** Apple accepted the password and sent a code to the user's trusted devices. */
    data class TwoFactorRequired(val message: String) : AuthResult()
    /** The account needs something this app can't do yet. */
    data class NotAvailable(val reason: String) : AuthResult()
    data class Error(val reason: String) : AuthResult()
}

/**
 * Two-step Apple ID sign-in:
 *   1. beginSignIn(appleId, password)  -> Apple checks the password and shows a code on the
 *                                          user's trusted devices
 *   2. submitVerificationCode(code)    -> Apple checks the code and returns a session
 * The password is kept in memory only between the two steps.
 */
class AppleAuthManager(
    private val vault: SecureVaultManager,
    private val gsa: GsaClient
) {
    private class Pending(
        val appleId: String,
        val password: CharArray,
        val adsid: String,
        val idmsToken: String
    )

    private var pending: Pending? = null

    suspend fun beginSignIn(appleId: String, password: String): AuthResult {
        val id = appleId.trim()
        if (!id.contains("@") || password.isBlank()) {
            return AuthResult.Error("Enter a valid Apple ID email and password.")
        }
        clearPending()
        return try {
            when (val step = gsa.authenticate(id, password)) {
                is GsaStep.Done -> finish(id, step.session)
                is GsaStep.NeedsTrustedDeviceCode -> {
                    gsa.triggerTrustedDeviceCode(step.adsid, step.idmsToken)
                    pending = Pending(id, password.toCharArray(), step.adsid, step.idmsToken)
                    AuthResult.TwoFactorRequired(
                        "Apple sent a 6-digit code to your trusted devices. Enter it below."
                    )
                }
                GsaStep.NeedsSms -> AuthResult.NotAvailable(
                    "This account verifies by SMS, which is not supported yet. " +
                        "Use an Apple ID that has a trusted iPhone or iPad."
                )
            }
        } catch (e: GsaException) {
            AuthResult.Error(e.message ?: "Sign-in failed.")
        } catch (e: IOException) {
            AuthResult.Error("Network problem: ${e.message}")
        } catch (e: Exception) {
            AuthResult.Error("Unexpected problem (${e.javaClass.simpleName}): ${e.message}")
        }
    }

    suspend fun submitVerificationCode(code: String): AuthResult {
        val p = pending ?: return AuthResult.Error("Start by entering your Apple ID and password.")
        val trimmed = code.trim()
        if (trimmed.length != 6 || !trimmed.all { it.isDigit() }) {
            return AuthResult.Error("The verification code must be 6 digits.")
        }
        return try {
            if (!gsa.submitTrustedDeviceCode(trimmed, p.adsid, p.idmsToken)) {
                return AuthResult.Error("Apple did not accept that code. Check it and try again.")
            }
            when (val step = gsa.authenticate(p.appleId, String(p.password))) {
                is GsaStep.Done -> finish(p.appleId, step.session)
                else -> AuthResult.Error("Apple still wants more verification. Start again.")
            }
        } catch (e: GsaException) {
            AuthResult.Error(e.message ?: "Verification failed.")
        } catch (e: IOException) {
            AuthResult.Error("Network problem: ${e.message}")
        } catch (e: Exception) {
            AuthResult.Error("Unexpected problem (${e.javaClass.simpleName}): ${e.message}")
        }
    }

    private fun finish(appleId: String, session: GsaSession): AuthResult {
        val encoder = Base64.getEncoder()
        vault.saveAppleSession(
            appleId = appleId,
            adsid = session.adsid,
            idmsToken = session.idmsToken,
            displayName = session.displayName,
            sessionSecretB64 = session.sessionSecret?.let { encoder.encodeToString(it) },
            cookieB64 = session.cookie?.let { encoder.encodeToString(it) }
        )
        clearPending()
        return AuthResult.Authenticated(appleId, session.displayName ?: "Apple ID verified")
    }

    private fun clearPending() {
        pending?.password?.fill('\u0000')
        pending = null
    }

    /** Called when the user backs out of step 2. */
    fun cancelSignIn() = clearPending()

    fun isSessionActive(): Boolean = !vault.getSessionToken().isNullOrBlank()

    fun signOut() {
        clearPending()
        vault.eraseAllCredentialsAndKeys()
    }
}
