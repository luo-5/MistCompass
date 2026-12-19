// SPDX-License-Identifier: GPL-3.0-only
// Copyright (C) 2026 luo-5
package io.github.luo5.mistcompass.util

import android.os.SystemClock
import de.robv.android.xposed.XC_MethodHook
import de.robv.android.xposed.XposedBridge
import de.robv.android.xposed.XposedHelpers
import java.lang.reflect.Modifier
import java.util.concurrent.ConcurrentHashMap

/**
 * system_server 安全反射与防崩溃辅助工具。
 * 任何反射查找或 Hook 回调异常均在此拦截并记录日志，严禁向系统进程抛出未捕获异常。
 */
object SafeReflection {

    const val TAG = "MistCompass"

    private const val MAX_THROTTLE_KEYS = 256
    private val lastHitLogMs = ConcurrentHashMap<String, Long>()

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
            val now = SystemClock.elapsedRealtime()
            if (lastHitLogMs.size >= MAX_THROTTLE_KEYS) {
                val oldest = lastHitLogMs.entries.sortedBy { it.value }.take(64).map { it.key }
                for (k in oldest) lastHitLogMs.remove(k)
            }
            val prev = lastHitLogMs[key] ?: 0L
            if (now - prev >= intervalMs) {
                lastHitLogMs[key] = now
                logInfo(message())
            }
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
            XposedBridge.log("[$TAG][E] $message")
            if (throwable != null) {
                XposedBridge.log(throwable)
            }
        } catch (_: Throwable) {
        }
    }

    inline fun safeRun(action: String, block: () -> Unit) {
        try {
            block()
        } catch (t: Throwable) {
            logError("Action [$action] failed safely: ${t.message}", t)
        }
    }

    abstract class SafeMethodHook(private val hookName: String) : XC_MethodHook() {
        protected open fun onBefore(param: MethodHookParam) {}
        protected open fun onAfter(param: MethodHookParam) {}

        final override fun beforeHookedMethod(param: MethodHookParam) {
            try {
                onBefore(param)
            } catch (t: Throwable) {
                logError("beforeHookedMethod [$hookName] suppressed error: ${t.message}", t)
            }
        }

        final override fun afterHookedMethod(param: MethodHookParam) {
            try {
                onAfter(param)
            } catch (t: Throwable) {
                logError("afterHookedMethod [$hookName] suppressed error: ${t.message}", t)
            }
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
                    XposedBridge.hookMethod(method, callback)
                    count++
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
