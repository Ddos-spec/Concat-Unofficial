package org.standalones.concat.spike.ai

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** AndroidKeyStore-backed AES-GCM, provider-bound ciphertext in private preferences. */
internal class ByokKeyStore(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("concat_ai_vault", Context.MODE_PRIVATE)
    private fun alias(provider: Provider): String {
        require(provider == Provider.FAL || provider == Provider.OPENROUTER)
        return "concat.cloud.v1.${provider.name}"
    }
    private fun store(): KeyStore = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
    private fun key(provider: Provider, create: Boolean): SecretKey? {
        val alias = alias(provider)
        val current = store().getKey(alias,null) as? SecretKey
        if (current != null || !create) return current
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES,"AndroidKeyStore").run {
            init(KeyGenParameterSpec.Builder(alias,KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setRandomizedEncryptionRequired(true).build())
            generateKey()
        }
    }
    fun put(provider: Provider, value: String) = synchronized(lock) {
        require(value.length in 8..4096 && value.all { it.code in 33..126 }) { "Invalid API key format" }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE,requireNotNull(key(provider,true)))
        cipher.updateAAD(alias(provider).toByteArray(Charsets.UTF_8))
        val ciphertext = cipher.doFinal(value.toByteArray(Charsets.UTF_8))
        val data = cipher.iv + ciphertext
        check(prefs.edit().putString(alias(provider),Base64.encodeToString(data,Base64.NO_WRAP)).commit()) { "Could not save key" }
    }
    fun get(provider: Provider): String? = synchronized(lock) {
        val encoded = prefs.getString(alias(provider),null) ?: return@synchronized null
        val bytes = Base64.decode(encoded,Base64.NO_WRAP)
        require(bytes.size in 29..8192) { "Invalid encrypted key" }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE,requireNotNull(key(provider,false)) { "Key unavailable; configure again" },GCMParameterSpec(128,bytes.copyOfRange(0,12)))
        cipher.updateAAD(alias(provider).toByteArray(Charsets.UTF_8))
        cipher.doFinal(bytes.copyOfRange(12,bytes.size)).toString(Charsets.UTF_8)
    }
    fun remove(provider: Provider) = synchronized(lock) {
        check(prefs.edit().remove(alias(provider)).commit()) { "Could not remove key" }
        store().deleteEntry(alias(provider))
    }
    private companion object { val lock = Any() }
}
