package fi.numeron.vuorovahti

import android.annotation.SuppressLint
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.view.animation.DecelerateInterpolator
import android.view.animation.OvershootInterpolator
import android.webkit.CookieManager
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import android.animation.ValueAnimator
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PathMeasure
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.view.WindowManager
import android.view.animation.AccelerateDecelerateInterpolator
import android.view.animation.LinearInterpolator
import androidx.core.graphics.ColorUtils

class QuickStampActivity : AppCompatActivity() {

    companion object {
        private const val PREFS_NAME = "NumeronPrefs"
        private const val NORMAL_SUCCESS_CLOSE_MS = 1650L
        private const val EXTENDED_SUCCESS_CLOSE_MS = 2150L
        private val FMT_TIME: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm")
    }

    private enum class ResultStyle { SUCCESS, INFO, WARNING, ERROR }

    private enum class GreetingTone { DEFAULT, POSITIVE, SPECIAL }

    private enum class GreetingContext {
        VACATION_START,
        LONG_BREAK,
        FREE_WEEKEND,
        HOLIDAY_TOMORROW,
        DAY_OFF_TOMORROW,
        NIGHT_SHIFT_END,
        NORMAL_OUT,
        LAST_BEFORE_VACATION,
        LAST_BEFORE_WEEKEND,
        NORMAL_IN
    }

    private data class GreetingPayload(
        val text: String,
        val tone: GreetingTone,
        val extendedReadTime: Boolean
    )

    private val scope = CoroutineScope(Dispatchers.Main + SupervisorJob())
    private val mainHandler = Handler(Looper.getMainLooper())
    private var activeJob: Job? = null
    private var timeoutRunnable: Runnable? = null
    private var closeRunnable: Runnable? = null

    private class GlowCardView(context: Context) : LinearLayout(context) {
        private val isLightTheme = UiStyleHelper.isLight(context)
        private val radiusPx = UiStyleHelper.dpF(context, 24f)
        private val topBarHeightPx = UiStyleHelper.dpF(context, 4f)
        private val borderStrokePx = UiStyleHelper.dpF(context, 1.25f)

        private var accentColor: Int = Color.parseColor(UiStyleHelper.accentHex(context))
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

    private class QuickStampIndicatorView(context: Context) : View(context) {
        private enum class Mode { LOADING, RESULT }

        private var mode: Mode = Mode.LOADING
        private var isSuccessSymbol: Boolean = true
        private var loadingColor: Int = Color.parseColor(UiStyleHelper.accentHex(context))
        private var resultFillColor: Int = Color.parseColor("#102C24")
        private var resultStrokeColor: Int = Color.parseColor("#22C55E")
        private var resultIconColor: Int = Color.parseColor("#4ADE80")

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

    private lateinit var dimView: View
    private lateinit var cardContainer: GlowCardView
    private lateinit var indicatorView: QuickStampIndicatorView
    private lateinit var titleText: TextView
    private lateinit var statusText: TextView
    private lateinit var greetingText: TextView
    private lateinit var webHolder: FrameLayout
    private var hiddenWebView: WebView? = null

    private var isCompleted = false
    private var isClosing = false
    private var sessionRetried = false
    private var currentGreetingExtendedRead = false

    override fun onCreate(savedInstanceState: Bundle?) {
        setTheme(R.style.Theme_Vuorovahti_Translucent)
        super.onCreate(savedInstanceState)

        @Suppress("DEPRECATION")
        run {
            window.statusBarColor = Color.TRANSPARENT
            window.navigationBarColor = Color.TRANSPARENT
        }

        buildOverlayUi()
        playEntranceAnimation()
        processIntent(intent)
    }

    override fun onNewIntent(intent: Intent?) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (intent != null) {
            isCompleted = false
            isClosing = false
            sessionRetried = false
            activeJob?.cancel()
            mainHandler.removeCallbacksAndMessages(null)
            cancelTimeout()
            destroyHiddenWebView()
            resetToLoadingUi()
            playEntranceAnimation()
            processIntent(intent)
        }
    }

    private fun dp(value: Int): Int = UiStyleHelper.dp(this, value)

    private fun buildOverlayUi() {
        val en = DemoModeHelper.isEnglish(this)
        val isLight = UiStyleHelper.isLight(this)
        val accentColor = Color.parseColor(UiStyleHelper.accentHex(this))

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            try {
                window.addFlags(WindowManager.LayoutParams.FLAG_BLUR_BEHIND)
                window.attributes = window.attributes.apply {
                    blurBehindRadius = dp(16)
                }
            } catch (_: Exception) {
            }
        }

        val root = FrameLayout(this).apply {
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
            setBackgroundColor(Color.TRANSPARENT)
        }

        dimView = View(this).apply {
            setBackgroundColor(Color.argb(if (isLight) 104 else 146, 0, 0, 0))
            alpha = 0f
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
            setOnClickListener {
                if (isCompleted) {
                    finishCleanly()
                }
            }
        }
        root.addView(dimView)

        val cardWidthPx = minOf(resources.displayMetrics.widthPixels - dp(44), dp(332)).coerceAtLeast(dp(268))
        cardContainer = GlowCardView(this).apply {
            background = UiStyleHelper.gradientRoundedBg(
                context = this@QuickStampActivity,
                startHex = UiStyleHelper.heroStartHex(this@QuickStampActivity),
                endHex = UiStyleHelper.heroEndHex(this@QuickStampActivity),
                radiusDp = 24f,
                orientation = GradientDrawable.Orientation.TL_BR,
                strokeHex = UiStyleHelper.borderHex(this@QuickStampActivity)
            )
            elevation = dp(18).toFloat()
            outlineProvider = ViewOutlineProvider.BACKGROUND
            clipToOutline = true
            isClickable = true
            isFocusable = true
            setAccentColorImmediate(accentColor)
            setOnClickListener {
                if (isCompleted) {
                    finishCleanly()
                }
            }
            layoutParams = FrameLayout.LayoutParams(
                cardWidthPx,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.CENTER
            )
        }

        val body = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(24), dp(26), dp(24), dp(22))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }

        indicatorView = QuickStampIndicatorView(this).apply {
            layoutParams = LinearLayout.LayoutParams(dp(64), dp(64)).apply {
                bottomMargin = dp(14)
            }
        }
        indicatorView.startLoading(accentColor)
        body.addView(indicatorView)

        titleText = TextView(this).apply {
            text = if (en) "Recording stamp" else "Suoritetaan leimausta"
            textSize = 19f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.parseColor(UiStyleHelper.textStrongHex(this@QuickStampActivity)))
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                bottomMargin = dp(5)
            }
        }
        body.addView(titleText)

        statusText = TextView(this).apply {
            text = if (en) "Preparing connection…" else "Valmistellaan yhteyttä…"
            textSize = 14.5f
            setTextColor(Color.parseColor(UiStyleHelper.textMutedHex(this@QuickStampActivity)))
            gravity = Gravity.CENTER
            UiStyleHelper.applyTabularNums(this)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }
        body.addView(statusText)

        greetingText = TextView(this).apply {
            textSize = 15f
            setTypeface(null, Typeface.BOLD)
            gravity = Gravity.CENTER
            setLineSpacing(dp(3).toFloat(), 1f)
            setPadding(dp(16), dp(13), dp(16), dp(13))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                topMargin = dp(16)
            }
        }
        body.addView(greetingText)

        cardContainer.addView(body)

        webHolder = FrameLayout(this).apply {
            visibility = View.INVISIBLE
            alpha = 0f
            layoutParams = FrameLayout.LayoutParams(1, 1)
        }
        root.addView(webHolder)
        root.addView(cardContainer)

        setContentView(root)
    }

    private fun animateTextSwap(tv: TextView, newText: String) {
        if (tv.text?.toString() == newText) return
        tv.animate().cancel()
        tv.alpha = 0.2f
        tv.translationY = dp(6).toFloat()
        tv.text = newText
        tv.animate()
            .alpha(1f)
            .translationY(0f)
            .setDuration(190L)
            .setInterpolator(DecelerateInterpolator())
            .start()
    }

    private fun playEntranceAnimation() {
        dimView.animate().cancel()
        cardContainer.animate().cancel()

        dimView.alpha = 0f
        dimView.animate()
            .alpha(1f)
            .setDuration(220L)
            .setInterpolator(DecelerateInterpolator())
            .start()

        cardContainer.alpha = 0f
        cardContainer.scaleX = 0.92f
        cardContainer.scaleY = 0.92f
        cardContainer.translationY = dp(20).toFloat()
        cardContainer.animate()
            .alpha(1f)
            .scaleX(1f)
            .scaleY(1f)
            .translationY(0f)
            .setDuration(260L)
            .setInterpolator(DecelerateInterpolator(1.5f))
            .start()
    }

    private fun styleGreetingBox(usePositiveStyle: Boolean, animate: Boolean = false) {
        if (usePositiveStyle) {
            val (bgHex, bdHex, fgHex) = UiStyleHelper.positiveColors(this)
            greetingText.background = UiStyleHelper.hairlineBg(this, bgHex, 14f, bdHex)
            greetingText.setTextColor(Color.parseColor(fgHex))
        } else {
            greetingText.background = UiStyleHelper.hairlineBg(
                this,
                UiStyleHelper.cardAltHex(this),
                14f,
                UiStyleHelper.hairlineHex(this)
            )
            greetingText.setTextColor(Color.parseColor(UiStyleHelper.accentHex(this)))
        }
        if (animate && greetingText.visibility == View.VISIBLE) {
            greetingText.animate().cancel()
            greetingText.alpha = 0.35f
            greetingText.scaleX = 0.97f
            greetingText.scaleY = 0.97f
            greetingText.animate()
                .alpha(1f)
                .scaleX(1f)
                .scaleY(1f)
                .setDuration(230L)
                .setInterpolator(DecelerateInterpolator())
                .start()
        }
    }

    private fun applyGreetingPayload(payload: GreetingPayload, forceNeutralWhileLoading: Boolean = false) {
        currentGreetingExtendedRead = payload.extendedReadTime
        greetingText.text = payload.text
        val isPositive = !forceNeutralWhileLoading &&
            (payload.tone == GreetingTone.POSITIVE || payload.tone == GreetingTone.SPECIAL)
        styleGreetingBox(usePositiveStyle = isPositive, animate = false)
        greetingText.alpha = 1f
        greetingText.scaleX = 1f
        greetingText.scaleY = 1f
        greetingText.visibility = View.VISIBLE
    }

    private fun isVacationLeave(shift: WorkShift): Boolean {
        if (!shift.isAllDayLeave) return false
        val t = shift.title.lowercase()
        if (t.contains("sairaus") || t.contains("sick")) return false
        return t.contains("loma") ||
            t.contains("säästövapaa") ||
            t.contains("lomarahavapaa") ||
            t.contains("vacation") ||
            t.contains("leave") ||
            t.contains("holiday")
    }

    private fun detectGreetingContext(isEnding: Boolean): Pair<GreetingContext, String?> {
        val en = DemoModeHelper.isEnglish(this)
        val now = LocalDateTime.now()
        val today = now.toLocalDate()
        val tomorrow = today.plusDays(1)
        val hour = now.hour

        val shifts = try {
            if (DemoModeHelper.isDemoEnabled(this)) {
                DemoModeHelper.generateDemoWorkShifts(this)
            } else {
                CalendarSyncHelper.loadCachedShifts(this).orEmpty()
            }
        } catch (_: Exception) {
            emptyList()
        }

        fun hasWorkOn(date: LocalDate): Boolean =
            shifts.any { !it.isAllDayLeave && it.start.toLocalDate() == date }

        fun hasVacationOn(date: LocalDate): Boolean =
            shifts.any {
                isVacationLeave(it) &&
                    !date.isBefore(it.start.toLocalDate()) &&
                    date.isBefore(it.end.toLocalDate())
            }

        if (isEnding) {
            if (shifts.isNotEmpty()) {
                // 1. Lomalle jäänti (heti tänään yövuorosta, huomenna tai välivapaan jälkeen 3 pv sisällä)
                if (hour in 4..10 && hasVacationOn(today)) {
                    return GreetingContext.VACATION_START to null
                }
                for (offset in 1L..3L) {
                    val d = today.plusDays(offset)
                    if (hasVacationOn(d)) {
                        val anyWorkBefore = (1L until offset).any { hasWorkOn(today.plusDays(it)) }
                        if (!anyWorkBefore) return GreetingContext.VACATION_START to null
                    }
                    if (hasWorkOn(d)) break
                }

                // 2. Pitkä vapaaputki (>= 3 kokonaista vapaapäivää ennen seuraavaa vuoroa)
                val nextWork = shifts
                    .filter { !it.isAllDayLeave && it.start.isAfter(now.plusHours(2)) }
                    .minByOrNull { it.start }
                if (nextWork != null) {
                    val gapDays = ChronoUnit.DAYS.between(today, nextWork.start.toLocalDate())
                    val fullOffDays = if (hour in 4..10) gapDays else (gapDays - 1L)
                    if (fullOffDays >= 3L) {
                        return GreetingContext.LONG_BREAK to null
                    }
                }

                // 3. Viikonloppuvapaa (perjantai-ilta/iltapäivä tai lauantaiaamun yövuoron loppu)
                val isFreeWeekend = when {
                    today.dayOfWeek == DayOfWeek.FRIDAY &&
                        !hasWorkOn(today.plusDays(1)) &&
                        !hasWorkOn(today.plusDays(2)) -> true
                    today.dayOfWeek == DayOfWeek.SATURDAY &&
                        hour in 4..10 &&
                        !hasWorkOn(today) &&
                        !hasWorkOn(today.plusDays(1)) -> true
                    else -> false
                }
                if (isFreeWeekend) {
                    return GreetingContext.FREE_WEEKEND to null
                }

                // 4. Arkipyhävapaa tänään (aatto) tai huomenna
                val todayHoliday = FinnishHolidays.getHolidayName(today, en)
                val tomorrowHoliday = FinnishHolidays.getHolidayName(tomorrow, en)
                if (tomorrowHoliday != null && !hasWorkOn(tomorrow)) {
                    return GreetingContext.HOLIDAY_TOMORROW to tomorrowHoliday
                }
                if (todayHoliday != null && !hasWorkOn(tomorrow)) {
                    return GreetingContext.HOLIDAY_TOMORROW to todayHoliday
                }

                // 5. Yksittäinen vapaapäivä huomenna (muu kuin yövuoron lopetus)
                if (hour !in 5..10 && nextWork != null && !hasWorkOn(tomorrow)) {
                    return GreetingContext.DAY_OFF_TOMORROW to null
                }
            }

            if (hour in 5..10) {
                return GreetingContext.NIGHT_SHIFT_END to null
            }
            return GreetingContext.NORMAL_OUT to null
        } else {
            if (shifts.isNotEmpty()) {
                val vacationSoon = hasVacationOn(tomorrow) || (!hasWorkOn(tomorrow) && hasVacationOn(today.plusDays(2)))
                if (vacationSoon) {
                    return GreetingContext.LAST_BEFORE_VACATION to null
                }
                if (today.dayOfWeek == DayOfWeek.FRIDAY &&
                    !hasWorkOn(today.plusDays(1)) &&
                    !hasWorkOn(today.plusDays(2))
                ) {
                    return GreetingContext.LAST_BEFORE_WEEKEND to null
                }
            }
            return GreetingContext.NORMAL_IN to null
        }
    }

    private fun buildGreeting(
        isEnding: Boolean,
        forcedContext: GreetingContext? = null,
        forcedHolidayName: String? = null
    ): GreetingPayload {
        val en = DemoModeHelper.isEnglish(this)
        val hour = LocalTime.now().hour
        val (ctx, detectedHoliday) = if (forcedContext != null) {
            forcedContext to forcedHolidayName
        } else {
            detectGreetingContext(isEnding)
        }
        val holidayName = forcedHolidayName ?: detectedHoliday

        fun combine(part1: List<String>, part2: List<String>, prefix: String = ""): String {
            return "$prefix${part1.random()} ${part2.random()}"
        }

        val inTimeOpenersFi = when (hour) {
            in 4..9 -> listOf("Hyvää huomenta!", "Huomenta!", "Pirteää aamua!", "Uusi päivä käyntiin!")
            in 10..13 -> listOf("Hyvää päivää!", "Mukavaa päivää!", "Hyvää keskipäivää!", "Hommat rullaamaan!")
            in 14..17 -> listOf("Hyvää iltapäivää!", "Mukavaa iltapäivää!", "Hyvää alkuiltaa!", "Tästä iltavuoroon!")
            in 18..21 -> listOf("Hyvää iltaa!", "Rauhallista iltaa!", "Ilta käyntiin!", "Tsemppiä vuoroon!")
            else -> listOf("Hyvää yötä!", "Rauhallista yötä!", "Tsemppiä yöhön!", "Yövuoroon!")
        }
        val inTimeOpenersEn = when (hour) {
            in 4..9 -> listOf("Good morning!", "Morning!", "Fresh start!", "Ready for the morning!")
            in 10..13 -> listOf("Good day!", "Have a great day!", "Midday shift ahead!", "Let's get rolling!")
            in 14..17 -> listOf("Good afternoon!", "Afternoon!", "Evening shift ahead!", "Ready for the afternoon!")
            in 18..21 -> listOf("Good evening!", "Peaceful evening!", "Evening shift time!", "Here we go!")
            else -> listOf("Good night!", "Calm night ahead!", "Night shift time!", "Steady night ahead!")
        }

        return when (ctx) {
            GreetingContext.VACATION_START -> {
                val text = if (en) {
                    combine(
                        listOf("Shift complete!", "Thanks for your shift!", "Work is done for now!", "Time to switch off!"),
                        listOf(
                            "Have a wonderful, relaxing holiday!",
                            "Enjoy your well-earned time off!",
                            "Wishing you a refreshing vacation!",
                            "Holiday mode starts now — enjoy every day!"
                        ),
                        prefix = "☀️ "
                    )
                } else {
                    combine(
                        listOf("Vuoro paketissa!", "Kiitos työvuorosta!", "Työt tehty tältä erää!", "Nyt saa hengähtää!"),
                        listOf(
                            "Ihanaa ja rentouttavaa lomaa!",
                            "Nauti ansaitusta lomasta täysillä!",
                            "Hyvää lomaa ja akkujen latausta!",
                            "Loma alkaa nyt — nauti joka päivästä!"
                        ),
                        prefix = "☀️ "
                    )
                }
                GreetingPayload(text, GreetingTone.SPECIAL, extendedReadTime = true)
            }

            GreetingContext.LONG_BREAK -> {
                val text = if (en) {
                    combine(
                        listOf("Great job!", "Thanks for your shift!", "Shift wrapped up!", "Work all done!"),
                        listOf(
                            "Enjoy your well-deserved stretch of days off!",
                            "Plenty of free days ahead — take it easy!",
                            "Have a restful extended break!",
                            "Time to recharge over the next few days!"
                        ),
                        prefix = "✨ "
                    )
                } else {
                    combine(
                        listOf("Hieno puristus!", "Kiitos työvuorosta!", "Vuoro hoidettu!", "Työt taputeltu!"),
                        listOf(
                            "Nauti useamman päivän vapaaputkesta!",
                            "Edessä reilusti vapaata — ota rennosti!",
                            "Hyvää pitkää vapaata ja lepoa!",
                            "Nyt ehtii kunnolla palautua vapailla!"
                        ),
                        prefix = "✨ "
                    )
                }
                GreetingPayload(text, GreetingTone.POSITIVE, extendedReadTime = true)
            }

            GreetingContext.FREE_WEEKEND -> {
                val text = if (en) {
                    combine(
                        listOf("Shift wrapped up!", "Thanks for your work this week!", "All done!", "Great effort!"),
                        listOf(
                            "Have a relaxing free weekend!",
                            "Enjoy your weekend off!",
                            "Wishing you a peaceful weekend!",
                            "Time to unwind this weekend!"
                        ),
                        prefix = "✨ "
                    )
                } else {
                    combine(
                        listOf("Vuoro pulkassa!", "Kiitos tästä viikosta!", "Työt tehty!", "Hienoa työtä!"),
                        listOf(
                            "Rentouttavaa viikonloppuvapaata!",
                            "Nauti vapaasta viikonlopusta!",
                            "Mukavaa ja leppoisaa viikonloppua!",
                            "Hyvää vapaaviikonloppua!"
                        ),
                        prefix = "✨ "
                    )
                }
                GreetingPayload(text, GreetingTone.POSITIVE, extendedReadTime = true)
            }

            GreetingContext.HOLIDAY_TOMORROW -> {
                val hLow = holidayName.orEmpty().lowercase()
                val text = when {
                    hLow.contains("joulu") || hLow.contains("christmas") -> {
                        if (en) {
                            combine(
                                listOf("Shift complete!", "Thanks for your shift!"),
                                listOf("Wishing you a peaceful and warm Christmas!", "Enjoy a relaxing Christmas holiday!"),
                                prefix = "🎄 "
                            )
                        } else {
                            combine(
                                listOf("Vuoro hoidettu!", "Kiitos työvuorosta!"),
                                listOf("Rauhallista ja tunnelmallista joulun aikaa!", "Ihanaa ja leppoisaa joulua!"),
                                prefix = "🎄 "
                            )
                        }
                    }
                    hLow.contains("juhannus") || hLow.contains("midsummer") -> {
                        if (en) {
                            combine(
                                listOf("Shift complete!", "Thanks for your shift!"),
                                listOf("Have a wonderful and relaxing Midsummer!", "Enjoy a bright Midsummer holiday!"),
                                prefix = "☀️ "
                            )
                        } else {
                            combine(
                                listOf("Vuoro paketissa!", "Kiitos työvuorosta!"),
                                listOf("Hyvää ja rentouttavaa juhannusta!", "Nauti kesäisestä juhannusvapaasta!"),
                                prefix = "☀️ "
                            )
                        }
                    }
                    else -> {
                        val hTag = holidayName?.takeIf { it.isNotBlank() }?.let { " ($it)" }.orEmpty()
                        if (en) {
                            combine(
                                listOf("Shift complete!", "Thanks for your shift!", "Work wrapped up!"),
                                listOf(
                                    "Enjoy your holiday off$hTag!",
                                    "Have a peaceful public holiday!",
                                    "Relax and enjoy the holiday!"
                                ),
                                prefix = "✨ "
                            )
                        } else {
                            combine(
                                listOf("Vuoro hoidettu!", "Kiitos työvuorosta!", "Työt tehty!"),
                                listOf(
                                    "Hyvää vapaata pyhäpäivää$hTag!",
                                    "Nauti vapaasta pyhäpäivästä!",
                                    "Rauhallista pyhäpäivän jatkoa!"
                                ),
                                prefix = "✨ "
                            )
                        }
                    }
                }
                GreetingPayload(text, GreetingTone.POSITIVE, extendedReadTime = true)
            }

            GreetingContext.DAY_OFF_TOMORROW -> {
                val p1 = if (en) {
                    when (hour) {
                        in 11..16 -> listOf("Thanks for your shift!", "Shift wrapped up!", "Good afternoon!")
                        in 17..21 -> listOf("Good evening!", "Thanks for your shift!", "Evening shift done!")
                        else -> listOf("Good night!", "Thanks for your shift!", "All done for today!")
                    }
                } else {
                    when (hour) {
                        in 11..16 -> listOf("Kiitos työvuorosta!", "Vuoro paketissa!", "Hyvää iltapäivää!")
                        in 17..21 -> listOf("Hyvää iltaa!", "Kiitos työvuorosta!", "Iltavuoro takana!")
                        else -> listOf("Hyvää yötä!", "Kiitos työvuorosta!", "Työpäivä taputeltu!")
                    }
                }
                val p2 = if (en) {
                    listOf(
                        "Enjoy your day off tomorrow!",
                        "Take it easy — tomorrow is yours to rest!",
                        "Have a relaxing day off ahead!",
                        "Rest well and enjoy tomorrow off!"
                    )
                } else {
                    listOf(
                        "Nauti huomisen vapaapäivästä!",
                        "Mukavaa vapaapäivää huomiselle!",
                        "Ota rennosti — huomenna saa levätä!",
                        "Hyvää palautumista vapaapäivään!"
                    )
                }
                GreetingPayload(combine(p1, p2), GreetingTone.POSITIVE, extendedReadTime = false)
            }

            GreetingContext.NIGHT_SHIFT_END -> {
                val text = if (en) {
                    combine(
                        listOf("Good morning!", "Morning has arrived!", "Thanks for the night shift!", "Night shift complete!"),
                        listOf(
                            "Get some well-earned sleep and rest!",
                            "Have a peaceful, restful day ahead.",
                            "Sleep well and recharge.",
                            "Time for some much-deserved rest!"
                        ),
                        prefix = "🌙 "
                    )
                } else {
                    combine(
                        listOf("Hyvää huomenta!", "Aamu valkenee!", "Kiitos yövuorosta!", "Yövuoro takana!"),
                        listOf(
                            "Nyt ansaituille unille ja hyvää lepoa.",
                            "Rentouttavaa vapaata yövuoron päälle!",
                            "Nuku hyvin ja palaudu rauhassa.",
                            "Kiitos yön uurastuksesta — hyviä unia!"
                        ),
                        prefix = "🌙 "
                    )
                }
                GreetingPayload(text, GreetingTone.DEFAULT, extendedReadTime = false)
            }

            GreetingContext.NORMAL_OUT -> {
                val text = if (en) {
                    when (hour) {
                        in 11..16 -> combine(
                            listOf("Thanks for your shift!", "Shift wrapped up!", "Work done for now!", "Good afternoon!"),
                            listOf(
                                "Enjoy the rest of your day!",
                                "Have a great, relaxing afternoon!",
                                "Take it easy for the rest of the day.",
                                "Wishing you a pleasant afternoon!"
                            )
                        )
                        in 17..21 -> combine(
                            listOf("Good evening!", "Evening shift done!", "Thanks for today's shift!", "Shift complete!"),
                            listOf(
                                "Have a calm and relaxing evening!",
                                "Enjoy your evening off.",
                                "Unwind and have a lovely evening!",
                                "Wishing you a restful evening!"
                            )
                        )
                        else -> combine(
                            listOf("Good night!", "Thanks for the late shift!", "Shift complete!", "All wrapped up!"),
                            listOf(
                                "Sleep well and have a peaceful night!",
                                "Rest up and recharge overnight.",
                                "Wishing you a quiet, restful night!",
                                "Get some good rest!"
                            )
                        )
                    }
                } else {
                    when (hour) {
                        in 11..16 -> combine(
                            listOf("Kiitos työvuorosta!", "Vuoro paketissa!", "Työt tehty tältä erää!", "Hyvää iltapäivää!"),
                            listOf(
                                "Mukavaa ja rentoa loppupäivää!",
                                "Nauti loppupäivästä!",
                                "Hyvää palautumista iltapäivään.",
                                "Ota loppupäivä rennosti!"
                            )
                        )
                        in 17..21 -> combine(
                            listOf("Hyvää iltaa!", "Iltavuoro takana!", "Kiitos tästä vuorosta!", "Vuoro pulkassa!"),
                            listOf(
                                "Mukavaa ja rauhallista iltaa!",
                                "Rentouttavaa iltaa sinulle.",
                                "Nauti rauhallisesta illasta!",
                                "Hyvää lepoa illan päälle."
                            )
                        )
                        else -> combine(
                            listOf("Hyvää yötä!", "Kiitos myöhäisestä vuorosta!", "Työpäivä taputeltu!", "Vuoro paketissa!"),
                            listOf(
                                "Rauhallista yötä ja hyviä unia!",
                                "Mukavaa palautumista ja hyvää yötä.",
                                "Nuku hyvin!",
                                "Leppoisaa yötä sinulle."
                            )
                        )
                    }
                }
                GreetingPayload(text, GreetingTone.DEFAULT, extendedReadTime = false)
            }

            GreetingContext.LAST_BEFORE_VACATION -> {
                val text = if (en) {
                    combine(
                        inTimeOpenersEn,
                        listOf(
                            "Last shift before holiday — you've got this!",
                            "Just this shift left before vacation!",
                            "Have a great final shift before your time off!"
                        ),
                        prefix = "☀️ "
                    )
                } else {
                    combine(
                        inTimeOpenersFi,
                        listOf(
                            "Viimeinen vuoro ennen lomaa — tsemppiä!",
                            "Enää tämä vuoro, sitten alkaa loma!",
                            "Hyvää työvirettä viimeiseen vuoroon ennen lomaa!"
                        ),
                        prefix = "☀️ "
                    )
                }
                GreetingPayload(text, GreetingTone.SPECIAL, extendedReadTime = true)
            }

            GreetingContext.LAST_BEFORE_WEEKEND -> {
                val text = if (en) {
                    combine(
                        inTimeOpenersEn,
                        listOf(
                            "Free weekend waiting right after this shift!",
                            "Have a smooth shift — weekend off ahead!",
                            "Great shift ahead, then enjoy your weekend off!"
                        ),
                        prefix = "✨ "
                    )
                } else {
                    combine(
                        inTimeOpenersFi,
                        listOf(
                            "Tämän jälkeen kohti vapaata viikonloppua!",
                            "Hyvää työvirettä — viikonloppuvapaa häämöttää!",
                            "Sujuvaa vuoroa ja sitten viikonlopun viettoon!"
                        ),
                        prefix = "✨ "
                    )
                }
                GreetingPayload(text, GreetingTone.POSITIVE, extendedReadTime = false)
            }

            GreetingContext.NORMAL_IN -> {
                val text = if (en) {
                    val p2 = when (hour) {
                        in 4..9 -> listOf(
                            "Wishing you a smooth and steady morning shift.",
                            "Have a pleasant and productive shift!",
                            "Great energy for the morning ahead!",
                            "Have a calm and easy morning shift."
                        )
                        in 10..13 -> listOf(
                            "Have a smooth and steady day shift.",
                            "Wishing you a productive shift today!",
                            "Great energy for the day ahead!",
                            "Have a pleasant shift today!"
                        )
                        in 14..17 -> listOf(
                            "Wishing you a smooth evening shift!",
                            "Have a pleasant afternoon and evening shift.",
                            "Steady pace and great focus ahead!",
                            "Have a great shift today!"
                        )
                        in 18..21 -> listOf(
                            "Wishing you a calm and steady evening.",
                            "Have a great shift tonight!",
                            "Smooth sailing for the shift ahead!",
                            "Have a pleasant evening shift."
                        )
                        else -> listOf(
                            "Wishing you a calm and steady night shift!",
                            "Have a smooth night shift ahead.",
                            "Steady pace and peaceful hours tonight!",
                            "Have a great night shift!"
                        )
                    }
                    combine(inTimeOpenersEn, p2)
                } else {
                    val p2 = when (hour) {
                        in 4..9 -> listOf(
                            "Virkeää mieltä ja sujuvaa aamuvuoroa.",
                            "Mukavaa ja tasaista työvuoroa!",
                            "Hyvää työvirettä päivään!",
                            "Sujuvaa ja mukavaa aamuvuoroa."
                        )
                        in 10..13 -> listOf(
                            "Sujuvaa ja mukavaa työvuoroa.",
                            "Tsemppiä päivän vuoroon!",
                            "Hyvää työvirettä ja rauhallista tahtia.",
                            "Mukavaa ja sujuvaa vuoroa!"
                        )
                        in 14..17 -> listOf(
                            "Tsemppiä iltavuoroon ja hyvää työvirettä!",
                            "Sujuvaa ja mukavaa iltavuoroa.",
                            "Rauhallista ja tasaista iltavuoroa!",
                            "Hyvää virettä loppupäivän vuoroon."
                        )
                        in 18..21 -> listOf(
                            "Sujuvaa ja rauhallista vuoroa.",
                            "Hyvää virettä alkavaan vuoroon!",
                            "Tasaista ja mukavaa iltavuoroa.",
                            "Sujuvaa työtä iltaan!"
                        )
                        else -> listOf(
                            "Rauhallista yövuoroa ja hyvää virettä!",
                            "Sujuvaa ja tasaista yötä töihin.",
                            "Kyllä se siitä rullaa — mukavaa yövuoroa!",
                            "Tasaista ja leppoisaa yövuoroa."
                        )
                    }
                    combine(inTimeOpenersFi, p2)
                }
                GreetingPayload(text, GreetingTone.DEFAULT, extendedReadTime = false)
            }
        }
    }

    private fun resetToLoadingUi() {
        val accentColor = Color.parseColor(UiStyleHelper.accentHex(this))
        cardContainer.setAccentColorImmediate(accentColor)
        indicatorView.startLoading(accentColor)
        greetingText.animate().cancel()
        greetingText.alpha = 1f
        greetingText.scaleX = 1f
        greetingText.scaleY = 1f
        greetingText.visibility = View.VISIBLE
    }

    private fun showFinalState(
        title: String,
        subtitle: String,
        style: ResultStyle,
        closeDelayMs: Long = NORMAL_SUCCESS_CLOSE_MS
    ) {
        if (isCompleted || isFinishing || isDestroyed) return
        isCompleted = true
        cancelTimeout()

        val isSuccess = (style == ResultStyle.SUCCESS)
        when (style) {
            ResultStyle.SUCCESS -> UiStyleHelper.performStampSuccessHaptic(this)
            ResultStyle.INFO -> UiStyleHelper.performStampInfoHaptic(this)
            ResultStyle.WARNING, ResultStyle.ERROR -> UiStyleHelper.performStampErrorHaptic(this)
        }

        val (resolvedBg, resolvedStroke, resolvedFg) = when (style) {
            ResultStyle.SUCCESS -> UiStyleHelper.positiveColors(this)
            ResultStyle.INFO -> UiStyleHelper.infoColors(this)
            ResultStyle.WARNING -> UiStyleHelper.warningColors(this)
            ResultStyle.ERROR -> UiStyleHelper.negativeColors(this)
        }
        val barColorHex = when (style) {
            ResultStyle.SUCCESS -> if (UiStyleHelper.isLight(this)) "#16A34A" else "#22C55E"
            ResultStyle.INFO -> UiStyleHelper.accentHex(this)
            ResultStyle.WARNING -> "#F59E0B"
            ResultStyle.ERROR -> "#EF4444"
        }
        val targetAccentColor = Color.parseColor(barColorHex)
        cardContainer.animateAccentColor(targetAccentColor, durationMs = 340L)

        indicatorView.animateToResult(
            isSuccess = isSuccess,
            fillColor = Color.parseColor(resolvedBg),
            strokeColor = Color.parseColor(resolvedStroke),
            iconColor = Color.parseColor(resolvedFg)
        )

        if (style == ResultStyle.WARNING || style == ResultStyle.ERROR) {
            greetingText.animate().cancel()
            greetingText.animate()
                .alpha(0f)
                .setDuration(150L)
                .withEndAction {
                    greetingText.visibility = View.GONE
                    greetingText.alpha = 1f
                }
                .start()
        } else if (isSuccess && greetingText.visibility == View.VISIBLE) {
            styleGreetingBox(usePositiveStyle = true, animate = true)
        }

        animateTextSwap(titleText, title)
        animateTextSwap(statusText, subtitle)

        closeRunnable?.let { mainHandler.removeCallbacks(it) }
        val r = Runnable { finishCleanly() }
        closeRunnable = r
        mainHandler.postDelayed(r, closeDelayMs)
    }

    private fun finishCleanly() {
        if (isClosing) return
        isClosing = true
        cancelTimeout()
        indicatorView.stopAnimations()
        cardContainer.cancelAnimations()
        destroyHiddenWebView()
        if (isFinishing || isDestroyed) return

        val doFinish = {
            if (!isFinishing && !isDestroyed) {
                finish()
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                    overrideActivityTransition(OVERRIDE_TRANSITION_CLOSE, 0, 0)
                } else {
                    @Suppress("DEPRECATION")
                    overridePendingTransition(0, 0)
                }
            }
        }

        dimView.animate().cancel()
        cardContainer.animate().cancel()
        dimView.animate().alpha(0f).setDuration(170L).start()
        cardContainer.animate()
            .alpha(0f)
            .scaleX(0.94f)
            .scaleY(0.94f)
            .translationY(dp(12).toFloat())
            .setDuration(170L)
            .setInterpolator(AccelerateDecelerateInterpolator())
            .withEndAction { doFinish() }
            .start()
    }

    private fun scheduleTimeout(ms: Long = 22_000L) {
        cancelTimeout()
        val en = DemoModeHelper.isEnglish(this)
        val r = Runnable {
            showFinalState(
                title = if (en) "Timed out" else "Aikakatkaisu",
                subtitle = if (en) "Stamp could not be confirmed in time" else "Leimausta ei voitu vahvistaa ajoissa",
                style = ResultStyle.WARNING,
                closeDelayMs = 1900L
            )
        }
        timeoutRunnable = r
        mainHandler.postDelayed(r, ms)
    }

    private fun cancelTimeout() {
        timeoutRunnable?.let { mainHandler.removeCallbacks(it) }
        timeoutRunnable = null
        closeRunnable?.let { mainHandler.removeCallbacks(it) }
        closeRunnable = null
    }

    private fun successCloseDelayMs(): Long =
        if (currentGreetingExtendedRead) EXTENDED_SUCCESS_CLOSE_MS else NORMAL_SUCCESS_CLOSE_MS

    private fun processIntent(incoming: Intent?) {
        val notifId = incoming?.getIntExtra("NOTIF_ID", -1) ?: -1
        if (notifId > 0) {
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            nm.cancel(notifId)
        }

        val en = DemoModeHelper.isEnglish(this)

        val isEnding = incoming?.getBooleanExtra("IS_ENDING", false) ?: false
        val isTest = incoming?.getBooleanExtra("IS_TEST", false) ?: false
        val isPreviewOverlay = incoming?.getBooleanExtra("IS_PREVIEW_OVERLAY", false) ?: false
        val targetText = if (en) {
            if (isEnding) "Out" else "In"
        } else {
            if (isEnding) "Ulos" else "Sisään"
        }
        val actionTitle = if (en) {
            if (isPreviewOverlay) "Recording stamp" else if (isEnding) "Clocking out" else "Clocking in"
        } else {
            if (isPreviewOverlay) "Suoritetaan leimausta" else if (isEnding) "Leimataan ulos" else "Leimataan sisään"
        }

        val loadingAccentColor = Color.parseColor(UiStyleHelper.accentHex(this))
        cardContainer.setAccentColorImmediate(loadingAccentColor)
        indicatorView.startLoading(loadingAccentColor)
        titleText.text = actionTitle
        statusText.text = if (en) "Preparing connection…" else "Valmistellaan yhteyttä…"

        val finalGreeting = buildGreeting(isEnding)
        if (isPreviewOverlay) {
            val loadingGreeting = GreetingPayload(
                text = if (en) "Have a great workday!" else "Hyvää työpäivää!",
                tone = GreetingTone.DEFAULT,
                extendedReadTime = true
            )
            applyGreetingPayload(loadingGreeting, forceNeutralWhileLoading = true)
            activeJob = scope.launch {
                delay(520L)
                if (isCompleted) return@launch
                animateTextSwap(
                    statusText,
                    if (en) "Confirming stamp (test)…" else "Vahvistetaan leimausta (testi)…"
                )
                delay(680L)
                if (isCompleted) return@launch
                val nowTime = LocalTime.now().format(FMT_TIME)
                applyGreetingPayload(finalGreeting, forceNeutralWhileLoading = false)
                showFinalState(
                    title = if (en) "Stamp confirmed" else "Leimaus vahvistettu",
                    subtitle = if (en) "$targetText • at $nowTime (Test – not saved)" else "$targetText • klo $nowTime (Testi – ei tallennettu)",
                    style = ResultStyle.SUCCESS,
                    closeDelayMs = 2600L
                )
            }
            return
        }

        applyGreetingPayload(finalGreeting, forceNeutralWhileLoading = true)

        if (isTest) {
            statusText.text = if (en) "Test notification ($targetText)…" else "Testi-ilmoitus ($targetText)…"
            activeJob = scope.launch {
                delay(750L)
                showFinalState(
                    title = if (en) "Test notification ($targetText)" else "Testi-ilmoitus ($targetText)",
                    subtitle = if (en) "No actual stamp was recorded" else "Oikeaa leimausta ei suoritettu",
                    style = ResultStyle.SUCCESS,
                    closeDelayMs = EXTENDED_SUCCESS_CLOSE_MS
                )
            }
            return
        }

        if (DemoModeHelper.isDemoEnabled(this)) {
            handleDemoQuickStamp(wantIn = !isEnding, targetText = targetText)
            return
        }

        val baseUrl = UrlNormalizer.getSavedBaseUrl(this)
        if (baseUrl.isEmpty()) {
            showFinalState(
                title = if (en) "Credentials missing" else "Tunnukset puuttuvat",
                subtitle = if (en) "Check login in the app" else "Tarkista kirjautuminen sovelluksesta",
                style = ResultStyle.WARNING,
                closeDelayMs = 1900L
            )
            return
        }

        scheduleTimeout(22_000L)

        activeJob = scope.launch {
            val (hasCredentials, isBlocked) = withContext(Dispatchers.IO) {
                val u = SecureCredentialManager.getUsername(this@QuickStampActivity).orEmpty()
                val p = SecureCredentialManager.getPassword(this@QuickStampActivity).orEmpty()
                val blocked = if (u.isNotEmpty() && p.isNotEmpty()) {
                    BackgroundAuthHelper.isCredentialBlocked(this@QuickStampActivity)
                } else {
                    false
                }
                (u.isNotEmpty() && p.isNotEmpty()) to blocked
            }
            if (isCompleted) return@launch

            if (!hasCredentials) {
                showFinalState(
                    title = if (en) "Credentials missing" else "Tunnukset puuttuvat",
                    subtitle = if (en) "Check login in the app" else "Tarkista kirjautuminen sovelluksesta",
                    style = ResultStyle.WARNING,
                    closeDelayMs = 1900L
                )
                return@launch
            }

            if (isBlocked) {
                showFinalState(
                    title = if (en) "Login failed" else "Kirjautuminen epäonnistui",
                    subtitle = if (en) "Check username and password in Settings" else "Tarkista käyttäjätunnus ja salasana asetuksista",
                    style = ResultStyle.ERROR,
                    closeDelayMs = 1900L
                )
                return@launch
            }

            val wantIn = !isEnding
            val result = NumeronApiClient.performQuickStamp(
                context = this@QuickStampActivity,
                wantIn = wantIn,
                onStatusUpdate = { msg ->
                    runOnUiThread {
                        if (!isCompleted) statusText.text = msg
                    }
                }
            )
            if (isCompleted) return@launch

            when (result) {
                is StampSubmitResult.Success -> {
                    ShiftReminderReceiver.cancelActiveStampNotifications(this@QuickStampActivity)
                    ShiftWidgetProvider.updateAllWidgets(this@QuickStampActivity)
                    QuickStampTileService.requestTileUpdate(this@QuickStampActivity)
                    val nowTime = LocalTime.now().format(FMT_TIME)
                    showFinalState(
                        title = if (en) "Stamp confirmed" else "Leimaus vahvistettu",
                        subtitle = if (en) "$targetText • at $nowTime" else "$targetText • klo $nowTime",
                        style = ResultStyle.SUCCESS,
                        closeDelayMs = successCloseDelayMs()
                    )
                }
                is StampSubmitResult.AlreadyInDirection -> {
                    ShiftReminderReceiver.cancelActiveStampNotifications(this@QuickStampActivity)
                    showFinalState(
                        title = if (en) "Not stamped" else "Ei leimattu",
                        subtitle = if (en) "Already clocked $targetText" else "Olet jo leimannut tilaan: $targetText",
                        style = ResultStyle.INFO,
                        closeDelayMs = 1650L
                    )
                }
                is StampSubmitResult.ValidationRejected -> {
                    showFinalState(
                        title = if (en) "Stamp rejected" else "Leimausta ei hyväksytty",
                        subtitle = result.message,
                        style = ResultStyle.WARNING,
                        closeDelayMs = 2200L
                    )
                }
                is StampSubmitResult.Failed -> {
                    val blockedNow = if (result.fallbackToWebView) {
                        withContext(Dispatchers.IO) { BackgroundAuthHelper.isCredentialBlocked(this@QuickStampActivity) }
                    } else {
                        true
                    }
                    if (result.fallbackToWebView && !blockedNow) {
                        statusText.text = if (en) "Opening time stamping…" else "Avataan työaikaleimaus…"
                        startHiddenStampingWebView(baseUrl, wantIn = wantIn, targetText = targetText)
                    } else {
                        showFinalState(
                            title = if (en) "Stamp failed" else "Leimaus epäonnistui",
                            subtitle = result.message,
                            style = ResultStyle.ERROR,
                            closeDelayMs = 1900L
                        )
                    }
                }
            }
        }
    }

    private fun handleDemoQuickStamp(wantIn: Boolean, targetText: String) {
        val en = DemoModeHelper.isEnglish(this)
        statusText.text = if (en) "Recording demo stamp…" else "Suoritetaan demoleimaus…"
        activeJob = scope.launch {
            delay(550L)
            val prefs = getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            val currentlyIn = prefs.getBoolean("demo_stamped_in", false)
            if (wantIn != currentlyIn) {
                val nowTime = DemoModeHelper.recordDemoStamp(this@QuickStampActivity, wantIn)

                ShiftReminderReceiver.cancelActiveStampNotifications(this@QuickStampActivity)
                ShiftWidgetProvider.updateAllWidgets(this@QuickStampActivity)
                QuickStampTileService.requestTileUpdate(this@QuickStampActivity)

                showFinalState(
                    title = if (en) "Demo stamp confirmed" else "Demoleimaus vahvistettu",
                    subtitle = if (en) "$targetText • at $nowTime" else "$targetText • klo $nowTime",
                    style = ResultStyle.SUCCESS,
                    closeDelayMs = successCloseDelayMs()
                )
            } else {
                showFinalState(
                    title = if (en) "Not stamped" else "Ei leimattu",
                    subtitle = if (en) "Demo mode: Already clocked $targetText" else "Demotila: Olet jo tilassa $targetText",
                    style = ResultStyle.INFO,
                    closeDelayMs = 1650L
                )
            }
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun startHiddenStampingWebView(baseUrl: String, wantIn: Boolean, targetText: String) {
        destroyHiddenWebView()
        val en = DemoModeHelper.isEnglish(this)

        val wv = WebView(this).apply {
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.userAgentString = WebSettings.getDefaultUserAgent(this@QuickStampActivity)
        }
        webHolder.addView(wv, ViewGroup.LayoutParams(1, 1))
        hiddenWebView = wv
        wv.resumeTimers()
        wv.onResume()

        CookieManager.getInstance().setAcceptCookie(true)
        CookieManager.getInstance().setAcceptThirdPartyCookies(wv, true)

        var loginAttempted = false
        var stampClicked = false

        wv.webViewClient = object : WebViewClient() {

            override fun shouldInterceptRequest(
                view: WebView?,
                request: WebResourceRequest?
            ): WebResourceResponse? {
                val url = request?.url?.toString()?.lowercase()
                    ?: return super.shouldInterceptRequest(view, request)
                if (url.contains("amplitude") || url.contains("eligibility.") || url.endsWith(".css") || url.contains("/content/css/")) {
                    return WebResourceResponse("text/plain", "UTF-8", ByteArrayInputStream(ByteArray(0)))
                }
                return super.shouldInterceptRequest(view, request)
            }

            override fun onReceivedError(
                view: WebView?,
                request: WebResourceRequest?,
                error: WebResourceError?
            ) {
                super.onReceivedError(view, request, error)
                if (request?.isForMainFrame != true || isCompleted) return
                val code = error?.errorCode ?: 0
                if (code == -1 || code == WebViewClient.ERROR_UNKNOWN) return
                showFinalState(
                    title = if (en) "Connection error" else "Yhteysvirhe",
                    subtitle = if (en) "Network connection failed" else "Verkkoyhteys epäonnistui",
                    style = ResultStyle.ERROR,
                    closeDelayMs = 1800L
                )
            }

            override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                super.onPageStarted(view, url, favicon)
                if (url == null || isCompleted) return
                if (url.contains("/Login/Login", ignoreCase = true)) {
                    statusText.text = if (en) "Signing in…" else "Kirjaudutaan sisään…"
                } else if (url.contains("/WorktimeStamping", ignoreCase = true) && !stampClicked) {
                    statusText.text = if (en) "Checking stamp status…" else "Haetaan leimaustilaa…"
                }
            }

            override fun onPageFinished(view: WebView?, url: String?) {
                super.onPageFinished(view, url)
                if (url == null || isCompleted) return

                CookieManager.getInstance().flush()
                if (!url.contains("/Login/", ignoreCase = true)) {
                    SessionCookieStore.importFromWebViewCookieManager(this@QuickStampActivity, baseUrl)
                    getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                        .edit()
                        .putLong("last_valid_session_ms", System.currentTimeMillis())
                        .apply()
                }

                when {
                    url.contains("/Login/LogOff", ignoreCase = true) -> {
                        view?.loadUrl("$baseUrl/Login/Login")
                    }

                    url.contains("/Login/Login", ignoreCase = true) -> {
                        if (!loginAttempted) {
                            loginAttempted = true
                            statusText.text = if (en) "Confirming sign-in…" else "Vahvistetaan kirjautuminen…"
                            submitAutoLogin(view)
                        } else {
                            showFinalState(
                                title = if (en) "Login failed" else "Kirjautuminen epäonnistui",
                                subtitle = if (en) "Check username and password" else "Tarkista käyttäjätunnus ja salasana",
                                style = ResultStyle.ERROR,
                                closeDelayMs = 1900L
                            )
                        }
                    }

                    url.contains("/WorktimeStamping", ignoreCase = true) -> {
                        if (!stampClicked) {
                            triggerStampClick(view, baseUrl, wantIn, targetText, 0) {
                                stampClicked = true
                            }
                        }
                    }

                    else -> {
                        view?.loadUrl("$baseUrl/WorktimeStamping")
                    }
                }
            }
        }

        SessionCookieStore.syncToWebViewCookieManager(this, baseUrl) {
            wv.post {
                if (!isCompleted && hiddenWebView === wv) {
                    wv.loadUrl("$baseUrl/WorktimeStamping")
                }
            }
        }
    }

    private fun submitAutoLogin(view: WebView?, attempt: Int = 0) {
        if (view == null || isCompleted) return
        val userJson = JSONObject.quote(SecureCredentialManager.getUsername(this) ?: "")
        val passJson = JSONObject.quote(SecureCredentialManager.getPassword(this) ?: "")

        val js = """
            (function() {
                var u = document.getElementById('Username');
                var p = document.getElementById('Password');
                var f = document.getElementById('LoginForm');
                if (u && p && f) {
                    u.value = $userJson;
                    p.value = $passJson;
                    u.dispatchEvent(new Event('input', { bubbles: true }));
                    p.dispatchEvent(new Event('input', { bubbles: true }));
                    f.submit();
                    return 'SUBMITTED';
                }
                return 'WAITING';
            })();
        """.trimIndent()

        view.evaluateJavascript(js) { res ->
            if (res?.contains("WAITING") == true && attempt < 10 && !isCompleted) {
                mainHandler.postDelayed({ submitAutoLogin(view, attempt + 1) }, 250L)
            }
        }
    }

    private fun triggerStampClick(
        view: WebView?,
        baseUrl: String,
        wantIn: Boolean,
        targetText: String,
        attempt: Int,
        onClicked: () -> Unit
    ) {
        if (view == null || isCompleted) return
        val en = DemoModeHelper.isEnglish(this)

        view.evaluateJavascript(StampingWebHelper.buildClickStampJs(wantIn)) { rawResult ->
            if (isCompleted) return@evaluateJavascript
            val obj = StampingWebHelper.parseJsonResult(rawResult)
            val status = obj?.optString("status", "") ?: ""

            when {
                status == "CLICKED" -> {
                    onClicked()
                    val beforeDir = obj?.optString("dir", "") ?: ""
                    val beforeBtn = obj?.optString("btn", "") ?: ""
                    val beforeRow = obj?.optString("row", "") ?: ""
                    val beforeRowId = obj?.optString("rowId", "") ?: ""
                    statusText.text = if (en) "Sending stamp ($targetText)…" else "Lähetetään leimaus ($targetText)…"
                    verifyStampResult(view, baseUrl, wantIn, targetText, beforeDir, beforeBtn, beforeRow, beforeRowId, 0)
                }

                status == "WRONG_DIRECTION" -> {
                    showFinalState(
                        title = if (en) "Not stamped" else "Ei leimattu",
                        subtitle = if (en) "Already clocked $targetText" else "Olet jo leimannut tilaan: $targetText",
                        style = ResultStyle.INFO,
                        closeDelayMs = 1650L
                    )
                }

                status == "NO_BUTTON" && attempt < 12 -> {
                    mainHandler.postDelayed({
                        triggerStampClick(view, baseUrl, wantIn, targetText, attempt + 1, onClicked)
                    }, 250L)
                }

                else -> {
                    showFinalState(
                        title = if (en) "Stamp failed" else "Leimaus epäonnistui",
                        subtitle = if (en) "Stamp button not found on page" else "Leimauspainiketta ei löytynyt sivulta",
                        style = ResultStyle.ERROR,
                        closeDelayMs = 1800L
                    )
                }
            }
        }
    }

    private fun verifyStampResult(
        view: WebView?,
        baseUrl: String,
        wantIn: Boolean,
        targetText: String,
        beforeDir: String,
        beforeBtn: String,
        beforeRow: String,
        beforeRowId: String,
        checkAttempt: Int
    ) {
        if (view == null || isCompleted) return
        val en = DemoModeHelper.isEnglish(this)

        mainHandler.postDelayed({
            if (isCompleted || isFinishing || isDestroyed) return@postDelayed
            view.evaluateJavascript(StampingWebHelper.buildVerifyStampJs()) { rawResult ->
                if (isCompleted) return@evaluateJavascript
                val obj = StampingWebHelper.parseJsonResult(rawResult)
                val nowDir = obj?.optString("dir", "") ?: ""
                val nowBtn = obj?.optString("btn", "") ?: ""
                val nowRow = obj?.optString("row", "") ?: ""
                val nowRowId = obj?.optString("rowId", "") ?: ""
                val sessionExpired = obj?.optBoolean("expired", false) ?: false

                if (sessionExpired) {
                    if (!sessionRetried) {
                        sessionRetried = true
                        statusText.text = if (en) "Refreshing session…" else "Uusitaan istuntoa…"
                        getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                            .edit()
                            .putLong("last_valid_session_ms", 0L)
                            .apply()
                        activeJob?.cancel()
                        activeJob = scope.launch {
                            BackgroundAuthHelper.ensureAuthenticatedSession(
                                this@QuickStampActivity,
                                forceRefresh = true
                            )
                            if (!isCompleted && baseUrl.isNotEmpty()) {
                                startHiddenStampingWebView(baseUrl, wantIn, targetText)
                            }
                        }
                    } else {
                        showFinalState(
                            title = if (en) "Session expired" else "Istunto vanhentunut",
                            subtitle = if (en) "Open the app and check login" else "Avaa sovellus ja tarkista kirjautuminen",
                            style = ResultStyle.ERROR,
                            closeDelayMs = 1900L
                        )
                    }
                    return@evaluateJavascript
                }

                if (StampingWebHelper.isStampConfirmed(
                        wantIn = wantIn,
                        beforeDir = beforeDir,
                        beforeBtn = beforeBtn,
                        beforeRow = beforeRow,
                        beforeRowId = beforeRowId,
                        nowDir = nowDir,
                        nowBtn = nowBtn,
                        nowRow = nowRow,
                        nowRowId = nowRowId
                    )
                ) {
                    CookieManager.getInstance().flush()
                    SessionCookieStore.importFromWebViewCookieManager(this@QuickStampActivity, baseUrl)
                    ShiftReminderReceiver.cancelActiveStampNotifications(this@QuickStampActivity)
                    ShiftWidgetProvider.updateAllWidgets(this@QuickStampActivity)
                    QuickStampTileService.requestTileUpdate(this@QuickStampActivity)
                    val nowTime = LocalTime.now().format(FMT_TIME)
                    showFinalState(
                        title = if (en) "Stamp confirmed" else "Leimaus vahvistettu",
                        subtitle = if (en) "$targetText • at $nowTime" else "$targetText • klo $nowTime",
                        style = ResultStyle.SUCCESS,
                        closeDelayMs = successCloseDelayMs()
                    )
                } else if (checkAttempt < 25) {
                    if (checkAttempt == 2) {
                        statusText.text = if (en) "Confirming stamp…" else "Vahvistetaan leimausta…"
                    }
                    verifyStampResult(
                        view, baseUrl, wantIn, targetText, beforeDir, beforeBtn, beforeRow, beforeRowId, checkAttempt + 1
                    )
                } else {
                    showFinalState(
                        title = if (en) "Confirmation delayed" else "Vahvistus viivästyi",
                        subtitle = if (en) "Check stamp status in the app" else "Tarkista leimaustila sovelluksesta",
                        style = ResultStyle.WARNING,
                        closeDelayMs = 1900L
                    )
                }
            }
        }, 280L)
    }

    private fun destroyHiddenWebView() {
        try {
            hiddenWebView?.let { wv ->
                (wv.parent as? ViewGroup)?.removeView(wv)
                wv.stopLoading()
                wv.destroy()
            }
        } catch (_: Exception) {
        } finally {
            hiddenWebView = null
        }
    }

    override fun onDestroy() {
        isCompleted = true
        isClosing = true
        activeJob?.cancel()
        mainHandler.removeCallbacksAndMessages(null)
        cancelTimeout()
        if (::indicatorView.isInitialized) indicatorView.stopAnimations()
        if (::cardContainer.isInitialized) cardContainer.cancelAnimations()
        try {
            if (hiddenWebView != null) {
                CookieManager.getInstance().flush()
            }
        } catch (_: Exception) {
        }
        destroyHiddenWebView()
        scope.cancel()
        super.onDestroy()
    }
}
