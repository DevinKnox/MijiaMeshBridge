# MijiaMeshBridge 开发说明文档

本文档概述 **米家Mesh桥接**（包名 `dev.devinknox.mijiameshbridge`）的系统架构、协议细节、并发设计与宿主适配要点。

---

## 1. 架构与两跳 IPC

模块横跨三个进程协同，**Hook 层与 Compose UI 层严格解耦**（宿主进程不会加载 Compose / ViewModel / `Dispatchers.Main` 相关类）：

```text
+---------------------------------------------------------------+
|                    dev.devinknox.mijiameshbridge                  |
|  MainActivity (Compose M3) -> BridgeViewModel -> BridgeRepository
|        |                                     ^                |
|        | content://...control_state          | SharedPrefs    |
|        |                                     v                |
|        |                            BridgeConfigProvider      |
+--------|-------------------------------------|----------------+
         | IPC (UID 白名单)                    | IPC (UID 白名单)
         v                                     |
+---------------------------------+            |
|       com.miui.voiceassist      |------------+
|  XiaoAiHook + LampCommandParser |
|  XiaoAiVadHook (5 处 VAD Hook)  |
+----------------|----------------+
                 | content://com.xiaomi.smarthome.control_state
                 v
+---------------------------------------------------------------+
|               com.xiaomi.smarthome:widgetControl              |
|  MijiaStateProvider.call -> 校验 UID -> 同 UID 内部转发        |
+--------------------------------|------------------------------+
                                 | content://...widget_main_process
                                 v
+---------------------------------------------------------------+
|                     com.xiaomi.smarthome                      |
|  WidgetMainProcessContentProvider.call -> MijiaHook Flow 管线  |
|   -> CoreApi.Oooo000().OooO() 直连 + XmBluetoothManager 写入   |
+--------------------------------|------------------------------+
                                 | GATT BLE Mesh (0x0101/0x0102)
                                 v
                  [ lemesh.light.wy0c15 卧室灯 ]
```

- **两跳原因**：米家导出 `MijiaStateProvider` 位于 `:widgetControl`，而蓝牙管理器 `XmBluetoothManager` 运行于主进程。先在 `:widgetControl` 校验调用方 UID（仅放行本模块、小爱、米家、Root/Shell），再转发给同 UID 的 `WidgetMainProcessContentProvider`，可稳定唤醒主进程且不弹窗。
- **安全与健壮性**：源码内不硬编码任何个人设备 `DID`/`MAC` 与 `token`；所有 Provider 均校验调用方 UID 并限制仅能操作米家当前已绑定设备；BLE 请求带截止时间与超时取消（`ISecureConnectHandler.cancel()`）；语音日志仅记录长度与解析命令，不记录原始语音文本。

---

## 2. 模块文件职责

| 文件 | 所属进程 | 职责 |
|---|---|---|
| `BridgeEntry.kt` | 米家 / 小爱 | LSPosed 入口，按包名路由 Hook |
| `BridgeProtocol.kt` | 共用 | 协议常量、UUID、格式校验工具与 8 字节帧编码（不含个人设备 ID 与密钥） |
| `MijiaHook.kt` | 米家 | 两跳转发、UID 鉴权、目标设备自动识别/token 动态读取与 Flow BLE 执行管线 |
| `LampCommandParser.kt` | 小爱 | 语音解析兼容门面，委托给配置驱动的 `VoiceCommandEngine` |
| `voice/model/VoiceCommandConfig.kt` | 共用 | 语音指令/词表不可变配置模型与 JSON 编解码校验器（`VoiceCommandConfigCodec`） |
| `voice/VoiceConfigStore.kt` | 共用 | 打包模板 `voice_commands_default.json` 加载、`filesDir/voice_commands.json` 原子读写 |
| `voice/VoiceCommandEngine.kt` | 小爱 / 本模块 | 配置驱动语音指令解析引擎（支持单动作/组合宏/正则/试测） |
| `XiaoAiHook.kt` | 小爱 | 拦截离线与网页搜索指令、会话去重、配置版本号热同步与合并 TTS 播报 |
| `XiaoAiVadHook.kt` | 小爱 | 5 处慢语速 VAD Hook 与实时配置/规则版本号刷新 |
| `BridgeConfigProvider.kt` | 本模块 | 向小爱、米家与自身导出只读 VAD、语音规则 JSON 及目标设备配置（带 UID 白名单） |
| `data/BridgeRepository.kt` | 本模块 | 纯设备控灯与设备配置的 `ContentResolver` IPC / `SharedPreferences` 封装 |
| `ui/BridgeUiState.kt` | 本模块 | 纯控灯页 `@Immutable` 状态模型与亮度/色温/模式预设清单 |
| `ui/BridgeViewModel.kt` | 本模块 | 纯控灯页 UDF 状态流、`Channel` + `flatMapConcat` 串行控灯与滑块草稿保护 |
| `ui/BridgeScreen.kt` | 本模块 | 纯控灯主页面（含顶部「语音中心」二级入口） |
| `voice/data/VoiceRepository.kt` | 本模块 | 语音子域仓库（VAD、指令配置、SAF 导入/导出、模拟试测） |
| `voice/ui/VoiceUiState.kt` | 本模块 | 语音中心 `@Immutable` 状态模型与 VAD 预设清单 |
| `voice/ui/VoiceViewModel.kt` | 本模块 | 语音中心 UDF 状态流与规则/词表/JSON/VAD 编辑状态管理 |
| `voice/ui/VoiceScreen.kt` / `VoiceDialogs.kt` | 本模块 | 独立语音中心二级页面（试测沙盒、规则增删改与组合宏、词表、JSON 导入导出、VAD） |
| `ui/theme/Theme.kt` | 本模块 | 深色主题配色与语义色 |
| `MainActivity.kt` | 本模块 | Edge-to-Edge 宿主页面，按页面状态切换 `BridgeRoute` 与 `VoiceRoute` |

---

## 3. `lemesh.light.wy0c15` 协议与动态 Token

该灯具不走通用 `bleSpecOperation`，而是向自定义 GATT 服务写入经 `securityChipEncrypt` 加密的 8 字节 MiBLE 帧：

- **Service**：`00000100-0065-6C62-2E74-6F696D2E696D`
- **Write (`writeNoRsp`)**：`00000101-0065-6C62-2E74-6F696D2E696D`
- **Notify (`notify`)**：`00000102-0065-6C62-2E74-6F696D2E696D`
- **明文帧**：`[op_code, siid, piid, pm_len, val_le_0, val_le_1, val_le_2, val_le_3]`（多字节小端序）

| 功能 | `op_code` | `siid` | `piid` | `pm_len` | 参数说明 |
|---|---|---|---|---|---|
| 开关 (`on`/`off`) | `2` | `2` | `1` | `1` | `1`=开，`0`=关 |
| 亮度 (`brightness`) | `2` | `2` | `2` | `1` | `1..100` |
| 色温 (`colortemp`) | `2` | `2` | `3` | `2` | `2700..6500`；百分比公式 `2700 + pct * 38` |
| 模式 (`mode`) | `2` | `2` | `5` | `1` | `4`日光/`5`月光/`7`温馨/`8`影院/`9`阅读/`10`电脑/`11`会客/`12`娱乐/`13`唤醒/`14`黄昏/`15`助眠 |
| 开关切换 (`toggle`) | `2` | `3` | `1` | `1` | `0` |
| 亮度加/减 | `2` | `3` | `2` / `3` | `1` | `0` |
| 色温加/减 | `2` | `3` | `5` / `6` | `1` | `0` |
| 自定义情景 (`scene`) | `2` | `4` | `15` | `1` | `1..4` |

**设备自动识别与动态 Token 解析**：不在代码中保存设备 `DID`、`MAC` 或 `token`。`MijiaHook.resolveTargetDevice()` 在米家主进程内读取多进程 MMKV `smart.widget.base.data.info` (`key_widget_multi_device_origin_data`) 与内存设备管理器 `com.xiaomi.smarthome.device.o00O0O`：若用户已在应用内指定 `DID`/`MAC` 则仅在已绑定设备中精确校验匹配；否则自动识别首个适配的 `lemesh.light.*` BLE 设备并实时读取对应 `token`。

---

## 4. 并发、语音解析与 VAD 机制

- **Kotlin Coroutines + Flow**：全部 Hook 与 UI 异步链路统一使用协程、Flow 与 `kotlin.time.Duration`。Hook 单例运行在 `SupervisorJob() + Dispatchers.IO.limitedParallelism(1)`，经 `Channel` + `Mutex` 串行化 BLE 请求，并通过 `MutableSharedFlow` + `collectLatest { delay(5.minutes) }` 实现空闲断连。
- **语音解析与拦截 (`XiaoAiHook` + `LampCommandParser`)**：
  - `parseAll()` 屏蔽非灯设备、手机屏幕/护眼词、百科问答及异房间指令，放行独立色温词（同时保持裸 `"亮度调到xxx"` 直通手机屏亮），并按标点/连接词/隐式边界拆分连续多指令，对 `turnOnFirst` 去重后顺序下发并合并 `cancelAndAddTts`。
  - `isReplyOrActionInstruction()` 同时拦截离线播报与网页搜索类下发（`Template.*`、`Browser.*`、`Launcher.*`、`Application.*` 等）。
- **慢语速 VAD (`XiaoAiVadHook`)**：开启后介入 `vy.w.isCloudVadOpen`（禁用云端 VAD）、`qx.l0.X0`（`AsrConfig.setVad(false)`）、`Vad2` 构造（覆写 `minSil`）、`oy.v.d`（起说超时扩至 8s）及 `qx.q$b.onPartialResults`（延后 `MSG_VAD` 兜底）。

---

## 5. 适配指南与多设备演进方向

- **宿主升级核对**：米家升级后需核对 `MijiaStateProvider`、`WidgetMainProcessContentProvider`、`CoreApi` (`Oooo000`/`OoooOo0`/`OooO`)、`o00O0O`、`BleConnectOptions`、`_m_j.mi3`/`_m_j.l80`；小爱升级后需核对 `OperationManager` 及上述 5 处 VAD 混淆目标。
- **扩展更多蓝牙设备（规划中）**：米家本地 MMKV 已缓存账号全量设备的元数据与 `token`，`spec_support_cache_v5` 已缓存对应 gzip 压缩 MIoT Spec JSON。后续可据此生成动态 Compose 控件（开关/滑块/选项芯片/按钮），标准 MIoT BLE 设备统一复用 `bleSpecOperation`，私有 GATT 型号通过协议适配器接入。
- **本地与 CI 构建**：本地单元测试与 Release 构建 `./gradlew testReleaseUnitTest assembleRelease`；CI 启用 R8 代码与资源压缩（`proguard-rules.pro` 保留 Xposed 入口与 Hook 类），支持通过仓库外生成的固定密钥写入 GitHub Secrets（`RELEASE_KEYSTORE_BASE64`、`RELEASE_KEYSTORE_PASSWORD`、`RELEASE_KEY_ALIAS`、`RELEASE_KEY_PASSWORD`）实现永久同证书签名与无感覆盖升级；推送 `v*` 语义标签或在 Actions 手动传入 `release_tag` 时，由 `.github/scripts/generate_release_notes.py` 结合 `CHANGELOG.md` 自动生成包含「主要新功能 / 改动部分 / 修复部分 / 优化部分」及 SHA-256 校验表的更新日志，并发布 APK 与 `.sha256` 到 GitHub Releases；实机日志 `adb logcat -s MijiaMeshBridge:I`。
