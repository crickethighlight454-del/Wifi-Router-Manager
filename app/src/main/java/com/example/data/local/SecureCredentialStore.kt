package com.example.data.local

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Hardware-backed Android Keystore (AES-256-GCM) storage for router credentials
 * — the Android equivalent of Windows DPAPI. No plaintext password is ever stored.
 */
class SecureCredentialStore(context: Context) {

    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private fun getOrCreateKey(): SecretKey {
        val keyStore = KeyStore.getInstance(KEYSTORE_PROVIDER).apply { load(null) }
        val existing = keyStore.getKey(KEY_ALIAS, null) as? SecretKey
        if (existing != null) return existing

        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE_PROVIDER)
        val spec = KeyGenParameterSpec.Builder(
            KEY_ALIAS,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .build()
        generator.init(spec)
        return generator.generateKey()
    }

    private fun encrypt(plainText: String): String {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, getOrCreateKey())
        val iv = cipher.iv
        val encrypted = cipher.doFinal(plainText.toByteArray(Charsets.UTF_8))
        val ivB64 = Base64.encodeToString(iv, Base64.NO_WRAP)
        val dataB64 = Base64.encodeToString(encrypted, Base64.NO_WRAP)
        return "$ivB64:$dataB64"
    }

    private fun decrypt(encoded: String): String? {
        return try {
            val parts = encoded.split(":")
            if (parts.size != 2) return null
            val iv = Base64.decode(parts[0], Base64.NO_WRAP)
            val data = Base64.decode(parts[1], Base64.NO_WRAP)
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, getOrCreateKey(), GCMParameterSpec(128, iv))
            String(cipher.doFinal(data), Charsets.UTF_8)
        } catch (_: Exception) {
            null
        }
    }

    var routerUrl: String
        get() = prefs.getString(KEY_ROUTER_URL, "http://192.168.100.1") ?: "http://192.168.100.1"
        set(value) = prefs.edit().putString(KEY_ROUTER_URL, value.trim()).apply()

    var username: String
        get() = prefs.getString(KEY_USERNAME, "admin") ?: "admin"
        set(value) = prefs.edit().putString(KEY_USERNAME, value.trim()).apply()

    var savePasswordEnabled: Boolean
        get() = prefs.getBoolean(KEY_SAVE_PASSWORD, true)
        set(value) {
            prefs.edit().putBoolean(KEY_SAVE_PASSWORD, value).apply()
            if (!value) clearPassword()
        }

    var autoRefreshEnabled: Boolean
        get() = prefs.getBoolean(KEY_AUTO_REFRESH, true)
        set(value) = prefs.edit().putBoolean(KEY_AUTO_REFRESH, value).apply()

    var autoRefreshSeconds: Int
        get() = prefs.getInt(KEY_REFRESH_SECONDS, 15).coerceIn(5, 120)
        set(value) = prefs.edit().putInt(KEY_REFRESH_SECONDS, value.coerceIn(5, 120)).apply()

    var autoBlockNewDevices: Boolean
        get() = prefs.getBoolean(KEY_AUTO_BLOCK_NEW, false)
        set(value) = prefs.edit().putBoolean(KEY_AUTO_BLOCK_NEW, value).apply()

    var preferWebViewWifi: Boolean
        get() = prefs.getBoolean(KEY_PREFER_WEBVIEW_WIFI, true)
        set(value) = prefs.edit().putBoolean(KEY_PREFER_WEBVIEW_WIFI, value).apply()

    var useRouterJsLogin: Boolean
        get() = prefs.getBoolean(KEY_USE_ROUTER_JS_LOGIN, true)
        set(value) = prefs.edit().putBoolean(KEY_USE_ROUTER_JS_LOGIN, value).apply()

    var selfDeviceMac: String
        get() = prefs.getString(KEY_SELF_MAC, "") ?: ""
        set(value) = prefs.edit().putString(KEY_SELF_MAC, value.uppercase()).apply()

    fun savePassword(password: String) {
        if (!savePasswordEnabled || password.isEmpty()) {
            clearPassword()
            return
        }
        try {
            val cipherText = encrypt(password)
            prefs.edit().putString(KEY_PASSWORD_ENC, cipherText).apply()
        } catch (_: Exception) {
            clearPassword()
        }
    }

    fun getSavedPassword(): String {
        val enc = prefs.getString(KEY_PASSWORD_ENC, null) ?: return ""
        return decrypt(enc).orEmpty()
    }

    fun hasSavedPassword(): Boolean = prefs.contains(KEY_PASSWORD_ENC)

    fun clearPassword() {
        prefs.edit().remove(KEY_PASSWORD_ENC).apply()
    }

    companion object {
        private const val PREFS_NAME = "gs3101_secure_prefs"
        private const val KEYSTORE_PROVIDER = "AndroidKeyStore"
        private const val KEY_ALIAS = "gs3101_router_cred_key"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"

        private const val KEY_ROUTER_URL = "router_url"
        private const val KEY_USERNAME = "username"
        private const val KEY_PASSWORD_ENC = "password_enc"
        private const val KEY_SAVE_PASSWORD = "save_password"
        private const val KEY_AUTO_REFRESH = "auto_refresh"
        private const val KEY_REFRESH_SECONDS = "refresh_seconds"
        private const val KEY_AUTO_BLOCK_NEW = "auto_block_new"
        private const val KEY_PREFER_WEBVIEW_WIFI = "prefer_webview_wifi"
        private const val KEY_USE_ROUTER_JS_LOGIN = "use_router_js_login"
        private const val KEY_SELF_MAC = "self_mac"
    }
}
