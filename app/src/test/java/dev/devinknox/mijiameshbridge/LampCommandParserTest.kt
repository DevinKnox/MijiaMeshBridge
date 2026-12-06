package dev.devinknox.mijiameshbridge

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LampCommandParserTest {

    @Test
    fun `chained brightness and colortemp without punctuation`() {
        val cmds = LampCommandParser.parseAll("卧室灯亮度调到100%色温调到85%", null)
        assertEquals(2, cmds.size)
        assertEquals("brightness", cmds[0].cmd)
        assertEquals(100, cmds[0].value)
        assertTrue(cmds[0].turnOnFirst)

        assertEquals("colortemp", cmds[1].cmd)
        assertEquals(5930, cmds[1].value)
        assertFalse(cmds[1].turnOnFirst)

        assertEquals(
            "好的，已将卧室灯亮度调至100%，色温调至85%（5930K）",
            LampCommandParser.formatCombinedReply(cmds)
        )
    }

    @Test
    fun `chained colortemp then brightness without punctuation`() {
        val cmds = LampCommandParser.parseAll("卧室灯色温调到85%亮度调到100%", null)
        assertEquals(2, cmds.size)
        assertEquals("colortemp", cmds[0].cmd)
        assertEquals(5930, cmds[0].value)
        assertTrue(cmds[0].turnOnFirst)

        assertEquals("brightness", cmds[1].cmd)
        assertEquals(100, cmds[1].value)
        assertFalse(cmds[1].turnOnFirst)
    }

    @Test
    fun `chained commands with comma and conjunction`() {
        val cmds1 = LampCommandParser.parseAll("卧室灯亮度调到100%，色温调到85%", null)
        assertEquals(listOf("brightness" to 100, "colortemp" to 5930), cmds1.map { it.cmd to it.value })

        val cmds2 = LampCommandParser.parseAll("打开卧室灯亮度调到80%色温调到4000k", null)
        assertEquals(3, cmds2.size)
        assertEquals("on", cmds2[0].cmd)
        assertEquals("brightness", cmds2[1].cmd)
        assertEquals(80, cmds2[1].value)
        assertFalse(cmds2[1].turnOnFirst)
        assertEquals("colortemp", cmds2[2].cmd)
        assertEquals(4000, cmds2[2].value)
        assertFalse(cmds2[2].turnOnFirst)
        assertEquals(
            "好的，已打开卧室灯，亮度调至80%，色温调至4000K",
            LampCommandParser.formatCombinedReply(cmds2)
        )
    }

    @Test
    fun `chained Chinese percent and presets and relative steps`() {
        val cn = LampCommandParser.parseAll("卧室灯亮度调到百分之百色温调到百分之八十五", null)
        assertEquals(listOf("brightness" to 100, "colortemp" to 5930), cn.map { it.cmd to it.value })

        val preset = LampCommandParser.parseAll("卧室灯调到最亮调成暖光", null)
        assertEquals(listOf("brightness" to 100, "colortemp" to 2800), preset.map { it.cmd to it.value })
        assertTrue(preset[0].turnOnFirst)
        assertFalse(preset[1].turnOnFirst)

        val rel = LampCommandParser.parseAll("把卧室灯调亮一点调暖一点", null)
        assertEquals(listOf("brightness_up", "colortemp_down"), rel.map { it.cmd })

        val warmth = LampCommandParser.parseAll("卧室灯亮度调到50%暖和度调到80%", null)
        assertEquals(listOf("brightness" to 50, "colortemp" to 3460), warmth.map { it.cmd to it.value })
        assertTrue(warmth[0].turnOnFirst)
        assertFalse(warmth[1].turnOnFirst)
    }

    @Test
    fun `standalone colortemp without lamp keyword is intercepted`() {
        val ct = LampCommandParser.parseAll("色温调到85%", null)
        assertEquals(1, ct.size)
        assertEquals("colortemp", ct[0].cmd)
        assertEquals(5930, ct[0].value)
        assertTrue(ct[0].turnOnFirst)

        val warmth = LampCommandParser.parseAll("暖和度调到80%", null)
        assertEquals(1, warmth.size)
        assertEquals("colortemp", warmth[0].cmd)
        assertEquals(3460, warmth[0].value)

        val warmLight = LampCommandParser.parseAll("调成暖光", null)
        assertEquals(1, warmLight.size)
        assertEquals("colortemp", warmLight[0].cmd)
        assertEquals(2800, warmLight[0].value)

        val chainedStandalone = LampCommandParser.parseAll("色温调到85%亮度调到100%", null)
        assertEquals(2, chainedStandalone.size)
        assertEquals("colortemp", chainedStandalone[0].cmd)
        assertEquals(5930, chainedStandalone[0].value)
        assertTrue(chainedStandalone[0].turnOnFirst)
        assertEquals("brightness", chainedStandalone[1].cmd)
        assertEquals(100, chainedStandalone[1].value)
        assertFalse(chainedStandalone[1].turnOnFirst)
    }

    @Test
    fun `non lamp and screen brightness and questions remain pass-through`() {
        assertTrue(LampCommandParser.parseAll("亮度调到80%", null).isEmpty())
        assertTrue(LampCommandParser.parseAll("把亮度调到50%", null).isEmpty())
        assertTrue(LampCommandParser.parseAll("手机屏幕色温调暖一点", null).isEmpty())
        assertTrue(LampCommandParser.parseAll("什么是色温", null).isEmpty())
        assertTrue(LampCommandParser.parseAll("暖光和白光有什么区别", null).isEmpty())
        assertTrue(LampCommandParser.parseAll("打开空调和卧室灯", null).isEmpty())
        assertTrue(LampCommandParser.parseAll("客厅色温调到85%", null).isEmpty())
    }

    @Test
    fun `existing single-command regressions stay green`() {
        val offNight = LampCommandParser.parseAll("关闭夜灯", null)
        assertEquals(1, offNight.size)
        assertEquals("off", offNight[0].cmd)

        val raise = LampCommandParser.parseAll("提高卧室灯亮度", null)
        assertEquals(1, raise.size)
        assertEquals("brightness_up", raise[0].cmd)

        val singleBrightness = LampCommandParser.parseAll("把卧室灯的亮度调到50%", null)
        assertEquals(1, singleBrightness.size)
        assertEquals("brightness", singleBrightness[0].cmd)
        assertEquals(50, singleBrightness[0].value)
        assertTrue(singleBrightness[0].turnOnFirst)
    }

    @Test
    fun `device did and mac validation works cleanly`() {
        assertEquals("AA:BB:CC:DD:EE:FF", BridgeProtocol.normalizeMac(" aa-bb-cc-dd-ee-ff "))
        assertTrue(BridgeProtocol.isValidMac("AA:BB:CC:DD:EE:FF"))
        assertFalse(BridgeProtocol.isValidMac("AA:BB:CC:DD:EE"))
        assertFalse(BridgeProtocol.isValidMac("invalid-mac"))

        assertTrue(BridgeProtocol.isValidDid("1000000001"))
        assertFalse(BridgeProtocol.isValidDid("abc123"))
        assertFalse(BridgeProtocol.isValidDid(""))
    }

    @Test
    fun `night light homophones and mode aliases are intercepted`() {
        val nightMode = LampCommandParser.parseAll("卧室灯调到夜光模式", null)
        assertEquals(1, nightMode.size)
        assertEquals("mode", nightMode[0].cmd)
        assertEquals(5, nightMode[0].value)
        assertTrue(nightMode[0].turnOnFirst)
        assertEquals("好的，已切换到月光模式", nightMode[0].replyText)

        val standaloneNight = LampCommandParser.parseAll("夜光模式", null)
        assertEquals(1, standaloneNight.size)
        assertEquals("mode", standaloneNight[0].cmd)
        assertEquals(5, standaloneNight[0].value)

        val chainedNight = LampCommandParser.parseAll("卧室灯调到夜光模式亮度调到30%", null)
        assertEquals(2, chainedNight.size)
        assertEquals("mode", chainedNight[0].cmd)
        assertEquals(5, chainedNight[0].value)
        assertTrue(chainedNight[0].turnOnFirst)
        assertEquals("brightness", chainedNight[1].cmd)
        assertEquals(30, chainedNight[1].value)
        assertFalse(chainedNight[1].turnOnFirst)

        assertEquals(8, LampCommandParser.parseAll("卧室灯调到观影模式", null)[0].value)
        assertEquals(10, LampCommandParser.parseAll("卧室灯办公模式", null)[0].value)
        assertEquals(14, LampCommandParser.parseAll("卧室灯日落模式", null)[0].value)
        assertEquals(15, LampCommandParser.parseAll("卧室灯伴眠模式", null)[0].value)
    }

    @Test
    fun `colloquial on off and shared dimension pairs work cleanly`() {
        for (q in listOf("关闭夜光模式", "把卧室灯关了", "卧室灯关一下", "关上卧室灯")) {
            val res = LampCommandParser.parseAll(q, null)
            assertEquals("Expected off for: $q", 1, res.size)
            assertEquals("Expected off cmd for: $q", "off", res[0].cmd)
        }

        for (q in listOf("开启卧室灯", "把卧室灯开了", "卧室灯开一下")) {
            val res = LampCommandParser.parseAll(q, null)
            assertEquals("Expected on for: $q", 1, res.size)
            assertEquals("Expected on cmd for: $q", "on", res[0].cmd)
        }

        val onAndBright = LampCommandParser.parseAll("开启卧室灯亮度调到80%", null)
        assertEquals(2, onAndBright.size)
        assertEquals("on", onAndBright[0].cmd)
        assertEquals("brightness", onAndBright[1].cmd)
        assertEquals(80, onAndBright[1].value)
        assertFalse(onAndBright[1].turnOnFirst)

        val shared1 = LampCommandParser.parseAll("亮度和色温都调到100%", null)
        assertEquals(2, shared1.size)
        assertEquals("brightness", shared1[0].cmd)
        assertEquals(100, shared1[0].value)
        assertTrue(shared1[0].turnOnFirst)
        assertEquals("colortemp", shared1[1].cmd)
        assertEquals(6500, shared1[1].value)
        assertFalse(shared1[1].turnOnFirst)

        val shared2 = LampCommandParser.parseAll("卧室灯色温和亮度都调到50%", null)
        assertEquals(2, shared2.size)
        assertEquals("colortemp", shared2[0].cmd)
        assertEquals(4600, shared2[0].value)
        assertEquals("brightness", shared2[1].cmd)
        assertEquals(50, shared2[1].value)

        val sharedMax = LampCommandParser.parseAll("卧室灯亮度和色温都调到最高", null)
        assertEquals(2, sharedMax.size)
        assertEquals("brightness", sharedMax[0].cmd)
        assertEquals(100, sharedMax[0].value)
        assertEquals("colortemp", sharedMax[1].cmd)
        assertEquals(6500, sharedMax[1].value)
    }

    @Test
    fun `brightness extremes relative regressions and warmth isolation hold`() {
        val warmth = LampCommandParser.parseAll("卧室灯温暖度调到80%", null)
        assertEquals(1, warmth.size)
        assertEquals("colortemp", warmth[0].cmd)
        assertEquals(3460, warmth[0].value)

        val maxB = LampCommandParser.parseAll("卧室灯亮度调到最大", null)
        assertEquals(1, maxB.size)
        assertEquals("brightness", maxB[0].cmd)
        assertEquals(100, maxB[0].value)

        val minB = LampCommandParser.parseAll("卧室灯调到最低亮度", null)
        assertEquals(1, minB.size)
        assertEquals("brightness", minB[0].cmd)
        assertEquals(1, minB[0].value)

        val relDown = LampCommandParser.parseAll("灯光亮度降低百分之十", null)
        assertEquals(1, relDown.size)
        assertEquals("brightness_down", relDown[0].cmd)

        val absAfterRelVerb = LampCommandParser.parseAll("卧室灯亮度调低到20%", null)
        assertEquals(1, absAfterRelVerb.size)
        assertEquals("brightness", absAfterRelVerb[0].cmd)
        assertEquals(20, absAfterRelVerb[0].value)

        assertTrue(LampCommandParser.parseAll("空调开启睡眠模式", null).isEmpty())
    }
}
