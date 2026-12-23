package fi.numeron.vuorovahti

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.view.View
import android.view.animation.LinearInterpolator
import androidx.core.graphics.ColorUtils
import fi.numeron.vuorovahti.HolidayMedalHelper.HolidayKind
import fi.numeron.vuorovahti.HolidayMedalHelper.HolidayMedal
import fi.numeron.vuorovahti.HolidayMedalHelper.MedalTier
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

/**
 * Kevyt Canvas-vektorimitali (erotettu HolidayMedalHelper.kt-tiedostosta):
 * - 3D-sävytetty pronssi-/hopea-/kultakiekko ja laakerikehä (Kulta)
 * - mitalikohtainen vektorisymboli, kompakti lukumäärämerkintä ja viisto kiiltopyyhkäisy
 */
internal class HolidayMedalView(
    context: Context,
    private val medal: HolidayMedal,
    private val animateEnabled: Boolean,
    private val staggerIndex: Int = 0
) : View(context) {

    private val metalColor = UiStyleHelper.parseColorCached(UiStyleHelper.medalMetalHex(context, medal.tier.level))
    private val metalHighlight = ColorUtils.blendARGB(metalColor, Color.WHITE, 0.36f)
    private val metalShadow = ColorUtils.blendARGB(metalColor, Color.BLACK, 0.24f)
    private val finnishFlagBlue = UiStyleHelper.parseColorCached(UiStyleHelper.finnishFlagBlueHex(context))
    private val cardColor = UiStyleHelper.parseColorCached(UiStyleHelper.cardHex(context))

    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val metalDiscPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val shinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val numPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        textAlign = Paint.Align.CENTER
        fontFeatureSettings = "tnum"
    }
    private val tmpPath = Path()
    private val tmpRect = RectF()
    private val shineColor = ColorUtils.blendARGB(metalHighlight, Color.WHITE, 0.55f)
    private val shineTransparent = ColorUtils.setAlphaComponent(shineColor, 0)
    private val maxShineAlpha = if (UiStyleHelper.isLight(context)) 62 else 52
    private val shineMatrix = Matrix()
    private var cachedShaderW: Float = 0f
    private var cachedShaderH: Float = 0f
    private var shineBaseShader: LinearGradient? = null
    private var shineProgress: Float = -1f
    private var wasShiningLastFrame: Boolean = false
    private var animator: ValueAnimator? = null

    private fun ensureShadersForSize(w: Float, h: Float, cx: Float, cy: Float, r: Float) {
        if (cachedShaderW == w && cachedShaderH == h && metalDiscPaint.shader != null) return
        cachedShaderW = w
        cachedShaderH = h
        metalDiscPaint.shader = LinearGradient(
            cx - r,
            cy - r,
            cx + r,
            cy + r,
            intArrayOf(metalHighlight, metalColor, metalShadow),
            floatArrayOf(0f, 0.48f, 1f),
            Shader.TileMode.CLAMP
        )
        val dirX = 0.80f
        val dirY = 0.60f
        val bandHalf = 0.44f * r
        val midAlpha = (maxShineAlpha * 0.55f).toInt()
        val edgeAlpha = (maxShineAlpha * 0.12f).toInt()
        shineBaseShader = LinearGradient(
            -dirX * bandHalf,
            -dirY * bandHalf,
            dirX * bandHalf,
            dirY * bandHalf,
            intArrayOf(
                shineTransparent,
                ColorUtils.setAlphaComponent(shineColor, edgeAlpha),
                ColorUtils.setAlphaComponent(shineColor, midAlpha),
                ColorUtils.setAlphaComponent(shineColor, maxShineAlpha),
                ColorUtils.setAlphaComponent(shineColor, midAlpha),
                ColorUtils.setAlphaComponent(shineColor, edgeAlpha),
                shineTransparent
            ),
            floatArrayOf(0f, 0.16f, 0.34f, 0.50f, 0.66f, 0.84f, 1f),
            Shader.TileMode.CLAMP
        )
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (animateEnabled && animator == null) {
            val phaseOffset = 0.06f + (staggerIndex % 6) * 0.12f
            val sweepFraction = 0.25f
            animator = ValueAnimator.ofFloat(0f, 1f).apply {
                duration = 5600L
                repeatCount = ValueAnimator.INFINITE
                repeatMode = ValueAnimator.RESTART
                interpolator = LinearInterpolator()
                addUpdateListener {
                    val raw = it.animatedValue as Float
                    val shifted = (raw - phaseOffset + 1f) % 1f
                    if (shifted < sweepFraction) {
                        shineProgress = shifted / sweepFraction
                        wasShiningLastFrame = true
                        invalidate()
                    } else {
                        shineProgress = -1f
                        if (wasShiningLastFrame) {
                            wasShiningLastFrame = false
                            invalidate()
                        }
                    }
                }
                start()
            }
        }
    }

    override fun onDetachedFromWindow() {
        animator?.cancel()
        animator = null
        shineProgress = -1f
        wasShiningLastFrame = false
        super.onDetachedFromWindow()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return
        val s = min(w, h)
        val cx = w / 2f
        val cy = h / 2f
        val r = s * 0.45f

        ensureShadersForSize(w, h, cx, cy, r)
        canvas.drawCircle(cx, cy, r, metalDiscPaint)

        strokePaint.color = ColorUtils.setAlphaComponent(metalShadow, 185)
        strokePaint.strokeWidth = (s * 0.032f).coerceAtLeast(1f)
        canvas.drawCircle(cx, cy, r - strokePaint.strokeWidth * 0.5f, strokePaint)

        strokePaint.color = ColorUtils.setAlphaComponent(cardColor, 175)
        strokePaint.strokeWidth = (s * 0.028f).coerceAtLeast(0.9f)
        canvas.drawCircle(cx, cy, r * 0.82f, strokePaint)

        if (medal.tier == MedalTier.GOLD && s >= UiStyleHelper.dpF(context, 28f)) {
            strokePaint.color = ColorUtils.setAlphaComponent(metalHighlight, 210)
            strokePaint.strokeWidth = (s * 0.026f).coerceAtLeast(0.9f)
            tmpRect.set(cx - r * 0.69f, cy - r * 0.69f, cx + r * 0.69f, cy + r * 0.69f)
            canvas.drawArc(tmpRect, 140f, 80f, false, strokePaint)
            canvas.drawArc(tmpRect, -40f, 80f, false, strokePaint)
        }

        val isLarge = s >= UiStyleHelper.dpF(context, 34f)
        val symY = if (isLarge) cy - r * 0.14f else cy
        val symScale = if (isLarge) r * 0.42f else r * 0.48f
        when (medal.kind) {
            HolidayKind.CHRISTMAS -> drawMiniTree(canvas, cx, symY, symScale)
            HolidayKind.MIDSUMMER -> drawMiniSun(canvas, cx, symY, symScale * 0.90f)
            HolidayKind.NEW_YEAR -> drawStar(canvas, cx, symY, symScale, 8)
            HolidayKind.EASTER -> drawStar(canvas, cx, symY, symScale * 0.95f, 6)
            HolidayKind.MAY_DAY -> drawBalloon(canvas, cx, symY, symScale * 0.92f)
            HolidayKind.INDEPENDENCE -> drawNordicCross(canvas, cx, symY, symScale * 0.90f)
            HolidayKind.LEAP_DAY -> drawDiamond(canvas, cx, symY, symScale * 0.95f)
            HolidayKind.GRAND_SLAM -> drawCrown(canvas, cx, symY, symScale * 0.95f)
            HolidayKind.DOUBLE -> {
                drawStar(canvas, cx - symScale * 0.52f, symY, symScale * 0.62f, 5)
                drawStar(canvas, cx + symScale * 0.52f, symY, symScale * 0.62f, 5)
            }
            HolidayKind.NIGHT_VETERAN -> drawCrescent(canvas, cx, symY, symScale * 0.88f)
            HolidayKind.MARATHON_STREAK -> drawFlame(canvas, cx, symY, symScale * 0.95f)
            HolidayKind.SINGLE_OFF_GRIND -> drawChainLinks(canvas, cx, symY, symScale * 0.95f)
            HolidayKind.IRON_HEALTH -> drawShield(canvas, cx, symY, symScale * 0.92f)
            HolidayKind.UNIT_NOMAD -> drawCompassRose(canvas, cx, symY, symScale * 0.95f)
            HolidayKind.RESCUE_ANGEL -> drawHeart(canvas, cx, symY, symScale * 0.92f)
            HolidayKind.ROAD_RUNNER -> drawWingedChevron(canvas, cx, symY, symScale * 0.95f)
            HolidayKind.BETWEEN_HOLIDAYS -> drawSnowflake(canvas, cx, symY, symScale * 0.92f)
            HolidayKind.WEEKEND_WARRIOR -> drawLightningBolt(canvas, cx, symY, symScale * 0.95f)
            HolidayKind.TIME_TRAVELER -> drawHourglass(canvas, cx, symY, symScale * 0.92f)
            HolidayKind.DST_TIME_TRAVELER -> drawClockSymbol(canvas, cx, symY, symScale * 0.90f)
        }

        if (isLarge) {
            val badgeTxt = HolidayMedalHelper.compactMedalBadgeText(medal)
            numPaint.textSize = if (badgeTxt.length >= 4) r * 0.40f else r * 0.48f
            numPaint.color = cardColor
            canvas.drawText(badgeTxt, cx, cy + r * 0.66f, numPaint)
        }

        val baseShader = shineBaseShader
        if (animateEnabled && baseShader != null && shineProgress in 0f..1f) {
            val u = shineProgress
            val smooth = u * u * (3f - 2f * u)
            val motion = 0.85f * u + 0.15f * smooth
            val edgeFade = when {
                u < 0.10f -> {
                    val t = u / 0.10f
                    t * t * (3f - 2f * t)
                }
                u > 0.90f -> {
                    val t = (1f - u) / 0.10f
                    t * t * (3f - 2f * t)
                }
                else -> 1f
            }
            val paintAlpha = (255f * edgeFade).toInt().coerceIn(0, 255)
            if (paintAlpha > 4) {
                val save = canvas.save()
                tmpPath.reset()
                tmpPath.addCircle(cx, cy, r, Path.Direction.CW)
                canvas.clipPath(tmpPath)
                val offset = (-1.65f + 3.30f * motion) * r
                val mx = cx + 0.80f * offset
                val my = cy + 0.60f * offset
                shineMatrix.setTranslate(mx, my)
                baseShader.setLocalMatrix(shineMatrix)
                shinePaint.shader = baseShader
                shinePaint.alpha = paintAlpha
                canvas.drawCircle(cx, cy, r, shinePaint)
                canvas.restoreToCount(save)
            }
        }
    }

    private fun drawMiniTree(c: Canvas, cx: Float, cy: Float, size: Float) {
        fillPaint.color = cardColor
        tmpPath.reset()
        tmpPath.moveTo(cx, cy - size * 0.95f)
        tmpPath.lineTo(cx + size * 0.72f, cy + size * 0.05f)
        tmpPath.lineTo(cx + size * 0.34f, cy + size * 0.05f)
        tmpPath.lineTo(cx + size * 0.86f, cy + size * 0.78f)
        tmpPath.lineTo(cx - size * 0.86f, cy + size * 0.78f)
        tmpPath.lineTo(cx - size * 0.34f, cy + size * 0.05f)
        tmpPath.lineTo(cx - size * 0.72f, cy + size * 0.05f)
        tmpPath.close()
        c.drawPath(tmpPath, fillPaint)
    }

    private fun drawMiniSun(c: Canvas, cx: Float, cy: Float, size: Float) {
        fillPaint.color = cardColor
        c.drawCircle(cx, cy, size * 0.44f, fillPaint)
        strokePaint.color = cardColor
        strokePaint.strokeWidth = (size * 0.19f).coerceAtLeast(1.1f)
        for (i in 0 until 8) {
            val a = (i * 45.0) * PI / 180.0
            c.drawLine(
                cx + (cos(a) * size * 0.64f).toFloat(),
                cy + (sin(a) * size * 0.64f).toFloat(),
                cx + (cos(a) * size * 0.98f).toFloat(),
                cy + (sin(a) * size * 0.98f).toFloat(),
                strokePaint
            )
        }
    }

    private fun drawStar(c: Canvas, cx: Float, cy: Float, size: Float, points: Int) {
        fillPaint.color = cardColor
        tmpPath.reset()
        val innerR = size * 0.42f
        val total = points * 2
        for (i in 0 until total) {
            val rad = if (i % 2 == 0) size else innerR
            val angle = -PI / 2.0 + (i * PI / points)
            val px = cx + (cos(angle) * rad).toFloat()
            val py = cy + (sin(angle) * rad).toFloat()
            if (i == 0) tmpPath.moveTo(px, py) else tmpPath.lineTo(px, py)
        }
        tmpPath.close()
        c.drawPath(tmpPath, fillPaint)
    }

    private fun drawCrown(c: Canvas, cx: Float, cy: Float, size: Float) {
        fillPaint.color = cardColor
        tmpPath.reset()
        tmpPath.moveTo(cx - size * 0.85f, cy + size * 0.56f)
        tmpPath.lineTo(cx - size * 0.92f, cy - size * 0.32f)
        tmpPath.lineTo(cx - size * 0.36f, cy + size * 0.08f)
        tmpPath.lineTo(cx, cy - size * 0.68f)
        tmpPath.lineTo(cx + size * 0.36f, cy + size * 0.08f)
        tmpPath.lineTo(cx + size * 0.92f, cy - size * 0.32f)
        tmpPath.lineTo(cx + size * 0.85f, cy + size * 0.56f)
        tmpPath.close()
        c.drawPath(tmpPath, fillPaint)
    }

    private fun drawBalloon(c: Canvas, cx: Float, cy: Float, size: Float) {
        fillPaint.color = cardColor
        tmpRect.set(cx - size * 0.58f, cy - size * 0.88f, cx + size * 0.58f, cy + size * 0.36f)
        c.drawOval(tmpRect, fillPaint)
        strokePaint.color = cardColor
        strokePaint.strokeWidth = (size * 0.16f).coerceAtLeast(1f)
        tmpPath.reset()
        tmpPath.moveTo(cx, cy + size * 0.36f)
        tmpPath.quadTo(cx + size * 0.22f, cy + size * 0.72f, cx - size * 0.12f, cy + size * 0.98f)
        c.drawPath(tmpPath, strokePaint)
    }

    private fun drawNordicCross(c: Canvas, cx: Float, cy: Float, size: Float) {
        val halfW = size * 0.94f
        val halfH = halfW * (11f / 18f)
        val arm = (halfH * 2f) * (3f / 11f)
        val crossX = (cx - halfW) + (halfW * 2f) * (6.5f / 18f)
        val cornerR = size * 0.12f

        tmpRect.set(cx - halfW, cy - halfH, cx + halfW, cy + halfH)
        val save = c.save()
        tmpPath.reset()
        tmpPath.addRoundRect(tmpRect, cornerR, cornerR, Path.Direction.CW)
        c.clipPath(tmpPath)

        fillPaint.color = Color.WHITE
        c.drawRect(tmpRect, fillPaint)

        fillPaint.color = finnishFlagBlue
        c.drawRect(cx - halfW, cy - arm / 2f, cx + halfW, cy + arm / 2f, fillPaint)
        c.drawRect(crossX - arm / 2f, cy - halfH, crossX + arm / 2f, cy + halfH, fillPaint)
        c.restoreToCount(save)

        strokePaint.color = ColorUtils.setAlphaComponent(metalShadow, 175)
        strokePaint.strokeWidth = (size * 0.08f).coerceAtLeast(1f)
        c.drawRoundRect(tmpRect, cornerR, cornerR, strokePaint)
    }

    private fun drawDiamond(c: Canvas, cx: Float, cy: Float, size: Float) {
        fillPaint.color = cardColor
        tmpPath.reset()
        tmpPath.moveTo(cx, cy - size * 0.90f)
        tmpPath.lineTo(cx + size * 0.74f, cy)
        tmpPath.lineTo(cx, cy + size * 0.90f)
        tmpPath.lineTo(cx - size * 0.74f, cy)
        tmpPath.close()
        c.drawPath(tmpPath, fillPaint)
    }

    private fun drawCrescent(c: Canvas, cx: Float, cy: Float, size: Float) {
        fillPaint.color = cardColor
        c.drawCircle(cx, cy, size * 0.76f, fillPaint)
        fillPaint.color = metalColor
        c.drawCircle(cx + size * 0.34f, cy - size * 0.16f, size * 0.62f, fillPaint)
        fillPaint.color = cardColor
        c.drawCircle(cx + size * 0.44f, cy - size * 0.24f, size * 0.16f, fillPaint)
    }

    private fun drawFlame(c: Canvas, cx: Float, cy: Float, size: Float) {
        fillPaint.color = cardColor
        tmpPath.reset()
        tmpPath.moveTo(cx, cy - size * 0.92f)
        tmpPath.quadTo(cx + size * 0.85f, cy - size * 0.05f, cx + size * 0.56f, cy + size * 0.56f)
        tmpPath.quadTo(cx + size * 0.32f, cy + size * 0.88f, cx, cy + size * 0.84f)
        tmpPath.quadTo(cx - size * 0.32f, cy + size * 0.88f, cx - size * 0.56f, cy + size * 0.56f)
        tmpPath.quadTo(cx - size * 0.85f, cy - size * 0.05f, cx, cy - size * 0.92f)
        tmpPath.close()
        c.drawPath(tmpPath, fillPaint)
        fillPaint.color = metalColor
        c.drawCircle(cx, cy + size * 0.32f, size * 0.24f, fillPaint)
    }

    private fun drawShield(c: Canvas, cx: Float, cy: Float, size: Float) {
        fillPaint.color = cardColor
        tmpPath.reset()
        tmpPath.moveTo(cx, cy - size * 0.88f)
        tmpPath.lineTo(cx + size * 0.72f, cy - size * 0.52f)
        tmpPath.lineTo(cx + size * 0.62f, cy + size * 0.22f)
        tmpPath.quadTo(cx + size * 0.42f, cy + size * 0.66f, cx, cy + size * 0.90f)
        tmpPath.quadTo(cx - size * 0.42f, cy + size * 0.66f, cx - size * 0.62f, cy + size * 0.22f)
        tmpPath.lineTo(cx - size * 0.72f, cy - size * 0.52f)
        tmpPath.close()
        c.drawPath(tmpPath, fillPaint)
    }

    private fun drawCompassRose(c: Canvas, cx: Float, cy: Float, size: Float) {
        fillPaint.color = cardColor
        tmpPath.reset()
        for (i in 0 until 8) {
            val rad = if (i % 2 == 0) size * 0.95f else size * 0.28f
            val angle = -PI / 2.0 + (i * PI / 4.0)
            val px = cx + (cos(angle) * rad).toFloat()
            val py = cy + (sin(angle) * rad).toFloat()
            if (i == 0) tmpPath.moveTo(px, py) else tmpPath.lineTo(px, py)
        }
        tmpPath.close()
        c.drawPath(tmpPath, fillPaint)
        fillPaint.color = metalColor
        c.drawCircle(cx, cy, size * 0.18f, fillPaint)
    }

    private fun drawHeart(c: Canvas, cx: Float, cy: Float, size: Float) {
        fillPaint.color = cardColor
        tmpPath.reset()
        tmpPath.moveTo(cx, cy + size * 0.82f)
        tmpPath.cubicTo(cx - size * 0.95f, cy + size * 0.20f, cx - size * 0.92f, cy - size * 0.72f, cx, cy - size * 0.22f)
        tmpPath.cubicTo(cx + size * 0.92f, cy - size * 0.72f, cx + size * 0.95f, cy + size * 0.20f, cx, cy + size * 0.82f)
        tmpPath.close()
        c.drawPath(tmpPath, fillPaint)
    }

    private fun drawWingedChevron(c: Canvas, cx: Float, cy: Float, size: Float) {
        strokePaint.color = cardColor
        strokePaint.strokeWidth = (size * 0.24f).coerceAtLeast(1.4f)
        tmpPath.reset()
        tmpPath.moveTo(cx - size * 0.76f, cy - size * 0.08f)
        tmpPath.lineTo(cx, cy - size * 0.58f)
        tmpPath.lineTo(cx + size * 0.76f, cy - size * 0.08f)
        c.drawPath(tmpPath, strokePaint)
        tmpPath.reset()
        tmpPath.moveTo(cx - size * 0.68f, cy + size * 0.42f)
        tmpPath.lineTo(cx, cy - size * 0.06f)
        tmpPath.lineTo(cx + size * 0.68f, cy + size * 0.42f)
        c.drawPath(tmpPath, strokePaint)
    }

    private fun drawChainLinks(c: Canvas, cx: Float, cy: Float, size: Float) {
        strokePaint.color = cardColor
        strokePaint.strokeWidth = (size * 0.22f).coerceAtLeast(1.3f)
        val linkW = size * 0.62f
        val linkH = size * 0.42f
        val r = linkH * 0.48f
        c.save()
        c.rotate(-28f, cx, cy)
        tmpRect.set(cx - linkW * 0.88f, cy - linkH * 0.5f, cx + linkW * 0.12f, cy + linkH * 0.5f)
        c.drawRoundRect(tmpRect, r, r, strokePaint)
        tmpRect.set(cx - linkW * 0.12f, cy - linkH * 0.5f, cx + linkW * 0.88f, cy + linkH * 0.5f)
        c.drawRoundRect(tmpRect, r, r, strokePaint)
        c.restore()
    }

    private fun drawSnowflake(c: Canvas, cx: Float, cy: Float, size: Float) {
        strokePaint.color = cardColor
        strokePaint.strokeWidth = (size * 0.16f).coerceAtLeast(1.1f)
        for (i in 0 until 3) {
            val angle = i * PI / 3.0
            val dx = (cos(angle) * size * 0.88f).toFloat()
            val dy = (sin(angle) * size * 0.88f).toFloat()
            c.drawLine(cx - dx, cy - dy, cx + dx, cy + dy, strokePaint)
        }
        fillPaint.color = cardColor
        c.drawCircle(cx, cy, size * 0.22f, fillPaint)
    }

    private fun drawLightningBolt(c: Canvas, cx: Float, cy: Float, size: Float) {
        fillPaint.color = cardColor
        tmpPath.reset()
        tmpPath.moveTo(cx + size * 0.16f, cy - size * 0.92f)
        tmpPath.lineTo(cx - size * 0.56f, cy + size * 0.08f)
        tmpPath.lineTo(cx - size * 0.02f, cy + size * 0.08f)
        tmpPath.lineTo(cx - size * 0.20f, cy + size * 0.92f)
        tmpPath.lineTo(cx + size * 0.56f, cy - size * 0.12f)
        tmpPath.lineTo(cx + size * 0.02f, cy - size * 0.12f)
        tmpPath.close()
        c.drawPath(tmpPath, fillPaint)
    }

    private fun drawHourglass(c: Canvas, cx: Float, cy: Float, size: Float) {
        fillPaint.color = cardColor
        tmpPath.reset()
        tmpPath.moveTo(cx - size * 0.64f, cy - size * 0.82f)
        tmpPath.lineTo(cx + size * 0.64f, cy - size * 0.82f)
        tmpPath.lineTo(cx + size * 0.10f, cy)
        tmpPath.lineTo(cx + size * 0.64f, cy + size * 0.82f)
        tmpPath.lineTo(cx - size * 0.64f, cy + size * 0.82f)
        tmpPath.lineTo(cx - size * 0.10f, cy)
        tmpPath.close()
        c.drawPath(tmpPath, fillPaint)
        strokePaint.color = cardColor
        strokePaint.strokeWidth = (size * 0.18f).coerceAtLeast(1.2f)
        c.drawLine(cx - size * 0.72f, cy - size * 0.82f, cx + size * 0.72f, cy - size * 0.82f, strokePaint)
        c.drawLine(cx - size * 0.72f, cy + size * 0.82f, cx + size * 0.72f, cy + size * 0.82f, strokePaint)
    }

    private fun drawClockSymbol(c: Canvas, cx: Float, cy: Float, size: Float) {
        strokePaint.color = cardColor
        strokePaint.strokeWidth = (size * 0.18f).coerceAtLeast(1.2f)
        c.drawCircle(cx, cy, size * 0.78f, strokePaint)
        c.drawLine(cx, cy, cx, cy - size * 0.44f, strokePaint)
        c.drawLine(cx, cy, cx + size * 0.36f, cy + size * 0.16f, strokePaint)
    }
}

/**
 * Erittäin kevyt, ei-animoitu 13×13 dp mini-mitalimerkki kalenteriruudukkoon (pelkkä metallikiekko).
 */
internal class MiniMedalBadgeView(
    context: Context,
    medal: HolidayMedal
) : View(context) {

    private val metalColor = UiStyleHelper.parseColorCached(UiStyleHelper.medalMetalHex(context, medal.tier.level))
    private val metalShadow = ColorUtils.blendARGB(metalColor, Color.BLACK, 0.26f)
    private val cardColor = UiStyleHelper.parseColorCached(UiStyleHelper.cardHex(context))
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val s = min(width, height).toFloat()
        if (s <= 0f) return
        val cx = width / 2f
        val cy = height / 2f
        val r = s * 0.42f

        fillPaint.color = metalColor
        canvas.drawCircle(cx, cy, r, fillPaint)

        strokePaint.color = metalShadow
        strokePaint.strokeWidth = (s * 0.08f).coerceAtLeast(0.8f)
        canvas.drawCircle(cx, cy, r - strokePaint.strokeWidth * 0.5f, strokePaint)

        fillPaint.color = cardColor
        canvas.drawCircle(cx, cy, r * 0.34f, fillPaint)
    }
}
