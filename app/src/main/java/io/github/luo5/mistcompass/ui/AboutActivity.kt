// SPDX-License-Identifier: GPL-3.0-only
// Copyright (C) 2026 luo-5
package io.github.luo5.mistcompass.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Paint
import android.graphics.Typeface
import android.net.Uri
import android.os.Bundle
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.RelativeSizeSpan
import android.text.style.StyleSpan
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.os.LocaleListCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.LifecycleOwner
import io.github.luo5.mistcompass.BuildConfig
import io.github.luo5.mistcompass.R
import io.github.luo5.mistcompass.config.DebugControlSettings
import io.github.luo5.mistcompass.config.RestrictedPackages
import io.github.luo5.mistcompass.databinding.ActivityAboutBinding
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.snackbar.Snackbar

class AboutActivity : AppCompatActivity() {

    private lateinit var binding: ActivityAboutBinding

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityAboutBinding.inflate(layoutInflater)
        setContentView(binding.root)

        val baseTop = binding.root.paddingTop
        val baseBottom = binding.root.paddingBottom
        ViewCompat.setOnApplyWindowInsetsListener(binding.root) { v, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            v.setPadding(v.paddingLeft, baseTop + bars.top, v.paddingRight, baseBottom + bars.bottom)
            insets
        }

        val locales = AppCompatDelegate.getApplicationLocales()
        val language = if (locales.isEmpty) null else locales[0]?.language
        binding.languageOptions.check(
            when (language) {
                "zh" -> R.id.languageZh
                "en" -> R.id.languageEn
                else -> R.id.languageSystem
            }
        )
        binding.languageOptions.setOnCheckedChangeListener { _, checked ->
            val tags = when (checked) {
                R.id.languageZh -> "zh-CN"
                R.id.languageEn -> "en"
                else -> ""
            }
            AppCompatDelegate.setApplicationLocales(LocaleListCompat.forLanguageTags(tags))
        }

        binding.adbOptIn.isEnabled = ConsentDialog.isAccepted(this)
        binding.adbOptIn.isChecked = DebugControlSettings.enabled(this)
        var updatingAdbSwitch = false
        binding.adbOptIn.setOnCheckedChangeListener { _, isChecked ->
            if (updatingAdbSwitch) return@setOnCheckedChangeListener
            DebugControlSettings.setEnabled(this, isChecked && ConsentDialog.isAccepted(this))
            val actual = DebugControlSettings.enabled(this)
            if (binding.adbOptIn.isChecked != actual) {
                updatingAdbSwitch = true
                binding.adbOptIn.isChecked = actual
                updatingAdbSwitch = false
            }
        }

        binding.diagnostics.setOnClickListener {
            startActivity(Intent(this, DiagnosticsActivity::class.java))
        }
        binding.btnAboutBack.setOnClickListener { finish() }
        binding.tvAboutVersion.text = getString(R.string.about_version, BuildConfig.VERSION_NAME, BuildConfig.VERSION_CODE)
        binding.tvAboutRepo.paintFlags = binding.tvAboutRepo.paintFlags or Paint.UNDERLINE_TEXT_FLAG
        binding.tvAboutRepo.setOnClickListener {
            openOrCopyRepoUrl()
        }

        binding.btnViewRestrictedList.text = getString(R.string.view_exclusions, RestrictedPackages.ALL.size)
        binding.btnViewRestrictedList.setOnClickListener {
            showTextDialog(
                this,
                getString(R.string.exclusions_title, RestrictedPackages.ALL.size),
                RestrictedPackagesFormatter.formatReadableList { getString(it) }
            )
        }

        binding.btnViewDisclaimer.setOnClickListener {
            showAssetDocDialog(this, getString(R.string.disclaimer), "legal/DISCLAIMER.md")
        }
        binding.btnViewTerms.setOnClickListener {
            showAssetDocDialog(this, getString(R.string.terms), "legal/TERMS_OF_USE.md")
        }
        binding.btnViewPrivacy.setOnClickListener {
            showAssetDocDialog(this, getString(R.string.privacy), "legal/PRIVACY.md")
        }
        binding.btnViewNotices.setOnClickListener {
            showAssetDocDialog(this, getString(R.string.notices), "legal/THIRD_PARTY_NOTICES.md")
        }
        binding.btnViewLicense.setOnClickListener {
            showAssetDocDialog(this, getString(R.string.license), "legal/LICENSE.txt")
        }
    }

    private fun openOrCopyRepoUrl() {
        try {
            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(REPO_URL))
            startActivity(intent)
        } catch (_: Throwable) {
            val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            cm.setPrimaryClip(ClipData.newPlainText("repo_url", REPO_URL))
            Snackbar.make(binding.root, getString(R.string.repo_copied, REPO_URL), Snackbar.LENGTH_SHORT).show()
        }
    }

    companion object {
        private const val REPO_URL = "https://github.com/luo-5/MistCompass"

        fun showAssetDocDialog(context: Context, title: String, assetPath: String) {
            val content = try {
                context.assets.open(assetPath).bufferedReader(Charsets.UTF_8).use { it.readText() }
            } catch (_: Throwable) {
                context.getString(R.string.doc_failed, assetPath)
            }
            showTextDialog(context, title, content)
        }

        fun showTextDialog(context: Context, title: String, content: String) {
            val formatted = formatLightMarkdown(content)
            val density = context.resources.displayMetrics.density
            val padH = (20 * density).toInt()
            val padV = (14 * density).toInt()
            val tv = TextView(context).apply {
                text = formatted
                textSize = 14f
                setLineSpacing(0f, 1.35f)
                setTextIsSelectable(true)
                setPadding(padH, padV, padH, padV)
            }
            val scroll = ScrollView(context).apply {
                addView(tv)
            }

            val dialog = MaterialAlertDialogBuilder(context)
                .setTitle(title)
                .setView(scroll)
                .setPositiveButton(R.string.action_close, null)
                .create()
            if (context is LifecycleOwner) {
                val observer = LifecycleEventObserver { _, event ->
                    if (event == Lifecycle.Event.ON_DESTROY && dialog.isShowing) {
                        dialog.dismiss()
                    }
                }
                context.lifecycle.addObserver(observer)
                dialog.setOnDismissListener { context.lifecycle.removeObserver(observer) }
            }
            dialog.show()
        }

        private fun formatLightMarkdown(raw: String): CharSequence {
            val sb = SpannableStringBuilder()
            val lines = raw.replace("\r\n", "\n").split("\n")
            for ((idx, line) in lines.withIndex()) {
                val start = sb.length
                when {
                    line.startsWith("### ") -> {
                        sb.append(line.removePrefix("### "))
                        sb.setSpan(StyleSpan(Typeface.BOLD), start, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                        sb.setSpan(RelativeSizeSpan(1.06f), start, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                    }
                    line.startsWith("## ") -> {
                        sb.append(line.removePrefix("## "))
                        sb.setSpan(StyleSpan(Typeface.BOLD), start, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                        sb.setSpan(RelativeSizeSpan(1.14f), start, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                    }
                    line.startsWith("# ") -> {
                        sb.append(line.removePrefix("# "))
                        sb.setSpan(StyleSpan(Typeface.BOLD), start, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                        sb.setSpan(RelativeSizeSpan(1.22f), start, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                    }
                    else -> {
                        val cleaned = line.replace(Regex("""\*\*(.+?)\*\*""")) { it.groupValues[1] }
                        sb.append(cleaned)
                    }
                }
                if (idx < lines.lastIndex) sb.append('\n')
            }
            return sb
        }
    }
}
