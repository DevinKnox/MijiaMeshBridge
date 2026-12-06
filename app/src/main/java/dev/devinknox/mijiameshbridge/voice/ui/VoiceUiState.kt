package dev.devinknox.mijiameshbridge.voice.ui

import androidx.compose.runtime.Immutable
import dev.devinknox.mijiameshbridge.BridgeConfigProvider
import dev.devinknox.mijiameshbridge.voice.VoiceCommandEngine
import dev.devinknox.mijiameshbridge.voice.VoiceConfigStore
import dev.devinknox.mijiameshbridge.voice.model.VoiceCommandConfig
import dev.devinknox.mijiameshbridge.voice.model.VoiceCommandRule

@Immutable
data class VadPreset(
    val label: String,
    val enabled: Boolean,
    val tailMs: Int
)

enum class VoiceRuleFilter(val label: String) {
    ALL("全部"),
    CUSTOM("自定义"),
    MODE("模式"),
    SCENE("情景"),
    COLOR_PRESET("光色"),
    POWER_AND_ADJUST("开关/调节");

    fun matches(rule: VoiceCommandRule): Boolean {
        return when (this) {
            ALL -> true
            CUSTOM -> !rule.builtin || rule.category == VoiceCommandRule.CATEGORY_CUSTOM
            MODE -> rule.category == VoiceCommandRule.CATEGORY_MODE
            SCENE -> rule.category == VoiceCommandRule.CATEGORY_SCENE
            COLOR_PRESET -> rule.category == VoiceCommandRule.CATEGORY_COLOR_PRESET
            POWER_AND_ADJUST -> rule.category in setOf(
                VoiceCommandRule.CATEGORY_POWER,
                VoiceCommandRule.CATEGORY_ADJUST,
                VoiceCommandRule.CATEGORY_EXTREME
            )
        }
    }
}

@Immutable
data class VoiceUiState(
    val vadEnabled: Boolean = BridgeConfigProvider.DEFAULT_VAD_ENABLED,
    val vadTailMs: Int = BridgeConfigProvider.DEFAULT_VAD_TAIL_MS,
    val vadHeadMs: Int = BridgeConfigProvider.DEFAULT_VAD_HEAD_MS,
    val config: VoiceCommandConfig = VoiceConfigStore.loadDefaultConfig(),
    val configVersion: Long = 0L,
    val isCustomized: Boolean = false,
    val selectedFilter: VoiceRuleFilter = VoiceRuleFilter.ALL,
    val searchQuery: String = "",
    val testQuery: String = "",
    val simulationResult: VoiceCommandEngine.ParseSimulationResult? = null,
    val feedbackMessage: String = "修改指令后会保存至配置文件，并在下次唤醒小爱同学时自动热同步生效",
    val isError: Boolean = false
)

object VoicePresets {
    val vadPresets: List<VadPreset> = listOf(
        VadPreset("关闭(默认)", false, 500),
        VadPreset("1.2秒", true, 1200),
        VadPreset("1.6秒", true, 1600),
        VadPreset("2.2秒", true, 2200)
    )
}
