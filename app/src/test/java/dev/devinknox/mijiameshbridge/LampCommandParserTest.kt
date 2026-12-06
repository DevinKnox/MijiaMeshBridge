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
}
