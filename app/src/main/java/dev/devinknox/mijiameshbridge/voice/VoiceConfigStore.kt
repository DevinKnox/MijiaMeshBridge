package dev.devinknox.mijiameshbridge.voice

import android.content.Context
import dev.devinknox.mijiameshbridge.BridgeConfigProvider
import dev.devinknox.mijiameshbridge.voice.model.VoiceCommandConfig
import dev.devinknox.mijiameshbridge.voice.model.VoiceCommandConfigCodec
import java.io.File
import java.nio.charset.StandardCharsets

/**
 * 语音指令配置文件存取层：
 * - 内置默认配置来自打包资源 voice_commands_default.json（单源真相，可用于模块 App、JVM 单测与宿主兜底）
 * - 用户修改后的配置保存于应用私有目录 filesDir/voice_commands.json，并通过版本号同步至小爱进程
 */
object VoiceConfigStore {
    const val DEFAULT_RESOURCE_NAME = "voice_commands_default.json"
    const val CONFIG_FILE_NAME = "voice_commands.json"

    @Volatile
    private var cachedDefaultJson: String? = null

    @Volatile
    private var cachedDefaultConfig: VoiceCommandConfig? = null

    fun loadDefaultJson(): String {
        cachedDefaultJson?.let { return it }
        val cl = VoiceConfigStore::class.java.classLoader
        val stream = cl?.getResourceAsStream(DEFAULT_RESOURCE_NAME)
            ?: cl?.getResourceAsStream("/$DEFAULT_RESOURCE_NAME")
            ?: VoiceConfigStore::class.java.getResourceAsStream("/$DEFAULT_RESOURCE_NAME")
            ?: throw IllegalStateException("Missing bundled resource: $DEFAULT_RESOURCE_NAME")
        val text = stream.bufferedReader(StandardCharsets.UTF_8).use { it.readText() }
        cachedDefaultJson = text
        return text
    }

    fun loadDefaultConfig(): VoiceCommandConfig {
        cachedDefaultConfig?.let { return it }
        val parsed = VoiceCommandConfigCodec.fromJsonString(loadDefaultJson()).getOrThrow()
        cachedDefaultConfig = parsed
        return parsed
    }

    fun userConfigFile(context: Context): File {
        return File(context.filesDir, CONFIG_FILE_NAME)
    }

    fun isCustomized(context: Context): Boolean {
        return userConfigFile(context).isFile
    }

    fun readRawJson(context: Context): String {
        val file = userConfigFile(context)
        if (file.isFile) {
            val content = runCatching { file.readText(StandardCharsets.UTF_8) }.getOrNull()
            if (!content.isNullOrBlank() && VoiceCommandConfigCodec.fromJsonString(content).isSuccess) {
                return content
            }
        }
        return loadDefaultJson()
    }

    fun loadConfig(context: Context): VoiceCommandConfig {
        val file = userConfigFile(context)
        if (file.isFile) {
            val content = runCatching { file.readText(StandardCharsets.UTF_8) }.getOrNull()
            if (!content.isNullOrBlank()) {
                val parsed = VoiceCommandConfigCodec.fromJsonString(content).getOrNull()
                if (parsed != null) return parsed
            }
        }
        return loadDefaultConfig()
    }

    @Synchronized
    fun saveConfig(context: Context, config: VoiceCommandConfig): Result<Long> {
        val serialized = VoiceCommandConfigCodec.toJsonString(config, indentSpaces = 2)
        val recheck = VoiceCommandConfigCodec.fromJsonString(serialized)
        if (recheck.isFailure) {
            return Result.failure(recheck.exceptionOrNull() ?: IllegalArgumentException("配置校验失败"))
        }
        return writeAtomic(context, serialized).map {
            BridgeConfigProvider.bumpVoiceRulesVersion(context)
        }
    }

    @Synchronized
    fun saveRawJson(context: Context, rawJson: String): Result<Pair<VoiceCommandConfig, Long>> {
        val parsed = VoiceCommandConfigCodec.fromJsonString(rawJson)
        if (parsed.isFailure) {
            return Result.failure(parsed.exceptionOrNull() ?: IllegalArgumentException("JSON 校验失败"))
        }
        val config = parsed.getOrThrow()
        val formatted = VoiceCommandConfigCodec.toJsonString(config, indentSpaces = 2)
        return writeAtomic(context, formatted).map {
            val ver = BridgeConfigProvider.bumpVoiceRulesVersion(context)
            config to ver
        }
    }

    @Synchronized
    fun resetToDefault(context: Context): Long {
        val file = userConfigFile(context)
        if (file.exists()) {
            file.delete()
        }
        return BridgeConfigProvider.bumpVoiceRulesVersion(context)
    }

    private fun writeAtomic(context: Context, content: String): Result<Unit> {
        return runCatching {
            val dir = context.filesDir
            if (!dir.exists()) {
                dir.mkdirs()
            }
            val target = userConfigFile(context)
            val tmp = File(dir, "$CONFIG_FILE_NAME.tmp")
            tmp.writeText(content, StandardCharsets.UTF_8)
            if (target.exists() && !tmp.renameTo(target)) {
                target.writeText(content, StandardCharsets.UTF_8)
                tmp.delete()
            } else if (!target.exists()) {
                if (!tmp.renameTo(target)) {
                    target.writeText(content, StandardCharsets.UTF_8)
                    tmp.delete()
                }
            }
        }
    }
}
