// SPDX-License-Identifier: GPL-3.0-only
// Copyright (C) 2026 luo-5
package io.github.luo5.mistcompass.util

import java.net.URI

/**
 * 自定义地图瓦片 URL 模板安全校验器。
 */
object MapTileValidator {

    private val BLOCKED_HOSTS = setOf(
        "localhost",
        "localhost.localdomain",
        "0.0.0.0",
        "::",
        "::1",
        "0:0:0:0:0:0:0:1"
    )

    fun isValidCustomTemplate(rawUrl: String?): Boolean {
        val url = rawUrl?.trim().orEmpty()
        if (url.isEmpty()) return false
        if (url.any { it.isWhitespace() }) return false
        if (!url.startsWith("https://", ignoreCase = true)) return false
        if (!url.contains("{z}") || !url.contains("{x}") || !url.contains("{y}")) return false

        val sample = url
            .replace("{z}", "15")
            .replace("{x}", "26979")
            .replace("{y}", "12412")
            .replace("{s}", "1")

        return try {
            val uri = URI(sample)
            val scheme = uri.scheme?.lowercase()
            val cleanHost = uri.host?.lowercase()?.removePrefix("[")?.removeSuffix("]")
            scheme == "https" &&
                !cleanHost.isNullOrBlank() &&
                cleanHost !in BLOCKED_HOSTS &&
                !cleanHost.startsWith("127.")
        } catch (_: Throwable) {
            false
        }
    }
}
