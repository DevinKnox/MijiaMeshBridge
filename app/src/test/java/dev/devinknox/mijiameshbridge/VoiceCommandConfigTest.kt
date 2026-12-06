package dev.devinknox.mijiameshbridge

import dev.devinknox.mijiameshbridge.voice.VoiceCommandEngine
import dev.devinknox.mijiameshbridge.voice.VoiceConfigStore
import dev.devinknox.mijiameshbridge.voice.model.VoiceActionSpec
import dev.devinknox.mijiameshbridge.voice.model.VoiceCommandConfigCodec
import dev.devinknox.mijiameshbridge.voice.model.VoiceCommandRule
import dev.devinknox.mijiameshbridge.voice.model.VoiceMatchType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VoiceCommandConfigTest {

    @Test
    fun `default config loads from resource and roundtrips through json`() {
        val defaultCfg = VoiceConfigStore.loadDefaultConfig()
        assertEquals(1, defaultCfg.schemaVersion)
        assertEquals("卧室灯", defaultCfg.deviceLabel)
        assertTrue(defaultCfg.rules.size >= 25)

        val encoded = VoiceCommandConfigCodec.toJsonString(defaultCfg, indentSpaces = 2)
        val decoded = VoiceCommandConfigCodec.fromJsonString(encoded).getOrThrow()
        assertEquals(defaultCfg.deviceLabel, decoded.deviceLabel)
        assertEquals(defaultCfg.filters, decoded.filters)
        assertEquals(defaultCfg.rules.size, decoded.rules.size)
        assertEquals(defaultCfg.rules.map { it.id }, decoded.rules.map { it.id })
    }

    @Test
    fun `editing and disabling builtin rules takes effect immediately`() {
        val base = VoiceConfigStore.loadDefaultConfig()
        val modified = base.copy(
            rules = base.rules.map { rule ->
                when (rule.id) {
                    "mode_moonlight" -> rule.copy(
                        triggers = rule.triggers + "星光",
                        replyText = "已切入星光模式"
                    )
                    "mode_cinema" -> rule.copy(enabled = false)
                    else -> rule
                }
            }
        )

        val simStar = VoiceCommandEngine.simulate("卧室灯切到星光", null, modified)
        assertEquals(1, simStar.commands.size)
        assertEquals("mode", simStar.commands[0].cmd)
        assertEquals(5, simStar.commands[0].value)
        assertEquals("已切入星光模式", simStar.combinedReply)

        val disabledCinema = VoiceCommandEngine.parseAll("卧室灯影院模式", null, modified)
        assertTrue(disabledCinema.isEmpty())
    }

    @Test
    fun `custom single and multi-action macro rules work without lamp keyword`() {
        val base = VoiceConfigStore.loadDefaultConfig()
        val macroRule = VoiceCommandRule(
            id = "custom_movie_vibe",
            name = "看电影氛围",
            enabled = true,
            builtin = false,
            priority = 200,
            matchType = VoiceMatchType.CONTAINS,
            requireLampRef = false,
            triggers = listOf("我要看电影", "观影氛围"),
            actions = listOf(
                VoiceActionSpec(cmd = "brightness", value = 15, turnOnFirst = true),
                VoiceActionSpec(cmd = "colortemp", value = 2800, turnOnFirst = true)
            ),
            replyText = "好的，已开启观影氛围",
            actionDesc = "开启观影氛围"
        )
        val rawRule = VoiceCommandRule(
            id = "custom_raw_test",
            name = "自定义RAW帧",
            enabled = true,
            builtin = false,
            priority = 210,
            matchType = VoiceMatchType.EXACT,
            requireLampRef = false,
            triggers = listOf("测试原始帧"),
            actions = listOf(
                VoiceActionSpec(
                    cmd = "raw",
                    value = 1,
                    turnOnFirst = false,
                    siid = 2,
                    piid = 1,
                    pmLen = 1,
                    opCode = BridgeProtocol.OP_SET
                )
            ),
            replyText = "已下发测试帧"
        )
        val regexRule = VoiceCommandRule(
            id = "custom_regex_sleep",
            name = "准备睡了",
            enabled = true,
            builtin = false,
            priority = 190,
            matchType = VoiceMatchType.REGEX,
            requireLampRef = false,
            triggers = listOf("^我(?:准备|要)?睡(?:觉)?了$"),
            actions = listOf(VoiceActionSpec(cmd = "off")),
            replyText = "晚安，已关灯"
        )

        val updated = base.copy(rules = listOf(macroRule, rawRule, regexRule) + base.rules)

        val macroSim = VoiceCommandEngine.simulate("我要看电影", null, updated)
        assertEquals(2, macroSim.commands.size)
        assertEquals("brightness", macroSim.commands[0].cmd)
        assertEquals(15, macroSim.commands[0].value)
        assertTrue(macroSim.commands[0].turnOnFirst)
        assertEquals("colortemp", macroSim.commands[1].cmd)
        assertEquals(2800, macroSim.commands[1].value)
        assertFalse(macroSim.commands[1].turnOnFirst)
        assertEquals("好的，已开启观影氛围", macroSim.combinedReply)

        val rawSim = VoiceCommandEngine.simulate("测试原始帧", null, updated)
        assertEquals(1, rawSim.commands.size)
        assertEquals("raw", rawSim.commands[0].cmd)
        assertEquals(2, rawSim.commands[0].siid)
        assertEquals(1, rawSim.commands[0].piid)
        assertEquals("已下发测试帧", rawSim.combinedReply)

        val regexSim = VoiceCommandEngine.simulate("我准备睡觉了", null, updated)
        assertEquals(1, regexSim.commands.size)
        assertEquals("off", regexSim.commands[0].cmd)
        assertEquals("晚安，已关灯", regexSim.combinedReply)

        assertTrue(VoiceCommandEngine.parseAll("我准备睡觉了顺便看电视", null, updated).isEmpty())
    }

    @Test
    fun `custom filter keywords take effect`() {
        val base = VoiceConfigStore.loadDefaultConfig()
        val updated = base.copy(
            filters = base.filters.copy(
                lampKeywords = base.filters.lampKeywords + "台灯",
                nonLampKeywords = base.filters.nonLampKeywords.filterNot { it == "护眼" }
            )
        )

        val deskLamp = VoiceCommandEngine.parseAll("打开台灯", null, updated)
        assertEquals(1, deskLamp.size)
        assertEquals("on", deskLamp[0].cmd)

        val eyeCare = VoiceCommandEngine.parseAll("卧室灯调到护眼阅读模式", null, updated)
        assertEquals(1, eyeCare.size)
        assertEquals(9, eyeCare[0].value)
    }

    @Test
    fun `invalid config json fails with clear error`() {
        assertTrue(VoiceCommandConfigCodec.fromJsonString("").isFailure)
        assertTrue(VoiceCommandConfigCodec.fromJsonString("{}").isFailure)

        val badCmdJson = """
            {
              "schemaVersion": 1,
              "deviceLabel": "卧室灯",
              "filters": {},
              "rules": [
                {
                  "id": "bad1",
                  "name": "坏指令",
                  "triggers": ["测试"],
                  "actions": [{ "cmd": "unknown_cmd", "value": 0 }]
                }
              ]
            }
        """.trimIndent()
        assertTrue(VoiceCommandConfigCodec.fromJsonString(badCmdJson).isFailure)

        val badRegexJson = """
            {
              "schemaVersion": 1,
              "deviceLabel": "卧室灯",
              "filters": {},
              "rules": [
                {
                  "id": "bad2",
                  "name": "坏正则",
                  "matchType": "REGEX",
                  "triggers": ["[unclosed"],
                  "actions": [{ "cmd": "on", "value": 0 }]
                }
              ]
            }
        """.trimIndent()
        assertTrue(VoiceCommandConfigCodec.fromJsonString(badRegexJson).isFailure)
    }
}
