package dev.devinknox.mijiameshbridge.ui

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import dev.devinknox.mijiameshbridge.BridgeConfigProvider
import dev.devinknox.mijiameshbridge.BridgeProtocol
import dev.devinknox.mijiameshbridge.data.BridgeCommandExecution
import dev.devinknox.mijiameshbridge.data.BridgeCommandRequest
import dev.devinknox.mijiameshbridge.data.BridgeRepository
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flatMapConcat
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.Locale

class BridgeViewModel(
    private val repository: BridgeRepository
) : ViewModel() {

    private val _uiState = MutableStateFlow(BridgeUiState())
    val uiState: StateFlow<BridgeUiState> = _uiState.asStateFlow()

    private val commandRequests = Channel<BridgeCommandRequest>(capacity = Channel.BUFFERED)
    private val vadSaveRequests = Channel<VadPreset>(capacity = Channel.CONFLATED)
    private val deviceSaveRequests = Channel<BridgeConfigProvider.DeviceConfig>(capacity = Channel.CONFLATED)

    init {
        viewModelScope.launch {
            repository.observeVadConfig().collect { cfg ->
                _uiState.update {
                    it.copy(
                        vadEnabled = cfg.enabled,
                        vadTailMs = cfg.tailMs,
                        vadHeadMs = cfg.headMs
                    )
                }
            }
        }

        viewModelScope.launch {
            repository.observeDeviceConfig().collect { cfg ->
                _uiState.update { state ->
                    state.copy(
                        targetDid = cfg.did,
                        targetMac = cfg.mac,
                        targetName = if (cfg.isManual) cfg.name else state.targetName,
                        targetModel = if (cfg.isManual) cfg.model else state.targetModel,
                        isManualDeviceConfig = cfg.isManual
                    )
                }
            }
        }

        viewModelScope.launch {
            vadSaveRequests.receiveAsFlow().collect { preset ->
                repository.saveVadConfig(preset.enabled, preset.tailMs)
                val feedback = if (preset.enabled) {
                    val sec = String.format(Locale.US, "%.1f", preset.tailMs / 1000.0)
                    "已设置小爱尾静音停顿：${sec} 秒（下次语音唤醒生效，免重启小爱）"
                } else {
                    "已关闭慢语速 VAD 延长，恢复小爱默认判定（下次语音唤醒生效）"
                }
                _uiState.update {
                    it.copy(
                        isError = false,
                        statusMessage = feedback
                    )
                }
            }
        }

        viewModelScope.launch {
            deviceSaveRequests.receiveAsFlow().collect { cfg ->
                repository.saveDeviceConfig(cfg.did, cfg.mac, cfg.name, cfg.model)
                val feedback = if (cfg.isManual) {
                    "已保存目标设备配置，正在校验连接..."
                } else {
                    "已切换为自动识别米家缓存设备，正在检测..."
                }
                _uiState.update {
                    it.copy(
                        isError = false,
                        statusMessage = feedback,
                        targetDid = cfg.did,
                        targetMac = cfg.mac,
                        targetName = cfg.name,
                        targetModel = cfg.model,
                        isManualDeviceConfig = cfg.isManual
                    )
                }
                ping()
            }
        }

        @OptIn(ExperimentalCoroutinesApi::class)
        viewModelScope.launch {
            commandRequests.receiveAsFlow()
                .flatMapConcat { req -> repository.executeCommandFlow(req) }
                .collect { event ->
                    when (event) {
                        is BridgeCommandExecution.Running -> {
                            _uiState.update { state ->
                                state.copy(
                                    isLoading = true,
                                    isError = false,
                                    statusMessage = "执行中：${event.request.label}..."
                                )
                            }
                        }

                        is BridgeCommandExecution.Completed -> {
                            val req = event.request
                            val res = event.result
                            _uiState.update { state ->
                                val statusText = if (res.isSuccess) {
                                    "[${req.label}] 执行成功 (${res.message.ifBlank { "ok" }})"
                                } else {
                                    "[${req.label}] 失败 code=${res.code}: ${res.message}"
                                }
                                val hasResolvedDevice = res.resolvedDid.isNotBlank() && res.resolvedMac.isNotBlank()
                                state.copy(
                                    isLoading = false,
                                    isError = !res.isSuccess,
                                    statusMessage = statusText,
                                    connected = if (res.isSuccess) {
                                        res.connected ?: state.connected
                                    } else {
                                        res.connected
                                    },
                                    bluetoothOpen = if (res.isSuccess) {
                                        res.bluetoothOpen ?: state.bluetoothOpen
                                    } else {
                                        res.bluetoothOpen
                                    },
                                    coreReady = if (res.isSuccess) {
                                        res.coreReady ?: state.coreReady
                                    } else {
                                        res.coreReady
                                    },
                                    targetDid = if (hasResolvedDevice) res.resolvedDid else state.targetDid,
                                    targetMac = if (hasResolvedDevice) res.resolvedMac else state.targetMac,
                                    targetModel = res.resolvedModel.ifBlank { state.targetModel },
                                    targetName = res.resolvedName.ifBlank { state.targetName },
                                    lastFrameHex = res.frameHex.ifBlank { state.lastFrameHex },
                                    lastElapsedMs = res.elapsedMs ?: state.lastElapsedMs
                                )
                            }
                        }
                    }
                }
        }
    }

    fun ping() {
        sendCommand(label = "检查状态", cmd = "ping", turnOnFirst = false)
    }

    fun disconnect() {
        sendCommand(label = "断开蓝牙", cmd = "disconnect", turnOnFirst = false)
    }

    fun sendCommand(
        label: String,
        cmd: String,
        value: Int = 0,
        turnOnFirst: Boolean = cmd in TURN_ON_FIRST_CMDS
    ) {
        val sent = commandRequests.trySend(
            BridgeCommandRequest(
                label = label,
                cmd = cmd,
                value = value,
                turnOnFirst = turnOnFirst
            )
        )
        if (sent.isFailure) {
            _uiState.update {
                it.copy(
                    isError = true,
                    statusMessage = "指令队列已满，请稍后再试"
                )
            }
        }
    }

    fun onBrightnessDraftChange(percent: Int) {
        _uiState.update { it.copy(brightnessPercent = percent.coerceIn(1, 100)) }
    }

    fun commitBrightness() {
        val pct = _uiState.value.brightnessPercent
        sendCommand(label = "亮度 ${pct}%", cmd = "brightness", value = pct, turnOnFirst = true)
    }

    fun selectBrightnessPreset(percent: Int) {
        val clamped = percent.coerceIn(1, 100)
        _uiState.update { it.copy(brightnessPercent = clamped) }
        sendCommand(label = "亮度 ${clamped}%", cmd = "brightness", value = clamped, turnOnFirst = true)
    }

    fun onColorTempDraftChange(kelvin: Int) {
        _uiState.update { it.copy(colorTempKelvin = kelvin.coerceIn(2700, 6500)) }
    }

    fun commitColorTemp() {
        val kelvin = _uiState.value.colorTempKelvin
        sendCommand(label = "色温 ${kelvin}K", cmd = "colortemp", value = kelvin, turnOnFirst = true)
    }

    fun selectColorTempPreset(preset: ColorTempPreset) {
        val clamped = preset.kelvin.coerceIn(2700, 6500)
        _uiState.update { it.copy(colorTempKelvin = clamped) }
        sendCommand(label = preset.label, cmd = "colortemp", value = clamped, turnOnFirst = true)
    }

    fun selectVadPreset(preset: VadPreset) {
        vadSaveRequests.trySend(preset)
    }

    fun saveDeviceConfig(did: String, mac: String) {
        deviceSaveRequests.trySend(
            BridgeConfigProvider.DeviceConfig(
                did = did.trim(),
                mac = BridgeProtocol.normalizeMac(mac),
                name = "",
                model = ""
            )
        )
    }

    fun resetDeviceToAutoDiscover() {
        deviceSaveRequests.trySend(
            BridgeConfigProvider.DeviceConfig(did = "", mac = "", name = "", model = "")
        )
    }

    companion object {
        private val TURN_ON_FIRST_CMDS = setOf("brightness", "colortemp", "mode", "scene")

        fun factory(context: Context): ViewModelProvider.Factory {
            val appContext = context.applicationContext
            return object : ViewModelProvider.Factory {
                @Suppress("UNCHECKED_CAST")
                override fun <T : ViewModel> create(modelClass: Class<T>): T {
                    return BridgeViewModel(BridgeRepository(appContext)) as T
                }
            }
        }
    }
}
