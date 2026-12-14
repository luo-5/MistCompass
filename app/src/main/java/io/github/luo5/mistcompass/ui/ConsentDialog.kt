// SPDX-License-Identifier: GPL-3.0-only
// Copyright (C) 2026 luo-5
package io.github.luo5.mistcompass.ui

import android.app.Activity
import android.content.Context
import android.os.CountDownTimer
import android.text.Editable
import android.text.TextWatcher
import android.view.KeyEvent
import android.view.LayoutInflater
import io.github.luo5.mistcompass.databinding.DialogConsentBinding
import com.google.android.material.dialog.MaterialAlertDialogBuilder

/**
 * 首次启动免责声明与用户协议确认弹窗：
 * - 不可取消；
 * - 强制阅读 3 秒后解锁输入框；
 * - 须准确输入“我同意”方可确认进入；
 * - 确认一次后永久生效，不再重复弹出。
 */
object ConsentDialog {

    private const val PREFS_NAME = "mistcompass_consent_prefs"
    private const val KEY_ACCEPTED = "consent_accepted"
    private const val KEY_ACCEPTED_AT = "consent_accepted_at"
    private const val REQUIRED_PHRASE = "我同意"
    private const val COUNTDOWN_MS = 3000L

    fun isAccepted(context: Context): Boolean {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return prefs.getBoolean(KEY_ACCEPTED, false)
    }

    private fun markAccepted(context: Context) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_ACCEPTED, true)
            .putLong(KEY_ACCEPTED_AT, System.currentTimeMillis())
            .apply()
    }

    fun showIfNeeded(activity: Activity) {
        if (isAccepted(activity) || activity.isFinishing || activity.isDestroyed) return

        val binding = DialogConsentBinding.inflate(LayoutInflater.from(activity))
        var countdownFinished = false

        val dialog = MaterialAlertDialogBuilder(activity)
            .setView(binding.root)
            .setCancelable(false)
            .create()

        dialog.setCanceledOnTouchOutside(false)
        dialog.setOnKeyListener { _, keyCode, _ ->
            keyCode == KeyEvent.KEYCODE_BACK
        }

        fun updateConfirmButtonState() {
            val input = binding.etConsentInput.text?.toString()?.trim().orEmpty()
            val matched = input == REQUIRED_PHRASE
            binding.btnConsentConfirm.isEnabled = countdownFinished && matched
            if (countdownFinished && input.isNotEmpty() && !matched) {
                binding.tvConsentHint.text = "请准确输入“我同意”三个字"
            } else if (countdownFinished) {
                binding.tvConsentHint.text = "本人已年满 18 周岁，已阅读并同意以上全部条款（违法后果自负）"
            }
        }

        binding.btnReadFullDisclaimer.setOnClickListener {
            AboutActivity.showAssetDocDialog(activity, "免责声明全文", "legal/DISCLAIMER.md")
        }
        binding.btnReadFullTerms.setOnClickListener {
            AboutActivity.showAssetDocDialog(activity, "用户协议全文", "legal/TERMS_OF_USE.md")
        }
        binding.btnReadFullPrivacy.setOnClickListener {
            AboutActivity.showAssetDocDialog(activity, "隐私政策全文", "legal/PRIVACY.md")
        }

        binding.etConsentInput.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: Editable?) {
                updateConfirmButtonState()
            }
        })

        val timer = object : CountDownTimer(COUNTDOWN_MS, 1000L) {
            override fun onTick(millisUntilFinished: Long) {
                val sec = ((millisUntilFinished + 999L) / 1000L).coerceAtLeast(1L)
                binding.btnConsentConfirm.text = "请阅读（${sec}）"
            }

            override fun onFinish() {
                countdownFinished = true
                binding.etConsentInput.isEnabled = true
                binding.btnConsentConfirm.text = "确认并继续"
                updateConfirmButtonState()
            }
        }

        binding.btnConsentExit.setOnClickListener {
            timer.cancel()
            dialog.dismiss()
            activity.finishAffinity()
        }

        binding.btnConsentConfirm.setOnClickListener {
            if (!countdownFinished) return@setOnClickListener
            val input = binding.etConsentInput.text?.toString()?.trim().orEmpty()
            if (input == REQUIRED_PHRASE) {
                timer.cancel()
                markAccepted(activity)
                dialog.dismiss()
            }
        }

        dialog.setOnDismissListener {
            timer.cancel()
        }

        dialog.show()
        timer.start()
    }
}
