// SPDX-License-Identifier: GPL-3.0-only
// Copyright (C) 2026 luo-5
package io.github.luo5.mistcompass.hook

import android.os.Binder
import io.github.luo5.mistcompass.config.ConfigManager
import io.github.luo5.mistcompass.util.SafeReflection
import java.util.Collections

/**
 * 基站信息位置隐私隔离器（需在 LSPosed 作用域勾选 com.android.phone）：
 * 对目标应用隔离 getAllCellInfo / getCellLocation / requestCellInfoUpdate，阻止通过基站信息推算真实位置。
 */
object CellHooker {

    private const val PHONE_INTERFACE_MANAGER = "com.android.phone.PhoneInterfaceManager"

    fun hook(classLoader: ClassLoader?) {
        SafeReflection.safeRun("CellHooker.hook") {
            val pimClass = SafeReflection.findClassOrNull(PHONE_INTERFACE_MANAGER, classLoader)
            if (pimClass == null) {
                SafeReflection.logWarn("PhoneInterfaceManager not found in com.android.phone")
                return@safeRun
            }

            val allCellCount = SafeReflection.hookAllMethodsSafe(
                pimClass,
                "getAllCellInfo",
                object : SafeReflection.SafeMethodHook("PIM.getAllCellInfo") {
                    override fun onAfter(param: MethodHookParam) {
                        if (param.throwable != null) return
                        val config = ConfigManager.HookConfigStore.getConfig()
                        if (!config.enabled || !config.blockCellInfo) return
                        if (!PackageUidResolver.isCallingUidTarget(config)) return

                        param.result = Collections.emptyList<Any>()
                        SafeReflection.logHitThrottled("PIM.getAllCellInfo:${Binder.getCallingUid()}") {
                            "Blocked PhoneInterfaceManager.getAllCellInfo for uid=${Binder.getCallingUid()}"
                        }
                    }
                }
            )

            val cellLocCount = SafeReflection.hookAllMethodsSafe(
                pimClass,
                "getCellLocation",
                object : SafeReflection.SafeMethodHook("PIM.getCellLocation") {
                    override fun onAfter(param: MethodHookParam) {
                        if (param.throwable != null) return
                        val config = ConfigManager.HookConfigStore.getConfig()
                        if (!config.enabled || !config.blockCellInfo) return
                        if (!PackageUidResolver.isCallingUidTarget(config)) return

                        param.result = null
                        SafeReflection.logHitThrottled("PIM.getCellLocation:${Binder.getCallingUid()}") {
                            "Blocked PhoneInterfaceManager.getCellLocation for uid=${Binder.getCallingUid()}"
                        }
                    }
                }
            )

            val reqCellCount = SafeReflection.hookAllMethodsSafe(
                pimClass,
                "requestCellInfoUpdate",
                object : SafeReflection.SafeMethodHook("PIM.requestCellInfoUpdate") {
                    override fun onBefore(param: MethodHookParam) {
                        val config = ConfigManager.HookConfigStore.getConfig()
                        if (!config.enabled || !config.blockCellInfo) return
                        if (!PackageUidResolver.isCallingUidTarget(config)) return

                        // 寻找 ICellInfoCallback 回调参数，直接返回空基站列表并拦截真实请求
                        val args = param.args ?: return
                        for (arg in args) {
                            if (arg != null && arg.javaClass.name.contains("CellInfoCallback")) {
                                SafeReflection.callMethodOrNull(
                                    arg,
                                    "onCellInfo",
                                    Collections.emptyList<Any>()
                                )
                                break
                            }
                        }
                        param.result = null
                        SafeReflection.logHitThrottled("PIM.requestCellInfoUpdate:${Binder.getCallingUid()}") {
                            "Blocked PhoneInterfaceManager.requestCellInfoUpdate for uid=${Binder.getCallingUid()}"
                        }
                    }
                }
            )

            if (allCellCount == 0 || cellLocCount == 0 || reqCellCount == 0) {
                SafeReflection.logWarn(
                    "PhoneInterfaceManager incomplete hooks: getAllCellInfo=$allCellCount, " +
                        "getCellLocation=$cellLocCount, requestCellInfoUpdate=$reqCellCount"
                )
            } else {
                SafeReflection.logInfo(
                    "Hooked PhoneInterfaceManager: getAllCellInfo=$allCellCount, " +
                        "getCellLocation=$cellLocCount, requestCellInfoUpdate=$reqCellCount"
                )
            }
        }
    }
}
