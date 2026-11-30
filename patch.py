#!/usr/bin/env python3
"""
Numeron Vuorovahti (V2-with-light-theme) – Hienovaraiset mikropalautteet ja viimeistelyanimaatiot:
- UiStyleHelper.kt:
  * Lisää performTickHaptic() (kevyt CLOCK_TICK-haptiikka) ja animateRefreshSpin() (360° päivitysikonin pyörähdys)
  * Lisää uudelleenkäytettävän SlidingSegmentBar-komponentin (~155 ms liukuva valintapilleri, vaalea/tumma/AMOLED)
- NativeStampView.kt:
  * Päivitysikonin 360° pyörähdys + haptiikka
  * Rauhallisesti sykkivä piste "Töissä"-tilapillerissä (siivoutuu irrotettaessa / vuoron päättyessä)
  * Pehmeä värisiirtymä leimausnapille (vihreä <-> punainen <-> tehty) sekä haptiikka lisäasetusvalikkoon
- NativeShiftsView.kt:
  * Päivitysikonin 360° pyörähdys + kevyt haptiikka kuukauden vaihdossa (nuolet, Tänään, vaakapyyhkäisy)
- NativeRequestsView.kt:
  * Päivitysikonin 360° pyörähdys + liukuva valintapilleri suodatinpalkkiin ja kevyt haptiikka
- SettingsDialogHelper.kt:
  * Liukuva valintapilleri välilehtipalkkiin ja teemavalitsimeen
  * Kevyt haptiikka välilehtiin, teemavalintaan, vipuihin ja väripallovalitsimeen (+ pehmeä valintaskaala)
- app/build.gradle.kts:
  * Nostaa versionCode +1 ja versionName +1 vain tiedostojen muuttuessa (idempotentti)
"""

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
    newline = "\r\n" if "\r\n" in raw else "\n"
    return raw.replace("\r\n", "\n"), newline


def write_text_keep_nl(path: Path, content: str, newline: str) -> None:
    normalized = content.replace("\r\n", "\n")
    if newline == "\r\n":
        normalized = normalized.replace("\n", "\r\n")
    path.write_bytes(normalized.encode("utf-8"))


def replace_once(content: str, old: str, new: str, label: str) -> str:
    if new in content:
        print(f"  [OK - jo sovellettu] {label}")
        return content
    if old in content:
        print(f"  [PÄIVITETTY] {label}")
        return content.replace(old, new, 1)
    print(f"  [VAROITUS - kohdetta ei löytynyt] {label}")
    return content


def patch_ui_style_helper(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    old_shader_imp = "import android.graphics.Shader\n"
    new_shader_imp = "import android.graphics.Shader\nimport android.graphics.Typeface\n"
    if "import android.graphics.Typeface\n" not in text:
        text = replace_once(text, old_shader_imp, new_shader_imp, "UiStyleHelper: Typeface-import")
    else:
        print("  [OK - jo sovellettu] UiStyleHelper: Typeface-import")

    old_grav_imp = "import android.view.Gravity\n"
    new_grav_imp = "import android.view.Gravity\nimport android.view.HapticFeedbackConstants\n"
    if "import android.view.HapticFeedbackConstants\n" not in text:
        text = replace_once(text, old_grav_imp, new_grav_imp, "UiStyleHelper: HapticFeedbackConstants-import")
    else:
        print("  [OK - jo sovellettu] UiStyleHelper: HapticFeedbackConstants-import")

    old_frame_imp = "import android.widget.FrameLayout\n"
    new_frame_imp = "import android.widget.Button\nimport android.widget.FrameLayout\n"
    if "import android.widget.Button\n" not in text:
        text = replace_once(text, old_frame_imp, new_frame_imp, "UiStyleHelper: Button-import")
    else:
        print("  [OK - jo sovellettu] UiStyleHelper: Button-import")

    old_press_scale = """    @SuppressLint("ClickableViewAccessibility")
    fun attachPressScale(view: View) {"""

    new_micro_helpers = """    fun performTickHaptic(view: View) {
        try {
            view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
        } catch (_: Exception) {
        }
    }

    fun animateRefreshSpin(view: View) {
        performTickHaptic(view)
        view.animate().cancel()
        val startRot = view.rotation % 360f
        view.rotation = startRot
        view.animate()
            .rotation(startRot + 360f)
            .setDuration(440L)
            .setInterpolator(DecelerateInterpolator())
            .withEndAction { view.rotation = 0f }
            .start()
    }

    class SlidingSegmentBar(
        context: Context,
        paddingDp: Int = 3
    ) : FrameLayout(context) {
        private val indicatorView = View(context).apply {
            background = gradientRoundedBg(
                context = context,
                startHex = "#2090D8",
                endHex = "#1675B5",
                radiusDp = 9f,
                orientation = GradientDrawable.Orientation.TOP_BOTTOM,
                strokeHex = null
            )
            visibility = View.INVISIBLE
        }
        private val buttonRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
        }
        private val buttons = mutableListOf<Button>()
        private var selectedIndex: Int = 0
        private var isIndicatorPlaced: Boolean = false

        init {
            val pad = dp(context, paddingDp)
            setPadding(pad, pad, pad, pad)
            clipChildren = false
            clipToPadding = false
            addView(
                indicatorView,
                LayoutParams(0, LayoutParams.WRAP_CONTENT, Gravity.START or Gravity.CENTER_VERTICAL)
            )
            addView(
                buttonRow,
                LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT)
            )
            buttonRow.addOnLayoutChangeListener { _, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom ->
                val boundsChanged = left != oldLeft || top != oldTop || right != oldRight || bottom != oldBottom
                if (!isIndicatorPlaced || boundsChanged) {
                    positionIndicator(animate = false)
                }
            }
        }

        fun addSegmentButton(btn: Button, heightDp: Int = 34) {
            btn.background = rippleTransparentBg(context, 9f)
            btn.stateListAnimator = null
            btn.elevation = 0f
            buttons.add(btn)
            buttonRow.addView(btn, LinearLayout.LayoutParams(0, dp(context, heightDp), 1f))
            updateButtonTextStyles()
        }

        fun applyTheme(fillHex: String) {
            background = hairlineBg(context, fillHex, 12f)
            updateButtonTextStyles()
        }

        fun selectIndex(index: Int, animate: Boolean = true) {
            if (buttons.isEmpty()) return
            selectedIndex = index.coerceIn(0, buttons.lastIndex)
            updateButtonTextStyles()
            positionIndicator(animate = animate && isIndicatorPlaced && buttonRow.width > 0)
        }

        private fun updateButtonTextStyles() {
            val mutedColor = Color.parseColor(textMutedHex(context))
            for (i in buttons.indices) {
                val active = (i == selectedIndex)
                val b = buttons[i]
                b.setTextColor(if (active) Color.WHITE else mutedColor)
                b.setTypeface(null, if (active) Typeface.BOLD else Typeface.NORMAL)
            }
        }

        private fun positionIndicator(animate: Boolean) {
            val target = buttons.getOrNull(selectedIndex) ?: return
            val w = target.width
            val h = target.height
            if (w <= 0 || h <= 0) return

            val lp = indicatorView.layoutParams as LayoutParams
            if (lp.width != w || lp.height != h) {
                lp.width = w
                lp.height = h
                indicatorView.layoutParams = lp
            }
            if (indicatorView.visibility != View.VISIBLE) {
                indicatorView.visibility = View.VISIBLE
            }
            val targetX = target.left.toFloat()
            indicatorView.animate().cancel()
            if (animate) {
                indicatorView.animate()
                    .translationX(targetX)
                    .setDuration(155L)
                    .setInterpolator(DecelerateInterpolator())
                    .start()
            } else {
                indicatorView.translationX = targetX
            }
            isIndicatorPlaced = true
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    fun attachPressScale(view: View) {"""

    text = replace_once(text, old_press_scale, new_micro_helpers, "UiStyleHelper: performTickHaptic, animateRefreshSpin & SlidingSegmentBar")

    if text != orig:
        write_text_keep_nl(path, text, nl)
        return True
    return False


def patch_native_stamp_view(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    # 1. Importit animaatioille ja väriblendaukselle
    old_ctx_imp = "import android.content.Context\n"
    new_ctx_imp = (
        "import android.animation.Animator\n"
        "import android.animation.AnimatorListenerAdapter\n"
        "import android.animation.ObjectAnimator\n"
        "import android.animation.PropertyValuesHolder\n"
        "import android.animation.ValueAnimator\n"
        "import android.content.Context\n"
    )
    if "import android.animation.ObjectAnimator\n" not in text:
        text = replace_once(text, old_ctx_imp, new_ctx_imp, "NativeStampView: Animator-importit")
    else:
        print("  [OK - jo sovellettu] NativeStampView: Animator-importit")

    old_gd_imp = "import android.graphics.drawable.GradientDrawable\n"
    new_gd_imp = (
        "import android.graphics.drawable.GradientDrawable\n"
        "import android.graphics.drawable.RippleDrawable\n"
    )
    if "import android.graphics.drawable.RippleDrawable\n" not in text:
        text = replace_once(text, old_gd_imp, new_gd_imp, "NativeStampView: RippleDrawable-import")
    else:
        print("  [OK - jo sovellettu] NativeStampView: RippleDrawable-import")

    old_view_imp = "import android.view.View\n"
    new_view_imp = (
        "import android.view.View\n"
        "import android.view.animation.AccelerateDecelerateInterpolator\n"
        "import android.view.animation.DecelerateInterpolator\n"
    )
    if "import android.view.animation.AccelerateDecelerateInterpolator\n" not in text:
        text = replace_once(text, old_view_imp, new_view_imp, "NativeStampView: Interpolator-importit")
    else:
        print("  [OK - jo sovellettu] NativeStampView: Interpolator-importit")

    old_srl_imp = "import androidx.swiperefreshlayout.widget.SwipeRefreshLayout\n"
    new_srl_imp = (
        "import androidx.core.graphics.ColorUtils\n"
        "import androidx.swiperefreshlayout.widget.SwipeRefreshLayout\n"
    )
    if "import androidx.core.graphics.ColorUtils\n" not in text:
        text = replace_once(text, old_srl_imp, new_srl_imp, "NativeStampView: ColorUtils-import")
    else:
        print("  [OK - jo sovellettu] NativeStampView: ColorUtils-import")

    # 2. Jäsenmuuttujat sykkivälle pisteelle ja leimausnapin värisiirtymälle
    old_working_field = "    private val txtWorkingPill: TextView\n"
    new_working_fields = (
        "    private val workingPillBox: LinearLayout\n"
        "    private val workingPulseDot: View\n"
        "    private val txtWorkingPill: TextView\n"
        "    private var workingDotAnimator: ObjectAnimator? = null\n"
        "    private var punchColorAnimator: ValueAnimator? = null\n"
        "    private var lastPunchVisualMode: String? = null\n"
        "    private var lastPunchColors: Pair<Int, Int>? = null\n"
    )
    if "private val workingPillBox: LinearLayout" not in text:
        text = replace_once(text, old_working_field, new_working_fields, "NativeStampView: workingPillBox, workingPulseDot & punchColorAnimator -kentät")
    else:
        print("  [OK - jo sovellettu] NativeStampView: workingPillBox, workingPulseDot & punchColorAnimator -kentät")

    # 3. Päivitysikonin pyörähdys + sykkivän pisteen pillerirakenne
    old_refresh_and_pill = """        btnRefresh = ImageButton(context).apply {
            scaleType = ImageView.ScaleType.CENTER
            setPadding(0, 0, 0, 0)
            contentDescription = "Päivitä"
            setOnClickListener { loadState(forceNetwork = true, fromSwipe = false) }
        }
        todayTopRow.addView(btnRefresh, LayoutParams(dp(34), dp(34)))

        todayCard.addView(todayTopRow, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

        txtWorkingPill = TextView(context).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            setTypeface(null, Typeface.BOLD)
            setPadding(dp(12), dp(5), dp(12), dp(5))
            visibility = View.GONE
            UiStyleHelper.applyTabularNums(this)
        }
        todayCard.addView(
            txtWorkingPill,
            LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(8)
                bottomMargin = dp(2)
            }
        )"""

    new_refresh_and_pill = """        btnRefresh = ImageButton(context).apply {
            scaleType = ImageView.ScaleType.CENTER
            setPadding(0, 0, 0, 0)
            contentDescription = "Päivitä"
            setOnClickListener {
                UiStyleHelper.animateRefreshSpin(it)
                loadState(forceNetwork = true, fromSwipe = false)
            }
        }
        todayTopRow.addView(btnRefresh, LayoutParams(dp(34), dp(34)))

        todayCard.addView(todayTopRow, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

        workingPillBox = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(11), dp(5), dp(12), dp(5))
            visibility = View.GONE
        }
        workingPulseDot = View(context).apply {
            visibility = View.GONE
        }
        workingPillBox.addView(
            workingPulseDot,
            LayoutParams(dp(8), dp(8)).apply {
                marginEnd = dp(7)
            }
        )
        txtWorkingPill = TextView(context).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            setTypeface(null, Typeface.BOLD)
            UiStyleHelper.applyTabularNums(this)
        }
        workingPillBox.addView(txtWorkingPill, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT))
        todayCard.addView(
            workingPillBox,
            LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(8)
                bottomMargin = dp(2)
            }
        )"""

    text = replace_once(text, old_refresh_and_pill, new_refresh_and_pill, "NativeStampView: päivityspyörähdys + sykkivä Töissä-pilleri")

    # 4. Haptiikka lisäasetusten avaukseen
    old_opt_click = """            setOnClickListener {
                try {
                    TransitionManager.beginDelayedTransition("""
    new_opt_click = """            setOnClickListener {
                UiStyleHelper.performTickHaptic(it)
                try {
                    TransitionManager.beginDelayedTransition("""
    text = replace_once(text, old_opt_click, new_opt_click, "NativeStampView: btnOptionsToggle haptiikka")

    # 5. Animaatioiden elinkaari onAttachedToWindow / onDetachedFromWindow
    old_lifecycle = """    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        tickerHandler.removeCallbacks(liveDurationRunnable)
        tickerHandler.postDelayed(liveDurationRunnable, 30_000L)
    }

    override fun onDetachedFromWindow() {
        tickerHandler.removeCallbacks(liveDurationRunnable)
        loadJob?.cancel()
        moreStampsJob?.cancel()
        super.onDetachedFromWindow()
    }"""

    new_lifecycle = """    private fun startWorkingDotPulse() {
        if (workingDotAnimator?.isRunning == true) return
        workingDotAnimator?.cancel()
        workingPulseDot.alpha = 1f
        workingPulseDot.scaleX = 1f
        workingPulseDot.scaleY = 1f
        workingDotAnimator = ObjectAnimator.ofPropertyValuesHolder(
            workingPulseDot,
            PropertyValuesHolder.ofFloat(View.ALPHA, 1f, 0.28f),
            PropertyValuesHolder.ofFloat(View.SCALE_X, 1f, 0.78f),
            PropertyValuesHolder.ofFloat(View.SCALE_Y, 1f, 0.78f)
        ).apply {
            duration = 1150L
            repeatCount = ValueAnimator.INFINITE
            repeatMode = ValueAnimator.REVERSE
            interpolator = AccelerateDecelerateInterpolator()
            start()
        }
    }

    private fun stopWorkingDotPulse() {
        workingDotAnimator?.cancel()
        workingDotAnimator = null
        workingPulseDot.alpha = 1f
        workingPulseDot.scaleX = 1f
        workingPulseDot.scaleY = 1f
    }

    private fun applyPunchButtonStyle(
        mode: String,
        startColor: Int,
        endColor: Int,
        textColor: Int,
        rippleHex: String,
        strokeHex: String?,
        finalDrawable: android.graphics.drawable.Drawable
    ) {
        btnPunch.setTextColor(textColor)
        val prevMode = lastPunchVisualMode
        val prevColors = lastPunchColors
        lastPunchVisualMode = mode
        lastPunchColors = startColor to endColor
        punchColorAnimator?.cancel()
        punchColorAnimator = null

        if (prevMode != null && prevMode != mode && prevColors != null && isAttachedToWindow) {
            val radiusPx = UiStyleHelper.dpF(context, 12f)
            val strokeCol = strokeHex?.takeIf { it.isNotEmpty() }?.let { Color.parseColor(it) }
            val animGrad = GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(prevColors.first, prevColors.second)
            ).apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = radiusPx
                if (strokeCol != null) setStroke(1, strokeCol)
            }
            val mask = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = radiusPx
                setColor(Color.WHITE)
            }
            btnPunch.background = RippleDrawable(ColorStateList.valueOf(Color.parseColor(rippleHex)), animGrad, mask)

            var cancelled = false
            punchColorAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
                duration = 260L
                interpolator = DecelerateInterpolator()
                addUpdateListener { va ->
                    val f = va.animatedFraction
                    animGrad.colors = intArrayOf(
                        ColorUtils.blendARGB(prevColors.first, startColor, f),
                        ColorUtils.blendARGB(prevColors.second, endColor, f)
                    )
                }
                addListener(object : AnimatorListenerAdapter() {
                    override fun onAnimationCancel(animation: Animator) {
                        cancelled = true
                    }
                    override fun onAnimationEnd(animation: Animator) {
                        punchColorAnimator = null
                        if (!cancelled) {
                            btnPunch.background = finalDrawable
                        }
                    }
                })
                start()
            }
        } else {
            btnPunch.background = finalDrawable
        }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        tickerHandler.removeCallbacks(liveDurationRunnable)
        tickerHandler.postDelayed(liveDurationRunnable, 30_000L)
        if (workingPillBox.visibility == View.VISIBLE && workingPulseDot.visibility == View.VISIBLE) {
            startWorkingDotPulse()
        }
    }

    override fun onDetachedFromWindow() {
        tickerHandler.removeCallbacks(liveDurationRunnable)
        stopWorkingDotPulse()
        punchColorAnimator?.cancel()
        punchColorAnimator = null
        loadJob?.cancel()
        moreStampsJob?.cancel()
        super.onDetachedFromWindow()
    }"""

    text = replace_once(text, old_lifecycle, new_lifecycle, "NativeStampView: pulssianimaatio, värisiirtymä ja elinkaaren siivous")

    # 6. Päivitä baseUrl.isBlank() piilottamaan workingPillBox ja pysäyttämään pulssin
    old_blank_pill = """            txtWorkingPill.visibility = View.GONE
            shiftProgressContainer.visibility = View.GONE"""
    new_blank_pill = """            workingPillBox.visibility = View.GONE
            workingPulseDot.visibility = View.GONE
            stopWorkingDotPulse()
            shiftProgressContainer.visibility = View.GONE"""
    text = replace_once(text, old_blank_pill, new_blank_pill, "NativeStampView: tyhjän organisaation tilapilleri")

    old_blank_btn = """            btnPunch.isEnabled = true
            btnPunch.setTextColor(Color.WHITE)
            btnPunch.text = if (en) "Open Settings" else "Avaa asetukset"
            btnPunch.background = UiStyleHelper.rippleGradientRoundedBg(context, "#2090D8", "#1675B5", 12f)"""
    new_blank_btn = """            btnPunch.isEnabled = true
            btnPunch.text = if (en) "Open Settings" else "Avaa asetukset"
            applyPunchButtonStyle(
                mode = "SETTINGS",
                startColor = Color.parseColor("#2090D8"),
                endColor = Color.parseColor("#1675B5"),
                textColor = Color.WHITE,
                rippleHex = "#44FFFFFF",
                strokeHex = "#26FFFFFF",
                finalDrawable = UiStyleHelper.rippleGradientRoundedBg(context, "#2090D8", "#1675B5", 12f)
            )"""
    text = replace_once(text, old_blank_btn, new_blank_btn, "NativeStampView: Open Settings -napin tila")

    # 7. Pehmeä värisiirtymä btnPunch-painikkeelle renderState()-metodissa
    old_render_punch = """        val isLightTheme = UiStyleHelper.isLight(context)
        val stampCardHex = UiStyleHelper.cardHex(context)
        if (isOutNext) {
            btnPunch.setTextColor(Color.WHITE)
            btnPunch.background = UiStyleHelper.rippleGradientRoundedBg(context, "#DC2626", "#B91C1C", 12f)
            stampCard.background = UiStyleHelper.cardCornerAccentBg(
                context = context,
                fillHex = stampCardHex,
                radiusDp = 16f,
                accentHex = if (isLightTheme) "#DC2626" else "#F87171",
                strong = true
            )
        } else if (completed != null) {
            val (_, posBorder, _) = UiStyleHelper.positiveColors(context)
            btnPunch.setTextColor(Color.parseColor(UiStyleHelper.textSecondaryHex(context)))
            btnPunch.background = UiStyleHelper.rippleHairlineBg(
                context,
                UiStyleHelper.headerCellHex(context),
                12f,
                "#3322C55E",
                posBorder
            )
            stampCard.background = UiStyleHelper.cardCornerAccentBg(
                context = context,
                fillHex = stampCardHex,
                radiusDp = 16f,
                accentHex = UiStyleHelper.accentHex(context),
                strong = false
            )
        } else {
            btnPunch.setTextColor(Color.WHITE)
            btnPunch.background = UiStyleHelper.rippleGradientRoundedBg(context, "#16A34A", "#15803D", 12f)
            stampCard.background = UiStyleHelper.cardCornerAccentBg(
                context = context,
                fillHex = stampCardHex,
                radiusDp = 16f,
                accentHex = if (isLightTheme) "#16A34A" else "#22C55E",
                strong = true
            )
        }"""

    new_render_punch = """        val isLightTheme = UiStyleHelper.isLight(context)
        val stampCardHex = UiStyleHelper.cardHex(context)
        if (isOutNext) {
            applyPunchButtonStyle(
                mode = "OUT",
                startColor = Color.parseColor("#DC2626"),
                endColor = Color.parseColor("#B91C1C"),
                textColor = Color.WHITE,
                rippleHex = "#44FFFFFF",
                strokeHex = "#26FFFFFF",
                finalDrawable = UiStyleHelper.rippleGradientRoundedBg(context, "#DC2626", "#B91C1C", 12f)
            )
            stampCard.background = UiStyleHelper.cardCornerAccentBg(
                context = context,
                fillHex = stampCardHex,
                radiusDp = 16f,
                accentHex = if (isLightTheme) "#DC2626" else "#F87171",
                strong = true
            )
        } else if (completed != null) {
            val (_, posBorder, _) = UiStyleHelper.positiveColors(context)
            val neutralColor = Color.parseColor(UiStyleHelper.headerCellHex(context))
            applyPunchButtonStyle(
                mode = "DONE",
                startColor = neutralColor,
                endColor = neutralColor,
                textColor = Color.parseColor(UiStyleHelper.textSecondaryHex(context)),
                rippleHex = "#3322C55E",
                strokeHex = posBorder,
                finalDrawable = UiStyleHelper.rippleHairlineBg(
                    context,
                    UiStyleHelper.headerCellHex(context),
                    12f,
                    "#3322C55E",
                    posBorder
                )
            )
            stampCard.background = UiStyleHelper.cardCornerAccentBg(
                context = context,
                fillHex = stampCardHex,
                radiusDp = 16f,
                accentHex = UiStyleHelper.accentHex(context),
                strong = false
            )
        } else {
            applyPunchButtonStyle(
                mode = "IN",
                startColor = Color.parseColor("#16A34A"),
                endColor = Color.parseColor("#15803D"),
                textColor = Color.WHITE,
                rippleHex = "#44FFFFFF",
                strokeHex = "#26FFFFFF",
                finalDrawable = UiStyleHelper.rippleGradientRoundedBg(context, "#16A34A", "#15803D", 12f)
            )
            stampCard.background = UiStyleHelper.cardCornerAccentBg(
                context = context,
                fillHex = stampCardHex,
                radiusDp = 16f,
                accentHex = if (isLightTheme) "#16A34A" else "#22C55E",
                strong = true
            )
        }"""

    text = replace_once(text, old_render_punch, new_render_punch, "NativeStampView.renderState: pehmeä leimausnapin värisiirtymä")

    # 8. Päivitä updateWorkingStatusPill() käyttämään sykkivää pistettä
    old_working_pill_fn = """    private fun updateWorkingStatusPill(completedOverride: CompletedShiftInfo? = null) {
        val state = currentState
        if (state == null) {
            txtWorkingPill.visibility = View.GONE
            shiftProgressContainer.visibility = View.GONE
            return
        }
        val en = DemoModeHelper.isEnglish(context)

        if (!state.nextDirection.equals("OUT", ignoreCase = true)) {
            shiftProgressContainer.visibility = View.GONE
            val completed = completedOverride ?: detectCompletedShiftToday(state)
            if (completed != null) {
                val inStr = completed.inDt.format(FMT_TIME)
                val outStr = completed.outDt.format(FMT_TIME)
                val durStr = formatDurationCompact(completed.actualMinutes, en)
                val deltaPart = completed.deltaMinutes?.takeIf { it != 0L }?.let { d ->
                    val sign = if (d > 0L) "+" else "−"
                    val dStr = formatDurationCompact(abs(d), en)
                    ", $sign$dStr"
                }.orEmpty()
                val label = when {
                    completed.isNightShift -> if (en) "✓ Night shift done" else "✓ Yövuoro tehty"
                    else -> if (en) "✓ Shift done" else "✓ Vuoro tehty"
                }
                val (posBg, posBd, posFg) = UiStyleHelper.positiveColors(context)
                txtWorkingPill.setTextColor(Color.parseColor(posFg))
                txtWorkingPill.background = UiStyleHelper.hairlineBg(context, posBg, 99f, posBd)
                txtWorkingPill.text = "$label • $inStr–$outStr ($durStr$deltaPart)"
                txtWorkingPill.visibility = View.VISIBLE
            } else {
                txtWorkingPill.visibility = View.GONE
            }
            return
        }

        val latestIn = state.latestStamps.firstOrNull { it.isIn }
        val inDt = latestIn?.let { parseStampRowDateTime(it) }
        val now = LocalDateTime.now()

        updateShiftProgressBar(state, inDt)

        val (posBg, posBd, posFg) = UiStyleHelper.positiveColors(context)
        txtWorkingPill.setTextColor(Color.parseColor(posFg))
        txtWorkingPill.background = UiStyleHelper.hairlineBg(context, posBg, 99f, posBd)

        if (inDt != null && !inDt.isAfter(now.plusMinutes(2))) {
            val mins = Duration.between(inDt, now).toMinutes().coerceAtLeast(0L)
            if (mins <= 20L * 60L) {
                val timeStr = inDt.format(FMT_TIME)
                val durStr = formatDurationCompact(mins, en)
                txtWorkingPill.text = if (en) {
                    "● Clocked in • $timeStr • $durStr"
                } else {
                    "● Töissä • sisään klo $timeStr • $durStr"
                }
                txtWorkingPill.visibility = View.VISIBLE
                return
            }
        }

        txtWorkingPill.text = if (en) "● Clocked in" else "● Töissä (leimattu sisään)"
        txtWorkingPill.visibility = View.VISIBLE
    }"""

    new_working_pill_fn = """    private fun updateWorkingStatusPill(completedOverride: CompletedShiftInfo? = null) {
        val state = currentState
        if (state == null) {
            workingPillBox.visibility = View.GONE
            workingPulseDot.visibility = View.GONE
            stopWorkingDotPulse()
            shiftProgressContainer.visibility = View.GONE
            return
        }
        val en = DemoModeHelper.isEnglish(context)

        if (!state.nextDirection.equals("OUT", ignoreCase = true)) {
            shiftProgressContainer.visibility = View.GONE
            workingPulseDot.visibility = View.GONE
            stopWorkingDotPulse()
            val completed = completedOverride ?: detectCompletedShiftToday(state)
            if (completed != null) {
                val inStr = completed.inDt.format(FMT_TIME)
                val outStr = completed.outDt.format(FMT_TIME)
                val durStr = formatDurationCompact(completed.actualMinutes, en)
                val deltaPart = completed.deltaMinutes?.takeIf { it != 0L }?.let { d ->
                    val sign = if (d > 0L) "+" else "−"
                    val dStr = formatDurationCompact(abs(d), en)
                    ", $sign$dStr"
                }.orEmpty()
                val label = when {
                    completed.isNightShift -> if (en) "✓ Night shift done" else "✓ Yövuoro tehty"
                    else -> if (en) "✓ Shift done" else "✓ Vuoro tehty"
                }
                val (posBg, posBd, posFg) = UiStyleHelper.positiveColors(context)
                txtWorkingPill.setTextColor(Color.parseColor(posFg))
                workingPillBox.background = UiStyleHelper.hairlineBg(context, posBg, 99f, posBd)
                txtWorkingPill.text = "$label • $inStr–$outStr ($durStr$deltaPart)"
                workingPillBox.visibility = View.VISIBLE
            } else {
                workingPillBox.visibility = View.GONE
            }
            return
        }

        val latestIn = state.latestStamps.firstOrNull { it.isIn }
        val inDt = latestIn?.let { parseStampRowDateTime(it) }
        val now = LocalDateTime.now()

        updateShiftProgressBar(state, inDt)

        val (posBg, posBd, posFg) = UiStyleHelper.positiveColors(context)
        val fgColor = Color.parseColor(posFg)
        txtWorkingPill.setTextColor(fgColor)
        workingPillBox.background = UiStyleHelper.hairlineBg(context, posBg, 99f, posBd)
        workingPulseDot.background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(fgColor)
        }
        workingPulseDot.visibility = View.VISIBLE

        if (inDt != null && !inDt.isAfter(now.plusMinutes(2))) {
            val mins = Duration.between(inDt, now).toMinutes().coerceAtLeast(0L)
            if (mins <= 20L * 60L) {
                val timeStr = inDt.format(FMT_TIME)
                val durStr = formatDurationCompact(mins, en)
                txtWorkingPill.text = if (en) {
                    "Clocked in • $timeStr • $durStr"
                } else {
                    "Töissä • sisään klo $timeStr • $durStr"
                }
                workingPillBox.visibility = View.VISIBLE
                startWorkingDotPulse()
                return
            }
        }

        txtWorkingPill.text = if (en) "Clocked in" else "Töissä (leimattu sisään)"
        workingPillBox.visibility = View.VISIBLE
        startWorkingDotPulse()
    }"""

    text = replace_once(text, old_working_pill_fn, new_working_pill_fn, "NativeStampView.updateWorkingStatusPill: rauhallisesti sykkivä piste")

    if text != orig:
        write_text_keep_nl(path, text, nl)
        return True
    return False


def patch_native_shifts_view(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    old_prev = """            setOnClickListener {
                displayedMonth = displayedMonth.minusMonths(1)
                animateMonthSlide(-1)
                loadMonth(forceNetwork = false, fromSwipe = false)
            }"""
    new_prev = """            setOnClickListener {
                UiStyleHelper.performTickHaptic(it)
                displayedMonth = displayedMonth.minusMonths(1)
                animateMonthSlide(-1)
                loadMonth(forceNetwork = false, fromSwipe = false)
            }"""
    text = replace_once(text, old_prev, new_prev, "NativeShiftsView: btnPrev haptiikka")

    old_next = """            setOnClickListener {
                displayedMonth = displayedMonth.plusMonths(1)
                animateMonthSlide(1)
                loadMonth(forceNetwork = false, fromSwipe = false)
            }"""
    new_next = """            setOnClickListener {
                UiStyleHelper.performTickHaptic(it)
                displayedMonth = displayedMonth.plusMonths(1)
                animateMonthSlide(1)
                loadMonth(forceNetwork = false, fromSwipe = false)
            }"""
    text = replace_once(text, old_next, new_next, "NativeShiftsView: btnNext haptiikka")

    old_today = """            setOnClickListener { jumpToCurrentMonth() }"""
    new_today = """            setOnClickListener {
                UiStyleHelper.performTickHaptic(it)
                jumpToCurrentMonth()
            }"""
    text = replace_once(text, old_today, new_today, "NativeShiftsView: btnToday haptiikka")

    old_refresh = """            setOnClickListener { loadMonth(forceNetwork = true, fromSwipe = false) }"""
    new_refresh = """            setOnClickListener {
                UiStyleHelper.animateRefreshSpin(it)
                loadMonth(forceNetwork = true, fromSwipe = false)
            }"""
    text = replace_once(text, old_refresh, new_refresh, "NativeShiftsView: btnRefresh pyörähdys + haptiikka")

    old_swipe = """                    val dir = if (dx < 0f) 1 else -1
                    displayedMonth = if (dir > 0) displayedMonth.plusMonths(1) else displayedMonth.minusMonths(1)
                    animateMonthSlide(dir)"""
    new_swipe = """                    UiStyleHelper.performTickHaptic(this)
                    val dir = if (dx < 0f) 1 else -1
                    displayedMonth = if (dir > 0) displayedMonth.plusMonths(1) else displayedMonth.minusMonths(1)
                    animateMonthSlide(dir)"""
    text = replace_once(text, old_swipe, new_swipe, "NativeShiftsView: vaakapyyhkäisyn haptiikka")

    if text != orig:
        write_text_keep_nl(path, text, nl)
        return True
    return False


def patch_native_requests_view(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    old_field = "    private val filterSegmentBar: LinearLayout\n"
    new_field = "    private val filterSegmentBar: UiStyleHelper.SlidingSegmentBar\n"
    text = replace_once(text, old_field, new_field, "NativeRequestsView: filterSegmentBar -> SlidingSegmentBar")

    old_refresh = """            setOnClickListener { loadRequests(forceNetwork = true, fromSwipe = false) }"""
    new_refresh = """            setOnClickListener {
                UiStyleHelper.animateRefreshSpin(it)
                loadRequests(forceNetwork = true, fromSwipe = false)
            }"""
    text = replace_once(text, old_refresh, new_refresh, "NativeRequestsView: btnRefresh pyörähdys + haptiikka")

    old_seg_init = """        // Yhtenäinen segmenttipalkki suodattimille
        filterSegmentBar = LinearLayout(context).apply {
            orientation = HORIZONTAL
            setPadding(dp(4), dp(4), dp(4), dp(4))
        }

        btnFilterActive = makeFilterButton("active")
        btnFilterOld = makeFilterButton("old")
        btnFilterRemoved = makeFilterButton("removed")

        filterSegmentBar.addView(btnFilterActive, LayoutParams(0, dp(34), 1f))
        filterSegmentBar.addView(btnFilterOld, LayoutParams(0, dp(34), 1f))
        filterSegmentBar.addView(btnFilterRemoved, LayoutParams(0, dp(34), 1f))"""

    new_seg_init = """        // Yhtenäinen segmenttipalkki liukuvalla valintapillerillä
        filterSegmentBar = UiStyleHelper.SlidingSegmentBar(context, paddingDp = 4)

        btnFilterActive = makeFilterButton("active")
        btnFilterOld = makeFilterButton("old")
        btnFilterRemoved = makeFilterButton("removed")

        filterSegmentBar.addSegmentButton(btnFilterActive, heightDp = 34)
        filterSegmentBar.addSegmentButton(btnFilterOld, heightDp = 34)
        filterSegmentBar.addSegmentButton(btnFilterRemoved, heightDp = 34)"""

    text = replace_once(text, old_seg_init, new_seg_init, "NativeRequestsView: liukuva suodatinpalkki")

    old_theme_bar = """        filterSegmentBar.background = UiStyleHelper.hairlineBg(context, card, 12f)
        btnRefresh.setImageDrawable(UiStyleHelper.tintedIconDrawable(context, R.drawable.ic_refresh, accent))
        btnRefresh.background = UiStyleHelper.rippleHairlineBg(context, headerBtn, 99f, strokeHex = null)
        updateFilterStyles()"""

    new_theme_bar = """        filterSegmentBar.applyTheme(card)
        btnRefresh.setImageDrawable(UiStyleHelper.tintedIconDrawable(context, R.drawable.ic_refresh, accent))
        btnRefresh.background = UiStyleHelper.rippleHairlineBg(context, headerBtn, 99f, strokeHex = null)
        updateFilterStyles(animate = false)"""

    text = replace_once(text, old_theme_bar, new_theme_bar, "NativeRequestsView: filterSegmentBar teemapäivitys")

    old_filter_click = """            setOnClickListener {
                if (currentFilter != filterKey) {
                    currentFilter = filterKey
                    updateFilterStyles()
                    loadRequests(forceNetwork = false, fromSwipe = false)
                }
            }"""

    new_filter_click = """            setOnClickListener {
                if (currentFilter != filterKey) {
                    UiStyleHelper.performTickHaptic(it)
                    currentFilter = filterKey
                    updateFilterStyles(animate = true)
                    loadRequests(forceNetwork = false, fromSwipe = false)
                }
            }"""

    text = replace_once(text, old_filter_click, new_filter_click, "NativeRequestsView: suodatinnapin haptiikka & liuku")

    old_update_styles = """    private fun updateFilterStyles() {
        val mutedColor = Color.parseColor(UiStyleHelper.textMutedHex(context))
        val pairs = listOf(
            "active" to btnFilterActive,
            "old" to btnFilterOld,
            "removed" to btnFilterRemoved
        )
        for ((key, btn) in pairs) {
            val selected = (key == currentFilter)
            btn.background = if (selected) {
                UiStyleHelper.rippleHairlineBg(context, "#1982C4", 9f, "#44FFFFFF", strokeHex = null)
            } else {
                UiStyleHelper.rippleTransparentBg(context, 9f)
            }
            btn.setTextColor(if (selected) Color.WHITE else mutedColor)
            btn.setTypeface(null, if (selected) Typeface.BOLD else Typeface.NORMAL)
        }
    }"""

    new_update_styles = """    private fun updateFilterStyles(animate: Boolean = false) {
        val idx = when (currentFilter) {
            "old" -> 1
            "removed" -> 2
            else -> 0
        }
        filterSegmentBar.selectIndex(idx, animate = animate)
    }"""

    text = replace_once(text, old_update_styles, new_update_styles, "NativeRequestsView: updateFilterStyles -> SlidingSegmentBar")

    if text != orig:
        write_text_keep_nl(path, text, nl)
        return True
    return False


def patch_settings_dialog_helper(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    # 1. Välilehtien liukuva segmenttipalkki
    old_tab_bar = """        val tabBar = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            background = makeCardBg(themeCardAltHex, themeBorderHex, 12)
            setPadding(dp(3), dp(3), dp(3), dp(3))
        }"""

    new_tab_bar = """        val tabBar = UiStyleHelper.SlidingSegmentBar(context, paddingDp = 3).apply {
            applyTheme(themeCardAltHex)
        }"""

    text = replace_once(text, old_tab_bar, new_tab_bar, "SettingsDialogHelper: tabBar -> SlidingSegmentBar")

    old_select_tab = """        val tabButtons = mutableListOf<Button>()
        var activeTabIdx = 0

        fun selectSettingsTab(idx: Int, slideDirection: Int = 0) {
            activeTabIdx = idx
            if (slideDirection == 0) {
                try {
                    TransitionManager.beginDelayedTransition(contentRoot, Fade().apply { duration = 110L })
                } catch (_: Exception) {
                }
            }
            tabSections.forEachIndexed { i, (_, sec, _) ->
                sec.animate().cancel()
                if (i == idx) {
                    sec.visibility = View.VISIBLE
                    if (slideDirection != 0) {
                        sec.translationX = dp(28).toFloat() * slideDirection
                        sec.alpha = 0.35f
                        sec.animate()
                            .translationX(0f)
                            .alpha(1f)
                            .setDuration(150L)
                            .start()
                    } else {
                        sec.translationX = 0f
                        sec.alpha = 1f
                    }
                } else {
                    sec.visibility = View.GONE
                    sec.translationX = 0f
                    sec.alpha = 1f
                }
            }
            tabButtons.forEachIndexed { i, btn ->
                val active = (i == idx)
                btn.background = if (active) {
                    UiStyleHelper.rippleHairlineBg(context, "#1982C4", 9f, "#44FFFFFF", strokeHex = null)
                } else {
                    UiStyleHelper.rippleTransparentBg(context, 9f)
                }
                btn.setTextColor(if (active) Color.WHITE else mutedTextColor)
                btn.setTypeface(null, if (active) Typeface.BOLD else Typeface.NORMAL)
            }
            scrollView.scrollTo(0, 0)
        }

        onTabSwipe = { dir ->
            val nextIdx = (activeTabIdx + dir).coerceIn(0, tabSections.lastIndex)
            if (nextIdx != activeTabIdx) {
                selectSettingsTab(nextIdx, slideDirection = dir)
                true
            } else {
                false
            }
        }

        tabSections.forEachIndexed { idx, (label, _, _) ->
            val btn = Button(context).apply {
                text = label
                isAllCaps = false
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                setPadding(dp(4), dp(2), dp(4), dp(2))
                minWidth = 0
                minimumWidth = 0
                minHeight = 0
                minimumHeight = dp(34)
                maxLines = 1
                setOnClickListener { selectSettingsTab(idx) }
            }
            tabButtons.add(btn)
            tabBar.addView(btn, LinearLayout.LayoutParams(0, dp(34), 1f))
        }"""

    new_select_tab = """        var activeTabIdx = 0

        fun selectSettingsTab(idx: Int, slideDirection: Int = 0, animatePill: Boolean = true) {
            activeTabIdx = idx
            if (slideDirection == 0) {
                try {
                    TransitionManager.beginDelayedTransition(contentRoot, Fade().apply { duration = 110L })
                } catch (_: Exception) {
                }
            }
            tabSections.forEachIndexed { i, (_, sec, _) ->
                sec.animate().cancel()
                if (i == idx) {
                    sec.visibility = View.VISIBLE
                    if (slideDirection != 0) {
                        sec.translationX = dp(28).toFloat() * slideDirection
                        sec.alpha = 0.35f
                        sec.animate()
                            .translationX(0f)
                            .alpha(1f)
                            .setDuration(150L)
                            .start()
                    } else {
                        sec.translationX = 0f
                        sec.alpha = 1f
                    }
                } else {
                    sec.visibility = View.GONE
                    sec.translationX = 0f
                    sec.alpha = 1f
                }
            }
            tabBar.selectIndex(idx, animate = animatePill)
            scrollView.scrollTo(0, 0)
        }

        onTabSwipe = { dir ->
            val nextIdx = (activeTabIdx + dir).coerceIn(0, tabSections.lastIndex)
            if (nextIdx != activeTabIdx) {
                UiStyleHelper.performTickHaptic(tabBar)
                selectSettingsTab(nextIdx, slideDirection = dir, animatePill = true)
                true
            } else {
                false
            }
        }

        tabSections.forEachIndexed { idx, (label, _, _) ->
            val btn = Button(context).apply {
                text = label
                isAllCaps = false
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                setPadding(dp(4), dp(2), dp(4), dp(2))
                minWidth = 0
                minimumWidth = 0
                minHeight = 0
                minimumHeight = dp(34)
                maxLines = 1
                setOnClickListener {
                    if (activeTabIdx != idx) {
                        UiStyleHelper.performTickHaptic(it)
                        selectSettingsTab(idx, slideDirection = 0, animatePill = true)
                    }
                }
            }
            tabBar.addSegmentButton(btn, heightDp = 34)
        }"""

    text = replace_once(text, old_select_tab, new_select_tab, "SettingsDialogHelper: välilehtien liukuva pilleri + haptiikka")

    old_init_tab = "        selectSettingsTab(0)\n"
    new_init_tab = "        selectSettingsTab(0, slideDirection = 0, animatePill = false)\n"
    text = replace_once(text, old_init_tab, new_init_tab, "SettingsDialogHelper: alkutabin asetus ilman hyppyä")

    # 2. Haptiikka kaikkiin asetusvipuihin (createToggleRow)
    old_toggle_listener = """                setOnCheckedChangeListener { _, checked ->
                    onToggle?.invoke(checked)
                }"""
    new_toggle_listener = """                setOnCheckedChangeListener { swView, checked ->
                    UiStyleHelper.performTickHaptic(swView)
                    onToggle?.invoke(checked)
                }"""
    text = replace_once(text, old_toggle_listener, new_toggle_listener, "SettingsDialogHelper: asetusvipujen haptiikka")

    # 3. Teemavalitsimen liukuva segmenttipalkki + haptiikka
    old_theme_seg = """        val themeSegBar = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            background = makeCardBg(themeCardAltHex, themeBorderHex, 12)
            setPadding(dp(3), dp(3), dp(3), dp(3))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                bottomMargin = dp(2)
            }
        }
        val themeModeChoices = listOf(
            UiStyleHelper.THEME_SYSTEM to (if (en) "System" else "Järj."),
            UiStyleHelper.THEME_LIGHT to (if (en) "Light" else "Vaalea"),
            UiStyleHelper.THEME_DARK to (if (en) "Dark" else "Tumma"),
            UiStyleHelper.THEME_AMOLED to "AMOLED"
        )
        val themeModeBtns = mutableListOf<Pair<String, Button>>()
        fun refreshThemeModeBtns() {
            for ((modeKey, b) in themeModeBtns) {
                val active = (modeKey == selectedThemeMode)
                b.background = if (active) {
                    UiStyleHelper.rippleHairlineBg(context, "#1982C4", 9f, "#44FFFFFF", strokeHex = null)
                } else {
                    UiStyleHelper.rippleTransparentBg(context, 9f)
                }
                b.setTextColor(if (active) Color.WHITE else mutedTextColor)
                b.setTypeface(null, if (active) Typeface.BOLD else Typeface.NORMAL)
            }
        }
        for ((modeKey, modeLabel) in themeModeChoices) {
            val b = Button(context).apply {
                text = modeLabel
                isAllCaps = false
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                setPadding(dp(2), dp(2), dp(2), dp(2))
                minWidth = 0
                minimumWidth = 0
                minHeight = 0
                minimumHeight = dp(34)
                maxLines = 1
                setOnClickListener {
                    selectedThemeMode = modeKey
                    refreshThemeModeBtns()
                }
            }
            themeModeBtns.add(modeKey to b)
            themeSegBar.addView(b, LinearLayout.LayoutParams(0, dp(34), 1f))
        }
        refreshThemeModeBtns()"""

    new_theme_seg = """        val themeSegBar = UiStyleHelper.SlidingSegmentBar(context, paddingDp = 3).apply {
            applyTheme(themeCardAltHex)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                bottomMargin = dp(2)
            }
        }
        val themeModeChoices = listOf(
            UiStyleHelper.THEME_SYSTEM to (if (en) "System" else "Järj."),
            UiStyleHelper.THEME_LIGHT to (if (en) "Light" else "Vaalea"),
            UiStyleHelper.THEME_DARK to (if (en) "Dark" else "Tumma"),
            UiStyleHelper.THEME_AMOLED to "AMOLED"
        )
        fun refreshThemeModeBtns(animate: Boolean = true) {
            val idx = themeModeChoices.indexOfFirst { it.first == selectedThemeMode }.coerceAtLeast(0)
            themeSegBar.selectIndex(idx, animate = animate)
        }
        for ((modeKey, modeLabel) in themeModeChoices) {
            val b = Button(context).apply {
                text = modeLabel
                isAllCaps = false
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                setPadding(dp(2), dp(2), dp(2), dp(2))
                minWidth = 0
                minimumWidth = 0
                minHeight = 0
                minimumHeight = dp(34)
                maxLines = 1
                setOnClickListener {
                    if (selectedThemeMode != modeKey) {
                        UiStyleHelper.performTickHaptic(it)
                        selectedThemeMode = modeKey
                        refreshThemeModeBtns(animate = true)
                    }
                }
            }
            themeSegBar.addSegmentButton(b, heightDp = 34)
        }
        refreshThemeModeBtns(animate = false)"""

    text = replace_once(text, old_theme_seg, new_theme_seg, "SettingsDialogHelper: teemavalitsimen liukuva pilleri + haptiikka")

    # 4. Väripallovalitsimen haptiikka ja pehmeä skaala-animaatio
    old_dot_picker = """            fun refreshDots() {
                lbl.text = "$titlePrefix  •  ${nameOf(currentRgb)}"
                for ((rgb, v) in dotViews) {
                    val active = (rgb == currentRgb)
                    v.background = GradientDrawable().apply {
                        shape = GradientDrawable.OVAL
                        setColor(rgb)
                        if (active) {
                            setStroke(dp(3), dotActiveStrokeColor)
                        } else {
                            setStroke(1, dotIdleStrokeColor)
                        }
                    }
                    v.scaleX = if (active) 1.12f else 1f
                    v.scaleY = if (active) 1.12f else 1f
                }
            }

            for (choice in localizedColors) {
                val dot = View(context).apply {
                    contentDescription = choice.toString()
                    setOnClickListener {
                        currentRgb = choice.rgb
                        onPicked(choice.rgb)
                        refreshDots()
                    }
                }
                dotViews.add(choice.rgb to dot)
                row.addView(
                    dot,
                    LinearLayout.LayoutParams(dp(30), dp(30)).apply {
                        marginEnd = dp(9)
                    }
                )
            }
            refreshDots()"""

    new_dot_picker = """            fun refreshDots(animate: Boolean = false) {
                lbl.text = "$titlePrefix  •  ${nameOf(currentRgb)}"
                for ((rgb, v) in dotViews) {
                    val active = (rgb == currentRgb)
                    v.background = GradientDrawable().apply {
                        shape = GradientDrawable.OVAL
                        setColor(rgb)
                        if (active) {
                            setStroke(dp(3), dotActiveStrokeColor)
                        } else {
                            setStroke(1, dotIdleStrokeColor)
                        }
                    }
                    val targetScale = if (active) 1.12f else 1f
                    if (animate) {
                        v.animate().cancel()
                        v.animate()
                            .scaleX(targetScale)
                            .scaleY(targetScale)
                            .setDuration(135L)
                            .setInterpolator(DecelerateInterpolator())
                            .start()
                    } else {
                        v.scaleX = targetScale
                        v.scaleY = targetScale
                    }
                }
            }

            for (choice in localizedColors) {
                val dot = View(context).apply {
                    contentDescription = choice.toString()
                    setOnClickListener {
                        if (currentRgb != choice.rgb) {
                            UiStyleHelper.performTickHaptic(it)
                            currentRgb = choice.rgb
                            onPicked(choice.rgb)
                            refreshDots(animate = true)
                        }
                    }
                }
                dotViews.add(choice.rgb to dot)
                row.addView(
                    dot,
                    LinearLayout.LayoutParams(dp(30), dp(30)).apply {
                        marginEnd = dp(9)
                    }
                )
            }
            refreshDots(animate = false)"""

    text = replace_once(text, old_dot_picker, new_dot_picker, "SettingsDialogHelper: väripallovalitsimen haptiikka & skaala-animaatio")

    if text != orig:
        write_text_keep_nl(path, text, nl)
        return True
    return False


def patch_build_gradle(path: Path, should_bump: bool) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    if should_bump:
        m_code = re.search(r"versionCode\s*=\s*(\d+)", text)
        if m_code:
            old_code = int(m_code.group(1))
            new_code = old_code + 1
            text = text[:m_code.start()] + f"versionCode = {new_code}" + text[m_code.end():]
            print(f"  [PÄIVITETTY] versionCode {old_code} -> {new_code}")

        m_name = re.search(r'versionName\s*=\s*"(\d+)\.(\d+)\.(\d+)"', text)
        if m_name:
            maj, minor, patch_num = int(m_name.group(1)), int(m_name.group(2)), int(m_name.group(3))
            old_name = f"{maj}.{minor}.{patch_num}"
            new_name = f"{maj}.{minor}.{patch_num + 1}"
            text = text[:m_name.start()] + f'versionName = "{new_name}"' + text[m_name.end():]
            print(f'  [PÄIVITETTY] versionName "{old_name}" -> "{new_name}"')
    else:
        print("  [OK - jo sovellettu] versiota ei koroteta toistuvassa ajossa")

    if text != orig:
        write_text_keep_nl(path, text, nl)
        return True
    return False


def main() -> int:
    changed = 0
    missing = 0

    targets = [
        ("UiStyleHelper.kt", patch_ui_style_helper),
        ("NativeStampView.kt", patch_native_stamp_view),
        ("NativeShiftsView.kt", patch_native_shifts_view),
        ("NativeRequestsView.kt", patch_native_requests_view),
        ("SettingsDialogHelper.kt", patch_settings_dialog_helper),
    ]

    for filename, fn in targets:
        fpath = find_file(filename)
        if fpath is None:
            print(f"[VIRHE] {filename} ei löytynyt!")
            missing += 1
            continue
        print(f"Käsitellään: {fpath}")
        if fn(fpath):
            changed += 1

    total_changed = changed
    gr_path = find_file("build.gradle.kts")
    if gr_path is not None:
        print(f"Käsitellään: {gr_path}")
        if patch_build_gradle(gr_path, should_bump=(changed > 0)):
            total_changed += 1
    else:
        print("[EI LÖYTYNYT] build.gradle.kts")

    print(f"\nValmis! Muokattuja tiedostoja: {total_changed}.")
    return 1 if missing > 0 else 0


if __name__ == "__main__":
    sys.exit(main())
