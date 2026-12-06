# 保留 LSPosed 入口类、Hook 实现与跨进程配置类
-keep class dev.devinknox.mijiameshbridge.BridgeEntry { *; }
-keep class dev.devinknox.mijiameshbridge.MijiaHook { *; }
-keep class dev.devinknox.mijiameshbridge.MijiaHook$** { *; }
-keep class dev.devinknox.mijiameshbridge.XiaoAiHook { *; }
-keep class dev.devinknox.mijiameshbridge.XiaoAiHook$** { *; }
-keep class dev.devinknox.mijiameshbridge.XiaoAiVadHook { *; }
-keep class dev.devinknox.mijiameshbridge.XiaoAiVadHook$** { *; }
-keep class dev.devinknox.mijiameshbridge.BridgeConfigProvider { *; }
-keep class dev.devinknox.mijiameshbridge.BridgeProtocol { *; }
-keep class dev.devinknox.mijiameshbridge.LampCommandParser { *; }
-keep class dev.devinknox.mijiameshbridge.LampCommandParser$** { *; }

# 忽略 compileOnly 的 Xposed API 与隐藏系统 API 告警
-dontwarn de.robv.android.xposed.**
-dontwarn android.app.AndroidAppHelper
