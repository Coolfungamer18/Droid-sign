package com.droidsign.app.security

import android.content.Context
import android.content.SharedPreferences
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.util.UUID

class SecureVaultManager(private val context: Context) {

    private fun createPrefs(): SharedPreferences {
        val masterKey = MasterKey.Builder(context)
            .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
            .build()
        return EncryptedSharedPreferences.create(
            context,
            PREFS_NAME,
            masterKey,
            EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
            EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
        )
    }

    // If the Keystore is corrupted the prefs file cannot be decrypted: reset it once
    // instead of crashing the app on launch.
    private val prefs: SharedPreferences? by lazy {
        try {
            createPrefs()
        } catch (_: Exception) {
            try {
                context.deleteSharedPreferences(PREFS_NAME)
                createPrefs()
            } catch (_: Exception) {
                null
            }
        }
    }

    fun saveSessionToken(appleId: String, sessionToken: String, teamName: String) {
        val p = prefs ?: return
        p.edit()
            .putString(KEY_APPLE_ID, appleId.trim())
            .putString(KEY_SESSION_TOKEN, sessionToken)
            .putString(KEY_TEAM_NAME, teamName)
            .putLong(KEY_LAST_AUTH_MS, System.currentTimeMillis())
            .apply()
    }

    fun saveAppleSession(
        appleId: String,
        adsid: String,
        idmsToken: String,
        displayName: String?,
        sessionSecretB64: String?,
        cookieB64: String?
    ) {
        val p = prefs ?: return
        p.edit()
            .putString(KEY_APPLE_ID, appleId.trim())
            .putString(KEY_SESSION_TOKEN, idmsToken)
            .putString(KEY_ADSID, adsid)
            .putString(KEY_TEAM_NAME, displayName ?: "Apple ID verified")
            .putString(KEY_SESSION_SECRET, sessionSecretB64)
            .putString(KEY_COOKIE, cookieB64)
            .putLong(KEY_LAST_AUTH_MS, System.currentTimeMillis())
            .apply()
    }

    fun getAdsid(): String? = prefs?.getString(KEY_ADSID, null)

    fun getAppleId(): String? = prefs?.getString(KEY_APPLE_ID, null)
    fun getSessionToken(): String? = prefs?.getString(KEY_SESSION_TOKEN, null)
    fun getTeamName(): String? = prefs?.getString(KEY_TEAM_NAME, "Personal Team (Free)")

    fun saveDsid(dsid: String) {
        prefs?.edit()?.putString(KEY_DSID, dsid)?.apply()
    }

    fun getDsid(): String? = prefs?.getString(KEY_DSID, null)

    /**
     * A stable per-install device identity, used so Apple sees the same "device"
     * across both steps of sign-in (and across app restarts), which matters for
     * the trusted-device relationship. These are random UUIDs generated once and
     * kept locally; they identify this app install to Apple's GSA service, not
     * to any person.
     */
    fun getOrCreateDeviceUdid(): String {
        val existing = prefs?.getString(KEY_DEVICE_UDID, null)
        if (existing != null) return existing
        val fresh = UUID.randomUUID().toString().uppercase()
        prefs?.edit()?.putString(KEY_DEVICE_UDID, fresh)?.apply()
        return fresh
    }

    fun getOrCreateLocalUserId(): String {
        val existing = prefs?.getString(KEY_LOCAL_USER_ID, null)
        if (existing != null) return existing
        val fresh = UUID.randomUUID().toString().uppercase()
        prefs?.edit()?.putString(KEY_LOCAL_USER_ID, fresh)?.apply()
        return fresh
    }

    fun getAnisetteServer(): String = prefs?.getString(KEY_ANISETTE_SERVER, null) ?: DEFAULT_ANISETTE_SERVER

    fun saveAnisetteServer(url: String) {
        prefs?.edit()?.putString(KEY_ANISETTE_SERVER, url)?.apply()
    }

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
        prefs?.edit()?.clear()?.apply()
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
        private const val PREFS_NAME = "droidsign_secure_vault"
        private const val KEY_APPLE_ID = "apple_id"
        private const val KEY_SESSION_TOKEN = "session_token"
        private const val KEY_TEAM_NAME = "team_name"
        private const val KEY_LAST_AUTH_MS = "last_auth_ms"
        private const val KEY_ADSID = "adsid"
        private const val KEY_SESSION_SECRET = "session_secret"
        private const val KEY_COOKIE = "session_cookie"
        private const val KEY_DSID = "apple_dsid"
        private const val KEY_DEVICE_UDID = "device_udid"
        private const val KEY_LOCAL_USER_ID = "local_user_id"
        private const val KEY_ANISETTE_SERVER = "anisette_server"
        const val DEFAULT_ANISETTE_SERVER = "https://ani.sidestore.io"
        const val SIGNING_KEY_ALIAS = "droidsign_codesign_rsa_2048"
    }
}
