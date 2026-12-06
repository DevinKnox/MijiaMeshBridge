package dev.devinknox.mijiameshbridge

import android.app.AndroidAppHelper
import android.content.Context
import android.net.Uri
import android.os.Handler
import android.util.Log
import de.robv.android.xposed.XC_MethodHook
import de.robv.android.xposed.XposedBridge
import de.robv.android.xposed.XposedHelpers
import de.robv.android.xposed.callbacks.XC_LoadPackage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

/**
 * 延长小爱同学说话结束后的静音等待时长，适配慢语速场景（已在 voiceassist v6.7.4 验证）
 * 使用合并式 Kotlin Flow + StateFlow 管线实现无阻塞配置实时同步
 * 初始状态保持为 null，在读取到真实配置前完全保留宿主默认行为
 */
object XiaoAiVadHook {
    private val CONFIG_REFRESH_THROTTLE = 1.seconds

    private val _vadConfig = MutableStateFlow<BridgeConfigProvider.VadConfig?>(null)

    @Volatile
    private var lastCloudVadLogMs = 0L

    // 进程级协程管线，生命周期随被 Hook 的小爱进程一致；
    // 使用 Dispatchers.IO.limitedParallelism(1) 以避免在宿主进程中触碰 MainDispatcherFactory
    @OptIn(ExperimentalCoroutinesApi::class)
    private val vadDispatcher = Dispatchers.IO.limitedParallelism(1)
    private val vadScope = CoroutineScope(
        SupervisorJob() + vadDispatcher + CoroutineExceptionHandler { _, t ->
            log("Uncaught VAD config error: ${Log.getStackTraceString(t)}")
        }
    )
    private val refreshTriggers = MutableSharedFlow<ClassLoader>(
        replay = 0,
        extraBufferCapacity = 1,
        onBufferOverflow = BufferOverflow.DROP_OLDEST
    )
    private val collectorStarted = AtomicBoolean(false)

    fun init(lpparam: XC_LoadPackage.LoadPackageParam) {
        val cl = lpparam.classLoader
        ensureRefreshCollectorStarted(cl)

        // Hook A：将小爱从激进云端 VAD 切换为可控本地 VAD
        runCatching {
            val vadUtilsCls = XposedHelpers.findClass("vy.w", cl)
            XposedHelpers.findAndHookMethod(
                vadUtilsCls,
                "isCloudVadOpen",
                object : XC_MethodHook() {
                    override fun beforeHookedMethod(param: MethodHookParam) {
                        refreshTriggers.tryEmit(cl)
                        val cfg = _vadConfig.value ?: return
                        if (cfg.enabled) {
                            param.result = false
                            val now = System.currentTimeMillis()
                            if (now - lastCloudVadLogMs >= 3000L) {
                                lastCloudVadLogMs = now
                                log("isCloudVadOpen -> false (tail=${cfg.tailMs}ms)")
                            }
                        }
                    }
                }
            )
            log("Hooked vy.w.isCloudVadOpen")
        }.onFailure {
            log("Failed to hook vy.w.isCloudVadOpen: ${it.message}")
        }

        // Hook B：在 SpeechRecognizer.Recognize 载荷中显式标记 AsrConfig.vad=false
        runCatching {
            val l0Cls = XposedHelpers.findClass("qx.l0", cl)
            val syACls = XposedHelpers.findClass("sy.a", cl)
            val recognizeCls = XposedHelpers.findClass("com.xiaomi.ai.api.SpeechRecognizer\$Recognize", cl)
            XposedHelpers.findAndHookMethod(
                l0Cls,
                "X0",
                syACls,
                recognizeCls,
                List::class.java,
                object : XC_MethodHook() {
                    override fun beforeHookedMethod(param: MethodHookParam) {
                        val cfg = _vadConfig.value ?: return
                        if (!cfg.enabled) return
                        val recognize = param.args[1] ?: return
                        runCatching {
                            val optAsr = XposedHelpers.callMethod(recognize, "getAsr") ?: return
                            val present = XposedHelpers.callMethod(optAsr, "isPresent") as? Boolean ?: false
                            if (present) {
                                val asrCfg = XposedHelpers.callMethod(optAsr, "get") ?: return
                                XposedHelpers.callMethod(asrCfg, "setVad", false)
                            }
                        }
                    }
                }
            )
            log("Hooked qx.l0.X0 (AsrConfig.setVad)")
        }.onFailure {
            log("Failed to hook qx.l0.X0: ${it.message}")
        }

        // Hook C：覆写本地 Vad2 的 minSil 帧数（每帧 10ms，绕过 wy.a 的 800ms 上限截断）
        runCatching {
            val vad2Cls = XposedHelpers.findClass("com.xiaomi.ai.android.vad.Vad2", cl)
            val ctorHook = object : XC_MethodHook() {
                override fun beforeHookedMethod(param: MethodHookParam) {
                    refreshTriggers.tryEmit(cl)
                    val cfg = _vadConfig.value ?: return
                    if (!cfg.enabled) return
                    val origFrames = param.args[1] as? Int ?: 50
                    val targetFrames = (cfg.tailMs / 10).coerceIn(50, 400)
                    param.args[1] = targetFrames
                    log("Vad2 tail frames: $origFrames -> $targetFrames (${cfg.tailMs}ms)")
                }
            }
            XposedHelpers.findAndHookConstructor(
                vad2Cls,
                Int::class.javaPrimitiveType,
                Int::class.javaPrimitiveType,
                ctorHook
            )
            XposedHelpers.findAndHookConstructor(
                vad2Cls,
                Int::class.javaPrimitiveType,
                Int::class.javaPrimitiveType,
                Int::class.javaPrimitiveType,
                Int::class.javaPrimitiveType,
                ctorHook
            )
            log("Hooked Vad2 constructors")
        }.onFailure {
            log("Failed to hook Vad2 constructors: ${it.message}")
        }

        // Hook D：延长 VadDetector (oy.v.d()) 的起说前无语音超时缓存上限
        runCatching {
            val vadDetectorCls = XposedHelpers.findClass("oy.v", cl)
            XposedHelpers.findAndHookMethod(
                vadDetectorCls,
                "d",
                object : XC_MethodHook() {
                    override fun beforeHookedMethod(param: MethodHookParam) {
                        val cfg = _vadConfig.value ?: return
                        if (!cfg.enabled) return
                        val targetBytes = ((cfg.headMs / 1000L) * 32000L).toInt().coerceIn(160000, 480000)
                        param.result = targetBytes
                    }
                }
            )
            log("Hooked oy.v.d (no-speech timeout)")
        }.onFailure {
            log("Failed to hook oy.v.d: ${it.message}")
        }

        // Hook E：延长 EngineBridge 中 2000ms 的 MSG_VAD 局部结果兜底计时器
        runCatching {
            val innerBCls = XposedHelpers.findClass("qx.q\$b", cl)
            val tyBCls = XposedHelpers.findClass("ty.b", cl)
            XposedHelpers.findAndHookMethod(
                innerBCls,
                "onPartialResults",
                tyBCls,
                object : XC_MethodHook() {
                    override fun afterHookedMethod(param: MethodHookParam) {
                        val cfg = _vadConfig.value ?: return
                        if (!cfg.enabled) return
                        runCatching {
                            val outerField = param.thisObject.javaClass.declaredFields
                                .firstOrNull { it.type.name == "qx.q" } ?: return
                            outerField.isAccessible = true
                            val outerQ = outerField.get(param.thisObject) ?: return
                            val handler = XposedHelpers.getObjectField(outerQ, "C") as? Handler ?: return
                            if (handler.hasMessages(1)) {
                                handler.removeMessages(1)
                                val delayMs = (cfg.tailMs + 1800L).coerceAtLeast(3500L)
                                handler.sendEmptyMessageDelayed(1, delayMs)
                            }
                        }
                    }
                }
            )
            log("Hooked qx.q\$b.onPartialResults (MSG_VAD delay)")
        }.onFailure {
            log("Failed to hook qx.q\$b.onPartialResults: ${it.message}")
        }
    }

    private fun ensureRefreshCollectorStarted(initialCl: ClassLoader) {
        if (!collectorStarted.compareAndSet(false, true)) return
        vadScope.launch {
            // 首次语音唤醒前短暂等待 Application.onCreate() 初始化完成
            for (attempt in 0 until 12) {
                if (fetchConfig(initialCl)) break
                delay(250.milliseconds)
            }
            refreshTriggers
                .conflate()
                .collect { cl ->
                    delay(CONFIG_REFRESH_THROTTLE)
                    fetchConfig(cl)
                }
        }
    }

    private fun fetchConfig(cl: ClassLoader): Boolean {
        try {
            val ctx = resolveContext(cl) ?: return false
            val res = ctx.contentResolver.call(
                Uri.parse(BridgeConfigProvider.PROVIDER_URI),
                BridgeConfigProvider.METHOD_GET_CONFIG,
                null,
                null
            ) ?: return false
            val newCfg = BridgeConfigProvider.VadConfig(
                enabled = res.getBoolean(
                    BridgeConfigProvider.KEY_VAD_ENABLED,
                    BridgeConfigProvider.DEFAULT_VAD_ENABLED
                ),
                tailMs = res.getInt(
                    BridgeConfigProvider.KEY_VAD_TAIL_MS,
                    BridgeConfigProvider.DEFAULT_VAD_TAIL_MS
                ),
                headMs = res.getInt(
                    BridgeConfigProvider.KEY_VAD_HEAD_MS,
                    BridgeConfigProvider.DEFAULT_VAD_HEAD_MS
                )
            )
            if (newCfg != _vadConfig.value) {
                _vadConfig.value = newCfg
                log("Loaded config: enabled=${newCfg.enabled}, tail=${newCfg.tailMs}ms, head=${newCfg.headMs}ms")
            }
            val rulesVersion = res.getLong(BridgeConfigProvider.KEY_VOICE_RULES_VERSION, -1L)
            if (rulesVersion >= 0L) {
                XiaoAiHook.onRemoteVoiceRulesVersion(ctx, rulesVersion)
            }
            return true
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: Throwable) {
            return false
        }
    }

    private fun resolveContext(cl: ClassLoader): Context? {
        val fromV = runCatching {
            val vCls = XposedHelpers.findClass("com.xiaomi.voiceassistant.v", cl)
            XposedHelpers.callStaticMethod(vCls, "getContext") as? Context
        }.getOrNull()
        return fromV ?: AndroidAppHelper.currentApplication()
    }

    private fun log(msg: String) {
        Log.i(BridgeProtocol.TAG, "[XiaoAI-VAD] $msg")
        XposedBridge.log("${BridgeProtocol.TAG}[XiaoAI-VAD]: $msg")
    }
}
