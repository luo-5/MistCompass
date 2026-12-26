// SPDX-License-Identifier: GPL-3.0-only
// Copyright (C) 2026 luo-5
package io.github.luo5.mistcompass.hook

import android.content.Context
import android.content.pm.PackageManager
import android.os.Binder
import android.os.Process
import android.os.SystemClock
import io.github.luo5.mistcompass.config.AppPolicyResolver
import io.github.luo5.mistcompass.config.ConfigManager
import io.github.luo5.mistcompass.config.ConfigManager.MockConfig
import io.github.luo5.mistcompass.config.RestrictedPackages
import io.github.luo5.mistcompass.util.SafeReflection
import java.util.concurrent.ConcurrentHashMap

/**
 * 在 system_server / com.android.phone 中根据 Calling UID 安全解析所属包名，
 * 并带短期 TTL 缓存以减少跨进程查询与反射开销。
 */
object PackageUidResolver {

    private const val PER_USER_RANGE = 100_000
    private const val CACHE_TTL_VALID_MS = 10_000L
    private const val CACHE_TTL_EMPTY_MS = 2_000L
    private const val MAX_CACHE_SIZE = 512

    private data class CacheEntry(
        val packages: Set<String>,
        val expireAtElapsedMs: Long,
        var lastAccessElapsedMs: Long
    )

    private val uidPackageCache = ConcurrentHashMap<Int, CacheEntry>()

    @Volatile
    private var cachedContext: Context? = null

    @Volatile
    private var cachedIPackageManager: Any? = null

    fun registerContext(context: Context?) {
        if (context != null && cachedContext == null) {
            cachedContext = context.applicationContext ?: context
        }
    }

    fun initFromSystemServer(classLoader: ClassLoader?) {
        resolveSystemContext(classLoader)
        SafeReflection.safeRun("ScopeProbe.init") {
            android.os.Handler(android.os.Looper.getMainLooper()).post {
                SafeReflection.safeRun("ScopeProbe.install") {
                    if (cachedContext == null) resolveSystemContext(classLoader)
                    cachedContext?.let { ScopeProbe.install(it) }
                }
            }
        }
    }

    private fun resolveSystemContext(classLoader: ClassLoader?) {
        SafeReflection.safeRun("PackageUidResolver.initFromSystemServer") {
            val activityThreadClass = SafeReflection.findClassOrNull(
                "android.app.ActivityThread",
                classLoader
            ) ?: return@safeRun
            val currentThread = SafeReflection.callStaticMethodOrNull(
                activityThreadClass,
                "currentActivityThread"
            ) ?: return@safeRun
            val sysContext = SafeReflection.callMethodOrNull(
                currentThread,
                "getSystemContext"
            ) as? Context
            registerContext(sysContext)
        }
    }

    // Binder-only APIs (Wi-Fi and cell information) must resolve the complete UID too.
    fun isCallingUidTarget(config: MockConfig): Boolean =
        effectiveConfig(Binder.getCallingUid(), null, config) != null

    fun effectiveConfig(uid: Int?, pkg: String?, config: MockConfig): MockConfig? {
        if (!config.enabled || config.workMode != ConfigManager.WorkMode.LSPOSED) return null
        if (uid == null || uid < 0 || uid % PER_USER_RANGE < Process.FIRST_APPLICATION_UID) return null
        return evaluateEffective(uid, pkg, getPackagesForUid(uid), config)
    }

    internal fun evaluateEffective(
        uid: Int?,
        pkg: String?,
        packages: Set<String>,
        config: MockConfig
    ): MockConfig? {
        // Never rely on an explicit package alone. Unresolved or mismatched identities
        // could conceal another package sharing this UID, including a restricted one.
        if (uid == null || packages.isEmpty() || (pkg != null && pkg !in packages)) return null
        if (config.appPolicies.isEmpty() && !evaluateTargetPackage(uid, packages, pkg, config)) return null
        return AppPolicyResolver.effective(config, pkg, uid, packages)
    }

    internal fun evaluateTargetPackage(
        uid: Int?,
        resolvedPackages: Set<String>,
        fallbackPackageName: String?,
        config: MockConfig,
        firstApplicationUid: Int = 10_000
    ): Boolean {
        val cleanFallback = fallbackPackageName?.trim()?.takeIf { it.isNotEmpty() }
        if (RestrictedPackages.isRestricted(cleanFallback) || cleanFallback == ConfigManager.MODULE_PACKAGE_NAME) {
            return false
        }

        if (uid != null) {
            if (uid < 0) return false
            val appId = uid % PER_USER_RANGE
            if (appId < firstApplicationUid) {
                return false
            }
            if (resolvedPackages.isNotEmpty()) {
                if (RestrictedPackages.isAnyRestricted(resolvedPackages)) {
                    return false
                }
                if (resolvedPackages.any { it == ConfigManager.MODULE_PACKAGE_NAME }) {
                    return false
                }
                if (config.globalMode) {
                    return true
                }
                return config.targetPackages.isNotEmpty() &&
                    resolvedPackages.any { it in config.targetPackages }
            }
            // Empty resolvedPackages for an app UID: never fail-open under globalMode;
            // fall through to validate explicit fallbackPackageName only.
        }

        if (cleanFallback == null) {
            return false
        }
        if (config.globalMode) {
            return true
        }
        return config.targetPackages.isNotEmpty() && cleanFallback in config.targetPackages
    }

    fun getPackagesForUid(uid: Int): Set<String> {
        val now = SystemClock.elapsedRealtime()
        val cached = uidPackageCache[uid]
        if (cached != null && now < cached.expireAtElapsedMs) {
            cached.lastAccessElapsedMs = now
            return cached.packages
        }

        val resolved = resolvePackagesInternal(uid)
        if (uidPackageCache.size >= MAX_CACHE_SIZE) {
            pruneCache(now)
        }
        val ttl = if (resolved.isNotEmpty()) CACHE_TTL_VALID_MS else CACHE_TTL_EMPTY_MS
        uidPackageCache[uid] = CacheEntry(resolved, now + ttl, now)
        return resolved
    }

    private fun resolvePackagesInternal(uid: Int): Set<String> {
        // 1. 优先通过已捕获的系统 Context -> PackageManager 查询
        val pm = resolvePackageManager()
        if (pm != null) {
            try {
                val arr = pm.getPackagesForUid(uid)
                if (!arr.isNullOrEmpty()) {
                    return arr.toSet()
                }
            } catch (_: Throwable) {
            }
        }

        // 2. 兜底通过 ServiceManager("package") -> IPackageManager.getPackagesForUid 查询
        val ipm = resolveIPackageManager()
        if (ipm != null) {
            val raw = SafeReflection.callMethodOrNull(ipm, "getPackagesForUid", uid)
            if (raw is Array<*>) {
                val set = raw.mapNotNull { it as? String }.toSet()
                if (set.isNotEmpty()) return set
            }
        }
        return emptySet()
    }

    private fun resolvePackageManager(): PackageManager? {
        cachedContext?.let { ctx ->
            try {
                return ctx.packageManager
            } catch (_: Throwable) {
            }
        }
        return try {
            val atClass = SafeReflection.findClassOrNull("android.app.ActivityThread", null)
            val at = SafeReflection.callStaticMethodOrNull(atClass, "currentActivityThread")
            val ctx = SafeReflection.callMethodOrNull(at, "getSystemContext") as? Context
                ?: SafeReflection.callMethodOrNull(at, "getApplication") as? Context
            if (ctx != null) {
                cachedContext = ctx
                ctx.packageManager
            } else {
                null
            }
        } catch (_: Throwable) {
            null
        }
    }

    private fun resolveIPackageManager(): Any? {
        cachedIPackageManager?.let { return it }
        return try {
            val smClass = SafeReflection.findClassOrNull("android.os.ServiceManager", null)
            val binder = SafeReflection.callStaticMethodOrNull(smClass, "getService", "package")
                ?: return null
            val stubClass = SafeReflection.findClassOrNull(
                "android.content.pm.IPackageManager\$Stub",
                null
            ) ?: return null
            val ipm = SafeReflection.callStaticMethodOrNull(stubClass, "asInterface", binder)
            if (ipm != null) {
                cachedIPackageManager = ipm
            }
            ipm
        } catch (_: Throwable) {
            null
        }
    }

    private fun pruneCache(now: Long) {
        val iterator = uidPackageCache.entries.iterator()
        while (iterator.hasNext()) {
            val entry = iterator.next()
            if (now >= entry.value.expireAtElapsedMs) {
                iterator.remove()
            }
        }
        if (uidPackageCache.size >= MAX_CACHE_SIZE) {
            val evictCount = (uidPackageCache.size - MAX_CACHE_SIZE + 64).coerceAtLeast(1)
            val oldestKeys = uidPackageCache.entries
                .sortedBy { it.value.lastAccessElapsedMs }
                .take(evictCount)
                .map { it.key }
            for (key in oldestKeys) {
                uidPackageCache.remove(key)
            }
        }
    }
}
