package fi.numeron.vuorovahti

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.widget.LinearLayout
import kotlin.math.ceil

internal class PeriodAccentGroup(
    context: Context,
    accentRgb: Int,
    alphaInt: Int
) : LinearLayout(context) {
    private val strokeWidthPx = UiStyleHelper.dpF(context, 1.5f)
    private val cornerRadiusPx = UiStyleHelper.dpF(context, 8f)
    private val verticalFadeTailPx = UiStyleHelper.dpF(context, 58f)
    private val solidColor = Color.argb(
        alphaInt.coerceIn(0, 255),
        Color.red(accentRgb),
        Color.green(accentRgb),
        Color.blue(accentRgb)
    )
    private val transparentColor = Color.argb(
        0,
        Color.red(accentRgb),
        Color.green(accentRgb),
        Color.blue(accentRgb)
    )

    private val borderPath = Path()
    private val arcRect = RectF()
    private var splitX = 0f

    private val verticalPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = strokeWidthPx
        strokeCap = Paint.Cap.BUTT
        strokeJoin = Paint.Join.ROUND
    }
    private val horizontalPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = strokeWidthPx
        strokeCap = Paint.Cap.BUTT
        strokeJoin = Paint.Join.ROUND
    }

    init {
        orientation = VERTICAL
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (w <= 0 || h <= 0) return

        val half = strokeWidthPx / 2f
        val r = cornerRadiusPx.coerceAtMost(minOf(w, h) / 2f - half).coerceAtLeast(1f)
        val cornerEndX = half + r
        val cornerEndY = half + r
        splitX = ceil(cornerEndX.toDouble()).toFloat().coerceAtMost(w.toFloat())
        val topEndX = (w * 0.88f).coerceAtLeast(splitX + 1f)
        val bottomEndY = (h - half).coerceAtLeast(cornerEndY + 1f)

        borderPath.reset()
        borderPath.moveTo(half, bottomEndY)
        borderPath.lineTo(half, cornerEndY)
        arcRect.set(half, half, half + 2f * r, half + 2f * r)
        borderPath.arcTo(arcRect, 180f, 90f, false)
        borderPath.lineTo(topEndX, half)

        val armH = (bottomEndY - cornerEndY).coerceAtLeast(1f)
        val fadeTail = minOf(armH * 0.52f, verticalFadeTailPx)
        val vFadeStart = ((armH - fadeTail) / armH).coerceIn(0.35f, 0.78f)
        verticalPaint.shader = LinearGradient(
            0f, cornerEndY,
            0f, bottomEndY,
            intArrayOf(solidColor, solidColor, transparentColor),
            floatArrayOf(0f, vFadeStart, 1f),
            Shader.TileMode.CLAMP
        )

        horizontalPaint.shader = LinearGradient(
            splitX, 0f,
            topEndX, 0f,
            intArrayOf(solidColor, solidColor, transparentColor),
            floatArrayOf(0f, 0.34f, 1f),
            Shader.TileMode.CLAMP
        )
    }

    override fun dispatchDraw(canvas: Canvas) {
        super.dispatchDraw(canvas)
        if (width <= 0 || height <= 0) return

        val saveLeft = canvas.save()
        canvas.clipRect(0f, 0f, splitX, height.toFloat())
        canvas.drawPath(borderPath, verticalPaint)
        canvas.restoreToCount(saveLeft)

        if (splitX < width.toFloat()) {
            val saveTop = canvas.save()
            canvas.clipRect(splitX, 0f, width.toFloat(), height.toFloat())
            canvas.drawPath(borderPath, horizontalPaint)
            canvas.restoreToCount(saveTop)
        }
    }
}
