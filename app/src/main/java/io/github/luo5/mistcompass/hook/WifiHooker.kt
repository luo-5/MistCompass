// SPDX-License-Identifier: GPL-3.0-only
// Copyright (C) 2026 luo-5
package io.github.luo5.mistcompass.hook

import io.github.luo5.mistcompass.config.ConfigManager
import io.github.luo5.mistcompass.util.SafeReflection
import java.lang.reflect.Method
import java.util.Collections
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Wi-Fi 扫描结果位置隐私隔离器：
 * - 兼容 Android 10 直接加载在 system_server ClassLoader 的 WifiServiceImpl
 * - 兼容 Android 11+ Mainline Wi-Fi APEX 通过 SystemServiceManager.startServiceFromJar 动态加载的独立 ClassLoader
 */
object WifiHooker {

    private const val WIFI_SERVICE_IMPL = "com.android.server.wifi.WifiServiceImpl"
    private const val SYSTEM_SERVICE_MANAGER = "com.android.server.SystemServiceManager"

    private val wifiHooked = AtomicBoolean(false)

    fun hook(systemClassLoader: ClassLoader?) {
        SafeReflection.safeRun("WifiHooker.hook") {
            val directClass = SafeReflection.findClassOrNull(WIFI_SERVICE_IMPL, systemClassLoader)
            if (directClass != null && hookWifiServiceImpl(directClass)) {
                return@safeRun
            }
            if (directClass != null) {
                SafeReflection.logWarn("Direct WifiServiceImpl found but getScanResults not hooked; falling back to SystemServiceManager listener.")
            }

            // Android 11+ Wi-Fi APEX 位于独立的 Jar ClassLoader 中，监听 SystemServiceManager 启动时捕获
            val ssmClass = SafeReflection.findClassOrNull(SYSTEM_SERVICE_MANAGER, systemClassLoader)
            if (ssmClass == null) {
                SafeReflection.logWarn("SystemServiceManager not found; WifiServiceImpl hook skipped.")
                return@safeRun
            }

            val hookCallback = object : SafeReflection.SafeMethodHook("SSM.startServiceFromJar") {
                override fun onAfter(param: MethodHookParam) {
                    if (wifiHooked.get()) return
                    val serviceObj = param.result ?: return
                    val serviceName = serviceObj.javaClass.name
                    val arg0 = param.args?.firstOrNull()?.toString().orEmpty()
                    if (!serviceName.contains("wifi", ignoreCase = true) &&
                        !arg0.contains("wifi", ignoreCase = true)
                    ) {
                        return
                    }

                    val wifiClassLoader = serviceObj.javaClass.classLoader
                    val wifiImplClass = SafeReflection.findClassOrNull(WIFI_SERVICE_IMPL, wifiClassLoader)
                    if (wifiImplClass != null) {
                        hookWifiServiceImpl(wifiImplClass)
                    }
                }
            }

            SafeReflection.hookAllMethodsSafe(ssmClass, "startServiceFromJar", hookCallback)
            SafeReflection.hookAllMethodsSafe(ssmClass, "startService", hookCallback)
            SafeReflection.logInfo("Registered SystemServiceManager listener for Wi-Fi APEX ClassLoader.")
        }
    }

    private fun hookWifiServiceImpl(wifiImplClass: Class<*>): Boolean {
        if (!wifiHooked.compareAndSet(false, true)) return true

        val count = SafeReflection.hookAllMethodsSafe(
            wifiImplClass,
            "getScanResults",
            object : SafeReflection.SafeMethodHook("WifiServiceImpl.getScanResults") {
                override fun onAfter(param: MethodHookParam) {
                    if (param.throwable != null) return
                    val config = ConfigManager.HookConfigStore.getConfig()
                    if (!config.enabled || !config.blockWifiScan) return
                    val callingPackage = param.args?.firstOrNull() as? String
                    if (!PackageUidResolver.isCallingUidTarget(config, callingPackage)) return

                    param.result = createEmptyReturnForMethod(param.method as? Method) ?: return
                    SafeReflection.logHitThrottled("Wifi.getScanResults") {
                        "Blocked WifiServiceImpl.getScanResults"
                    }
                }
            }
        )

        if (count == 0) {
            wifiHooked.set(false)
            SafeReflection.logWarn("No getScanResults method hooked on ${wifiImplClass.name}")
            return false
        } else {
            SafeReflection.logInfo("Hooked ${wifiImplClass.name}#getScanResults count=$count")
            return true
        }
    }

    private fun createEmptyReturnForMethod(method: Method?): Any? {
        val returnType = method?.returnType ?: return null
        if (returnType.name.contains("ParceledListSlice")) {
            val emptySlice = SafeReflection.callStaticMethodOrNull(returnType, "emptyList")
            if (returnType.isInstance(emptySlice)) return emptySlice
            try {
                val ctor = returnType.getConstructor(List::class.java)
                ctor.isAccessible = true
                return ctor.newInstance(Collections.emptyList<Any>())
            } catch (_: Throwable) {
            }
        }
        return Collections.emptyList<Any>().takeIf { returnType.isInstance(it) }
    }
}
