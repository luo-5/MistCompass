// SPDX-License-Identifier: GPL-3.0-only
// Copyright (C) 2026 luo-5
package io.github.luo5.mistcompass.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.PointF
import android.graphics.Typeface
import android.util.AttributeSet
import android.util.TypedValue
import android.view.View
import android.view.accessibility.AccessibilityNodeInfo
import io.github.luo5.mistcompass.R
import io.github.luo5.mistcompass.util.NmeaGenerator.Satellite
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlin.math.sin

/** Polar sky plot. North at the top, clockwise azimuth, zenith at the center. */
class SatelliteSkyView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {
    private val dp = resources.displayMetrics.density
    private val ink = context.getColor(R.color.sky_deep)
    private val grid = context.getColor(R.color.sky_border)
    private val surface = context.getColor(R.color.glass_card_bg_solid)
    private val fill = context.getColor(R.color.sky_soft_bg)
    private val accent = context.getColor(R.color.sakura_deep)
    private val directions = listOf(R.string.north, R.string.east, R.string.south, R.string.west)
        .map { context.getString(it) }
    private val pen = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeCap = Paint.Cap.ROUND }
    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        textSize = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 12f, resources.displayMetrics)
            .coerceAtMost(15 * dp)
        typeface = Typeface.DEFAULT_BOLD
        color = ink
    }
    private val labelOffset = -(text.ascent() + text.descent()) / 2
    private val marker = text.textSize * 1.03f
    private val margin = directions.maxOf { text.measureText(it) } + marker + 7 * dp
    private var radius = 0f
    private data class Mark(val point: PointF, val label: PointF, val prn: String, val arc: Float)
    private var marks = emptyList<Mark>()

    var satellites: List<Satellite> = emptyList()
        set(value) {
            if (value == field) return
            field = value.toList()
            placeMarks()
            invalidate()
        }

    init {
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_YES
    }

    override fun onInitializeAccessibilityNodeInfo(info: AccessibilityNodeInfo) {
        super.onInitializeAccessibilityNodeInfo(info)
        info.contentDescription = buildString {
            append(context.getString(R.string.sky_summary, satellites.size))
            for (s in satellites) {
                append('\n')
                append(context.getString(R.string.sky_satellite, s.prn, s.elevation, s.azimuth, s.snr))
            }
        }
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val side = (288 * dp).roundToInt()
        setMeasuredDimension(
            resolveSize(side + paddingLeft + paddingRight, widthMeasureSpec),
            resolveSize(side + paddingTop + paddingBottom, heightMeasureSpec)
        )
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        radius = minOf(w - paddingLeft - paddingRight, h - paddingTop - paddingBottom) / 2f - margin
        placeMarks()
    }

    private fun placeMarks() {
        if (radius <= 0f) return
        val points = satellites.map { s ->
            val azimuth = Math.toRadians(s.azimuth.toDouble())
            val distance = radius * (90 - s.elevation.coerceIn(0, 90)) / 90
            PointF(distance * sin(azimuth).toFloat(), -distance * cos(azimuth).toFloat())
        }
        val placed = mutableListOf<Mark>()
        for ((index, satellite) in satellites.withIndex()) {
            val point = points[index]
            // Only move the PRN badge when crowded. Keep a dot at the projected position.
            fun free(x: Float, y: Float) = hypot(x, y) <= radius + dp &&
                placed.none { hypot(x - it.label.x, y - it.label.y) < 2 * marker + 2 * dp } &&
                points.indices.none { i ->
                    i != index && hypot(x - points[i].x, y - points[i].y) < marker + 3 * dp
                }

            var label = point
            if (!free(point.x, point.y)) {
                search@ for (ring in 2..9) {
                    for (angle in 0 until 360 step 15) {
                        val a = Math.toRadians(angle.toDouble())
                        val x = point.x + ring * marker * cos(a).toFloat()
                        val y = point.y + ring * marker * sin(a).toFloat()
                        if (free(x, y)) {
                            label = PointF(x, y)
                            break@search
                        }
                    }
                }
            }
            placed.add(Mark(point, label, satellite.prn.toString(), satellite.snr.coerceIn(0, 50) * 7.2f))
        }
        marks = placed
    }

    override fun onDraw(canvas: Canvas) {
        if (radius <= 0f) return
        canvas.translate((width + paddingLeft - paddingRight) / 2f, (height + paddingTop - paddingBottom) / 2f)
        pen.style = Paint.Style.FILL
        pen.color = surface
        canvas.drawCircle(0f, 0f, radius, pen)
        pen.style = Paint.Style.STROKE
        pen.strokeWidth = dp
        pen.color = grid
        for (i in 1..3) canvas.drawCircle(0f, 0f, radius * i / 3f, pen)
        canvas.save()
        repeat(36) { index ->
            pen.color = if (index == 0) accent else grid
            pen.strokeWidth = if (index == 0) 3 * dp else dp
            canvas.drawLine(0f, -radius, 0f, -radius + 5 * dp, pen)
            if (index % 3 == 0) {
                pen.color = grid
                pen.strokeWidth = dp
                canvas.drawLine(0f, -radius + 5 * dp, 0f, 0f, pen)
            }
            canvas.rotate(10f)
        }
        canvas.restore()
        val offset = radius + marker + (margin - marker) / 2f
        canvas.drawText(directions[0], 0f, labelOffset - offset, text)
        canvas.drawText(directions[1], offset, labelOffset, text)
        canvas.drawText(directions[2], 0f, labelOffset + offset, text)
        canvas.drawText(directions[3], -offset, labelOffset, text)
        pen.color = ink
        pen.style = Paint.Style.FILL
        for (i in marks.indices) {
            val (point, label) = marks[i]
            if (point === label) continue
            canvas.drawLine(point.x, point.y, label.x, label.y, pen)
            canvas.drawCircle(point.x, point.y, 2.5f * dp, pen)
        }
        for (i in marks.indices) {
            val (_, label, prn, arc) = marks[i]
            val x = label.x
            val y = label.y
            pen.style = Paint.Style.FILL
            pen.color = fill
            canvas.drawCircle(x, y, marker, pen)
            pen.style = Paint.Style.STROKE
            pen.strokeWidth = 2 * dp
            pen.color = ink
            canvas.drawArc(x - marker, y - marker, x + marker, y + marker, -90f, arc, false, pen)
            canvas.drawText(prn, x, y + labelOffset, text)
        }
    }
}
