package dev.devinknox.mijiameshbridge.ui

import androidx.compose.runtime.Immutable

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
    val colorTempKelvin: Int = 4500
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
}
