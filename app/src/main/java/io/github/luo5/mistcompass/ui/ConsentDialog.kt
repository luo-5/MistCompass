// SPDX-License-Identifier: GPL-3.0-only
// Copyright (C) 2026 luo-5
package io.github.luo5.mistcompass.ui

import io.github.luo5.mistcompass.R
import android.app.Activity
import android.content.Context
import android.os.CountDownTimer
import android.text.Editable
import android.text.TextWatcher
import android.view.KeyEvent
import android.view.LayoutInflater
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.LifecycleOwner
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
        val requiredPhrase = activity.getString(R.string.consent_phrase)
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
            val matched = input == requiredPhrase
            binding.btnConsentConfirm.isEnabled = countdownFinished && matched
            if (countdownFinished && input.isNotEmpty() && !matched) {
                binding.tvConsentHint.text = activity.getString(R.string.consent_wrong)
            } else if (countdownFinished) {
                binding.tvConsentHint.text = activity.getString(R.string.consent_age)
            }
        }

        binding.btnReadFullDisclaimer.setOnClickListener {
            AboutActivity.showAssetDocDialog(activity, activity.getString(R.string.full_disclaimer), "legal/DISCLAIMER.md")
        }
        binding.btnReadFullTerms.setOnClickListener {
            AboutActivity.showAssetDocDialog(activity, activity.getString(R.string.full_terms), "legal/TERMS_OF_USE.md")
        }
        binding.btnReadFullPrivacy.setOnClickListener {
            AboutActivity.showAssetDocDialog(activity, activity.getString(R.string.full_privacy), "legal/PRIVACY.md")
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
                if (activity.isFinishing || activity.isDestroyed || !dialog.isShowing) {
                    cancel()
                    return
                }
                val sec = ((millisUntilFinished + 999L) / 1000L).coerceAtLeast(1L)
                binding.btnConsentConfirm.text = activity.getString(R.string.consent_wait, sec)
            }

            override fun onFinish() {
                if (activity.isFinishing || activity.isDestroyed || !dialog.isShowing) return
                countdownFinished = true
                binding.etConsentInput.isEnabled = true
                binding.btnConsentConfirm.text = activity.getString(R.string.consent_accept)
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
            if (input == requiredPhrase) {
                timer.cancel()
                markAccepted(activity)
                ShortcutHelper.refresh(activity)
                dialog.dismiss()
            }
        }

        val lifecycleOwner = activity as? LifecycleOwner
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_DESTROY) {
                timer.cancel()
                if (dialog.isShowing) dialog.dismiss()
            }
        }
        lifecycleOwner?.lifecycle?.addObserver(observer)

        dialog.setOnDismissListener {
            timer.cancel()
            lifecycleOwner?.lifecycle?.removeObserver(observer)
        }

        dialog.show()
        timer.start()
    }
}
