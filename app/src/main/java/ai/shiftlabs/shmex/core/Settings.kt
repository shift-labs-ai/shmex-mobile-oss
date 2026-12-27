package ai.shiftlabs.shmex.core

import android.content.Context
import android.content.SharedPreferences
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import android.util.Log
import org.json.JSONObject
import java.io.File
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

const val TAG = "ShmexMobile"

/** The languages to tell OpenAI to expect; none means it works that out itself. */
enum class LanguageMode(vararg val codes: String) { AUTO, HEBREW_ENGLISH("he", "en"), HEBREW("he"), ENGLISH("en") }

/** What the last dictation did, for the status line in the app. Never holds the words. */
data class LastRun(val at: Long, val engine: String?, val millis: Long, val error: String?)

class Settings private constructor(context: Context) {

    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences("settings", Context.MODE_PRIVATE)

    var languageMode: LanguageMode
        get() = enumOf(prefs.getString(KEY_LANGUAGE, null), LanguageMode.AUTO)
        set(value) = prefs.edit().putString(KEY_LANGUAGE, value.name).apply()

    /** Send the words just before the cursor along with the audio, to help with names and spelling. */
    var useContext: Boolean
        get() = prefs.getBoolean(KEY_CONTEXT, false)
        set(value) = prefs.edit().putBoolean(KEY_CONTEXT, value).apply()

    var openAiKey: String
        get() = SecretBox.open(prefs.getString(KEY_OPENAI, null))
        set(value) = prefs.edit().putString(KEY_OPENAI, SecretBox.seal(value.trim())).apply()

    /** Which screen edge the bubble sits on, and how far above the keyboard, in dp. */
    var bubbleOnRight: Boolean
        get() = prefs.getBoolean(KEY_BUBBLE_RIGHT, true)
        set(value) = prefs.edit().putBoolean(KEY_BUBBLE_RIGHT, value).apply()

    var bubbleLiftDp: Int
        get() = prefs.getInt(KEY_BUBBLE_LIFT, 64)
        set(value) = prefs.edit().putInt(KEY_BUBBLE_LIFT, value).apply()

    var lastRun: LastRun?
        get() {
            val at = prefs.getLong(KEY_LAST_AT, 0L)
            if (at == 0L) return null
            return LastRun(
                at,
                prefs.getString(KEY_LAST_ENGINE, null),
                prefs.getLong(KEY_LAST_MILLIS, 0L),
                prefs.getString(KEY_LAST_ERROR, null),
            )
        }
        set(value) {
            if (value == null) return
            prefs.edit()
                .putLong(KEY_LAST_AT, value.at)
                .putString(KEY_LAST_ENGINE, value.engine)
                .putLong(KEY_LAST_MILLIS, value.millis)
                .putString(KEY_LAST_ERROR, value.error)
                .apply()
        }

    val openAiConfigured: Boolean get() = openAiKey.isNotEmpty()

    fun onChange(listener: SharedPreferences.OnSharedPreferenceChangeListener) =
        prefs.registerOnSharedPreferenceChangeListener(listener)

    fun removeOnChange(listener: SharedPreferences.OnSharedPreferenceChangeListener) =
        prefs.unregisterOnSharedPreferenceChangeListener(listener)

    /**
     * Picks up a one-time setup file dropped into the app's private folder (over USB, by
     * whoever sets the phone up), stores its values encrypted and deletes it.
     */
    fun importSetupFile(context: Context) {
        if (!ai.shiftlabs.shmex.BuildConfig.DEBUG) return
        val file = File(context.filesDir, "setup.json")
        if (!file.exists()) return
        val imported = mutableListOf<String>()
        try {
            val json = JSONObject(file.readText())
            json.optString("openAiKey").takeIf { it.isNotBlank() }?.let { openAiKey = it; imported += "openAiKey" }
        } catch (e: Exception) {
            Log.w(TAG, "setup file unreadable: ${e.javaClass.simpleName}")
        } finally {
            file.delete()
        }
        Log.i(TAG, "setup file imported: $imported")
    }

    private inline fun <reified T : Enum<T>> enumOf(name: String?, fallback: T): T =
        enumValues<T>().firstOrNull { it.name == name } ?: fallback

    companion object {
        private const val KEY_LANGUAGE = "language_mode"
        private const val KEY_CONTEXT = "opt_in_context"
        private const val KEY_OPENAI = "openai_key"
        private const val KEY_BUBBLE_RIGHT = "bubble_right"
        private const val KEY_BUBBLE_LIFT = "bubble_lift_dp"
        private const val KEY_LAST_AT = "last_at"
        private const val KEY_LAST_ENGINE = "last_engine"
        private const val KEY_LAST_MILLIS = "last_millis"
        private const val KEY_LAST_ERROR = "last_error"

        @Volatile private var instance: Settings? = null

        fun get(context: Context): Settings =
            instance ?: synchronized(this) { instance ?: Settings(context).also { instance = it } }
    }
}

/** Encrypts small secrets with a key that never leaves the Android Keystore. */
private object SecretBox {
    private const val ALIAS = "shmex_mobile_secrets"
    private const val TRANSFORM = "AES/GCM/NoPadding"

    private fun key(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        generator.init(
            KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build()
        )
        return generator.generateKey()
    }

    fun seal(plain: String): String? {
        if (plain.isEmpty()) return null
        val cipher = Cipher.getInstance(TRANSFORM).apply { init(Cipher.ENCRYPT_MODE, key()) }
        val sealed = cipher.iv + cipher.doFinal(plain.toByteArray())
        return Base64.encodeToString(sealed, Base64.NO_WRAP)
    }

    fun open(sealed: String?): String {
        if (sealed.isNullOrEmpty()) return ""
        return try {
            val bytes = Base64.decode(sealed, Base64.NO_WRAP)
            val cipher = Cipher.getInstance(TRANSFORM)
            cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, bytes, 0, 12))
            String(cipher.doFinal(bytes, 12, bytes.size - 12))
        } catch (e: Exception) {
            Log.w(TAG, "stored secret unreadable: ${e.javaClass.simpleName}")
            ""
        }
    }
}
