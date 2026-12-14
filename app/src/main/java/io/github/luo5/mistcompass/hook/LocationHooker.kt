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
import io.github.luo5.mistcompass.util.CoordinateConverter
import io.github.luo5.mistcompass.util.SafeReflection
import de.robv.android.xposed.XC_MethodHook
import java.lang.ref.WeakReference
import java.lang.reflect.InvocationTargetException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.ThreadLocalRandom
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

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
    private val pusherStarted = AtomicBoolean(false)

    @Volatile
    private var pusherScheduler: ScheduledExecutorService? = null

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

            hookLegacyLocationManagerService(classLoader, hookReceiver = (modernHookCount == 0))
        }
    }

    private fun hookModernProviderManager(
        providerManagerClass: Class<*>,
        classLoader: ClassLoader?
    ): Int {
        var hookCount = 0
        val baseName = providerManagerClass.name

        // 1. 拦截位置下发过滤与投递：Registration.acceptLocationChange(LocationResult)
        //    同时跟踪 onActive / onInactive / onUnregister，用于无卫星信号时的主动位置分发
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
                regClass,
                "onActive",
                object : SafeReflection.SafeMethodHook("LPM.onActive") {
                    override fun onAfter(param: MethodHookParam) {
                        handleRegistrationActive(param.thisObject)
                    }
                }
            )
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
                    val config = ConfigManager.HookConfigStore.getConfig()
                    if (config.workMode != ConfigManager.WorkMode.LSPOSED || !config.enabled || !config.isCoordinateReady()) return
                    if (!PackageUidResolver.isCallingUidTarget(config)) return

                    val original = param.result as? Location
                    val provider = original?.provider
                        ?: extractProviderFromArgs(param.args)
                        ?: LocationManager.GPS_PROVIDER
                    val mock = buildMockLocation(provider, config, original)
                    param.result = mock
                    SafeReflection.logHitThrottled("LMS.getLastLocation:${Binder.getCallingUid()}") {
                        "LMS.getLastLocation uid=${Binder.getCallingUid()} -> (${mock.latitude}, ${mock.longitude})"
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
                        val config = ConfigManager.HookConfigStore.getConfig()
                        if (config.workMode != ConfigManager.WorkMode.LSPOSED || !config.enabled || !config.isCoordinateReady()) return
                        val (uid, pkgName) = extractIdentityFromHolder(param.thisObject)
                        if (!PackageUidResolver.isUidOrPackageTarget(uid, pkgName, config)) return

                        val args = param.args ?: return
                        for (i in args.indices) {
                            val arg = args[i]
                            if (arg is Location) {
                                args[i] = buildMockLocation(
                                    arg.provider ?: LocationManager.GPS_PROVIDER,
                                    config,
                                    arg
                                )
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
        val config = ConfigManager.HookConfigStore.getConfig()
        if (config.workMode != ConfigManager.WorkMode.LSPOSED || !config.enabled || !config.isCoordinateReady()) return

        val (uid, pkgName) = extractIdentityFromHolder(param.thisObject)
        if (!PackageUidResolver.isUidOrPackageTarget(uid, pkgName, config)) return

        val args = param.args ?: return
        for (i in args.indices) {
            val arg = args[i] ?: continue
            val className = arg.javaClass.name
            if (className == "android.location.LocationResult") {
                val mockedResult = buildMockLocationResult(arg, config)
                if (mockedResult != null) {
                    args[i] = mockedResult
                    SafeReflection.logHitThrottled("LPM.acceptLocationChange:$uid:$pkgName") {
                        "LPM.acceptLocationChange uid=$uid pkg=$pkgName -> wgs84=(${config.wgs84Lat}, ${config.wgs84Lng})"
                    }
                }
                return
            } else if (arg is Location) {
                val mock = buildMockLocation(
                    arg.provider ?: LocationManager.GPS_PROVIDER,
                    config,
                    arg
                )
                args[i] = mock
                SafeReflection.logHitThrottled("LPM.acceptLocationChange.Loc:$uid:$pkgName") {
                    "LPM.acceptLocationChange(Location) uid=$uid pkg=$pkgName -> (${mock.latitude}, ${mock.longitude})"
                }
                return
            }
        }
    }

    private fun handleProviderGetLastLocation(param: XC_MethodHook.MethodHookParam) {
        if (param.throwable != null) return
        val config = ConfigManager.HookConfigStore.getConfig()
        if (config.workMode != ConfigManager.WorkMode.LSPOSED || !config.enabled || !config.isCoordinateReady()) return

        val (argUid, argPkg) = extractIdentityFromArgs(param.args)
        val uid = argUid ?: Binder.getCallingUid()
        if (!PackageUidResolver.isUidOrPackageTarget(uid, argPkg, config)) return

        val original = param.result as? Location
        val provider = original?.provider
            ?: (SafeReflection.callMethodOrNull(param.thisObject, "getName") as? String)
            ?: (SafeReflection.getFieldValueOrNull(param.thisObject, "mName") as? String)
            ?: LocationManager.GPS_PROVIDER

        val mock = buildMockLocation(provider, config, original)
        param.result = mock
        SafeReflection.logHitThrottled("LPM.getLastLocation:$uid:$argPkg") {
            "LPM.getLastLocation uid=$uid pkg=$argPkg provider=$provider -> (${mock.latitude}, ${mock.longitude})"
        }
    }

    /**
     * 构造全新的 android.location.Location 实例，绝不修改传入的模板对象。
     */
    fun buildMockLocation(
        provider: String,
        config: MockConfig,
        template: Location? = null
    ): Location {
        val safeProvider = provider.ifBlank { LocationManager.GPS_PROVIDER }
        val mock = Location(safeProvider)
        val rng = ThreadLocalRandom.current()

        if (config.isRouteReady()) {
            val elapsedSec = ((System.currentTimeMillis() - config.routeStartTimeMs).coerceAtLeast(0L)) / 1000.0
            val routePt = CoordinateConverter.interpolateRoutePosition(
                config.routeStartWgsLat,
                config.routeStartWgsLng,
                config.routeEndWgsLat,
                config.routeEndWgsLng,
                config.routeSpeedMps,
                elapsedSec,
                config.routeLoopMode
            )
            val jittered = CoordinateConverter.applyRandomJitter(
                routePt.lat,
                routePt.lng,
                config.jitterMeters.coerceAtMost(1.2)
            )
            mock.latitude = jittered.lat
            mock.longitude = jittered.lng
            mock.speed = if (routePt.speedMps > 0f) {
                routePt.speedMps * (0.95f + rng.nextFloat() * 0.10f)
            } else {
                0.0f
            }
            mock.bearing = routePt.bearingDegrees
        } else {
            val jittered = CoordinateConverter.applyRandomJitter(
                config.wgs84Lat,
                config.wgs84Lng,
                config.jitterMeters
            )
            mock.latitude = jittered.lat
            mock.longitude = jittered.lng
            mock.speed = 0.0f
            mock.bearing = 0.0f
        }

        val accMin = config.accuracyMinMeters
        val accMax = config.accuracyMaxMeters.coerceAtLeast(accMin)
        val accuracy = if (accMax > accMin) {
            accMin + rng.nextFloat() * (accMax - accMin)
        } else {
            accMin
        }
        mock.accuracy = accuracy

        val altJitter = (rng.nextDouble() - 0.5) * 0.6
        mock.altitude = (template?.takeIf { it.hasAltitude() }?.altitude ?: config.altitudeMeters) + altJitter

        mock.time = System.currentTimeMillis()
        mock.elapsedRealtimeNanos = SystemClock.elapsedRealtimeNanos()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            mock.verticalAccuracyMeters = (accuracy * 1.2f).coerceAtLeast(3.0f)
            mock.speedAccuracyMetersPerSecond = if (mock.speed > 0f) 0.5f else 0.1f
            mock.bearingAccuracyDegrees = if (mock.speed > 0f) 8.0f else 15.0f
        }

        val extras = Bundle()
        if (safeProvider == LocationManager.GPS_PROVIDER) {
            extras.putInt("satellites", rng.nextInt(9, 16))
        }
        mock.extras = extras

        if (config.stripMockFlags) {
            stripMockFlags(mock)
        }
        return mock
    }

    /**
     * 通过反射创建全新的 android.location.LocationResult，保持原始 Provider 类型。
     */
    fun buildMockLocationResult(originalResult: Any, config: MockConfig): Any? {
        val list = SafeReflection.callMethodOrNull(originalResult, "asList") as? List<*>
        val templateLoc = list?.firstOrNull() as? Location
        val provider = templateLoc?.provider ?: LocationManager.GPS_PROVIDER
        val mockLoc = buildMockLocation(provider, config, templateLoc)

        val resultClass = originalResult.javaClass
        return SafeReflection.callStaticMethodOrNull(resultClass, "create", listOf(mockLoc))
            ?: SafeReflection.callStaticMethodOrNull(resultClass, "create", arrayOf(mockLoc))
            ?: SafeReflection.callStaticMethodOrNull(resultClass, "wrap", listOf(mockLoc))
            ?: SafeReflection.callStaticMethodOrNull(resultClass, "wrap", arrayOf(mockLoc))
    }

    private fun createMockLocationResult(
        provider: String,
        config: MockConfig,
        classLoader: ClassLoader?
    ): Pair<Any, Location>? {
        val resultClass = SafeReflection.findClassOrNull("android.location.LocationResult", classLoader)
            ?: return null
        val mockLoc = buildMockLocation(provider, config, null)
        val resultObj = SafeReflection.callStaticMethodOrNull(resultClass, "create", listOf(mockLoc))
            ?: SafeReflection.callStaticMethodOrNull(resultClass, "create", arrayOf(mockLoc))
            ?: SafeReflection.callStaticMethodOrNull(resultClass, "wrap", listOf(mockLoc))
            ?: SafeReflection.callStaticMethodOrNull(resultClass, "wrap", arrayOf(mockLoc))
            ?: return null
        return resultObj to mockLoc
    }

    private fun handleRegistrationActive(reg: Any?) {
        if (reg == null) return
        val config = ConfigManager.HookConfigStore.getConfig()
        if (config.workMode != ConfigManager.WorkMode.LSPOSED) return
        val (uid, pkgName) = extractIdentityFromHolder(reg)
        if (!PackageUidResolver.isTargetPackage(uid, pkgName, config)) return

        val owner = SafeReflection.callMethodOrNull(reg, "getOwner")
            ?: SafeReflection.getFirstFieldValueOrNull(reg, "this\$0")
        val provider = (SafeReflection.callMethodOrNull(owner, "getName") as? String)
            ?: (SafeReflection.getFieldValueOrNull(owner, "mName") as? String)
            ?: LocationManager.GPS_PROVIDER
        if (provider == LocationManager.PASSIVE_PROVIDER) return

        val isSingleShot = reg.javaClass.name.contains("GetCurrentLocation")
        val key = System.identityHashCode(reg)
        val entry = ActiveRegEntry(WeakReference(reg), uid, pkgName, provider, isSingleShot)
        activeRegistrations[key] = entry

        val scheduler = ensurePusherStarted()
        scheduler.schedule(
            { pushToRegistration(key, entry) },
            200L,
            TimeUnit.MILLISECONDS
        )
    }

    private fun ensurePusherStarted(): ScheduledExecutorService {
        pusherScheduler?.let { return it }
        if (pusherStarted.compareAndSet(false, true)) {
            val exec = Executors.newSingleThreadScheduledExecutor { r ->
                Thread(r, "MistCompass-Pusher").apply { isDaemon = true }
            }
            exec.scheduleWithFixedDelay(
                { pushAllActiveRegistrations() },
                1000L,
                1000L,
                TimeUnit.MILLISECONDS
            )
            pusherScheduler = exec
            return exec
        }
        return pusherScheduler ?: Executors.newSingleThreadScheduledExecutor { r ->
            Thread(r, "MistCompass-Pusher-Fallback").apply { isDaemon = true }
        }
    }

    private fun pushAllActiveRegistrations() {
        SafeReflection.safeRun("LocationHooker.pushAllActiveRegistrations") {
            if (activeRegistrations.isEmpty()) return@safeRun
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

            val config = ConfigManager.HookConfigStore.getConfig()
            if (config.workMode != ConfigManager.WorkMode.LSPOSED || !config.enabled || !config.isCoordinateReady()) return@safeRun
            if (!PackageUidResolver.isUidOrPackageTarget(entry.uid, entry.pkgName, config)) return@safeRun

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
                    "Pushed mock location to uid=${entry.uid} pkg=${entry.pkgName} provider=${entry.provider} -> wgs84=(${mockLoc.latitude}, ${mockLoc.longitude}) speed=${mockLoc.speed} bearing=${mockLoc.bearing} route=${config.isRouteReady()}"
                }
                if (entry.isSingleShot) {
                    activeRegistrations.remove(key)
                }
            } catch (ite: InvocationTargetException) {
                if (ite.cause is DeadObjectException) {
                    activeRegistrations.remove(key)
                } else {
                    SafeReflection.logError("deliverOnLocationChanged invocation failed", ite.cause ?: ite)
                }
            }
        }
    }

    private fun stripMockFlags(location: Location) {
        // Android 12+ (@SystemApi setMock) & Android <= 11 (setIsFromMockProvider)
        SafeReflection.callMethodOrNull(location, "setMock", false)
        SafeReflection.callMethodOrNull(location, "setIsFromMockProvider", false)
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
