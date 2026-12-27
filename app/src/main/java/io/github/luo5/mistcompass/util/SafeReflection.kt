// SPDX-License-Identifier: GPL-3.0-only
// Copyright (C) 2026 luo-5
package io.github.luo5.mistcompass.util

import android.os.SystemClock
import de.robv.android.xposed.XC_MethodHook
import de.robv.android.xposed.XposedBridge
import de.robv.android.xposed.XposedHelpers
import java.lang.reflect.Modifier

/**
 * system_server 安全反射与防崩溃辅助工具。
 * 任何反射查找或 Hook 回调异常均在此拦截并记录日志，严禁向系统进程抛出未捕获异常。
 */
object SafeReflection {

    const val TAG = "MistCompass"

    private val throttle = HookLogThrottle()

    fun logInfo(message: String) {
        try {
            XposedBridge.log("[$TAG][I] $message")
        } catch (_: Throwable) {
        }
    }

    fun logHitThrottled(
        key: String,
        intervalMs: Long = 5000L,
        message: () -> String
    ) {
        try {
            if (throttle.acquire(key, SystemClock.elapsedRealtime(), intervalMs)) logInfo(message())
        } catch (_: Throwable) {
        }
    }

    fun logWarn(message: String) {
        try {
            XposedBridge.log("[$TAG][W] $message")
        } catch (_: Throwable) {
        }
    }

    fun logError(message: String, throwable: Throwable? = null) {
        try {
            if (throttle.acquire("error:$message", SystemClock.elapsedRealtime(), 30_000L)) {
                // Exception messages and stack traces can contain provider data and caller identifiers.
                val type = throwable?.javaClass?.simpleName.orEmpty()
                XposedBridge.log("[$TAG][E] $message $type")
            }
        } catch (_: Throwable) {
        }
    }

    inline fun safeRun(action: String, block: () -> Unit) {
        try {
            block()
        } catch (t: Throwable) {
            logError("Action [$action] failed safely", t)
        }
    }

    abstract class SafeMethodHook(private val hookName: String) : XC_MethodHook() {
        protected open fun onBefore(param: MethodHookParam) {}
        protected open fun onAfter(param: MethodHookParam) {}

        final override fun beforeHookedMethod(param: MethodHookParam) {
            safeRun("before/$hookName") { onBefore(param) }
        }

        final override fun afterHookedMethod(param: MethodHookParam) {
            safeRun("after/$hookName") { onAfter(param) }
        }
    }

    fun findClassOrNull(className: String, classLoader: ClassLoader?): Class<*>? {
        return try {
            XposedHelpers.findClassIfExists(className, classLoader)
        } catch (t: Throwable) {
            logError("findClassOrNull failed for $className", t)
            null
        }
    }

    fun findFirstClassOrNull(classNames: List<String>, classLoader: ClassLoader?): Class<*>? {
        for (name in classNames) {
            val clazz = findClassOrNull(name, classLoader)
            if (clazz != null) return clazz
        }
        return null
    }

    fun hookAllMethodsSafe(
        clazz: Class<*>?,
        methodName: String,
        callback: XC_MethodHook
    ): Int {
        if (clazz == null) return 0
        return try {
            var count = 0
            for (method in clazz.declaredMethods) {
                if (method.name == methodName && !Modifier.isAbstract(method.modifiers)) {
                    safeRun("hook/${clazz.name}#$methodName") {
                        XposedBridge.hookMethod(method, callback)
                        count++
                    }
                }
            }
            count
        } catch (t: Throwable) {
            logError("hookAllMethodsSafe failed for ${clazz.name}#$methodName", t)
            0
        }
    }

    fun getFieldValueOrNull(target: Any?, fieldName: String): Any? {
        if (target == null) return null
        return try {
            val field = XposedHelpers.findFieldIfExists(target.javaClass, fieldName) ?: return null
            field.isAccessible = true
            field.get(target)
        } catch (_: Throwable) {
            null
        }
    }

    fun getFirstFieldValueOrNull(target: Any?, vararg fieldNames: String): Any? {
        if (target == null) return null
        for (name in fieldNames) {
            val value = getFieldValueOrNull(target, name)
            if (value != null) return value
        }
        return null
    }

    fun callMethodOrNull(target: Any?, methodName: String, vararg args: Any?): Any? {
        if (target == null) return null
        return try {
            XposedHelpers.callMethod(target, methodName, *args)
        } catch (_: Throwable) {
            null
        }
    }

    fun callStaticMethodOrNull(clazz: Class<*>?, methodName: String, vararg args: Any?): Any? {
        if (clazz == null) return null
        return try {
            XposedHelpers.callStaticMethod(clazz, methodName, *args)
        } catch (_: Throwable) {
            null
        }
    }
}

/** Atomically claim each log interval, even across concurrent Binder callbacks. */
internal class HookLogThrottle(private val capacity: Int = 256) {
    private val hits = LinkedHashMap<String, Long>(16, 0.75f, true)

    @Synchronized
    fun acquire(key: String, now: Long, interval: Long): Boolean {
        val previous = hits[key]
        if (previous != null && now >= previous && now - previous < interval) return false
        hits[key] = now
        if (hits.size > capacity) hits.remove(hits.keys.first())
        return true
    }
}
