package dev.devinknox.mijiameshbridge.voice.model

import dev.devinknox.mijiameshbridge.BridgeProtocol
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale

enum class VoiceMatchType {
    CONTAINS,
    EXACT,
    REGEX;

    companion object {
        fun parse(raw: String?): VoiceMatchType {
            return entries.firstOrNull {
                it.name.equals(raw?.trim(), ignoreCase = true)
            } ?: CONTAINS
        }
    }
}

data class VoiceActionSpec(
    val cmd: String,
    val value: Int = 0,
    val turnOnFirst: Boolean = false,
    val siid: Int = 0,
    val piid: Int = 0,
    val pmLen: Int = 1,
    val opCode: Int = BridgeProtocol.OP_SET
) {
    fun summaryLabel(): String {
        val c = cmd.trim().lowercase(Locale.ROOT)
        return when (c) {
            "on" -> "开灯"
            "off" -> "关灯"
            "toggle" -> "切换开关"
            "brightness" -> "亮度 ${value}%"
            "brightness_up" -> "调亮"
            "brightness_down" -> "调暗"
            "colortemp" -> "色温 ${value}K"
            "colortemp_up" -> "调冷白"
            "colortemp_down" -> "调暖"
            "mode" -> "模式 #$value"
            "scene" -> "情景 #$value"
            "raw" -> "RAW(op=$opCode,s=$siid,p=$piid,len=$pmLen,v=$value)"
            else -> if (value != 0) "$c($value)" else c
        }
    }
}

data class VoiceCommandRule(
    val id: String,
    val name: String,
    val category: String = CATEGORY_CUSTOM,
    val enabled: Boolean = true,
    val builtin: Boolean = false,
    val priority: Int = DEFAULT_CUSTOM_PRIORITY,
    val matchType: VoiceMatchType = VoiceMatchType.CONTAINS,
    val requireLampRef: Boolean = true,
    val triggers: List<String>,
    val actions: List<VoiceActionSpec>,
    val replyText: String = "",
    val actionDesc: String = ""
) {
    fun effectiveReplyText(deviceLabel: String): String {
        val trimmed = replyText.trim()
        if (trimmed.isNotEmpty()) return trimmed
        val first = actions.firstOrNull()
        val label = deviceLabel.ifBlank { "卧室灯" }
        return if (actions.size == 1 && first != null) {
            "好的，已执行${name.ifBlank { first.summaryLabel() }}"
        } else {
            "好的，已为${label}执行${name.ifBlank { "自定义指令" }}"
        }
    }

    fun effectiveActionDesc(): String {
        val trimmed = actionDesc.trim()
        if (trimmed.isNotEmpty()) return trimmed
        return name.ifBlank { actions.joinToString("、") { it.summaryLabel() } }
    }

    companion object {
        const val CATEGORY_CUSTOM = "custom"
        const val CATEGORY_POWER = "power"
        const val CATEGORY_MODE = "mode"
        const val CATEGORY_SCENE = "scene"
        const val CATEGORY_ADJUST = "adjust"
        const val CATEGORY_EXTREME = "extreme"
        const val CATEGORY_COLOR_PRESET = "color_preset"
        const val DEFAULT_CUSTOM_PRIORITY = 200
    }
}

data class VoiceFilterConfig(
    val nonLampKeywords: List<String>,
    val questionKeywords: List<String>,
    val otherRoomKeywords: List<String>,
    val homeRoomKeyword: String,
    val lampKeywords: List<String>,
    val standaloneColorTempTriggers: List<String>,
    val cloudOfflineHints: List<String>,
    val lightingIntentHints: List<String>
)

data class VoiceCommandConfig(
    val schemaVersion: Int = CURRENT_SCHEMA_VERSION,
    val deviceLabel: String = DEFAULT_DEVICE_LABEL,
    val filters: VoiceFilterConfig,
    val rules: List<VoiceCommandRule>
) {
    companion object {
        const val CURRENT_SCHEMA_VERSION = 1
        const val DEFAULT_DEVICE_LABEL = "卧室灯"
    }
}

object VoiceCommandConfigCodec {
    fun toJsonString(config: VoiceCommandConfig, indentSpaces: Int = 2): String {
        val root = JSONObject().apply {
            put("schemaVersion", config.schemaVersion)
            put("deviceLabel", config.deviceLabel)
            put("filters", encodeFilters(config.filters))
            put("rules", JSONArray().apply {
                for (rule in config.rules) {
                    put(encodeRule(rule))
                }
            })
        }
        return if (indentSpaces > 0) root.toString(indentSpaces) else root.toString()
    }

    fun fromJsonString(rawJson: String): Result<VoiceCommandConfig> {
        val text = rawJson.trim()
        if (text.isEmpty()) {
            return Result.failure(IllegalArgumentException("配置内容不能为空"))
        }
        return runCatching {
            val root = JSONObject(text)
            val schemaVersion = root.optInt("schemaVersion", VoiceCommandConfig.CURRENT_SCHEMA_VERSION)
            if (schemaVersion <= 0 || schemaVersion > VoiceCommandConfig.CURRENT_SCHEMA_VERSION) {
                throw IllegalArgumentException("不支持的配置版本: schemaVersion=$schemaVersion")
            }
            val deviceLabel = root.optString("deviceLabel", VoiceCommandConfig.DEFAULT_DEVICE_LABEL)
                .trim()
                .ifEmpty { VoiceCommandConfig.DEFAULT_DEVICE_LABEL }
            val filtersObj = root.optJSONObject("filters")
                ?: throw IllegalArgumentException("缺少 filters 词表字段")
            val filters = decodeFilters(filtersObj)

            val rulesArr = root.optJSONArray("rules")
                ?: throw IllegalArgumentException("缺少 rules 指令数组字段")
            val rules = ArrayList<VoiceCommandRule>(rulesArr.length())
            val seenIds = HashSet<String>(rulesArr.length())
            for (i in 0 until rulesArr.length()) {
                val obj = rulesArr.optJSONObject(i)
                    ?: throw IllegalArgumentException("rules[$i] 不是合法的 JSON 对象")
                val rule = decodeRule(obj, i)
                if (!seenIds.add(rule.id)) {
                    throw IllegalArgumentException("存在重复的规则 ID: ${rule.id}")
                }
                rules.add(rule)
            }
            VoiceCommandConfig(
                schemaVersion = schemaVersion,
                deviceLabel = deviceLabel,
                filters = filters,
                rules = rules
            )
        }
    }

    private fun encodeFilters(f: VoiceFilterConfig): JSONObject {
        return JSONObject().apply {
            put("nonLampKeywords", toJsonArray(f.nonLampKeywords))
            put("questionKeywords", toJsonArray(f.questionKeywords))
            put("otherRoomKeywords", toJsonArray(f.otherRoomKeywords))
            put("homeRoomKeyword", f.homeRoomKeyword)
            put("lampKeywords", toJsonArray(f.lampKeywords))
            put("standaloneColorTempTriggers", toJsonArray(f.standaloneColorTempTriggers))
            put("cloudOfflineHints", toJsonArray(f.cloudOfflineHints))
            put("lightingIntentHints", toJsonArray(f.lightingIntentHints))
        }
    }

    private fun decodeFilters(obj: JSONObject): VoiceFilterConfig {
        return VoiceFilterConfig(
            nonLampKeywords = readStringList(obj.optJSONArray("nonLampKeywords")),
            questionKeywords = readStringList(obj.optJSONArray("questionKeywords")),
            otherRoomKeywords = readStringList(obj.optJSONArray("otherRoomKeywords")),
            homeRoomKeyword = obj.optString("homeRoomKeyword", "卧室").trim(),
            lampKeywords = readStringList(obj.optJSONArray("lampKeywords")),
            standaloneColorTempTriggers = readStringList(obj.optJSONArray("standaloneColorTempTriggers")),
            cloudOfflineHints = readStringList(obj.optJSONArray("cloudOfflineHints")),
            lightingIntentHints = readStringList(obj.optJSONArray("lightingIntentHints"))
        )
    }

    private fun encodeRule(rule: VoiceCommandRule): JSONObject {
        return JSONObject().apply {
            put("id", rule.id)
            put("name", rule.name)
            put("category", rule.category)
            put("enabled", rule.enabled)
            put("builtin", rule.builtin)
            put("priority", rule.priority)
            put("matchType", rule.matchType.name)
            put("requireLampRef", rule.requireLampRef)
            put("triggers", toJsonArray(rule.triggers))
            put("actions", JSONArray().apply {
                for (action in rule.actions) {
                    put(encodeAction(action))
                }
            })
            put("replyText", rule.replyText)
            put("actionDesc", rule.actionDesc)
        }
    }

    private fun decodeRule(obj: JSONObject, index: Int): VoiceCommandRule {
        val id = obj.optString("id").trim()
        if (id.isEmpty()) {
            throw IllegalArgumentException("rules[$index] 缺少 id")
        }
        val name = obj.optString("name").trim().ifEmpty { id }
        val category = obj.optString("category", VoiceCommandRule.CATEGORY_CUSTOM)
            .trim()
            .ifEmpty { VoiceCommandRule.CATEGORY_CUSTOM }
        val enabled = obj.optBoolean("enabled", true)
        val builtin = obj.optBoolean("builtin", false)
        val priority = obj.optInt(
            "priority",
            if (builtin) 100 else VoiceCommandRule.DEFAULT_CUSTOM_PRIORITY
        )
        val matchType = VoiceMatchType.parse(obj.optString("matchType", "CONTAINS"))
        val requireLampRef = obj.optBoolean("requireLampRef", true)
        val triggers = readStringList(obj.optJSONArray("triggers"))
        if (triggers.isEmpty()) {
            throw IllegalArgumentException("规则「$name」至少需要一个触发词")
        }
        if (matchType == VoiceMatchType.REGEX) {
            for (pattern in triggers) {
                runCatching { Regex(pattern) }.getOrElse { e ->
                    throw IllegalArgumentException("规则「$name」正则表达式无效 ($pattern): ${e.message}")
                }
            }
        }

        val actionsArr = obj.optJSONArray("actions")
            ?: throw IllegalArgumentException("规则「$name」缺少 actions")
        if (actionsArr.length() == 0) {
            throw IllegalArgumentException("规则「$name」至少需要一个动作")
        }
        val actions = ArrayList<VoiceActionSpec>(actionsArr.length())
        for (j in 0 until actionsArr.length()) {
            val actionObj = actionsArr.optJSONObject(j)
                ?: throw IllegalArgumentException("规则「$name」的 actions[$j] 不是合法对象")
            actions.add(decodeAction(actionObj, name, j))
        }

        val replyText = obj.optString("replyText", "").trim()
        val actionDesc = obj.optString("actionDesc", "").trim()
        return VoiceCommandRule(
            id = id,
            name = name,
            category = category,
            enabled = enabled,
            builtin = builtin,
            priority = priority,
            matchType = matchType,
            requireLampRef = requireLampRef,
            triggers = triggers,
            actions = actions,
            replyText = replyText,
            actionDesc = actionDesc
        )
    }

    private fun encodeAction(action: VoiceActionSpec): JSONObject {
        return JSONObject().apply {
            put("cmd", action.cmd)
            put("value", action.value)
            put("turnOnFirst", action.turnOnFirst)
            if (action.cmd.equals("raw", ignoreCase = true) ||
                action.siid != 0 ||
                action.piid != 0 ||
                action.pmLen != 1 ||
                action.opCode != BridgeProtocol.OP_SET
            ) {
                put("siid", action.siid)
                put("piid", action.piid)
                put("pmLen", action.pmLen)
                put("opCode", action.opCode)
            }
        }
    }

    private fun decodeAction(obj: JSONObject, ruleName: String, index: Int): VoiceActionSpec {
        val cmd = obj.optString("cmd").trim().lowercase(Locale.ROOT)
        val value = obj.optInt("value", 0)
        val turnOnFirst = obj.optBoolean("turnOnFirst", false)
        val siid = obj.optInt("siid", 0)
        val piid = obj.optInt("piid", 0)
        val pmLen = obj.optInt("pmLen", 1)
        val opCode = obj.optInt("opCode", BridgeProtocol.OP_SET)
        val resolved = BridgeProtocol.resolveCommand(
            cmd = cmd,
            value = value,
            siid = siid,
            piid = piid,
            pmLen = pmLen,
            opCode = opCode
        ) ?: throw IllegalArgumentException("规则「$ruleName」第 ${index + 1} 个动作参数无效: cmd=$cmd")

        return VoiceActionSpec(
            cmd = cmd,
            value = resolved.params,
            turnOnFirst = turnOnFirst,
            siid = siid,
            piid = piid,
            pmLen = pmLen,
            opCode = opCode
        )
    }

    private fun toJsonArray(items: List<String>): JSONArray {
        return JSONArray().apply {
            for (item in items) {
                val normalized = item.trim()
                if (normalized.isNotEmpty()) {
                    put(normalized)
                }
            }
        }
    }

    private fun readStringList(arr: JSONArray?): List<String> {
        if (arr == null) return emptyList()
        val seen = LinkedHashSet<String>(arr.length())
        for (i in 0 until arr.length()) {
            val s = arr.optString(i, "").trim()
            if (s.isNotEmpty()) {
                seen.add(s)
            }
        }
        return seen.toList()
    }
}
