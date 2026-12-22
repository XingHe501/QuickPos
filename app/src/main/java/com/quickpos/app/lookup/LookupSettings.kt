package com.quickpos.app.lookup

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

// Device-only preferences: neither the API key nor provider selection belongs in a store export.
internal class LookupSettings(context: Context) {
    private val prefs = context.getSharedPreferences("product_lookup", Context.MODE_PRIVATE)

    var source by mutableStateOf(LookupSource.fromSetting(prefs.getString("source", null)))
        private set
    var configured by mutableStateOf(prefs.contains("secret"))
        private set
    var endpoint by mutableStateOf(loadEndpoint())
        private set

    val isCustomEndpoint: Boolean
        get() = endpoint != DEFAULT_ALIYUN_ENDPOINT

    private fun loadEndpoint(): String {
        val saved = prefs.getString("endpoint", null).orEmpty()
        return runCatching { normalizeAliyunEndpoint(saved) }.getOrDefault(DEFAULT_ALIYUN_ENDPOINT)
    }

    fun select(value: LookupSource) {
        prefs.edit().putString("source", value.name).apply()
        source = value
        LookupLog.i("[Settings] lookup source selected=$value")
    }

    fun saveEndpoint(raw: String) {
        val normalized = normalizeAliyunEndpoint(raw)
        val edit = prefs.edit()
        if (normalized == DEFAULT_ALIYUN_ENDPOINT) edit.remove("endpoint")
        else edit.putString("endpoint", normalized)
        check(edit.commit())
        endpoint = normalized
        LookupLog.i("[Settings] Aliyun endpoint updated custom=$isCustomEndpoint")
    }

    fun resetEndpoint() {
        check(prefs.edit().remove("endpoint").commit())
        endpoint = DEFAULT_ALIYUN_ENDPOINT
        LookupLog.i("[Settings] Aliyun endpoint reset to default")
    }

    suspend fun saveAppCode(value: String) {
        val code = value.trim()
        require(code.all { it in '!'..'~' } && code.length <= 256)
        withContext(Dispatchers.IO) {
            val edit = prefs.edit()
            if (code.isEmpty()) {
                edit.remove("secret")
            } else {
                val cipher = Cipher.getInstance(TRANSFORMATION)
                cipher.init(Cipher.ENCRYPT_MODE, key(create = true))
                val iv = cipher.iv
                check(iv.size == IV_SIZE)
                val bytes = iv + cipher.doFinal(code.toByteArray(Charsets.UTF_8))
                edit.putString("secret", Base64.encodeToString(bytes, Base64.NO_WRAP))
            }
            check(edit.commit())
        }
        configured = prefs.contains("secret")
        LookupLog.i("[Settings] AppCode updated configured=$configured len=${code.length}")
    }

    suspend fun readAppCode(): String = withContext(Dispatchers.IO) {
        val saved = prefs.getString("secret", null) ?: return@withContext ""
        val bytes = Base64.decode(saved, Base64.NO_WRAP)
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, key(create = false), GCMParameterSpec(128, bytes, 0, IV_SIZE))
        String(cipher.doFinal(bytes, IV_SIZE, bytes.size - IV_SIZE), Charsets.UTF_8)
    }

    private fun key(create: Boolean): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        check(create)
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        generator.init(
            KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .build()
        )
        return generator.generateKey()
    }

    private companion object {
        const val ALIAS = "quickpos.aliyun.appcode"
        const val TRANSFORMATION = "AES/GCM/NoPadding"
        const val IV_SIZE = 12
    }
}
