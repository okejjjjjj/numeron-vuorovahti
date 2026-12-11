package fi.numeron.vuorovahti

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PathMeasure
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.view.Gravity
import android.view.View
import android.view.animation.DecelerateInterpolator
import android.view.animation.LinearInterpolator
import android.view.animation.OvershootInterpolator
import android.widget.LinearLayout
import androidx.core.graphics.ColorUtils

internal class GlowCardView(context: Context) : LinearLayout(context) {
    private val isLightTheme = UiStyleHelper.isLight(context)
    private val radiusPx = UiStyleHelper.dpF(context, 24f)
    private val topBarHeightPx = UiStyleHelper.dpF(context, 4f)
    private val borderStrokePx = UiStyleHelper.dpF(context, 1.25f)

    private var accentColor: Int = UiStyleHelper.parseColorCached(UiStyleHelper.accentHex(context))
    private var colorAnimator: ValueAnimator? = null

    private val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val topBarPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val rimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = borderStrokePx
    }
    private val borderRect = RectF()
    private var shadersDirty = true

    init {
        orientation = VERTICAL
        gravity = Gravity.CENTER_HORIZONTAL
        setWillNotDraw(false)
    }

    fun setAccentColorImmediate(color: Int) {
        colorAnimator?.cancel()
        colorAnimator = null
        if (accentColor != color) {
            accentColor = color
            shadersDirty = true
            invalidate()
        }
    }

    fun animateAccentColor(targetColor: Int, durationMs: Long = 320L) {
        colorAnimator?.cancel()
        if (accentColor == targetColor) {
            shadersDirty = true
            invalidate()
            return
        }
        val startColor = accentColor
        colorAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = durationMs
            interpolator = DecelerateInterpolator()
            addUpdateListener { va ->
                accentColor = ColorUtils.blendARGB(startColor, targetColor, va.animatedFraction)
                shadersDirty = true
                invalidate()
            }
            start()
        }
    }

    fun cancelAnimations() {
        colorAnimator?.cancel()
        colorAnimator = null
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        shadersDirty = true
    }

    private fun rebuildShadersIfNeeded(w: Float, h: Float) {
        if (!shadersDirty || w <= 0f || h <= 0f) return
        shadersDirty = false

        val glowCenterAlpha = if (isLightTheme) 38 else 72
        val glowMidAlpha = if (isLightTheme) 12 else 24
        val glowRadius = maxOf(w * 0.78f, h * 0.72f)
        glowPaint.shader = RadialGradient(
            w * 0.5f,
            -h * 0.06f,
            glowRadius,
            intArrayOf(
                ColorUtils.setAlphaComponent(accentColor, glowCenterAlpha),
                ColorUtils.setAlphaComponent(accentColor, glowMidAlpha),
                ColorUtils.setAlphaComponent(accentColor, 0)
            ),
            floatArrayOf(0f, 0.45f, 1f),
            Shader.TileMode.CLAMP
        )

        val barEdge = ColorUtils.setAlphaComponent(accentColor, 185)
        val barCenter = ColorUtils.blendARGB(accentColor, Color.WHITE, if (isLightTheme) 0.12f else 0.24f)
        topBarPaint.shader = LinearGradient(
            0f, 0f, w, 0f,
            intArrayOf(barEdge, barCenter, barEdge),
            floatArrayOf(0f, 0.5f, 1f),
            Shader.TileMode.CLAMP
        )

        val rimTop = if (isLightTheme) Color.argb(120, 255, 255, 255) else Color.argb(66, 255, 255, 255)
        val rimMid = if (isLightTheme) Color.argb(40, 15, 23, 42) else Color.argb(26, 255, 255, 255)
        val rimBot = if (isLightTheme) Color.argb(24, 15, 23, 42) else Color.argb(12, 255, 255, 255)
        rimPaint.shader = LinearGradient(
            0f, 0f, 0f, h,
            intArrayOf(rimTop, rimMid, rimBot),
            floatArrayOf(0f, 0.38f, 1f),
            Shader.TileMode.CLAMP
        )
        val half = borderStrokePx / 2f
        borderRect.set(half, half, w - half, h - half)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return
        rebuildShadersIfNeeded(w, h)
        canvas.drawRect(0f, 0f, w, h, glowPaint)
        canvas.drawRect(0f, 0f, w, topBarHeightPx, topBarPaint)
        canvas.drawRoundRect(borderRect, radiusPx, radiusPx, rimPaint)
    }

    override fun onDetachedFromWindow() {
        cancelAnimations()
        super.onDetachedFromWindow()
    }
}

internal class QuickStampIndicatorView(context: Context) : View(context) {
    private enum class Mode { LOADING, RESULT }

    private var mode: Mode = Mode.LOADING
    private var isSuccessSymbol: Boolean = true
    private var loadingColor: Int = UiStyleHelper.parseColorCached(UiStyleHelper.accentHex(context))
    private var resultFillColor: Int = UiStyleHelper.parseColorCached(UiStyleHelper.positiveColors(context).first)
    private var resultStrokeColor: Int = UiStyleHelper.parseColorCached(UiStyleHelper.positiveAccentHex(context))
    private var resultIconColor: Int = UiStyleHelper.parseColorCached(UiStyleHelper.positiveTextHex(context))

    private var spinPhase: Float = 0f
    private var resultProgress: Float = 0f

    private var spinAnimator: ValueAnimator? = null
    private var resultAnimator: ValueAnimator? = null

    private val strokeW = UiStyleHelper.dpF(context, 3.6f)
    private val iconStrokeW = UiStyleHelper.dpF(context, 3.6f)
    private val arcBounds = RectF()
    private val haloPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = strokeW
    }
    private val arcPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = strokeW
        strokeCap = Paint.Cap.ROUND
    }
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val resultRingPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = UiStyleHelper.dpF(context, 2.4f)
    }
    private val iconPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = iconStrokeW
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val iconDotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val fullSymbolPath = Path()
    private val partialSymbolPath = Path()
    private val pathMeasure = PathMeasure()
    private var cachedHaloColor: Int = 0
    private var cachedHaloRadius: Float = -1f

    fun startLoading(color: Int) {
        resultAnimator?.cancel()
        resultAnimator = null
        mode = Mode.LOADING
        loadingColor = color
        resultProgress = 0f
        scaleX = 1f
        scaleY = 1f
        if (spinAnimator?.isRunning != true) {
            spinAnimator?.cancel()
            spinAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
                duration = 1150L
                repeatCount = ValueAnimator.INFINITE
                interpolator = LinearInterpolator()
                addUpdateListener { va ->
                    spinPhase = va.animatedValue as Float
                    invalidate()
                }
                start()
            }
        }
        invalidate()
    }

    fun animateToResult(
        isSuccess: Boolean,
        fillColor: Int,
        strokeColor: Int,
        iconColor: Int
    ) {
        spinAnimator?.cancel()
        spinAnimator = null
        resultAnimator?.cancel()
        mode = Mode.RESULT
        isSuccessSymbol = isSuccess
        resultFillColor = fillColor
        resultStrokeColor = strokeColor
        resultIconColor = iconColor
        resultProgress = 0f

        scaleX = 0.86f
        scaleY = 0.86f
        animate().cancel()
        animate()
            .scaleX(1f)
            .scaleY(1f)
            .setDuration(300L)
            .setInterpolator(OvershootInterpolator(1.7f))
            .start()

        resultAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 420L
            interpolator = DecelerateInterpolator(1.3f)
            addUpdateListener { va ->
                resultProgress = va.animatedValue as Float
                invalidate()
            }
            start()
        }
    }

    fun stopAnimations() {
        spinAnimator?.cancel()
        spinAnimator = null
        resultAnimator?.cancel()
        resultAnimator = null
        animate().cancel()
    }

    override fun onDetachedFromWindow() {
        stopAnimations()
        super.onDetachedFromWindow()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return
        val cx = w / 2f
        val cy = h / 2f
        val outerR = (minOf(w, h) / 2f) - UiStyleHelper.dpF(context, 4f)
        if (outerR <= 0f) return

        val activeHaloColor = if (mode == Mode.LOADING) loadingColor else resultStrokeColor
        val haloR = minOf(w, h) / 2f
        if (cachedHaloColor != activeHaloColor || cachedHaloRadius != haloR) {
            cachedHaloColor = activeHaloColor
            cachedHaloRadius = haloR
            haloPaint.shader = RadialGradient(
                cx, cy, haloR,
                intArrayOf(
                    ColorUtils.setAlphaComponent(activeHaloColor, 46),
                    ColorUtils.setAlphaComponent(activeHaloColor, 0)
                ),
                floatArrayOf(0.42f, 1f),
                Shader.TileMode.CLAMP
            )
        }
        canvas.drawCircle(cx, cy, haloR, haloPaint)

        val ringR = outerR - strokeW * 0.35f
        arcBounds.set(cx - ringR, cy - ringR, cx + ringR, cy + ringR)

        if (mode == Mode.LOADING) {
            trackPaint.color = ColorUtils.setAlphaComponent(loadingColor, 54)
            canvas.drawCircle(cx, cy, ringR, trackPaint)

            val angle = (spinPhase * 360f) - 90f
            val breath = kotlin.math.sin(spinPhase * Math.PI * 2.0).toFloat()
            val sweep = 108f + breath * 34f
            arcPaint.color = loadingColor
            canvas.drawArc(arcBounds, angle, sweep, false, arcPaint)
        } else {
            val ringT = (resultProgress / 0.55f).coerceIn(0f, 1f)
            val fillAlpha = (Color.alpha(resultFillColor) * ringT).toInt().coerceIn(0, 255)
            fillPaint.color = ColorUtils.setAlphaComponent(resultFillColor, fillAlpha)
            canvas.drawCircle(cx, cy, ringR, fillPaint)

            resultRingPaint.color = resultStrokeColor
            val sweep = 140f + 220f * ringT
            canvas.drawArc(arcBounds, -90f, sweep, false, resultRingPaint)

            val symT = ((resultProgress - 0.24f) / 0.76f).coerceIn(0f, 1f)
            if (symT > 0f) {
                iconPaint.color = resultIconColor
                iconDotPaint.color = resultIconColor
                fullSymbolPath.reset()
                if (isSuccessSymbol) {
                    fullSymbolPath.moveTo(cx - ringR * 0.36f, cy + ringR * 0.02f)
                    fullSymbolPath.lineTo(cx - ringR * 0.10f, cy + ringR * 0.28f)
                    fullSymbolPath.lineTo(cx + ringR * 0.38f, cy - ringR * 0.26f)
                    pathMeasure.setPath(fullSymbolPath, false)
                    partialSymbolPath.reset()
                    pathMeasure.getSegment(0f, pathMeasure.length * symT, partialSymbolPath, true)
                    canvas.drawPath(partialSymbolPath, iconPaint)
                } else {
                    fullSymbolPath.moveTo(cx, cy - ringR * 0.34f)
                    fullSymbolPath.lineTo(cx, cy + ringR * 0.10f)
                    pathMeasure.setPath(fullSymbolPath, false)
                    partialSymbolPath.reset()
                    val lineT = (symT / 0.72f).coerceIn(0f, 1f)
                    pathMeasure.getSegment(0f, pathMeasure.length * lineT, partialSymbolPath, true)
                    canvas.drawPath(partialSymbolPath, iconPaint)
                    if (symT > 0.72f) {
                        val dotT = ((symT - 0.72f) / 0.28f).coerceIn(0f, 1f)
                        canvas.drawCircle(cx, cy + ringR * 0.32f, iconStrokeW * 0.58f * dotT, iconDotPaint)
                    }
                }
            }
        }
    }
}
