package dev.devinknox.mijiameshbridge

import dev.devinknox.mijiameshbridge.voice.VoiceCommandEngine
import dev.devinknox.mijiameshbridge.voice.VoiceConfigStore
import dev.devinknox.mijiameshbridge.voice.model.VoiceCommandConfig

/**
 * 语音指令解析兼容门面：内部委托给配置驱动的 [VoiceCommandEngine]，
 * 供 XiaoAiHook 热同步配置后直接生效，同时保持既有调用签名不变。
 */
object LampCommandParser {
    data class ParsedLampCommand(
        val cmd: String,
        val value: Int = 0,
        val turnOnFirst: Boolean = false,
        val replyText: String,
        val actionDesc: String = "",
        val siid: Int = 0,
        val piid: Int = 0,
        val pmLen: Int = 1,
        val opCode: Int = BridgeProtocol.OP_SET,
        val ruleName: String = "",
        val ruleReplyOverride: String = ""
    )

    @Volatile
    private var activeConfig: VoiceCommandConfig = VoiceConfigStore.loadDefaultConfig()

    fun currentConfig(): VoiceCommandConfig = activeConfig

    fun updateActiveConfig(config: VoiceCommandConfig) {
        activeConfig = config
    }

    fun resetActiveConfig() {
        activeConfig = VoiceConfigStore.loadDefaultConfig()
    }

    fun hasCloudOfflineHint(cloudJson: String?): Boolean {
        return VoiceCommandEngine.hasCloudOfflineHint(cloudJson, activeConfig)
    }

    fun parse(query: String?, cloudJson: String?): ParsedLampCommand? {
        return parseAll(query, cloudJson).firstOrNull()
    }

    fun parseAll(query: String?, cloudJson: String?): List<ParsedLampCommand> {
        return VoiceCommandEngine.parseAll(query, cloudJson, activeConfig)
    }

    fun formatCombinedReply(commands: List<ParsedLampCommand>): String {
        return VoiceCommandEngine.formatCombinedReply(commands, activeConfig.deviceLabel)
    }
}
