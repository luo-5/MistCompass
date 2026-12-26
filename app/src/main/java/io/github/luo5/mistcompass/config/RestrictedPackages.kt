// SPDX-License-Identifier: GPL-3.0-only
// Copyright (C) 2026 luo-5
package io.github.luo5.mistcompass.config

import io.github.luo5.mistcompass.R

/**
 * 内置敏感应用硬性排除清单（合规防滥用边界）。
 *
 * 清单涵盖常见考勤打卡与办公、政务反诈与交管、网约车与即时配送骑手端、
 * 校园考勤运动及主流银行支付应用。Hook 核心层（含全局模式）与 UI 层均会
 * 强制跳过清单内包名，始终放行真实位置与原始网络信息。
 */
object RestrictedPackages {

    data class RestrictedAppEntry(
        val category: Int,
        val displayName: Int,
        val packageName: String
    )

    val DISPLAY_ENTRIES: List<RestrictedAppEntry> = listOf(
        // 考勤打卡与企业办公
        RestrictedAppEntry(R.string.category_work, R.string.app_com_alibaba_android_rimet, "com.alibaba.android.rimet"),
        RestrictedAppEntry(R.string.category_work, R.string.app_com_tencent_wework, "com.tencent.wework"),
        RestrictedAppEntry(R.string.category_work, R.string.app_com_ss_android_lark, "com.ss.android.lark"),

        // 政务服务、反诈与交通管理
        RestrictedAppEntry(R.string.category_public, R.string.app_com_hicorenational_antifraud, "com.hicorenational.antifraud"),
        RestrictedAppEntry(R.string.category_public, R.string.app_com_tmri_app_main, "com.tmri.app.main"),
        RestrictedAppEntry(R.string.category_public, R.string.app_com_chinatax_etax, "com.chinatax.etax"),

        // 网约车及即时配送骑手端
        RestrictedAppEntry(R.string.category_transport, R.string.app_com_sdu_didi_psnger, "com.sdu.didi.psnger"),
        RestrictedAppEntry(R.string.category_transport, R.string.app_com_sdu_didi_gsui, "com.sdu.didi.gsui"),
        RestrictedAppEntry(R.string.category_transport, R.string.app_com_sankuai_meituan_dispatch_crowdsource, "com.sankuai.meituan.dispatch.crowdsource"),
        RestrictedAppEntry(R.string.category_transport, R.string.app_me_ele_crowdsource, "me.ele.crowdsource"),
        RestrictedAppEntry(R.string.category_transport, R.string.app_com_dada_mobile_android, "com.dada.mobile.android"),

        // 校园打卡与校园运动
        RestrictedAppEntry(R.string.category_campus, R.string.app_com_lptiyu_tanke, "com.lptiyu.tanke"),
        RestrictedAppEntry(R.string.category_campus, R.string.app_com_chaoxing_mobile, "com.chaoxing.mobile"),
        RestrictedAppEntry(R.string.category_campus, R.string.app_com_wisedu_cpdaily, "com.wisedu.cpdaily"),

        // 主流银行与金融支付
        RestrictedAppEntry(R.string.category_finance, R.string.app_com_eg_android_alipaygphone, "com.eg.android.AlipayGphone"),
        RestrictedAppEntry(R.string.category_finance, R.string.app_com_unionpay, "com.unionpay"),
        RestrictedAppEntry(R.string.category_finance, R.string.app_com_icbc, "com.icbc"),
        RestrictedAppEntry(R.string.category_finance, R.string.app_cmb_pb, "cmb.pb"),
        RestrictedAppEntry(R.string.category_finance, R.string.app_com_chinamworld_main, "com.chinamworld.main"),
        RestrictedAppEntry(R.string.category_finance, R.string.app_com_android_bankabc, "com.android.bankabc")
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

    /**
     * 生成便于在「关于」页面展示的分类排除清单文本。
     */
    fun formatReadableList(text: (Int) -> String): String {
        val sb = StringBuilder()
        sb.appendLine(text(R.string.excluded_intro).format(ALL.size))
        sb.appendLine()
        val grouped = DISPLAY_ENTRIES.groupBy { it.category }
        for ((category, entries) in grouped) {
            sb.appendLine("【${text(category)}】")
            for (entry in entries) {
                sb.appendLine("• ${text(entry.displayName)}  (${entry.packageName})")
            }
            sb.appendLine()
        }
        sb.append(text(R.string.excluded_footer))
        return sb.toString()
    }
}
