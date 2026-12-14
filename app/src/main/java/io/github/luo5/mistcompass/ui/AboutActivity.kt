// SPDX-License-Identifier: GPL-3.0-only
// Copyright (C) 2026 luo-5
package io.github.luo5.mistcompass.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Paint
import android.net.Uri
import android.os.Bundle
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.app.AppCompatDelegate
import io.github.luo5.mistcompass.BuildConfig
import io.github.luo5.mistcompass.R
import io.github.luo5.mistcompass.config.RestrictedPackages
import io.github.luo5.mistcompass.databinding.ActivityAboutBinding
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.snackbar.Snackbar

class AboutActivity : AppCompatActivity() {

    private lateinit var binding: ActivityAboutBinding

    override fun onCreate(savedInstanceState: Bundle?) {
        AppCompatDelegate.setDefaultNightMode(AppCompatDelegate.MODE_NIGHT_NO)
        super.onCreate(savedInstanceState)
        binding = ActivityAboutBinding.inflate(layoutInflater)
        setContentView(binding.root)

        binding.btnAboutBack.setOnClickListener { finish() }
        binding.tvAboutVersion.text = "版本 v${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})"
        binding.tvAboutRepo.paintFlags = binding.tvAboutRepo.paintFlags or Paint.UNDERLINE_TEXT_FLAG
        binding.tvAboutRepo.setOnClickListener {
            openOrCopyRepoUrl()
        }

        binding.btnViewRestrictedList.text = "查看内置敏感应用排除清单（${RestrictedPackages.ALL.size} 项）"
        binding.btnViewRestrictedList.setOnClickListener {
            showTextDialog(
                this,
                "内置敏感应用排除清单（${RestrictedPackages.ALL.size} 项）",
                RestrictedPackages.formatReadableList()
            )
        }

        binding.btnViewDisclaimer.setOnClickListener {
            showAssetDocDialog(this, "免责声明", "legal/DISCLAIMER.md")
        }
        binding.btnViewTerms.setOnClickListener {
            showAssetDocDialog(this, "用户协议", "legal/TERMS_OF_USE.md")
        }
        binding.btnViewPrivacy.setOnClickListener {
            showAssetDocDialog(this, "隐私政策", "legal/PRIVACY.md")
        }
        binding.btnViewNotices.setOnClickListener {
            showAssetDocDialog(this, "第三方开源与素材声明", "legal/THIRD_PARTY_NOTICES.md")
        }
        binding.btnViewLicense.setOnClickListener {
            showAssetDocDialog(this, "GNU GPL v3.0 许可证", "legal/LICENSE.txt")
        }
    }

    private fun openOrCopyRepoUrl() {
        try {
            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(REPO_URL))
            startActivity(intent)
        } catch (_: Throwable) {
            val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            cm.setPrimaryClip(ClipData.newPlainText("repo_url", REPO_URL))
            Snackbar.make(binding.root, "已复制仓库地址：$REPO_URL", Snackbar.LENGTH_SHORT).show()
        }
    }

    companion object {
        private const val REPO_URL = "https://github.com/luo-5/MistCompass"

        fun showAssetDocDialog(context: Context, title: String, assetPath: String) {
            val content = try {
                context.assets.open(assetPath).bufferedReader(Charsets.UTF_8).use { it.readText() }
            } catch (_: Throwable) {
                "无法加载文档（$assetPath），请前往官方仓库查阅。"
            }
            showTextDialog(context, title, content)
        }

        fun showTextDialog(context: Context, title: String, content: String) {
            val tv = TextView(context).apply {
                text = content
                textSize = 12f
                setTextIsSelectable(true)
                setPadding(48, 32, 48, 32)
            }
            val scroll = ScrollView(context).apply {
                addView(tv)
            }

            MaterialAlertDialogBuilder(context)
                .setTitle(title)
                .setView(scroll)
                .setPositiveButton(R.string.action_close, null)
                .show()
        }
    }
}
