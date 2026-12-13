package com.kosher.btdialer

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.util.AttributeSet
import android.view.View

/** ציור מחווני קליטה וסוללה – אותם נתונים אמיתיים שהטלפון שולח בבלוטות' */
object Gauges {
    val GREEN = Color.parseColor("#2EE59D")
    val ORANGE = Color.parseColor("#FFB020")
    val RED = Color.parseColor("#FF4D5E")
    val DIM = Color.parseColor("#33FFFFFF")
    val OUTLINE = Color.parseColor("#CCFFFFFF")

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)

    /** level: 0..5, ‎-1 = לא ידוע */
    fun drawSignal(c: Canvas, w: Float, h: Float, level: Int) {
        paint.style = Paint.Style.FILL
        val bars = 5
        val gap = w * 0.07f
        val bw = (w - gap * (bars - 1)) / bars
        val on = when { level <= 1 -> RED; level == 2 -> ORANGE; else -> GREEN }
        for (i in 0 until bars) {
            val bh = h * (0.28f + 0.72f * (i + 1) / bars)
            val left = i * (bw + gap)
            paint.color = if (level > i) on else DIM
            c.drawRoundRect(RectF(left, h - bh, left + bw, h), bw * 0.4f, bw * 0.4f, paint)
        }
    }

    fun drawBattery(c: Canvas, w: Float, h: Float, level: Int) {
        val stroke = h * 0.11f
        val capW = w * 0.08f
        val body = RectF(stroke / 2, stroke / 2, w - capW - stroke / 2, h - stroke / 2)
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = stroke
        paint.color = OUTLINE
        c.drawRoundRect(body, h * 0.22f, h * 0.22f, paint)
        paint.style = Paint.Style.FILL
        c.drawRoundRect(RectF(w - capW, h * 0.32f, w, h * 0.68f), capW / 2, capW / 2, paint)
        if (level >= 0) {
            val pad = stroke * 1.5f
            val fullW = body.width() - pad * 2
            val fillW = fullW * level.coerceIn(0, 5) / 5f
            paint.color = when { level <= 1 -> RED; level == 2 -> ORANGE; else -> GREEN }
            c.drawRoundRect(RectF(body.left + pad, body.top + pad, body.left + pad + fillW,
                body.bottom - pad), h * 0.12f, h * 0.12f, paint)
        }
    }

    fun signalBitmap(ctx: Context, level: Int): Bitmap {
        val d = ctx.resources.displayMetrics.density
        val b = Bitmap.createBitmap((36 * d).toInt(), (22 * d).toInt(), Bitmap.Config.ARGB_8888)
        drawSignal(Canvas(b), b.width.toFloat(), b.height.toFloat(), level)
        return b
    }

    fun batteryBitmap(ctx: Context, level: Int): Bitmap {
        val d = ctx.resources.displayMetrics.density
        val b = Bitmap.createBitmap((34 * d).toInt(), (17 * d).toInt(), Bitmap.Config.ARGB_8888)
        drawBattery(Canvas(b), b.width.toFloat(), b.height.toFloat(), level)
        return b
    }

    fun batteryText(level: Int) = if (level < 0) "" else "${level * 20}%"
}

class SignalView @JvmOverloads constructor(ctx: Context, attrs: AttributeSet? = null) : View(ctx, attrs) {
    var level = -1
        set(v) { field = v; invalidate() }
    override fun onDraw(canvas: Canvas) {
        Gauges.drawSignal(canvas, width.toFloat(), height.toFloat(), level)
    }
}

class BatteryView @JvmOverloads constructor(ctx: Context, attrs: AttributeSet? = null) : View(ctx, attrs) {
    var level = -1
        set(v) { field = v; invalidate() }
    override fun onDraw(canvas: Canvas) {
        Gauges.drawBattery(canvas, width.toFloat(), height.toFloat(), level)
    }
}
