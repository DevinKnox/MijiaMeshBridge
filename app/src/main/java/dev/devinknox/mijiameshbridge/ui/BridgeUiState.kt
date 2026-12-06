package dev.devinknox.mijiameshbridge.ui

import androidx.compose.runtime.Immutable
import dev.devinknox.mijiameshbridge.BridgeConfigProvider

@Immutable
data class ColorTempPreset(
    val label: String,
    val kelvin: Int
)

@Immutable
data class ModePreset(
    val label: String,
    val code: Int
)

@Immutable
data class VadPreset(
    val label: String,
    val enabled: Boolean,
    val tailMs: Int
)

@Immutable
data class BridgeUiState(
    val isLoading: Boolean = false,
    val statusMessage: String = "就绪：点击「检查状态」自动识别设备或直接测试控灯",
    val isError: Boolean = false,
    val connected: Boolean? = null,
    val bluetoothOpen: Boolean? = null,
    val coreReady: Boolean? = null,
    val lastFrameHex: String = "",
    val lastElapsedMs: Long? = null,
    val targetDid: String = "",
    val targetMac: String = "",
    val targetName: String = "",
    val targetModel: String = "",
    val isManualDeviceConfig: Boolean = false,
    val brightnessPercent: Int = 60,
    val colorTempKelvin: Int = 4500,
    val vadEnabled: Boolean = BridgeConfigProvider.DEFAULT_VAD_ENABLED,
    val vadTailMs: Int = BridgeConfigProvider.DEFAULT_VAD_TAIL_MS,
    val vadHeadMs: Int = BridgeConfigProvider.DEFAULT_VAD_HEAD_MS
)

object BridgePresets {
    val brightnessPresets: List<Int> = listOf(20, 60, 100)

    val colorTempPresets: List<ColorTempPreset> = listOf(
        ColorTempPreset("暖光 3000K", 3000),
        ColorTempPreset("自然光 4500K", 4500),
        ColorTempPreset("白光 5500K", 5500)
    )

    val modePresets: List<ModePreset> = listOf(
        ModePreset("月光模式", 5),
        ModePreset("日光模式", 4),
        ModePreset("阅读模式", 9),
        ModePreset("温馨模式", 7)
    )

    val vadPresets: List<VadPreset> = listOf(
        VadPreset("关闭(默认)", false, 500),
        VadPreset("1.2秒", true, 1200),
        VadPreset("1.6秒", true, 1600),
        VadPreset("2.2秒", true, 2200)
    )
}
