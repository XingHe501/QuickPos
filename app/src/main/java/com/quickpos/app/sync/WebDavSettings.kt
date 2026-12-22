package com.quickpos.app.sync

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

// Device-only cloud sync settings (never exported in store backups).
class WebDavSettings(context: Context) {
    private val prefs = context.getSharedPreferences("cloud_sync", Context.MODE_PRIVATE)

    var provider by mutableStateOf(WebDavProvider.fromName(prefs.getString("provider", null)))
        private set
    var serverUrl by mutableStateOf(loadServerUrl())
        private set
    var username by mutableStateOf(prefs.getString("username", "").orEmpty())
        private set
    var remoteRoot by mutableStateOf(prefs.getString("remote_root", DEFAULT_REMOTE_ROOT) ?: DEFAULT_REMOTE_ROOT)
        private set
    var profileName by mutableStateOf(prefs.getString("profile_name", DEFAULT_SYNC_PROFILE) ?: DEFAULT_SYNC_PROFILE)
        private set
    var hasPassword by mutableStateOf(prefs.contains("secret"))
        private set
    var configured by mutableStateOf(computeConfigured())
        private set
    var lastSyncAt by mutableLongStateOf(prefs.getLong("last_sync_at", 0L))
        private set
    var autoSync by mutableStateOf(prefs.getBoolean("auto_sync", true))
        private set
    var pendingUpload by mutableStateOf(prefs.getBoolean("pending_upload", false))
        private set
    var pendingQsbUpload by mutableStateOf(prefs.getBoolean("pending_qsb_upload", false))
        private set
    var lastQsbSha256 by mutableStateOf(prefs.getString("last_qsb_sha256", "").orEmpty())
        private set

    private fun loadServerUrl(): String =
        prefs.getString("server_url", null)?.takeIf { it.isNotBlank() }
            ?: WebDavProvider.JIANGUOYUN.defaultUrl

    private fun computeConfigured(): Boolean =
        serverUrl.startsWith("https://", ignoreCase = true) &&
            username.isNotBlank() &&
            hasPassword

    private fun refreshState() {
        provider = WebDavProvider.fromName(prefs.getString("provider", null))
        serverUrl = loadServerUrl()
        username = prefs.getString("username", "").orEmpty()
        remoteRoot = prefs.getString("remote_root", DEFAULT_REMOTE_ROOT) ?: DEFAULT_REMOTE_ROOT
        profileName = prefs.getString("profile_name", DEFAULT_SYNC_PROFILE) ?: DEFAULT_SYNC_PROFILE
        hasPassword = prefs.contains("secret")
        configured = computeConfigured()
        autoSync = prefs.getBoolean("auto_sync", true)
    }

    fun currentConfig(): WebDavConfig = WebDavConfig(
        provider = provider,
        serverUrl = serverUrl,
        username = username,
        remoteRoot = remoteRoot,
        profileName = profileName
    )

    suspend fun save(
        selectedProvider: WebDavProvider,
        endpoint: String,
        user: String,
        password: String,
        rootDir: String,
        profile: String
    ) {
        val cleanUrl = normalizeServerUrl(endpoint)
        val cleanUser = user.trim()
        val cleanPass = password.trim()
        val cleanRoot = normalizeRemoteRoot(rootDir)
        val cleanProfile = normalizeProfileName(profile)
        require(cleanUser.isNotBlank() && cleanUser.length <= 128) { "请填写 WebDAV 账户" }
        val keepExistingPass = cleanPass.isEmpty() && prefs.contains("secret")
        require(cleanPass.isNotEmpty() || keepExistingPass) { "请填写 WebDAV 密码" }
        require(cleanPass.length <= 256) { "密码过长" }
        val targetChanged = cleanUrl != serverUrl || cleanRoot != remoteRoot || cleanProfile != profileName
        withContext(Dispatchers.IO) {
            val edit = prefs.edit()
                .putString("provider", selectedProvider.name)
                .putString("server_url", cleanUrl)
                .putString("username", cleanUser)
                .putString("remote_root", cleanRoot)
                .putString("profile_name", cleanProfile)
            if (targetChanged) edit.remove("last_qsb_sha256")
            if (cleanPass.isNotEmpty()) {
                val cipher = Cipher.getInstance(TRANSFORMATION)
                cipher.init(Cipher.ENCRYPT_MODE, key(create = true))
                val iv = cipher.iv
                check(iv.size == IV_SIZE)
                val bytes = iv + cipher.doFinal(cleanPass.toByteArray(Charsets.UTF_8))
                edit.putString("secret", Base64.encodeToString(bytes, Base64.NO_WRAP))
            }
            check(edit.commit())
        }
        if (targetChanged) lastQsbSha256 = ""
        refreshState()
    }

    suspend fun clear() {
        withContext(Dispatchers.IO) {
            check(
                prefs.edit()
                    .remove("provider")
                    .remove("server_url")
                    .remove("username")
                    .remove("remote_root")
                    .remove("profile_name")
                    .remove("secret")
                    .remove("pending_upload")
                    .remove("pending_qsb_upload")
                    .remove("last_qsb_sha256")
                    .commit()
            )
        }
        pendingUpload = false
        pendingQsbUpload = false
        lastQsbSha256 = ""
        refreshState()
    }

    fun markSynced(timestamp: Long) {
        prefs.edit().putLong("last_sync_at", timestamp).apply()
        lastSyncAt = timestamp
    }

    fun updateAutoSync(enabled: Boolean) {
        prefs.edit().putBoolean("auto_sync", enabled).apply()
        autoSync = enabled
    }

    fun markPendingUpload(pending: Boolean) {
        if (pendingUpload == pending && prefs.contains("pending_upload")) return
        prefs.edit().putBoolean("pending_upload", pending).apply()
        pendingUpload = pending
    }

    fun markPendingQsbUpload(pending: Boolean) {
        if (pendingQsbUpload == pending && prefs.contains("pending_qsb_upload")) return
        prefs.edit().putBoolean("pending_qsb_upload", pending).apply()
        pendingQsbUpload = pending
    }

    fun markQsbSynced(sha256: String) {
        if (lastQsbSha256 == sha256) return
        prefs.edit().putString("last_qsb_sha256", sha256).apply()
        lastQsbSha256 = sha256
    }

    suspend fun readPassword(): String = withContext(Dispatchers.IO) {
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
        const val ALIAS = "quickpos.webdav.password"
        const val TRANSFORMATION = "AES/GCM/NoPadding"
        const val IV_SIZE = 12
    }
}
