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
import io.github.luo5.mistcompass.util.SafeReflection
import java.lang.ref.WeakReference
import java.util.Collections

/**
 * 在 system_server / com.android.phone 中根据 Calling UID 安全解析所属包名，
 * 并带短期 TTL 缓存以减少跨进程查询与反射开销。
 */
object PackageUidResolver {

    private const val PER_USER_RANGE = 100_000
    private val uidPackageCache = UidPackageCache()

    @Volatile
    private var cachedContext: WeakReference<Context>? = null

    @Volatile
    private var cachedIPackageManager: Any? = null

    fun registerContext(context: Context?) {
        if (context != null && cachedContext?.get() == null) {
            cachedContext = WeakReference(context.applicationContext ?: context)
        }
    }

    fun initFromSystemServer(classLoader: ClassLoader?) {
        resolveSystemContext(classLoader)
        SafeReflection.safeRun("ScopeProbe.init") {
            android.os.Handler(android.os.Looper.getMainLooper()).post {
                SafeReflection.safeRun("ScopeProbe.install") {
                    if (cachedContext?.get() == null) resolveSystemContext(classLoader)
                    cachedContext?.get()?.let { ScopeProbe.install(it) }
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
    fun isCallingUidTarget(config: MockConfig, callingPackage: String? = null): Boolean {
        val cleanPkg = callingPackage?.trim()?.takeIf { it.isNotEmpty() }
        return effectiveConfig(Binder.getCallingUid(), cleanPkg, config) != null
    }

    fun effectiveConfig(uid: Int?, pkg: String?, config: MockConfig): MockConfig? {
        if (!config.enabled || config.workMode != ConfigManager.WorkMode.LSPOSED) return null
        if (uid == null || uid < 0 || uid % PER_USER_RANGE < Process.FIRST_APPLICATION_UID) return null
        val packages = uidPackageCache.get(
            uid, SystemClock.elapsedRealtime(), binderOnly = pkg == null, resolve = ::resolvePackagesInternal
        )
        return evaluateEffective(uid, pkg, packages, config)
    }

    internal fun evaluateEffective(
        uid: Int?,
        pkg: String?,
        packages: Set<String>,
        config: MockConfig
    ): MockConfig? = AppPolicyResolver.effective(config, pkg, uid, packages)

    internal fun evaluateTargetPackage(
        uid: Int?,
        resolvedPackages: Set<String>,
        fallbackPackageName: String?,
        config: MockConfig
    ): Boolean = evaluateEffective(uid, fallbackPackageName, resolvedPackages, config) != null

    private fun resolvePackagesInternal(uid: Int): Set<String> {
        // Clear calling identity so Android 11+ package visibility filtering or cross-user checks
        // never return a truncated package list for a shared UID inside system_server.
        val token = Binder.clearCallingIdentity()
        try {
            // 1. 优先通过已捕获的系统 Context -> PackageManager 查询
            val pm = resolvePackageManager()
            if (pm != null) {
                try {
                    val arr = pm.getPackagesForUid(uid)
                    if (!arr.isNullOrEmpty()) {
                        return verifiedPackages(arr)
                    }
                } catch (_: Throwable) {
                }
            }

            // 2. 兜底通过 ServiceManager("package") -> IPackageManager.getPackagesForUid 查询
            val ipm = resolveIPackageManager()
            if (ipm != null) {
                val raw = SafeReflection.callMethodOrNull(ipm, "getPackagesForUid", uid)
                if (raw is Array<*>) {
                    return verifiedPackages(raw)
                }
            }
            return emptySet()
        } finally {
            Binder.restoreCallingIdentity(token)
        }
    }

    private fun resolvePackageManager(): PackageManager? {
        cachedContext?.get()?.let { ctx ->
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
                registerContext(ctx)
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

    // A partially readable array could conceal a restricted sibling.
    internal fun verifiedPackages(raw: Array<*>): Set<String> {
        if (raw.any { it !is String || it.isBlank() }) return emptySet()
        return raw.mapTo(linkedSetOf()) { it as String }
    }
}

/** Access-ordered, full-UID cache. PackageManager calls never hold the cache lock. */
internal class UidPackageCache(private val capacity: Int = 512) {
    private data class Entry(val packages: Set<String>, val loaded: Long) {
        fun fresh(now: Long): Boolean {
            val ttl = if (packages.isEmpty()) 2_000L else 10_000L
            return now >= loaded && now - loaded < ttl
        }
    }

    private val entries = LinkedHashMap<Int, Entry>(16, 0.75f, true)
    val size: Int get() = synchronized(entries) { entries.size }

    fun get(uid: Int, now: Long, binderOnly: Boolean = false, resolve: (Int) -> Set<String>): Set<String> {
        // With no package to cross-check, a reused UID must be resolved on every delivery.
        // Publish the fresh answer to named callers too, including failed resolutions.
        if (!binderOnly) synchronized(entries) {
            entries[uid]?.takeIf { it.fresh(now) }?.let { return it.packages }
        }
        val packages = Collections.unmodifiableSet(resolve(uid).toSet())
        synchronized(entries) {
            // A slow lookup must never replace a newer result for this UID.
            val existing = entries[uid]
            if (existing != null && existing.loaded > now) return emptySet()
            if (existing != null && existing.loaded == now && existing.packages != packages) {
                entries[uid] = Entry(emptySet(), now)
                return emptySet()
            }
            entries[uid] = Entry(packages, now)
            if (entries.size > capacity) entries.remove(entries.keys.first())
        }
        return packages
    }
}
