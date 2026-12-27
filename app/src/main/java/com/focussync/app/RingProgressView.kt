package com.focussync.app

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.util.AttributeSet
import android.view.View
import kotlin.math.min

class RingProgressView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {

    private var progress = 0f // 0f..1f
    private val oval = RectF()

    private val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dp(4.5f)
        color = Color.parseColor("#66FFFFFF")
    }

    private val progressPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dp(4.5f)
        strokeCap = Paint.StrokeCap.ROUND
        color = Color.parseColor("#EF7C6D")
    }

    fun setProgress(value: Float) {
        progress = value.coerceIn(0f, 1f)
        invalidate()
    }

    fun setAccentColor(colorInt: Int) {
        progressPaint.color = colorInt
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val pad = progressPaint.strokeWidth / 2f + dp(2f)
        val size = min(width, height) - pad * 2f
        if (size <= 0f) return
        val left = (width - size) / 2f
        val top = (height - size) / 2f
        oval.set(left, top, left + size, top + size)
        canvas.drawOval(oval, trackPaint)
        canvas.drawArc(oval, -90f, progress * 360f, false, progressPaint)
    }

    private fun dp(v: Float): Float = v * resources.displayMetrics.density
}