// SPDX-License-Identifier: GPL-3.0-only
// Copyright (C) 2026 luo-5
package io.github.luo5.mistcompass.ui

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import io.github.luo5.mistcompass.R
import io.github.luo5.mistcompass.util.JoystickKinematics.Gear
import kotlin.math.hypot
import kotlin.math.roundToInt

/** Screen-space vector. Only the service moves the window or writes simulation state. */
class JoystickView(context: Context) : LinearLayout(context) {
    var onDrag: (Int, Int) -> Unit = { _, _ -> }
    var onClose: () -> Unit = {}
    var onCollapse: (Boolean) -> Unit = {}
    var onMotion: (Boolean) -> Unit = {}

    private var paused = false
    private var locked = false
    private var stickX = 0.0
    private var stickY = 0.0
    val dx get() = if (paused) 0.0 else stickX
    val dy get() = if (paused) 0.0 else stickY
    var gear = Gear.WALK
        private set

    private val density = resources.displayMetrics.density
    private fun dp(value: Int) = (value * density).roundToInt()
    private var ink = context.getColor(R.color.sky_deep)
    private var paper = context.getColor(R.color.glass_card_bg_solid)
    private var tint = context.getColor(R.color.sky_soft_bg)
    private var accent = context.getColor(R.color.sakura_primary)
    private var borderColor = context.getColor(R.color.sky_border_strong)
    private var onPrimaryColor = context.getColor(R.color.text_on_primary)
    private var glowColor = context.getColor(R.color.sky_glow)
    private val touch = dp(48)
    private val sizes = intArrayOf(dp(112), dp(136), dp(160))
    private var sizeIndex = 1
    private val tools = mutableListOf<Tool>()

    fun applyTheme(themed: Context) {
        ink = themed.getColor(R.color.sky_deep)
        paper = themed.getColor(R.color.glass_card_bg_solid)
        tint = themed.getColor(R.color.sky_soft_bg)
        accent = themed.getColor(R.color.sakura_primary)
        borderColor = themed.getColor(R.color.sky_border_strong)
        onPrimaryColor = themed.getColor(R.color.text_on_primary)
        glowColor = themed.getColor(R.color.sky_glow)
        panel.background = rounded(paper, 18).apply { setStroke(dp(1), borderColor) }
        ball.background = rounded(paper, 28)
        ball.refreshTheme()
        tools.forEach { it.refreshTheme() }
        refresh()
    }

    private val needle = Path().apply {
        moveTo(-6f, 0f)
        lineTo(0f, -17f)
        lineTo(6f, 0f)
        close()
    }

    private val pad = Pad()
    private val panel = LinearLayout(context).apply {
        orientation = VERTICAL
        setPadding(dp(8), dp(8), dp(8), dp(8))
        background = rounded(paper, 18).apply { setStroke(dp(1), context.getColor(R.color.sky_border_strong)) }
    }
    private val ball = Tool(Icon.COMPASS)
    private val lockButton = control(R.string.joy_lock) {
        locked = !locked
        if (!locked) resetStick()
        refresh()
    }
    private val pauseButton = control(R.string.route_pause) { changePause(!paused) }
    private val speeds = mapOf(
        Gear.WALK to R.string.speed_walk,
        Gear.JOG to R.string.speed_run,
        Gear.BIKE to R.string.speed_cycle,
        Gear.DRIVE to R.string.speed_drive
    ).mapValues { (mode, label) ->
        control(label) {
            gear = mode
            refresh()
        }
    }

    init {
        orientation = VERTICAL
        addView(panel, dp(256), LayoutParams.WRAP_CONTENT)
        addView(ball, dp(56), dp(56))
        ball.visibility = GONE
        ball.background = rounded(paper, 28)
        ball.setOnClickListener { collapse(false) }

        val header = LinearLayout(context)
        for (icon in listOf(Icon.DRAG, Icon.SIZE, Icon.OPACITY, Icon.FOLD, Icon.CLOSE)) {
            val tool = Tool(icon)
            when (icon) {
                Icon.SIZE -> tool.setOnClickListener {
                    sizeIndex = (sizeIndex + 1) % sizes.size
                    pad.layoutParams = pad.layoutParams.apply { height = sizes[sizeIndex] }
                }
                Icon.OPACITY -> tool.setOnClickListener {
                    panel.alpha = when {
                        panel.alpha > .9f -> .82f
                        panel.alpha > .7f -> .65f
                        else -> 1f
                    }
                }
                Icon.FOLD -> tool.setOnClickListener { collapse(true) }
                Icon.CLOSE -> tool.setOnClickListener {
                    changePause(true)
                    onClose()
                }
                else -> Unit
            }
            header.addView(tool, LayoutParams(0, touch, 1f))
            tools.add(tool)
        }
        panel.addView(header)
        val body = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL }
        body.addView(pad, LayoutParams(0, sizes[sizeIndex], 1f))
        val actions = LinearLayout(context).apply {
            orientation = VERTICAL
            addView(lockButton, LayoutParams.MATCH_PARENT, touch)
            addView(pauseButton, LayoutParams(LayoutParams.MATCH_PARENT, touch).apply { topMargin = dp(4) })
        }
        body.addView(actions, dp(80), LayoutParams.WRAP_CONTENT)
        panel.addView(body)
        val modes = LinearLayout(context)
        speeds.values.forEach { modes.addView(it, LayoutParams(0, touch, 1f)) }
        panel.addView(modes)
        refresh()
    }

    private fun collapse(fold: Boolean) {
        if (fold) changePause(true)
        panel.visibility = if (fold) GONE else VISIBLE
        ball.visibility = if (fold) VISIBLE else GONE
        onCollapse(fold)
    }

    private fun changePause(value: Boolean) {
        paused = value
        if (!locked) resetStick() else onMotion(dx != 0.0 || dy != 0.0)
        refresh()
    }

    private fun resetStick() {
        stickX = 0.0
        stickY = 0.0
        onMotion(false)
        pad.invalidate()
    }

    private fun rounded(color: Int, radius: Int) = GradientDrawable().apply {
        cornerRadius = dp(radius).toFloat()
        setColor(color)
    }

    private fun control(label: Int, action: () -> Unit) = Button(context).apply {
        isAllCaps = false
        textSize = 13f
        setPadding(0, 0, 0, 0)
        setText(label)
        setOnClickListener { action() }
    }

    private fun refresh() {
        fun Button.highlight(active: Boolean) {
            isSelected = active
            setTextColor(if (active) onPrimaryColor else ink)
            background = RippleDrawable(
                ColorStateList.valueOf(glowColor),
                rounded(if (active) ink else tint, 14), null
            )
        }
        lockButton.setText(if (locked) R.string.joy_unlock else R.string.joy_lock)
        lockButton.highlight(locked)
        pauseButton.setText(if (paused) R.string.route_resume else R.string.route_pause)
        pauseButton.highlight(paused)
        speeds.forEach { (mode, button) -> button.highlight(mode == gear) }
        pad.isEnabled = !paused
        pad.alpha = if (paused) .55f else 1f
        pad.invalidate()
    }

    private inner class Pad : View(this@JoystickView.context) {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        private var pointer = MotionEvent.INVALID_POINTER_ID
        private val range get() = minOf(width, height) / 2f - dp(22)

        init {
            contentDescription = context.getString(R.string.joy_pad)
        }

        override fun onTouchEvent(event: MotionEvent): Boolean {
            if (!isEnabled || range <= 0) return false
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> pointer = event.getPointerId(0)
                MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP -> {
                    if (event.getPointerId(event.actionIndex) == pointer) {
                        pointer = MotionEvent.INVALID_POINTER_ID
                        if (!locked) resetStick()
                        performClick()
                    }
                    return true
                }
                MotionEvent.ACTION_CANCEL -> {
                    pointer = MotionEvent.INVALID_POINTER_ID
                    resetStick()
                    return true
                }
            }
            val index = event.findPointerIndex(pointer)
            if (index < 0) return true
            val x = (event.getX(index) - width / 2f).toDouble()
            val y = (event.getY(index) - height / 2f).toDouble()
            val distance = hypot(x, y)
            if (!distance.isFinite() || distance < dp(4)) {
                resetStick()
            } else {
                val scale = maxOf(range.toDouble(), distance)
                stickX = x / scale
                stickY = y / scale
                onMotion(true)
                invalidate()
            }
            return true
        }

        override fun performClick() = super.performClick()

        override fun onDraw(canvas: Canvas) {
            if (width <= 0 || height <= 0 || range <= 0f) return
            canvas.translate(width / 2f, height / 2f)
            val radius = range + dp(17)
            paint.color = tint
            canvas.drawCircle(0f, 0f, radius, paint)
            paint.strokeCap = Paint.Cap.ROUND
            repeat(24) { mark ->
                paint.color = if (mark == 0) accent else ink
                paint.strokeWidth = if (mark % 6 == 0) 3 * density else density
                canvas.drawLine(0f, -radius, 0f, -radius + dp(if (mark % 6 == 0) 7 else 3), paint)
                canvas.rotate(15f)
            }
            val x = (range * stickX).toFloat()
            val y = (range * stickY).toFloat()
            paint.color = ink
            paint.strokeWidth = dp(4).toFloat()
            canvas.drawLine(0f, 0f, x, y, paint)
            canvas.drawCircle(x, y, dp(16).toFloat(), paint)
            if (locked) {
                paint.color = paper
                canvas.drawCircle(x, y, dp(7).toFloat(), paint)
                paint.color = accent
                canvas.drawCircle(x, y, dp(4).toFloat(), paint)
            } else {
                paint.color = paper
                canvas.drawCircle(x, y, dp(5).toFloat(), paint)
            }
        }
    }

    private enum class Icon(val description: Int) {
        DRAG(R.string.joy_drag), SIZE(R.string.joy_size), OPACITY(R.string.joy_opacity),
        FOLD(R.string.joy_fold), CLOSE(R.string.action_close), COMPASS(R.string.joy_expand)
    }

    private inner class Tool(private val icon: Icon) : View(this@JoystickView.context) {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = ink
            strokeWidth = 2f
            strokeCap = Paint.Cap.ROUND
        }
        private var activePointerId = MotionEvent.INVALID_POINTER_ID
        private var lastX = 0
        private var lastY = 0
        private var dragged = false

        init {
            contentDescription = context.getString(icon.description)
            isFocusable = true
            refreshTheme()
        }

        fun refreshTheme() {
            paint.color = ink
            if (icon != Icon.COMPASS) {
                background = RippleDrawable(ColorStateList.valueOf(tint), null, rounded(paper, 24))
            }
            invalidate()
        }

        override fun onTouchEvent(event: MotionEvent): Boolean {
            if (icon != Icon.DRAG) return super.onTouchEvent(event)
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    activePointerId = event.getPointerId(0)
                    dragged = false
                    lastX = event.rawX.roundToInt()
                    lastY = event.rawY.roundToInt()
                }
                MotionEvent.ACTION_POINTER_DOWN -> {
                    // Cancel drag delta jump when a second finger touches down.
                    activePointerId = MotionEvent.INVALID_POINTER_ID
                }
                MotionEvent.ACTION_MOVE -> {
                    val idx = event.findPointerIndex(activePointerId)
                    if (event.pointerCount == 1 && idx == 0) {
                        val x = event.rawX.roundToInt()
                        val y = event.rawY.roundToInt()
                        if (x != lastX || y != lastY) {
                            dragged = true
                            onDrag(x - lastX, y - lastY)
                            lastX = x
                            lastY = y
                        }
                    }
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    val wasClick = event.actionMasked == MotionEvent.ACTION_UP && !dragged
                    activePointerId = MotionEvent.INVALID_POINTER_ID
                    if (wasClick) performClick()
                }
                MotionEvent.ACTION_POINTER_UP -> {
                    if (event.getPointerId(event.actionIndex) == activePointerId) {
                        activePointerId = MotionEvent.INVALID_POINTER_ID
                    }
                }
            }
            return true
        }

        override fun performClick(): Boolean {
            if (icon != Icon.DRAG) return super.performClick()
            super.performClick()
            return requestFocus()
        }

        override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
            if (icon != Icon.DRAG) return super.onKeyDown(keyCode, event)
            val step = dp(16)
            when (keyCode) {
                KeyEvent.KEYCODE_DPAD_LEFT -> onDrag(-step, 0)
                KeyEvent.KEYCODE_DPAD_RIGHT -> onDrag(step, 0)
                KeyEvent.KEYCODE_DPAD_UP -> onDrag(0, -step)
                KeyEvent.KEYCODE_DPAD_DOWN -> onDrag(0, step)
                else -> return super.onKeyDown(keyCode, event)
            }
            return true
        }

        override fun onDraw(canvas: Canvas) {
            canvas.translate(width / 2f, height / 2f)
            canvas.scale(density, density)
            paint.color = ink
            paint.style = Paint.Style.STROKE
            when (icon) {
                Icon.DRAG -> {
                    paint.style = Paint.Style.FILL
                    for (i in -1..1) for (j in -1..1) canvas.drawCircle(i * 7f, j * 7f, 1.7f, paint)
                }
                Icon.SIZE -> {
                    repeat(4) {
                        canvas.drawLine(-9f, -4f, -9f, -9f, paint)
                        canvas.drawLine(-9f, -9f, -4f, -9f, paint)
                        canvas.rotate(90f)
                    }
                }
                Icon.OPACITY -> {
                    canvas.drawCircle(0f, 0f, 9f, paint)
                    paint.style = Paint.Style.FILL
                    canvas.drawArc(-9f, -9f, 9f, 9f, 90f, 180f, true, paint)
                }
                Icon.FOLD -> canvas.drawLine(-8f, 0f, 8f, 0f, paint)
                Icon.CLOSE -> {
                    canvas.drawLine(-7f, -7f, 7f, 7f, paint)
                    canvas.drawLine(-7f, 7f, 7f, -7f, paint)
                }
                Icon.COMPASS -> {
                    canvas.drawCircle(0f, 0f, 22f, paint)
                    canvas.rotate(26f)
                    paint.style = Paint.Style.FILL
                    canvas.drawPath(needle, paint)
                    canvas.rotate(180f)
                    paint.color = accent
                    canvas.drawPath(needle, paint)
                    paint.color = paper
                    canvas.drawCircle(0f, 0f, 3f, paint)
                }
            }
        }
    }
}
