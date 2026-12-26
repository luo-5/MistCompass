// SPDX-License-Identifier: GPL-3.0-only
// Copyright (C) 2026 luo-5
package io.github.luo5.mistcompass.config

/**
 * 内置敏感应用硬性排除清单（合规防滥用边界）。
 *
 * 清单涵盖常见考勤打卡与办公、政务反诈与交管、网约车与即时配送骑手端、
 * 校园考勤运动及主流银行支付应用。Hook 核心层（含全局模式）与 UI 层均会
 * 强制跳过清单内包名，始终放行真实位置与原始网络信息。
 *
 * 保持纯 Kotlin 无 Android R 资源依赖，确保在 system_server Hook 进程中零额外类加载风险。
 */
object RestrictedPackages {

    enum class Category {
        WORK,
        PUBLIC,
        TRANSPORT,
        CAMPUS,
        FINANCE
    }

    data class RestrictedAppEntry(
        val category: Category,
        val packageName: String
    )

    val DISPLAY_ENTRIES: List<RestrictedAppEntry> = listOf(
        // 考勤打卡与企业办公
        RestrictedAppEntry(Category.WORK, "com.alibaba.android.rimet"),
        RestrictedAppEntry(Category.WORK, "com.tencent.wework"),
        RestrictedAppEntry(Category.WORK, "com.ss.android.lark"),

        // 政务服务、反诈与交通管理
        RestrictedAppEntry(Category.PUBLIC, "com.hicorenational.antifraud"),
        RestrictedAppEntry(Category.PUBLIC, "com.tmri.app.main"),
        RestrictedAppEntry(Category.PUBLIC, "com.chinatax.etax"),

        // 网约车及即时配送骑手端
        RestrictedAppEntry(Category.TRANSPORT, "com.sdu.didi.psnger"),
        RestrictedAppEntry(Category.TRANSPORT, "com.sdu.didi.gsui"),
        RestrictedAppEntry(Category.TRANSPORT, "com.sankuai.meituan.dispatch.crowdsource"),
        RestrictedAppEntry(Category.TRANSPORT, "me.ele.crowdsource"),
        RestrictedAppEntry(Category.TRANSPORT, "com.dada.mobile.android"),

        // 校园打卡与校园运动
        RestrictedAppEntry(Category.CAMPUS, "com.lptiyu.tanke"),
        RestrictedAppEntry(Category.CAMPUS, "com.chaoxing.mobile"),
        RestrictedAppEntry(Category.CAMPUS, "com.wisedu.cpdaily"),

        // 主流银行与金融支付
        RestrictedAppEntry(Category.FINANCE, "com.eg.android.AlipayGphone"),
        RestrictedAppEntry(Category.FINANCE, "com.unionpay"),
        RestrictedAppEntry(Category.FINANCE, "com.icbc"),
        RestrictedAppEntry(Category.FINANCE, "cmb.pb"),
        RestrictedAppEntry(Category.FINANCE, "com.chinamworld.main"),
        RestrictedAppEntry(Category.FINANCE, "com.android.bankabc")
    )

    val ALL: Set<String> = DISPLAY_ENTRIES.mapTo(LinkedHashSet()) { it.packageName }

    fun isRestricted(packageName: String?): Boolean {
        val clean = packageName?.trim()
        if (clean.isNullOrEmpty()) return false
        return clean in ALL
    }

    fun isAnyRestricted(packages: Collection<String>): Boolean {
        return packages.any { isRestricted(it) }
    }

    /**
     * 将输入包名集合拆分为 (允许集合, 被排除的受限集合)。
     */
    fun filterAllowed(packages: Set<String>): Pair<Set<String>, Set<String>> {
        if (packages.isEmpty()) return emptySet<String>() to emptySet()
        val allowed = LinkedHashSet<String>()
        val blocked = LinkedHashSet<String>()
        for (pkg in packages) {
            val clean = pkg.trim()
            if (clean.isEmpty()) continue
            if (clean in ALL) {
                blocked.add(clean)
            } else {
                allowed.add(clean)
            }
        }
        return allowed to blocked
    }
}
