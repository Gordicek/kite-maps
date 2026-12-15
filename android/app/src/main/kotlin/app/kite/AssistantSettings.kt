package app.kite

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.AtomicFile
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.kite.core.AiProfile
import app.kite.core.AiProvider
import app.kite.core.Json
import app.kite.core.asMap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

internal class AssistantSession(private val profile: AiProfile) {
    val id: String = java.util.UUID.randomUUID().toString()
    private val lifetime = Job()
    fun close() { lifetime.cancel() }

    fun cancelWithSession(task: Job) {
        val link = lifetime.invokeOnCompletion { task.cancel() }
        task.invokeOnCompletion { link.dispose() }
    }

    suspend fun <T> run(operation: suspend (AiProfile) -> T): T = coroutineScope {
        if (!lifetime.isActive) throw CancellationException()
        val task = async { operation(profile) }
        val link = lifetime.invokeOnCompletion { task.cancel() }
        try {
            task.await()
        } finally {
            link.dispose()
        }
    }

    private val snippets = object : LinkedHashMap<Pair<String, Any>, List<String>>(32, .75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Pair<String, Any>, List<String>>?) = size > 48
    }

    suspend fun snippet(language: String, data: Any, generate: suspend (AiProfile) -> List<String>): List<String> {
        val key = language to data
        return snippets[key] ?: run(generate).also { snippets[key] = it }
    }
}

internal object AssistantSettings {
    private const val KEY_ALIAS = "kite-map-assistant-v1"
    private val prefs by lazy { KiteApp.app.getSharedPreferences("assistant", 0) }
    private val file get() = AtomicFile(File(KiteApp.app.noBackupFilesDir, "assistant-profiles"))
    private val saveLock = Mutex()
    private var profiles by mutableStateOf<Map<AiProvider, AiProfile>>(emptyMap())
    var selected by mutableStateOf(AiProvider.GEMINI)
        private set
    var ready by mutableStateOf(false)
        private set
    var enabled by mutableStateOf(false)
        private set
    var session by mutableStateOf<AssistantSession?>(null)
        private set

    fun profile(provider: AiProvider): AiProfile =
        profiles[provider] ?: AiProfile(provider, provider.defaultModel, "")

    suspend fun load() {
        val saved = withContext(Dispatchers.IO) { runCatching { readProfiles() }.getOrDefault(emptyMap()) }
        profiles = saved
        selected = prefs.getString("provider", null)?.let { name -> AiProvider.entries.find { it.name == name } }
            ?: AiProvider.GEMINI
        enabled = prefs.getBoolean("enabled", false)
        ready = true
        refreshSession()
    }

    // Only non-secret preferences belong in portable backups. Profiles (including
    // custom endpoints and their credentials) stay in the device keystore.
    fun backupOptions() = mapOf(
        "provider" to prefs.getString("provider", AiProvider.GEMINI.name),
        "enabled" to prefs.getBoolean("enabled", false),
    )

    fun restoreOptions(provider: AiProvider, active: Boolean) {
        prefs.edit().putString("provider", provider.name).putBoolean("enabled", active).apply()
        selected = provider
        enabled = active
        if (ready) refreshSession()
    }

    fun changeEnabled(value: Boolean) {
        if (!ready || enabled == value) return
        enabled = value
        refreshSession()
        prefs.edit().putBoolean("enabled", value).apply()
    }

    suspend fun save(profile: AiProfile) = saveLock.withLock {
        val updated = if (profile.key.isBlank()) profiles - profile.provider else profiles + (profile.provider to profile)
        withContext(NonCancellable) {
            withContext(Dispatchers.IO) { writeProfiles(updated) }
            profiles = updated
            selected = profile.provider
            prefs.edit().putString("provider", selected.name).apply()
            refreshSession()
        }
    }

    private fun refreshSession() {
        session?.close()
        session = if (enabled) profiles[selected]?.takeIf(AiProfile::valid)?.let(::AssistantSession) else null
    }

    private fun key(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(KEY_ALIAS, null) as? SecretKey)?.let { return it }
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").run {
            init(KeyGenParameterSpec.Builder(KEY_ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build())
            generateKey()
        }
    }

    private fun readProfiles(): Map<AiProvider, AiProfile> {
        if (!file.baseFile.exists()) return emptyMap()
        val bytes = file.readFully()
        if (bytes.size < 29) return emptyMap()
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, bytes, 0, 12))
        val root = Json.obj(cipher.doFinal(bytes, 12, bytes.size - 12)).orEmpty()
        return AiProvider.entries.mapNotNull { provider ->
            val entry = root[provider.name].asMap() ?: return@mapNotNull null
            val key = entry["key"] as? String ?: return@mapNotNull null
            val model = entry["model"] as? String ?: return@mapNotNull null
            provider to AiProfile(provider, model, key, entry["url"] as? String ?: "")
        }.toMap()
    }

    private fun writeProfiles(values: Map<AiProvider, AiProfile>) {
        val target = file
        if (values.isEmpty()) {
            target.delete()
            return
        }
        val data = values.mapKeys { it.key.name }.mapValues { (_, p) ->
            mapOf("key" to p.key, "model" to p.model, "url" to p.baseUrl)
        }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, key()) }
        val bytes = cipher.iv + cipher.doFinal(Json.write(data).toByteArray(Charsets.UTF_8))
        val stream = target.startWrite()
        try {
            stream.write(bytes)
            target.finishWrite(stream)
        } catch (e: Exception) {
            target.failWrite(stream)
            throw e
        }
    }
}
