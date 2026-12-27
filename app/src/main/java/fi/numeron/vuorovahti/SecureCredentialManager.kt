package fi.numeron.vuorovahti

import android.content.Context
import android.content.SharedPreferences
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import org.json.JSONArray
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Tallentaa kirjautumistiedot ja istuntoevästeet laitteistopohjaisella Android Keystore
 * AES-256-GCM -salauksella ilman vanhentuvaa androidx.security:security-crypto -kirjastoa.
 * Välimuistittaa salausavaimen ja palautuu automaattisesti, jos järjestelmä mitätöi avaimen.
 */
object SecureCredentialManager {

    private const val KEYSTORE_PREFS_FILE = "secure_numeron_keystore_v2"
    private const val KEY_ALIAS = "numeron_vuorovahti_aes_gcm_v2"
    private const val ANDROID_KEYSTORE = "AndroidKeyStore"
    private const val TRANSFORMATION = "AES/GCM/NoPadding"
    private const val GCM_TAG_BITS = 128
    private const val GCM_IV_BYTES = 12
    private const val VALUE_PREFIX = "v2:"

    private const val KEY_USERNAME = "secure_username"
    private const val KEY_PASSWORD = "secure_password"

    private val keyLock = Any()
    @Volatile
    private var cachedSecretKey: SecretKey? = null
    @Volatile
    private var cachedEncryptedPrefs: SharedPreferences? = null
    @Volatile
    private var credentialsLoaded: Boolean = false
    @Volatile
    private var cachedUsername: String? = null
    @Volatile
    private var cachedPassword: String? = null

    internal fun getSharedEncryptedPrefs(context: Context): SharedPreferences? = getEncryptedPrefs(context)

    private fun isKeyUsable(key: SecretKey): Boolean {
        return try {
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.ENCRYPT_MODE, key)
            true
        } catch (_: Exception) {
            false
        }
    }

    private fun getOrCreateSecretKey(forceRecreate: Boolean = false): SecretKey? {
        if (!forceRecreate) {
            cachedSecretKey?.let { return it }
        }
        return synchronized(keyLock) {
            if (!forceRecreate) {
                cachedSecretKey?.let { return@synchronized it }
            } else {
                cachedSecretKey = null
            }
            try {
                val ks = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
                if (forceRecreate && ks.containsAlias(KEY_ALIAS)) {
                    ks.deleteEntry(KEY_ALIAS)
                }
                if (ks.containsAlias(KEY_ALIAS)) {
                    val existing = (ks.getEntry(KEY_ALIAS, null) as? KeyStore.SecretKeyEntry)?.secretKey
                    if (existing != null && isKeyUsable(existing)) {
                        cachedSecretKey = existing
                        return@synchronized existing
                    }
                    ks.deleteEntry(KEY_ALIAS)
                }
                val kg = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
                val spec = KeyGenParameterSpec.Builder(
                    KEY_ALIAS,
                    KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
                )
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .setKeySize(256)
                    .build()
                kg.init(spec)
                val created = kg.generateKey()
                if (created != null && isKeyUsable(created)) {
                    cachedSecretKey = created
                    created
                } else {
                    null
                }
            } catch (_: Exception) {
                cachedSecretKey = null
                null
            }
        }
    }

    private fun encryptWithKey(key: SecretKey, plainText: String): String {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, key)
        val iv = cipher.iv
        val encrypted = cipher.doFinal(plainText.toByteArray(Charsets.UTF_8))
        val combined = ByteArray(iv.size + encrypted.size)
        System.arraycopy(iv, 0, combined, 0, iv.size)
        System.arraycopy(encrypted, 0, combined, iv.size, encrypted.size)
        return VALUE_PREFIX + Base64.encodeToString(combined, Base64.NO_WRAP)
    }

    private fun encryptValue(plainText: String, rawPrefsForRecovery: SharedPreferences? = null): String? {
        try {
            val key = getOrCreateSecretKey() ?: return null
            return encryptWithKey(key, plainText)
        } catch (_: Exception) {
            // Yritä ensin noutaa nykyinen avain uudelleen ilman tuhoavaa tyhjennystä (tilapäinen KeyStore-häiriö)
            try {
                synchronized(keyLock) { cachedSecretKey = null }
                val existingKey = getOrCreateSecretKey(forceRecreate = false)
                if (existingKey != null) {
                    return encryptWithKey(existingKey, plainText)
                }
            } catch (_: Exception) {
            }
            // Luo uusi avain ja varmista sen toimivuus ENNEN vanhan tiedoston tyhjennystä; säilytä muistissa olevat tunnukset
            return try {
                val freshKey = getOrCreateSecretKey(forceRecreate = true) ?: return null
                val freshEncrypted = encryptWithKey(freshKey, plainText)
                rawPrefsForRecovery?.let { raw ->
                    val recoveryEditor = raw.edit().clear()
                    cachedUsername?.takeIf { it.isNotEmpty() }?.let { u ->
                        try { recoveryEditor.putString(KEY_USERNAME, encryptWithKey(freshKey, u)) } catch (_: Exception) {}
                    }
                    cachedPassword?.takeIf { it.isNotEmpty() }?.let { p ->
                        try { recoveryEditor.putString(KEY_PASSWORD, encryptWithKey(freshKey, p)) } catch (_: Exception) {}
                    }
                    recoveryEditor.apply()
                }
                freshEncrypted
            } catch (_: Exception) {
                null
            }
        }
    }

    private fun decryptValue(encoded: String?): String? {
        if (encoded.isNullOrEmpty() || !encoded.startsWith(VALUE_PREFIX)) return null
        return try {
            val raw = Base64.decode(encoded.removePrefix(VALUE_PREFIX), Base64.NO_WRAP)
            if (raw.size <= GCM_IV_BYTES) return null
            val iv = raw.copyOfRange(0, GCM_IV_BYTES)
            val cipherBytes = raw.copyOfRange(GCM_IV_BYTES, raw.size)
            val key = getOrCreateSecretKey() ?: return null
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(GCM_TAG_BITS, iv))
            String(cipher.doFinal(cipherBytes), Charsets.UTF_8)
        } catch (_: Exception) {
            null
        }
    }

    private fun getEncryptedPrefs(context: Context): SharedPreferences? {
        cachedEncryptedPrefs?.let { return it }
        return synchronized(this) {
            cachedEncryptedPrefs?.let { return@synchronized it }
            val appCtx = context.applicationContext
            val rawPrefs = appCtx.getSharedPreferences(KEYSTORE_PREFS_FILE, Context.MODE_PRIVATE)
            val key = getOrCreateSecretKey()
            if (key == null) {
                getOrCreateSecretKey(forceRecreate = true) ?: return@synchronized null
                rawPrefs.edit().clear().apply()
            }
            KeystoreEncryptedPrefs(rawPrefs).also { cachedEncryptedPrefs = it }
        }
    }

    private fun ensureCredentialsLoaded(context: Context) {
        if (credentialsLoaded) return
        synchronized(this) {
            if (credentialsLoaded) return
            val enc = getEncryptedPrefs(context)
            cachedUsername = enc?.getString(KEY_USERNAME, null)?.takeIf { it.isNotEmpty() }
            cachedPassword = enc?.getString(KEY_PASSWORD, null)?.takeIf { it.isNotEmpty() }
            credentialsLoaded = true
        }
    }

    fun saveCredentials(context: Context, username: String, password: String) {
        synchronized(this) {
            cachedUsername = username.takeIf { it.isNotEmpty() }
            cachedPassword = password.takeIf { it.isNotEmpty() }
            credentialsLoaded = true
            getEncryptedPrefs(context)?.edit()?.apply {
                if (username.isEmpty()) remove(KEY_USERNAME) else putString(KEY_USERNAME, username)
                if (password.isEmpty()) remove(KEY_PASSWORD) else putString(KEY_PASSWORD, password)
                apply()
            }
        }
    }

    fun getUsername(context: Context): String? {
        ensureCredentialsLoaded(context)
        return cachedUsername
    }

    fun getPassword(context: Context): String? {
        ensureCredentialsLoaded(context)
        return cachedPassword
    }

    fun clearCredentials(context: Context) {
        synchronized(this) {
            cachedUsername = null
            cachedPassword = null
            credentialsLoaded = true
            getEncryptedPrefs(context)?.edit()
                ?.remove(KEY_USERNAME)
                ?.remove(KEY_PASSWORD)
                ?.apply()
            context.numeronPrefs().edit()
                .putBoolean(PrefKeys.DEMO_MODE, true)
                .apply()
        }
        SessionCookieStore.clear(context)
    }

    private class KeystoreEncryptedPrefs(
        private val delegate: SharedPreferences
    ) : SharedPreferences {

        override fun getAll(): MutableMap<String, *> {
            val out = LinkedHashMap<String, Any?>()
            for ((k, v) in delegate.all) {
                if (v is String) {
                    val dec = decryptValue(v)
                    if (dec != null) out[k] = dec
                }
            }
            return out
        }

        override fun getString(key: String?, defValue: String?): String? {
            if (key == null) return defValue
            val raw = delegate.getString(key, null) ?: return defValue
            return decryptValue(raw) ?: defValue
        }

        override fun getStringSet(key: String?, defValues: MutableSet<String>?): MutableSet<String>? {
            val raw = getString(key, null) ?: return defValues
            return try {
                val arr = JSONArray(raw)
                val out = LinkedHashSet<String>(arr.length())
                for (i in 0 until arr.length()) {
                    if (!arr.isNull(i)) out.add(arr.getString(i))
                }
                out
            } catch (_: Exception) {
                defValues
            }
        }
        override fun getInt(key: String?, defValue: Int): Int = getString(key, null)?.toIntOrNull() ?: defValue
        override fun getLong(key: String?, defValue: Long): Long = getString(key, null)?.toLongOrNull() ?: defValue
        override fun getFloat(key: String?, defValue: Float): Float = getString(key, null)?.toFloatOrNull() ?: defValue
        override fun getBoolean(key: String?, defValue: Boolean): Boolean = getString(key, null)?.toBooleanStrictOrNull() ?: defValue
        override fun contains(key: String?): Boolean = key != null && delegate.contains(key)
        override fun edit(): SharedPreferences.Editor = KeystoreEditor(delegate, delegate.edit())
        override fun registerOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) {
            if (listener != null) delegate.registerOnSharedPreferenceChangeListener(listener)
        }
        override fun unregisterOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) {
            if (listener != null) delegate.unregisterOnSharedPreferenceChangeListener(listener)
        }

        private class KeystoreEditor(
            private val rawPrefs: SharedPreferences,
            private val delegate: SharedPreferences.Editor
        ) : SharedPreferences.Editor {
            override fun putString(key: String?, value: String?): SharedPreferences.Editor {
                if (key == null) return this
                if (value == null) {
                    delegate.remove(key)
                } else {
                    val enc = encryptValue(value, rawPrefs)
                    if (enc != null) delegate.putString(key, enc)
                }
                return this
            }

            override fun putStringSet(key: String?, values: MutableSet<String>?): SharedPreferences.Editor {
                if (key == null) return this
                if (values == null) {
                    delegate.remove(key)
                } else {
                    val arr = JSONArray()
                    for (item in values) arr.put(item)
                    putString(key, arr.toString())
                }
                return this
            }
            override fun putInt(key: String?, value: Int): SharedPreferences.Editor = putString(key, value.toString())
            override fun putLong(key: String?, value: Long): SharedPreferences.Editor = putString(key, value.toString())
            override fun putFloat(key: String?, value: Float): SharedPreferences.Editor = putString(key, value.toString())
            override fun putBoolean(key: String?, value: Boolean): SharedPreferences.Editor = putString(key, value.toString())
            override fun remove(key: String?): SharedPreferences.Editor {
                if (key != null) delegate.remove(key)
                return this
            }
            override fun clear(): SharedPreferences.Editor {
                delegate.clear()
                return this
            }
            override fun commit(): Boolean = delegate.commit()
            override fun apply() {
                delegate.apply()
            }
        }
    }
}
