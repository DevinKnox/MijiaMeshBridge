package dev.devinknox.mijiameshbridge

import de.robv.android.xposed.IXposedHookLoadPackage
import de.robv.android.xposed.callbacks.XC_LoadPackage

class BridgeEntry : IXposedHookLoadPackage {
    override fun handleLoadPackage(lpparam: XC_LoadPackage.LoadPackageParam) {
        when (lpparam.packageName) {
            "com.xiaomi.smarthome" -> MijiaHook.init(lpparam)
            "com.miui.voiceassist" -> XiaoAiHook.init(lpparam)
        }
    }
}
