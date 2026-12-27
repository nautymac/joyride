package inc.`fun`.joyride.duet

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import inc.`fun`.joyride.skydive.DuetSafety
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** Device-local encrypted credential, scoped to the exact approved HTTPS origin.
 * No auto-arm, no plaintext preference, no credential in saved instance state.
 */
internal class DuetCredentialStore(
    context: Context,
    prefsName: String = "duet_encrypted_credential",
    private val alias: String = "joyride.duet.device-token.v1"
) {
    private val prefs = context.getSharedPreferences(prefsName, Context.MODE_PRIVATE)
    private fun keyStore() = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }

    private fun key(create: Boolean): SecretKey? {
        val ks = keyStore()
        (ks.getKey(alias, null) as? SecretKey)?.let { return it }
        if (!create) return null
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").apply {
            init(KeyGenParameterSpec.Builder(alias,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setKeySize(256)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setRandomizedEncryptionRequired(true)
                .build())
        }.generateKey()
    }

    fun hasSavedFor(endpoint: String): Boolean = runCatching {
        prefs.getString("origin", null) == endpoint &&
            prefs.contains("ciphertext") && prefs.contains("iv")
    }.getOrDefault(false)

    fun save(endpoint: String, token: String): Boolean {
        if (!DuetSafety.endpoint(endpoint) || !DuetSafety.token(token)) return false
        return runCatching {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, key(true) ?: return false)
            cipher.updateAAD(endpoint.toByteArray(Charsets.UTF_8))
            val encrypted = cipher.doFinal(token.toByteArray(Charsets.UTF_8))
            prefs.edit()
                .putString("origin", endpoint)
                .putString("iv", Base64.encodeToString(cipher.iv, Base64.NO_WRAP))
                .putString("ciphertext", Base64.encodeToString(encrypted, Base64.NO_WRAP))
                .commit()
        }.getOrDefault(false)
    }

    fun load(endpoint: String): String? {
        if (!DuetSafety.endpoint(endpoint) || !hasSavedFor(endpoint)) return null
        return runCatching {
            val iv = Base64.decode(prefs.getString("iv", null) ?: return null, Base64.NO_WRAP)
            val encrypted = Base64.decode(prefs.getString("ciphertext", null) ?: return null, Base64.NO_WRAP)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, key(false) ?: return null, GCMParameterSpec(128, iv))
            cipher.updateAAD(endpoint.toByteArray(Charsets.UTF_8))
            val plaintext = cipher.doFinal(encrypted)
            try {
                String(plaintext, Charsets.UTF_8).takeIf(DuetSafety::token)
            } finally {
                plaintext.fill(0)
            }
        }.getOrNull()
    }

    fun forget(): Boolean = runCatching {
        val cleared = prefs.edit().clear().commit()
        keyStore().deleteEntry(alias)
        cleared
    }.getOrDefault(false)
}
