// SPDX-License-Identifier: GPL-3.0-only
// Copyright (C) 2026 luo-5
package io.github.luo5.mistcompass.util

import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress
import java.net.URI
import java.util.Locale

/**
 * 自定义地图瓦片 URL 模板与运行期出站瓦片请求安全校验器（防 SSRF / 内网探测 / 用户信息注入）。
 */
object MapTileValidator {
    private const val MAX_TEMPLATE_LENGTH = 2048
    private const val MAX_REQUEST_LENGTH = 4096

    private val BLOCKED_HOSTS = setOf(
        "localhost",
        "localhost.localdomain",
        "metadata.google.internal",
        "metadata.goog",
        "0.0.0.0",
        "::",
        "::1"
    )

    private val SAMPLE_SUBDOMAINS = listOf("a", "b", "c", "1", "2", "3", "4")
    private val SAMPLE_NUMERIC_SUBDOMAINS = listOf("0", "1", "2", "3")
    private val SUBDOMAIN_NUMERIC_REGEX = Regex("""\{s:numeric\}""", RegexOption.IGNORE_CASE)
    private val SUBDOMAIN_GENERIC_REGEX = Regex("""\{s\}""", RegexOption.IGNORE_CASE)

    fun isValidCustomTemplate(rawUrl: String?): Boolean {
        if (rawUrl == null || rawUrl.length > MAX_TEMPLATE_LENGTH) return false
        val url = rawUrl.trim()
        if (url.isEmpty()) return false
        if (url.any { it.isWhitespace() || it.isISOControl() }) return false
        if (!url.startsWith("https://", ignoreCase = true)) return false
        if (!url.contains("{z}") || !url.contains("{x}") || !url.contains("{y}")) return false

        // Never allow tile coordinate placeholders inside authority/host (prevents e.g. 172.{z}.0.1).
        val afterScheme = url.substring("https://".length)
        val authority = afterScheme.substringBefore('/').substringBefore('?').substringBefore('#')
        if ("{z}" in authority || "{x}" in authority || "{y}" in authority) return false

        val base = url
            .replace("{z}", "15")
            .replace("{x}", "26979")
            .replace("{y}", "12412")

        val hasNumeric = SUBDOMAIN_NUMERIC_REGEX.containsMatchIn(base)
        val hasGeneric = SUBDOMAIN_GENERIC_REGEX.containsMatchIn(base)
        return when {
            hasNumeric && hasGeneric -> SAMPLE_NUMERIC_SUBDOMAINS.all { num ->
                val step = SUBDOMAIN_NUMERIC_REGEX.replace(base, num)
                SAMPLE_SUBDOMAINS.all { sub -> isSafeTileRequestUrl(SUBDOMAIN_GENERIC_REGEX.replace(step, sub)) }
            }
            hasNumeric -> SAMPLE_NUMERIC_SUBDOMAINS.all { num ->
                isSafeTileRequestUrl(SUBDOMAIN_NUMERIC_REGEX.replace(base, num))
            }
            hasGeneric -> SAMPLE_SUBDOMAINS.all { sub ->
                isSafeTileRequestUrl(SUBDOMAIN_GENERIC_REGEX.replace(base, sub))
            }
            else -> isSafeTileRequestUrl(base)
        }
    }

    fun isSafeTileRequestUrl(rawUrl: String?): Boolean {
        if (rawUrl == null || rawUrl.length > MAX_REQUEST_LENGTH) return false
        val text = rawUrl.trim()
        if (text.isEmpty() || text.any { it.isWhitespace() || it.isISOControl() }) {
            return false
        }
        return try {
            if (text.contains('\\')) return false
            val uri = URI(text)
            if (!"https".equals(uri.scheme, ignoreCase = true)) return false
            if (uri.userInfo != null) return false
            val rawAuthority = uri.rawAuthority ?: return false
            if ('@' in rawAuthority || rawAuthority.endsWith(':')) return false
            if (uri.port != -1 && uri.port !in 1..65535) return false
            val rawHost = uri.host ?: return false
            val host = rawHost.lowercase(Locale.ROOT).removePrefix("[").removeSuffix("]").trimEnd('.')
            if (host.length !in 1..253 || '%' in host) return false
            if (host in BLOCKED_HOSTS ||
                host.endsWith(".localhost") ||
                host.endsWith(".local") ||
                host.endsWith(".internal") ||
                host.endsWith(".localdomain")
            ) {
                return false
            }
            if (':' in host) return !isBlockedIpLiteral(host)
            val labels = host.split('.')
            if (labels.size < 2 || labels.any { it.length !in 1..63 }) return false
            if (labels.all { label ->
                    label.all { it in '0'..'9' } ||
                        (label.startsWith("0x") && label.drop(2).all { it in '0'..'9' || it in 'a'..'f' })
                }) return !isBlockedIpLiteral(host)
            true
        } catch (_: Exception) {
            false
        }
    }

    /**
     * Checks a resolved InetAddress (after DNS lookup) against all non-public IPv4/IPv6 ranges.
     */
    fun isBlockedInetAddress(addr: InetAddress): Boolean = when (addr) {
        is Inet4Address -> {
            val b = addr.address
            isBlockedIpv4Bytes(
                b[0].toInt() and 0xFF,
                b[1].toInt() and 0xFF,
                b[2].toInt() and 0xFF,
                b[3].toInt() and 0xFF
            )
        }
        is Inet6Address -> isBlockedIpv6Bytes(addr.address)
        else -> true
    }

    private fun isBlockedIpLiteral(host: String): Boolean {
        // Dotted IPv4 with optional octal/hex segments (e.g., 0177.0.0.1, 0x7f.0.0.1, 127.1)
        if (!host.contains(':')) {
            val parts = host.split('.')
            if (parts.size != 4) return true
            val bytes = IntArray(4)
            for (i in 0 until 4) {
                val seg = parts[i]
                // Any leading-zero multi-digit segment or 0x segment is non-canonical and rejected outright.
                if (seg.startsWith("0x") || (seg.length > 1 && seg.startsWith('0'))) {
                    return true
                }
                val v = seg.toIntOrNull() ?: return true
                if (v < 0 || v > 255) return true
                bytes[i] = v
            }
            return isBlockedIpv4Bytes(bytes[0], bytes[1], bytes[2], bytes[3])
        }

        // IPv6 literal — parse without DNS lookup via numeric bytes (InetAddress.getByName on literal avoids DNS).
        val addr = try {
            InetAddress.getByName(host)
        } catch (_: Throwable) {
            return true
        }
        return isBlockedInetAddress(addr)
    }

    private fun isBlockedIpv4Bytes(a: Int, b: Int, c: Int, d: Int): Boolean {
        if (a == 0) return true                              // 0.0.0.0/8
        if (a == 10) return true                             // 10.0.0.0/8 (RFC1918)
        if (a == 100 && b in 64..127) return true            // 100.64.0.0/10 (CGNAT)
        if (a == 127) return true                            // 127.0.0.0/8 (Loopback)
        if (a == 169 && b == 254) return true                // 169.254.0.0/16 (Link-local / IMDS)
        if (a == 172 && b in 16..31) return true             // 172.16.0.0/12 (RFC1918)
        if (a == 192 && b == 0 && c == 0) return true        // 192.0.0.0/24
        if (a == 192 && b == 0 && c == 2) return true        // 192.0.2.0/24 (TEST-NET-1)
        if (a == 192 && b == 168) return true                // 192.168.0.0/16 (RFC1918)
        if (a == 198 && b in 18..19) return true             // 198.18.0.0/15 (Benchmarking)
        if (a == 198 && b == 51 && c == 100) return true     // 198.51.100.0/24
        if (a == 203 && b == 0 && c == 113) return true      // 203.0.113.0/24
        if (a >= 224) return true                            // Multicast & reserved (224.0.0.0/4, 240.0.0.0/4)
        return false
    }

    private fun isBlockedIpv6Bytes(bytes: ByteArray): Boolean {
        if (bytes.size != 16) return true
        // :: (unspecified) and ::1 (loopback)
        val first15Zero = (0 until 15).all { bytes[it].toInt() == 0 }
        if (first15Zero && (bytes[15].toInt() == 0 || bytes[15].toInt() == 1)) return true
        val b0 = bytes[0].toInt() and 0xFF
        val b1 = bytes[1].toInt() and 0xFF
        val b2 = bytes[2].toInt() and 0xFF
        val b3 = bytes[3].toInt() and 0xFF
        if ((b0 and 0xFE) == 0xFC) return true               // fc00::/7 (ULA)
        if (b0 == 0xFE && (b1 and 0xC0) == 0x80) return true // fe80::/10 (Link-local)
        if (b0 == 0xFE && (b1 and 0xC0) == 0xC0) return true // fec0::/10 (Deprecated site-local)
        if (b0 == 0xFF) return true                          // ff00::/8 (Multicast)
        // 0100::/64 (Discard-Only Address Block, RFC 6666)
        if (b0 == 0x01 && b1 == 0x00 && (2 until 8).all { bytes[it].toInt() == 0 }) return true
        // 64:ff9b::/96 (NAT64 well-known prefix embedding IPv4)
        val isNat64 = b0 == 0x00 && b1 == 0x64 && b2 == 0xFF && b3 == 0x9B &&
            (4 until 12).all { bytes[it].toInt() == 0 }
        if (isNat64) {
            return isBlockedIpv4Bytes(
                bytes[12].toInt() and 0xFF,
                bytes[13].toInt() and 0xFF,
                bytes[14].toInt() and 0xFF,
                bytes[15].toInt() and 0xFF
            )
        }
        // 64:ff9b:1::/48 (RFC 8215 local-use NAT64)
        if (b0 == 0x00 && b1 == 0x64 && b2 == 0xFF && b3 == 0x9B &&
            (bytes[4].toInt() and 0xFF) == 0x00 && (bytes[5].toInt() and 0xFF) == 0x01
        ) return true
        // 2002::/16 (6to4 embedding IPv4 in bytes[2..5])
        if (b0 == 0x20 && b1 == 0x02) {
            return isBlockedIpv4Bytes(
                b2, b3, bytes[4].toInt() and 0xFF, bytes[5].toInt() and 0xFF
            )
        }
        // IPv4-translated (::ffff:0:a.b.c.d, RFC 2765)
        val isV4Translated = (0 until 8).all { bytes[it].toInt() == 0 } &&
            (bytes[8].toInt() and 0xFF) == 0xFF &&
            (bytes[9].toInt() and 0xFF) == 0xFF &&
            bytes[10].toInt() == 0 && bytes[11].toInt() == 0
        // IPv4-mapped (::ffff:a.b.c.d) or IPv4-compatible (::a.b.c.d)
        val isV4Mapped = (0 until 10).all { bytes[it].toInt() == 0 } &&
            (bytes[10].toInt() and 0xFF) == 0xFF &&
            (bytes[11].toInt() and 0xFF) == 0xFF
        val isV4Compat = (0 until 12).all { bytes[it].toInt() == 0 }
        if (isV4Mapped || isV4Compat || isV4Translated) {
            return isBlockedIpv4Bytes(
                bytes[12].toInt() and 0xFF,
                bytes[13].toInt() and 0xFF,
                bytes[14].toInt() and 0xFF,
                bytes[15].toInt() and 0xFF
            )
        }
        return false
    }
}
