package dev.devinknox.mijiameshbridge

import android.content.ContentProvider
import android.content.Context
import android.net.Uri
import android.os.Binder
import android.os.Bundle
import android.os.Looper
import android.os.Process
import android.os.SystemClock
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
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import java.lang.reflect.Proxy
import java.util.UUID
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.resume
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/**
 * Hook com.xiaomi.smarthome：
 * - 在 :widgetControl（导出 MijiaStateProvider）中校验调用方 UID，并通过同 UID IPC 转发至 WidgetMainProcessContentProvider
 * - 在 com.xiaomi.smarthome 主进程中校验 UID 与目标设备，从米家内存/MMKV 动态解析设备 token（不硬编码凭据），
 *   并通过串行 Kotlin Flow 管线执行 BLE Mesh 指令
 */
object MijiaHook {
    private const val CONNECT_STATUS_CONNECTED = 2
    private val IDLE_DISCONNECT_TIMEOUT = 5.minutes
    private const val REQUEST_TIMEOUT_MS = 26_000L
    private val RECONNECT_RETRY_CODES = setOf(-1, -6, -7, -8, -18, -28, -32)

    private data class ResolvedDevice(
        val did: String,
        val mac: String,
        val model: String,
        val name: String,
        val token: String
    )

    private data class BridgeTask(
        val requestId: String,
        val classLoader: ClassLoader,
        val extras: Bundle,
        val deadlineElapsedMs: Long,
        val resultFuture: CompletableFuture<Bundle>?
    )

    // 进程级协程管线，生命周期随被 Hook 的米家进程一致；
    // 使用 Dispatchers.IO.limitedParallelism(1) 以避免在宿主进程中触碰 MainDispatcherFactory
    @OptIn(ExperimentalCoroutinesApi::class)
    private val bleDispatcher = Dispatchers.IO.limitedParallelism(1)
    private val bleScope = CoroutineScope(
        SupervisorJob() + bleDispatcher + CoroutineExceptionHandler { _, t ->
            log("Uncaught BLE coroutine error: ${Log.getStackTraceString(t)}")
        }
    )
    private val bleMutex = Mutex()
    private val pipelinesStarted = AtomicBoolean(false)
    private val commandChannel = Channel<BridgeTask>(capacity = 32)
    private val idleResetFlow = MutableSharedFlow<Pair<Any, String>?>(
        replay = 0,
        extraBufferCapacity = 1,
        onBufferOverflow = BufferOverflow.DROP_OLDEST
    )

    fun init(lpparam: XC_LoadPackage.LoadPackageParam) {
        when (lpparam.processName) {
            "com.xiaomi.smarthome:widgetControl" -> hookWidgetControlForwarder(lpparam)
            "com.xiaomi.smarthome" -> hookMainProcessProvider(lpparam)
        }
    }

    private fun ensurePipelinesStarted() {
        if (!pipelinesStarted.compareAndSet(false, true)) return

        bleScope.launch {
            commandChannel.receiveAsFlow().collect { task ->
                val result = try {
                    if (SystemClock.elapsedRealtime() >= task.deadlineElapsedMs) {
                        Bundle().apply {
                            putInt("code", -14)
                            putString("msg", "request expired before execution (req=${task.requestId})")
                            putString("cmd", task.extras.getString("cmd") ?: "")
                        }
                    } else {
                        bleMutex.withLock {
                            executeBridgeCall(
                                task.requestId,
                                task.classLoader,
                                task.extras,
                                task.deadlineElapsedMs
                            )
                        }
                    }
                } catch (ce: CancellationException) {
                    task.resultFuture?.completeExceptionally(ce)
                    throw ce
                } catch (t: Throwable) {
                    log("BLE task req=${task.requestId} failed: ${Log.getStackTraceString(t)}")
                    Bundle().apply {
                        putInt("code", -15)
                        putString("msg", "bridge exception: ${t.message ?: t.javaClass.simpleName}")
                    }
                }
                task.resultFuture?.complete(result)
            }
        }

        bleScope.launch {
            idleResetFlow.collectLatest { target ->
                if (target == null) return@collectLatest
                delay(IDLE_DISCONNECT_TIMEOUT)
                val (btMgr, mac) = target
                bleMutex.withLock {
                    log("Idle timeout reached, disconnecting $mac")
                    disconnectQuietly(btMgr, mac)
                }
            }
        }
    }

    private fun isAuthorizedExternalCaller(ctx: Context): Boolean {
        val uid = Binder.getCallingUid()
        if (uid == Process.myUid() || uid == Process.ROOT_UID || uid == Process.SHELL_UID) {
            return true
        }
        val pkgs = runCatching { ctx.packageManager.getPackagesForUid(uid) }.getOrNull() ?: return false
        return pkgs.any { it in BridgeProtocol.AUTHORIZED_CALLER_PACKAGES }
    }

    private fun hookWidgetControlForwarder(lpparam: XC_LoadPackage.LoadPackageParam) {
        log("[widgetControl] Initializing forwarder hook")
        try {
            val providerCls = XposedHelpers.findClass(
                "com.xiaomi.smarthome.control.MijiaStateProvider",
                lpparam.classLoader
            )
            XposedHelpers.findAndHookMethod(
                providerCls,
                "call",
                String::class.java,
                String::class.java,
                String::class.java,
                Bundle::class.java,
                object : XC_MethodHook() {
                    override fun beforeHookedMethod(param: MethodHookParam) {
                        val method = param.args[1] as? String ?: return
                        if (method != BridgeProtocol.METHOD_BRIDGE) return

                        val ctx = (param.thisObject as? ContentProvider)?.context
                        if (ctx == null) {
                            log("[widgetControl] ContentProvider context is null")
                            param.result = Bundle().apply {
                                putInt("code", -12)
                                putString("msg", "widgetControl provider context null")
                            }
                            return
                        }

                        if (!isAuthorizedExternalCaller(ctx)) {
                            val callerUid = Binder.getCallingUid()
                            log("[widgetControl] Rejected unauthorized caller uid=$callerUid")
                            param.result = Bundle().apply {
                                putInt("code", -403)
                                putString("msg", "unauthorized caller uid=$callerUid")
                            }
                            return
                        }

                        val arg = param.args[2] as? String
                        val extras = param.args[3] as? Bundle ?: Bundle()
                        val res = try {
                            ctx.contentResolver.call(
                                Uri.parse(BridgeProtocol.MAIN_PROCESS_PROVIDER_URI),
                                BridgeProtocol.METHOD_BRIDGE,
                                arg,
                                extras
                            )
                        } catch (t: Throwable) {
                            log("[widgetControl] Forward to main process failed: ${Log.getStackTraceString(t)}")
                            Bundle().apply {
                                putInt("code", -15)
                                putString("msg", "forward exception: ${t.message}")
                            }
                        }

                        val finalRes = res ?: Bundle().apply {
                            putInt("code", -15)
                            putString("msg", "main process provider returned null")
                        }
                        log("[widgetControl] Forwarded cmd=${extras.getString("cmd")} -> code=${finalRes.getInt("code", -999)}")
                        param.result = finalRes
                    }
                }
            )
            log("[widgetControl] Hooked MijiaStateProvider.call successfully")
        } catch (t: Throwable) {
            log("[widgetControl] Failed to hook MijiaStateProvider: ${Log.getStackTraceString(t)}")
        }
    }

    private fun hookMainProcessProvider(lpparam: XC_LoadPackage.LoadPackageParam) {
        log("Initializing MijiaHook in main process: ${lpparam.processName}")
        ensurePipelinesStarted()
        try {
            val providerCls = XposedHelpers.findClass(
                "com.xiaomi.smarthome.widget.WidgetMainProcessContentProvider",
                lpparam.classLoader
            )
            XposedHelpers.findAndHookMethod(
                providerCls,
                "call",
                String::class.java,
                String::class.java,
                Bundle::class.java,
                object : XC_MethodHook() {
                    override fun beforeHookedMethod(param: MethodHookParam) {
                        val method = param.args[0] as? String ?: return
                        if (method != BridgeProtocol.METHOD_BRIDGE) return

                        val callingUid = Binder.getCallingUid()
                        if (callingUid != Process.myUid() && callingUid != Process.ROOT_UID) {
                            log("Rejected direct main-process call from uid=$callingUid")
                            param.result = Bundle().apply {
                                putInt("code", -403)
                                putString("msg", "unauthorized main-process caller uid=$callingUid")
                            }
                            return
                        }

                        val extras = Bundle(param.args[2] as? Bundle ?: Bundle())
                        val requestId = UUID.randomUUID().toString().substring(0, 8)
                        val deadlineElapsedMs = SystemClock.elapsedRealtime() + REQUEST_TIMEOUT_MS

                        if (Looper.myLooper() == Looper.getMainLooper()) {
                            log("Warning: called on MainLooper, dispatching async (req=$requestId)")
                            val queued = commandChannel.trySend(
                                BridgeTask(requestId, lpparam.classLoader, extras, deadlineElapsedMs, null)
                            ).isSuccess
                            param.result = Bundle().apply {
                                putInt("code", if (queued) 1 else -15)
                                putBoolean("async", true)
                                putString(
                                    "msg",
                                    if (queued) "accepted async (req=$requestId)" else "command queue full"
                                )
                            }
                            return
                        }

                        val future = CompletableFuture<Bundle>()
                        val sent = commandChannel.trySend(
                            BridgeTask(requestId, lpparam.classLoader, extras, deadlineElapsedMs, future)
                        )
                        if (sent.isFailure) {
                            param.result = Bundle().apply {
                                putInt("code", -15)
                                putString("msg", "command queue full")
                            }
                            return
                        }

                        param.result = try {
                            future.get(REQUEST_TIMEOUT_MS + 1_500L, TimeUnit.MILLISECONDS)
                        } catch (t: Throwable) {
                            log("Bridge call future error req=$requestId: ${t.message}")
                            Bundle().apply {
                                putInt("code", -14)
                                putString("msg", "timeout or error (req=$requestId): ${t.message ?: t.javaClass.simpleName}")
                            }
                        }
                    }
                }
            )
            log("Hooked WidgetMainProcessContentProvider.call successfully")
        } catch (t: Throwable) {
            log("Failed to hook WidgetMainProcessContentProvider: ${Log.getStackTraceString(t)}")
        }
    }

    private suspend fun executeBridgeCall(
        requestId: String,
        cl: ClassLoader,
        extras: Bundle,
        deadlineElapsedMs: Long
    ): Bundle {
        val startMs = System.currentTimeMillis()
        val cmd = (extras.getString("cmd") ?: "ping").trim().lowercase()
        val requestedMac = BridgeProtocol.normalizeMac(extras.getString("mac"))
        val requestedDid = extras.getString("did").orEmpty().trim()
        val value = extras.getInt("value", 0)
        val siid = extras.getInt("siid", 0)
        val piid = extras.getInt("piid", 0)
        val pmLen = extras.getInt("pm_len", 1)
        val opCode = extras.getInt("op_code", BridgeProtocol.OP_SET)
        val turnOnFirst = extras.getBoolean("turn_on_first", false)

        val out = Bundle().apply {
            putString("mac", requestedMac)
            putString("did", requestedDid)
            putString("cmd", cmd)
        }

        if (requestedMac.isNotEmpty() && !BridgeProtocol.isValidMac(requestedMac)) {
            out.putInt("code", -400)
            out.putString("msg", "MAC 地址格式无效")
            out.putLong("elapsedMs", System.currentTimeMillis() - startMs)
            return out
        }
        if (requestedDid.isNotEmpty() && !BridgeProtocol.isValidDid(requestedDid)) {
            out.putInt("code", -400)
            out.putString("msg", "DID 格式无效")
            out.putLong("elapsedMs", System.currentTimeMillis() - startMs)
            return out
        }

        val btMgr = obtainBluetoothManager(cl)
        if (btMgr == null) {
            out.putInt("code", -12)
            out.putString("msg", "XmBluetoothManager instance unavailable")
            out.putLong("elapsedMs", System.currentTimeMillis() - startMs)
            return out
        }

        val coreReady = ensureCoreReady(cl)
        out.putBoolean("coreReady", coreReady)

        val btOpen = runCatching {
            XposedHelpers.callMethod(btMgr, "isBluetoothOpen") as? Boolean
        }.getOrNull()
        if (btOpen != null) {
            out.putBoolean("btOpen", btOpen)
        }

        val target = resolveTargetDevice(cl, requestedMac, requestedDid)
        if (target == null) {
            val notFoundMsg = if (requestedMac.isNotEmpty() || requestedDid.isNotEmpty()) {
                "未在米家已绑定设备中找到指定的 DID/MAC"
            } else {
                "未在米家缓存中找到适配的目标蓝牙灯，请在应用内配置 DID 与 MAC"
            }
            out.putInt("code", -16)
            out.putString("msg", notFoundMsg)
            out.putLong("elapsedMs", System.currentTimeMillis() - startMs)
            log("Target device not resolved req=$requestId hasDid=${requestedDid.isNotEmpty()} hasMac=${requestedMac.isNotEmpty()}")
            return out
        }

        val mac = target.mac
        val did = target.did
        val token = target.token
        out.putString("mac", mac)
        out.putString("did", did)
        out.putString("model", target.model)
        out.putString("name", target.name)

        val connectStatus = getConnectStatus(btMgr, mac)
        out.putInt("connectStatus", connectStatus)
        out.putBoolean("connected", connectStatus == CONNECT_STATUS_CONNECTED)

        if (cmd == "ping" || cmd == "status") {
            out.putInt("code", 0)
            out.putString("msg", if (connectStatus == CONNECT_STATUS_CONNECTED) "connected" else "ready")
            out.putLong("elapsedMs", System.currentTimeMillis() - startMs)
            log("ping did=$did mac=$mac model=${target.model} coreReady=$coreReady btOpen=$btOpen connectStatus=$connectStatus")
            return out
        }

        if (cmd == "disconnect") {
            cancelIdleDisconnect()
            val disconnectedOk = disconnectQuietly(btMgr, mac)
            val afterStatus = getConnectStatus(btMgr, mac)
            out.putInt("connectStatus", afterStatus)
            out.putBoolean("connected", afterStatus == CONNECT_STATUS_CONNECTED)
            out.putInt("code", if (disconnectedOk) 0 else -10)
            out.putString("msg", if (disconnectedOk) "disconnected" else "disconnect failed")
            out.putLong("elapsedMs", System.currentTimeMillis() - startMs)
            log("disconnect mac=$mac ok=$disconnectedOk status=$afterStatus")
            return out
        }

        val frameSpec = BridgeProtocol.resolveCommand(cmd, value, siid, piid, pmLen, opCode)
        if (frameSpec == null) {
            out.putInt("code", -3)
            out.putString("msg", "unsupported cmd or invalid frame params: $cmd")
            out.putLong("elapsedMs", System.currentTimeMillis() - startMs)
            return out
        }

        if (btOpen == false) {
            out.putInt("code", -5)
            out.putString("msg", "bluetooth disabled")
            out.putLong("elapsedMs", System.currentTimeMillis() - startMs)
            return out
        }

        if (SystemClock.elapsedRealtime() >= deadlineElapsedMs) {
            out.putInt("code", -14)
            out.putString("msg", "deadline exceeded before connect (req=$requestId)")
            out.putLong("elapsedMs", System.currentTimeMillis() - startMs)
            return out
        }

        if (token.isBlank()) {
            out.putInt("code", -13)
            out.putString("msg", "device token unavailable in MiHome")
            out.putLong("elapsedMs", System.currentTimeMillis() - startMs)
            return out
        }

        val connRes = ensureConnected(cl, btMgr, mac, did, token, forceReconnect = false, deadlineElapsedMs)
        if (connRes.first != 0) {
            out.putInt("code", connRes.first)
            out.putString("msg", "bleMeshConnect failed: ${connRes.second}")
            out.putLong("elapsedMs", System.currentTimeMillis() - startMs)
            log("bleMeshConnect failed req=$requestId code=${connRes.first} msg=${connRes.second}")
            return out
        }

        // 若请求先开灯（如关灯状态下切换模式/亮度/色温），先下发开灯帧
        if (turnOnFirst && cmd !in setOf("on", "off", "toggle")) {
            if (SystemClock.elapsedRealtime() >= deadlineElapsedMs) {
                scheduleIdleDisconnect(btMgr, mac)
                out.putInt("code", -14)
                out.putString("msg", "deadline exceeded before turnOnFirst write (req=$requestId)")
                out.putLong("elapsedMs", System.currentTimeMillis() - startMs)
                return out
            }
            val onBytes = BridgeProtocol.resolveCommand("on")!!.toBytes()
            val onWriteRes = encryptAndWrite(cl, btMgr, mac, did, token, onBytes, deadlineElapsedMs)
            if (onWriteRes.first != 0) {
                scheduleIdleDisconnect(btMgr, mac)
                out.putInt("code", onWriteRes.first)
                out.putString("msg", "turnOnFirst failed: ${onWriteRes.second}")
                out.putLong("elapsedMs", System.currentTimeMillis() - startMs)
                return out
            }
            delay(150.milliseconds)
        }

        if (SystemClock.elapsedRealtime() >= deadlineElapsedMs) {
            scheduleIdleDisconnect(btMgr, mac)
            out.putInt("code", -14)
            out.putString("msg", "deadline exceeded before BLE write (req=$requestId)")
            out.putLong("elapsedMs", System.currentTimeMillis() - startMs)
            return out
        }

        val frameBytes = frameSpec.toBytes()
        val hex = BridgeProtocol.toHex(frameBytes)
        out.putString("frameHex", hex)

        val writeRes = encryptAndWrite(cl, btMgr, mac, did, token, frameBytes, deadlineElapsedMs)
        out.putInt("code", writeRes.first)
        out.putString("msg", writeRes.second)
        out.putBoolean("connected", getConnectStatus(btMgr, mac) == CONNECT_STATUS_CONNECTED)
        out.putLong("elapsedMs", System.currentTimeMillis() - startMs)

        scheduleIdleDisconnect(btMgr, mac)
        log("req=$requestId cmd=$cmd val=$value turnOnFirst=$turnOnFirst hex=$hex -> code=${writeRes.first} (${writeRes.second}) in ${System.currentTimeMillis() - startMs}ms")
        return out
    }

    private suspend fun ensureCoreReady(cl: ClassLoader): Boolean {
        val coreApiCls = XposedHelpers.findClass("com.xiaomi.smarthome.frame.core.CoreApi", cl)
        val coreApi = XposedHelpers.callStaticMethod(coreApiCls, "Oooo000") ?: return false
        for (i in 0 until 40) {
            val ready = runCatching {
                XposedHelpers.callMethod(coreApi, "OoooOo0") as? Boolean ?: false
            }.getOrDefault(false)
            if (ready) return true
            delay(150.milliseconds)
        }
        return false
    }

    /**
     * 在米家已绑定设备中解析目标设备与 token：
     * - 若调用方指定 did 或 mac，则仅在已绑定设备中精确匹配，禁止探测未绑定外设
     * - 若未指定，则在已绑定设备中自动识别适配的 lemesh BLE 灯具
     */
    private fun resolveTargetDevice(
        cl: ClassLoader,
        requestedMac: String,
        requestedDid: String
    ): ResolvedDevice? {
        val mmkvDevices = loadMmkvDevices(cl)

        if (requestedDid.isNotEmpty() || requestedMac.isNotEmpty()) {
            val fromMmkv = mmkvDevices.firstOrNull { dev ->
                val didMatches = requestedDid.isEmpty() || dev.did == requestedDid
                val macMatches = requestedMac.isEmpty() || dev.mac == requestedMac
                didMatches && macMatches && BridgeProtocol.isValidMac(dev.mac) && dev.did.isNotEmpty()
            }
            if (fromMmkv != null) {
                val resolvedToken = fromMmkv.token.ifBlank {
                    resolveTokenFromMgr(cl, fromMmkv.mac, fromMmkv.did).orEmpty()
                }
                return fromMmkv.copy(token = resolvedToken)
            }

            val fromMgr = resolveDeviceFromMgr(cl, requestedMac, requestedDid)
            if (fromMgr != null) {
                val didMatches = requestedDid.isEmpty() || fromMgr.did == requestedDid
                val macMatches = requestedMac.isEmpty() || fromMgr.mac == requestedMac
                if (didMatches && macMatches && BridgeProtocol.isValidMac(fromMgr.mac) && fromMgr.did.isNotEmpty()) {
                    val resolvedToken = fromMgr.token.ifBlank {
                        resolveTokenFromMmkv(cl, fromMgr.mac, fromMgr.did).orEmpty()
                    }
                    return fromMgr.copy(token = resolvedToken)
                }
            }
            return null
        }

        // 未指定目标时从米家本地缓存自动匹配适配灯具
        val autoMatched = mmkvDevices.firstOrNull {
            it.model == BridgeProtocol.DEFAULT_MODEL && BridgeProtocol.isValidMac(it.mac) && it.did.isNotEmpty()
        } ?: mmkvDevices.firstOrNull {
            it.model.startsWith(BridgeProtocol.SUPPORTED_MODEL_PREFIX) &&
                BridgeProtocol.isValidMac(it.mac) &&
                it.did.isNotEmpty()
        } ?: findAutoDeviceInMgr(cl)

        return autoMatched?.let { dev ->
            if (dev.token.isNotBlank()) {
                dev
            } else {
                val tok = resolveTokenFromMgr(cl, dev.mac, dev.did)
                    ?: resolveTokenFromMmkv(cl, dev.mac, dev.did)
                    ?: ""
                dev.copy(token = tok)
            }
        }
    }

    private fun loadMmkvDevices(cl: ClassLoader): List<ResolvedDevice> {
        return runCatching {
            val mmkvCls = XposedHelpers.findClass("com.tencent.mmkv.MMKV", cl)
            val mmkv = XposedHelpers.callStaticMethod(mmkvCls, "mmkvWithID", "smart.widget.base.data.info", 2)
                ?: return@runCatching emptyList()
            val rawJson = XposedHelpers.callMethod(mmkv, "decodeString", "key_widget_multi_device_origin_data") as? String
                ?: return@runCatching emptyList()
            val arr = JSONArray(rawJson)
            val out = ArrayList<ResolvedDevice>(arr.length())
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val did = obj.optString("did").trim()
                val mac = BridgeProtocol.normalizeMac(obj.optString("mac"))
                val model = obj.optString("model").trim()
                val name = obj.optString("name").trim()
                val token = obj.optString("token").trim()
                if (did.isNotEmpty() || mac.isNotEmpty()) {
                    out.add(ResolvedDevice(did = did, mac = mac, model = model, name = name, token = token))
                }
            }
            out
        }.getOrDefault(emptyList())
    }

    private fun resolveDeviceFromMgr(cl: ClassLoader, mac: String, did: String): ResolvedDevice? {
        return runCatching {
            val mgrCls = XposedHelpers.findClass("com.xiaomi.smarthome.device.o00O0O", cl)
            val mgr = XposedHelpers.callStaticMethod(mgrCls, "OooOOO") ?: return@runCatching null
            val dev = (if (mac.isNotEmpty()) XposedHelpers.callMethod(mgr, "OooOO0O", mac) else null)
                ?: (if (did.isNotEmpty()) XposedHelpers.callMethod(mgr, "OooOo00", did) else null)
                ?: return@runCatching null
            extractDeviceObject(dev)
        }.getOrNull()
    }

    private fun findAutoDeviceInMgr(cl: ClassLoader): ResolvedDevice? {
        return runCatching {
            val mgrCls = XposedHelpers.findClass("com.xiaomi.smarthome.device.o00O0O", cl)
            val mgr = XposedHelpers.callStaticMethod(mgrCls, "OooOOO") ?: return@runCatching null
            val list = runCatching { XposedHelpers.callMethod(mgr, "OooOOOo") as? Collection<*> }.getOrNull()
                ?: return@runCatching null
            val parsed = list.mapNotNull { it?.let(::extractDeviceObject) }
            parsed.firstOrNull {
                it.model == BridgeProtocol.DEFAULT_MODEL && BridgeProtocol.isValidMac(it.mac) && it.did.isNotEmpty()
            } ?: parsed.firstOrNull {
                it.model.startsWith(BridgeProtocol.SUPPORTED_MODEL_PREFIX) &&
                    BridgeProtocol.isValidMac(it.mac) &&
                    it.did.isNotEmpty()
            }
        }.getOrNull()
    }

    private fun extractDeviceObject(dev: Any): ResolvedDevice? {
        val did = (runCatching { XposedHelpers.getObjectField(dev, "did") as? String }.getOrNull()).orEmpty().trim()
        val mac = BridgeProtocol.normalizeMac(
            runCatching { XposedHelpers.getObjectField(dev, "mac") as? String }.getOrNull()
        )
        val model = (runCatching { XposedHelpers.getObjectField(dev, "model") as? String }.getOrNull()).orEmpty().trim()
        val name = (runCatching { XposedHelpers.getObjectField(dev, "name") as? String }.getOrNull()).orEmpty().trim()
        val token = (runCatching { XposedHelpers.getObjectField(dev, "token") as? String }.getOrNull()).orEmpty().trim()
        if (did.isEmpty() && mac.isEmpty()) return null
        return ResolvedDevice(did = did, mac = mac, model = model, name = name, token = token)
    }

    private fun resolveTokenFromMgr(cl: ClassLoader, mac: String, did: String): String? {
        return resolveDeviceFromMgr(cl, mac, did)?.token?.takeIf { it.isNotBlank() }
    }

    private fun resolveTokenFromMmkv(cl: ClassLoader, mac: String, did: String): String? {
        return loadMmkvDevices(cl).firstOrNull {
            (it.did == did || it.mac.equals(mac, ignoreCase = true)) && it.token.isNotBlank()
        }?.token
    }

    private suspend fun obtainBluetoothManager(cl: ClassLoader): Any? {
        val xmCls = XposedHelpers.findClass("com.xiaomi.smarthome.bluetooth.XmBluetoothManager", cl)
        var inst = XposedHelpers.callStaticMethod(xmCls, "getInstance")
        if (inst != null) return inst

        for (i in 0 until 15) {
            delay(200.milliseconds)
            inst = XposedHelpers.callStaticMethod(xmCls, "getInstance")
            if (inst != null) return inst
        }

        return runCatching {
            val bmCls = XposedHelpers.findClass("com.xiaomi.smarthome.device.bluetooth.BluetoothManager", cl)
            XposedHelpers.newInstance(bmCls)
        }.onFailure {
            log("Fallback BluetoothManager() failed: ${it.message}")
        }.getOrNull() ?: XposedHelpers.callStaticMethod(xmCls, "getInstance")
    }

    private fun getConnectStatus(btMgr: Any, mac: String): Int {
        return runCatching {
            XposedHelpers.callMethod(btMgr, "getConnectStatus", mac) as? Int ?: -1
        }.getOrDefault(-1)
    }

    private suspend fun ensureConnected(
        cl: ClassLoader,
        btMgr: Any,
        mac: String,
        did: String,
        token: String,
        forceReconnect: Boolean,
        deadlineElapsedMs: Long
    ): Pair<Int, String> {
        if (!forceReconnect && getConnectStatus(btMgr, mac) == CONNECT_STATUS_CONNECTED) {
            return 0 to "already_connected"
        }

        if (forceReconnect) {
            disconnectQuietly(btMgr, mac)
            delay(300.milliseconds)
        }

        var code = bleMeshConnectOnce(cl, mac, did, token, deadlineElapsedMs)
        if (code != 0 && SystemClock.elapsedRealtime() + 2_000L < deadlineElapsedMs) {
            log("bleMeshConnect attempt 1 returned code=$code, retrying after disconnect")
            disconnectQuietly(btMgr, mac)
            delay(500.milliseconds)
            code = bleMeshConnectOnce(cl, mac, did, token, deadlineElapsedMs)
        }
        if (code != 0) {
            return code to codeToString(cl, code)
        }

        enableNotifyBestEffort(cl, btMgr, mac)
        return 0 to "connected"
    }

    private suspend fun bleMeshConnectOnce(
        cl: ClassLoader,
        mac: String,
        did: String,
        token: String,
        deadlineElapsedMs: Long
    ): Int {
        if (!ensureCoreReady(cl)) {
            log("CoreApi not ready in bleMeshConnectOnce")
            return -12
        }

        val remainingMs = (deadlineElapsedMs - SystemClock.elapsedRealtime()).coerceAtLeast(0L)
        if (remainingMs < 1_000L) {
            return -14
        }
        val waitTimeout = minOf(18_000L, remainingMs).milliseconds

        val builderCls = XposedHelpers.findClass(
            "com.xiaomi.smarthome.library.bluetooth.BleConnectOptions\$OooO0O0",
            cl
        )
        val builder = XposedHelpers.newInstance(builderCls)
        XposedHelpers.setIntField(builder, "OooO00o", 2)
        XposedHelpers.setIntField(builder, "OooO0O0", 2)
        XposedHelpers.setIntField(builder, "OooO0OO", 35000)
        XposedHelpers.setIntField(builder, "OooO0Oo", 20000)

        val optsCls = XposedHelpers.findClass(
            "com.xiaomi.smarthome.library.bluetooth.BleConnectOptions",
            cl
        )
        val bleOpts = XposedHelpers.newInstance(optsCls, builder)

        val secOptsCls = XposedHelpers.findClass(
            "com.xiaomi.smarthome.core.server.internal.bluetooth.security.SecureConnectOptions",
            cl
        )
        val secOpts = XposedHelpers.newInstance(secOptsCls)
        XposedHelpers.setObjectField(secOpts, "OooOo0", bleOpts)

        val lastCode = withTimeoutOrNull(waitTimeout) {
            callbackFlow<Int> {
                val mi3Cls = XposedHelpers.findClass("_m_j.mi3", cl)
                val completed = AtomicBoolean(false)
                val mi3Proxy = Proxy.newProxyInstance(cl, arrayOf(mi3Cls)) { _, method, args ->
                    val codeArg = args?.firstOrNull() as? Int ?: -1
                    when (method.name) {
                        "onConnectResponse" -> log("onConnectResponse code=$codeArg")
                        "onAuthResponse" -> log("onAuthResponse code=$codeArg")
                        "onBindResponse" -> log("onBindResponse code=$codeArg")
                        "onLastResponse" -> {
                            log("onLastResponse code=$codeArg")
                            if (completed.compareAndSet(false, true)) {
                                trySend(codeArg)
                                close()
                            }
                        }
                    }
                    null
                }

                val l80Cls = XposedHelpers.findClass("_m_j.l80", cl)
                val l80Obj = XposedHelpers.newInstance(l80Cls, mi3Proxy, mac)

                val coreApiCls = XposedHelpers.findClass("com.xiaomi.smarthome.frame.core.CoreApi", cl)
                val coreApi = XposedHelpers.callStaticMethod(coreApiCls, "Oooo000")
                val connectHandler = XposedHelpers.callMethod(coreApi, "OooO", mac, did, token, secOpts, l80Obj)

                awaitClose {
                    if (!completed.get() && connectHandler != null) {
                        runCatching { XposedHelpers.callMethod(connectHandler, "cancel") }
                    }
                }
            }.first()
        }
        return lastCode ?: -7
    }

    private suspend fun enableNotifyBestEffort(cl: ClassLoader, btMgr: Any, mac: String) {
        try {
            val respCls = XposedHelpers.findClass(
                "com.xiaomi.smarthome.bluetooth.Response\$BleNotifyResponse",
                cl
            )
            val notifyCode = withTimeoutOrNull(3.seconds) {
                suspendCancellableCoroutine<Int> { cont ->
                    val completed = AtomicBoolean(false)
                    val proxy = Proxy.newProxyInstance(cl, arrayOf(respCls)) { _, method, args ->
                        if (method.name == "onResponse" && args != null && args.isNotEmpty()) {
                            val code = (args[0] as? Int) ?: -1
                            if (completed.compareAndSet(false, true) && cont.isActive) {
                                cont.resume(code)
                            }
                        }
                        null
                    }
                    XposedHelpers.callMethod(
                        btMgr,
                        "notify",
                        mac,
                        BridgeProtocol.UUID_SERVICE,
                        BridgeProtocol.UUID_CHAR_NOTIFY,
                        proxy
                    )
                }
            } ?: -7
            log("notify(0x0102) result=$notifyCode")
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            log("notify(0x0102) exception: ${t.message}")
        }
    }

    private suspend fun encryptAndWrite(
        cl: ClassLoader,
        btMgr: Any,
        mac: String,
        did: String,
        token: String,
        plainFrame: ByteArray,
        deadlineElapsedMs: Long
    ): Pair<Int, String> {
        var reconnected = false
        var encResult = securityChipEncryptOnce(cl, btMgr, mac, plainFrame)
        if (encResult.first in RECONNECT_RETRY_CODES &&
            SystemClock.elapsedRealtime() + 2_000L < deadlineElapsedMs
        ) {
            log("securityChipEncrypt returned ${encResult.first}, forcing reconnect and retry")
            val reConn = ensureConnected(cl, btMgr, mac, did, token, forceReconnect = true, deadlineElapsedMs)
            if (reConn.first != 0) {
                return reConn
            }
            reconnected = true
            encResult = securityChipEncryptOnce(cl, btMgr, mac, plainFrame)
        }

        var encBytes = encResult.second
        if (encResult.first != 0 || encBytes == null) {
            val errCode = if (encResult.first != 0) encResult.first else -9
            return errCode to "encrypt failed: ${codeToString(cl, errCode)}"
        }

        var writeCode = writeNoRspOnce(
            cl,
            btMgr,
            mac,
            BridgeProtocol.UUID_SERVICE,
            BridgeProtocol.UUID_CHAR_WRITE,
            encBytes
        )
        if (writeCode in RECONNECT_RETRY_CODES &&
            !reconnected &&
            SystemClock.elapsedRealtime() + 2_000L < deadlineElapsedMs
        ) {
            log("writeNoRsp returned $writeCode, forcing reconnect and retry")
            val reConn = ensureConnected(cl, btMgr, mac, did, token, forceReconnect = true, deadlineElapsedMs)
            if (reConn.first != 0) {
                return reConn
            }
            encResult = securityChipEncryptOnce(cl, btMgr, mac, plainFrame)
            encBytes = encResult.second
            if (encResult.first != 0 || encBytes == null) {
                val errCode = if (encResult.first != 0) encResult.first else -9
                return errCode to "encrypt failed after reconnect: ${codeToString(cl, errCode)}"
            }
            writeCode = writeNoRspOnce(
                cl,
                btMgr,
                mac,
                BridgeProtocol.UUID_SERVICE,
                BridgeProtocol.UUID_CHAR_WRITE,
                encBytes
            )
        }
        return if (writeCode == 0) {
            0 to "ok"
        } else {
            writeCode to "writeNoRsp failed: ${codeToString(cl, writeCode)}"
        }
    }

    private suspend fun securityChipEncryptOnce(
        cl: ClassLoader,
        btMgr: Any,
        mac: String,
        plain: ByteArray
    ): Pair<Int, ByteArray?> {
        val respCls = XposedHelpers.findClass(
            "com.xiaomi.smarthome.bluetooth.Response\$BleReadResponse",
            cl
        )
        return withTimeoutOrNull(6.seconds) {
            suspendCancellableCoroutine<Pair<Int, ByteArray?>> { cont ->
                val completed = AtomicBoolean(false)
                val proxy = Proxy.newProxyInstance(cl, arrayOf(respCls)) { _, method, args ->
                    if (method.name == "onResponse" && args != null && args.size >= 2) {
                        val code = (args[0] as? Int) ?: -1
                        val encrypted = args[1] as? ByteArray
                        if (completed.compareAndSet(false, true) && cont.isActive) {
                            cont.resume(code to encrypted)
                        }
                    }
                    null
                }
                XposedHelpers.callMethod(btMgr, "securityChipEncrypt", mac, plain, proxy)
            }
        } ?: (-7 to null)
    }

    private suspend fun writeNoRspOnce(
        cl: ClassLoader,
        btMgr: Any,
        mac: String,
        serviceUuid: UUID,
        charUuid: UUID,
        payload: ByteArray
    ): Int {
        val respCls = XposedHelpers.findClass(
            "com.xiaomi.smarthome.bluetooth.Response\$BleWriteResponse",
            cl
        )
        return withTimeoutOrNull(6.seconds) {
            suspendCancellableCoroutine<Int> { cont ->
                val completed = AtomicBoolean(false)
                val proxy = Proxy.newProxyInstance(cl, arrayOf(respCls)) { _, method, args ->
                    if (method.name == "onResponse" && args != null && args.isNotEmpty()) {
                        val code = (args[0] as? Int) ?: -1
                        if (completed.compareAndSet(false, true) && cont.isActive) {
                            cont.resume(code)
                        }
                    }
                    null
                }
                XposedHelpers.callMethod(btMgr, "writeNoRsp", mac, serviceUuid, charUuid, payload, proxy)
            }
        } ?: -7
    }

    private fun disconnectQuietly(btMgr: Any, mac: String): Boolean {
        return runCatching {
            XposedHelpers.callMethod(btMgr, "disconnect", mac)
            true
        }.getOrElse {
            log("disconnect($mac) exception: ${it.message}")
            false
        }
    }

    private fun cancelIdleDisconnect() {
        idleResetFlow.tryEmit(null)
    }

    private fun scheduleIdleDisconnect(btMgr: Any, mac: String) {
        idleResetFlow.tryEmit(btMgr to mac)
    }

    private fun codeToString(cl: ClassLoader, code: Int): String {
        return runCatching {
            val codeCls = XposedHelpers.findClass(
                "com.xiaomi.smarthome.bluetooth.XmBluetoothManager\$Code",
                cl
            )
            XposedHelpers.callStaticMethod(codeCls, "toString", code) as? String ?: "code=$code"
        }.getOrDefault("code=$code")
    }

    private fun log(msg: String) {
        Log.i(BridgeProtocol.TAG, "[Mijia] $msg")
        XposedBridge.log("${BridgeProtocol.TAG}[Mijia]: $msg")
    }
}
