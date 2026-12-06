package dev.devinknox.mijiameshbridge.voice.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import dev.devinknox.mijiameshbridge.BridgeProtocol
import dev.devinknox.mijiameshbridge.voice.model.VoiceActionSpec
import dev.devinknox.mijiameshbridge.voice.model.VoiceCommandConfigCodec
import dev.devinknox.mijiameshbridge.voice.model.VoiceCommandRule
import dev.devinknox.mijiameshbridge.voice.model.VoiceFilterConfig
import dev.devinknox.mijiameshbridge.voice.model.VoiceMatchType
import java.util.UUID

private data class CmdOption(val cmd: String, val label: String, val needsValue: Boolean, val hint: String)

private val CMD_OPTIONS = listOf(
    CmdOption("on", "开灯", false, ""),
    CmdOption("off", "关灯", false, ""),
    CmdOption("toggle", "切换开关", false, ""),
    CmdOption("brightness", "亮度(%)", true, "1..100"),
    CmdOption("colortemp", "色温(K)", true, "2700..6500"),
    CmdOption("mode", "模式(#)", true, "4日光 5月光 7温馨 8影院 9阅读 10电脑 11会客 12娱乐 13唤醒 14黄昏 15助眠"),
    CmdOption("scene", "情景(#)", true, "1..4"),
    CmdOption("brightness_up", "调亮", false, ""),
    CmdOption("brightness_down", "调暗", false, ""),
    CmdOption("colortemp_up", "调冷白", false, ""),
    CmdOption("colortemp_down", "调暖", false, ""),
    CmdOption("raw", "原始帧(raw)", true, "参数值，配合 siid/piid")
)

private data class EditableAction(
    val cmd: String = "on",
    val valueText: String = "0",
    val turnOnFirst: Boolean = false,
    val siidText: String = "2",
    val piidText: String = "1",
    val pmLenText: String = "1",
    val opCodeText: String = "2"
)

@Composable
internal fun RuleEditorDialog(
    initialRule: VoiceCommandRule?,
    onDismiss: () -> Unit,
    onSave: (VoiceCommandRule) -> Unit,
    onResetBuiltin: ((String) -> Unit)? = null
) {
    val isNew = initialRule == null
    val isBuiltin = initialRule?.builtin == true

    var nameInput by remember(initialRule) { mutableStateOf(initialRule?.name.orEmpty()) }
    var triggersInput by remember(initialRule) {
        mutableStateOf(initialRule?.triggers?.joinToString("，").orEmpty())
    }
    var matchType by remember(initialRule) {
        mutableStateOf(initialRule?.matchType ?: VoiceMatchType.CONTAINS)
    }
    var requireLampRef by remember(initialRule) {
        mutableStateOf(initialRule?.requireLampRef ?: false)
    }
    var priorityInput by remember(initialRule) {
        mutableStateOf(
            (initialRule?.priority ?: VoiceCommandRule.DEFAULT_CUSTOM_PRIORITY).toString()
        )
    }
    var replyTextInput by remember(initialRule) {
        mutableStateOf(initialRule?.replyText.orEmpty())
    }
    var actionDescInput by remember(initialRule) {
        mutableStateOf(initialRule?.actionDesc.orEmpty())
    }

    val actions = remember(initialRule) {
        mutableStateListOf<EditableAction>().apply {
            val src = initialRule?.actions.orEmpty()
            if (src.isEmpty()) {
                add(EditableAction(cmd = "brightness", valueText = "30", turnOnFirst = true))
            } else {
                src.forEach { a ->
                    add(
                        EditableAction(
                            cmd = a.cmd,
                            valueText = a.value.toString(),
                            turnOnFirst = a.turnOnFirst,
                            siidText = if (a.siid == 0) "2" else a.siid.toString(),
                            piidText = if (a.piid == 0) "1" else a.piid.toString(),
                            pmLenText = a.pmLen.toString(),
                            opCodeText = a.opCode.toString()
                        )
                    )
                }
            }
        }
    }

    var errorText by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                text = when {
                    isNew -> "新增语音指令"
                    isBuiltin -> "编辑内置指令 · ${initialRule?.name}"
                    else -> "编辑自定义指令"
                }
            )
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 480.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OutlinedTextField(
                    value = nameInput,
                    onValueChange = {
                        nameInput = it
                        errorText = null
                    },
                    label = { Text("指令名称") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )

                OutlinedTextField(
                    value = triggersInput,
                    onValueChange = {
                        triggersInput = it
                        errorText = null
                    },
                    label = { Text("触发词（多个用逗号、顿号或换行分隔）") },
                    minLines = 2,
                    maxLines = 4,
                    modifier = Modifier.fillMaxWidth()
                )

                Text(
                    text = "匹配方式",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    listOf(
                        VoiceMatchType.CONTAINS to "包含",
                        VoiceMatchType.EXACT to "精确",
                        VoiceMatchType.REGEX to "正则"
                    ).forEach { (type, label) ->
                        FilterChip(
                            selected = matchType == type,
                            onClick = {
                                matchType = type
                                errorText = null
                            },
                            label = { Text(label) },
                            modifier = Modifier.weight(1f)
                        )
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "必须包含“灯”等设备词才触发",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = if (requireLampRef) {
                                "更安全：避免误伤其他日常语音"
                            } else {
                                "免“灯”字直接触发（如“我要看电影”）"
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(
                        checked = requireLampRef,
                        onCheckedChange = { requireLampRef = it }
                    )
                }

                OutlinedTextField(
                    value = priorityInput,
                    onValueChange = { priorityInput = it },
                    label = { Text("优先级（数字越大越优先，自定义默认 200）") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.fillMaxWidth()
                )

                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "执行动作（支持多动作顺序组合）",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold
                    )
                    TextButton(
                        onClick = {
                            actions.add(EditableAction(cmd = "colortemp", valueText = "4500", turnOnFirst = false))
                        }
                    ) {
                        Text("+ 加动作")
                    }
                }

                actions.forEachIndexed { idx, act ->
                    val currentOpt = CMD_OPTIONS.firstOrNull { it.cmd == act.cmd } ?: CMD_OPTIONS.first()
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.surfaceVariant,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier.padding(10.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "动作 ${idx + 1}",
                                    style = MaterialTheme.typography.labelLarge,
                                    fontWeight = FontWeight.SemiBold
                                )
                                if (actions.size > 1) {
                                    TextButton(onClick = { actions.removeAt(idx) }) {
                                        Text("移除", color = MaterialTheme.colorScheme.error)
                                    }
                                }
                            }

                            LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                items(CMD_OPTIONS) { opt ->
                                    FilterChip(
                                        selected = act.cmd == opt.cmd,
                                        onClick = {
                                            val defaultVal = when (opt.cmd) {
                                                "brightness" -> "60"
                                                "colortemp" -> "4500"
                                                "mode" -> "5"
                                                "scene" -> "1"
                                                else -> "0"
                                            }
                                            val defaultOn = opt.cmd in setOf("brightness", "colortemp", "mode", "scene")
                                            actions[idx] = act.copy(
                                                cmd = opt.cmd,
                                                valueText = defaultVal,
                                                turnOnFirst = defaultOn
                                            )
                                            errorText = null
                                        },
                                        label = { Text(opt.label) }
                                    )
                                }
                            }

                            if (currentOpt.needsValue) {
                                OutlinedTextField(
                                    value = act.valueText,
                                    onValueChange = {
                                        actions[idx] = act.copy(valueText = it)
                                        errorText = null
                                    },
                                    label = { Text("参数值 (${currentOpt.hint})") },
                                    singleLine = true,
                                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                    modifier = Modifier.fillMaxWidth()
                                )
                            }

                            if (act.cmd == "raw") {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    OutlinedTextField(
                                        value = act.opCodeText,
                                        onValueChange = { actions[idx] = act.copy(opCodeText = it) },
                                        label = { Text("op") },
                                        singleLine = true,
                                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                        modifier = Modifier.weight(1f)
                                    )
                                    OutlinedTextField(
                                        value = act.siidText,
                                        onValueChange = { actions[idx] = act.copy(siidText = it) },
                                        label = { Text("siid") },
                                        singleLine = true,
                                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                        modifier = Modifier.weight(1f)
                                    )
                                    OutlinedTextField(
                                        value = act.piidText,
                                        onValueChange = { actions[idx] = act.copy(piidText = it) },
                                        label = { Text("piid") },
                                        singleLine = true,
                                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                        modifier = Modifier.weight(1f)
                                    )
                                    OutlinedTextField(
                                        value = act.pmLenText,
                                        onValueChange = { actions[idx] = act.copy(pmLenText = it) },
                                        label = { Text("len") },
                                        singleLine = true,
                                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                        modifier = Modifier.weight(1f)
                                    )
                                }
                            }

                            if (act.cmd !in setOf("on", "off", "toggle")) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Checkbox(
                                        checked = act.turnOnFirst,
                                        onCheckedChange = { checked ->
                                            actions[idx] = act.copy(turnOnFirst = checked)
                                        }
                                    )
                                    Text(
                                        text = "关灯时先自动开灯再执行此动作",
                                        style = MaterialTheme.typography.bodySmall
                                    )
                                }
                            }
                        }
                    }
                }

                OutlinedTextField(
                    value = replyTextInput,
                    onValueChange = { replyTextInput = it },
                    label = { Text("小爱播报文案（可选，留空自动生成）") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )

                OutlinedTextField(
                    value = actionDescInput,
                    onValueChange = { actionDescInput = it },
                    label = { Text("连句拼接短语（可选，如：切换到阅读模式）") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )

                if (errorText != null) {
                    Text(
                        text = errorText!!,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error
                    )
                }
            }
        },
        dismissButton = {
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                val builtinRuleId = initialRule?.takeIf { it.builtin }?.id
                if (builtinRuleId != null && onResetBuiltin != null) {
                    TextButton(onClick = { onResetBuiltin(builtinRuleId) }) {
                        Text("恢复此项默认")
                    }
                }
                TextButton(onClick = onDismiss) {
                    Text("取消")
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val name = nameInput.trim()
                    if (name.isEmpty()) {
                        errorText = "请填写指令名称"
                        return@Button
                    }
                    val triggers = triggersInput
                        .split(',', '，', '、', '\n', ';', '；')
                        .map { it.trim() }
                        .filter { it.isNotEmpty() }
                        .distinct()
                    if (triggers.isEmpty()) {
                        errorText = "至少需要一个触发词"
                        return@Button
                    }
                    if (matchType == VoiceMatchType.REGEX) {
                        for (pattern in triggers) {
                            val ok = runCatching { Regex(pattern) }.isSuccess
                            if (!ok) {
                                errorText = "正则表达式语法有误：$pattern"
                                return@Button
                            }
                        }
                    }
                    val priority = priorityInput.trim().toIntOrNull()
                        ?: initialRule?.priority
                        ?: VoiceCommandRule.DEFAULT_CUSTOM_PRIORITY

                    val builtActions = ArrayList<VoiceActionSpec>(actions.size)
                    for ((i, act) in actions.withIndex()) {
                        val valueInt = act.valueText.trim().toIntOrNull() ?: 0
                        val siidInt = act.siidText.trim().toIntOrNull() ?: 0
                        val piidInt = act.piidText.trim().toIntOrNull() ?: 0
                        val pmLenInt = act.pmLenText.trim().toIntOrNull() ?: 1
                        val opCodeInt = act.opCodeText.trim().toIntOrNull() ?: BridgeProtocol.OP_SET
                        val resolved = BridgeProtocol.resolveCommand(
                            cmd = act.cmd,
                            value = valueInt,
                            siid = siidInt,
                            piid = piidInt,
                            pmLen = pmLenInt,
                            opCode = opCodeInt
                        )
                        if (resolved == null) {
                            errorText = "动作 ${i + 1} 参数不合法"
                            return@Button
                        }
                        builtActions.add(
                            VoiceActionSpec(
                                cmd = act.cmd,
                                value = resolved.params,
                                turnOnFirst = act.turnOnFirst && act.cmd !in setOf("on", "off", "toggle"),
                                siid = if (act.cmd == "raw") siidInt else 0,
                                piid = if (act.cmd == "raw") piidInt else 0,
                                pmLen = if (act.cmd == "raw") pmLenInt else 1,
                                opCode = if (act.cmd == "raw") opCodeInt else BridgeProtocol.OP_SET
                            )
                        )
                    }

                    val ruleId = initialRule?.id ?: "custom_${UUID.randomUUID().toString().substring(0, 8)}"
                    onSave(
                        VoiceCommandRule(
                            id = ruleId,
                            name = name,
                            category = initialRule?.category ?: VoiceCommandRule.CATEGORY_CUSTOM,
                            enabled = initialRule?.enabled ?: true,
                            builtin = isBuiltin,
                            priority = priority,
                            matchType = matchType,
                            requireLampRef = requireLampRef,
                            triggers = triggers,
                            actions = builtActions,
                            replyText = replyTextInput.trim(),
                            actionDesc = actionDescInput.trim()
                        )
                    )
                }
            ) {
                Text("保存")
            }
        }
    )
}

@Composable
internal fun FilterKeywordsDialog(
    initialDeviceLabel: String,
    initialFilters: VoiceFilterConfig,
    onDismiss: () -> Unit,
    onSave: (deviceLabel: String, VoiceFilterConfig) -> Unit
) {
    fun join(list: List<String>) = list.joinToString("，")
    fun split(raw: String) = raw.split(',', '，', '、', '\n', ';', '；')
        .map { it.trim() }
        .filter { it.isNotEmpty() }
        .distinct()

    var deviceLabel by remember(initialDeviceLabel) { mutableStateOf(initialDeviceLabel) }
    var lampKeywords by remember(initialFilters) { mutableStateOf(join(initialFilters.lampKeywords)) }
    var standaloneCt by remember(initialFilters) { mutableStateOf(join(initialFilters.standaloneColorTempTriggers)) }
    var nonLampKeywords by remember(initialFilters) { mutableStateOf(join(initialFilters.nonLampKeywords)) }
    var questionKeywords by remember(initialFilters) { mutableStateOf(join(initialFilters.questionKeywords)) }
    var otherRoomKeywords by remember(initialFilters) { mutableStateOf(join(initialFilters.otherRoomKeywords)) }
    var homeRoomKeyword by remember(initialFilters) { mutableStateOf(initialFilters.homeRoomKeyword) }
    var cloudHints by remember(initialFilters) { mutableStateOf(join(initialFilters.cloudOfflineHints)) }
    var lightHints by remember(initialFilters) { mutableStateOf(join(initialFilters.lightingIntentHints)) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("编辑设备词与屏蔽词表") },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 460.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    text = "多个词用逗号、顿号或换行分隔；保存后立即生效。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                OutlinedTextField(
                    value = deviceLabel,
                    onValueChange = { deviceLabel = it },
                    label = { Text("默认播报设备名称（如：卧室灯）") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = homeRoomKeyword,
                    onValueChange = { homeRoomKeyword = it },
                    label = { Text("本房间名（包含该词时放过其他房间检查）") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = lampKeywords,
                    onValueChange = { lampKeywords = it },
                    label = { Text("灯具识别词（lampKeywords）") },
                    minLines = 2,
                    maxLines = 4,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = standaloneCt,
                    onValueChange = { standaloneCt = it },
                    label = { Text("免“灯”字色温触发词（standaloneColorTempTriggers）") },
                    minLines = 2,
                    maxLines = 4,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = nonLampKeywords,
                    onValueChange = { nonLampKeywords = it },
                    label = { Text("非灯具放行屏蔽词（nonLampKeywords）") },
                    minLines = 2,
                    maxLines = 4,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = questionKeywords,
                    onValueChange = { questionKeywords = it },
                    label = { Text("百科问答屏蔽词（questionKeywords）") },
                    minLines = 2,
                    maxLines = 3,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = otherRoomKeywords,
                    onValueChange = { otherRoomKeywords = it },
                    label = { Text("其他房间屏蔽词（otherRoomKeywords）") },
                    minLines = 2,
                    maxLines = 3,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = cloudHints,
                    onValueChange = { cloudHints = it },
                    label = { Text("云端离线兜底提示词（cloudOfflineHints）") },
                    minLines = 2,
                    maxLines = 3,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = lightHints,
                    onValueChange = { lightHints = it },
                    label = { Text("照明意图兜底提示词（lightingIntentHints）") },
                    minLines = 2,
                    maxLines = 3,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("取消") }
        },
        confirmButton = {
            Button(
                onClick = {
                    onSave(
                        deviceLabel,
                        VoiceFilterConfig(
                            nonLampKeywords = split(nonLampKeywords),
                            questionKeywords = split(questionKeywords),
                            otherRoomKeywords = split(otherRoomKeywords),
                            homeRoomKeyword = homeRoomKeyword.trim(),
                            lampKeywords = split(lampKeywords),
                            standaloneColorTempTriggers = split(standaloneCt),
                            cloudOfflineHints = split(cloudHints),
                            lightingIntentHints = split(lightHints)
                        )
                    )
                }
            ) {
                Text("保存词表")
            }
        }
    )
}

@Composable
internal fun RawJsonDialog(
    initialJson: String,
    onDismiss: () -> Unit,
    onSaveJson: (String) -> Unit
) {
    var jsonText by remember(initialJson) { mutableStateOf(initialJson) }
    var parseError by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("指令配置文件 (JSON)") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "可直接修改或粘贴 JSON 配置，保存前会自动校验格式与动作参数。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                OutlinedTextField(
                    value = jsonText,
                    onValueChange = {
                        jsonText = it
                        parseError = null
                    },
                    textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(340.dp)
                )
                if (parseError != null) {
                    Text(
                        text = parseError!!,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error
                    )
                }
            }
        },
        dismissButton = {
            OutlinedButton(onClick = onDismiss) { Text("取消") }
        },
        confirmButton = {
            Button(
                onClick = {
                    val checked = VoiceCommandConfigCodec.fromJsonString(jsonText)
                    if (checked.isFailure) {
                        parseError = checked.exceptionOrNull()?.message ?: "JSON 校验失败"
                        return@Button
                    }
                    onSaveJson(jsonText)
                }
            ) {
                Text("校验并保存")
            }
        }
    )
}

@Composable
internal fun ResetConfigConfirmDialog(
    onDismiss: () -> Unit,
    onConfirm: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("恢复默认指令配置？") },
        text = {
            Text(
                text = "将清空所有自定义规则以及对内置规则、词表的改动，并还原为内置默认模板。建议恢复前先导出备份。",
                style = MaterialTheme.typography.bodyMedium
            )
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("取消") }
        },
        confirmButton = {
            Button(onClick = onConfirm) { Text("确认恢复") }
        }
    )
}
