package dev.devinknox.mijiameshbridge.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.devinknox.mijiameshbridge.BridgeProtocol
import dev.devinknox.mijiameshbridge.R
import dev.devinknox.mijiameshbridge.ui.theme.CoolSky
import dev.devinknox.mijiameshbridge.ui.theme.MijiaMeshBridgeTheme
import dev.devinknox.mijiameshbridge.ui.theme.StatusSuccess
import dev.devinknox.mijiameshbridge.ui.theme.StatusSuccessContainer
import dev.devinknox.mijiameshbridge.ui.theme.WarmAmber
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

@Composable
fun BridgeRoute(
    viewModel: BridgeViewModel,
    modifier: Modifier = Modifier
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()

    BridgeScreen(
        uiState = uiState,
        onPingClick = viewModel::ping,
        onDisconnectClick = viewModel::disconnect,
        onPowerCommand = { label, cmd -> viewModel.sendCommand(label = label, cmd = cmd, turnOnFirst = false) },
        onBrightnessDraftChange = viewModel::onBrightnessDraftChange,
        onBrightnessCommit = viewModel::commitBrightness,
        onBrightnessPresetClick = viewModel::selectBrightnessPreset,
        onColorTempDraftChange = viewModel::onColorTempDraftChange,
        onColorTempCommit = viewModel::commitColorTemp,
        onColorTempPresetClick = viewModel::selectColorTempPreset,
        onModePresetClick = { mode ->
            viewModel.sendCommand(label = mode.label, cmd = "mode", value = mode.code, turnOnFirst = true)
        },
        onVadPresetClick = viewModel::selectVadPreset,
        onSaveDeviceConfig = viewModel::saveDeviceConfig,
        onResetDeviceConfig = viewModel::resetDeviceToAutoDiscover,
        modifier = modifier
    )
}

@Composable
fun BridgeScreen(
    uiState: BridgeUiState,
    onPingClick: () -> Unit,
    onDisconnectClick: () -> Unit,
    onPowerCommand: (label: String, cmd: String) -> Unit,
    onBrightnessDraftChange: (Int) -> Unit,
    onBrightnessCommit: () -> Unit,
    onBrightnessPresetClick: (Int) -> Unit,
    onColorTempDraftChange: (Int) -> Unit,
    onColorTempCommit: () -> Unit,
    onColorTempPresetClick: (ColorTempPreset) -> Unit,
    onModePresetClick: (ModePreset) -> Unit,
    onVadPresetClick: (VadPreset) -> Unit,
    onSaveDeviceConfig: (did: String, mac: String) -> Unit,
    onResetDeviceConfig: () -> Unit,
    modifier: Modifier = Modifier
) {
    var showDeviceConfigDialog by remember { mutableStateOf(false) }

    if (showDeviceConfigDialog) {
        DeviceConfigDialog(
            initialDid = uiState.targetDid,
            initialMac = uiState.targetMac,
            onDismiss = { showDeviceConfigDialog = false },
            onSave = { did, mac ->
                onSaveDeviceConfig(did, mac)
                showDeviceConfigDialog = false
            },
            onResetAuto = {
                onResetDeviceConfig()
                showDeviceConfigDialog = false
            }
        )
    }

    Scaffold(
        modifier = modifier.fillMaxSize(),
        containerColor = MaterialTheme.colorScheme.background,
        contentWindowInsets = WindowInsets.safeDrawing,
        topBar = {
            BridgeTopBar(
                connected = uiState.connected,
                coreReady = uiState.coreReady
            )
        }
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
            contentAlignment = Alignment.TopCenter
        ) {
            LazyColumn(
                modifier = Modifier
                    .widthIn(max = 640.dp)
                    .fillMaxSize(),
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                item(key = "device_info") {
                    DeviceInfoCard(
                        deviceName = uiState.targetName,
                        deviceModel = uiState.targetModel,
                        deviceDid = uiState.targetDid,
                        deviceMac = uiState.targetMac,
                        isManualConfig = uiState.isManualDeviceConfig,
                        onEditDeviceClick = { showDeviceConfigDialog = true }
                    )
                }
                item(key = "status") {
                    StatusCard(
                        isLoading = uiState.isLoading,
                        statusMessage = uiState.statusMessage,
                        isError = uiState.isError,
                        lastFrameHex = uiState.lastFrameHex,
                        lastElapsedMs = uiState.lastElapsedMs,
                        bluetoothOpen = uiState.bluetoothOpen
                    )
                }
                item(key = "quick_control") {
                    QuickControlCard(
                        onPingClick = onPingClick,
                        onDisconnectClick = onDisconnectClick,
                        onPowerCommand = onPowerCommand
                    )
                }
                item(key = "light_tuning") {
                    LightTuningCard(
                        brightnessPercent = uiState.brightnessPercent,
                        colorTempKelvin = uiState.colorTempKelvin,
                        onBrightnessDraftChange = onBrightnessDraftChange,
                        onBrightnessCommit = onBrightnessCommit,
                        onBrightnessPresetClick = onBrightnessPresetClick,
                        onColorTempDraftChange = onColorTempDraftChange,
                        onColorTempCommit = onColorTempCommit,
                        onColorTempPresetClick = onColorTempPresetClick
                    )
                }
                item(key = "preset_modes") {
                    PresetModesCard(onModePresetClick = onModePresetClick)
                }
                item(key = "xiaoai_vad") {
                    XiaoAiVadCard(
                        vadEnabled = uiState.vadEnabled,
                        vadTailMs = uiState.vadTailMs,
                        vadHeadMs = uiState.vadHeadMs,
                        onVadPresetClick = onVadPresetClick
                    )
                }
            }
        }
    }
}

@Composable
private fun BridgeTopBar(
    connected: Boolean?,
    coreReady: Boolean?,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        color = MaterialTheme.colorScheme.surface,
        tonalElevation = 0.dp
    ) {
        Column {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .statusBarsPadding()
                    .padding(horizontal = 16.dp, vertical = 14.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.app_name),
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = "MijiaMeshBridge · 本地蓝牙 Mesh 桥接",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                val (badgeLabel, badgeContainer, badgeContent) = when {
                    connected == true -> Triple("BLE 已连接", StatusSuccessContainer, StatusSuccess)
                    coreReady == true -> Triple(
                        "Core 就绪",
                        MaterialTheme.colorScheme.primaryContainer,
                        MaterialTheme.colorScheme.onPrimaryContainer
                    )
                    else -> Triple(
                        "待检测",
                        MaterialTheme.colorScheme.surfaceVariant,
                        MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Surface(
                    shape = RoundedCornerShape(999.dp),
                    color = badgeContainer,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
                ) {
                    Text(
                        text = badgeLabel,
                        style = MaterialTheme.typography.labelMedium,
                        color = badgeContent,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                    )
                }
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        }
    }
}

@Composable
private fun DeviceInfoCard(
    deviceName: String,
    deviceModel: String,
    deviceDid: String,
    deviceMac: String,
    isManualConfig: Boolean,
    onEditDeviceClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    SectionCard(
        title = "目标设备与作用域",
        modifier = modifier
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            val titleText = deviceName.ifBlank { BridgeProtocol.DEFAULT_NAME }
            val modeLabel = if (isManualConfig) "手动指定" else "自动识别"
            Text(
                text = "$titleText · $modeLabel",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.weight(1f),
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            TextButton(
                onClick = onEditDeviceClick,
                modifier = Modifier.heightIn(min = 48.dp)
            ) {
                Text(text = "配置设备")
            }
        }
        Spacer(modifier = Modifier.height(4.dp))
        val infoLines = if (deviceDid.isNotBlank() || deviceMac.isNotBlank()) {
            val modelDisplay = deviceModel.ifBlank { BridgeProtocol.DEFAULT_MODEL }
            val didDisplay = deviceDid.ifBlank { "未填写" }
            val macDisplay = deviceMac.ifBlank { "未填写" }
            "型号：$modelDisplay\nDID：$didDisplay  |  MAC：$macDisplay"
        } else {
            "默认支持模型：${BridgeProtocol.DEFAULT_MODEL}\n尚未绑定目标参数，请点击「检查状态」从米家自动识别，或点右上角「配置设备」手动填写"
        }
        Text(
            text = infoLines,
            style = MaterialTheme.typography.bodySmall,
            fontFamily = FontFamily.Monospace,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(modifier = Modifier.height(8.dp))
        Text(
            text = "LSPosed 请勾选「米家」与「小爱同学」，其他设备与日常语音指令均保持原样直通。",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@Composable
private fun DeviceConfigDialog(
    initialDid: String,
    initialMac: String,
    onDismiss: () -> Unit,
    onSave: (did: String, mac: String) -> Unit,
    onResetAuto: () -> Unit
) {
    var didInput by remember(initialDid) { mutableStateOf(initialDid) }
    var macInput by remember(initialMac) { mutableStateOf(initialMac) }
    var validationError by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(text = "配置目标设备") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = "留空则自动从米家已绑定设备中查找适配蓝牙灯；也可填入指定设备的 DID 与蓝牙 MAC 地址。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                OutlinedTextField(
                    value = didInput,
                    onValueChange = {
                        didInput = it
                        validationError = null
                    },
                    label = { Text(text = "设备 DID（纯数字）") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = macInput,
                    onValueChange = {
                        macInput = it
                        validationError = null
                    },
                    label = { Text(text = "蓝牙 MAC（如 AA:BB:CC:DD:EE:FF）") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                if (validationError != null) {
                    Text(
                        text = validationError!!,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error
                    )
                }
            }
        },
        dismissButton = {
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                TextButton(onClick = onResetAuto) {
                    Text(text = "自动识别")
                }
                TextButton(onClick = onDismiss) {
                    Text(text = "取消")
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val trimmedDid = didInput.trim()
                    val normalizedMac = BridgeProtocol.normalizeMac(macInput)
                    if (trimmedDid.isEmpty() && normalizedMac.isEmpty()) {
                        onResetAuto()
                        return@Button
                    }
                    if (trimmedDid.isNotEmpty() && !BridgeProtocol.isValidDid(trimmedDid)) {
                        validationError = "DID 格式无效，请填写纯数字设备 ID"
                        return@Button
                    }
                    if (normalizedMac.isNotEmpty() && !BridgeProtocol.isValidMac(normalizedMac)) {
                        validationError = "MAC 格式无效，示例：AA:BB:CC:DD:EE:FF"
                        return@Button
                    }
                    onSave(trimmedDid, normalizedMac)
                }
            ) {
                Text(text = "保存")
            }
        }
    )
}

@Composable
private fun StatusCard(
    isLoading: Boolean,
    statusMessage: String,
    isError: Boolean,
    lastFrameHex: String,
    lastElapsedMs: Long?,
    bluetoothOpen: Boolean?,
    modifier: Modifier = Modifier
) {
    val containerColor = if (isError) {
        MaterialTheme.colorScheme.errorContainer
    } else {
        MaterialTheme.colorScheme.surfaceVariant
    }
    val textColor = if (isError) {
        MaterialTheme.colorScheme.onErrorContainer
    } else {
        MaterialTheme.colorScheme.onSurface
    }

    Card(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = containerColor),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            if (isLoading) {
                LinearProgressIndicator(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 10.dp),
                    color = MaterialTheme.colorScheme.primary
                )
            }
            Text(
                text = statusMessage,
                style = MaterialTheme.typography.bodyMedium,
                color = textColor
            )
            val hasTelemetry = lastFrameHex.isNotBlank() ||
                lastElapsedMs != null ||
                bluetoothOpen != null
            if (hasTelemetry) {
                Spacer(modifier = Modifier.height(10.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    bluetoothOpen?.let { bt ->
                        TelemetryBadge(label = if (bt) "蓝牙开启" else "蓝牙关闭")
                    }
                    lastElapsedMs?.let { ms ->
                        TelemetryBadge(label = "${ms}ms")
                    }
                    if (lastFrameHex.isNotBlank()) {
                        TelemetryBadge(
                            label = lastFrameHex,
                            monospace = true
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun QuickControlCard(
    onPingClick: () -> Unit,
    onDisconnectClick: () -> Unit,
    onPowerCommand: (label: String, cmd: String) -> Unit,
    modifier: Modifier = Modifier
) {
    SectionCard(
        title = "连接与开关",
        modifier = modifier
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Button(
                onClick = onPingClick,
                modifier = Modifier
                    .weight(1f)
                    .heightIn(min = 48.dp),
                shape = RoundedCornerShape(12.dp)
            ) {
                Text(
                    text = "检查状态",
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
            OutlinedButton(
                onClick = onDisconnectClick,
                modifier = Modifier
                    .weight(1f)
                    .heightIn(min = 48.dp),
                shape = RoundedCornerShape(12.dp),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
            ) {
                Text(
                    text = "断开蓝牙",
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }

        Spacer(modifier = Modifier.height(10.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            FilledActionButton(
                label = "开灯",
                onClick = { onPowerCommand("开灯", "on") },
                modifier = Modifier.weight(1f)
            )
            FilledActionButton(
                label = "关灯",
                onClick = { onPowerCommand("关灯", "off") },
                modifier = Modifier.weight(1f)
            )
            FilledActionButton(
                label = "切换",
                onClick = { onPowerCommand("切换", "toggle") },
                modifier = Modifier.weight(1f)
            )
        }
    }
}

@Composable
private fun LightTuningCard(
    brightnessPercent: Int,
    colorTempKelvin: Int,
    onBrightnessDraftChange: (Int) -> Unit,
    onBrightnessCommit: () -> Unit,
    onBrightnessPresetClick: (Int) -> Unit,
    onColorTempDraftChange: (Int) -> Unit,
    onColorTempCommit: () -> Unit,
    onColorTempPresetClick: (ColorTempPreset) -> Unit,
    modifier: Modifier = Modifier
) {
    SectionCard(
        title = "亮度与色温调节",
        modifier = modifier
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "亮度",
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurface
            )
            Text(
                text = "${brightnessPercent}%",
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.primary,
                fontWeight = FontWeight.SemiBold
            )
        }
        Slider(
            value = brightnessPercent.toFloat(),
            onValueChange = { onBrightnessDraftChange(it.roundToInt()) },
            onValueChangeFinished = onBrightnessCommit,
            valueRange = 1f..100f,
            modifier = Modifier
                .fillMaxWidth()
                .semantics { contentDescription = "亮度滑块" }
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            BridgePresets.brightnessPresets.forEach { pct ->
                FilterChip(
                    selected = brightnessPercent == pct,
                    onClick = { onBrightnessPresetClick(pct) },
                    label = {
                        Text(
                            text = "亮度 ${pct}%",
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    },
                    modifier = Modifier.weight(1f),
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                        selectedLabelColor = MaterialTheme.colorScheme.onPrimaryContainer
                    )
                )
            }
        }

        Spacer(modifier = Modifier.height(14.dp))
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        Spacer(modifier = Modifier.height(14.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "色温",
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurface
            )
            val tempHint = when {
                colorTempKelvin <= 3300 -> "暖黄"
                colorTempKelvin >= 5200 -> "冷白"
                else -> "自然"
            }
            val tempColor = when {
                colorTempKelvin <= 3300 -> WarmAmber
                colorTempKelvin >= 5200 -> CoolSky
                else -> MaterialTheme.colorScheme.onSurface
            }
            Text(
                text = "${colorTempKelvin}K · $tempHint",
                style = MaterialTheme.typography.labelLarge,
                color = tempColor,
                fontWeight = FontWeight.SemiBold
            )
        }
        Slider(
            value = colorTempKelvin.toFloat(),
            onValueChange = { onColorTempDraftChange(it.roundToInt()) },
            onValueChangeFinished = onColorTempCommit,
            valueRange = 2700f..6500f,
            colors = SliderDefaults.colors(
                thumbColor = WarmAmber,
                activeTrackColor = WarmAmber
            ),
            modifier = Modifier
                .fillMaxWidth()
                .semantics { contentDescription = "色温滑块" }
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            BridgePresets.colorTempPresets.forEach { preset ->
                FilterChip(
                    selected = abs(colorTempKelvin - preset.kelvin) <= 80,
                    onClick = { onColorTempPresetClick(preset) },
                    label = {
                        Text(
                            text = preset.label,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    },
                    modifier = Modifier.weight(1f),
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                        selectedLabelColor = MaterialTheme.colorScheme.onPrimaryContainer
                    )
                )
            }
        }
    }
}

@Composable
private fun PresetModesCard(
    onModePresetClick: (ModePreset) -> Unit,
    modifier: Modifier = Modifier
) {
    SectionCard(
        title = "灯光情景模式",
        modifier = modifier
    ) {
        val rows = BridgePresets.modePresets.chunked(2)
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            rows.forEach { rowItems ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    rowItems.forEach { mode ->
                        FilledActionButton(
                            label = mode.label,
                            onClick = { onModePresetClick(mode) },
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun XiaoAiVadCard(
    vadEnabled: Boolean,
    vadTailMs: Int,
    vadHeadMs: Int,
    onVadPresetClick: (VadPreset) -> Unit,
    modifier: Modifier = Modifier
) {
    SectionCard(
        title = "小爱慢语速停顿防截断 (VAD)",
        subtitle = "切换小爱同学尾静音判定时长（下次语音唤醒直接生效，无需重启小爱）",
        modifier = modifier
    ) {
        val summaryText = if (vadEnabled) {
            val tailSec = String.format(Locale.US, "%.1f", vadTailMs / 1000.0)
            val headSec = vadHeadMs / 1000
            "当前策略：本地 VAD · 尾静音 ${tailSec}s · 起说等待 ${headSec}s"
        } else {
            "当前策略：系统默认 VAD（未延长停顿）"
        }
        Surface(
            shape = RoundedCornerShape(10.dp),
            color = MaterialTheme.colorScheme.surfaceVariant,
            modifier = Modifier.fillMaxWidth()
        ) {
            Text(
                text = summaryText,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
            )
        }

        Spacer(modifier = Modifier.height(10.dp))

        val rows = BridgePresets.vadPresets.chunked(2)
        Column(
            modifier = Modifier.selectableGroup(),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            rows.forEach { rowItems ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    rowItems.forEach { preset ->
                        val isSelected = if (!vadEnabled) {
                            !preset.enabled
                        } else {
                            preset.enabled && preset.tailMs == vadTailMs
                        }
                        val btnModifier = Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp)
                            .semantics {
                                selected = isSelected
                                role = Role.RadioButton
                            }
                        if (isSelected) {
                            Button(
                                onClick = { onVadPresetClick(preset) },
                                modifier = btnModifier,
                                shape = RoundedCornerShape(12.dp)
                            ) {
                                Text(
                                    text = preset.label,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        } else {
                            OutlinedButton(
                                onClick = { onVadPresetClick(preset) },
                                modifier = btnModifier,
                                shape = RoundedCornerShape(12.dp),
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
                            ) {
                                Text(
                                    text = preset.label,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SectionCard(
    title: String,
    subtitle: String? = null,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit
) {
    Card(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface
            )
            if (subtitle != null) {
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Spacer(modifier = Modifier.height(12.dp))
            content()
        }
    }
}

@Composable
private fun FilledActionButton(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Button(
        onClick = onClick,
        modifier = modifier.heightIn(min = 48.dp),
        shape = RoundedCornerShape(12.dp),
        colors = ButtonDefaults.buttonColors(
            containerColor = MaterialTheme.colorScheme.surfaceVariant,
            contentColor = MaterialTheme.colorScheme.onSurface
        ),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
    ) {
        Text(
            text = label,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun TelemetryBadge(
    label: String,
    monospace: Boolean = false,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(8.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            fontFamily = if (monospace) FontFamily.Monospace else FontFamily.Default,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
        )
    }
}

@Preview(name = "Default Dark", showBackground = true, backgroundColor = 0xFF0B0F17)
@Composable
private fun BridgeScreenPreview() {
    MijiaMeshBridgeTheme {
        BridgeScreen(
            uiState = BridgeUiState(
                statusMessage = "[色温 4500K] 执行成功 (ok)",
                connected = true,
                bluetoothOpen = true,
                coreReady = true,
                targetDid = "1000000001",
                targetMac = "AA:BB:CC:DD:EE:FF",
                targetModel = BridgeProtocol.DEFAULT_MODEL,
                targetName = BridgeProtocol.DEFAULT_NAME,
                lastFrameHex = "0202030294110000",
                lastElapsedMs = 216L
            ),
            onPingClick = {},
            onDisconnectClick = {},
            onPowerCommand = { _, _ -> },
            onBrightnessDraftChange = {},
            onBrightnessCommit = {},
            onBrightnessPresetClick = {},
            onColorTempDraftChange = {},
            onColorTempCommit = {},
            onColorTempPresetClick = {},
            onModePresetClick = {},
            onVadPresetClick = {},
            onSaveDeviceConfig = { _, _ -> },
            onResetDeviceConfig = {}
        )
    }
}

@Preview(name = "Large Font", showBackground = true, backgroundColor = 0xFF0B0F17, fontScale = 1.5f)
@Composable
private fun BridgeScreenLargeFontPreview() {
    MijiaMeshBridgeTheme {
        BridgeScreen(
            uiState = BridgeUiState(
                statusMessage = "已设置小爱尾静音停顿：1.6 秒",
                connected = false,
                coreReady = true
            ),
            onPingClick = {},
            onDisconnectClick = {},
            onPowerCommand = { _, _ -> },
            onBrightnessDraftChange = {},
            onBrightnessCommit = {},
            onBrightnessPresetClick = {},
            onColorTempDraftChange = {},
            onColorTempCommit = {},
            onColorTempPresetClick = {},
            onModePresetClick = {},
            onVadPresetClick = {},
            onSaveDeviceConfig = { _, _ -> },
            onResetDeviceConfig = {}
        )
    }
}
