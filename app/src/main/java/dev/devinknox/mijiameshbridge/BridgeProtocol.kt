package dev.devinknox.mijiameshbridge

import java.util.UUID

/**
 * 共用协议常量与 8 字节 MiBLE Spec 帧编码器（已针对 lemesh.light.wy0c15 验证）
 */
object BridgeProtocol {
    const val TAG = "MijiaMeshBridge"
    const val PROVIDER_URI = "content://com.xiaomi.smarthome.control_state"
    const val MAIN_PROCESS_PROVIDER_URI = "content://com.xiaomi.smarthome.widget_main_process"
    const val METHOD_BRIDGE = "mijia_mesh_bridge"

    const val DEFAULT_MODEL = "lemesh.light.wy0c15"
    const val SUPPORTED_MODEL_PREFIX = "lemesh.light."
    const val DEFAULT_NAME = "情景Mesh色温灯V2S系列"

    private val MAC_REGEX = Regex("^[0-9A-F]{2}(:[0-9A-F]{2}){5}$")
    private val DID_REGEX = Regex("^[0-9]{1,20}$")

    fun normalizeMac(raw: String?): String {
        return raw.orEmpty().trim().replace('-', ':').uppercase()
    }

    fun isValidMac(mac: String): Boolean = MAC_REGEX.matches(mac)

    fun isValidDid(did: String): Boolean = DID_REGEX.matches(did)

    val AUTHORIZED_CALLER_PACKAGES = setOf(
        "dev.devinknox.mijiameshbridge",
        "com.miui.voiceassist",
        "com.xiaomi.smarthome"
    )

    val UUID_SERVICE: UUID = UUID.fromString("00000100-0065-6C62-2E74-6F696D2E696D")
    val UUID_CHAR_WRITE: UUID = UUID.fromString("00000101-0065-6C62-2E74-6F696D2E696D")
    val UUID_CHAR_NOTIFY: UUID = UUID.fromString("00000102-0065-6C62-2E74-6F696D2E696D")

    const val OP_GET = 1
    const val OP_SET = 2

    const val SIID_LIGHT = 2
    const val PIID_ON = 1
    const val PIID_BRIGHTNESS = 2
    const val PIID_COLORTEMP = 3
    const val PIID_MODE = 5

    const val SIID_SCENE_REL = 3
    const val PIID_REL_TOGGLE = 1
    const val PIID_REL_BRIGHT_UP = 2
    const val PIID_REL_BRIGHT_DOWN = 3
    const val PIID_REL_TEMP_UP = 5
    const val PIID_REL_TEMP_DOWN = 6

    const val SIID_DEFAULT = 4
    const val PIID_LIGHT_MODE_TRIG = 15

    data class FrameSpec(
        val opCode: Int,
        val siid: Int,
        val piid: Int,
        val pmLen: Int,
        val params: Int
    ) {
        fun toBytes(): ByteArray = encodeFrame(opCode, siid, piid, pmLen, params)
    }

    /**
     * 将控制命令编码为 lemesh.light.wy0c15 所需的 8 字节 MiBLE 明文载荷
     */
    fun encodeFrame(opCode: Int, siid: Int, piid: Int, pmLen: Int, params: Int): ByteArray {
        val out = ByteArray(8)
        out[0] = (opCode and 0xFF).toByte()
        out[1] = (siid and 0xFF).toByte()
        out[2] = (piid and 0xFF).toByte()
        out[3] = (pmLen and 0xFF).toByte()
        val clampedLen = pmLen.coerceIn(0, 4)
        for (i in 0 until clampedLen) {
            out[4 + i] = ((params ushr (8 * i)) and 0xFF).toByte()
        }
        return out
    }

    fun resolveCommand(
        cmd: String,
        value: Int = 0,
        siid: Int = 0,
        piid: Int = 0,
        pmLen: Int = 1,
        opCode: Int = OP_SET
    ): FrameSpec? {
        return when (cmd.lowercase().trim()) {
            "on" -> FrameSpec(OP_SET, SIID_LIGHT, PIID_ON, 1, 1)
            "off" -> FrameSpec(OP_SET, SIID_LIGHT, PIID_ON, 1, 0)
            "toggle" -> FrameSpec(OP_SET, SIID_SCENE_REL, PIID_REL_TOGGLE, 1, 0)
            "brightness" -> FrameSpec(OP_SET, SIID_LIGHT, PIID_BRIGHTNESS, 1, value.coerceIn(1, 100))
            "brightness_up" -> FrameSpec(OP_SET, SIID_SCENE_REL, PIID_REL_BRIGHT_UP, 1, 0)
            "brightness_down" -> FrameSpec(OP_SET, SIID_SCENE_REL, PIID_REL_BRIGHT_DOWN, 1, 0)
            "colortemp" -> FrameSpec(OP_SET, SIID_LIGHT, PIID_COLORTEMP, 2, value.coerceIn(2700, 6500))
            "colortemp_up" -> FrameSpec(OP_SET, SIID_SCENE_REL, PIID_REL_TEMP_UP, 1, 0)
            "colortemp_down" -> FrameSpec(OP_SET, SIID_SCENE_REL, PIID_REL_TEMP_DOWN, 1, 0)
            "mode" -> FrameSpec(OP_SET, SIID_LIGHT, PIID_MODE, 1, value.coerceIn(0, 255))
            "scene" -> FrameSpec(OP_SET, SIID_DEFAULT, PIID_LIGHT_MODE_TRIG, 1, value.coerceIn(1, 4))
            "raw" -> {
                if (opCode !in 0..255 || siid !in 0..255 || piid !in 0..255 || pmLen !in 0..4) {
                    null
                } else {
                    FrameSpec(opCode, siid, piid, pmLen, value)
                }
            }
            else -> null
        }
    }

    fun toHex(bytes: ByteArray?): String {
        if (bytes == null) return ""
        val sb = StringBuilder(bytes.size * 2)
        for (b in bytes) {
            sb.append(String.format("%02X", b.toInt() and 0xFF))
        }
        return sb.toString()
    }
}
