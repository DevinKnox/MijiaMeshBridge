package dev.devinknox.mijiameshbridge.data

import android.content.Context
import android.content.SharedPreferences
import android.net.Uri
import android.os.Bundle
import dev.devinknox.mijiameshbridge.BridgeConfigProvider
import dev.devinknox.mijiameshbridge.BridgeProtocol
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.withContext

data class BridgeCommandRequest(
    val label: String,
    val cmd: String,
    val value: Int = 0,
    val turnOnFirst: Boolean = false
)

data class BridgeCommandResult(
    val code: Int,
    val message: String,
    val frameHex: String = "",
    val elapsedMs: Long? = null,
    val connected: Boolean? = null,
    val bluetoothOpen: Boolean? = null,
    val coreReady: Boolean? = null,
    val resolvedDid: String = "",
    val resolvedMac: String = "",
    val resolvedModel: String = "",
    val resolvedName: String = "",
    val isNullResponse: Boolean = false
) {
    val isSuccess: Boolean get() = !isNullResponse && code == 0
}

sealed interface BridgeCommandExecution {
    data class Running(val request: BridgeCommandRequest) : BridgeCommandExecution
    data class Completed(
        val request: BridgeCommandRequest,
        val result: BridgeCommandResult
    ) : BridgeCommandExecution
}

/**
 * 将 ContentProvider IPC 调用与 SharedPreferences 持久化封装为响应式 Kotlin Flow 数据流
 */
class BridgeRepository(
    context: Context,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO
) {
    private val appContext: Context = context.applicationContext

    suspend fun executeCommand(request: BridgeCommandRequest): BridgeCommandResult =
        withContext(ioDispatcher) {
            val deviceCfg = BridgeConfigProvider.loadDeviceConfig(appContext)
            val extras = Bundle().apply {
                putString("cmd", request.cmd)
                putInt("value", request.value)
                putBoolean("turn_on_first", request.turnOnFirst)
                if (deviceCfg.mac.isNotBlank()) putString("mac", deviceCfg.mac)
                if (deviceCfg.did.isNotBlank()) putString("did", deviceCfg.did)
            }
            try {
                val res = appContext.contentResolver.call(
                    Uri.parse(BridgeProtocol.PROVIDER_URI),
                    BridgeProtocol.METHOD_BRIDGE,
                    null,
                    extras
                )
                if (res == null) {
                    BridgeCommandResult(
                        code = -999,
                        message = "返回为空，请确认已在 LSPosed 中勾选「米家」并重启米家",
                        isNullResponse = true
                    )
                } else {
                    BridgeCommandResult(
                        code = res.getInt("code", -999),
                        message = res.getString("msg", ""),
                        frameHex = res.getString("frameHex", ""),
                        elapsedMs = res.getLong("elapsedMs", -1L).takeIf { it >= 0L },
                        connected = if (res.containsKey("connected")) res.getBoolean("connected") else null,
                        bluetoothOpen = if (res.containsKey("btOpen")) res.getBoolean("btOpen") else null,
                        coreReady = if (res.containsKey("coreReady")) res.getBoolean("coreReady") else null,
                        resolvedDid = res.getString("did", "").orEmpty().trim(),
                        resolvedMac = BridgeProtocol.normalizeMac(res.getString("mac", "")),
                        resolvedModel = res.getString("model", "").orEmpty().trim(),
                        resolvedName = res.getString("name", "").orEmpty().trim()
                    )
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (t: Throwable) {
                BridgeCommandResult(
                    code = -998,
                    message = t.message ?: t.javaClass.simpleName
                )
            }
        }

    fun executeCommandFlow(request: BridgeCommandRequest): Flow<BridgeCommandExecution> =
        flow {
            emit(BridgeCommandExecution.Running(request))
            emit(BridgeCommandExecution.Completed(request, executeCommand(request)))
        }.flowOn(ioDispatcher)

    fun observeVadConfig(): Flow<BridgeConfigProvider.VadConfig> =
        callbackFlow {
            val prefs = appContext.getSharedPreferences(
                BridgeConfigProvider.PREFS_NAME,
                Context.MODE_PRIVATE
            )
            val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
                if (key == null || key in VAD_PREF_KEYS) {
                    trySend(BridgeConfigProvider.loadVadConfig(appContext))
                }
            }
            prefs.registerOnSharedPreferenceChangeListener(listener)
            trySend(BridgeConfigProvider.loadVadConfig(appContext))
            awaitClose {
                prefs.unregisterOnSharedPreferenceChangeListener(listener)
            }
        }.flowOn(ioDispatcher)

    suspend fun saveVadConfig(
        enabled: Boolean,
        tailMs: Int,
        headMs: Int = BridgeConfigProvider.DEFAULT_VAD_HEAD_MS
    ) = withContext(ioDispatcher) {
        BridgeConfigProvider.saveVadConfig(appContext, enabled, tailMs, headMs)
    }

    fun observeDeviceConfig(): Flow<BridgeConfigProvider.DeviceConfig> =
        callbackFlow {
            val prefs = appContext.getSharedPreferences(
                BridgeConfigProvider.PREFS_NAME,
                Context.MODE_PRIVATE
            )
            val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
                if (key == null || key in DEVICE_PREF_KEYS) {
                    trySend(BridgeConfigProvider.loadDeviceConfig(appContext))
                }
            }
            prefs.registerOnSharedPreferenceChangeListener(listener)
            trySend(BridgeConfigProvider.loadDeviceConfig(appContext))
            awaitClose {
                prefs.unregisterOnSharedPreferenceChangeListener(listener)
            }
        }.flowOn(ioDispatcher)

    suspend fun saveDeviceConfig(
        did: String,
        mac: String,
        name: String = "",
        model: String = ""
    ) = withContext(ioDispatcher) {
        BridgeConfigProvider.saveDeviceConfig(appContext, did, mac, name, model)
    }

    private companion object {
        val VAD_PREF_KEYS = setOf(
            BridgeConfigProvider.KEY_VAD_ENABLED,
            BridgeConfigProvider.KEY_VAD_TAIL_MS,
            BridgeConfigProvider.KEY_VAD_HEAD_MS
        )
        val DEVICE_PREF_KEYS = setOf(
            BridgeConfigProvider.KEY_TARGET_DID,
            BridgeConfigProvider.KEY_TARGET_MAC,
            BridgeConfigProvider.KEY_TARGET_NAME,
            BridgeConfigProvider.KEY_TARGET_MODEL
        )
    }
}
