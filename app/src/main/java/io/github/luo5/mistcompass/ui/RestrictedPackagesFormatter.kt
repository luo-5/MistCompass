// SPDX-License-Identifier: GPL-3.0-only
// Copyright (C) 2026 luo-5
package io.github.luo5.mistcompass.ui

import io.github.luo5.mistcompass.R
import io.github.luo5.mistcompass.config.RestrictedPackages
import io.github.luo5.mistcompass.config.RestrictedPackages.Category

/**
 * UI 层专用：将纯 Kotlin 的 RestrictedPackages 映射到本地化字符串资源，
 * 避免 Hook 核心层引入 Android R 资源类。
 */
object RestrictedPackagesFormatter {

    fun categoryLabelRes(category: Category): Int = when (category) {
        Category.WORK -> R.string.category_work
        Category.PUBLIC -> R.string.category_public
        Category.TRANSPORT -> R.string.category_transport
        Category.CAMPUS -> R.string.category_campus
        Category.FINANCE -> R.string.category_finance
    }

    private val PACKAGE_NAME_RES: Map<String, Int> = mapOf(
        "com.alibaba.android.rimet" to R.string.app_com_alibaba_android_rimet,
        "com.tencent.wework" to R.string.app_com_tencent_wework,
        "com.ss.android.lark" to R.string.app_com_ss_android_lark,
        "com.hicorenational.antifraud" to R.string.app_com_hicorenational_antifraud,
        "com.tmri.app.main" to R.string.app_com_tmri_app_main,
        "com.chinatax.etax" to R.string.app_com_chinatax_etax,
        "com.sdu.didi.psnger" to R.string.app_com_sdu_didi_psnger,
        "com.sdu.didi.gsui" to R.string.app_com_sdu_didi_gsui,
        "com.sankuai.meituan.dispatch.crowdsource" to R.string.app_com_sankuai_meituan_dispatch_crowdsource,
        "me.ele.crowdsource" to R.string.app_me_ele_crowdsource,
        "com.dada.mobile.android" to R.string.app_com_dada_mobile_android,
        "com.lptiyu.tanke" to R.string.app_com_lptiyu_tanke,
        "com.chaoxing.mobile" to R.string.app_com_chaoxing_mobile,
        "com.wisedu.cpdaily" to R.string.app_com_wisedu_cpdaily,
        "com.eg.android.AlipayGphone" to R.string.app_com_eg_android_alipaygphone,
        "com.unionpay" to R.string.app_com_unionpay,
        "com.icbc" to R.string.app_com_icbc,
        "cmb.pb" to R.string.app_cmb_pb,
        "com.chinamworld.main" to R.string.app_com_chinamworld_main,
        "com.android.bankabc" to R.string.app_com_android_bankabc
    )

    fun appLabelRes(packageName: String): Int? = PACKAGE_NAME_RES[packageName]

    /**
     * 生成便于在「关于」页面展示的分类排除清单文本。
     */
    fun formatReadableList(text: (Int) -> String): String {
        val sb = StringBuilder()
        sb.appendLine(text(R.string.excluded_intro).format(RestrictedPackages.ALL.size))
        sb.appendLine()
        val grouped = RestrictedPackages.DISPLAY_ENTRIES.groupBy { it.category }
        for ((category, entries) in grouped) {
            sb.appendLine("【${text(categoryLabelRes(category))}】")
            for (entry in entries) {
                val label = appLabelRes(entry.packageName)?.let(text) ?: entry.packageName
                sb.appendLine("• $label  (${entry.packageName})")
            }
            sb.appendLine()
        }
        sb.append(text(R.string.excluded_footer))
        return sb.toString()
    }
}
