// SPDX-License-Identifier: GPL-3.0-only
// Copyright (C) 2026 luo-5
package io.github.luo5.mistcompass.ui

import android.view.View
import com.google.android.material.button.MaterialButton
import io.github.luo5.mistcompass.R
import io.github.luo5.mistcompass.config.AppPolicyResolver
import io.github.luo5.mistcompass.config.AppPolicyResolver.Kind
import io.github.luo5.mistcompass.config.AppPolicyResolver.Policy
import io.github.luo5.mistcompass.config.ConfigManager
import io.github.luo5.mistcompass.config.RestrictedPackages
import io.github.luo5.mistcompass.databinding.ActivityMainBinding

class PolicyEditor(private val binding: ActivityMainBinding, val changed: () -> Unit) {
    private val context = binding.root.context
    private var items = emptyMap<String, Policy>()
    var encoded: String
        get() = AppPolicyResolver.encode(items)
        set(value) {
            items = AppPolicyResolver.decode(value)
            render()
        }

    val hasRoute get() = items.values.any { it.kind == Kind.ROUTE }
    fun targets(selected: Set<String>) = (selected + items.keys).filterTo(mutableSetOf()) {
        items[it]?.kind != Kind.PASSTHROUGH
    }

    private val choices = mapOf(
        Kind.FIXED_POINT to (R.id.policyPoint to R.string.strategy_fixed),
        Kind.FUZZY_PRIVACY to (R.id.policyOffset to R.string.strategy_fuzzy),
        Kind.ROUTE to (R.id.policyRoute to R.string.strategy_route),
        Kind.PASSTHROUGH to (R.id.policyPass to R.string.policy_real)
    )

    init {
        with(binding) {
            policyOptions.setOnCheckedChangeListener { _, id ->
                policyLat.visibility = if (id == R.id.policyPoint) View.VISIBLE else View.GONE
                policyLng.visibility = policyLat.visibility
                policyRadius.visibility = if (id == R.id.policyOffset) View.VISIBLE else View.GONE
            }
            policyOptions.check(R.id.policyPoint)
            policyRemove.setOnClickListener {
                items = items - policyPackage.text.toString().trim()
                render()
                changed()
            }
            policyAdd.setOnClickListener {
                val pkg = policyPackage.text.toString().trim()
                val candidate = runCatching {
                    val pm = context.packageManager
                    val uid = pm.getApplicationInfo(pkg, 0).uid
                    val packages = pm.getPackagesForUid(uid).orEmpty().toSet()
                    require(uid % 100000 >= 10000 && pkg in packages &&
                        !RestrictedPackages.isAnyRestricted(packages) && ConfigManager.MODULE_PACKAGE_NAME !in packages)
                    val kind = choices.entries.first { it.value.first == policyOptions.checkedRadioButtonId }.key
                    val policy = when (kind) {
                        Kind.FIXED_POINT -> Policy(kind, policyLat.text.toString().toDouble(), policyLng.text.toString().toDouble())
                        Kind.FUZZY_PRIVACY -> Policy(kind, radius = policyRadius.text.toString().toLong())
                        else -> Policy(kind)
                    }
                    val updated = AppPolicyResolver.encode(items + (pkg to policy))
                    require(AppPolicyResolver.decode(updated)[pkg] == policy)
                    updated
                }.getOrNull()
                if (candidate == null) {
                    policyPackage.error = context.getString(R.string.policy_invalid)
                } else {
                    encoded = candidate
                    changed()
                }
            }
        }
    }

    fun edit(pkg: String) = with(binding) {
        policyPackage.setText(pkg)
        val policy = items[pkg] ?: Policy(Kind.FIXED_POINT)
        policyOptions.check(choices.getValue(policy.kind).first)
        policyLat.setText(java.lang.String.valueOf(policy.lat))
        policyLng.setText(java.lang.String.valueOf(policy.lng))
        policyRadius.setText(java.lang.String.valueOf(policy.radius))
        policyPackage.requestFocus()
    }

    private fun render() {
        binding.policyRows.removeAllViews()
        for ((pkg, policy) in items) {
            binding.policyRows.addView(MaterialButton(context).apply {
                isAllCaps = false
                minHeight = (48 * resources.displayMetrics.density).toInt()
                text = context.getString(R.string.policy_row, pkg, context.getString(choices.getValue(policy.kind).second))
                setOnClickListener { edit(pkg) }
            })
        }
    }
}
