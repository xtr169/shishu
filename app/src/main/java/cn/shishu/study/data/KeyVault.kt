package cn.shishu.study.data

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** Only ciphertext and IV enter private preferences; the AES key never leaves Android Keystore. */
class KeyVault(context: Context) {
    private val prefs = context.getSharedPreferences("encrypted_provider_keys", Context.MODE_PRIVATE)
    private val alias = "shishu.provider.keys.v1"
    private fun secret(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(alias, null) as? SecretKey)?.let { return it }
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").apply {
            init(KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build())
        }.generateKey()
    }
    fun has(id: String) = prefs.contains(id)
    fun put(id: String, value: String) {
        require(value.isNotBlank() && value.length <= 4096) { "API Key 不能为空或超过长度限制" }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, secret()); updateAAD(id.toByteArray()) }
        val encrypted = cipher.doFinal(value.trim().toByteArray())
        check(prefs.edit().putString(id, Base64.encodeToString(cipher.iv + encrypted, Base64.NO_WRAP)).commit()) { "无法保存加密密钥" }
    }
    fun get(id: String): String {
        val stored = prefs.getString(id, null) ?: return ""
        try {
            val bytes = Base64.decode(stored, Base64.NO_WRAP)
            require(bytes.size > 28)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply {
                init(Cipher.DECRYPT_MODE, secret(), GCMParameterSpec(128, bytes.copyOfRange(0, 12))); updateAAD(id.toByteArray())
            }
            return String(cipher.doFinal(bytes.copyOfRange(12, bytes.size)))
        } catch (_: Exception) { error("设备密钥不可用，请重新填写此提供商的 API Key") }
    }
    fun remove(id: String) { check(prefs.edit().remove(id).commit()) { "移除密钥失败" } }
    fun clear() { check(prefs.edit().clear().commit()) { "清除密钥失败" } }
}
