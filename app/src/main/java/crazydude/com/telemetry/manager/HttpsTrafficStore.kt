package crazydude.com.telemetry.manager

import android.content.Context
import android.content.SharedPreferences
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import android.util.Log
import crazydude.com.telemetry.api.FirebaseAuth
import crazydude.com.telemetry.api.HttpsTrafficAccount
import org.json.JSONObject
import java.security.KeyStore
import java.security.MessageDigest
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * The account of the HTTPS traffic source and its last tokens, in a preferences file of their own
 * which is left out of Android's backup (res/xml/backup_rules.xml), encrypted with a key which
 * never leaves the phone's keystore. What cannot be decrypted counts as not there.
 */
class HttpsTrafficStore(context: Context) : FirebaseAuth.TokenStore {

    private val preferences = context.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    fun loadAccount(): HttpsTrafficAccount {
        val json = read(KEY_ACCOUNT) ?: return HttpsTrafficAccount()
        return HttpsTrafficAccount(
            json.optString("username"), json.optString("password"), json.optString("url"),
            json.optString("apiKey"), json.optString("userAgent")
        )
    }

    /** An account is there but cannot be read: it has to be entered again. */
    fun isUnreadable(): Boolean = preferences.contains(KEY_ACCOUNT) && read(KEY_ACCOUNT) == null

    /** The tokens of another login are forgotten with it. */
    fun saveAccount(account: HttpsTrafficAccount) {
        val sameLogin = fingerprint(account) == fingerprint(loadAccount())
        val editor = preferences.edit().putString(
            KEY_ACCOUNT, encrypt(
                JSONObject()
                    .put("username", account.username).put("password", account.password)
                    .put("url", account.url).put("apiKey", account.apiKey).put("userAgent", account.userAgent)
            )
        )
        if (!sameLogin) editor.remove(KEY_TOKENS)
        editor.apply()
    }

    fun hasTokens(): Boolean = preferences.contains(KEY_TOKENS)

    override fun load(account: HttpsTrafficAccount): FirebaseAuth.Tokens? {
        val json = read(KEY_TOKENS) ?: return null
        // saved by a fetch which was still going on when the login was changed
        if (json.optString("login") != fingerprint(account)) return null
        return FirebaseAuth.Tokens(
            json.optString("idToken"), json.optString("refreshToken"), json.optString("uid"), json.optLong("expiresAt")
        )
    }

    override fun save(account: HttpsTrafficAccount, tokens: FirebaseAuth.Tokens?) {
        if (tokens == null) {
            preferences.edit().remove(KEY_TOKENS).apply()
            return
        }
        val json = JSONObject()
            .put("login", fingerprint(account))
            .put("idToken", tokens.idToken).put("refreshToken", tokens.refreshToken)
            .put("uid", tokens.uid).put("expiresAt", tokens.expiresAtMs)
        try {
            preferences.edit().putString(KEY_TOKENS, encrypt(json)).apply()
        } catch (e: Exception) {
            // without them the next start logs in with the password
            Log.w(TAG, "Cannot keep the tokens: ${e.javaClass.simpleName}")
        }
    }

    fun registerListener(listener: SharedPreferences.OnSharedPreferenceChangeListener) =
        preferences.registerOnSharedPreferenceChangeListener(listener)

    fun unregisterListener(listener: SharedPreferences.OnSharedPreferenceChangeListener) =
        preferences.unregisterOnSharedPreferenceChangeListener(listener)

    private fun read(key: String): JSONObject? {
        val stored = preferences.getString(key, null) ?: return null
        return try {
            decrypt(stored)
        } catch (e: Exception) {
            Log.w(TAG, "Cannot decrypt the stored $key: ${e.javaClass.simpleName}")
            null
        }
    }

    private fun encrypt(json: JSONObject): String {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, key())
        val encrypted = cipher.doFinal(json.toString().toByteArray())
        return Base64.encodeToString(cipher.iv + encrypted, Base64.NO_WRAP)
    }

    private fun decrypt(stored: String): JSONObject {
        val bytes = Base64.decode(stored, Base64.NO_WRAP)
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, bytes, 0, IV_BYTES))
        return JSONObject(cipher.doFinal(bytes, IV_BYTES, bytes.size - IV_BYTES).toString(Charsets.UTF_8))
    }

    companion object {
        const val FILE = "https_traffic"
        const val KEY_ACCOUNT = "account"
        const val KEY_TOKENS = "tokens"
        private const val TAG = "HttpsTraffic"
        private const val ALIAS = "https_traffic"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val IV_BYTES = 12

        /** The settings screen and the fetching thread use the key at the same time. */
        @Synchronized
        private fun key(): SecretKey {
            val keyStore = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
            (keyStore.getKey(ALIAS, null) as? SecretKey)?.let { return it }
            val spec = KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build()
            return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").apply { init(spec) }.generateKey()
        }

        /** Tells one login from another; stored only encrypted, with the tokens. */
        private fun fingerprint(account: HttpsTrafficAccount): String {
            val login = listOf(account.username, account.password, account.apiKey).joinToString("\u0000")
            return Base64.encodeToString(MessageDigest.getInstance("SHA-256").digest(login.toByteArray()), Base64.NO_WRAP)
        }
    }
}
