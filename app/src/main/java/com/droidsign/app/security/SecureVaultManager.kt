package com.droidsign.app.security

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import java.security.KeyPairGenerator
import java.security.KeyStore

class SecureVaultManager(private val context: Context) {

    private val masterKey: MasterKey by lazy {
        MasterKey.Builder(context)
            .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
            .build()
    }

    private val prefs by lazy {
        EncryptedSharedPreferences.create(
            context,
            "droidsign_secure_vault",
            masterKey,
            EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
            EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
        )
    }

    fun saveSessionToken(appleId: String, sessionToken: String, teamName: String) {
        prefs.edit()
            .putString(KEY_APPLE_ID, appleId.trim())
            .putString(KEY_SESSION_TOKEN, sessionToken)
            .putString(KEY_TEAM_NAME, teamName)
            .putLong(KEY_LAST_AUTH_MS, System.currentTimeMillis())
            .apply()
    }

    fun getAppleId(): String? = prefs.getString(KEY_APPLE_ID, null)
    fun getSessionToken(): String? = prefs.getString(KEY_SESSION_TOKEN, null)
    fun getTeamName(): String? = prefs.getString(KEY_TEAM_NAME, "Personal Team (Free)")

    fun ensureSigningKeyPair(alias: String = SIGNING_KEY_ALIAS): Boolean {
        return try {
            val keyStore = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
            if (keyStore.containsAlias(alias)) return true

            val kpg = KeyPairGenerator.getInstance(
                KeyProperties.KEY_ALGORITHM_RSA,
                "AndroidKeyStore"
            )
            val spec = KeyGenParameterSpec.Builder(
                alias,
                KeyProperties.PURPOSE_SIGN or KeyProperties.PURPOSE_VERIFY
            )
                .setKeySize(2048)
                .setDigests(KeyProperties.DIGEST_SHA256)
                .setSignaturePaddings(KeyProperties.SIGNATURE_PADDING_RSA_PKCS1)
                .build()

            kpg.initialize(spec)
            kpg.generateKeyPair()
            true
        } catch (_: Exception) {
            false
        }
    }

    fun eraseAllCredentialsAndKeys() {
        prefs.edit().clear().apply()
        try {
            val keyStore = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
            if (keyStore.containsAlias(SIGNING_KEY_ALIAS)) {
                keyStore.deleteEntry(SIGNING_KEY_ALIAS)
            }
        } catch (_: Exception) {
            // Ignore keystore deletion errors if alias absent
        }
    }

    companion object {
        private const val KEY_APPLE_ID = "apple_id"
        private const val KEY_SESSION_TOKEN = "session_token"
        private const val KEY_TEAM_NAME = "team_name"
        private const val KEY_LAST_AUTH_MS = "last_auth_ms"
        const val SIGNING_KEY_ALIAS = "droidsign_codesign_rsa_2048"
    }
}
