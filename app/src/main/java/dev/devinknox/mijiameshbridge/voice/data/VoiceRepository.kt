package dev.devinknox.mijiameshbridge.voice.data

import android.content.Context
import android.content.SharedPreferences
import android.net.Uri
import dev.devinknox.mijiameshbridge.BridgeConfigProvider
import dev.devinknox.mijiameshbridge.LampCommandParser
import dev.devinknox.mijiameshbridge.voice.VoiceCommandEngine
import dev.devinknox.mijiameshbridge.voice.VoiceConfigStore
import dev.devinknox.mijiameshbridge.voice.model.VoiceCommandConfig
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.withContext
import java.nio.charset.StandardCharsets

data class VoiceConfigSnapshot(
    val config: VoiceCommandConfig,
    val version: Long,
    val isCustomized: Boolean
)

/**
 * 语音子域仓库：封装 VAD 策略读写、指令配置 JSON 持久化、SAF 导入导出与实时解析模拟
 */
class VoiceRepository(
    context: Context,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO
) {
    private val appContext: Context = context.applicationContext

    fun observeVadConfig(): Flow<BridgeConfigProvider.VadConfig> =
        callbackFlow {
            val prefs = appContext.getSharedPreferences(
                BridgeConfigProvider.PREFS_NAME,
                Context.MODE_PRIVATE
            )
            val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
                if (key == null || key in VAD_PREF_KEYS) {
                    trySend(BridgeConfigProvider.loadVadConfig(appContext))
                }
            }
            prefs.registerOnSharedPreferenceChangeListener(listener)
            trySend(BridgeConfigProvider.loadVadConfig(appContext))
            awaitClose {
                prefs.unregisterOnSharedPreferenceChangeListener(listener)
            }
        }.flowOn(ioDispatcher)

    suspend fun saveVadConfig(
        enabled: Boolean,
        tailMs: Int,
        headMs: Int = BridgeConfigProvider.DEFAULT_VAD_HEAD_MS
    ) = withContext(ioDispatcher) {
        BridgeConfigProvider.saveVadConfig(appContext, enabled, tailMs, headMs)
    }

    fun observeVoiceConfig(): Flow<VoiceConfigSnapshot> =
        callbackFlow {
            val prefs = appContext.getSharedPreferences(
                BridgeConfigProvider.PREFS_NAME,
                Context.MODE_PRIVATE
            )
            fun emitCurrent() {
                val cfg = VoiceConfigStore.loadConfig(appContext)
                LampCommandParser.updateActiveConfig(cfg)
                trySend(
                    VoiceConfigSnapshot(
                        config = cfg,
                        version = BridgeConfigProvider.loadVoiceRulesVersion(appContext),
                        isCustomized = VoiceConfigStore.isCustomized(appContext)
                    )
                )
            }

            val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
                if (key == null || key == BridgeConfigProvider.KEY_VOICE_RULES_VERSION) {
                    emitCurrent()
                }
            }
            prefs.registerOnSharedPreferenceChangeListener(listener)
            emitCurrent()
            awaitClose {
                prefs.unregisterOnSharedPreferenceChangeListener(listener)
            }
        }.flowOn(ioDispatcher)

    suspend fun saveVoiceConfig(config: VoiceCommandConfig): Result<Long> =
        withContext(ioDispatcher) {
            VoiceConfigStore.saveConfig(appContext, config).onSuccess {
                LampCommandParser.updateActiveConfig(config)
            }
        }

    suspend fun saveRawJson(rawJson: String): Result<Pair<VoiceCommandConfig, Long>> =
        withContext(ioDispatcher) {
            VoiceConfigStore.saveRawJson(appContext, rawJson).onSuccess { (cfg, _) ->
                LampCommandParser.updateActiveConfig(cfg)
            }
        }

    suspend fun resetToDefault(): Long =
        withContext(ioDispatcher) {
            val ver = VoiceConfigStore.resetToDefault(appContext)
            LampCommandParser.resetActiveConfig()
            ver
        }

    suspend fun readRawJson(): String =
        withContext(ioDispatcher) {
            VoiceConfigStore.readRawJson(appContext)
        }

    suspend fun exportToUri(uri: Uri): Result<Unit> =
        withContext(ioDispatcher) {
            runCatching {
                val raw = VoiceConfigStore.readRawJson(appContext)
                val out = appContext.contentResolver.openOutputStream(uri)
                    ?: throw IllegalStateException("无法打开导出目标文件")
                out.bufferedWriter(StandardCharsets.UTF_8).use { writer ->
                    writer.write(raw)
                }
            }
        }

    suspend fun importFromUri(uri: Uri): Result<Pair<VoiceCommandConfig, Long>> =
        withContext(ioDispatcher) {
            runCatching {
                val input = appContext.contentResolver.openInputStream(uri)
                    ?: throw IllegalStateException("无法读取所选配置文件")
                val raw = input.bufferedReader(StandardCharsets.UTF_8).use { it.readText() }
                VoiceConfigStore.saveRawJson(appContext, raw).getOrThrow()
            }.onSuccess { (cfg, _) ->
                LampCommandParser.updateActiveConfig(cfg)
            }
        }

    fun simulateQuery(query: String, config: VoiceCommandConfig): VoiceCommandEngine.ParseSimulationResult {
        return VoiceCommandEngine.simulate(query = query, cloudJson = null, config = config)
    }

    private companion object {
        val VAD_PREF_KEYS = setOf(
            BridgeConfigProvider.KEY_VAD_ENABLED,
            BridgeConfigProvider.KEY_VAD_TAIL_MS,
            BridgeConfigProvider.KEY_VAD_HEAD_MS
        )
    }
}
