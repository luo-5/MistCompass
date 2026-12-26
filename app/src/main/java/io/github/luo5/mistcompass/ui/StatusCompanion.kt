// SPDX-License-Identifier: GPL-3.0-only
// Copyright (C) 2026 luo-5
package io.github.luo5.mistcompass.ui

import android.animation.ObjectAnimator
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.view.View
import android.view.animation.AccelerateDecelerateInterpolator
import android.widget.ImageView
import android.widget.TextView
import io.github.luo5.mistcompass.R
import java.util.Random

/**
 * 原创静态罗盘伴侣组件：
 * 仅在状态切换与点击交互时触发轻量弹性动效，空闲时不占用主线程重绘与电量。
 */
class StatusCompanion(
    @Suppress("unused")
    private val context: Context,
    private val avatarView: ImageView,
    private val bubbleView: TextView,
    @Suppress("unused")
    private val containerView: View
) {

    enum class State {
        IDLE,
        CODING,
        HAPPY,
        SUCCESS
    }

    private val mainHandler = Handler(Looper.getMainLooper())
    private val random = Random()
    private var currentState: State = State.IDLE
    private var revertRunnable: Runnable? = null
    private var pulseAnimator: ObjectAnimator? = null
    private var bubbleSeq: Long = 0L

    private val statusTips = listOf(
        context.getString(R.string.tip_ready),
        context.getString(R.string.tip_local),
        context.getString(R.string.tip_active),
        context.getString(R.string.tip_tap),
        context.getString(R.string.tip_modes)
    )

    init {
        avatarView.clipToOutline = true
        setState(State.IDLE, showBubble = false)

        avatarView.setOnClickListener {
            poke()
        }
        bubbleView.setOnClickListener {
            hideSpeechBubble()
        }
    }

    private fun playGentlePulse() {
        pulseAnimator?.cancel()
        pulseAnimator = ObjectAnimator.ofFloat(avatarView, "translationY", 0f, -6f, 0f).apply {
            duration = 650L
            interpolator = AccelerateDecelerateInterpolator()
            start()
        }
    }

    fun setState(state: State, message: String? = null, showBubble: Boolean = true, autoRevertMs: Long = 3500L) {
        currentState = state
        revertRunnable?.let { mainHandler.removeCallbacks(it) }

        val resId = when (state) {
            State.IDLE -> R.drawable.img_companion_badge
            State.CODING, State.HAPPY, State.SUCCESS -> R.drawable.img_companion_badge_active
        }
        avatarView.setImageResource(resId)
        if (state != State.IDLE) {
            playGentlePulse()
        }

        if (showBubble && !message.isNullOrBlank()) {
            showSpeechBubble(message)
        } else {
            hideSpeechBubble()
        }

        if (state != State.IDLE && autoRevertMs > 0) {
            val task = Runnable {
                setState(State.IDLE, showBubble = false)
            }
            revertRunnable = task
            mainHandler.postDelayed(task, autoRevertMs)
        }
    }

    fun poke() {
        val tip = statusTips[random.nextInt(statusTips.size)]
        avatarView.animate()
            .scaleX(1.12f)
            .scaleY(1.12f)
            .setDuration(140L)
            .withEndAction {
                avatarView.animate().scaleX(1.0f).scaleY(1.0f).setDuration(180L).start()
            }
            .start()

        setState(State.SUCCESS, tip, showBubble = true, autoRevertMs = 3500L)
    }

    fun showSpeechBubble(message: String) {
        if (message.isBlank()) {
            hideSpeechBubble()
            return
        }
        val seq = ++bubbleSeq
        bubbleView.animate().cancel()
        bubbleView.text = message
        bubbleView.visibility = View.VISIBLE
        bubbleView.alpha = 0f
        bubbleView.translationY = 10f
        bubbleView.animate()
            .alpha(1f)
            .translationY(0f)
            .setDuration(240L)
            .setInterpolator(AccelerateDecelerateInterpolator())
            .withEndAction {
                if (seq == bubbleSeq) {
                    bubbleView.alpha = 1f
                    bubbleView.translationY = 0f
                }
            }
            .start()
    }

    fun hideSpeechBubble() {
        val seq = ++bubbleSeq
        bubbleView.animate().cancel()
        if (bubbleView.visibility == View.GONE) return
        bubbleView.animate()
            .alpha(0f)
            .translationY(10f)
            .setDuration(180L)
            .withEndAction {
                if (seq == bubbleSeq) {
                    bubbleView.visibility = View.GONE
                }
            }
            .start()
    }

    fun onDestroy() {
        bubbleSeq++
        avatarView.animate().cancel()
        bubbleView.animate().cancel()
        pulseAnimator?.cancel()
        revertRunnable?.let { mainHandler.removeCallbacks(it) }
    }
}
