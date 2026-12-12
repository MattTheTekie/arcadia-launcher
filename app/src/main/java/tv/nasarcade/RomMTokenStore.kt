package tv.nasarcade

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** Stores the RomM API token encrypted with an app-local Android Keystore AES-GCM key. */
object RomMTokenStore {
    private const val PREFS = "romm_secure"
    private const val KEY = "token"
    private const val ALIAS = "nas_arcade_romm_token_v1"
    private const val TRANSFORMATION = "AES/GCM/NoPadding"

    @Synchronized fun put(context: Context, token: String) {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (token.isBlank()) { prefs.edit().remove(KEY).apply(); return }
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, key())
        val packed = cipher.iv + cipher.doFinal(token.toByteArray(Charsets.UTF_8))
        prefs.edit().putString(KEY, Base64.encodeToString(packed, Base64.NO_WRAP)).apply()
    }

    @Synchronized fun get(context: Context): String {
        val secure = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY, null)
        if (secure != null) {
            val packed = Base64.decode(secure, Base64.NO_WRAP)
            require(packed.size > 12) { "Stored RomM token is invalid." }
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, packed, 0, 12))
            return String(cipher.doFinal(packed, 12, packed.size - 12), Charsets.UTF_8)
        }
        val legacy = context.getSharedPreferences("romm", Context.MODE_PRIVATE).getString("token", "") ?: ""
        if (legacy.isNotBlank()) {
            put(context, legacy)
            context.getSharedPreferences("romm", Context.MODE_PRIVATE).edit().remove("token").apply()
        }
        return legacy
    }

    private fun key(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        generator.init(KeyGenParameterSpec.Builder(
            ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
        ).setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setRandomizedEncryptionRequired(true).build())
        return generator.generateKey()
    }
}
