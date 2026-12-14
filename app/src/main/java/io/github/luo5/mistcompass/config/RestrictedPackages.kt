// SPDX-License-Identifier: GPL-3.0-only
// Copyright (C) 2026 luo-5
package io.github.luo5.mistcompass.config

/**
 * 内置敏感应用硬性排除清单（合规防滥用边界）。
 *
 * 清单涵盖常见考勤打卡与办公、政务反诈与交管、网约车与即时配送骑手端、
 * 校园考勤运动及主流银行支付应用。Hook 核心层（含全局模式）与 UI 层均会
 * 强制跳过清单内包名，始终放行真实位置与原始网络信息。
 */
object RestrictedPackages {

    data class RestrictedAppEntry(
        val category: String,
        val displayName: String,
        val packageName: String
    )

    val DISPLAY_ENTRIES: List<RestrictedAppEntry> = listOf(
        // 考勤打卡与企业办公
        RestrictedAppEntry("考勤打卡与企业办公", "钉钉", "com.alibaba.android.rimet"),
        RestrictedAppEntry("考勤打卡与企业办公", "企业微信", "com.tencent.wework"),
        RestrictedAppEntry("考勤打卡与企业办公", "飞书", "com.ss.android.lark"),

        // 政务服务、反诈与交通管理
        RestrictedAppEntry("政务服务、反诈与交管", "国家反诈中心", "com.hicorenational.antifraud"),
        RestrictedAppEntry("政务服务、反诈与交管", "交管 12123", "com.tmri.app.main"),
        RestrictedAppEntry("政务服务、反诈与交管", "个人所得税", "com.chinatax.etax"),

        // 网约车及即时配送骑手端
        RestrictedAppEntry("网约车与即时配送", "滴滴出行", "com.sdu.didi.psnger"),
        RestrictedAppEntry("网约车与即时配送", "滴滴车主", "com.sdu.didi.gsui"),
        RestrictedAppEntry("网约车与即时配送", "美团众包", "com.sankuai.meituan.dispatch.crowdsource"),
        RestrictedAppEntry("网约车与即时配送", "蜂鸟众包", "me.ele.crowdsource"),
        RestrictedAppEntry("网约车与即时配送", "达达骑士版", "com.dada.mobile.android"),

        // 校园打卡与校园运动
        RestrictedAppEntry("校园打卡与校园运动", "步道乐跑", "com.lptiyu.tanke"),
        RestrictedAppEntry("校园打卡与校园运动", "超星学习通", "com.chaoxing.mobile"),
        RestrictedAppEntry("校园打卡与校园运动", "今日校园", "com.wisedu.cpdaily"),

        // 主流银行与金融支付
        RestrictedAppEntry("主流银行与金融支付", "支付宝", "com.eg.android.AlipayGphone"),
        RestrictedAppEntry("主流银行与金融支付", "云闪付", "com.unionpay"),
        RestrictedAppEntry("主流银行与金融支付", "中国工商银行", "com.icbc"),
        RestrictedAppEntry("主流银行与金融支付", "招商银行", "cmb.pb"),
        RestrictedAppEntry("主流银行与金融支付", "中国建设银行", "com.chinamworld.main"),
        RestrictedAppEntry("主流银行与金融支付", "中国农业银行", "com.android.bankabc")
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
    fun formatReadableList(): String {
        val sb = StringBuilder()
        sb.appendLine("在「LSPosed 增强模式」下，以下 ${ALL.size} 个敏感应用包名在 Hook 核心层（含全局模式）与 UI 应用选择器中均强制排除，始终放行真实位置与原始网络信息：")
        sb.appendLine()
        val grouped = DISPLAY_ENTRIES.groupBy { it.category }
        for ((category, entries) in grouped) {
            sb.appendLine("【$category】")
            for (entry in entries) {
                sb.appendLine("• ${entry.displayName}  (${entry.packageName})")
            }
            sb.appendLine()
        }
        sb.append("严禁修改源码或二次打包以移除/绕过上述排除清单。欢迎通过 GitHub PR 补充合法核实的敏感应用包名。")
        return sb.toString()
    }
}
