package dev.devinknox.mijiameshbridge.voice

import dev.devinknox.mijiameshbridge.BridgeProtocol
import dev.devinknox.mijiameshbridge.LampCommandParser
import dev.devinknox.mijiameshbridge.voice.model.VoiceCommandConfig
import dev.devinknox.mijiameshbridge.voice.model.VoiceCommandRule
import dev.devinknox.mijiameshbridge.voice.model.VoiceMatchType

/**
 * 配置驱动的语音指令解析引擎：
 * 结合用户可配置的词表与规则（支持单动作与多动作组合宏、CONTAINS/EXACT/REGEX、免“灯”字触发）
 * 以及动态数值解析内核（百分比亮度、2700K~6500K 开尔文、暖和度、双维度共享数值与多句拆分）。
 */
object VoiceCommandEngine {
    data class ParseSimulationResult(
        val query: String,
        val commands: List<LampCommandParser.ParsedLampCommand>,
        val matchedRuleNames: List<String>,
        val combinedReply: String,
        val blockedReason: String? = null
    )

    private val WARMTH_KEYWORDS = listOf("暖和度", "暖度", "温暖度", "黄度")
    private val COLOR_TEMP_KEYWORDS = listOf("色温", "冷暖", "色度", "白度", "冷度") + WARMTH_KEYWORDS
    private val DIMENSION_KEYWORDS = listOf("亮度", "色温", "暖和度", "暖度", "温暖度", "冷暖")
    private val BASE_EMBEDDED_DIM_ACTIONS = listOf("打开", "开启", "开灯", "点亮", "亮灯", "模式", "情景")
    private val BASE_EMBEDDED_OPEN_VERBS = listOf("打开", "开启", "开灯", "点亮", "亮灯")

    private val SHARED_BRIGHT_FIRST_REGEX = Regex(
        """(亮度)\s*(?:和|与|跟)\s*(色温|暖和度|暖度|温暖度)\s*(都?(?:调成|调到|调至|设为|调高|调低|提高|降低|最)[^，,。、；;！？!?]+)"""
    )
    private val SHARED_CT_FIRST_REGEX = Regex(
        """(色温|暖和度|暖度|温暖度)\s*(?:和|与|跟)\s*(亮度)\s*(都?(?:调成|调到|调至|设为|调高|调低|提高|降低|最)[^，,。、；;！？!?]+)"""
    )
    private val ABSOLUTE_GOAL_AFTER_REL_VERB_REGEX = Regex(
        """(?:调高|提高|升高|调大|增加|调低|降低|调小|减小|减少)\s*(?:到|成|至|为)"""
    )

    private val EXPLICIT_MULTI_SPLIT_REGEX = Regex(
        """[，,。、；;！？!?\s]+|(?<=.)(?:并且|然后|同时|而且|以及|接着|顺便|再把|再将|并把|并将|再|并|(?<!暖)和(?=(?:把|将)?(?:亮度|色温|暖和度|暖度|温暖度|冷暖|调|开|关|切|换|设)))"""
    )
    private val EMBEDDED_DIMENSION_REGEX = Regex(
        """(?:把|将)?(?:亮度|色温|暖和度|暖度|温暖度|冷暖)"""
    )
    private val EMBEDDED_ACTION_VERB_REGEX = Regex(
        """(?:调成|调到|调至|调亮|调暗|调暖|调冷|调白|换成|切换|改成)"""
    )
    private val CLAUSE_END_CHARS = setOf(
        '0', '1', '2', '3', '4', '5', '6', '7', '8', '9',
        '%', 'k', '开', '零', '一', '二', '两', '三', '四', '五', '六', '七', '八', '九', '十', '百', '半',
        '高', '低', '亮', '暗', '暖', '冷', '白', '黄', '光', '些', '点', '下', '式'
    )

    private val ABSOLUTE_COMMANDS = setOf("on", "off", "brightness", "colortemp", "mode", "scene")

    private val KELVIN_NUM_REGEX = Regex("""(2[7-9]\d{2}|[3-5]\d{3}|6[0-5]\d{2})\s*[k开]?""")
    private val ANY_FOUR_DIGIT_KELVIN_REGEX = Regex("""(\d{4})\s*[k开]?""")
    private val CHINESE_KELVIN_REGEX = Regex("""([二两三四五六])千([一二三四五六七八九])?(?:百)?""")
    private val EXPLICIT_PERCENT_REGEX = Regex("""(\d{1,3})\s*%""")
    private val PREFIXED_DIGIT_REGEX = Regex("""(?:百分之|调到|调成|调至|设为|为)\s*(\d{1,3})""")
    private val PREFIXED_CN_REGEX = Regex("""(?:百分之|(?:调到|调成|调至|设为|为)(?!\s*百分))\s*([零一二两三四五六七八九十百半]+)""")
    private val FALLBACK_NUM_REGEX = Regex("""(\d{1,3})""")
    private val RELATIVE_FILLER_REGEX = Regex("""(一点|一些|一下|稍微|微调)""")

    fun hasCloudOfflineHint(cloudJson: String?, config: VoiceCommandConfig): Boolean {
        return !cloudJson.isNullOrEmpty() &&
            config.filters.cloudOfflineHints.any { hint ->
                hint.isNotEmpty() && cloudJson.contains(hint)
            }
    }

    fun parseAll(
        query: String?,
        cloudJson: String?,
        config: VoiceCommandConfig
    ): List<LampCommandParser.ParsedLampCommand> {
        return simulate(query, cloudJson, config).commands
    }

    fun simulate(
        query: String?,
        cloudJson: String?,
        config: VoiceCommandConfig
    ): ParseSimulationResult {
        val rawQuery = query?.trim().orEmpty()
        val q = rawQuery.lowercase().takeIf { it.isNotEmpty() }
            ?: return ParseSimulationResult(rawQuery, emptyList(), emptyList(), "", "指令文本为空")

        val filters = config.filters
        val matchedNonLamp = filters.nonLampKeywords.firstOrNull { it.isNotEmpty() && q.contains(it.lowercase()) }
        if (matchedNonLamp != null) {
            return ParseSimulationResult(rawQuery, emptyList(), emptyList(), "", "命中非灯具屏蔽词「$matchedNonLamp」")
        }
        val matchedQuestion = filters.questionKeywords.firstOrNull { it.isNotEmpty() && q.contains(it.lowercase()) }
        if (matchedQuestion != null) {
            return ParseSimulationResult(rawQuery, emptyList(), emptyList(), "", "命中百科/问答屏蔽词「$matchedQuestion」")
        }
        val homeRoom = filters.homeRoomKeyword.trim().lowercase()
        val matchedOtherRoom = filters.otherRoomKeywords.firstOrNull { it.isNotEmpty() && q.contains(it.lowercase()) }
        if (matchedOtherRoom != null && (homeRoom.isEmpty() || !q.contains(homeRoom))) {
            return ParseSimulationResult(rawQuery, emptyList(), emptyList(), "", "命中其他房间「$matchedOtherRoom」")
        }

        val enabledRules = config.rules
            .filter { it.enabled }
            .sortedByDescending { it.priority }

        val customRules = enabledRules.filter { !it.builtin }
        val builtinRules = enabledRules.filter { it.builtin }
        val builtinById = builtinRules.associateBy { it.id }

        val hasLampRef = filters.lampKeywords.any { it.isNotEmpty() && q.contains(it.lowercase()) }
        val hasStandaloneColorTemp = filters.standaloneColorTempTriggers.any {
            it.isNotEmpty() && q.contains(it.lowercase())
        }
        val hasCloudOfflineHint = hasCloudOfflineHint(cloudJson, config) &&
            filters.lightingIntentHints.any { it.isNotEmpty() && q.contains(it.lowercase()) }
        val hasDirectRuleMatch = enabledRules.any { !it.requireLampRef && matchesRule(it, q) }

        if (!hasLampRef && !hasStandaloneColorTemp && !hasCloudOfflineHint && !hasDirectRuleMatch) {
            return ParseSimulationResult(
                rawQuery,
                emptyList(),
                emptyList(),
                "",
                "未包含灯具关键词、独立色温触发词或免灯字规则触发词，直通小爱原生处理"
            )
        }

        val qNorm = q.replace("色温灯", "灯")
        val hasDimensionKeyword = DIMENSION_KEYWORDS.any { qNorm.contains(it) }
        val hasExplicitSplit = EXPLICIT_MULTI_SPLIT_REGEX.containsMatchIn(qNorm)

        // 1. 全句级自定义规则（如自定义组合宏或带连接词/正则的完整短语）优先匹配
        val wholeCustomRule = customRules.firstOrNull { rule ->
            (!rule.requireLampRef || hasLampRef || hasStandaloneColorTemp || hasCloudOfflineHint) &&
                matchesRule(rule, qNorm) &&
                (!hasExplicitSplit || rule.matchType != VoiceMatchType.CONTAINS ||
                    rule.triggers.any { EXPLICIT_MULTI_SPLIT_REGEX.containsMatchIn(it.lowercase()) })
        }
        if (wholeCustomRule != null) {
            val cmds = normalizeCommands(expandRuleToCommands(wholeCustomRule, config.deviceLabel))
            val reply = formatCombinedReply(cmds, config.deviceLabel)
            return ParseSimulationResult(rawQuery, cmds, listOf(wholeCustomRule.name), reply, null)
        }

        // 2. 单一明确关灯意图优先处理（如“关闭夜灯”、“关闭夜光模式”、“把卧室灯关了”）
        val offRule = builtinById["builtin_off"]
            ?: builtinRules.firstOrNull { it.category == VoiceCommandRule.CATEGORY_POWER && it.actions.any { a -> a.cmd == "off" } }
        if (offRule != null &&
            matchesRule(offRule, qNorm) &&
            !hasExplicitSplit &&
            !hasDimensionKeyword
        ) {
            val cmds = normalizeCommands(expandRuleToCommands(offRule, config.deviceLabel))
            val reply = formatCombinedReply(cmds, config.deviceLabel)
            return ParseSimulationResult(rawQuery, cmds, listOf(offRule.name), reply, null)
        }

        val onTriggers = (builtinById["builtin_on"]?.triggers ?: emptyList()).map { it.lowercase() }
        val embeddedDimActions = (BASE_EMBEDDED_DIM_ACTIONS + onTriggers).distinct()
        val embeddedOpenVerbs = (BASE_EMBEDDED_OPEN_VERBS + onTriggers).distinct()

        val expanded = expandSharedDimensionPair(qNorm)
        val clauses = splitClauses(expanded, embeddedDimActions, embeddedOpenVerbs)

        val matchedNames = LinkedHashSet<String>()
        val rawCommands = ArrayList<LampCommandParser.ParsedLampCommand>()
        for (clause in clauses) {
            val clauseCmds = parseSingleClause(
                clause = clause,
                config = config,
                customRules = customRules,
                builtinRules = builtinRules,
                builtinById = builtinById,
                hasLampRef = hasLampRef,
                hasStandaloneColorTemp = hasStandaloneColorTemp,
                hasCloudOfflineHint = hasCloudOfflineHint
            )
            if (clauseCmds.isNotEmpty()) {
                rawCommands.addAll(clauseCmds)
                clauseCmds.forEach { if (it.ruleName.isNotBlank()) matchedNames.add(it.ruleName) }
            }
        }

        if (rawCommands.isEmpty() && clauses.size > 1) {
            val wholeCmds = parseSingleClause(
                clause = expanded,
                config = config,
                customRules = customRules,
                builtinRules = builtinRules,
                builtinById = builtinById,
                hasLampRef = hasLampRef,
                hasStandaloneColorTemp = hasStandaloneColorTemp,
                hasCloudOfflineHint = hasCloudOfflineHint
            )
            if (wholeCmds.isNotEmpty()) {
                rawCommands.addAll(wholeCmds)
                wholeCmds.forEach { if (it.ruleName.isNotBlank()) matchedNames.add(it.ruleName) }
            }
        }

        if (rawCommands.isEmpty()) {
            return ParseSimulationResult(rawQuery, emptyList(), emptyList(), "", "未匹配到可执行的灯具指令")
        }

        val normalized = normalizeCommands(rawCommands)
        val reply = formatCombinedReply(normalized, config.deviceLabel)
        return ParseSimulationResult(rawQuery, normalized, matchedNames.toList(), reply, null)
    }

    fun formatCombinedReply(
        commands: List<LampCommandParser.ParsedLampCommand>,
        deviceLabel: String = VoiceCommandConfig.DEFAULT_DEVICE_LABEL
    ): String {
        if (commands.isEmpty()) return ""
        val firstOverride = commands.first().ruleReplyOverride.trim()
        if (firstOverride.isNotEmpty() &&
            commands.all { it.ruleReplyOverride == commands.first().ruleReplyOverride }
        ) {
            return firstOverride
        }
        if (commands.size == 1) return commands[0].replyText
        val label = deviceLabel.ifBlank { VoiceCommandConfig.DEFAULT_DEVICE_LABEL }
        return if (commands[0].cmd == "on") {
            "好的，已打开${label}，" + commands.drop(1).joinToString("，") { it.actionDesc }
        } else {
            "好的，已将${label}" + commands.joinToString("，") { it.actionDesc }
        }
    }

    private fun parseSingleClause(
        clause: String,
        config: VoiceCommandConfig,
        customRules: List<VoiceCommandRule>,
        builtinRules: List<VoiceCommandRule>,
        builtinById: Map<String, VoiceCommandRule>,
        hasLampRef: Boolean,
        hasStandaloneColorTemp: Boolean,
        hasCloudOfflineHint: Boolean
    ): List<LampCommandParser.ParsedLampCommand> {
        if (clause.isEmpty()) return emptyList()
        val deviceLabel = config.deviceLabel

        // 0a. 用户自定义规则优先
        val matchedCustom = customRules.firstOrNull { rule ->
            (!rule.requireLampRef || hasLampRef || hasStandaloneColorTemp || hasCloudOfflineHint) &&
                matchesRule(rule, clause)
        }
        if (matchedCustom != null) {
            return expandRuleToCommands(matchedCustom, deviceLabel)
        }

        // 0b. 内置关灯规则优先于模式/情景名（如“关闭夜灯”）
        val offRule = builtinById["builtin_off"]
        if (offRule != null && matchesRule(offRule, clause)) {
            return expandRuleToCommands(offRule, deviceLabel)
        }

        // 1. 内置预设灯光模式与情景
        val modeOrSceneRule = builtinRules.firstOrNull { rule ->
            (rule.category == VoiceCommandRule.CATEGORY_MODE ||
                rule.category == VoiceCommandRule.CATEGORY_SCENE) &&
                matchesRule(rule, clause)
        }
        if (modeOrSceneRule != null) {
            return expandRuleToCommands(modeOrSceneRule, deviceLabel)
        }

        val isWarmth = WARMTH_KEYWORDS.any { clause.contains(it) }
        val matchedCtKw = COLOR_TEMP_KEYWORDS.firstOrNull { clause.contains(it) }
        val hasColorTempKeyword = matchedCtKw != null

        // 2. 色温解析（显式数值 / 相对调节 / 极值 / 百分比 / 预设光色）
        parseColorTemperature(
            qNorm = clause,
            isWarmth = isWarmth,
            matchedCtKw = matchedCtKw,
            deviceLabel = deviceLabel,
            builtinRules = builtinRules,
            builtinById = builtinById
        )?.let { return it }

        // 3. 亮度解析（防止“调亮一点”/“降低百分之十”被误判为绝对百分比）
        if (!hasColorTempKeyword || clause.contains("亮度")) {
            val hasAbsoluteGoalAfterRelVerb = ABSOLUTE_GOAL_AFTER_REL_VERB_REGEX.containsMatchIn(clause)
            if (!hasAbsoluteGoalAfterRelVerb) {
                builtinById["bright_up"]?.takeIf { matchesRule(it, clause) }?.let {
                    return expandRuleToCommands(it, deviceLabel)
                }
                builtinById["bright_down"]?.takeIf { matchesRule(it, clause) }?.let {
                    return expandRuleToCommands(it, deviceLabel)
                }
            }

            builtinById["bright_max"]?.takeIf { matchesRule(it, clause) }?.let {
                return expandRuleToCommands(it, deviceLabel)
            }
            builtinById["bright_min"]?.takeIf { rule ->
                rule.triggers.any { t ->
                    val trig = t.trim().lowercase()
                    if (trig.isEmpty() || !clause.contains(trig)) return@any false
                    if (trig == "最低") !hasColorTempKeyword else true
                }
            }?.let {
                return expandRuleToCommands(it, deviceLabel)
            }

            if (clause.contains("亮度") || clause.contains("调到") || clause.contains("调成") ||
                clause.contains("调至") || clause.contains("%")
            ) {
                extractPercentValue(clause, minVal = 1)?.let { pct ->
                    return listOf(
                        LampCommandParser.ParsedLampCommand(
                            cmd = "brightness",
                            value = pct,
                            turnOnFirst = true,
                            replyText = "好的，已将${deviceLabel}亮度调至${pct}%",
                            actionDesc = "亮度调至${pct}%",
                            ruleName = "动态亮度百分比"
                        )
                    )
                }
            }

            if (clause.contains("亮度") && !hasColorTempKeyword && !hasAbsoluteGoalAfterRelVerb) {
                if (listOf("提高", "调高", "升高", "调大", "增加").any { clause.contains(it) }) {
                    val upRule = builtinById["bright_up"]
                    return if (upRule != null) {
                        expandRuleToCommands(upRule, deviceLabel)
                    } else {
                        listOf(
                            LampCommandParser.ParsedLampCommand(
                                "brightness_up", 0, false, "好的，已调亮${deviceLabel}", "调亮", ruleName = "动态亮度增加"
                            )
                        )
                    }
                }
                if (listOf("降低", "调低", "调小", "减少", "减小").any { clause.contains(it) }) {
                    val downRule = builtinById["bright_down"]
                    return if (downRule != null) {
                        expandRuleToCommands(downRule, deviceLabel)
                    } else {
                        listOf(
                            LampCommandParser.ParsedLampCommand(
                                "brightness_down", 0, false, "好的，已调暗${deviceLabel}", "调暗", ruleName = "动态亮度降低"
                            )
                        )
                    }
                }
            }
        }

        // 4. 开灯 / 状态切换
        val powerRule = builtinRules.firstOrNull { rule ->
            rule.category == VoiceCommandRule.CATEGORY_POWER &&
                rule.id != "builtin_off" &&
                matchesRule(rule, clause)
        }
        if (powerRule != null) {
            return expandRuleToCommands(powerRule, deviceLabel)
        }

        // 5. 其他未归类的已启用内置规则兜底
        val fallbackBuiltin = builtinRules.firstOrNull { rule ->
            rule.category !in BUILTIN_HANDLED_CATEGORIES && matchesRule(rule, clause)
        }
        if (fallbackBuiltin != null) {
            return expandRuleToCommands(fallbackBuiltin, deviceLabel)
        }

        return emptyList()
    }

    private fun parseColorTemperature(
        qNorm: String,
        isWarmth: Boolean,
        matchedCtKw: String?,
        deviceLabel: String,
        builtinRules: List<VoiceCommandRule>,
        builtinById: Map<String, VoiceCommandRule>
    ): List<LampCommandParser.ParsedLampCommand>? {
        val hasColorTempKeyword = matchedCtKw != null

        // 2a. 显式开尔文数值
        val explicitKelvin = KELVIN_NUM_REGEX.find(qNorm)?.groupValues?.getOrNull(1)?.toIntOrNull()
            ?: if (hasColorTempKeyword) {
                ANY_FOUR_DIGIT_KELVIN_REGEX.find(qNorm)?.groupValues?.getOrNull(1)?.toIntOrNull()
            } else {
                null
            }
            ?: if (hasColorTempKeyword || qNorm.contains("千")) {
                parseChineseKelvin(qNorm)
            } else {
                null
            }
        if (explicitKelvin != null) {
            val kelvin = explicitKelvin.coerceIn(2700, 6500)
            return listOf(
                LampCommandParser.ParsedLampCommand(
                    cmd = "colortemp",
                    value = kelvin,
                    turnOnFirst = true,
                    replyText = "好的，已将${deviceLabel}色温调至${kelvin}K",
                    actionDesc = "色温调至${kelvin}K",
                    ruleName = "动态色温K值"
                )
            )
        }

        // 2b. 相对色温调节（包含配置化词汇与上下文“高/低”判断）
        builtinById["ct_warmer"]?.takeIf { matchesRule(it, qNorm) }?.let {
            return expandRuleToCommands(it, deviceLabel)
        }
        builtinById["ct_cooler"]?.takeIf { matchesRule(it, qNorm) }?.let {
            return expandRuleToCommands(it, deviceLabel)
        }
        if (isWarmth) {
            if (listOf("调高", "高一点", "升高", "加一点", "大一点", "调大", "提高").any { qNorm.contains(it) }) {
                return listOf(
                    LampCommandParser.ParsedLampCommand(
                        "colortemp_down", 0, false, "好的，已将${deviceLabel}调暖一些", "调暖一些", ruleName = "暖和度调高"
                    )
                )
            }
            if (listOf("调低", "低一点", "降低", "减一点", "小一点", "调小").any { qNorm.contains(it) }) {
                return listOf(
                    LampCommandParser.ParsedLampCommand(
                        "colortemp_up", 0, false, "好的，已将${deviceLabel}调冷白一些", "调冷白一些", ruleName = "暖和度调低"
                    )
                )
            }
        } else if (hasColorTempKeyword) {
            if (listOf("调高", "高一点", "升高", "加一点", "大一点", "调大", "提高").any { qNorm.contains(it) }) {
                return listOf(
                    LampCommandParser.ParsedLampCommand(
                        "colortemp_up", 0, false, "好的，已将${deviceLabel}调冷白一些", "调冷白一些", ruleName = "色温调高"
                    )
                )
            }
            if (listOf("调低", "低一点", "降低", "减一点", "小一点", "调小").any { qNorm.contains(it) }) {
                return listOf(
                    LampCommandParser.ParsedLampCommand(
                        "colortemp_down", 0, false, "好的，已将${deviceLabel}调暖一些", "调暖一些", ruleName = "色温调低"
                    )
                )
            }
        }

        // 2c. 色温极值
        builtinById["ct_warmest"]?.takeIf { matchesRule(it, qNorm) }?.let {
            return expandRuleToCommands(it, deviceLabel)
        }
        builtinById["ct_coolest"]?.takeIf { matchesRule(it, qNorm) }?.let {
            return expandRuleToCommands(it, deviceLabel)
        }
        if (isWarmth) {
            if (listOf("最高", "最大").any { qNorm.contains(it) }) {
                return listOf(
                    LampCommandParser.ParsedLampCommand(
                        "colortemp", 2700, true, "好的，已将${deviceLabel}调至最暖", "调至最暖", ruleName = "暖和度极值"
                    )
                )
            }
            if (listOf("最低", "最小").any { qNorm.contains(it) }) {
                return listOf(
                    LampCommandParser.ParsedLampCommand(
                        "colortemp", 6500, true, "好的，已将${deviceLabel}调至最白", "调至最白", ruleName = "暖和度极值"
                    )
                )
            }
        } else if (hasColorTempKeyword) {
            if (listOf("最高", "最大").any { qNorm.contains(it) }) {
                return listOf(
                    LampCommandParser.ParsedLampCommand(
                        "colortemp", 6500, true, "好的，已将${deviceLabel}色温调至最高", "色温调至最高", ruleName = "色温极值"
                    )
                )
            }
            if (listOf("最低", "最小").any { qNorm.contains(it) }) {
                return listOf(
                    LampCommandParser.ParsedLampCommand(
                        "colortemp", 2700, true, "好的，已将${deviceLabel}色温调至最低", "色温调至最低", ruleName = "色温极值"
                    )
                )
            }
        }

        // 2d. 色温 / 暖和度百分比
        if (matchedCtKw != null) {
            val tail = qNorm.substringAfter(matchedCtKw)
            val pct = extractPercentValue(tail, minVal = 0) ?: extractPercentValue(qNorm, minVal = 0)
            if (pct != null) {
                return if (isWarmth) {
                    val kelvin = (6500 - pct * 38).coerceIn(2700, 6500)
                    listOf(
                        LampCommandParser.ParsedLampCommand(
                            cmd = "colortemp",
                            value = kelvin,
                            turnOnFirst = true,
                            replyText = "好的，已将${deviceLabel}暖和度调至${pct}%（${kelvin}K）",
                            actionDesc = "暖和度调至${pct}%（${kelvin}K）",
                            ruleName = "动态暖和度百分比"
                        )
                    )
                } else {
                    val kelvin = (2700 + pct * 38).coerceIn(2700, 6500)
                    listOf(
                        LampCommandParser.ParsedLampCommand(
                            cmd = "colortemp",
                            value = kelvin,
                            turnOnFirst = true,
                            replyText = "好的，已将${deviceLabel}色温调至${pct}%（${kelvin}K）",
                            actionDesc = "色温调至${pct}%（${kelvin}K）",
                            ruleName = "动态色温百分比"
                        )
                    )
                }
            }
        }

        // 2e. 预设光色名称
        val colorPresetRule = builtinRules.firstOrNull {
            it.category == VoiceCommandRule.CATEGORY_COLOR_PRESET && matchesRule(it, qNorm)
        }
        if (colorPresetRule != null) {
            return expandRuleToCommands(colorPresetRule, deviceLabel)
        }

        return null
    }

    private fun expandRuleToCommands(
        rule: VoiceCommandRule,
        deviceLabel: String
    ): List<LampCommandParser.ParsedLampCommand> {
        val reply = rule.effectiveReplyText(deviceLabel)
        val desc = rule.effectiveActionDesc()
        val isMultiCustom = !rule.builtin && rule.actions.size > 1 && rule.replyText.isNotBlank()
        return rule.actions.mapIndexed { idx, action ->
            LampCommandParser.ParsedLampCommand(
                cmd = action.cmd,
                value = action.value,
                turnOnFirst = action.turnOnFirst,
                replyText = reply,
                actionDesc = if (idx == 0) desc else action.summaryLabel(),
                siid = action.siid,
                piid = action.piid,
                pmLen = action.pmLen,
                opCode = action.opCode,
                ruleName = rule.name,
                ruleReplyOverride = if (isMultiCustom) rule.replyText.trim() else ""
            )
        }
    }

    private fun matchesRule(rule: VoiceCommandRule, text: String): Boolean {
        return rule.triggers.any { rawTrigger ->
            val t = rawTrigger.trim()
            if (t.isEmpty()) return@any false
            when (rule.matchType) {
                VoiceMatchType.CONTAINS -> text.contains(t.lowercase())
                VoiceMatchType.EXACT -> text.trim() == t.lowercase()
                VoiceMatchType.REGEX -> runCatching {
                    Regex(t, RegexOption.IGNORE_CASE).containsMatchIn(text)
                }.getOrDefault(false)
            }
        }
    }

    private fun expandSharedDimensionPair(qNorm: String): String {
        val replacePair: (MatchResult) -> CharSequence = { m ->
            val dim1 = m.groupValues[1]
            val dim2 = m.groupValues[2]
            val suffix = m.groupValues[3].removePrefix("都").trim()
            "$dim1$suffix，$dim2$suffix"
        }
        val pass1 = SHARED_BRIGHT_FIRST_REGEX.replace(qNorm, replacePair)
        return SHARED_CT_FIRST_REGEX.replace(pass1, replacePair)
    }

    private fun splitClauses(
        qNorm: String,
        embeddedDimActions: List<String>,
        embeddedOpenVerbs: List<String>
    ): List<String> {
        val stage1 = qNorm.split(EXPLICIT_MULTI_SPLIT_REGEX)
            .map { it.trim() }
            .filter { it.isNotEmpty() }

        val out = ArrayList<String>(stage1.size + 2)
        for (chunk in stage1) {
            splitImplicitBoundaries(chunk, out, embeddedDimActions, embeddedOpenVerbs)
        }
        return out
    }

    private fun splitImplicitBoundaries(
        chunk: String,
        out: MutableList<String>,
        embeddedDimActions: List<String>,
        embeddedOpenVerbs: List<String>
    ) {
        var remaining = chunk.trim()
        while (remaining.isNotEmpty()) {
            val splitIdx = findEarliestImplicitSplit(remaining, embeddedDimActions, embeddedOpenVerbs)
            if (splitIdx <= 0 || splitIdx >= remaining.length) {
                out.add(remaining)
                return
            }
            val left = remaining.substring(0, splitIdx).trim()
            val right = remaining.substring(splitIdx).trim()
            if (left.isNotEmpty()) {
                out.add(left)
            }
            remaining = right
        }
    }

    private fun findEarliestImplicitSplit(
        text: String,
        embeddedDimActions: List<String>,
        embeddedOpenVerbs: List<String>
    ): Int {
        var bestIdx = Int.MAX_VALUE

        for (match in EMBEDDED_DIMENSION_REGEX.findAll(text)) {
            val start = match.range.first
            val endExclusive = match.range.last + 1
            if (start <= 0 || endExclusive >= text.length) continue
            val prefix = text.substring(0, start)
            val prevChar = prefix.last()
            val canSplitAfterPrefix = prevChar in CLAUSE_END_CHARS ||
                (prevChar == '灯' && embeddedDimActions.any { prefix.contains(it) })
            if (canSplitAfterPrefix) {
                bestIdx = minOf(bestIdx, start)
                break
            }
        }

        for (match in EMBEDDED_ACTION_VERB_REGEX.findAll(text)) {
            val start = match.range.first
            if (start <= 0) continue
            val prefix = text.substring(0, start)
            val prevChar = prefix.last()
            val canSplitAfterPrefix = prevChar in CLAUSE_END_CHARS ||
                (prevChar == '灯' && embeddedOpenVerbs.any { prefix.contains(it) })
            if (canSplitAfterPrefix) {
                bestIdx = minOf(bestIdx, start)
                break
            }
        }

        return if (bestIdx == Int.MAX_VALUE) -1 else bestIdx
    }

    private fun normalizeCommands(
        raw: List<LampCommandParser.ParsedLampCommand>
    ): List<LampCommandParser.ParsedLampCommand> {
        val deduped = ArrayList<LampCommandParser.ParsedLampCommand>(raw.size)
        for (cmd in raw) {
            if (cmd.cmd in ABSOLUTE_COMMANDS) {
                val existingIdx = deduped.indexOfFirst { it.cmd == cmd.cmd }
                if (existingIdx >= 0) {
                    deduped.removeAt(existingIdx)
                }
            }
            deduped.add(cmd)
        }

        var lampAlreadyEnsuredOn = false
        return deduped.map { item ->
            when (item.cmd) {
                "off" -> {
                    lampAlreadyEnsuredOn = false
                    item
                }
                "on" -> {
                    lampAlreadyEnsuredOn = true
                    item
                }
                else -> {
                    val effectiveTurnOnFirst = item.turnOnFirst && !lampAlreadyEnsuredOn
                    if (item.turnOnFirst) {
                        lampAlreadyEnsuredOn = true
                    }
                    if (effectiveTurnOnFirst == item.turnOnFirst) {
                        item
                    } else {
                        item.copy(turnOnFirst = effectiveTurnOnFirst)
                    }
                }
            }
        }
    }

    private fun parseChineseKelvin(qNorm: String): Int? {
        val m = CHINESE_KELVIN_REGEX.find(qNorm) ?: return null
        val cnMap = mapOf(
            '一' to 1, '二' to 2, '两' to 2, '三' to 3, '四' to 4,
            '五' to 5, '六' to 6, '七' to 7, '八' to 8, '九' to 9
        )
        val thousands = cnMap[m.groupValues[1][0]] ?: return null
        val hundredsChar = m.groupValues.getOrNull(2)?.firstOrNull()
        val hundreds = if (hundredsChar != null) (cnMap[hundredsChar] ?: 0) else 0
        return thousands * 1000 + hundreds * 100
    }

    private fun extractPercentValue(text: String, minVal: Int): Int? {
        val cleaned = RELATIVE_FILLER_REGEX.replace(text, " ")
        EXPLICIT_PERCENT_REGEX.find(cleaned)?.groupValues?.getOrNull(1)?.toIntOrNull()?.let {
            return it.coerceIn(minVal, 100)
        }
        PREFIXED_DIGIT_REGEX.find(cleaned)?.groupValues?.getOrNull(1)?.toIntOrNull()?.let {
            return it.coerceIn(minVal, 100)
        }
        PREFIXED_CN_REGEX.find(cleaned)?.groupValues?.getOrNull(1)?.let { cn ->
            parseChinesePercent(cn, minVal)?.let { return it }
        }
        FALLBACK_NUM_REGEX.findAll(cleaned).lastOrNull()?.groupValues?.getOrNull(1)?.toIntOrNull()?.let {
            return it.coerceIn(minVal, 100)
        }
        return parseChinesePercent(cleaned, minVal)
    }

    private fun parseChinesePercent(text: String, minVal: Int): Int? {
        if (text.contains("一百") || text.trim() == "百") return 100
        if (text.contains("一半")) return 50
        if (text.contains("零")) return 0.coerceIn(minVal, 100)
        val digits = mapOf(
            '零' to 0, '一' to 1, '二' to 2, '两' to 2, '三' to 3, '四' to 4,
            '五' to 5, '六' to 6, '七' to 7, '八' to 8, '九' to 9
        )
        val m = Regex("""([一二两三四五六七八九]?十[一二三四五六七八九]?|[一二三四五六七八九])""").find(text)
            ?: return null
        val token = m.groupValues[1]
        return when {
            token == "十" -> 10.coerceIn(minVal, 100)
            token.contains('十') -> {
                val idx = token.indexOf('十')
                val tens = if (idx == 0) 1 else (digits[token[0]] ?: 0)
                val ones = if (idx == token.length - 1) 0 else (digits[token[idx + 1]] ?: 0)
                (tens * 10 + ones).coerceIn(minVal, 100)
            }
            else -> digits[token[0]]?.coerceIn(minVal, 100)
        }
    }

    private val BUILTIN_HANDLED_CATEGORIES = setOf(
        VoiceCommandRule.CATEGORY_POWER,
        VoiceCommandRule.CATEGORY_MODE,
        VoiceCommandRule.CATEGORY_SCENE,
        VoiceCommandRule.CATEGORY_ADJUST,
        VoiceCommandRule.CATEGORY_EXTREME,
        VoiceCommandRule.CATEGORY_COLOR_PRESET
    )
}
