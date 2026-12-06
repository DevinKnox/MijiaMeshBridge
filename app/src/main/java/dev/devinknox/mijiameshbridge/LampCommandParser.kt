package dev.devinknox.mijiameshbridge

/**
 * 将小爱同学语音文本解析为目标灯具控制指令（支持连续多指令与不带“灯”字的独立色温指令），
 * 同时严格避开非灯具设备、手机亮度/屏幕设置、百科搜索与其他房间
 */
object LampCommandParser {
    data class ParsedLampCommand(
        val cmd: String,
        val value: Int = 0,
        val turnOnFirst: Boolean = false,
        val replyText: String,
        val actionDesc: String = ""
    )

    private val NON_LAMP_KEYWORDS = listOf(
        "空调", "制冷", "制热", "风速", "扫风", "除湿", "插座", "伴侣",
        "电视", "窗帘", "风扇", "净化器", "加湿器", "闹钟", "定时",
        "天气", "音乐", "播歌", "放首歌", "打电话", "发微信",
        "屏幕", "手机", "显示器", "护眼", "相机", "拍照", "照片", "视频", "壁纸"
    )

    private val QUESTION_KEYWORDS = listOf(
        "什么", "为什么", "怎么", "怎样", "如何", "意思", "区别",
        "原理", "百科", "百度", "搜索", "查一下", "查询", "科普", "介绍"
    )

    private val OTHER_ROOM_KEYWORDS = listOf(
        "客厅", "次卧", "书房", "厨房", "卫生间", "厕所", "阳台", "走廊", "玄关", "餐厅", "儿童房"
    )

    private val LAMP_KEYWORDS = listOf(
        "灯", "情景灯", "色温灯", "卧室灯", "夜灯",
        "日光模式", "月光模式", "温馨模式", "影院模式", "电影模式",
        "阅读模式", "电脑模式", "会客模式", "娱乐模式", "唤醒模式",
        "黄昏模式", "助眠模式", "睡眠模式"
    )

    private val STANDALONE_COLOR_TEMP_TRIGGERS = listOf(
        "色温", "暖和度", "暖度", "温暖度", "冷暖",
        "暖光", "暖白", "自然光", "中性光", "白光", "冷光", "冷白", "黄光", "暖黄",
        "调暖", "调冷", "调白",
        "暖一点", "黄一点", "冷一点", "白一点",
        "最暖", "最黄", "最白", "最冷"
    )

    private val CLOUD_OFFLINE_HINTS = listOf(
        "不在线", "离线", "蓝牙网关", "没有找到蓝牙网关", "无法连接", "网关"
    )

    private val LIGHTING_INTENT_HINTS = listOf(
        "亮", "暗", "色温", "暖光", "白光", "冷光", "开", "关", "情景",
        "暖和度", "暖度", "温暖度", "冷暖", "黄光", "自然光", "调暖", "调冷"
    )

    private val WARMTH_KEYWORDS = listOf("暖和度", "暖度", "温暖度", "黄度")
    private val COLOR_TEMP_KEYWORDS = listOf("色温", "冷暖", "色度", "白度", "冷度") + WARMTH_KEYWORDS
    private val OFF_KEYWORDS = listOf("关灯", "关闭", "关掉", "灭灯", "熄灯")
    private val DIMENSION_KEYWORDS = listOf("亮度", "色温", "暖和度", "暖度", "温暖度", "冷暖")
    private val ACTION_BEFORE_EMBEDDED_DIM = listOf("打开", "开灯", "点亮", "亮灯", "模式", "情景")
    private val OPEN_BEFORE_EMBEDDED_VERB = listOf("打开", "开灯", "点亮", "亮灯")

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

    private data class ModeRule(val keywords: List<String>, val code: Int, val label: String)

    private val MODE_RULES = listOf(
        ModeRule(listOf("日光"), 4, "日光"),
        ModeRule(listOf("月光", "夜灯", "起夜"), 5, "月光"),
        ModeRule(listOf("温馨"), 7, "温馨"),
        ModeRule(listOf("影院", "电影"), 8, "影院"),
        ModeRule(listOf("阅读", "看书"), 9, "阅读"),
        ModeRule(listOf("电脑", "办公"), 10, "电脑"),
        ModeRule(listOf("会客"), 11, "会客"),
        ModeRule(listOf("娱乐"), 12, "娱乐"),
        ModeRule(listOf("唤醒"), 13, "唤醒"),
        ModeRule(listOf("黄昏"), 14, "黄昏"),
        ModeRule(listOf("助眠", "睡眠"), 15, "助眠")
    )

    private val KELVIN_NUM_REGEX = Regex("""(2[7-9]\d{2}|[3-5]\d{3}|6[0-5]\d{2})\s*[k开]?""")
    private val ANY_FOUR_DIGIT_KELVIN_REGEX = Regex("""(\d{4})\s*[k开]?""")
    private val CHINESE_KELVIN_REGEX = Regex("""([二两三四五六])千([一二三四五六七八九])?(?:百)?""")
    private val EXPLICIT_PERCENT_REGEX = Regex("""(\d{1,3})\s*%""")
    private val PREFIXED_DIGIT_REGEX = Regex("""(?:百分之|调到|调成|调至|设为|为)\s*(\d{1,3})""")
    private val PREFIXED_CN_REGEX = Regex("""(?:百分之|(?:调到|调成|调至|设为|为)(?!\s*百分))\s*([零一二两三四五六七八九十百半]+)""")
    private val FALLBACK_NUM_REGEX = Regex("""(\d{1,3})""")
    private val RELATIVE_FILLER_REGEX = Regex("""(一点|一些|一下|稍微|微调)""")

    fun parse(query: String?, cloudJson: String?): ParsedLampCommand? {
        return parseAll(query, cloudJson).firstOrNull()
    }

    fun parseAll(query: String?, cloudJson: String?): List<ParsedLampCommand> {
        val q = query?.trim()?.lowercase()?.takeIf { it.isNotEmpty() } ?: return emptyList()

        // 跳过非灯具设备、屏幕设置、百科搜索及其他房间指令
        if (NON_LAMP_KEYWORDS.any { q.contains(it) }) {
            return emptyList()
        }
        if (QUESTION_KEYWORDS.any { q.contains(it) }) {
            return emptyList()
        }
        if (OTHER_ROOM_KEYWORDS.any { q.contains(it) } && !q.contains("卧室")) {
            return emptyList()
        }

        val hasLampRef = LAMP_KEYWORDS.any { q.contains(it) }
        val hasStandaloneColorTemp = STANDALONE_COLOR_TEMP_TRIGGERS.any { q.contains(it) }
        val hasCloudOfflineHint = !cloudJson.isNullOrEmpty() &&
            CLOUD_OFFLINE_HINTS.any { cloudJson.contains(it) } &&
            LIGHTING_INTENT_HINTS.any { q.contains(it) }

        if (!hasLampRef && !hasStandaloneColorTemp && !hasCloudOfflineHint) {
            return emptyList()
        }

        // 检查色温意图关键词前，先将型号名称“色温灯”归一化为“灯”
        val qNorm = q.replace("色温灯", "灯")

        // 单一明确关灯意图优先处理（如“关闭夜灯”、“关掉阅读模式”）
        val hasDimensionKeyword = DIMENSION_KEYWORDS.any { qNorm.contains(it) }
        if (OFF_KEYWORDS.any { qNorm.contains(it) } &&
            !EXPLICIT_MULTI_SPLIT_REGEX.containsMatchIn(qNorm) &&
            !hasDimensionKeyword
        ) {
            return listOf(ParsedLampCommand("off", 0, false, "好的，已关闭卧室灯", "关闭"))
        }

        val clauses = splitClauses(qNorm)
        val parsedList = clauses.mapNotNull { parseSingleClause(it) }.toMutableList()
        if (parsedList.isEmpty() && clauses.size > 1) {
            parseSingleClause(qNorm)?.let { parsedList.add(it) }
        }
        if (parsedList.isEmpty()) {
            return emptyList()
        }

        return normalizeCommands(parsedList)
    }

    fun formatCombinedReply(commands: List<ParsedLampCommand>): String {
        if (commands.isEmpty()) return ""
        if (commands.size == 1) return commands[0].replyText
        return if (commands[0].cmd == "on") {
            "好的，已打开卧室灯，" + commands.drop(1).joinToString("，") { it.actionDesc }
        } else {
            "好的，已将卧室灯" + commands.joinToString("，") { it.actionDesc }
        }
    }

    private fun splitClauses(qNorm: String): List<String> {
        val stage1 = qNorm.split(EXPLICIT_MULTI_SPLIT_REGEX)
            .map { it.trim() }
            .filter { it.isNotEmpty() }

        val out = ArrayList<String>(stage1.size + 2)
        for (chunk in stage1) {
            splitImplicitBoundaries(chunk, out)
        }
        return out
    }

    private fun splitImplicitBoundaries(chunk: String, out: MutableList<String>) {
        var remaining = chunk.trim()
        while (remaining.isNotEmpty()) {
            val splitIdx = findEarliestImplicitSplit(remaining)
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

    private fun findEarliestImplicitSplit(text: String): Int {
        var bestIdx = Int.MAX_VALUE

        for (match in EMBEDDED_DIMENSION_REGEX.findAll(text)) {
            val start = match.range.first
            val endExclusive = match.range.last + 1
            if (start <= 0 || endExclusive >= text.length) continue
            val prefix = text.substring(0, start)
            val prevChar = prefix.last()
            val canSplitAfterPrefix = prevChar in CLAUSE_END_CHARS ||
                (prevChar == '灯' && ACTION_BEFORE_EMBEDDED_DIM.any { prefix.contains(it) })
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
                (prevChar == '灯' && OPEN_BEFORE_EMBEDDED_VERB.any { prefix.contains(it) })
            if (canSplitAfterPrefix) {
                bestIdx = minOf(bestIdx, start)
                break
            }
        }

        return if (bestIdx == Int.MAX_VALUE) -1 else bestIdx
    }

    private fun normalizeCommands(raw: List<ParsedLampCommand>): List<ParsedLampCommand> {
        val deduped = ArrayList<ParsedLampCommand>(raw.size)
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

    private fun parseSingleClause(clause: String): ParsedLampCommand? {
        if (clause.isEmpty()) return null

        // 0. 明确关灯意图优先于模式/情景名（如“关闭夜灯”）
        if (OFF_KEYWORDS.any { clause.contains(it) }) {
            return ParsedLampCommand("off", 0, false, "好的，已关闭卧室灯", "关闭")
        }

        // 1. 预设灯光模式
        for (rule in MODE_RULES) {
            if (rule.keywords.any { clause.contains(it) }) {
                return ParsedLampCommand(
                    cmd = "mode",
                    value = rule.code,
                    turnOnFirst = true,
                    replyText = "好的，已切换到${rule.label}模式",
                    actionDesc = "切换到${rule.label}模式"
                )
            }
        }

        // 2. 自定义情景 1..4
        val sceneIdx = parseCustomScene(clause)
        if (sceneIdx != null) {
            return ParsedLampCommand(
                cmd = "scene",
                value = sceneIdx,
                turnOnFirst = true,
                replyText = "好的，已切换到情景$sceneIdx",
                actionDesc = "切换到情景$sceneIdx"
            )
        }

        val isWarmth = WARMTH_KEYWORDS.any { clause.contains(it) }
        val matchedCtKw = COLOR_TEMP_KEYWORDS.firstOrNull { clause.contains(it) }
        val hasColorTempKeyword = matchedCtKw != null

        // 3. 色温解析（相对调节与极值优先于数值解析）
        parseColorTemperature(clause, isWarmth, matchedCtKw)?.let { return it }

        // 4. 相对亮度调节优先于数值百分比（防止“调亮一点”/“高一点”被误判为 1%）
        if (!hasColorTempKeyword || clause.contains("亮度")) {
            if (listOf("亮一点", "调亮", "更亮", "加亮", "亮些", "亮度调高", "亮度高一点", "亮度升高", "提高亮度", "亮度调大", "亮度大一点")
                    .any { clause.contains(it) }
            ) {
                return ParsedLampCommand("brightness_up", 0, false, "好的，已调亮卧室灯", "调亮")
            }
            if (listOf("暗一点", "调暗", "更暗", "降低亮度", "暗些", "亮度调低", "亮度低一点", "亮度调小", "亮度小一点")
                    .any { clause.contains(it) }
            ) {
                return ParsedLampCommand("brightness_down", 0, false, "好的，已调暗卧室灯", "调暗")
            }
            if (clause.contains("最亮") || clause.contains("亮度最高")) {
                return ParsedLampCommand("brightness", 100, true, "好的，已将卧室灯调至最亮", "调至最亮")
            }
            if (clause.contains("最暗") || (clause.contains("最低") && !hasColorTempKeyword)) {
                return ParsedLampCommand("brightness", 1, true, "好的，已将卧室灯调至最暗", "调至最暗")
            }
            if (clause.contains("亮度") || clause.contains("调到") || clause.contains("调成") ||
                clause.contains("调至") || clause.contains("%")
            ) {
                extractPercentValue(clause, minVal = 1)?.let { pct ->
                    return ParsedLampCommand(
                        cmd = "brightness",
                        value = pct,
                        turnOnFirst = true,
                        replyText = "好的，已将卧室灯亮度调至${pct}%",
                        actionDesc = "亮度调至${pct}%"
                    )
                }
            }
            if (clause.contains("亮度") && !hasColorTempKeyword) {
                if (listOf("提高", "调高", "升高", "调大").any { clause.contains(it) }) {
                    return ParsedLampCommand("brightness_up", 0, false, "好的，已调亮卧室灯", "调亮")
                }
                if (listOf("降低", "调低", "调小").any { clause.contains(it) }) {
                    return ParsedLampCommand("brightness_down", 0, false, "好的，已调暗卧室灯", "调暗")
                }
            }
        }

        // 5. 开灯 / 状态切换（关灯已在步骤 0 处理）
        if (listOf("开灯", "打开", "点亮", "亮灯").any { clause.contains(it) }) {
            return ParsedLampCommand("on", 0, false, "好的，已打开卧室灯", "打开")
        }
        if (clause.contains("切换")) {
            return ParsedLampCommand("toggle", 0, false, "好的，已切换卧室灯状态", "切换开关状态")
        }

        return null
    }

    private fun parseColorTemperature(
        qNorm: String,
        isWarmth: Boolean,
        matchedCtKw: String?
    ): ParsedLampCommand? {
        val hasColorTempKeyword = matchedCtKw != null

        // 3a. 显式开尔文数值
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
            return ParsedLampCommand(
                cmd = "colortemp",
                value = kelvin,
                turnOnFirst = true,
                replyText = "好的，已将卧室灯色温调至${kelvin}K",
                actionDesc = "色温调至${kelvin}K"
            )
        }

        // 3b. 相对色温调节优先于百分比数值（防止“一点”被误判为 1%）
        if (listOf("暖一点", "黄一点", "调暖", "更暖", "偏暖", "暖些", "黄些").any { qNorm.contains(it) }) {
            return ParsedLampCommand("colortemp_down", 0, false, "好的，已将卧室灯调暖一些", "调暖一些")
        }
        if (listOf("白一点", "冷一点", "调白", "调冷", "更白", "更冷", "偏白", "偏冷", "白些", "冷些").any { qNorm.contains(it) }) {
            return ParsedLampCommand("colortemp_up", 0, false, "好的，已将卧室灯调冷白一些", "调冷白一些")
        }
        if (isWarmth) {
            if (listOf("调高", "高一点", "升高", "加一点", "大一点", "调大", "提高").any { qNorm.contains(it) }) {
                return ParsedLampCommand("colortemp_down", 0, false, "好的，已将卧室灯调暖一些", "调暖一些")
            }
            if (listOf("调低", "低一点", "降低", "减一点", "小一点", "调小").any { qNorm.contains(it) }) {
                return ParsedLampCommand("colortemp_up", 0, false, "好的，已将卧室灯调冷白一些", "调冷白一些")
            }
        } else if (hasColorTempKeyword) {
            if (listOf("调高", "高一点", "升高", "加一点", "大一点", "调大", "提高").any { qNorm.contains(it) }) {
                return ParsedLampCommand("colortemp_up", 0, false, "好的，已将卧室灯调冷白一些", "调冷白一些")
            }
            if (listOf("调低", "低一点", "降低", "减一点", "小一点", "调小").any { qNorm.contains(it) }) {
                return ParsedLampCommand("colortemp_down", 0, false, "好的，已将卧室灯调暖一些", "调暖一些")
            }
        }

        // 3c. 色温极值
        if (listOf("最暖", "最黄").any { qNorm.contains(it) }) {
            return ParsedLampCommand("colortemp", 2700, true, "好的，已将卧室灯调至最暖", "调至最暖")
        }
        if (listOf("最白", "最冷").any { qNorm.contains(it) }) {
            return ParsedLampCommand("colortemp", 6500, true, "好的，已将卧室灯调至最白", "调至最白")
        }
        if (isWarmth) {
            if (listOf("最高", "最大").any { qNorm.contains(it) }) {
                return ParsedLampCommand("colortemp", 2700, true, "好的，已将卧室灯调至最暖", "调至最暖")
            }
            if (listOf("最低", "最小").any { qNorm.contains(it) }) {
                return ParsedLampCommand("colortemp", 6500, true, "好的，已将卧室灯调至最白", "调至最白")
            }
        } else if (hasColorTempKeyword) {
            if (listOf("最高", "最大").any { qNorm.contains(it) }) {
                return ParsedLampCommand("colortemp", 6500, true, "好的，已将卧室灯色温调至最高", "色温调至最高")
            }
            if (listOf("最低", "最小").any { qNorm.contains(it) }) {
                return ParsedLampCommand("colortemp", 2700, true, "好的，已将卧室灯色温调至最低", "色温调至最低")
            }
        }

        // 3d. 色温 / 暖和度百分比
        if (matchedCtKw != null) {
            val tail = qNorm.substringAfter(matchedCtKw)
            val pct = extractPercentValue(tail, minVal = 0) ?: extractPercentValue(qNorm, minVal = 0)
            if (pct != null) {
                return if (isWarmth) {
                    val kelvin = (6500 - pct * 38).coerceIn(2700, 6500)
                    ParsedLampCommand(
                        cmd = "colortemp",
                        value = kelvin,
                        turnOnFirst = true,
                        replyText = "好的，已将卧室灯暖和度调至${pct}%（${kelvin}K）",
                        actionDesc = "暖和度调至${pct}%（${kelvin}K）"
                    )
                } else {
                    val kelvin = (2700 + pct * 38).coerceIn(2700, 6500)
                    ParsedLampCommand(
                        cmd = "colortemp",
                        value = kelvin,
                        turnOnFirst = true,
                        replyText = "好的，已将卧室灯色温调至${pct}%（${kelvin}K）",
                        actionDesc = "色温调至${pct}%（${kelvin}K）"
                    )
                }
            }
        }

        // 3e. 预设光色名称
        if (listOf("暖光", "暖色", "黄光", "暖黄").any { qNorm.contains(it) }) {
            return ParsedLampCommand("colortemp", 2800, true, "好的，已将卧室灯调成暖光", "调成暖光")
        }
        if (qNorm.contains("暖白")) {
            return ParsedLampCommand("colortemp", 3500, true, "好的，已将卧室灯调成暖白光", "调成暖白光")
        }
        if (listOf("自然光", "中性光").any { qNorm.contains(it) }) {
            return ParsedLampCommand("colortemp", 4500, true, "好的，已将卧室灯调成自然光", "调成自然光")
        }
        if (listOf("白光", "冷光", "冷白", "正白", "纯白").any { qNorm.contains(it) }) {
            return ParsedLampCommand("colortemp", 6200, true, "好的，已将卧室灯调成白光", "调成白光")
        }

        return null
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

    private fun parseCustomScene(q: String): Int? {
        return when {
            q.contains("情景1") || q.contains("情景一") -> 1
            q.contains("情景2") || q.contains("情景二") -> 2
            q.contains("情景3") || q.contains("情景三") -> 3
            q.contains("情景4") || q.contains("情景四") -> 4
            else -> null
        }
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
}
