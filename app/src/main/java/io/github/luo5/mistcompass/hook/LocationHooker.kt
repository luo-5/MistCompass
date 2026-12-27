// SPDX-License-Identifier: GPL-3.0-only
// Copyright (C) 2026 luo-5
package io.github.luo5.mistcompass.hook

import android.location.Location
import android.location.LocationManager
import android.os.Binder
import android.os.Build
import android.os.Bundle
import android.os.DeadObjectException
import android.os.SystemClock
import io.github.luo5.mistcompass.config.ConfigManager
import io.github.luo5.mistcompass.config.ConfigManager.MockConfig
import io.github.luo5.mistcompass.util.MockLocationFactory
import io.github.luo5.mistcompass.util.PrivacyOffsetEngine
import io.github.luo5.mistcompass.util.SafeReflection
import de.robv.android.xposed.XC_MethodHook
import java.lang.reflect.InvocationTargetException

/**
 * system_server 定位服务拦截器：
 * 1. 兼容 Android 12+ LocationProviderManager（拦截 acceptLocationChange 与 getLastLocation）
 * 2. 兼容 Android 10~11 及厂商魔改 LocationManagerService（拦截 getLastLocation 与 Receiver 回调）
 * 3. 始终构造全新的 Location / LocationResult 实例，避免污染系统内部多客户端共享对象
 */
object LocationHooker {

    private val MODERN_PROVIDER_MANAGER_CLASSES = listOf(
        "com.android.server.location.provider.LocationProviderManager",
        "com.android.server.location.LocationManagerService\$LocationProviderManager"
    )

    private val REGISTRATION_CLASS_SUFFIXES = listOf(
        "\$Registration",
        "\$LocationRegistration",
        "\$GetCurrentLocationListenerRegistration",
        "\$LocationPendingIntentRegistration"
    )

    private data class ActiveRegEntry(
        val uid: Int?,
        val pkgName: String?,
        val provider: String,
        val isSingleShot: Boolean,
        val minIntervalMs: Long = 0L,
        val maxUpdates: Int = Int.MAX_VALUE,
        var deliveredCount: Int = 0
    )

    private val pusher = RegistrationPusher<ActiveRegEntry>(deliver = ::pushToRegistration)

    fun hook(classLoader: ClassLoader?) {
        SafeReflection.safeRun("LocationHooker.hook") {
            val providerManagerClass = SafeReflection.findFirstClassOrNull(
                MODERN_PROVIDER_MANAGER_CLASSES,
                classLoader
            )

            var modernHookCount = 0
            if (providerManagerClass != null) {
                modernHookCount += hookModernProviderManager(providerManagerClass, classLoader)
            } else {
                SafeReflection.logWarn("LocationProviderManager not found; falling back to legacy LocationManagerService.")
            }

            if (modernHookCount == 0) {
                hookLegacyLocationManagerService(classLoader, hookReceiver = true)
            } else {
                SafeReflection.logInfo("Modern LPM hooks installed ($modernHookCount); skipping legacy LMS hooks.")
            }
        }
    }

    private fun hookModernProviderManager(
        providerManagerClass: Class<*>,
        classLoader: ClassLoader?
    ): Int {
        var hookCount = 0
        val baseName = providerManagerClass.name

        // 1. 拦截位置下发过滤与投递：Registration.acceptLocationChange(LocationResult)
        // Subclasses can override just one lifecycle method. Activation is idempotent.
        for (suffix in REGISTRATION_CLASS_SUFFIXES) {
            val regClass = SafeReflection.findClassOrNull(baseName + suffix, classLoader) ?: continue
            hookCount += SafeReflection.hookAllMethodsSafe(
                regClass,
                "acceptLocationChange",
                object : SafeReflection.SafeMethodHook("LPM.acceptLocationChange") {
                    override fun onBefore(param: MethodHookParam) {
                        handleAcceptLocationChange(param)
                    }
                }
            )
            hookCount += SafeReflection.hookAllMethodsSafe(
                regClass, "onActive",
                object : SafeReflection.SafeMethodHook("LPM.onActive") {
                    override fun onAfter(param: MethodHookParam) {
                        if (param.throwable == null) handleRegistrationActive(param.thisObject)
                    }
                }
            )
            for (name in listOf("onInactive", "onUnregister")) {
                hookCount += SafeReflection.hookAllMethodsSafe(
                    regClass, name,
                    object : SafeReflection.SafeMethodHook("LPM.$name") {
                        override fun onBefore(param: MethodHookParam) {
                            param.thisObject?.let(pusher::deactivate)
                        }
                    }
                )
            }
        }

        // 2. 拦截缓存读取：LocationProviderManager.getLastLocation(...)
        val lastLocCount = SafeReflection.hookAllMethodsSafe(
            providerManagerClass,
            "getLastLocation",
            object : SafeReflection.SafeMethodHook("LPM.getLastLocation") {
                override fun onAfter(param: MethodHookParam) {
                    handleProviderGetLastLocation(param)
                }
            }
        )
        hookCount += lastLocCount

        SafeReflection.logInfo("Hooked $baseName methods count=$hookCount")
        return hookCount
    }

    private fun hookLegacyLocationManagerService(
        classLoader: ClassLoader?,
        hookReceiver: Boolean
    ) {
        val lmsClass = SafeReflection.findClassOrNull(
            "com.android.server.location.LocationManagerService",
            classLoader
        ) ?: return

        val lastLocCount = SafeReflection.hookAllMethodsSafe(
            lmsClass,
            "getLastLocation",
            object : SafeReflection.SafeMethodHook("LMS.getLastLocation") {
                override fun onAfter(param: MethodHookParam) {
                    if (param.throwable != null) return
                    val base = ConfigManager.HookConfigStore.getConfig()
                    if (base.workMode != ConfigManager.WorkMode.LSPOSED || !base.enabled) return
                    val argPkg = extractIdentityFromArgs(param.args)?.second
                    val config = PackageUidResolver.effectiveConfig(Binder.getCallingUid(), argPkg, base) ?: return
                    if (!config.isCoordinateReady()) return

                    val original = param.result as? Location ?: return
                    val provider = original.provider
                        ?: extractProviderFromArgs(param.args)
                        ?: LocationManager.GPS_PROVIDER
                    val mock = buildMockLocation(provider, config, original) ?: return
                    param.result = mock
                    if (config.fuzzyMode.isNotEmpty()) return
                    SafeReflection.logHitThrottled("LMS.getLastLocation") { "LMS.getLastLocation applied" }
                }
            }
        )

        var receiverCount = 0
        if (hookReceiver) {
            val receiverClass = SafeReflection.findClassOrNull(
                "com.android.server.location.LocationManagerService\$Receiver",
                classLoader
            )
            receiverCount = SafeReflection.hookAllMethodsSafe(
                receiverClass,
                "callLocationChangedLocked",
                object : SafeReflection.SafeMethodHook("LMS.Receiver.callLocationChangedLocked") {
                    override fun onBefore(param: MethodHookParam) {
                        val base = ConfigManager.HookConfigStore.getConfig()
                        if (base.workMode != ConfigManager.WorkMode.LSPOSED || !base.enabled) return
                        val (uid, pkgName) = extractIdentityFromHolder(param.thisObject)
                        val config = PackageUidResolver.effectiveConfig(uid, pkgName, base) ?: return
                        if (!config.isCoordinateReady()) return

                        val args = param.args ?: return
                        for (i in args.indices) {
                            val arg = args[i]
                            if (arg is Location) {
                                args[i] = buildMockLocation(
                                    arg.provider ?: LocationManager.GPS_PROVIDER,
                                    config,
                                    arg
                                ) ?: return
                                break
                            }
                        }
                    }
                }
            )
        }

        SafeReflection.logInfo(
            "Hooked LocationManagerService getLastLocation=$lastLocCount receiver=$receiverCount"
        )
    }

    private fun handleAcceptLocationChange(param: XC_MethodHook.MethodHookParam) {
        val base = ConfigManager.HookConfigStore.getConfig()
        if (base.workMode != ConfigManager.WorkMode.LSPOSED || !base.enabled) return

        val reg = param.thisObject ?: return
        val (uid, pkgName) = extractIdentityFromHolder(reg)
        val config = PackageUidResolver.effectiveConfig(uid, pkgName, base) ?: return
        if (!config.isCoordinateReady()) return

        val args = param.args ?: return
        for (i in args.indices) {
            val arg = args[i] ?: continue
            args[i] = when {
                arg.javaClass.name == "android.location.LocationResult" -> buildMockLocationResult(arg, config)
                arg is Location -> buildMockLocation(arg.provider ?: LocationManager.GPS_PROVIDER, config, arg)
                else -> continue
            } ?: return
            if (config.fuzzyMode.isNotEmpty()) return
            SafeReflection.logHitThrottled("LPM.acceptLocationChange") { "LPM.acceptLocationChange applied" }
            pusher.resumeContinuous(
                reg, isSingleShot(reg), config.pushIntervalMs,
                isActive = { SafeReflection.callMethodOrNull(reg, "isActive") == true }
            ) { registrationEntry(reg, uid, pkgName, singleShot = false) }
            return
        }
    }

    private fun handleProviderGetLastLocation(param: XC_MethodHook.MethodHookParam) {
        if (param.throwable != null) return
        val base = ConfigManager.HookConfigStore.getConfig()
        if (base.workMode != ConfigManager.WorkMode.LSPOSED || !base.enabled) return

        val identity = extractIdentityFromArgs(param.args)
        val binderUid = Binder.getCallingUid()
        val uid = if (identity == null) binderUid else identity.first ?: return
        if (binderUid % 100_000 >= 10_000 && binderUid != uid) return
        val config = PackageUidResolver.effectiveConfig(uid, identity?.second, base) ?: return
        if (!config.isCoordinateReady()) return

        val original = param.result as? Location ?: return
        val provider = original.provider
            ?: (SafeReflection.callMethodOrNull(param.thisObject, "getName") as? String)
            ?: (SafeReflection.getFieldValueOrNull(param.thisObject, "mName") as? String)
            ?: LocationManager.GPS_PROVIDER

        val mock = buildMockLocation(provider, config, original) ?: return
        param.result = mock
        if (config.fuzzyMode.isNotEmpty()) return
        SafeReflection.logHitThrottled("LPM.getLastLocation") { "LPM.getLastLocation applied" }
    }

    /**
     * 构造全新的 android.location.Location 实例，绝不修改传入的模板对象。
     * 始终使用用户配置的海拔高度与抖动，不再继承真实硬件 template.altitude。
     */
    fun buildMockLocation(
        provider: String,
        config: MockConfig,
        template: Location? = null
    ): Location? {
        val safeProvider = provider.ifBlank { LocationManager.GPS_PROVIDER }
        if (config.fuzzyMode.isNotEmpty()) {
            // Privacy offsets require a physical source and a valid non-zero session salt.
            // Do not inherit extras, altitude, velocity or bearing that could identify the original fix.
            val source = template ?: return null
            if (config.fuzzySalt <= 0L) return null
            @Suppress("DEPRECATION")
            val synthetic = if (Build.VERSION.SDK_INT >= 31) source.isMock else source.isFromMockProvider
            if (synthetic) return null
            val point = PrivacyOffsetEngine.offset(
                source.latitude, source.longitude, config.fuzzyMode, config.fuzzyRadius, config.fuzzySalt
            ) ?: return null
            val radius = config.fuzzyRadius.toFloat()
            return Location(safeProvider).apply {
                latitude = point.lat
                longitude = point.lng
                accuracy = source.accuracy.takeIf { it.isFinite() && it >= radius } ?: radius
                time = source.time.takeIf { it > 0L } ?: System.currentTimeMillis()
                elapsedRealtimeNanos = source.elapsedRealtimeNanos.takeIf { it > 0L }
                    ?: SystemClock.elapsedRealtimeNanos()
                applyMockFlags(this, preserveMockFlag = !config.stripMockFlags)
            }
        }
        val mock = Location(safeProvider)
        val elapsedRouteSec = MockLocationFactory.computeElapsedRouteSeconds(
            config = config,
            nowWallMs = System.currentTimeMillis(),
            nowElapsedMs = SystemClock.elapsedRealtime()
        )
        val sample = MockLocationFactory.computeSample(safeProvider, config, elapsedRouteSec,
            nowElapsedMs = SystemClock.elapsedRealtime())

        mock.latitude = sample.latitude
        mock.longitude = sample.longitude
        mock.speed = sample.speedMps
        mock.bearing = sample.bearingDegrees
        mock.accuracy = sample.accuracyMeters
        mock.altitude = sample.altitudeMeters
        mock.time = System.currentTimeMillis()
        mock.elapsedRealtimeNanos = SystemClock.elapsedRealtimeNanos()

        mock.verticalAccuracyMeters = sample.verticalAccuracyMeters
        mock.speedAccuracyMetersPerSecond = sample.speedAccuracyMps
        mock.bearingAccuracyDegrees = sample.bearingAccuracyDegrees

        val extras = Bundle()
        if (sample.satellites != null) {
            extras.putInt("satellites", sample.satellites)
        }
        mock.extras = extras

        applyMockFlags(mock, preserveMockFlag = sample.preserveMockFlag)
        return mock
    }

    /**
     * 通过反射创建全新的 android.location.LocationResult，保留原始列表全部元素数量与 Provider 类型。
     */
    fun buildMockLocationResult(originalResult: Any, config: MockConfig): Any? {
        val list = SafeReflection.callMethodOrNull(originalResult, "asList") as? List<*>
        val mockList: List<Location> = if (!list.isNullOrEmpty()) {
            if (config.fuzzyMode.isNotEmpty()) {
                // In fuzzy mode, never fail the entire batch (which would leak physical fixes) when a batch mixes mock + real entries.
                val mapped = ArrayList<Location>(list.size)
                var transformedPhysical = false
                for (item in list) {
                    val tpl = item as? Location ?: continue
                    @Suppress("DEPRECATION")
                    val synthetic = if (Build.VERSION.SDK_INT >= 31) tpl.isMock else tpl.isFromMockProvider
                    if (synthetic) {
                        mapped.add(Location(tpl))
                    } else {
                        val fuzzed = buildMockLocation(tpl.provider ?: LocationManager.GPS_PROVIDER, config, tpl)
                            ?: return null
                        mapped.add(fuzzed)
                        transformedPhysical = true
                    }
                }
                if (!transformedPhysical) return null
                mapped
            } else {
                list.map { item ->
                    val tpl = item as? Location ?: return null
                    buildMockLocation(tpl.provider ?: LocationManager.GPS_PROVIDER, config, tpl) ?: return null
                }
            }
        } else {
            val last = SafeReflection.callMethodOrNull(originalResult, "getLastLocation") as? Location ?: return null
            listOfNotNull(buildMockLocation(last.provider ?: LocationManager.GPS_PROVIDER, config, last))
        }
        if (mockList.isEmpty()) return null

        val resultClass = originalResult.javaClass
        val array = mockList.toTypedArray()
        return SafeReflection.callStaticMethodOrNull(resultClass, "create", mockList)
            ?: SafeReflection.callStaticMethodOrNull(resultClass, "create", array)
            ?: SafeReflection.callStaticMethodOrNull(resultClass, "wrap", mockList)
            ?: SafeReflection.callStaticMethodOrNull(resultClass, "wrap", array)
    }

    private fun createMockLocationResult(
        provider: String,
        config: MockConfig,
        classLoader: ClassLoader?
    ): Any? {
        val resultClass = SafeReflection.findClassOrNull("android.location.LocationResult", classLoader)
            ?: return null
        val mockLoc = buildMockLocation(provider, config, null) ?: return null
        return SafeReflection.callStaticMethodOrNull(resultClass, "create", listOf(mockLoc))
            ?: SafeReflection.callStaticMethodOrNull(resultClass, "create", arrayOf(mockLoc))
            ?: SafeReflection.callStaticMethodOrNull(resultClass, "wrap", listOf(mockLoc))
            ?: SafeReflection.callStaticMethodOrNull(resultClass, "wrap", arrayOf(mockLoc))
    }

    private fun handleRegistrationActive(reg: Any?) {
        if (reg == null) return
        val base = ConfigManager.HookConfigStore.getConfig()
        if (base.workMode != ConfigManager.WorkMode.LSPOSED || !base.enabled) return
        val (uid, pkgName) = extractIdentityFromHolder(reg)
        val config = PackageUidResolver.effectiveConfig(uid, pkgName, base) ?: return
        if (!config.isCoordinateReady() || config.fuzzyMode.isNotEmpty()) return

        pusher.activate(reg, registrationEntry(reg, uid, pkgName, isSingleShot(reg)) ?: return)
    }

    private fun isSingleShot(reg: Any) = reg.javaClass.name.contains("GetCurrentLocation")

    private fun registrationEntry(
        reg: Any, uid: Int?, pkgName: String?, singleShot: Boolean
    ): ActiveRegEntry? {
        val owner = SafeReflection.callMethodOrNull(reg, "getOwner")
            ?: SafeReflection.getFirstFieldValueOrNull(reg, "this\$0")
        val provider = (SafeReflection.callMethodOrNull(owner, "getName") as? String)
            ?: (SafeReflection.getFieldValueOrNull(owner, "mName") as? String)
            ?: return null
        if (provider == LocationManager.PASSIVE_PROVIDER) return null
        val request = SafeReflection.callMethodOrNull(reg, "getRequest")
            ?: SafeReflection.getFirstFieldValueOrNull(reg, "mRequest", "mLocationRequest")
        val requestIntervalMs = ((SafeReflection.callMethodOrNull(request, "getIntervalMillis") as? Number)?.toLong()
            ?: (SafeReflection.callMethodOrNull(request, "getInterval") as? Number)?.toLong()
            ?: 0L)
        if (!singleShot && requestIntervalMs == Long.MAX_VALUE) return null
        val maxUpdates = ((SafeReflection.callMethodOrNull(request, "getMaxUpdates") as? Number)?.toInt()
            ?: Int.MAX_VALUE).takeIf { it > 0 } ?: Int.MAX_VALUE
        return ActiveRegEntry(
            uid = uid,
            pkgName = pkgName,
            provider = provider,
            isSingleShot = singleShot,
            minIntervalMs = requestIntervalMs.coerceAtLeast(0L),
            maxUpdates = maxUpdates
        )
    }

    /** A null delay retires this registration. A disabled module retires all pending work. */
    private fun pushToRegistration(reg: Any, entry: ActiveRegEntry, current: () -> Boolean): Long? {
        val base = ConfigManager.HookConfigStore.getConfig()
        if (!base.enabled || base.workMode != ConfigManager.WorkMode.LSPOSED) return RegistrationPusher.STOP_ALL
        if (SafeReflection.callMethodOrNull(reg, "isActive") != true) return null
        val (uid, pkg) = extractIdentityFromHolder(reg)
        if (uid != entry.uid || pkg != entry.pkgName) return null
        val config = PackageUidResolver.effectiveConfig(uid, pkg, base) ?: return null
        if (!config.isCoordinateReady() || config.fuzzyMode.isNotEmpty()) return null

        val transport = SafeReflection.callMethodOrNull(reg, "getListener")
            ?: SafeReflection.getFirstFieldValueOrNull(reg, "mListener", "mTransport")
            ?: return null
        val result = createMockLocationResult(entry.provider, config, reg.javaClass.classLoader) ?: return null
        val deliver = transport.javaClass.methods.firstOrNull {
            val types = it.parameterTypes
            it.name == "deliverOnLocationChanged" && types.size == 2 &&
                types[0].isInstance(result) && !types[1].isPrimitive
        } ?: return null

        deliver.isAccessible = true
        if (SafeReflection.callMethodOrNull(reg, "isActive") != true || !current()) return null
        try {
            deliver.invoke(transport, result, null)
        } catch (failure: InvocationTargetException) {
            if (failure.cause !is DeadObjectException) {
                SafeReflection.logError("Location push failed", failure.cause ?: failure)
            }
            return null
        }
        SafeReflection.logHitThrottled("LPM.activePush") { "Location push delivered" }
        entry.deliveredCount++
        if (entry.isSingleShot) {
            // Retire single-shot registration so GNSS hardware request & 30s timeout alarm do not linger.
            SafeReflection.callMethodOrNull(reg, "remove")
            return null
        }
        if (entry.maxUpdates in 1 until Int.MAX_VALUE && entry.deliveredCount >= entry.maxUpdates) {
            return null
        }
        return maxOf(config.pushIntervalMs, entry.minIntervalMs)
    }

    private fun applyMockFlags(location: Location, preserveMockFlag: Boolean) {
        // Android 12+ (@SystemApi setMock) & Android <= 11 (setIsFromMockProvider)
        SafeReflection.callMethodOrNull(location, "setMock", preserveMockFlag)
        SafeReflection.callMethodOrNull(location, "setIsFromMockProvider", preserveMockFlag)
    }

    private fun extractIdentityFromHolder(holder: Any?): Pair<Int?, String?> {
        if (holder == null) return null to null
        val identity = SafeReflection.callMethodOrNull(holder, "getIdentity")
            ?: SafeReflection.getFirstFieldValueOrNull(holder, "mIdentity", "mCallerIdentity")
        return extractFromCallerIdentity(identity)
    }

    private fun extractIdentityFromArgs(args: Array<Any?>?): Pair<Int?, String?>? {
        if (args == null) return null
        for (arg in args) {
            if (arg != null && arg.javaClass.name.endsWith("CallerIdentity")) {
                return extractFromCallerIdentity(arg)
            }
        }
        return null
    }

    private fun extractFromCallerIdentity(identity: Any?): Pair<Int?, String?> {
        if (identity == null) return null to null
        val uid = (SafeReflection.callMethodOrNull(identity, "getUid") as? Number)?.toInt()
            ?: (SafeReflection.getFirstFieldValueOrNull(identity, "mUid", "uid") as? Number)?.toInt()
        val pkg = (SafeReflection.callMethodOrNull(identity, "getPackageName") as? String)
            ?: (SafeReflection.getFirstFieldValueOrNull(identity, "mPackageName", "packageName") as? String)
        return uid to pkg
    }

    private fun extractProviderFromArgs(args: Array<Any?>?): String? {
        if (args == null) return null
        for (arg in args) {
            if (arg == null) continue
            if (arg is String && arg.isNotBlank()) return arg
            if (arg.javaClass.name.contains("LocationRequest")) {
                val p = SafeReflection.callMethodOrNull(arg, "getProvider") as? String
                    ?: SafeReflection.getFieldValueOrNull(arg, "mProvider") as? String
                if (!p.isNullOrBlank()) return p
            }
        }
        return null
    }
}
