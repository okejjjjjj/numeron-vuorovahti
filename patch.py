#!/usr/bin/env python3
# Numeron Vuorovahti - Idempotentti patch.py
# - Uudistaa QuickStampActivityn pikaleimausikkunan:
#   * Yläreunan värillinen korostuspalkki + kortin yläosan pehmeä valoheijastus + lasinen reunakiilto
#   * Oma Canvas-pohjainen latausympyrä, joka animoituu saumattomasti ✓ / ! -tilakuvakkeeksi
#   * Sulavat väri-, teksti-, tervehdys- ja sisään/ulos-animaatiot (+ Android 12+ taustasumennus)
# - Lisää Asetukset -> Ilmoitukset -välilehdelle "Testaa pikaleimausikkunaa" -napin,
#   joka esikatselee pikaleimausikkunan ja animaatiot tekemättä oikeaa leimausta
# - Huom: app/build.gradle.kts-versiota ei koroteta, koska .github/workflows/build.yml hoitaa sen

import re
import sys
from pathlib import Path


def find_file(filename: str) -> Path | None:
    candidates = [
        Path("app/src/main/java/fi/numeron/vuorovahti") / filename,
        Path("src/main/java/fi/numeron/vuorovahti") / filename,
        Path("app") / filename,
        Path(filename),
    ]
    for c in candidates:
        if c.exists():
            return c
    for p in Path(".").rglob(filename):
        if ".git" not in p.parts and "build" not in p.parts:
            return p
    return None


def read_text_keep_nl(path: Path) -> tuple[str, str]:
    raw = path.read_bytes().decode("utf-8")
    nl = "\r\n" if "\r\n" in raw else "\n"
    return raw.replace("\r\n", "\n"), nl


def write_text_keep_nl(path: Path, content: str, nl: str) -> None:
    out = content.replace("\r\n", "\n")
    if nl == "\r\n":
        out = out.replace("\n", "\r\n")
    path.write_bytes(out.encode("utf-8"))


def ensure_imports(text: str, imports: list[str]) -> str:
    missing = [imp for imp in imports if imp not in text]
    if not missing:
        return text
    matches = list(re.finditer(r"^import [^\n]+$", text, flags=re.MULTILINE))
    block = "\n".join(missing)
    if matches:
        last = matches[-1]
        return text[: last.end()] + "\n" + block + text[last.end() :]
    return block + "\n" + text


QSA_NEW_CLASSES_AND_FIELDS = """    private class GlowCardView(context: Context) : LinearLayout(context) {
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
    private var hiddenWebView: WebView? = null"""

QSA_OLD_FIELDS = """    private lateinit var dimView: View
    private lateinit var cardContainer: LinearLayout
    private lateinit var accentBar: View
    private lateinit var progressBar: ProgressBar
    private lateinit var statusBadge: TextView
    private lateinit var titleText: TextView
    private lateinit var statusText: TextView
    private lateinit var greetingText: TextView
    private lateinit var webHolder: FrameLayout
    private var hiddenWebView: WebView? = null"""

QSA_NEW_OVERLAY_AND_ANIM = """    private fun buildOverlayUi() {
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
    }"""

QSA_NEW_RESET_AND_FINAL = """    private fun resetToLoadingUi() {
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
    }"""

QSA_OLD_PROCESS_HEAD = """        val isEnding = incoming?.getBooleanExtra("IS_ENDING", false) ?: false
        val isTest = incoming?.getBooleanExtra("IS_TEST", false) ?: false
        val targetText = if (en) {
            if (isEnding) "Out" else "In"
        } else {
            if (isEnding) "Ulos" else "Sisään"
        }
        val actionTitle = if (en) {
            if (isEnding) "Clocking out" else "Clocking in"
        } else {
            if (isEnding) "Leimataan ulos" else "Leimataan sisään"
        }

        applyGreetingPayload(buildGreeting(isEnding))

        val dirColor = Color.parseColor(if (isEnding) "#EA580C" else "#16A34A")
        accentBar.setBackgroundColor(dirColor)
        titleText.text = actionTitle
        progressBar.indeterminateTintList = ColorStateList.valueOf(dirColor)

        if (isTest) {
            statusText.text = if (en) "Test notification ($targetText)…" else "Testi-ilmoitus ($targetText)…"
            activeJob = scope.launch {
                delay(650L)
                showFinalState(
                    title = if (en) "Test notification ($targetText)" else "Testi-ilmoitus ($targetText)",
                    subtitle = if (en) "No actual stamp was recorded" else "Oikeaa leimausta ei suoritettu",
                    style = ResultStyle.SUCCESS,
                    closeDelayMs = EXTENDED_SUCCESS_CLOSE_MS
                )
            }
            return
        }"""

QSA_NEW_PROCESS_HEAD = """        val isEnding = incoming?.getBooleanExtra("IS_ENDING", false) ?: false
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
        }"""


def patch_quick_stamp_activity(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    text = ensure_imports(
        text,
        [
            "import android.animation.ValueAnimator",
            "import android.graphics.Canvas",
            "import android.graphics.LinearGradient",
            "import android.graphics.Paint",
            "import android.graphics.Path",
            "import android.graphics.PathMeasure",
            "import android.graphics.RadialGradient",
            "import android.graphics.RectF",
            "import android.graphics.Shader",
            "import android.view.WindowManager",
            "import android.view.animation.AccelerateDecelerateInterpolator",
            "import android.view.animation.LinearInterpolator",
            "import androidx.core.graphics.ColorUtils",
        ],
    )

    if "private class GlowCardView(" not in text and QSA_OLD_FIELDS in text:
        text = text.replace(QSA_OLD_FIELDS, QSA_NEW_CLASSES_AND_FIELDS, 1)

    old_overlay_re = re.compile(
        r"    private fun buildOverlayUi\(\) \{[\s\S]*?\n    \}\n\n    private fun isVacationLeave\("
    )
    if "private fun animateTextSwap(" not in text and old_overlay_re.search(text):
        text = old_overlay_re.sub(QSA_NEW_OVERLAY_AND_ANIM + "\n\n    private fun isVacationLeave(", text, count=1)

    old_reset_final_re = re.compile(
        r"    private fun resetToLoadingUi\(\) \{[\s\S]*?\n    \}\n\n    private fun scheduleTimeout\("
    )
    if "indicatorView.animateToResult(" not in text and old_reset_final_re.search(text):
        text = old_reset_final_re.sub(QSA_NEW_RESET_AND_FINAL + "\n\n    private fun scheduleTimeout(", text, count=1)

    if "IS_PREVIEW_OVERLAY" not in text and QSA_OLD_PROCESS_HEAD in text:
        text = text.replace(QSA_OLD_PROCESS_HEAD, QSA_NEW_PROCESS_HEAD, 1)

    old_destroy = "        cancelTimeout()\n        try {"
    new_destroy = "        cancelTimeout()\n        if (::indicatorView.isInitialized) indicatorView.stopAnimations()\n        if (::cardContainer.isInitialized) cardContainer.cancelAnimations()\n        try {"
    if "::indicatorView.isInitialized" not in text and old_destroy in text:
        text = text.replace(old_destroy, new_destroy, 1)

    if "ProgressBar" not in "\n".join(l for l in text.splitlines() if not l.startswith("import ")):
        text = text.replace("import android.widget.ProgressBar\n", "")
    if "ColorStateList" not in "\n".join(l for l in text.splitlines() if not l.startswith("import ")):
        text = text.replace("import android.content.res.ColorStateList\n", "")

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] QuickStampActivity.kt: heijastava kortti, animoitu latausympyrä, sulavat siirtymät ja testiesikatselu")
        return True
    print("  [OK - jo sovellettu] QuickStampActivity.kt")
    return False


def patch_settings_dialog_helper(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    old_btn_add = """        val btnTestNotif = Button(context).apply {
            text = if (en) "Send test notification" else "Lähetä testi-ilmoitus"
            styleButton(this, themeBtnHex, themeBorderHex, themeTextPrimary)
        }
        actionCard.addView(btnTestNotif)"""

    new_btn_add = """        val btnTestNotif = Button(context).apply {
            text = if (en) "Send test notification" else "Lähetä testi-ilmoitus"
            styleButton(this, themeBtnHex, themeBorderHex, themeTextPrimary)
        }
        actionCard.addView(btnTestNotif)

        val btnTestQuickStamp = Button(context).apply {
            text = if (en) "Test quick stamp window" else "Testaa pikaleimausikkunaa"
            styleButton(this, themeInfoBg, themeInfoBd, themeInfoFg)
        }
        actionCard.addView(btnTestQuickStamp)"""

    if "val btnTestQuickStamp =" not in text and old_btn_add in text:
        text = text.replace(old_btn_add, new_btn_add, 1)

    old_btn_click = """        btnTestNotif.setOnClickListener {
            val testMins = (editReminder.text.toString().toIntOrNull()
                ?: prefs.getInt("reminder_minutes", 30)).coerceIn(1, 240)
            onTestNotification(testMins)
        }"""

    new_btn_click = """        btnTestNotif.setOnClickListener {
            val testMins = (editReminder.text.toString().toIntOrNull()
                ?: prefs.getInt("reminder_minutes", 30)).coerceIn(1, 240)
            onTestNotification(testMins)
        }
        var nextPreviewIsEnding = true
        btnTestQuickStamp.setOnClickListener {
            UiStyleHelper.performTickHaptic(it)
            val previewIntent = Intent(context, QuickStampActivity::class.java).apply {
                putExtra("IS_TEST", true)
                putExtra("IS_PREVIEW_OVERLAY", true)
                putExtra("IS_ENDING", nextPreviewIsEnding)
            }
            nextPreviewIsEnding = !nextPreviewIsEnding
            if (context !is Activity) {
                previewIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(previewIntent)
        }"""

    if "btnTestQuickStamp.setOnClickListener" not in text and old_btn_click in text:
        text = text.replace(old_btn_click, new_btn_click, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] SettingsDialogHelper.kt: lisätty pikaleimausikkunan testausnappi (ei tee oikeaa leimausta)")
        return True
    print("  [OK - jo sovellettu] SettingsDialogHelper.kt")
    return False


def main() -> int:
    changed = 0
    for fname, fn in [
        ("QuickStampActivity.kt", patch_quick_stamp_activity),
        ("SettingsDialogHelper.kt", patch_settings_dialog_helper),
    ]:
        p = find_file(fname)
        if p is not None:
            print(f"Käsitellään: {p}")
            if fn(p):
                changed += 1
        else:
            print(f"  [VIRHE] Tiedostoa ei löytynyt: {fname}")
            return 1

    print(f"\nValmis! Muokattuja tiedostoja: {changed}.")
    print("Huom: app/build.gradle.kts-versiota ei korotettu, koska build.yml hoitaa versionkorotuksen.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
