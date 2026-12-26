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
import java.lang.ref.WeakReference
import java.lang.reflect.InvocationTargetException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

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
        val ref: WeakReference<Any>,
        val uid: Int?,
        val pkgName: String?,
        val provider: String,
        val isSingleShot: Boolean
    )

    private val activeRegistrations = ConcurrentHashMap<Int, ActiveRegEntry>()
    private val idleTicks = AtomicInteger(0)
    private const val MAX_IDLE_TICKS = 15

    @Volatile
    var verboseLocationLogs: Boolean = false

    @Volatile
    private var pusherScheduler: ScheduledExecutorService? = null

    private fun logCoordSummary(lat: Double, lng: Double): String {
        return if (verboseLocationLogs) {
            String.format(java.util.Locale.US, "(%.6f, %.6f)", lat, lng)
        } else {
            MockLocationFactory.coarseCoordText(lat, lng)
        }
    }

    private fun logPkgSummary(pkgName: String?): String {
        return if (verboseLocationLogs) {
            pkgName.orEmpty()
        } else {
            if (pkgName.isNullOrBlank()) "<none>" else "<pkg>"
        }
    }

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
        //    生命周期回调仅挂钩基类 $Registration（缺失时再兜底子类），避免父类/子类重复触发 onActive
        var lifecycleHooked = false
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
            if (!lifecycleHooked || suffix == "\$Registration") {
                val activeCount = SafeReflection.hookAllMethodsSafe(
                    regClass,
                    "onActive",
                    object : SafeReflection.SafeMethodHook("LPM.onActive") {
                        override fun onAfter(param: MethodHookParam) {
                            handleRegistrationActive(param.thisObject)
                        }
                    }
                )
                hookCount += activeCount
                hookCount += SafeReflection.hookAllMethodsSafe(
                    regClass,
                    "onInactive",
                    object : SafeReflection.SafeMethodHook("LPM.onInactive") {
                        override fun onAfter(param: MethodHookParam) {
                            param.thisObject?.let { activeRegistrations.remove(System.identityHashCode(it)) }
                        }
                    }
                )
                hookCount += SafeReflection.hookAllMethodsSafe(
                    regClass,
                    "onUnregister",
                    object : SafeReflection.SafeMethodHook("LPM.onUnregister") {
                        override fun onAfter(param: MethodHookParam) {
                            param.thisObject?.let { activeRegistrations.remove(System.identityHashCode(it)) }
                        }
                    }
                )
                if (activeCount > 0) {
                    lifecycleHooked = true
                }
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
                    val config = PackageUidResolver.effectiveConfig(Binder.getCallingUid(), null, base) ?: return
                    if (!config.isCoordinateReady()) return

                    val original = param.result as? Location ?: return
                    val provider = original.provider
                        ?: extractProviderFromArgs(param.args)
                        ?: LocationManager.GPS_PROVIDER
                    val mock = buildMockLocation(provider, config, original) ?: return
                    param.result = mock
                    if (config.fuzzyMode.isNotEmpty()) return
                    SafeReflection.logHitThrottled("LMS.getLastLocation:${Binder.getCallingUid()}") {
                        "LMS.getLastLocation uid=${Binder.getCallingUid()} -> ${logCoordSummary(mock.latitude, mock.longitude)}"
                    }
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

        val (uid, pkgName) = extractIdentityFromHolder(param.thisObject)
        val config = PackageUidResolver.effectiveConfig(uid, pkgName, base) ?: return
        if (!config.isCoordinateReady()) return

        val args = param.args ?: return
        for (i in args.indices) {
            val arg = args[i] ?: continue
            val className = arg.javaClass.name
            if (className == "android.location.LocationResult") {
                val mockedResult = buildMockLocationResult(arg, config)
                if (mockedResult != null) {
                    args[i] = mockedResult
                    if (config.fuzzyMode.isNotEmpty()) return
                    SafeReflection.logHitThrottled("LPM.acceptLocationChange:$uid") {
                        "LPM.acceptLocationChange uid=$uid pkg=${logPkgSummary(pkgName)} -> wgs84=${logCoordSummary(config.wgs84Lat, config.wgs84Lng)}"
                    }
                }
                return
            } else if (arg is Location) {
                val mock = buildMockLocation(
                    arg.provider ?: LocationManager.GPS_PROVIDER,
                    config,
                    arg
                ) ?: return
                args[i] = mock
                if (config.fuzzyMode.isNotEmpty()) return
                SafeReflection.logHitThrottled("LPM.acceptLocationChange.Loc:$uid") {
                    "LPM.acceptLocationChange(Location) uid=$uid pkg=${logPkgSummary(pkgName)} -> ${logCoordSummary(mock.latitude, mock.longitude)}"
                }
                return
            }
        }
    }

    private fun handleProviderGetLastLocation(param: XC_MethodHook.MethodHookParam) {
        if (param.throwable != null) return
        val base = ConfigManager.HookConfigStore.getConfig()
        if (base.workMode != ConfigManager.WorkMode.LSPOSED || !base.enabled) return

        val (argUid, argPkg) = extractIdentityFromArgs(param.args)
        val uid = argUid ?: Binder.getCallingUid()
        val config = PackageUidResolver.effectiveConfig(uid, argPkg, base) ?: return
        if (!config.isCoordinateReady()) return

        val original = param.result as? Location ?: return
        val provider = original.provider
            ?: (SafeReflection.callMethodOrNull(param.thisObject, "getName") as? String)
            ?: (SafeReflection.getFieldValueOrNull(param.thisObject, "mName") as? String)
            ?: LocationManager.GPS_PROVIDER

        val mock = buildMockLocation(provider, config, original) ?: return
        param.result = mock
        if (config.fuzzyMode.isNotEmpty()) return
        SafeReflection.logHitThrottled("LPM.getLastLocation:$uid") {
            "LPM.getLastLocation uid=$uid pkg=${logPkgSummary(argPkg)} provider=$provider -> ${logCoordSummary(mock.latitude, mock.longitude)}"
        }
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
            // Privacy offsets require a physical source. Do not inherit extras, altitude,
            // velocity or bearing that could identify the original fix or trajectory.
            val source = template ?: return null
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

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            mock.verticalAccuracyMeters = sample.verticalAccuracyMeters
            mock.speedAccuracyMetersPerSecond = sample.speedAccuracyMps
            mock.bearingAccuracyDegrees = sample.bearingAccuracyDegrees
        }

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
            list.mapNotNull { item ->
                val tpl = item as? Location
                val provider = tpl?.provider ?: LocationManager.GPS_PROVIDER
                buildMockLocation(provider, config, tpl)
            }
        } else {
            val last = SafeReflection.callMethodOrNull(originalResult, "getLastLocation") as? Location
            listOfNotNull(buildMockLocation(last?.provider ?: LocationManager.GPS_PROVIDER, config, last))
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
    ): Pair<Any, Location>? {
        val resultClass = SafeReflection.findClassOrNull("android.location.LocationResult", classLoader)
            ?: return null
        val mockLoc = buildMockLocation(provider, config, null) ?: return null
        val resultObj = SafeReflection.callStaticMethodOrNull(resultClass, "create", listOf(mockLoc))
            ?: SafeReflection.callStaticMethodOrNull(resultClass, "create", arrayOf(mockLoc))
            ?: SafeReflection.callStaticMethodOrNull(resultClass, "wrap", listOf(mockLoc))
            ?: SafeReflection.callStaticMethodOrNull(resultClass, "wrap", arrayOf(mockLoc))
            ?: return null
        return resultObj to mockLoc
    }

    private fun handleRegistrationActive(reg: Any?) {
        if (reg == null) return
        val base = ConfigManager.HookConfigStore.getConfig()
        if (base.workMode != ConfigManager.WorkMode.LSPOSED || !base.enabled) return
        val (uid, pkgName) = extractIdentityFromHolder(reg)
        val config = PackageUidResolver.effectiveConfig(uid, pkgName, base) ?: return
        if (!config.isCoordinateReady() || config.fuzzyMode.isNotEmpty()) return

        val owner = SafeReflection.callMethodOrNull(reg, "getOwner")
            ?: SafeReflection.getFirstFieldValueOrNull(reg, "this\$0")
        val provider = (SafeReflection.callMethodOrNull(owner, "getName") as? String)
            ?: (SafeReflection.getFieldValueOrNull(owner, "mName") as? String)
            ?: LocationManager.GPS_PROVIDER
        if (provider == LocationManager.PASSIVE_PROVIDER) return

        val isSingleShot = reg.javaClass.name.contains("GetCurrentLocation")
        val key = System.identityHashCode(reg)
        val entry = ActiveRegEntry(WeakReference(reg), uid, pkgName, provider, isSingleShot)
        if (activeRegistrations.put(key, entry) != null) {
            return
        }
        idleTicks.set(0)

        val scheduler = ensurePusherStarted()
        scheduler.schedule(
            { pushToRegistration(key, entry) },
            200L,
            TimeUnit.MILLISECONDS
        )
    }

    private fun ensurePusherStarted(): ScheduledExecutorService {
        pusherScheduler?.takeIf { !it.isShutdown }?.let { return it }
        synchronized(this) {
            pusherScheduler?.takeIf { !it.isShutdown }?.let { return it }
            val exec = Executors.newSingleThreadScheduledExecutor { r ->
                Thread(r, "MistCompass-Pusher").apply { isDaemon = true }
            }
            fun scheduleNext() {
                SafeReflection.safeRun("LocationHooker.scheduleNext") {
                    if (!exec.isShutdown) {
                        val delay = ConfigManager.HookConfigStore.getConfig().pushIntervalMs
                        exec.schedule({
                            pushAllActiveRegistrations()
                            scheduleNext()
                        }, delay, TimeUnit.MILLISECONDS)
                    }
                }
            }
            scheduleNext()
            pusherScheduler = exec
            return exec
        }
    }

    private fun shutdownPusherIfIdleLocked() {
        synchronized(this) {
            if (activeRegistrations.isEmpty()) {
                pusherScheduler?.shutdownNow()
                pusherScheduler = null
                idleTicks.set(0)
            }
        }
    }

    private fun pushAllActiveRegistrations() {
        SafeReflection.safeRun("LocationHooker.pushAllActiveRegistrations") {
            val config = ConfigManager.HookConfigStore.getConfig()
            if (config.workMode != ConfigManager.WorkMode.LSPOSED || !config.enabled) {
                activeRegistrations.clear()
                shutdownPusherIfIdleLocked()
                return@safeRun
            }
            if (activeRegistrations.isEmpty()) {
                if (idleTicks.incrementAndGet() >= MAX_IDLE_TICKS) {
                    shutdownPusherIfIdleLocked()
                }
                return@safeRun
            }
            idleTicks.set(0)
            for ((key, entry) in activeRegistrations.entries) {
                pushToRegistration(key, entry)
            }
        }
    }

    private fun pushToRegistration(key: Int, entry: ActiveRegEntry) {
        SafeReflection.safeRun("LocationHooker.pushToRegistration") {
            val reg = entry.ref.get()
            if (reg == null) {
                activeRegistrations.remove(key)
                return@safeRun
            }

            val isActive = SafeReflection.callMethodOrNull(reg, "isActive") as? Boolean
            if (isActive == false) {
                activeRegistrations.remove(key)
                return@safeRun
            }

            // Resolve again at delivery time so a policy change applies to existing registrations.
            val base = ConfigManager.HookConfigStore.getConfig()
            val config = PackageUidResolver.effectiveConfig(entry.uid, entry.pkgName, base)
            if (config == null || !config.isCoordinateReady() || config.fuzzyMode.isNotEmpty()) {
                activeRegistrations.remove(key, entry)
                return@safeRun
            }

            val transport = SafeReflection.callMethodOrNull(reg, "getListener")
                ?: SafeReflection.getFirstFieldValueOrNull(reg, "mListener", "mTransport")
                ?: return@safeRun

            val (mockResult, mockLoc) = createMockLocationResult(
                entry.provider,
                config,
                reg.javaClass.classLoader
            ) ?: return@safeRun

            val deliverMethod = transport.javaClass.methods.firstOrNull {
                it.name == "deliverOnLocationChanged" && it.parameterTypes.size == 2
            } ?: return@safeRun

            try {
                deliverMethod.isAccessible = true
                deliverMethod.invoke(transport, mockResult, null)
                SafeReflection.logHitThrottled("LPM.activePush:${entry.uid}:${entry.provider}") {
                    "Pushed mock location to uid=${entry.uid} pkg=${logPkgSummary(entry.pkgName)} provider=${entry.provider} -> wgs84=${logCoordSummary(mockLoc.latitude, mockLoc.longitude)} speed=${mockLoc.speed} bearing=${mockLoc.bearing} route=${config.isRouteReady()}"
                }
            } catch (ite: InvocationTargetException) {
                if (ite.cause is DeadObjectException) {
                    activeRegistrations.remove(key)
                } else {
                    SafeReflection.logError("deliverOnLocationChanged invocation failed", ite.cause ?: ite)
                }
            } catch (t: Throwable) {
                SafeReflection.logError("deliverOnLocationChanged failed", t)
            } finally {
                if (entry.isSingleShot) {
                    activeRegistrations.remove(key)
                }
            }
        }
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

    private fun extractIdentityFromArgs(args: Array<Any?>?): Pair<Int?, String?> {
        if (args == null) return null to null
        for (arg in args) {
            if (arg != null && arg.javaClass.name.endsWith("CallerIdentity")) {
                return extractFromCallerIdentity(arg)
            }
        }
        return null to null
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
