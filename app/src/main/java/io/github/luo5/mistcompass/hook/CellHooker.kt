// SPDX-License-Identifier: GPL-3.0-only
// Copyright (C) 2026 luo-5
package io.github.luo5.mistcompass.hook

import io.github.luo5.mistcompass.config.ConfigManager
import io.github.luo5.mistcompass.util.SafeReflection
import java.lang.reflect.Method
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
                        val callingPackage = param.args?.firstOrNull() as? String
                        if (!PackageUidResolver.isCallingUidTarget(config, callingPackage)) return

                        val empty = Collections.emptyList<Any>()
                        if ((param.method as? Method)?.returnType?.isInstance(empty) != true) return
                        param.result = empty
                        SafeReflection.logHitThrottled("PIM.getAllCellInfo") {
                            "Blocked PhoneInterfaceManager.getAllCellInfo"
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
                        val callingPackage = param.args?.firstOrNull() as? String
                        if (!PackageUidResolver.isCallingUidTarget(config, callingPackage)) return

                        if ((param.method as? Method)?.returnType?.isPrimitive != false) return
                        param.result = null
                        SafeReflection.logHitThrottled("PIM.getCellLocation") {
                            "Blocked PhoneInterfaceManager.getCellLocation"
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
                        val callingPackage = param.args?.firstOrNull { it is String } as? String
                        if (!PackageUidResolver.isCallingUidTarget(config, callingPackage)) return

                        // Only complete a recognized callback. Other signatures stay with the system.
                        if ((param.method as? Method)?.returnType != Void.TYPE) return
                        val callback = param.args?.firstOrNull {
                            it != null && it.javaClass.name.contains("CellInfoCallback")
                        } ?: return
                        val empty = Collections.emptyList<Any>()
                        val deliver = callback.javaClass.methods.firstOrNull {
                            it.name == "onCellInfo" && it.parameterTypes.singleOrNull()?.isInstance(empty) == true
                        } ?: return
                        deliver.isAccessible = true
                        deliver.invoke(callback, empty)
                        param.result = null
                        SafeReflection.logHitThrottled("PIM.requestCellInfoUpdate") {
                            "Blocked PhoneInterfaceManager.requestCellInfoUpdate"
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
