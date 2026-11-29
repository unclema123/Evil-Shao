package com.unclema123.evilshao

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.util.AttributeSet
import android.view.View
import android.view.animation.LinearInterpolator
import kotlin.math.max
import kotlin.math.sin

/**
 * 「她在想」的悬浮气泡。
 *
 * 原来等回复时是在下面的气泡里显示「……」，看着像卡住了。现在换成右上角一朵
 * 暖色云：一行圆弧字体的小字 + 三个上下跳的点，还会整体轻轻浮动。
 * 纯 Canvas 画，没有依赖，也不加载图片。
 */
class ThinkingView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {

    private val dp = resources.displayMetrics.density
    private fun d(v: Float) = v * dp

    private val bubblePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#FFF7E6")
    }
    private val shadePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#1CB9784E")
    }
    private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = d(2.2f)
        color = Color.parseColor("#F0C7A2")
    }
    private val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#EE9B72")
    }
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#A9663C")
        textSize = d(15.5f)
        // 圆体优先，机器上没有就退回系统默认
        typeface = Typeface.create("sans-serif-rounded", Typeface.BOLD)
            ?: Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
        textAlign = Paint.Align.CENTER
        isSubpixelText = true
    }

    private val body = RectF()
    private var running = false
    private var bornAt = 0L

    private val ticker = ValueAnimator.ofFloat(0f, 1f).apply {
        duration = 1000L
        repeatCount = ValueAnimator.INFINITE
        interpolator = LinearInterpolator()
        addUpdateListener { invalidate() }
    }

    var label: String = "让我想想…"
        set(value) {
            field = value
            invalidate()
        }

    fun show(text: String? = null) {
        if (text != null) label = text
        if (visibility != VISIBLE) {
            visibility = VISIBLE
            bornAt = System.currentTimeMillis()
        }
        animate().cancel()
        alpha = 0f
        scaleX = 0.82f
        scaleY = 0.82f
        animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(190L).start()
        android.util.Log.d("EvilShao", "think show: " + label + " @" + width + "x" + height + " vis=" + visibility)
        running = true
        if (!ticker.isStarted) ticker.start() else ticker.resume()
        invalidate()
    }

    fun hide() {
        if (visibility != VISIBLE) return
        animate().cancel()
        animate().alpha(0f).scaleX(0.9f).scaleY(0.9f).setDuration(150L)
            .withEndAction { visibility = GONE }
            .start()
        android.util.Log.d("EvilShao", "think hide")
        running = false
        ticker.pause()
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        running = false
        ticker.cancel()
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        // 整体轻微上下浮
        val bob = sin((System.currentTimeMillis() - bornAt) / 1900.0 * 2 * Math.PI).toFloat() * d(2.4f)
        val tailH = d(24f)
        val r = d(22f)
        body.set(d(7f), d(5f) + bob, w - d(7f), h - tailH + bob)

        // 投影
        val sh = RectF(body)
        sh.offset(d(1.4f), d(3.2f))
        canvas.drawRoundRect(sh, r, r, shadePaint)

        // 云朵尾巴：三个由大到小的圆，朝左下
        val cx = body.left + d(34f)
        val cy = body.bottom - d(2f)
        canvas.drawCircle(cx, cy + d(5f), d(8.5f), bubblePaint)
        canvas.drawCircle(cx - d(9f), cy + d(14f), d(5.6f), bubblePaint)
        canvas.drawCircle(cx - d(15f), cy + d(20f), d(3.2f), bubblePaint)

        canvas.drawRoundRect(body, r, r, bubblePaint)
        canvas.drawRoundRect(body, r, r, borderPaint)

        // 一行小字
        val baseline = body.top + d(37f)
        canvas.drawText(label, w / 2f, baseline, textPaint)

        // 三个点，错相跳动
        val phase = ((System.currentTimeMillis() - bornAt) % 1200L) / 1200f
        for (i in 0..2) {
            val a = sin((phase + i * 0.17f) * 2 * Math.PI).toFloat()
            val yy = body.top + d(64f) - max(0f, a) * d(6f)
            val xx = w / 2f + (i - 1) * d(17f)
            dotPaint.alpha = (150 + 105 * ((a + 1f) / 2f)).toInt().coerceIn(0, 255)
            canvas.drawCircle(xx, yy, d(4.6f), dotPaint)
        }

        if (running) postInvalidateOnAnimation()
    }
}