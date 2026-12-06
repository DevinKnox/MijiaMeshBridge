package dev.devinknox.mijiameshbridge

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.net.Uri
import android.os.Binder
import android.os.Bundle
import android.os.Process

/**
 * 通过 ContentProvider 向授权调用方（本模块、小爱同学、米家、Root/Shell）提供模块配置，
 * 包含小爱慢语速 VAD 设置与可选的目标设备 DID/MAC 配置，避免使用全局可读的 SharedPreferences
 */
class BridgeConfigProvider : ContentProvider() {

    data class VadConfig(
        val enabled: Boolean,
        val tailMs: Int,
        val headMs: Int
    )

    data class DeviceConfig(
        val did: String,
        val mac: String,
        val name: String,
        val model: String
    ) {
        val isManual: Boolean get() = did.isNotBlank() || mac.isNotBlank()
    }

    override fun onCreate(): Boolean = true

    override fun call(method: String, arg: String?, extras: Bundle?): Bundle? {
        val ctx = context ?: return null
        if (!isAuthorizedCaller(ctx)) {
            return null
        }
        return when (method) {
            METHOD_GET_CONFIG -> {
                val vadCfg = loadVadConfig(ctx)
                val deviceCfg = loadDeviceConfig(ctx)
                val rulesVersion = loadVoiceRulesVersion(ctx)
                Bundle().apply {
                    putBoolean(KEY_VAD_ENABLED, vadCfg.enabled)
                    putInt(KEY_VAD_TAIL_MS, vadCfg.tailMs)
                    putInt(KEY_VAD_HEAD_MS, vadCfg.headMs)
                    putLong(KEY_VOICE_RULES_VERSION, rulesVersion)
                    putString(KEY_TARGET_DID, deviceCfg.did)
                    putString(KEY_TARGET_MAC, deviceCfg.mac)
                    putString(KEY_TARGET_NAME, deviceCfg.name)
                    putString(KEY_TARGET_MODEL, deviceCfg.model)
                }
            }
            METHOD_GET_VOICE_RULES -> {
                val rulesVersion = loadVoiceRulesVersion(ctx)
                val rulesJson = dev.devinknox.mijiameshbridge.voice.VoiceConfigStore.readRawJson(ctx)
                Bundle().apply {
                    putLong(KEY_VOICE_RULES_VERSION, rulesVersion)
                    putString(KEY_VOICE_RULES_JSON, rulesJson)
                }
            }
            else -> null
        }
    }

    private fun isAuthorizedCaller(ctx: Context): Boolean {
        val uid = Binder.getCallingUid()
        if (uid == Process.myUid() || uid == Process.ROOT_UID || uid == Process.SHELL_UID) {
            return true
        }
        val pkgs = runCatching { ctx.packageManager.getPackagesForUid(uid) }.getOrNull() ?: return false
        return pkgs.any {
            it == "com.miui.voiceassist" || it == "com.xiaomi.smarthome" || it == ctx.packageName
        }
    }

    override fun query(
        uri: Uri,
        projection: Array<out String>?,
        selection: String?,
        selectionArgs: Array<out String>?,
        sortOrder: String?
    ): Cursor? = null

    override fun getType(uri: Uri): String? = null

    override fun insert(uri: Uri, values: ContentValues?): Uri? = null

    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0

    override fun update(
        uri: Uri,
        values: ContentValues?,
        selection: String?,
        selectionArgs: Array<out String>?
    ): Int = 0

    companion object {
        const val AUTHORITY = "dev.devinknox.mijiameshbridge.config"
        const val PROVIDER_URI = "content://$AUTHORITY"
        const val METHOD_GET_CONFIG = "get_config"
        const val METHOD_GET_VOICE_RULES = "get_voice_rules"

        const val PREFS_NAME = "bridge_prefs"
        const val KEY_VAD_ENABLED = "vad_extend_enabled"
        const val KEY_VAD_TAIL_MS = "vad_tail_ms"
        const val KEY_VAD_HEAD_MS = "vad_head_ms"

        const val KEY_VOICE_RULES_VERSION = "voice_rules_version"
        const val KEY_VOICE_RULES_JSON = "voice_rules_json"

        const val KEY_TARGET_DID = "target_did"
        const val KEY_TARGET_MAC = "target_mac"
        const val KEY_TARGET_NAME = "target_name"
        const val KEY_TARGET_MODEL = "target_model"

        const val DEFAULT_VAD_ENABLED = true
        const val DEFAULT_VAD_TAIL_MS = 1600
        const val DEFAULT_VAD_HEAD_MS = 8000

        fun loadVoiceRulesVersion(context: Context): Long {
            val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            return prefs.getLong(KEY_VOICE_RULES_VERSION, 0L)
        }

        @Synchronized
        fun bumpVoiceRulesVersion(context: Context): Long {
            val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            val next = maxOf(System.currentTimeMillis(), prefs.getLong(KEY_VOICE_RULES_VERSION, 0L) + 1L)
            prefs.edit().putLong(KEY_VOICE_RULES_VERSION, next).commit()
            return next
        }

        fun loadVadConfig(context: Context): VadConfig {
            val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            return VadConfig(
                enabled = prefs.getBoolean(KEY_VAD_ENABLED, DEFAULT_VAD_ENABLED),
                tailMs = prefs.getInt(KEY_VAD_TAIL_MS, DEFAULT_VAD_TAIL_MS),
                headMs = prefs.getInt(KEY_VAD_HEAD_MS, DEFAULT_VAD_HEAD_MS)
            )
        }

        fun saveVadConfig(
            context: Context,
            enabled: Boolean,
            tailMs: Int,
            headMs: Int = DEFAULT_VAD_HEAD_MS
        ) {
            context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .putBoolean(KEY_VAD_ENABLED, enabled)
                .putInt(KEY_VAD_TAIL_MS, tailMs)
                .putInt(KEY_VAD_HEAD_MS, headMs)
                .apply()
        }

        fun loadDeviceConfig(context: Context): DeviceConfig {
            val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            val did = prefs.getString(KEY_TARGET_DID, "").orEmpty().trim()
            val mac = BridgeProtocol.normalizeMac(prefs.getString(KEY_TARGET_MAC, ""))
            val name = prefs.getString(KEY_TARGET_NAME, "").orEmpty().trim()
            val model = prefs.getString(KEY_TARGET_MODEL, "").orEmpty().trim()
            return DeviceConfig(did = did, mac = mac, name = name, model = model)
        }

        fun saveDeviceConfig(
            context: Context,
            did: String,
            mac: String,
            name: String = "",
            model: String = ""
        ) {
            val normalizedDid = did.trim()
            val normalizedMac = BridgeProtocol.normalizeMac(mac)
            context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .putString(KEY_TARGET_DID, normalizedDid)
                .putString(KEY_TARGET_MAC, normalizedMac)
                .putString(KEY_TARGET_NAME, name.trim())
                .putString(KEY_TARGET_MODEL, model.trim())
                .apply()
        }
    }
}
