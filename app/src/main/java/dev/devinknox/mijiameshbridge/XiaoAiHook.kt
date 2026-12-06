package dev.devinknox.mijiameshbridge

import android.app.AndroidAppHelper
import android.content.Context
import android.net.Uri
import android.os.Bundle
import android.util.Log
import de.robv.android.xposed.XC_MethodHook
import de.robv.android.xposed.XposedBridge
import de.robv.android.xposed.XposedHelpers
import de.robv.android.xposed.callbacks.XC_LoadPackage
import dev.devinknox.mijiameshbridge.voice.model.VoiceCommandConfigCodec
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch
import java.util.LinkedHashMap
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

/**
 * Hook com.miui.voiceassist 的 OperationManager.onInstruction，
 * 将离线 BLE Mesh 灯具语音指令经串行 Kotlin Flow 管线转发至米家本地蓝牙桥接通道
 */
object XiaoAiHook {
    private data class VoiceBridgeTask(
        val dialogId: String,
        val context: Context,
        val opMgr: Any,
        val commands: List<LampCommandParser.ParsedLampCommand>,
        val combinedReplyText: String
    )

    // 进程级协程管线，生命周期随被 Hook 的小爱进程一致；
    // 使用 Dispatchers.IO.limitedParallelism(1) 以避免在宿主进程中触碰 MainDispatcherFactory
    @OptIn(ExperimentalCoroutinesApi::class)
    private val xiaoAiDispatcher = Dispatchers.IO.limitedParallelism(1)
    private val xiaoAiScope = CoroutineScope(
        SupervisorJob() + xiaoAiDispatcher + CoroutineExceptionHandler { _, t ->
            log("Uncaught XiaoAI coroutine error: ${Log.getStackTraceString(t)}")
        }
    )
    private val voiceCommandChannel = Channel<VoiceBridgeTask>(capacity = 16)
    private val collectorStarted = AtomicBoolean(false)
    private val rulesCollectorStarted = AtomicBoolean(false)
    private val rulesRefreshTriggers = MutableSharedFlow<Context>(
        replay = 0,
        extraBufferCapacity = 1,
        onBufferOverflow = BufferOverflow.DROP_OLDEST
    )

    @Volatile
    private var loadedRulesVersion: Long = -1L

    private val RULES_REFRESH_THROTTLE = 1.seconds

    private const val DIALOG_EXPIRE_MS = 15_000L
    private const val MAX_DIALOG_CACHE = 32
    private val handledDialogs = object : LinkedHashMap<String, Long>(MAX_DIALOG_CACHE, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Long>): Boolean {
            return size > MAX_DIALOG_CACHE
        }
    }

    fun init(lpparam: XC_LoadPackage.LoadPackageParam) {
        if (lpparam.processName != "com.miui.voiceassist") {
            return
        }
        log("Initializing XiaoAiHook in process: ${lpparam.processName}")
        ensureVoiceCollectorStarted()
        ensureVoiceRulesSyncStarted(lpparam.classLoader)
        try {
            val opMgrCls = XposedHelpers.findClass(
                "com.xiaomi.voiceassistant.instruction.base.OperationManager",
                lpparam.classLoader
            )
            val insArrCls = XposedHelpers.findClass(
                "[Lcom.xiaomi.ai.api.common.Instruction;",
                lpparam.classLoader
            )
            XposedHelpers.findAndHookMethod(
                opMgrCls,
                "onInstruction",
                insArrCls,
                Boolean::class.javaPrimitiveType,
                object : XC_MethodHook() {
                    override fun beforeHookedMethod(param: MethodHookParam) {
                        handleOnInstruction(lpparam.classLoader, param)
                    }
                }
            )
            log("Hooked OperationManager.onInstruction successfully")
        } catch (t: Throwable) {
            log("Failed to hook OperationManager: ${Log.getStackTraceString(t)}")
        }
        XiaoAiVadHook.init(lpparam)
    }

    private fun ensureVoiceCollectorStarted() {
        if (!collectorStarted.compareAndSet(false, true)) return
        xiaoAiScope.launch {
            voiceCommandChannel.receiveAsFlow().collect { task ->
                executeVoiceBridgeTask(task)
            }
        }
    }

    private fun ensureVoiceRulesSyncStarted(initialCl: ClassLoader) {
        if (!rulesCollectorStarted.compareAndSet(false, true)) return
        xiaoAiScope.launch {
            for (attempt in 0 until 12) {
                val ctx = resolveContext(initialCl)
                if (ctx != null && fetchVoiceRules(ctx)) break
                delay(250.milliseconds)
            }
            rulesRefreshTriggers
                .conflate()
                .collect { ctx ->
                    delay(RULES_REFRESH_THROTTLE)
                    fetchVoiceRules(ctx)
                }
        }
    }

    fun onRemoteVoiceRulesVersion(context: Context, remoteVersion: Long) {
        if (remoteVersion != loadedRulesVersion) {
            rulesRefreshTriggers.tryEmit(context)
        }
    }

    private fun fetchVoiceRules(ctx: Context): Boolean {
        return try {
            val res = ctx.contentResolver.call(
                Uri.parse(BridgeConfigProvider.PROVIDER_URI),
                BridgeConfigProvider.METHOD_GET_VOICE_RULES,
                null,
                null
            ) ?: return false
            val ver = res.getLong(BridgeConfigProvider.KEY_VOICE_RULES_VERSION, 0L)
            val json = res.getString(BridgeConfigProvider.KEY_VOICE_RULES_JSON)
            if (json.isNullOrBlank()) return false
            if (ver == loadedRulesVersion && loadedRulesVersion >= 0L) return true
            val parsed = VoiceCommandConfigCodec.fromJsonString(json)
            if (parsed.isSuccess) {
                val cfg = parsed.getOrThrow()
                LampCommandParser.updateActiveConfig(cfg)
                loadedRulesVersion = ver
                log("Loaded voice rules v$ver (rules=${cfg.rules.size})")
                true
            } else {
                log("Invalid remote voice rules v$ver: ${parsed.exceptionOrNull()?.message}")
                false
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: Throwable) {
            false
        }
    }

    private fun handleOnInstruction(cl: ClassLoader, param: XC_MethodHook.MethodHookParam) {
        val opMgr = param.thisObject ?: return
        val instructions = param.args[0] as? Array<*> ?: return
        if (instructions.isEmpty()) return

        val fullNames = ArrayList<String>(instructions.size)
        var hasReplyOrAction = false
        var insDialogId: String? = null
        for (ins in instructions) {
            if (ins == null) continue
            if (insDialogId.isNullOrBlank()) {
                insDialogId = extractInstructionDialogId(ins)?.takeIf { it.isNotBlank() }
            }
            val fullName = runCatching {
                XposedHelpers.callMethod(ins, "getFullName") as? String
            }.getOrNull() ?: continue
            fullNames.add(fullName)
            if (isReplyOrActionInstruction(fullName)) {
                hasReplyOrAction = true
            }
        }

        var qDialogId: String? = null
        var qText: String? = null
        runCatching {
            val qInfo = XposedHelpers.callMethod(opMgr, "getQueryInfo")
            if (qInfo != null) {
                qDialogId = (XposedHelpers.callMethod(qInfo, "getDialogId") as? String)?.takeIf { it.isNotBlank() }
                qText = XposedHelpers.callMethod(qInfo, "getQueryText") as? String
            }
        }

        val dialogId = insDialogId ?: qDialogId
        var queryText = if (!dialogId.isNullOrBlank()) {
            runCatching {
                XposedHelpers.callMethod(opMgr, "getQueryByDialogId", dialogId) as? String
            }.getOrNull()?.takeIf { it.isNotBlank() }
        } else {
            null
        }
        if (queryText.isNullOrBlank() &&
            (insDialogId.isNullOrBlank() || qDialogId.isNullOrBlank() || qDialogId == insDialogId)
        ) {
            queryText = qText
        }

        val cacheKey = if (!dialogId.isNullOrBlank()) {
            dialogId
        } else {
            "anon_${queryText.orEmpty().hashCode()}_${System.currentTimeMillis() / 4000L}"
        }

        if (isDialogHandledSnapshot(cacheKey)) {
            if (hasReplyOrAction) {
                log("Suppressing duplicate/late cloud chunk for dialogId=$cacheKey names=$fullNames")
                param.result = null
            }
            return
        }

        if (!hasReplyOrAction) {
            if (LampCommandParser.parseAll(queryText, null).isNotEmpty()) {
                log("Ignored non-action chunk for lamp query: dialogId=$cacheKey names=$fullNames")
            }
            return
        }

        val cloudJson = runCatching {
            val apiUtilsCls = XposedHelpers.findClass("com.xiaomi.ai.api.common.APIUtils", cl)
            XposedHelpers.callStaticMethod(apiUtilsCls, "toJsonString", instructions) as? String
        }.getOrNull()

        val commands = LampCommandParser.parseAll(queryText, cloudJson)
        if (commands.isEmpty()) {
            if (LampCommandParser.hasCloudOfflineHint(cloudJson)) {
                log("Pass-through unparsed query with cloud offline hint: dialogId=$cacheKey queryLen=${queryText?.length ?: 0} names=$fullNames")
            }
            return
        }

        // 原子校验并占位，消除解析与分发之间并发流式分片带来的竞态
        if (!tryClaimDialog(cacheKey)) {
            log("Suppressing concurrent duplicate dialogId=$cacheKey names=$fullNames")
            param.result = null
            return
        }
        param.result = null

        val queryLen = queryText?.length ?: 0
        val cmdSummary = commands.joinToString(" -> ") {
            "${it.cmd}(val=${it.value},on=${it.turnOnFirst})"
        }
        log("Intercepted dialogId=$cacheKey queryLen=$queryLen names=$fullNames -> $cmdSummary")

        runCatching {
            val vCls = XposedHelpers.findClass("com.xiaomi.voiceassistant.v", cl)
            val uiBridge = XposedHelpers.callStaticMethod(vCls, "getUiManagerBridge")
            if (uiBridge != null) {
                XposedHelpers.callMethod(uiBridge, "acquireOperationTimeoutLock")
                XposedHelpers.callMethod(uiBridge, "releaseRecognizeTimeoutLock")
            }
        }

        val context = resolveContext(cl)
        if (context == null) {
            log("Context null in XiaoAI for dialogId=$cacheKey, falling back to failure TTS")
            speakWithXiaoAi(opMgr, "卧室灯桥接失败，未获取到上下文")
            return
        }

        val replyText = LampCommandParser.formatCombinedReply(commands)
        val enqueued = voiceCommandChannel.trySend(
            VoiceBridgeTask(cacheKey, context, opMgr, commands, replyText)
        ).isSuccess
        if (!enqueued) {
            speakWithXiaoAi(opMgr, "卧室灯指令队列已满，请稍后再试")
        }
    }

    private suspend fun executeVoiceBridgeTask(task: VoiceBridgeTask) {
        val totalStartMs = System.currentTimeMillis()
        var succeededCount = 0
        val (targetDid, targetMac) = readTargetDeviceConfig(task.context)

        for ((index, parsed) in task.commands.withIndex()) {
            if (index > 0) {
                delay(150.milliseconds)
            }
            val stepStartMs = System.currentTimeMillis()
            val extras = Bundle().apply {
                putString("cmd", parsed.cmd)
                putInt("value", parsed.value)
                putBoolean("turn_on_first", parsed.turnOnFirst)
                if (parsed.cmd == "raw") {
                    putInt("siid", parsed.siid)
                    putInt("piid", parsed.piid)
                    putInt("pm_len", parsed.pmLen)
                    putInt("op_code", parsed.opCode)
                }
                if (targetMac.isNotEmpty()) putString("mac", targetMac)
                if (targetDid.isNotEmpty()) putString("did", targetDid)
            }
            var code = -1
            var msg = "provider returned null"
            var frameHex = ""
            try {
                val res = task.context.contentResolver.call(
                    Uri.parse(BridgeProtocol.PROVIDER_URI),
                    BridgeProtocol.METHOD_BRIDGE,
                    null,
                    extras
                )
                if (res != null) {
                    code = res.getInt("code", -1)
                    msg = res.getString("msg", "")
                    frameHex = res.getString("frameHex", "")
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (t: Throwable) {
                msg = t.message ?: t.javaClass.simpleName
                log("IPC call to Mijia failed (dialogId=${task.dialogId}, step=${index + 1}/${task.commands.size}): ${Log.getStackTraceString(t)}")
            }

            val stepElapsed = System.currentTimeMillis() - stepStartMs
            log("Bridge step ${index + 1}/${task.commands.size} dialogId=${task.dialogId} cmd=${parsed.cmd} val=${parsed.value} code=$code msg=$msg hex=$frameHex elapsed=${stepElapsed}ms")
            if (code == 0) {
                succeededCount++
            } else {
                break
            }
        }

        val totalElapsed = System.currentTimeMillis() - totalStartMs
        log("Bridge finished dialogId=${task.dialogId} succeeded=$succeededCount/${task.commands.size} totalElapsed=${totalElapsed}ms")

        val ttsText = when {
            succeededCount == task.commands.size -> task.combinedReplyText
            succeededCount > 0 -> "部分卧室灯指令执行失败，请重试"
            else -> "卧室灯连接失败，请检查蓝牙"
        }
        speakWithXiaoAi(task.opMgr, ttsText)
    }

    private fun readTargetDeviceConfig(context: Context): Pair<String, String> {
        return runCatching {
            val res = context.contentResolver.call(
                Uri.parse(BridgeConfigProvider.PROVIDER_URI),
                BridgeConfigProvider.METHOD_GET_CONFIG,
                null,
                null
            ) ?: return@runCatching "" to ""
            val did = res.getString(BridgeConfigProvider.KEY_TARGET_DID, "").orEmpty().trim()
            val mac = BridgeProtocol.normalizeMac(res.getString(BridgeConfigProvider.KEY_TARGET_MAC, ""))
            did to mac
        }.getOrDefault("" to "")
    }

    private fun isReplyOrActionInstruction(fullName: String): Boolean {
        return fullName == "SpeechSynthesizer.Speak" ||
            fullName == "SpeechSynthesizer.SpeakStream" ||
            fullName.startsWith("Template.") ||
            fullName.startsWith("FullScreenTemplate.") ||
            fullName.startsWith("MiotController.") ||
            fullName.startsWith("Launcher.") ||
            fullName.startsWith("Application.") ||
            fullName.startsWith("Browser.") ||
            fullName.startsWith("WebSearch.") ||
            fullName.startsWith("Search.") ||
            fullName.startsWith("UIController.") ||
            fullName == "General.ThirdPartyRequest" ||
            fullName.startsWith("Suggestion.")
    }

    private fun extractInstructionDialogId(ins: Any?): String? {
        if (ins == null) return null
        return runCatching {
            val opt = XposedHelpers.callMethod(ins, "getDialogId") ?: return@runCatching null
            val present = XposedHelpers.callMethod(opt, "isPresent") as? Boolean ?: false
            if (present) XposedHelpers.callMethod(opt, "get") as? String else null
        }.getOrNull()
    }

    private fun resolveContext(cl: ClassLoader): Context? {
        val fromV = runCatching {
            val vCls = XposedHelpers.findClass("com.xiaomi.voiceassistant.v", cl)
            XposedHelpers.callStaticMethod(vCls, "getContext") as? Context
        }.getOrNull()
        return fromV ?: AndroidAppHelper.currentApplication()
    }

    private fun speakWithXiaoAi(opMgr: Any, text: String) {
        runCatching {
            XposedHelpers.callMethod(opMgr, "cancelAndAddTts", text, text)
        }.onFailure {
            log("cancelAndAddTts failed: ${it.message}")
        }
    }

    private fun isDialogHandledSnapshot(key: String): Boolean {
        synchronized(handledDialogs) {
            val ts = handledDialogs[key] ?: return false
            if (System.currentTimeMillis() - ts > DIALOG_EXPIRE_MS) {
                handledDialogs.remove(key)
                return false
            }
            return true
        }
    }

    private fun tryClaimDialog(key: String): Boolean {
        synchronized(handledDialogs) {
            val now = System.currentTimeMillis()
            val prev = handledDialogs[key]
            if (prev != null && now - prev <= DIALOG_EXPIRE_MS) {
                return false
            }
            handledDialogs[key] = now
            return true
        }
    }

    private fun log(msg: String) {
        Log.i(BridgeProtocol.TAG, "[XiaoAI] $msg")
        XposedBridge.log("${BridgeProtocol.TAG}[XiaoAI]: $msg")
    }
}
