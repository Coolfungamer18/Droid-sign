package com.droidsign.app.settings

import android.content.Context

/** Plain (non-secret) settings. The anisette server is kept in the vault and set on the Certs tab. */
class AppSettings(context: Context) {

    private val prefs = context.getSharedPreferences("droidsign_settings", Context.MODE_PRIVATE)

    var certServerUrl: String
        get() = prefs.getString(KEY_CERT_SERVER, "") ?: ""
        set(value) {
            prefs.edit().putString(KEY_CERT_SERVER, value.trim().trimEnd('/')).apply()
        }

    var tapSoundEnabled: Boolean
        get() = prefs.getBoolean(KEY_TAP_SOUND, true)
        set(value) {
            prefs.edit().putBoolean(KEY_TAP_SOUND, value).apply()
        }

    companion object {
        private const val KEY_TAP_SOUND = "tap_sound"
        private const val KEY_CERT_SERVER = "cert_server_url"

        fun isValidUrl(url: String): Boolean {
            val u = url.trim()
            return (u.startsWith("https://") || u.startsWith("http://")) && u.length > 8 && !u.contains(" ")
        }
    }
}
