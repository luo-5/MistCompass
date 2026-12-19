// SPDX-License-Identifier: GPL-3.0-only
// Copyright (C) 2026 luo-5
package io.github.luo5.mistcompass.util

import android.app.AppOpsManager
import android.content.Context
import android.os.Build
import android.os.Process
import java.util.concurrent.TimeUnit

/**
 * 独立模式 Root 权限辅助工具：
 * 仅用于执行一条标准 `appops set <pkg> android:mock_location allow` 命令，
 * 以便已 Root 设备一键免重启启用 Android 官方模拟位置服务。
 */
object RootShellHelper {

    fun grantMockLocationViaRoot(packageName: String): Boolean {
        if (packageName.isBlank() || !packageName.matches(Regex("^[a-zA-Z0-9._]+$"))) {
            return false
        }
        var process: java.lang.Process? = null
        var drainThread: Thread? = null
        return try {
            process = ProcessBuilder(
                "su",
                "-c",
                "appops set $packageName android:mock_location allow"
            )
                .redirectErrorStream(true)
                .start()
            val p = process
            drainThread = Thread {
                try {
                    p.inputStream.use { input ->
                        val buf = ByteArray(1024)
                        while (input.read(buf) != -1) {
                            // discard output to prevent pipe buffer deadlock
                        }
                    }
                } catch (_: Throwable) {
                }
            }.apply {
                isDaemon = true
                start()
            }
            val finished = p.waitFor(3, TimeUnit.SECONDS)
            if (!finished) {
                p.destroyForcibly()
                false
            } else {
                drainThread.join(200)
                p.exitValue() == 0
            }
        } catch (_: Throwable) {
            process?.destroyForcibly()
            false
        } finally {
            try {
                process?.inputStream?.close()
            } catch (_: Throwable) {
            }
            try {
                process?.outputStream?.close()
            } catch (_: Throwable) {
            }
            try {
                process?.errorStream?.close()
            } catch (_: Throwable) {
            }
            if (process?.isAlive == true) {
                process.destroyForcibly()
            }
        }
    }

    @Suppress("DEPRECATION")
    fun hasMockLocationPermission(context: Context): Boolean {
        return try {
            val appOps = context.getSystemService(Context.APP_OPS_SERVICE) as? AppOpsManager
                ?: return false
            val mode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                appOps.unsafeCheckOpNoThrow(
                    AppOpsManager.OPSTR_MOCK_LOCATION,
                    Process.myUid(),
                    context.packageName
                )
            } else {
                appOps.checkOpNoThrow(
                    AppOpsManager.OPSTR_MOCK_LOCATION,
                    Process.myUid(),
                    context.packageName
                )
            }
            mode == AppOpsManager.MODE_ALLOWED
        } catch (_: Throwable) {
            false
        }
    }
}
