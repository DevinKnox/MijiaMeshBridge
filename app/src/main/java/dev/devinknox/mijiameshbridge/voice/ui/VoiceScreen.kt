package dev.devinknox.mijiameshbridge.voice.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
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
import dev.devinknox.mijiameshbridge.ui.SectionCard
import dev.devinknox.mijiameshbridge.ui.TelemetryBadge
import dev.devinknox.mijiameshbridge.ui.theme.MijiaMeshBridgeTheme
import dev.devinknox.mijiameshbridge.ui.theme.StatusSuccess
import dev.devinknox.mijiameshbridge.ui.theme.StatusSuccessContainer
import dev.devinknox.mijiameshbridge.voice.VoiceCommandEngine
import dev.devinknox.mijiameshbridge.voice.model.VoiceCommandRule
import dev.devinknox.mijiameshbridge.voice.model.VoiceFilterConfig
import dev.devinknox.mijiameshbridge.voice.model.VoiceMatchType
import java.util.Locale

@Composable
fun VoiceRoute(
    viewModel: VoiceViewModel,
    onNavigateBack: () -> Unit,
    modifier: Modifier = Modifier
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()

    val exportLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/json")
    ) { uri ->
        if (uri != null) {
            viewModel.exportConfigToUri(uri)
        }
    }

    val importLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            viewModel.importConfigFromUri(uri)
        }
    }

    VoiceScreen(
        uiState = uiState,
        onNavigateBack = onNavigateBack,
        onTestQueryChange = viewModel::onTestQueryChange,
        onSearchQueryChange = viewModel::onSearchQueryChange,
        onFilterSelect = viewModel::selectFilter,
        onToggleRuleEnabled = viewModel::toggleRuleEnabled,
        onSaveRule = viewModel::upsertRule,
        onDeleteRule = viewModel::deleteRule,
        onResetSingleBuiltinRule = viewModel::resetSingleBuiltinRule,
        onSaveFilters = viewModel::updateFiltersAndDeviceLabel,
        onLoadRawJson = viewModel::currentRawJson,
        onSaveRawJson = viewModel::saveRawJson,
        onExportClick = { exportLauncher.launch("mijia_voice_commands.json") },
        onImportClick = { importLauncher.launch(arrayOf("application/json", "text/plain", "*/*")) },
        onResetAllToDefault = viewModel::resetAllToDefault,
        onVadPresetClick = viewModel::selectVadPreset,
        modifier = modifier
    )
}

@Composable
fun VoiceScreen(
    uiState: VoiceUiState,
    onNavigateBack: () -> Unit,
    onTestQueryChange: (String) -> Unit,
    onSearchQueryChange: (String) -> Unit,
    onFilterSelect: (VoiceRuleFilter) -> Unit,
    onToggleRuleEnabled: (ruleId: String, enabled: Boolean) -> Unit,
    onSaveRule: (VoiceCommandRule) -> Unit,
    onDeleteRule: (ruleId: String) -> Unit,
    onResetSingleBuiltinRule: (ruleId: String) -> Unit,
    onSaveFilters: (deviceLabel: String, VoiceFilterConfig) -> Unit,
    onLoadRawJson: () -> String,
    onSaveRawJson: (rawJson: String, onSuccess: () -> Unit) -> Unit,
    onExportClick: () -> Unit,
    onImportClick: () -> Unit,
    onResetAllToDefault: () -> Unit,
    onVadPresetClick: (VadPreset) -> Unit,
    modifier: Modifier = Modifier
) {
    var editingRule by remember { mutableStateOf<VoiceCommandRule?>(null) }
    var showCreateRuleDialog by remember { mutableStateOf(false) }
    var showFilterDialog by remember { mutableStateOf(false) }
    var rawJsonForDialog by remember { mutableStateOf<String?>(null) }
    var showResetConfirmDialog by remember { mutableStateOf(false) }

    if (showCreateRuleDialog || editingRule != null) {
        RuleEditorDialog(
            initialRule = editingRule,
            onDismiss = {
                showCreateRuleDialog = false
                editingRule = null
            },
            onSave = { saved ->
                onSaveRule(saved)
                showCreateRuleDialog = false
                editingRule = null
            },
            onResetBuiltin = { ruleId ->
                onResetSingleBuiltinRule(ruleId)
                showCreateRuleDialog = false
                editingRule = null
            }
        )
    }

    if (showFilterDialog) {
        FilterKeywordsDialog(
            initialDeviceLabel = uiState.config.deviceLabel,
            initialFilters = uiState.config.filters,
            onDismiss = { showFilterDialog = false },
            onSave = { label, filters ->
                onSaveFilters(label, filters)
                showFilterDialog = false
            }
        )
    }

    rawJsonForDialog?.let { jsonText ->
        RawJsonDialog(
            initialJson = jsonText,
            onDismiss = { rawJsonForDialog = null },
            onSaveJson = { edited ->
                onSaveRawJson(edited) {
                    rawJsonForDialog = null
                }
            }
        )
    }

    if (showResetConfirmDialog) {
        ResetConfigConfirmDialog(
            onDismiss = { showResetConfirmDialog = false },
            onConfirm = {
                onResetAllToDefault()
                showResetConfirmDialog = false
            }
        )
    }

    val filteredRules = remember(uiState.config.rules, uiState.selectedFilter, uiState.searchQuery) {
        val kw = uiState.searchQuery.trim().lowercase()
        uiState.config.rules.filter { rule ->
            val catMatch = uiState.selectedFilter.matches(rule)
            val kwMatch = kw.isEmpty() ||
                rule.name.lowercase().contains(kw) ||
                rule.triggers.any { it.lowercase().contains(kw) } ||
                rule.actions.any { it.cmd.lowercase().contains(kw) }
            catMatch && kwMatch
        }.sortedWith(compareBy<VoiceCommandRule> { it.builtin }.thenByDescending { it.priority })
    }

    Scaffold(
        modifier = modifier.fillMaxSize(),
        containerColor = MaterialTheme.colorScheme.background,
        contentWindowInsets = WindowInsets.safeDrawing,
        topBar = {
            VoiceTopBar(
                enabledCount = uiState.config.rules.count { it.enabled },
                totalCount = uiState.config.rules.size,
                isCustomized = uiState.isCustomized,
                onNavigateBack = onNavigateBack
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
                item(key = "voice_feedback") {
                    VoiceFeedbackBanner(
                        message = uiState.feedbackMessage,
                        isError = uiState.isError,
                        version = uiState.configVersion
                    )
                }

                item(key = "voice_sandbox") {
                    VoiceTestSandboxCard(
                        testQuery = uiState.testQuery,
                        simulationResult = uiState.simulationResult,
                        onTestQueryChange = onTestQueryChange
                    )
                }

                item(key = "voice_rules_header") {
                    RulesToolbarCard(
                        selectedFilter = uiState.selectedFilter,
                        searchQuery = uiState.searchQuery,
                        filteredCount = filteredRules.size,
                        onCreateRuleClick = { showCreateRuleDialog = true },
                        onFilterSelect = onFilterSelect,
                        onSearchQueryChange = onSearchQueryChange
                    )
                }

                items(
                    items = filteredRules,
                    key = { it.id }
                ) { rule ->
                    VoiceRuleItemCard(
                        rule = rule,
                        deviceLabel = uiState.config.deviceLabel,
                        onToggleEnabled = { enabled -> onToggleRuleEnabled(rule.id, enabled) },
                        onEditClick = { editingRule = rule },
                        onDeleteClick = { onDeleteRule(rule.id) }
                    )
                }

                if (filteredRules.isEmpty()) {
                    item(key = "voice_rules_empty") {
                        SectionCard(title = "暂无匹配指令") {
                            Text(
                                text = "当前筛选条件下没有指令，请清空搜索词或点击上方「新增指令」创建。",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }

                item(key = "voice_filters") {
                    VoiceFiltersCard(
                        deviceLabel = uiState.config.deviceLabel,
                        filters = uiState.config.filters,
                        onEditFiltersClick = { showFilterDialog = true }
                    )
                }

                item(key = "voice_json_manage") {
                    VoiceConfigFileCard(
                        isCustomized = uiState.isCustomized,
                        onExportClick = onExportClick,
                        onImportClick = onImportClick,
                        onViewRawJsonClick = { rawJsonForDialog = onLoadRawJson() },
                        onResetClick = { showResetConfirmDialog = true }
                    )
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
private fun VoiceTopBar(
    enabledCount: Int,
    totalCount: Int,
    isCustomized: Boolean,
    onNavigateBack: () -> Unit,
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
                    .padding(start = 4.dp, end = 16.dp, top = 10.dp, bottom = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                IconButton(onClick = onNavigateBack) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                        contentDescription = "返回",
                        tint = MaterialTheme.colorScheme.onSurface
                    )
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "语音中心",
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = "小爱指令规则配置与 VAD 策略",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                Surface(
                    shape = RoundedCornerShape(999.dp),
                    color = if (isCustomized) StatusSuccessContainer else MaterialTheme.colorScheme.surfaceVariant,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
                ) {
                    Text(
                        text = "$enabledCount/$totalCount 启用",
                        style = MaterialTheme.typography.labelMedium,
                        color = if (isCustomized) StatusSuccess else MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                    )
                }
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        }
    }
}

@Composable
private fun VoiceFeedbackBanner(
    message: String,
    isError: Boolean,
    version: Long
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
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(containerColor = containerColor),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = message,
                style = MaterialTheme.typography.bodySmall,
                color = textColor,
                modifier = Modifier.weight(1f)
            )
            if (version > 0L) {
                TelemetryBadge(label = "v$version", monospace = true)
            }
        }
    }
}

@Composable
private fun VoiceTestSandboxCard(
    testQuery: String,
    simulationResult: VoiceCommandEngine.ParseSimulationResult?,
    onTestQueryChange: (String) -> Unit
) {
    SectionCard(
        title = "指令解析试测",
        subtitle = "输入口语文本，实时预览当前配置会下发给灯具的指令与 MiBLE 帧"
    ) {
        OutlinedTextField(
            value = testQuery,
            onValueChange = onTestQueryChange,
            label = { Text("例如：卧室灯调到夜光模式 / 我要看电影") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth()
        )
        if (simulationResult != null) {
            Spacer(modifier = Modifier.height(10.dp))
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = MaterialTheme.colorScheme.surfaceVariant,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    if (simulationResult.commands.isEmpty()) {
                        Text(
                            text = "未拦截：${simulationResult.blockedReason ?: "直通小爱"}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    } else {
                        Text(
                            text = "命中规则：${simulationResult.matchedRuleNames.joinToString(" -> ")}",
                            style = MaterialTheme.typography.labelMedium,
                            color = StatusSuccess,
                            fontWeight = FontWeight.SemiBold
                        )
                        simulationResult.commands.forEachIndexed { idx, cmd ->
                            val hex = BridgeProtocol.resolveCommand(
                                cmd = cmd.cmd,
                                value = cmd.value,
                                siid = cmd.siid,
                                piid = cmd.piid,
                                pmLen = cmd.pmLen,
                                opCode = cmd.opCode
                            )?.let { BridgeProtocol.toHex(it.toBytes()) }.orEmpty()
                            val turnOnTag = if (cmd.turnOnFirst) " [先开灯]" else ""
                            Text(
                                text = "${idx + 1}. ${cmd.cmd}(val=${cmd.value})$turnOnTag  [$hex]",
                                style = MaterialTheme.typography.bodySmall,
                                fontFamily = FontFamily.Monospace,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                        }
                        Text(
                            text = "播报：${simulationResult.combinedReply}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun RulesToolbarCard(
    selectedFilter: VoiceRuleFilter,
    searchQuery: String,
    filteredCount: Int,
    onCreateRuleClick: () -> Unit,
    onFilterSelect: (VoiceRuleFilter) -> Unit,
    onSearchQueryChange: (String) -> Unit
) {
    SectionCard(
        title = "语音指令规则 ($filteredCount)",
        subtitle = "支持修改/停用内置指令、新增自定义单动作或组合宏指令"
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            OutlinedTextField(
                value = searchQuery,
                onValueChange = onSearchQueryChange,
                label = { Text("搜索名称/触发词") },
                singleLine = true,
                modifier = Modifier.weight(1f)
            )
            Button(
                onClick = onCreateRuleClick,
                modifier = Modifier.heightIn(min = 52.dp),
                shape = RoundedCornerShape(12.dp)
            ) {
                Icon(imageVector = Icons.Filled.Add, contentDescription = null)
                Text(text = "新增", modifier = Modifier.padding(start = 4.dp))
            }
        }
        Spacer(modifier = Modifier.height(10.dp))
        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            items(VoiceRuleFilter.entries) { filter ->
                FilterChip(
                    selected = selectedFilter == filter,
                    onClick = { onFilterSelect(filter) },
                    label = { Text(filter.label) },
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
private fun VoiceRuleItemCard(
    rule: VoiceCommandRule,
    deviceLabel: String,
    onToggleEnabled: (Boolean) -> Unit,
    onEditClick: () -> Unit,
    onDeleteClick: () -> Unit
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = rule.name,
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        TelemetryBadge(label = if (rule.builtin) "内置" else "自定义")
                        if (!rule.requireLampRef) {
                            TelemetryBadge(label = "免灯字")
                        }
                        if (rule.matchType != VoiceMatchType.CONTAINS) {
                            TelemetryBadge(label = rule.matchType.name)
                        }
                    }
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = "触发词：${rule.triggers.joinToString("、")}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = "动作：${rule.actions.joinToString(" → ") { it.summaryLabel() }} · 播报：${rule.effectiveReplyText(deviceLabel)}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.primary,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                Switch(
                    checked = rule.enabled,
                    onCheckedChange = onToggleEnabled
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End
            ) {
                TextButton(onClick = onEditClick) {
                    Icon(
                        imageVector = Icons.Filled.Edit,
                        contentDescription = null,
                        modifier = Modifier.padding(end = 4.dp)
                    )
                    Text("编辑")
                }
                if (!rule.builtin) {
                    TextButton(onClick = onDeleteClick) {
                        Icon(
                            imageVector = Icons.Filled.Delete,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.error,
                            modifier = Modifier.padding(end = 4.dp)
                        )
                        Text("删除", color = MaterialTheme.colorScheme.error)
                    }
                }
            }
        }
    }
}

@Composable
private fun VoiceFiltersCard(
    deviceLabel: String,
    filters: VoiceFilterConfig,
    onEditFiltersClick: () -> Unit
) {
    SectionCard(
        title = "触发词与屏蔽词表",
        subtitle = "控制哪些词归为灯具指令、哪些非灯具/问答/其他房间词原样直通"
    ) {
        Text(
            text = "设备称呼：$deviceLabel · 本房间：${filters.homeRoomKeyword.ifBlank { "未设" }}\n" +
                "灯具词 ${filters.lampKeywords.size} · 免灯色温词 ${filters.standaloneColorTempTriggers.size} · " +
                "非灯具屏蔽 ${filters.nonLampKeywords.size} · 问答屏蔽 ${filters.questionKeywords.size}",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(modifier = Modifier.height(10.dp))
        OutlinedButton(
            onClick = onEditFiltersClick,
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp),
            shape = RoundedCornerShape(12.dp),
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
        ) {
            Text("编辑词表与设备称呼")
        }
    }
}

@Composable
private fun VoiceConfigFileCard(
    isCustomized: Boolean,
    onExportClick: () -> Unit,
    onImportClick: () -> Unit,
    onViewRawJsonClick: () -> Unit,
    onResetClick: () -> Unit
) {
    SectionCard(
        title = "配置文件管理 (.json)",
        subtitle = if (isCustomized) {
            "当前正在使用已定制配置；支持导出备份、从本地导入或查看原始 JSON"
        } else {
            "当前使用内置默认模板；修改任一规则后将自动生成用户配置文件"
        }
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OutlinedButton(
                    onClick = onExportClick,
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp),
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Text("导出 JSON")
                }
                OutlinedButton(
                    onClick = onImportClick,
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp),
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Text("导入 JSON")
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OutlinedButton(
                    onClick = onViewRawJsonClick,
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp),
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Text("查看/编辑 JSON")
                }
                OutlinedButton(
                    onClick = onResetClick,
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp),
                    shape = RoundedCornerShape(12.dp),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.error)
                ) {
                    Text("恢复默认", color = MaterialTheme.colorScheme.error)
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

        val rows = VoicePresets.vadPresets.chunked(2)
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

@Preview(name = "VoiceScreen Dark", showBackground = true, backgroundColor = 0xFF0B0F17)
@Composable
private fun VoiceScreenPreview() {
    MijiaMeshBridgeTheme {
        VoiceScreen(
            uiState = VoiceUiState(),
            onNavigateBack = {},
            onTestQueryChange = {},
            onSearchQueryChange = {},
            onFilterSelect = {},
            onToggleRuleEnabled = { _, _ -> },
            onSaveRule = {},
            onDeleteRule = {},
            onResetSingleBuiltinRule = {},
            onSaveFilters = { _, _ -> },
            onLoadRawJson = { "{}" },
            onSaveRawJson = { _, _ -> },
            onExportClick = {},
            onImportClick = {},
            onResetAllToDefault = {},
            onVadPresetClick = {}
        )
    }
}
