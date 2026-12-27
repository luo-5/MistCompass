// SPDX-License-Identifier: GPL-3.0-only
// Copyright (C) 2026 luo-5
package io.github.luo5.mistcompass.hook

import io.github.luo5.mistcompass.util.SafeReflection
import de.robv.android.xposed.IXposedHookLoadPackage
import de.robv.android.xposed.callbacks.XC_LoadPackage

/**
 * LSPosed / Xposed 模块入口。
 * 作用域仅需配置为系统框架（android），可选扩展电话服务（com.android.phone）。
 */
class SystemLocationHook : IXposedHookLoadPackage {

    override fun handleLoadPackage(lpparam: XC_LoadPackage.LoadPackageParam?) {
        if (lpparam == null) return

        SafeReflection.safeRun("SystemLocationHook") {
            when {
                lpparam.packageName == "android" && lpparam.processName == "android" -> {
                    SafeReflection.logInfo("Initializing system_server location & Wi-Fi hooks...")
                    PackageUidResolver.initFromSystemServer(lpparam.classLoader)
                    LocationHooker.hook(lpparam.classLoader)
                    WifiHooker.hook(lpparam.classLoader)
                }

                lpparam.packageName == "com.android.phone" && lpparam.processName == "com.android.phone" -> {
                    SafeReflection.logInfo("Initializing com.android.phone cell info hooks...")
                    CellHooker.hook(lpparam.classLoader)
                }
            }
        }
    }
}
