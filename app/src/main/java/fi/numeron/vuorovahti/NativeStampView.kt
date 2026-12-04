package fi.numeron.vuorovahti

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ObjectAnimator
import android.animation.PropertyValuesHolder
import android.animation.ValueAnimator
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.os.Handler
import android.os.Looper
import android.text.Editable
import android.text.InputFilter
import android.text.TextWatcher
import android.transition.AutoTransition
import android.transition.TransitionManager
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.animation.AccelerateDecelerateInterpolator
import android.view.animation.DecelerateInterpolator
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.core.graphics.ColorUtils
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlin.math.abs

class NativeStampView(
    private val context: Context,
    private val scope: CoroutineScope,
    private val onOpenSettings: () -> Unit
) : LinearLayout(context) {

    companion object {
        private const val PREFS_NAME = "NumeronPrefs"
        private const val MAX_DEMO_HISTORY_ROWS = 20
        private val FMT_TIME: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm")
        private val FMT_SHORT_DATE: DateTimeFormatter = DateTimeFormatter.ofPattern("d.M.")
        private val FMT_FULL_DATE: DateTimeFormatter = DateTimeFormatter.ofPattern("dd.MM.yyyy")
        private val TIME_REGEX = Regex("(\\d{1,2}):(\\d{2})")
        private val DATE_DMY_REGEX = Regex("(\\d{1,2})\\.(\\d{1,2})\\.(\\d{4})")
        private val SHIFT_BOUNDS_REGEX = Regex("(\\d{1,2}):(\\d{2})\\s*[-–—]\\s*(\\d{1,2}):(\\d{2})")
        private val FI_DOW = arrayOf("Ma", "Ti", "Ke", "To", "Pe", "La", "Su")
        private val EN_DOW = arrayOf("Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun")
    }

    private data class CompletedShiftInfo(
        val inDt: LocalDateTime,
        val outDt: LocalDateTime,
        val actualMinutes: Long,
        val deltaMinutes: Long?,
        val isNightShift: Boolean,
        val displayedShiftIsUpcomingLater: Boolean
    )

    private var currentState: StampingPageState? = null
    private var selectedReasonCodeId: Int = 0
    private var isSubmitting: Boolean = false
    private var isOptionsExpanded: Boolean = false
    private var lastSuccessfulStampMs: Long = 0L
    private var lastNetworkFetchMs: Long = 0L
    private var lastSessionEpoch: Long = -1L
    private var lastDemoMode: Boolean? = null
    private var lastRenderedState: StampingPageState? = null
    private var lastRenderedNextShift: String? = null
    private var lastRenderedLangEn: Boolean? = null
    private var lastRenderedDemo: Boolean? = null
    private var lastRenderedThemeKey: String? = null
    private var lastRenderedBalanceKey: String? = null
    private var lastRenderedCompletedKey: String? = null
    private var cachedNextShiftText: String? = null
    private var cachedWorkShifts: List<WorkShift>? = null
    private var cachedPeriodBalance: PeriodBalanceResult? = null
    private var loadJob: Job? = null
    private var moreStampsJob: Job? = null

    private val tickerHandler = Handler(Looper.getMainLooper())
    private val liveDurationRunnable = object : Runnable {
        override fun run() {
            val state = currentState
            if (state != null) {
                if (state.nextDirection.equals("OUT", ignoreCase = true)) {
                    updateWorkingStatusPill()
                } else {
                    renderStateIfChanged(state)
                }
            }
            tickerHandler.postDelayed(this, 30_000L)
        }
    }

    private val topLoadingBar: ProgressBar
    private val swipeRefresh: SwipeRefreshLayout
    private val todayCard: LinearLayout
    private val stampCard: LinearLayout
    private val historyCard: LinearLayout

    private val txtTodayCaption: TextView
    private val btnRefresh: ImageButton
    private val txtStatus: TextView
    private val workingPillBox: LinearLayout
    private val workingPulseDot: View
    private val txtWorkingPill: TextView
    private var workingDotAnimator: ObjectAnimator? = null
    private var punchColorAnimator: ValueAnimator? = null
    private var lastPunchVisualMode: String? = null
    private var lastPunchColors: Pair<Int, Int>? = null
    private val txtShiftTimes: TextView
    private val txtShiftWorkplace: TextView
    private val txtShiftDetails: TextView
    private val shiftProgressContainer: LinearLayout
    private val txtShiftRemaining: TextView
    private val shiftProgressTrack: LinearLayout
    private val shiftProgressFill: View
    private val shiftProgressRest: View
    private val txtPeriodBalance: TextView
    private val txtNextShift: TextView

    private val txtStampCaption: TextView
    private val btnPunch: Button
    private val btnOptionsToggle: Button
    private val optionsContainer: LinearLayout
    private val txtReasonLabel: TextView
    private val btnReasonSelector: Button
    private val txtCommentLabel: TextView
    private val editComment: EditText
    private val btnForgotten: Button

    private val txtLatestCaption: TextView
    private val stampsListContainer: LinearLayout
    private val btnShowMore: Button

    init {
        orientation = VERTICAL

        topLoadingBar = UiStyleHelper.createTopLoadingBar(context)
        addView(topLoadingBar, LayoutParams(LayoutParams.MATCH_PARENT, dp(2)))

        swipeRefresh = SwipeRefreshLayout(context).apply {
            setOnRefreshListener { loadState(forceNetwork = true, fromSwipe = true) }
        }

        val scroll = ScrollView(context).apply {
            isFillViewport = true
        }
        val content = LinearLayout(context).apply {
            orientation = VERTICAL
            setPadding(dp(14), dp(12), dp(14), dp(16))
        }

        // === KORTTI 1: TÄNÄÄN (Hero-kortti kevyellä diagonaalisella liukuvärillä) ===
        todayCard = LinearLayout(context).apply {
            orientation = VERTICAL
            setPadding(dp(16), dp(14), dp(16), dp(16))
        }

        val todayTopRow = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        txtTodayCaption = TextView(context).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            setTypeface(null, Typeface.BOLD)
            letterSpacing = 0.08f
        }
        todayTopRow.addView(txtTodayCaption, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))

        txtStatus = TextView(context).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            setPadding(dp(6), 0, dp(8), 0)
            UiStyleHelper.applyTabularNums(this)
        }
        todayTopRow.addView(txtStatus, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT))

        btnRefresh = ImageButton(context).apply {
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
        )

        txtShiftTimes = TextView(context).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 26f)
            setTypeface(null, Typeface.BOLD)
            setPadding(0, dp(6), 0, dp(2))
            UiStyleHelper.applyTabularNums(this)
        }
        todayCard.addView(txtShiftTimes, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

        txtShiftWorkplace = TextView(context).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15.5f)
            setTypeface(null, Typeface.BOLD)
            setPadding(0, dp(2), 0, 0)
        }
        todayCard.addView(txtShiftWorkplace, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

        txtShiftDetails = TextView(context).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            setPadding(0, dp(2), 0, 0)
        }
        todayCard.addView(txtShiftDetails, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

        // Vuoron edistymispalkki
        shiftProgressContainer = LinearLayout(context).apply {
            orientation = VERTICAL
            visibility = View.GONE
            setPadding(0, dp(12), 0, 0)
        }
        txtShiftRemaining = TextView(context).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setTypeface(null, Typeface.BOLD)
            setPadding(0, 0, 0, dp(6))
            UiStyleHelper.applyTabularNums(this)
        }
        shiftProgressContainer.addView(txtShiftRemaining, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

        shiftProgressTrack = LinearLayout(context).apply {
            orientation = HORIZONTAL
            weightSum = 1f
        }
        shiftProgressFill = View(context)
        shiftProgressRest = View(context)
        shiftProgressTrack.addView(shiftProgressFill, LayoutParams(0, LayoutParams.MATCH_PARENT, 0f))
        shiftProgressTrack.addView(shiftProgressRest, LayoutParams(0, LayoutParams.MATCH_PARENT, 1f))
        shiftProgressContainer.addView(shiftProgressTrack, LayoutParams(LayoutParams.MATCH_PARENT, dp(5)))
        todayCard.addView(shiftProgressContainer, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

        txtPeriodBalance = TextView(context).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            setTypeface(null, Typeface.BOLD)
            setPadding(dp(12), dp(8), dp(12), dp(8))
            visibility = View.GONE
            UiStyleHelper.applyTabularNums(this)
        }
        todayCard.addView(
            txtPeriodBalance,
            LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(10)
            }
        )

        txtNextShift = TextView(context).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            setPadding(dp(12), dp(9), dp(12), dp(9))
            visibility = View.GONE
            UiStyleHelper.applyTabularNums(this)
        }
        todayCard.addView(
            txtNextShift,
            LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(10)
            }
        )

        content.addView(
            todayCard,
            LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(12)
            }
        )

        // === KORTTI 2: LEIMAUS ===
        stampCard = LinearLayout(context).apply {
            orientation = VERTICAL
            setPadding(dp(16), dp(14), dp(16), dp(12))
        }

        txtStampCaption = TextView(context).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            setTypeface(null, Typeface.BOLD)
            letterSpacing = 0.08f
            setPadding(0, 0, 0, dp(10))
        }
        stampCard.addView(txtStampCaption, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

        btnPunch = Button(context).apply {
            isAllCaps = false
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 17f)
            setTypeface(null, Typeface.BOLD)
            background = UiStyleHelper.rippleGradientRoundedBg(context, "#16A34A", "#15803D", 12f)
            setPadding(dp(14), dp(15), dp(14), dp(15))
            minHeight = dp(56)
            minimumHeight = dp(56)
            UiStyleHelper.attachPressScale(this)
            setOnClickListener { handlePunchClick() }
        }
        stampCard.addView(btnPunch, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

        optionsContainer = LinearLayout(context).apply {
            orientation = VERTICAL
            visibility = View.GONE
            setPadding(0, dp(10), 0, dp(2))
        }

        btnOptionsToggle = Button(context).apply {
            isAllCaps = false
            gravity = Gravity.START or Gravity.CENTER_VERTICAL
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            setPadding(dp(12), dp(9), dp(10), dp(9))
            minHeight = 0
            minimumHeight = dp(40)
            compoundDrawablePadding = dp(6)
            setOnClickListener {
                UiStyleHelper.performTickHaptic(it)
                try {
                    TransitionManager.beginDelayedTransition(
                        stampCard,
                        AutoTransition().apply { duration = 170L }
                    )
                } catch (_: Exception) {
                }
                isOptionsExpanded = !isOptionsExpanded
                optionsContainer.visibility = if (isOptionsExpanded) View.VISIBLE else View.GONE
                updateOptionsToggleText()
            }
        }
        stampCard.addView(
            btnOptionsToggle,
            LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(10)
            }
        )

        txtReasonLabel = TextView(context).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setPadding(dp(2), 0, 0, dp(5))
        }
        optionsContainer.addView(txtReasonLabel, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

        btnReasonSelector = Button(context).apply {
            isAllCaps = false
            gravity = Gravity.START or Gravity.CENTER_VERTICAL
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            setPadding(dp(12), dp(10), dp(10), dp(10))
            compoundDrawablePadding = dp(6)
            setOnClickListener { showReasonCodeDialog() }
        }
        optionsContainer.addView(
            btnReasonSelector,
            LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(10)
            }
        )

        txtCommentLabel = TextView(context).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setPadding(dp(2), 0, 0, dp(5))
        }
        optionsContainer.addView(txtCommentLabel, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

        editComment = EditText(context).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            setPadding(dp(12), dp(10), dp(12), dp(10))
            isSingleLine = true
            filters = arrayOf(InputFilter.LengthFilter(255))
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
                override fun afterTextChanged(s: Editable?) {
                    updateOptionsToggleText()
                }
            })
        }
        optionsContainer.addView(
            editComment,
            LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(4)
            }
        )

        stampCard.addView(optionsContainer, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

        btnForgotten = Button(context).apply {
            isAllCaps = false
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            setTypeface(null, Typeface.BOLD)
            background = UiStyleHelper.rippleTransparentBg(context, 10f)
            gravity = Gravity.START or Gravity.CENTER_VERTICAL
            setPadding(dp(4), dp(8), dp(10), dp(4))
            minHeight = 0
            minimumHeight = dp(38)
            compoundDrawablePadding = dp(5)
            setOnClickListener {
                val en = DemoModeHelper.isEnglish(context)
                if (DemoModeHelper.isDemoEnabled(context)) {
                    Toast.makeText(
                        context,
                        if (en) "Demo mode: Missing stamp form is disabled" else "Demotila: Puuttuvan leimauksen lisäys ei ole käytössä demossa",
                        Toast.LENGTH_SHORT
                    ).show()
                } else {
                    showStampFormSheet(stampId = null)
                }
            }
        }
        stampCard.addView(
            btnForgotten,
            LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(6)
            }
        )

        content.addView(
            stampCard,
            LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(12)
            }
        )

        // === KORTTI 3: VIIMEISIMMÄT LEIMAUKSET ===
        historyCard = LinearLayout(context).apply {
            orientation = VERTICAL
            setPadding(dp(16), dp(14), dp(16), dp(12))
        }

        txtLatestCaption = TextView(context).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            setTypeface(null, Typeface.BOLD)
            letterSpacing = 0.08f
            setPadding(0, 0, 0, dp(8))
        }
        historyCard.addView(txtLatestCaption, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

        stampsListContainer = LinearLayout(context).apply {
            orientation = VERTICAL
        }
        historyCard.addView(stampsListContainer, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

        btnShowMore = Button(context).apply {
            isAllCaps = false
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            setTypeface(null, Typeface.BOLD)
            background = UiStyleHelper.rippleTransparentBg(context, 10f)
            gravity = Gravity.START or Gravity.CENTER_VERTICAL
            setPadding(dp(4), dp(8), dp(10), dp(4))
            minHeight = 0
            minimumHeight = dp(38)
            visibility = View.GONE
            setOnClickListener { loadMoreStamps() }
        }
        historyCard.addView(btnShowMore, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT))

        content.addView(historyCard, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        scroll.addView(content, FrameLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        swipeRefresh.addView(scroll)
        addView(swipeRefresh, LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f))

        applyThemeColors(reRenderState = false)
    }

    fun applyThemeColors(reRenderState: Boolean = true) {
        val bg = UiStyleHelper.bgHex(context)
        val card = UiStyleHelper.cardHex(context)
        val cardAlt = UiStyleHelper.cardAltHex(context)
        val headerBtn = UiStyleHelper.headerCellHex(context)
        val accent = UiStyleHelper.accentHex(context)
        val mutedColor = Color.parseColor(UiStyleHelper.textMutedHex(context))
        val secondaryColor = Color.parseColor(UiStyleHelper.textSecondaryHex(context))
        val primaryColor = Color.parseColor(UiStyleHelper.textPrimaryHex(context))
        val strongColor = Color.parseColor(UiStyleHelper.textStrongHex(context))
        val accentColor = Color.parseColor(accent)

        setBackgroundColor(Color.parseColor(bg))
        topLoadingBar.indeterminateTintList = ColorStateList.valueOf(accentColor)
        UiStyleHelper.configureSwipeRefresh(swipeRefresh)
        todayCard.background = UiStyleHelper.heroCornerAccentBg(
            context = context,
            startHex = UiStyleHelper.heroStartHex(context),
            endHex = UiStyleHelper.heroEndHex(context),
            radiusDp = 16f,
            accentHex = accent,
            strong = true
        )
        stampCard.background = UiStyleHelper.cardCornerAccentBg(
            context = context,
            fillHex = card,
            radiusDp = 16f,
            accentHex = accent,
            strong = false
        )
        historyCard.background = UiStyleHelper.cardCornerAccentBg(
            context = context,
            fillHex = card,
            radiusDp = 16f,
            accentHex = accent,
            strong = false
        )

        txtTodayCaption.setTextColor(mutedColor)
        txtStatus.setTextColor(mutedColor)
        txtShiftTimes.setTextColor(strongColor)
        txtShiftWorkplace.setTextColor(accentColor)
        txtShiftDetails.setTextColor(secondaryColor)
        txtShiftRemaining.setTextColor(secondaryColor)
        txtNextShift.setTextColor(Color.parseColor(UiStyleHelper.textSoftHex(context)))

        txtStampCaption.setTextColor(mutedColor)
        btnOptionsToggle.setTextColor(secondaryColor)
        txtReasonLabel.setTextColor(mutedColor)
        btnReasonSelector.setTextColor(primaryColor)
        txtCommentLabel.setTextColor(mutedColor)
        editComment.setTextColor(strongColor)
        editComment.setHintTextColor(Color.parseColor(UiStyleHelper.textHintHex(context)))
        btnForgotten.setTextColor(accentColor)
        btnForgotten.setCompoundDrawables(
            UiStyleHelper.tintedIconDrawable(context, R.drawable.ic_plus, accent, 15),
            null,
            null,
            null
        )

        txtLatestCaption.setTextColor(mutedColor)
        btnShowMore.setTextColor(accentColor)

        btnRefresh.setImageDrawable(UiStyleHelper.tintedIconDrawable(context, R.drawable.ic_refresh, accent))
        btnRefresh.background = UiStyleHelper.rippleHairlineBg(context, headerBtn, 99f, strokeHex = null)
        txtNextShift.background = UiStyleHelper.hairlineBg(context, cardAlt, 12f, strokeHex = null)
        btnOptionsToggle.background = UiStyleHelper.rippleHairlineBg(context, cardAlt, 12f, strokeHex = null)
        btnReasonSelector.background = UiStyleHelper.rippleHairlineBg(context, cardAlt, 12f)
        editComment.background = UiStyleHelper.hairlineBg(context, cardAlt, 12f)
        shiftProgressTrack.background = UiStyleHelper.roundedBg(context, cardAlt, "#00000000", 99f, 0)

        if (reRenderState) {
            currentState?.let { renderStateIfChanged(it) }
        }
    }

    private fun startWorkingDotPulse() {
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
    }

    fun onShow(forceNetwork: Boolean = false) {
        applyThemeColors(reRenderState = false)
        updateLocalizedLabels()
        loadState(forceNetwork = forceNetwork, fromSwipe = false)
    }

    fun refreshFromNetwork() {
        applyThemeColors(reRenderState = false)
        updateLocalizedLabels()
        loadState(forceNetwork = true, fromSwipe = false)
    }

    fun performAutoStamp(wantIn: Boolean, onFinished: () -> Unit) {
        loadJob?.cancel()
        moreStampsJob?.cancel()
        applyThemeColors(reRenderState = false)
        updateLocalizedLabels()
        val en = DemoModeHelper.isEnglish(context)
        if (DemoModeHelper.isDemoEnabled(context)) {
            val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            val currentlyIn = prefs.getBoolean("demo_stamped_in", false)
            val dirLabel = if (en) (if (wantIn) "In" else "Out") else (if (wantIn) "Sisään" else "Ulos")
            if (wantIn != currentlyIn) {
                recordDemoStamp(wantIn)
                UiStyleHelper.performStampSuccessHaptic(context)
                ShiftReminderReceiver.cancelActiveStampNotifications(context)
                ShiftWidgetProvider.updateAllWidgets(context)
                QuickStampTileService.requestTileUpdate(context)
                Toast.makeText(
                    context,
                    if (en) "Demo mode: Clocked $dirLabel" else "Demotila: Leimattu ($dirLabel)",
                    Toast.LENGTH_SHORT
                ).show()
            } else {
                UiStyleHelper.performStampInfoHaptic(context)
                Toast.makeText(
                    context,
                    if (en) "Demo mode: Already clocked $dirLabel" else "Demotila: Olet jo leimannut tilaan $dirLabel",
                    Toast.LENGTH_SHORT
                ).show()
            }
            loadState(forceNetwork = false, fromSwipe = false)
            postDelayed(onFinished, 1200L)
            return
        }

        val expectedDir = if (wantIn) "IN" else "OUT"
        val dirLabel = if (en) (if (wantIn) "In" else "Out") else (if (wantIn) "Sisään" else "Ulos")
        setControlsBusy(true, if (en) "Stamping ($dirLabel)…" else "Leimataan ($dirLabel)…")

        scope.launch {
            val res = NumeronApiClient.performDirectStamp(
                context = context,
                currentState = null,
                reasonCodeId = null,
                comment = "",
                expectedDirection = expectedDir,
                onStatusUpdate = { msg -> post { txtStatus.text = msg } }
            )
            setControlsBusy(false, "")
            when (res) {
                is StampSubmitResult.Success -> {
                    UiStyleHelper.performStampSuccessHaptic(context)
                    val nowMs = System.currentTimeMillis()
                    lastSuccessfulStampMs = nowMs
                    lastNetworkFetchMs = nowMs
                    res.updatedState?.let {
                        currentState = it
                        selectedReasonCodeId = it.defaultReasonCode
                        renderStateIfChanged(it, forceRender = true)
                    }
                    ShiftReminderReceiver.cancelActiveStampNotifications(context)
                    ShiftWidgetProvider.updateAllWidgets(context)
                    QuickStampTileService.requestTileUpdate(context)
                    Toast.makeText(
                        context,
                        if (en) "Stamp confirmed ($dirLabel)" else "Leimaus vahvistettu ($dirLabel)",
                        Toast.LENGTH_SHORT
                    ).show()
                    postDelayed(onFinished, 1200L)
                }
                is StampSubmitResult.AlreadyInDirection -> {
                    UiStyleHelper.performStampInfoHaptic(context)
                    ShiftReminderReceiver.cancelActiveStampNotifications(context)
                    Toast.makeText(
                        context,
                        if (en) "Already clocked $dirLabel" else "Olet jo leimannut tilaan: $dirLabel",
                        Toast.LENGTH_LONG
                    ).show()
                    loadState(forceNetwork = true, fromSwipe = false)
                    postDelayed(onFinished, 1400L)
                }
                is StampSubmitResult.ValidationRejected -> {
                    UiStyleHelper.performStampErrorHaptic(context)
                    Toast.makeText(context, res.message, Toast.LENGTH_LONG).show()
                    loadState(forceNetwork = true, fromSwipe = false)
                }
                is StampSubmitResult.Failed -> {
                    UiStyleHelper.performStampErrorHaptic(context)
                    Toast.makeText(context, res.message, Toast.LENGTH_LONG).show()
                    loadState(forceNetwork = true, fromSwipe = false)
                }
            }
        }
    }

    private fun updateLocalizedLabels() {
        val en = DemoModeHelper.isEnglish(context)
        txtTodayCaption.text = if (en) "TODAY" else "TÄNÄÄN"
        txtStampCaption.text = if (en) "TIME STAMPING" else "LEIMAUS"
        txtReasonLabel.text = if (en) "Reason code" else "Syykoodi"
        txtCommentLabel.text = if (en) "Comment" else "Lisätiedot"
        editComment.hint = if (en) "Write a note if needed" else "Kirjoita selite tarvittaessa"
        btnForgotten.text = if (en) "Add missing stamp" else "Lisää puuttuva leimaus"
        txtLatestCaption.text = if (en) "LATEST STAMPS" else "VIIMEISIMMÄT LEIMAUKSET"
        btnShowMore.text = if (en) "Show more" else "Näytä lisää"
        updateOptionsToggleText()
    }

    private fun updateOptionsToggleText() {
        val en = DemoModeHelper.isEnglish(context)
        val state = currentState
        val activeRc = state?.reasonCodes?.firstOrNull { it.id == selectedReasonCodeId }
            ?: state?.reasonCodes?.firstOrNull()
        val rcLabel = activeRc?.label ?: (if (en) "Normal working time" else "Normaali työaika")
        val comment = editComment.text?.toString()?.trim().orEmpty()
        val notePart = if (comment.isNotEmpty()) {
            val shortNote = if (comment.length > 18) comment.take(18) + "…" else comment
            "\"$shortNote\""
        } else {
            if (en) "+ Note" else "+ Lisätieto"
        }
        btnOptionsToggle.text = "$rcLabel  •  $notePart"
        val mutedHex = UiStyleHelper.textMutedHex(context)
        val chevronColor = if (isOptionsExpanded) UiStyleHelper.accentHex(context) else mutedHex
        btnOptionsToggle.setCompoundDrawables(
            null,
            null,
            UiStyleHelper.tintedIconDrawable(context, R.drawable.ic_chevron_down, chevronColor, 18),
            null
        )
        btnReasonSelector.text = rcLabel
        btnReasonSelector.setCompoundDrawables(
            null,
            null,
            UiStyleHelper.tintedIconDrawable(context, R.drawable.ic_chevron_down, mutedHex, 18),
            null
        )
    }

    private fun isSameVisualState(a: StampingPageState?, b: StampingPageState): Boolean {
        if (a == null) return false
        return a.shiftTimes == b.shiftTimes &&
            a.shiftWorkplace == b.shiftWorkplace &&
            a.shiftDetails == b.shiftDetails &&
            a.nextDirection == b.nextDirection &&
            a.punchButtonText == b.punchButtonText &&
            a.defaultReasonCode == b.defaultReasonCode &&
            a.reasonCodes == b.reasonCodes &&
            a.latestStamps == b.latestStamps &&
            a.hasMoreStamps == b.hasMoreStamps
    }

    private fun buildBalanceRenderKey(): String {
        val enabled = PeriodBalanceManager.isEnabled(context)
        val b = cachedPeriodBalance
        return "$enabled|${PeriodBalanceManager.version}|${b?.periodStart}|${b?.diffMinutes}|${b?.plannedMinutes}|${b?.effectiveMinutes}"
    }

    private fun updatePeriodBalanceBanner() {
        val en = DemoModeHelper.isEnglish(context)
        val bal = cachedPeriodBalance
        if (!PeriodBalanceManager.isEnabled(context) ||
            DemoModeHelper.isDemoEnabled(context) ||
            bal == null ||
            bal.diffMinutes == 0
        ) {
            txtPeriodBalance.visibility = View.GONE
            return
        }
        val rangeStr = "${bal.periodStart.format(FMT_SHORT_DATE)}–${bal.periodEnd.format(FMT_SHORT_DATE)}"
        val diffStr = PeriodBalanceManager.formatSignedExact(bal.diffMinutes, en)
        val planH = PeriodBalanceManager.formatHoursDecimal(bal.plannedMinutes, en)
        val effH = PeriodBalanceManager.formatHoursDecimal(bal.effectiveMinutes, en)
        val prefix = if (en) "Period balance" else "Jakson saldo"
        txtPeriodBalance.text = "$prefix ($rangeStr): $diffStr  ($planH → $effH h)"

        val (bgH, bdH, fgH) = if (bal.diffMinutes > 0) {
            UiStyleHelper.positiveColors(context)
        } else {
            UiStyleHelper.negativeColors(context)
        }
        txtPeriodBalance.setTextColor(Color.parseColor(fgH))
        txtPeriodBalance.background = UiStyleHelper.hairlineBg(context, bgH, 12f, bdH)
        txtPeriodBalance.visibility = View.VISIBLE
    }

    private fun renderStateIfChanged(state: StampingPageState, forceRender: Boolean = false) {
        val en = DemoModeHelper.isEnglish(context)
        val isDemo = DemoModeHelper.isDemoEnabled(context)
        val themeKey = UiStyleHelper.themeCacheKey(context)
        val balKey = buildBalanceRenderKey()
        val comp = detectCompletedShiftToday(state)
        val compKey = if (comp != null) {
            "${comp.inDt}|${comp.outDt}|${comp.deltaMinutes}|${comp.displayedShiftIsUpcomingLater}"
        } else {
            "NONE"
        }
        if (!forceRender &&
            isSameVisualState(lastRenderedState, state) &&
            lastRenderedNextShift == cachedNextShiftText &&
            lastRenderedLangEn == en &&
            lastRenderedDemo == isDemo &&
            lastRenderedThemeKey == themeKey &&
            lastRenderedBalanceKey == balKey &&
            lastRenderedCompletedKey == compKey
        ) {
            updateWorkingStatusPill(comp)
            updateOptionsToggleText()
            return
        }
        lastRenderedState = state
        lastRenderedNextShift = cachedNextShiftText
        lastRenderedLangEn = en
        lastRenderedDemo = isDemo
        lastRenderedThemeKey = themeKey
        lastRenderedBalanceKey = balKey
        lastRenderedCompletedKey = compKey
        renderState(state, comp)
    }

    private fun loadState(forceNetwork: Boolean, fromSwipe: Boolean = false) {
        val en = DemoModeHelper.isEnglish(context)
        val isDemo = DemoModeHelper.isDemoEnabled(context)
        loadJob?.cancel()
        moreStampsJob?.cancel()

        val epoch = SessionCookieStore.sessionEpoch
        if (epoch != lastSessionEpoch || lastDemoMode != isDemo) {
            lastSessionEpoch = epoch
            lastDemoMode = isDemo
            currentState = null
            lastNetworkFetchMs = 0L
            lastRenderedState = null
            cachedNextShiftText = null
            cachedWorkShifts = null
            cachedPeriodBalance = null
            lastRenderedCompletedKey = null
        }

        if (isDemo) {
            swipeRefresh.isRefreshing = false
            topLoadingBar.visibility = View.INVISIBLE
            txtStatus.text = "Demo"
            btnPunch.setOnClickListener { handlePunchClick() }
            val demoShifts = DemoModeHelper.generateDemoWorkShifts(context)
            cachedWorkShifts = demoShifts
            cachedNextShiftText = findNextUpcomingShiftText(demoShifts)
            val demoState = buildDemoState()
            currentState = demoState
            selectedReasonCodeId = demoState.defaultReasonCode
            renderStateIfChanged(demoState, forceRender = true)
            return
        }

        val baseUrl = UrlNormalizer.getSavedBaseUrl(context)
        if (baseUrl.isBlank()) {
            swipeRefresh.isRefreshing = false
            topLoadingBar.visibility = View.INVISIBLE
            txtStatus.text = ""
            workingPillBox.visibility = View.GONE
            workingPulseDot.visibility = View.GONE
            stopWorkingDotPulse()
            shiftProgressContainer.visibility = View.GONE
            txtPeriodBalance.visibility = View.GONE
            txtNextShift.visibility = View.GONE
            txtShiftTimes.visibility = View.VISIBLE
            txtShiftTimes.alpha = 1f
            txtShiftTimes.setTextColor(Color.parseColor(UiStyleHelper.textStrongHex(context)))
            txtShiftTimes.text = if (en) "Welcome" else "Tervetuloa"
            txtShiftWorkplace.visibility = View.VISIBLE
            txtShiftWorkplace.alpha = 1f
            txtShiftWorkplace.setTextColor(Color.parseColor(UiStyleHelper.accentHex(context)))
            txtShiftWorkplace.text = if (en) "Set organization ID in Settings" else "Aseta organisaatiotunnus asetuksista"
            txtShiftDetails.visibility = View.GONE
            txtShiftDetails.alpha = 1f
            lastRenderedState = null
            btnPunch.isEnabled = true
            btnPunch.text = if (en) "Open Settings" else "Avaa asetukset"
            applyPunchButtonStyle(
                mode = "SETTINGS",
                startColor = Color.parseColor("#2090D8"),
                endColor = Color.parseColor("#1675B5"),
                textColor = Color.WHITE,
                rippleHex = "#44FFFFFF",
                strokeHex = "#26FFFFFF",
                finalDrawable = UiStyleHelper.rippleGradientRoundedBg(context, "#2090D8", "#1675B5", 12f)
            )
            btnPunch.setOnClickListener { onOpenSettings() }
            return
        }

        btnPunch.setOnClickListener { handlePunchClick() }

        val existing = currentState
        val nowMs = System.currentTimeMillis()
        if (!forceNetwork && existing != null && !existing.fromCache && (nowMs - lastNetworkFetchMs) < 45_000L) {
            swipeRefresh.isRefreshing = false
            topLoadingBar.visibility = View.INVISIBLE
            txtStatus.text = UiStyleHelper.formatUpdatedLabel(context, lastNetworkFetchMs, isCache = false)
            renderStateIfChanged(existing)
            loadJob = scope.launch {
                val bal = withContext(Dispatchers.IO) { PeriodBalanceManager.computeCurrentPeriodBalance(context) }
                if (SessionCookieStore.sessionEpoch != epoch) return@launch
                cachedPeriodBalance = bal
                renderStateIfChanged(existing)
            }
            return
        }

        loadJob = scope.launch {
            var cached: StampingPageState? = existing
            var cachedAtMs: Long = lastNetworkFetchMs

            val diskResult = withContext(Dispatchers.IO) {
                val diskState = if (cached == null) NumeronApiClient.loadCachedStampingState(context) else cached
                val diskMs = if (cached == null) NumeronApiClient.getStampingCacheSavedAtMs(context) else cachedAtMs
                val shifts = if (forceNetwork || cachedWorkShifts == null) {
                    CalendarSyncHelper.loadCachedShifts(context)
                } else {
                    cachedWorkShifts
                }
                val nextShift = findNextUpcomingShiftText(shifts)
                val bal = PeriodBalanceManager.computeCurrentPeriodBalance(context)
                arrayOf<Any?>(diskState, diskMs, nextShift, bal, shifts)
            }
            if (SessionCookieStore.sessionEpoch != epoch) return@launch

            cached = diskResult[0] as? StampingPageState
            cachedAtMs = (diskResult[1] as? Long) ?: 0L
            cachedNextShiftText = diskResult[2] as? String
            cachedPeriodBalance = diskResult[3] as? PeriodBalanceResult
            @Suppress("UNCHECKED_CAST")
            cachedWorkShifts = diskResult[4] as? List<WorkShift>
            if (cached != null) {
                if (currentState == null) {
                    currentState = cached
                    selectedReasonCodeId = cached.defaultReasonCode
                }
                renderStateIfChanged(currentState ?: cached)
            }

            val blocked = withContext(Dispatchers.IO) {
                BackgroundAuthHelper.isCredentialBlocked(context)
            }
            if (SessionCookieStore.sessionEpoch != epoch) return@launch
            if (blocked) {
                swipeRefresh.isRefreshing = false
                topLoadingBar.visibility = View.INVISIBLE
                txtStatus.text = if (en) "Check login" else "Tarkista tunnukset"
                Toast.makeText(
                    context,
                    if (en) "Login failed – please check username and password in Settings"
                    else "Kirjautuminen epäonnistui – tarkista käyttäjätunnus ja salasana asetuksista",
                    Toast.LENGTH_LONG
                ).show()
                return@launch
            }

            if (!fromSwipe) {
                topLoadingBar.visibility = View.VISIBLE
            }
            txtStatus.text = if (cached != null && !forceNetwork) {
                if (en) "Updating…" else "Päivitetään…"
            } else {
                if (en) "Loading…" else "Ladataan…"
            }

            val fresh = NumeronApiClient.fetchStampingState(context, forceRefreshSession = false)
            if (SessionCookieStore.sessionEpoch != epoch) return@launch

            swipeRefresh.isRefreshing = false
            topLoadingBar.visibility = View.INVISIBLE
            if (fresh != null) {
                val fetchedAt = System.currentTimeMillis()
                lastNetworkFetchMs = fetchedAt
                currentState = fresh
                selectedReasonCodeId = fresh.defaultReasonCode
                if (cachedWorkShifts == null) {
                    val loadedShifts = withContext(Dispatchers.IO) { CalendarSyncHelper.loadCachedShifts(context) }
                    cachedWorkShifts = loadedShifts
                    cachedNextShiftText = findNextUpcomingShiftText(loadedShifts)
                } else {
                    cachedNextShiftText = findNextUpcomingShiftText(cachedWorkShifts)
                }
                txtStatus.text = UiStyleHelper.formatUpdatedLabel(context, fetchedAt, isCache = false)
                renderStateIfChanged(fresh)
                ShiftWidgetProvider.updateAllWidgets(context)
                QuickStampTileService.requestTileUpdate(context)
            } else {
                txtStatus.text = if (cached != null) {
                    UiStyleHelper.formatUpdatedLabel(context, cachedAtMs, isCache = true)
                        .ifEmpty { if (en) "Offline cache" else "Välimuisti" }
                } else {
                    if (en) "Load failed" else "Lataus epäonnistui"
                }
            }
        }
    }

    private fun renderState(state: StampingPageState, completed: CompletedShiftInfo? = detectCompletedShiftToday(state)) {
        val en = DemoModeHelper.isEnglish(context)
        val dimDisplayedShift = completed != null && !completed.displayedShiftIsUpcomingLater

        updateWorkingStatusPill(completed)
        updatePeriodBalanceBanner()

        if (state.shiftTimes.isNotEmpty()) {
            txtShiftTimes.visibility = View.VISIBLE
            txtShiftTimes.text = state.shiftTimes
            txtShiftTimes.setTextColor(Color.parseColor(if (dimDisplayedShift) UiStyleHelper.textMutedHex(context) else UiStyleHelper.textStrongHex(context)))
            txtShiftTimes.alpha = if (dimDisplayedShift) 0.78f else 1f
        } else {
            txtShiftTimes.visibility = View.GONE
            txtShiftTimes.alpha = 1f
        }

        if (state.shiftWorkplace.isNotEmpty()) {
            txtShiftWorkplace.visibility = View.VISIBLE
            txtShiftWorkplace.text = state.shiftWorkplace
            txtShiftWorkplace.setTextColor(Color.parseColor(if (dimDisplayedShift) UiStyleHelper.accentSoftHex(context) else UiStyleHelper.accentHex(context)))
            txtShiftWorkplace.alpha = if (dimDisplayedShift) 0.75f else 1f
        } else if (state.shiftTimes.isEmpty()) {
            txtShiftWorkplace.visibility = View.VISIBLE
            if (completed != null && completed.isNightShift) {
                txtShiftWorkplace.text = if (en) "Rest day after night shift" else "Lepopäivä yövuoron jälkeen"
                txtShiftWorkplace.setTextColor(Color.parseColor(UiStyleHelper.textMutedHex(context)))
                txtShiftWorkplace.alpha = 0.95f
            } else {
                txtShiftWorkplace.text = if (en) "No scheduled shift today" else "Ei suunniteltua työvuoroa tänään"
                txtShiftWorkplace.setTextColor(Color.parseColor(UiStyleHelper.accentHex(context)))
                txtShiftWorkplace.alpha = 1f
            }
        } else {
            txtShiftWorkplace.visibility = View.GONE
            txtShiftWorkplace.alpha = 1f
        }

        if (state.shiftDetails.isNotEmpty()) {
            txtShiftDetails.visibility = View.VISIBLE
            txtShiftDetails.text = state.shiftDetails
            txtShiftDetails.alpha = if (dimDisplayedShift) 0.72f else 1f
        } else {
            txtShiftDetails.visibility = View.GONE
            txtShiftDetails.alpha = 1f
        }

        val showNextShift = state.shiftTimes.isEmpty() || dimDisplayedShift
        if (showNextShift) {
            val nextInfo = findNextUpcomingShiftText(cachedWorkShifts) ?: cachedNextShiftText
            if (nextInfo != null) {
                txtNextShift.text = nextInfo
                txtNextShift.visibility = View.VISIBLE
            } else {
                txtNextShift.visibility = View.GONE
            }
        } else {
            txtNextShift.visibility = View.GONE
        }

        updateOptionsToggleText()

        val isOutNext = state.nextDirection.equals("OUT", ignoreCase = true)
        btnPunch.isEnabled = !isSubmitting && (state.nextDirection == "IN" || state.nextDirection == "OUT")
        btnPunch.text = state.punchButtonText.ifEmpty {
            if (en) {
                if (isOutNext) "Clock Out" else "Clock In"
            } else {
                if (isOutNext) "Leimaa Ulos" else "Leimaa Sisään"
            }
        }
        val isLightTheme = UiStyleHelper.isLight(context)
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
        } else if (!DemoModeHelper.isDemoEnabled(context) && state.nextDirection.equals("IN", ignoreCase = true) && !isClockInReadyWindow(state)) {
            val neutralColor = Color.parseColor(UiStyleHelper.headerCellHex(context))
            val borderHex = UiStyleHelper.borderHex(context)
            applyPunchButtonStyle(
                mode = "UNSCHEDULED_IN",
                startColor = neutralColor,
                endColor = neutralColor,
                textColor = Color.parseColor(UiStyleHelper.textSecondaryHex(context)),
                rippleHex = "#2294A3B8",
                strokeHex = borderHex,
                finalDrawable = UiStyleHelper.rippleHairlineBg(
                    context,
                    UiStyleHelper.headerCellHex(context),
                    12f,
                    "#2294A3B8",
                    borderHex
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
        }

        renderStampsTable(state.latestStamps)
        btnShowMore.visibility = if (state.hasMoreStamps) View.VISIBLE else View.GONE
    }

    private fun parseStampRowDateTime(row: StampHistoryRow): LocalDateTime? {
        val timeMatch = TIME_REGEX.find(row.timeText.trim()) ?: return null
        val hh = timeMatch.groupValues[1].toIntOrNull() ?: return null
        val mm = timeMatch.groupValues[2].toIntOrNull() ?: return null
        val time = try {
            LocalTime.of(hh, mm)
        } catch (_: Exception) {
            return null
        }

        val dayClean = row.dayText.trim().lowercase()
        val today = LocalDate.now()
        val date = when {
            dayClean == "tänään" || dayClean == "today" || dayClean == "idag" -> today
            dayClean == "eilen" || dayClean == "yesterday" || dayClean == "igår" -> today.minusDays(1)
            else -> {
                val m = DATE_DMY_REGEX.find(dayClean)
                if (m != null) {
                    try {
                        LocalDate.of(m.groupValues[3].toInt(), m.groupValues[2].toInt(), m.groupValues[1].toInt())
                    } catch (_: Exception) {
                        null
                    }
                } else {
                    null
                }
            }
        } ?: return null

        return LocalDateTime.of(date, time)
    }

    private fun parseShiftBounds(shiftTimes: String, referenceInDt: LocalDateTime?): Pair<LocalDateTime, LocalDateTime>? {
        val m = SHIFT_BOUNDS_REGEX.find(shiftTimes) ?: return null
        val sTime = try {
            LocalTime.of(m.groupValues[1].toInt(), m.groupValues[2].toInt())
        } catch (_: Exception) {
            return null
        }
        val eTime = try {
            LocalTime.of(m.groupValues[3].toInt(), m.groupValues[4].toInt())
        } catch (_: Exception) {
            return null
        }
        val baseDate = referenceInDt?.toLocalDate() ?: LocalDate.now()
        var startDt = LocalDateTime.of(baseDate, sTime)
        var endDt = LocalDateTime.of(if (eTime.isBefore(sTime)) baseDate.plusDays(1) else baseDate, eTime)
        val now = LocalDateTime.now()
        if (referenceInDt == null && eTime.isBefore(sTime) && now.toLocalTime().isBefore(eTime.plusHours(2))) {
            startDt = startDt.minusDays(1)
            endDt = endDt.minusDays(1)
        }
        return startDt to endDt
    }

    private fun updateShiftProgressBar(state: StampingPageState, inDt: LocalDateTime?) {
        val en = DemoModeHelper.isEnglish(context)
        if (!state.nextDirection.equals("OUT", ignoreCase = true) || state.shiftTimes.isBlank()) {
            shiftProgressContainer.visibility = View.GONE
            return
        }
        val bounds = parseShiftBounds(state.shiftTimes, inDt)
        if (bounds == null) {
            shiftProgressContainer.visibility = View.GONE
            return
        }
        val (shiftStart, shiftEnd) = bounds
        val totalMins = Duration.between(shiftStart, shiftEnd).toMinutes()
        if (totalMins <= 0L) {
            shiftProgressContainer.visibility = View.GONE
            return
        }
        val now = LocalDateTime.now()
        val elapsedMins = Duration.between(shiftStart, now).toMinutes()
        val remainingMins = Duration.between(now, shiftEnd).toMinutes()
        val ratio = (elapsedMins.toFloat() / totalMins.toFloat()).coerceIn(0f, 1f)
        val pct = (ratio * 100f).toInt().coerceIn(0, 100)

        val statusLabel = when {
            remainingMins > 0L -> {
                val dur = formatDurationCompact(remainingMins, en)
                if (en) "Remaining $dur • $pct%" else "Jäljellä $dur • $pct %"
            }
            remainingMins == 0L -> {
                if (en) "Shift complete • 100%" else "Vuoro täynnä • 100 %"
            }
            else -> {
                val over = formatDurationCompact(-remainingMins, en)
                if (en) "Overtime +$over" else "Ylitöillä +$over"
            }
        }
        txtShiftRemaining.text = statusLabel
        val fillColorHex = when {
            remainingMins < 0L -> "#F59E0B"
            ratio >= 0.85f -> "#22C55E"
            else -> "#38BDF8"
        }
        shiftProgressFill.background = UiStyleHelper.roundedBg(context, fillColorHex, fillColorHex, 99f, 0)

        val fillWeight = ratio.coerceIn(0.02f, 1f)
        (shiftProgressFill.layoutParams as LayoutParams).weight = fillWeight
        (shiftProgressRest.layoutParams as LayoutParams).weight = (1f - fillWeight).coerceAtLeast(0f)
        shiftProgressTrack.requestLayout()
        shiftProgressContainer.visibility = View.VISIBLE
    }

    private fun detectCompletedShiftToday(state: StampingPageState): CompletedShiftInfo? {
        if (!state.nextDirection.equals("IN", ignoreCase = true)) return null
        if (state.latestStamps.size < 2) return null

        val latest = state.latestStamps[0]
        val prev = state.latestStamps[1]
        if (latest.isIn || !prev.isIn) return null

        val outDt = parseStampRowDateTime(latest) ?: return null
        val inDt = parseStampRowDateTime(prev) ?: return null
        val now = LocalDateTime.now()

        if (outDt.toLocalDate() != now.toLocalDate() || outDt.isAfter(now.plusMinutes(5))) {
            return null
        }
        val actualMins = Duration.between(inDt, outDt).toMinutes()
        if (actualMins !in 15L..(20L * 60L)) return null

        val displayedBounds = if (state.shiftTimes.isNotBlank()) parseShiftBounds(state.shiftTimes, null) else null
        val displayedIsUpcomingLater = displayedBounds != null && displayedBounds.first.isAfter(outDt.plusHours(1))

        val shifts = cachedWorkShifts.orEmpty()
        val upcomingCandidates = mutableListOf<LocalDateTime>()
        for (s in shifts) {
            if (!s.isAllDayLeave && s.start.isAfter(outDt.plusMinutes(30)) && s.start.isAfter(now.minusMinutes(30))) {
                upcomingCandidates.add(s.start)
            }
        }
        if (displayedIsUpcomingLater && displayedBounds != null) {
            upcomingCandidates.add(displayedBounds.first)
        }
        val nextStart = upcomingCandidates.minOrNull()
        if (nextStart != null && Duration.between(now, nextStart).toMinutes() <= 120L) {
            return null
        }

        var plannedMins: Long? = null
        val matchedCached = shifts
            .filter { !it.isAllDayLeave }
            .map { it to abs(Duration.between(it.start, inDt).toMinutes()) }
            .filter { it.second <= 4L * 60L }
            .minByOrNull { it.second }
            ?.first
        if (matchedCached != null) {
            val dur = Duration.between(matchedCached.start, matchedCached.end).toMinutes()
            if (dur > 0L) plannedMins = dur
        } else if (state.shiftTimes.isNotBlank() && !displayedIsUpcomingLater) {
            val fb = parseShiftBounds(state.shiftTimes, inDt)
            if (fb != null && abs(Duration.between(fb.first, inDt).toMinutes()) <= 4L * 60L) {
                val dur = Duration.between(fb.first, fb.second).toMinutes()
                if (dur > 0L) plannedMins = dur
            }
        }

        val deltaMins = plannedMins?.let { actualMins - it }
        val isNight = inDt.toLocalDate().isBefore(outDt.toLocalDate())
        return CompletedShiftInfo(
            inDt = inDt,
            outDt = outDt,
            actualMinutes = actualMins,
            deltaMinutes = deltaMins,
            isNightShift = isNight,
            displayedShiftIsUpcomingLater = displayedIsUpcomingLater
        )
    }

    private fun formatDurationCompact(mins: Long, en: Boolean): String {
        val h = mins / 60L
        val m = mins % 60L
        return if (en) {
            if (h > 0L && m > 0L) "${h}h ${m}m" else if (h > 0L) "${h}h" else "${m}m"
        } else {
            if (h > 0L && m > 0L) "$h h $m min" else if (h > 0L) "$h h" else "$m min"
        }
    }

    private fun updateWorkingStatusPill(completedOverride: CompletedShiftInfo? = null) {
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
    }

    private fun findNextUpcomingShiftText(preloadedShifts: List<WorkShift>? = null): String? {
        val en = DemoModeHelper.isEnglish(context)
        val now = LocalDateTime.now()
        val shifts = preloadedShifts ?: if (DemoModeHelper.isDemoEnabled(context)) {
            DemoModeHelper.generateDemoWorkShifts(context)
        } else {
            CalendarSyncHelper.loadCachedShifts(context)
        }

        val nextFromShifts = shifts
            ?.filter { !it.isAllDayLeave && it.start.isAfter(now) }
            ?.minByOrNull { it.start }

        if (nextFromShifts != null) {
            val dow = (if (en) EN_DOW else FI_DOW)[nextFromShifts.start.dayOfWeek.value - 1]
            val datePart = nextFromShifts.start.format(FMT_SHORT_DATE)
            val timePart = "${nextFromShifts.start.format(FMT_TIME)}–${nextFromShifts.end.format(FMT_TIME)}"
            val locPart = nextFromShifts.location.takeIf { it.isNotBlank() }?.let { " • $it" }.orEmpty()
            return if (en) {
                "Next shift: $dow $datePart $timePart$locPart"
            } else {
                "Seuraava vuoro: $dow $datePart klo $timePart$locPart"
            }
        }

        if (!DemoModeHelper.isDemoEnabled(context)) {
            val today = now.toLocalDate()
            val months = listOf(java.time.YearMonth.from(today), java.time.YearMonth.from(today).plusMonths(1))
            var bestDt: LocalDateTime? = null
            var bestLabel = ""
            for (ym in months) {
                val monthCache = NumeronApiClient.loadMonthDisplayCache(context, ym.year, ym.monthValue) ?: continue
                for ((d, day) in monthCache.days) {
                    if (d.isBefore(today)) continue
                    for (sh in day.shifts) {
                        val sTime = try {
                            val parts = sh.startText.split(":")
                            LocalTime.of(parts[0].toInt(), parts[1].toInt())
                        } catch (_: Exception) {
                            null
                        } ?: continue
                        val eTime = try {
                            val parts = sh.endText.split(":")
                            LocalTime.of(parts[0].toInt(), parts[1].toInt())
                        } catch (_: Exception) {
                            null
                        }
                        val dt = LocalDateTime.of(d, sTime)
                        if (dt.isAfter(now) && (bestDt == null || dt.isBefore(bestDt))) {
                            bestDt = dt
                            val dow = (if (en) EN_DOW else FI_DOW)[d.dayOfWeek.value - 1]
                            val datePart = d.format(FMT_SHORT_DATE)
                            val endStr = eTime?.format(FMT_TIME) ?: sh.endText
                            val timePart = "${sTime.format(FMT_TIME)}–$endStr"
                            val locPart = sh.location.takeIf { it.isNotBlank() }?.let { " • $it" }.orEmpty()
                            bestLabel = if (en) {
                                "Next shift: $dow $datePart $timePart$locPart"
                            } else {
                                "Seuraava vuoro: $dow $datePart klo $timePart$locPart"
                            }
                        }
                    }
                }
            }
            if (bestDt != null && bestLabel.isNotEmpty()) {
                return bestLabel
            }
        }
        return null
    }

    private fun renderStampsTable(rows: List<StampHistoryRow>) {
        stampsListContainer.removeAllViews()
        val en = DemoModeHelper.isEnglish(context)
        val isDemo = DemoModeHelper.isDemoEnabled(context)
        val mutedHex = UiStyleHelper.textMutedHex(context)
        val dividerColor = Color.parseColor(UiStyleHelper.gridDividerHex(context))

        if (rows.isEmpty()) {
            stampsListContainer.addView(
                TextView(context).apply {
                    text = if (en) "No recent stamps" else "Ei viimeisimpiä leimauksia"
                    setTextColor(Color.parseColor(mutedHex))
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
                    setPadding(0, dp(6), 0, dp(6))
                }
            )
            return
        }

        val secondaryColor = Color.parseColor(UiStyleHelper.textSecondaryHex(context))
        val strongColor = Color.parseColor(UiStyleHelper.textStrongHex(context))
        val posColors = UiStyleHelper.positiveColors(context)
        val negColors = UiStyleHelper.negativeColors(context)
        val posFgColor = Color.parseColor(posColors.third)
        val negFgColor = Color.parseColor(negColors.third)

        for (i in rows.indices) {
            val row = rows[i]
            if (i > 0) {
                val divider = View(context).apply {
                    setBackgroundColor(dividerColor)
                }
                stampsListContainer.addView(divider, LayoutParams(LayoutParams.MATCH_PARENT, 1))
            }

            val rowView = LinearLayout(context).apply {
                orientation = HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(4), dp(12), dp(2), dp(12))
                if (!isDemo && row.rowId.isNotEmpty()) {
                    background = UiStyleHelper.rippleTransparentBg(context, 10f)
                    setOnClickListener { showStampFormSheet(stampId = row.rowId.toLongOrNull()) }
                }
            }

            val dayTv = TextView(context).apply {
                text = row.dayText
                setTextColor(secondaryColor)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                UiStyleHelper.applyTabularNums(this)
            }
            rowView.addView(dayTv, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1.2f))

            val timeTv = TextView(context).apply {
                text = row.timeText
                setTextColor(strongColor)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f)
                setTypeface(null, Typeface.BOLD)
                UiStyleHelper.applyTabularNums(this)
            }
            rowView.addView(timeTv, LayoutParams(0, LayoutParams.WRAP_CONTENT, 0.8f))

            val (badgeBg, badgeBorder, badgeFgColor) = if (row.isIn) {
                Triple(posColors.first, posColors.second, posFgColor)
            } else {
                Triple(negColors.first, negColors.second, negFgColor)
            }
            val dirBadge = TextView(context).apply {
                text = row.directionText
                setTextColor(badgeFgColor)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                setTypeface(null, Typeface.BOLD)
                background = UiStyleHelper.hairlineBg(context, badgeBg, 99f, badgeBorder)
                setPadding(dp(10), dp(4), dp(10), dp(4))
            }
            rowView.addView(dirBadge, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT))

            if (!isDemo && row.rowId.isNotEmpty()) {
                val arrow = ImageView(context).apply {
                    setImageDrawable(UiStyleHelper.tintedIconDrawable(context, R.drawable.ic_chevron_small, mutedHex))
                    scaleType = ImageView.ScaleType.CENTER_INSIDE
                }
                rowView.addView(
                    arrow,
                    LayoutParams(dp(18), dp(18)).apply {
                        marginStart = dp(6)
                    }
                )
            }

            stampsListContainer.addView(rowView, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        }
    }

    private fun showReasonCodeDialog() {
        val codes = currentState?.reasonCodes.orEmpty()
        if (codes.isEmpty()) return
        val en = DemoModeHelper.isEnglish(context)
        val altBg = UiStyleHelper.cardAltHex(context)
        val accentColor = Color.parseColor(UiStyleHelper.accentHex(context))
        val borderColor = Color.parseColor(UiStyleHelper.borderHex(context))
        val strongColor = Color.parseColor(UiStyleHelper.textStrongHex(context))
        val secondaryColor = Color.parseColor(UiStyleHelper.textSecondaryHex(context))
        val (infoBg, infoBd, _) = UiStyleHelper.infoColors(context)

        val root = LinearLayout(context).apply {
            orientation = VERTICAL
            setPadding(dp(20), dp(4), dp(20), dp(6))
        }
        root.addView(
            TextView(context).apply {
                text = if (en) "SELECT REASON CODE" else "VALITSE SYYKOODI"
                setTextColor(accentColor)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                setTypeface(null, Typeface.BOLD)
                letterSpacing = 0.06f
                setPadding(0, 0, 0, dp(12))
            }
        )

        val dialog = UiStyleHelper.createBottomSheetDialog(context, root)

        for (code in codes) {
            val isSelected = (code.id == selectedReasonCodeId)
            val row = LinearLayout(context).apply {
                orientation = HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = if (isSelected) {
                    UiStyleHelper.rippleHairlineBg(context, infoBg, 12f, strokeHex = infoBd)
                } else {
                    UiStyleHelper.rippleHairlineBg(context, altBg, 12f, strokeHex = null)
                }
                setPadding(dp(14), dp(12), dp(14), dp(12))
                setOnClickListener {
                    selectedReasonCodeId = code.id
                    updateOptionsToggleText()
                    dialog.dismiss()
                }
            }
            val dot = View(context).apply {
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(if (isSelected) accentColor else borderColor)
                }
            }
            row.addView(dot, LayoutParams(dp(10), dp(10)).apply { marginEnd = dp(12) })
            row.addView(
                TextView(context).apply {
                    text = code.label
                    setTextColor(if (isSelected) strongColor else secondaryColor)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f)
                    setTypeface(null, if (isSelected) Typeface.BOLD else Typeface.NORMAL)
                },
                LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f)
            )
            root.addView(
                row,
                LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                    bottomMargin = dp(8)
                }
            )
        }

        val btnCancel = Button(context).apply {
            text = if (en) "Cancel" else "Peruuta"
            isAllCaps = false
            setTextColor(Color.parseColor(UiStyleHelper.textMutedHex(context)))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            background = UiStyleHelper.rippleTransparentBg(context, 12f)
            setOnClickListener { dialog.dismiss() }
        }
        root.addView(btnCancel, LayoutParams(LayoutParams.MATCH_PARENT, dp(40)))
        dialog.show()
    }

    private fun showStampFormSheet(stampId: Long?) {
        val en = DemoModeHelper.isEnglish(context)
        if (DemoModeHelper.isDemoEnabled(context)) {
            Toast.makeText(
                context,
                if (en) "Demo mode: Stamp editing is disabled" else "Demotila: Leimauksen muokkaus ei ole käytössä demossa",
                Toast.LENGTH_SHORT
            ).show()
            return
        }
        val baseUrl = UrlNormalizer.getSavedBaseUrl(context)
        if (baseUrl.isBlank()) {
            Toast.makeText(
                context,
                if (en) "Set organization ID in settings first" else "Aseta ensin organisaatiotunnus asetuksista",
                Toast.LENGTH_LONG
            ).show()
            return
        }

        val targetId = stampId ?: 0L
        val isEdit = targetId > 0L
        val isLight = UiStyleHelper.isLight(context)
        val sheetAccentHex = if (isEdit) UiStyleHelper.accentHex(context) else (if (isLight) "#16A34A" else "#22C55E")
        val altBg = UiStyleHelper.cardAltHex(context)
        val btnBg = UiStyleHelper.headerCellHex(context)
        val primaryColor = Color.parseColor(UiStyleHelper.textPrimaryHex(context))
        val secondaryColor = Color.parseColor(UiStyleHelper.textSecondaryHex(context))
        val mutedColor = Color.parseColor(UiStyleHelper.textMutedHex(context))
        val accentColor = Color.parseColor(sheetAccentHex)

        val root = LinearLayout(context).apply {
            orientation = VERTICAL
            setPadding(dp(20), dp(4), dp(20), dp(8))
        }

        root.addView(
            TextView(context).apply {
                text = if (en) "TIME STAMPING" else "TYÖAIKALEIMAUS"
                setTextColor(accentColor)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                setTypeface(null, Typeface.BOLD)
                letterSpacing = 0.06f
            }
        )
        root.addView(
            TextView(context).apply {
                text = if (isEdit) {
                    if (en) "Edit stamp" else "Muokkaa leimausta"
                } else {
                    if (en) "New stamp" else "Uusi leimaus"
                }
                setTextColor(primaryColor)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 19f)
                setTypeface(null, Typeface.BOLD)
                setPadding(0, dp(2), 0, dp(10))
            }
        )

        val loadingBox = LinearLayout(context).apply {
            orientation = VERTICAL
            gravity = Gravity.CENTER
            setPadding(0, dp(28), 0, dp(28))
        }
        loadingBox.addView(
            ProgressBar(context).apply {
                isIndeterminate = true
                indeterminateTintList = ColorStateList.valueOf(accentColor)
            },
            LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT)
        )
        loadingBox.addView(
            TextView(context).apply {
                text = if (en) "Loading stamp details…" else "Haetaan leimauksen tietoja…"
                setTextColor(mutedColor)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                setPadding(0, dp(10), 0, 0)
            }
        )
        root.addView(loadingBox)

        val formBox = LinearLayout(context).apply {
            orientation = VERTICAL
            visibility = View.GONE
        }
        root.addView(formBox)

        val dialog = UiStyleHelper.createBottomSheetDialog(context, root, accentHex = sheetAccentHex)
        root.addView(
            createSheetCloseButton(en) { dialog.dismiss() },
            LayoutParams(LayoutParams.MATCH_PARENT, dp(40)).apply { topMargin = dp(6) }
        )
        dialog.show()

        scope.launch {
            val panelState = NumeronApiClient.fetchStampEditPanelState(context, targetId)
            if (!dialog.isShowing) return@launch
            loadingBox.visibility = View.GONE

            if (panelState == null) {
                formBox.visibility = View.VISIBLE
                val (errBg, errBd, errFg) = UiStyleHelper.negativeColors(context)
                formBox.addView(
                    TextView(context).apply {
                        text = if (en) "Could not load stamp form. Check connection and try again."
                        else "Leimauslomakkeen lataus epäonnistui. Tarkista yhteys ja yritä uudelleen."
                        setTextColor(Color.parseColor(errFg))
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
                        setTypeface(null, Typeface.BOLD)
                        background = UiStyleHelper.hairlineBg(context, errBg, 12f, errBd)
                        setPadding(dp(14), dp(12), dp(14), dp(12))
                    }
                )
                return@launch
            }

            var selectedDir = panelState.direction
            var reasonList = panelState.reasonCodes.ifEmpty {
                currentState?.reasonCodes.orEmpty().ifEmpty {
                    listOf(StampReasonCode(0, if (en) "Normal working time" else "Normaali työaika"))
                }
            }
            var selectedRcId = panelState.selectedReasonCodeId
            var selectedDate = try {
                LocalDate.parse(panelState.dateText, FMT_FULL_DATE)
            } catch (_: Exception) {
                LocalDate.now()
            }
            var selectedTime = try {
                val parts = panelState.timeText.split(":")
                LocalTime.of(parts[0].toInt(), parts[1].toInt())
            } catch (_: Exception) {
                LocalTime.now().withSecond(0).withNano(0)
            }

            if (panelState.currentSummary.isNotEmpty()) {
                val curCard = LinearLayout(context).apply {
                    orientation = VERTICAL
                    background = UiStyleHelper.hairlineBg(context, altBg, 12f)
                    setPadding(dp(12), dp(10), dp(12), dp(10))
                }
                curCard.addView(
                    TextView(context).apply {
                        text = if (en) "CURRENT STAMP" else "NYKYINEN LEIMAUS"
                        setTextColor(mutedColor)
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                        setTypeface(null, Typeface.BOLD)
                        letterSpacing = 0.05f
                    }
                )
                curCard.addView(
                    TextView(context).apply {
                        text = panelState.currentSummary
                        setTextColor(primaryColor)
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                        setTypeface(null, Typeface.BOLD)
                        setPadding(0, dp(2), 0, 0)
                        UiStyleHelper.applyTabularNums(this)
                    }
                )
                formBox.addView(
                    curCard,
                    LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(10) }
                )
            }

            fun makeFieldLabel(label: String): TextView = TextView(context).apply {
                text = label
                setTextColor(mutedColor)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                setTypeface(null, Typeface.BOLD)
                setPadding(dp(2), dp(6), 0, dp(4))
            }

            // Suunta (Sisään / Ulos)
            formBox.addView(makeFieldLabel(if (en) "Direction" else "Suunta"))
            val dirBar = UiStyleHelper.SlidingSegmentBar(context, paddingDp = 3).apply {
                applyTheme(altBg)
            }
            val btnDirIn = Button(context).apply {
                text = if (en) "In" else "Sisään"
                isAllCaps = false
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
                minWidth = 0
                minimumWidth = 0
                minHeight = 0
                minimumHeight = dp(36)
            }
            val btnDirOut = Button(context).apply {
                text = if (en) "Out" else "Ulos"
                isAllCaps = false
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
                minWidth = 0
                minimumWidth = 0
                minHeight = 0
                minimumHeight = dp(36)
            }
            dirBar.addSegmentButton(btnDirIn, heightDp = 36)
            dirBar.addSegmentButton(btnDirOut, heightDp = 36)
            dirBar.selectIndex(if (selectedDir == "OUT") 1 else 0, animate = false)
            formBox.addView(
                dirBar,
                LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(6) }
            )

            // Syykoodi
            formBox.addView(makeFieldLabel(if (en) "Reason code" else "Syykoodi"))
            val btnRc = Button(context).apply {
                isAllCaps = false
                gravity = Gravity.START or Gravity.CENTER_VERTICAL
                setTextColor(primaryColor)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                background = UiStyleHelper.rippleHairlineBg(context, altBg, 12f)
                setPadding(dp(12), dp(10), dp(10), dp(10))
                compoundDrawablePadding = dp(6)
                setCompoundDrawables(
                    null,
                    null,
                    UiStyleHelper.tintedIconDrawable(context, R.drawable.ic_chevron_down, UiStyleHelper.textMutedHex(context), 18),
                    null
                )
            }
            fun refreshRcButton() {
                val cur = reasonList.firstOrNull { it.id == selectedRcId } ?: reasonList.firstOrNull()
                if (cur != null) {
                    selectedRcId = cur.id
                    btnRc.text = cur.label
                }
            }
            refreshRcButton()
            formBox.addView(
                btnRc,
                LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(6) }
            )

            fun reloadReasonCodesForCurrentSelection() {
                scope.launch {
                    val updatedCodes = NumeronApiClient.fetchForgottenStampReasonCodes(
                        context = context,
                        date = selectedDate,
                        time = selectedTime,
                        direction = selectedDir,
                        stampId = panelState.stampId
                    )
                    if (dialog.isShowing && !updatedCodes.isNullOrEmpty()) {
                        reasonList = updatedCodes
                        refreshRcButton()
                    }
                }
            }

            btnDirIn.setOnClickListener {
                if (selectedDir != "IN") {
                    UiStyleHelper.performTickHaptic(it)
                    selectedDir = "IN"
                    dirBar.selectIndex(0, animate = true)
                    reloadReasonCodesForCurrentSelection()
                }
            }
            btnDirOut.setOnClickListener {
                if (selectedDir != "OUT") {
                    UiStyleHelper.performTickHaptic(it)
                    selectedDir = "OUT"
                    dirBar.selectIndex(1, animate = true)
                    reloadReasonCodesForCurrentSelection()
                }
            }

            btnRc.setOnClickListener {
                if (reasonList.isEmpty()) return@setOnClickListener
                val rcRoot = LinearLayout(context).apply {
                    orientation = VERTICAL
                    setPadding(dp(20), dp(4), dp(20), dp(6))
                }
                rcRoot.addView(
                    TextView(context).apply {
                        text = if (en) "SELECT REASON CODE" else "VALITSE SYYKOODI"
                        setTextColor(accentColor)
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                        setTypeface(null, Typeface.BOLD)
                        letterSpacing = 0.06f
                        setPadding(0, 0, 0, dp(10))
                    }
                )
                val rcDialog = UiStyleHelper.createBottomSheetDialog(context, rcRoot, accentHex = sheetAccentHex)
                val (infoBg, infoBd, _) = UiStyleHelper.infoColors(context)
                for (code in reasonList) {
                    val active = code.id == selectedRcId
                    val rowBtn = Button(context).apply {
                        text = code.label
                        isAllCaps = false
                        gravity = Gravity.START or Gravity.CENTER_VERTICAL
                        setTextColor(if (active) primaryColor else secondaryColor)
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                        setTypeface(null, if (active) Typeface.BOLD else Typeface.NORMAL)
                        background = if (active) {
                            UiStyleHelper.rippleHairlineBg(context, infoBg, 12f, strokeHex = infoBd)
                        } else {
                            UiStyleHelper.rippleHairlineBg(context, altBg, 12f, strokeHex = null)
                        }
                        setPadding(dp(14), dp(11), dp(14), dp(11))
                        setOnClickListener {
                            UiStyleHelper.performTickHaptic(it)
                            selectedRcId = code.id
                            refreshRcButton()
                            rcDialog.dismiss()
                        }
                    }
                    rcRoot.addView(
                        rowBtn,
                        LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(8) }
                    )
                }
                rcDialog.show()
            }

            // Päivämäärä ja Kellonaika rinnakkain
            val dateTimeRow = LinearLayout(context).apply { orientation = HORIZONTAL }
            val dateCol = LinearLayout(context).apply { orientation = VERTICAL }
            dateCol.addView(makeFieldLabel(if (en) "Date" else "Päivämäärä"))
            val btnDate = Button(context).apply {
                text = selectedDate.format(FMT_FULL_DATE)
                isAllCaps = false
                gravity = Gravity.START or Gravity.CENTER_VERTICAL
                setTextColor(if (panelState.isDateLocked) mutedColor else primaryColor)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                background = UiStyleHelper.rippleHairlineBg(context, altBg, 12f)
                setPadding(dp(12), dp(10), dp(12), dp(10))
                UiStyleHelper.applyTabularNums(this)
                isEnabled = !panelState.isDateLocked
                alpha = if (panelState.isDateLocked) 0.65f else 1f
                setOnClickListener {
                    UiStyleHelper.performTickHaptic(it)
                    android.app.DatePickerDialog(
                        context,
                        { _, y, m, d ->
                            selectedDate = LocalDate.of(y, m + 1, d)
                            text = selectedDate.format(FMT_FULL_DATE)
                            reloadReasonCodesForCurrentSelection()
                        },
                        selectedDate.year,
                        selectedDate.monthValue - 1,
                        selectedDate.dayOfMonth
                    ).show()
                }
            }
            dateCol.addView(btnDate, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

            val timeCol = LinearLayout(context).apply { orientation = VERTICAL }
            timeCol.addView(makeFieldLabel(if (en) "Time" else "Kellonaika"))
            val btnTime = Button(context).apply {
                text = selectedTime.format(FMT_TIME)
                isAllCaps = false
                gravity = Gravity.START or Gravity.CENTER_VERTICAL
                setTextColor(primaryColor)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                background = UiStyleHelper.rippleHairlineBg(context, altBg, 12f)
                setPadding(dp(12), dp(10), dp(12), dp(10))
                UiStyleHelper.applyTabularNums(this)
                setOnClickListener {
                    UiStyleHelper.performTickHaptic(it)
                    android.app.TimePickerDialog(
                        context,
                        { _, h, min ->
                            selectedTime = LocalTime.of(h, min)
                            text = selectedTime.format(FMT_TIME)
                        },
                        selectedTime.hour,
                        selectedTime.minute,
                        true
                    ).show()
                }
            }
            timeCol.addView(btnTime, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

            dateTimeRow.addView(dateCol, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1.15f).apply { marginEnd = dp(8) })
            dateTimeRow.addView(timeCol, LayoutParams(0, LayoutParams.WRAP_CONTENT, 0.85f))
            formBox.addView(
                dateTimeRow,
                LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(6) }
            )

            if (panelState.timeWindowHint.isNotEmpty()) {
                val (infBg, infBd, infFg) = UiStyleHelper.infoColors(context)
                formBox.addView(
                    TextView(context).apply {
                        text = panelState.timeWindowHint
                        setTextColor(Color.parseColor(infFg))
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                        background = UiStyleHelper.hairlineBg(context, infBg, 10f, infBd)
                        setPadding(dp(10), dp(8), dp(10), dp(8))
                    },
                    LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                        topMargin = dp(2)
                        bottomMargin = dp(6)
                    }
                )
            }

            // Lisätiedot / selite
            val commentLabelText = if (isEdit) {
                if (en) "Comment (required for edit/delete)" else "Lisätiedot (pakollinen muokattaessa/poistettaessa)"
            } else {
                if (en) "Comment" else "Lisätiedot"
            }
            formBox.addView(makeFieldLabel(commentLabelText))

            val txtCounter = TextView(context).apply {
                setTextColor(mutedColor)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                setPadding(dp(2), dp(4), 0, dp(8))
                UiStyleHelper.applyTabularNums(this)
            }
            fun updateCounter(len: Int) {
                val rem = (255 - len).coerceAtLeast(0)
                txtCounter.text = if (en) "Characters left: $rem" else "Merkkejä jäljellä: $rem"
            }

            val editSheetComment = EditText(context).apply {
                setText(panelState.commentText)
                hint = if (en) "Write a note" else "Kirjoita selite"
                setTextColor(primaryColor)
                setHintTextColor(Color.parseColor(UiStyleHelper.textHintHex(context)))
                textSize = 14f
                minLines = 2
                maxLines = 4
                gravity = Gravity.TOP or Gravity.START
                background = UiStyleHelper.hairlineBg(context, altBg, 12f)
                setPadding(dp(12), dp(10), dp(12), dp(10))
                filters = arrayOf(InputFilter.LengthFilter(255))
                addTextChangedListener(object : TextWatcher {
                    override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                    override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
                    override fun afterTextChanged(s: Editable?) {
                        updateCounter(s?.length ?: 0)
                    }
                })
            }
            updateCounter(panelState.commentText.length)
            formBox.addView(editSheetComment, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
            formBox.addView(txtCounter, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

            val txtSheetError = TextView(context).apply {
                val (errBg, errBd, errFg) = UiStyleHelper.negativeColors(context)
                setTextColor(Color.parseColor(errFg))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                setTypeface(null, Typeface.BOLD)
                background = UiStyleHelper.hairlineBg(context, errBg, 10f, errBd)
                setPadding(dp(12), dp(9), dp(12), dp(9))
                visibility = View.GONE
            }
            formBox.addView(
                txtSheetError,
                LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(8) }
            )

            val btnSaveSheet = Button(context).apply {
                text = if (en) "Save" else "Tallenna"
                isAllCaps = false
                setTextColor(Color.WHITE)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
                setTypeface(null, Typeface.BOLD)
                background = UiStyleHelper.rippleGradientRoundedBg(context, "#16A34A", "#15803D", 12f)
                UiStyleHelper.attachPressScale(this)
            }
            val btnDeleteSheet = Button(context).apply {
                val (negBg, negBd, negFg) = UiStyleHelper.negativeColors(context)
                text = if (en) "Delete" else "Poista"
                isAllCaps = false
                setTextColor(Color.parseColor(negFg))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                setTypeface(null, Typeface.BOLD)
                background = UiStyleHelper.rippleHairlineBg(context, negBg, 12f, "#33F87171", negBd)
                visibility = if (panelState.canDelete) View.VISIBLE else View.GONE
            }

            fun setSheetBusy(busy: Boolean) {
                btnSaveSheet.isEnabled = !busy
                btnDeleteSheet.isEnabled = !busy
                btnSaveSheet.alpha = if (busy) 0.6f else 1f
                btnDeleteSheet.alpha = if (busy) 0.6f else 1f
            }

            btnSaveSheet.setOnClickListener {
                val note = editSheetComment.text?.toString()?.trim().orEmpty()
                if (isEdit && note.isEmpty()) {
                    UiStyleHelper.performStampErrorHaptic(context)
                    txtSheetError.text = if (en) "Please enter a comment when editing a stamp." else "Kirjoita selite leimausta muokattaessa."
                    txtSheetError.visibility = View.VISIBLE
                    return@setOnClickListener
                }
                txtSheetError.visibility = View.GONE
                setSheetBusy(true)
                scope.launch saveStampJob@{
                    val res = NumeronApiClient.saveEditedOrMissingStamp(
                        context = context,
                        stampId = panelState.stampId,
                        direction = selectedDir,
                        reasonCodeId = selectedRcId,
                        date = selectedDate,
                        time = selectedTime,
                        comment = note
                    )
                    if (!dialog.isShowing) return@saveStampJob
                    setSheetBusy(false)
                    when (res) {
                        is StampSubmitResult.Success -> {
                            UiStyleHelper.performStampSuccessHaptic(context)
                            dialog.dismiss()
                            res.updatedState?.let {
                                currentState = it
                                selectedReasonCodeId = it.defaultReasonCode
                                lastNetworkFetchMs = System.currentTimeMillis()
                                renderStateIfChanged(it, forceRender = true)
                            } ?: loadState(forceNetwork = true, fromSwipe = false)
                            ShiftWidgetProvider.updateAllWidgets(context)
                            QuickStampTileService.requestTileUpdate(context)
                            Toast.makeText(
                                context,
                                if (en) "Stamp saved" else "Leimaus tallennettu",
                                Toast.LENGTH_SHORT
                            ).show()
                        }
                        is StampSubmitResult.ValidationRejected -> {
                            UiStyleHelper.performStampErrorHaptic(context)
                            txtSheetError.text = res.message
                            txtSheetError.visibility = View.VISIBLE
                        }
                        is StampSubmitResult.Failed -> {
                            UiStyleHelper.performStampErrorHaptic(context)
                            txtSheetError.text = res.message
                            txtSheetError.visibility = View.VISIBLE
                        }
                        else -> {}
                    }
                }
            }

            btnDeleteSheet.setOnClickListener {
                val note = editSheetComment.text?.toString()?.trim().orEmpty()
                if (note.isEmpty()) {
                    UiStyleHelper.performStampErrorHaptic(context)
                    txtSheetError.text = if (en) "Please enter a comment before deleting." else "Kirjoita selite ennen leimauksen poistoa."
                    txtSheetError.visibility = View.VISIBLE
                    return@setOnClickListener
                }
                UiStyleHelper.performTickHaptic(it)
                val confirmRoot = LinearLayout(context).apply {
                    orientation = VERTICAL
                    setPadding(dp(20), dp(4), dp(20), dp(8))
                }
                confirmRoot.addView(
                    TextView(context).apply {
                        text = if (en) "DELETE STAMP" else "POISTA LEIMAUS"
                        setTextColor(Color.parseColor(UiStyleHelper.negativeTextHex(context)))
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                        setTypeface(null, Typeface.BOLD)
                        letterSpacing = 0.06f
                    }
                )
                confirmRoot.addView(
                    TextView(context).apply {
                        text = if (en) "Are you sure you want to delete this stamp?" else "Haluatko varmasti poistaa tämän leimauksen?"
                        setTextColor(secondaryColor)
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                        setPadding(0, dp(8), 0, dp(16))
                    }
                )
                val confirmSheet = UiStyleHelper.createBottomSheetDialog(context, confirmRoot)
                val cRow = LinearLayout(context).apply { orientation = HORIZONTAL }
                val bNo = Button(context).apply {
                    text = if (en) "Cancel" else "Peruuta"
                    isAllCaps = false
                    setTextColor(secondaryColor)
                    background = UiStyleHelper.rippleHairlineBg(context, btnBg, 12f)
                    setOnClickListener { confirmSheet.dismiss() }
                }
                val bYes = Button(context).apply {
                    text = if (en) "Delete" else "Poista"
                    isAllCaps = false
                    setTextColor(Color.WHITE)
                    setTypeface(null, Typeface.BOLD)
                    background = UiStyleHelper.rippleGradientRoundedBg(context, "#DC2626", "#B91C1C", 12f)
                    setOnClickListener {
                        confirmSheet.dismiss()
                        txtSheetError.visibility = View.GONE
                        setSheetBusy(true)
                        scope.launch deleteStampJob@{
                            val delRes = NumeronApiClient.deleteStamp(context, panelState.stampId, note)
                            if (!dialog.isShowing) return@deleteStampJob
                            setSheetBusy(false)
                            when (delRes) {
                                is StampSubmitResult.Success -> {
                                    UiStyleHelper.performStampSuccessHaptic(context)
                                    dialog.dismiss()
                                    delRes.updatedState?.let {
                                        currentState = it
                                        lastNetworkFetchMs = System.currentTimeMillis()
                                        renderStateIfChanged(it, forceRender = true)
                                    } ?: loadState(forceNetwork = true, fromSwipe = false)
                                    ShiftWidgetProvider.updateAllWidgets(context)
                                    QuickStampTileService.requestTileUpdate(context)
                                    Toast.makeText(
                                        context,
                                        if (en) "Stamp deleted" else "Leimaus poistettu",
                                        Toast.LENGTH_SHORT
                                    ).show()
                                }
                                is StampSubmitResult.ValidationRejected -> {
                                    UiStyleHelper.performStampErrorHaptic(context)
                                    txtSheetError.text = delRes.message
                                    txtSheetError.visibility = View.VISIBLE
                                }
                                is StampSubmitResult.Failed -> {
                                    UiStyleHelper.performStampErrorHaptic(context)
                                    txtSheetError.text = delRes.message
                                    txtSheetError.visibility = View.VISIBLE
                                }
                                else -> {}
                            }
                        }
                    }
                }
                cRow.addView(bNo, LayoutParams(0, dp(44), 1f).apply { marginEnd = dp(8) })
                cRow.addView(bYes, LayoutParams(0, dp(44), 1f))
                confirmRoot.addView(cRow)
                confirmSheet.show()
            }

            formBox.addView(btnSaveSheet, LayoutParams(LayoutParams.MATCH_PARENT, dp(46)))
            if (panelState.canDelete) {
                formBox.addView(
                    btnDeleteSheet,
                    LayoutParams(LayoutParams.MATCH_PARENT, dp(42)).apply { topMargin = dp(8) }
                )
            }
            formBox.visibility = View.VISIBLE
        }
    }

    private fun createSheetCloseButton(en: Boolean, onClick: () -> Unit): Button =
        Button(context).apply {
            text = if (en) "Close" else "Sulje"
            isAllCaps = false
            setTextColor(Color.parseColor(UiStyleHelper.textMutedHex(context)))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            background = UiStyleHelper.rippleTransparentBg(context, 12f)
            setOnClickListener { onClick() }
        }

    private fun recentStampTimeLabel(): String? {
        val nowMs = System.currentTimeMillis()
        if (lastSuccessfulStampMs > 0L && (nowMs - lastSuccessfulStampMs) in 0L..(4L * 60_000L)) {
            return Instant.ofEpochMilli(lastSuccessfulStampMs)
                .atZone(ZoneId.systemDefault())
                .toLocalTime()
                .format(FMT_TIME)
        }
        val latest = currentState?.latestStamps?.firstOrNull() ?: return null
        val dt = parseStampRowDateTime(latest) ?: return null
        val diffMins = Duration.between(dt, LocalDateTime.now()).toMinutes()
        return if (diffMins in 0L..4L) dt.format(FMT_TIME) else null
    }

    private fun findUpcomingShiftStartForClockIn(state: StampingPageState): LocalDateTime? {
        val now = LocalDateTime.now()
        val today = now.toLocalDate()
        if (state.shiftTimes.isNotBlank()) {
            val bounds = parseShiftBounds(state.shiftTimes, null)
            if (bounds != null && now.isBefore(bounds.second)) {
                return bounds.first
            }
        }
        val shifts = cachedWorkShifts.orEmpty()
        for (s in shifts) {
            if (s.isAllDayLeave) continue
            if ((s.start.toLocalDate() == today || (!now.isBefore(s.start.minusHours(4)) && now.isBefore(s.end))) &&
                now.isBefore(s.end)
            ) {
                return s.start
            }
        }
        return null
    }

    private fun isClockInReadyWindow(state: StampingPageState): Boolean {
        val shiftStart = findUpcomingShiftStartForClockIn(state) ?: return false
        val now = LocalDateTime.now()
        return !now.isBefore(shiftStart.minusMinutes(90))
    }

    private fun hasScheduledShiftForClockIn(state: StampingPageState): Boolean {
        val now = LocalDateTime.now()
        val today = now.toLocalDate()
        if (state.shiftTimes.isNotBlank()) {
            val bounds = parseShiftBounds(state.shiftTimes, null)
            return if (bounds != null) {
                !now.isBefore(bounds.first.minusHours(4)) && now.isBefore(bounds.second)
            } else {
                true
            }
        }
        val shifts = cachedWorkShifts.orEmpty()
        for (s in shifts) {
            if (s.isAllDayLeave) continue
            if ((s.start.toLocalDate() == today || (!now.isBefore(s.start.minusHours(4)) && now.isBefore(s.end))) &&
                !now.isBefore(s.start.minusHours(4)) &&
                now.isBefore(s.end)
            ) {
                return true
            }
        }
        return false
    }

    private fun detectEarlyClockOut(state: StampingPageState): Pair<Long, LocalDateTime>? {
        if (!state.nextDirection.equals("OUT", ignoreCase = true)) return null
        val latestIn = state.latestStamps.firstOrNull { it.isIn }
        val inDt = latestIn?.let { parseStampRowDateTime(it) }
        val now = LocalDateTime.now()

        var bounds = if (state.shiftTimes.isNotBlank()) parseShiftBounds(state.shiftTimes, inDt) else null
        if (bounds == null) {
            val matched = cachedWorkShifts.orEmpty()
                .filter { !it.isAllDayLeave }
                .firstOrNull { s ->
                    if (inDt != null) {
                        abs(Duration.between(s.start, inDt).toMinutes()) <= 4L * 60L
                    } else {
                        !now.isBefore(s.start.minusHours(1)) && now.isBefore(s.end.plusHours(2))
                    }
                }
            if (matched != null) {
                bounds = matched.start to matched.end
            }
        }
        val (_, shiftEnd) = bounds ?: return null
        val remainingMins = Duration.between(now, shiftEnd).toMinutes()
        return if (remainingMins in 30L..(16L * 60L)) {
            remainingMins to shiftEnd
        } else {
            null
        }
    }

    private fun handlePunchClick() {
        if (isSubmitting) return
        UiStyleHelper.performTickHaptic(btnPunch, strong = true)

        val state = currentState
        val isDemo = DemoModeHelper.isDemoEnabled(context)
        val completedToday = if (state != null && !isDemo) detectCompletedShiftToday(state) else null
        val recentTime = recentStampTimeLabel()
        val earlyClockOut = if (state != null && !isDemo) detectEarlyClockOut(state) else null
        val upcomingShiftStart = if (state != null && !isDemo && state.nextDirection.equals("IN", ignoreCase = true)) {
            findUpcomingShiftStartForClockIn(state)
        } else {
            null
        }
        val earlyClockIn = state != null &&
            !isDemo &&
            state.nextDirection.equals("IN", ignoreCase = true) &&
            !isClockInReadyWindow(state)

        val needConfirm = !isDemo && (
            recentTime != null ||
                completedToday != null ||
                earlyClockOut != null ||
                earlyClockIn
            )
        if (needConfirm) {
            val en = DemoModeHelper.isEnglish(context)
            val root = LinearLayout(context).apply {
                orientation = VERTICAL
                setPadding(dp(20), dp(4), dp(20), dp(8))
            }
            val headerTxt = when {
                recentTime != null -> if (en) "CONFIRM STAMP" else "VAHVISTA LEIMAUS"
                completedToday != null -> if (en) "SHIFT ALREADY COMPLETED" else "VUORO JO PÄÄTTYNYT"
                earlyClockOut != null -> if (en) "EARLY CLOCK-OUT" else "AIKAINEN ULOSLEIMAUS"
                upcomingShiftStart != null -> if (en) "EARLY CLOCK-IN" else "AIKAINEN SISÄÄNLEIMAUS"
                else -> if (en) "NO SCHEDULED SHIFT" else "EI SUUNNITELTUA TYÖVUOROA"
            }
            val outTimeStr = completedToday?.outDt?.format(FMT_TIME).orEmpty()
            val bodyTxt = when {
                recentTime != null -> {
                    if (en) "You recorded a stamp just a moment ago ($recentTime). Do you want to stamp again?"
                    else "Teit leimauksen juuri äsken (klo $recentTime). Haluatko varmasti leimata uudelleen?"
                }
                completedToday != null -> {
                    if (en) "You already clocked out today at $outTimeStr. Are you sure you want to clock in again?"
                    else "Olet jo leimannut ulos tänään klo $outTimeStr. Haluatko varmasti leimata sisään uudelleen?"
                }
                earlyClockOut != null -> {
                    val (remMins, endDt) = earlyClockOut
                    val endStr = endDt.format(FMT_TIME)
                    val remStr = formatDurationCompact(remMins, en)
                    if (en) "Your shift does not end until $endStr ($remStr remaining). Are you sure you want to clock out now?"
                    else "Työvuorosi päättyy vasta klo $endStr (jäljellä $remStr). Haluatko varmasti leimata ulos nyt?"
                }
                upcomingShiftStart != null -> {
                    val startStr = upcomingShiftStart.format(FMT_TIME)
                    if (en) "Your shift does not start until $startStr (more than 1.5h away). Clock in now?"
                    else "Työvuorosi alkaa vasta klo $startStr (yli 1,5 h päässä). Leimataanko sisään nyt?"
                }
                else -> {
                    if (en) "You have no scheduled shift today. Are you sure you want to clock in?"
                    else "Sinulle ei ole merkitty työvuoroa tälle päivälle. Haluatko varmasti leimata sisään?"
                }
            }
            root.addView(
                TextView(context).apply {
                    text = headerTxt
                    setTextColor(Color.parseColor(UiStyleHelper.warningIconHex(context)))
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                    setTypeface(null, Typeface.BOLD)
                    letterSpacing = 0.06f
                }
            )
            root.addView(
                TextView(context).apply {
                    text = bodyTxt
                    setTextColor(Color.parseColor(UiStyleHelper.textSoftHex(context)))
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f)
                    setPadding(0, dp(8), 0, dp(16))
                    UiStyleHelper.applyTabularNums(this)
                }
            )
            val dialog = UiStyleHelper.createBottomSheetDialog(context, root)
            val btnRow = LinearLayout(context).apply { orientation = HORIZONTAL }
            val btnCancel = Button(context).apply {
                text = if (en) "Cancel" else "Peruuta"
                isAllCaps = false
                setTextColor(Color.parseColor(UiStyleHelper.textSecondaryHex(context)))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                background = UiStyleHelper.rippleHairlineBg(context, UiStyleHelper.headerCellHex(context), 12f)
                setOnClickListener { dialog.dismiss() }
            }
            val btnConfirm = Button(context).apply {
                text = if (en) "Stamp" else "Leimaa"
                isAllCaps = false
                setTextColor(Color.WHITE)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                setTypeface(null, Typeface.BOLD)
                background = UiStyleHelper.rippleGradientRoundedBg(context, "#D97706", "#B45309", 12f)
                UiStyleHelper.attachPressScale(this)
                setOnClickListener {
                    dialog.dismiss()
                    executePunchNow()
                }
            }
            btnRow.addView(btnCancel, LayoutParams(0, dp(44), 1f).apply { marginEnd = dp(8) })
            btnRow.addView(btnConfirm, LayoutParams(0, dp(44), 1f))
            root.addView(btnRow)
            dialog.show()
            return
        }

        executePunchNow()
    }

    private fun executePunchNow() {
        val en = DemoModeHelper.isEnglish(context)

        if (DemoModeHelper.isDemoEnabled(context)) {
            val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            val currentlyIn = prefs.getBoolean("demo_stamped_in", false)
            val wantIn = !currentlyIn
            recordDemoStamp(wantIn)
            UiStyleHelper.performStampSuccessHaptic(context)
            editComment.setText("")
            ShiftReminderReceiver.cancelActiveStampNotifications(context)
            ShiftWidgetProvider.updateAllWidgets(context)
            QuickStampTileService.requestTileUpdate(context)
            val dirLabel = if (en) (if (wantIn) "In" else "Out") else (if (wantIn) "Sisään" else "Ulos")
            Toast.makeText(
                context,
                if (en) "Demo stamp recorded ($dirLabel)" else "Demoleimaus tallennettu ($dirLabel)",
                Toast.LENGTH_SHORT
            ).show()
            loadState(forceNetwork = false, fromSwipe = false)
            return
        }

        val state = currentState
        val comment = editComment.text?.toString()?.trim().orEmpty()
        setControlsBusy(true, if (en) "Recording stamp…" else "Lähetetään leimausta…")

        scope.launch {
            val result = NumeronApiClient.performDirectStamp(
                context = context,
                currentState = state,
                reasonCodeId = selectedReasonCodeId,
                comment = comment,
                expectedDirection = null,
                onStatusUpdate = { msg -> post { txtStatus.text = msg } }
            )
            setControlsBusy(false, "")

            when (result) {
                is StampSubmitResult.Success -> {
                    UiStyleHelper.performStampSuccessHaptic(context)
                    lastSuccessfulStampMs = System.currentTimeMillis()
                    lastNetworkFetchMs = lastSuccessfulStampMs
                    editComment.setText("")
                    isOptionsExpanded = false
                    optionsContainer.visibility = View.GONE
                    val dirLabel = if (en) {
                        if (result.directionUsed == "IN") "In" else "Out"
                    } else {
                        if (result.directionUsed == "IN") "Sisään" else "Ulos"
                    }
                    result.updatedState?.let {
                        currentState = it
                        selectedReasonCodeId = it.defaultReasonCode
                        txtStatus.text = UiStyleHelper.formatUpdatedLabel(context, lastSuccessfulStampMs, isCache = false)
                        renderStateIfChanged(it, forceRender = true)
                    }
                    ShiftReminderReceiver.cancelActiveStampNotifications(context)
                    ShiftWidgetProvider.updateAllWidgets(context)
                    QuickStampTileService.requestTileUpdate(context)
                    Toast.makeText(
                        context,
                        if (en) "Stamp confirmed ($dirLabel)" else "Leimaus vahvistettu ($dirLabel)",
                        Toast.LENGTH_SHORT
                    ).show()
                }
                is StampSubmitResult.AlreadyInDirection -> {
                    UiStyleHelper.performStampInfoHaptic(context)
                    ShiftReminderReceiver.cancelActiveStampNotifications(context)
                    loadState(forceNetwork = true, fromSwipe = false)
                }
                is StampSubmitResult.ValidationRejected -> {
                    UiStyleHelper.performStampErrorHaptic(context)
                    val root = LinearLayout(context).apply {
                        orientation = VERTICAL
                        setPadding(dp(20), dp(4), dp(20), dp(8))
                    }
                    root.addView(
                        TextView(context).apply {
                            text = if (en) "STAMP NOT SAVED" else "LEIMAUSTA EI TALLENNETTU"
                            setTextColor(Color.parseColor(UiStyleHelper.negativeTextHex(context)))
                            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                            setTypeface(null, Typeface.BOLD)
                            letterSpacing = 0.06f
                        }
                    )
                    root.addView(
                        TextView(context).apply {
                            text = result.message
                            setTextColor(Color.parseColor(UiStyleHelper.textSoftHex(context)))
                            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f)
                            setPadding(0, dp(8), 0, dp(16))
                        }
                    )
                    val dialog = UiStyleHelper.createBottomSheetDialog(context, root)
                    val btnOk = Button(context).apply {
                        text = "OK"
                        isAllCaps = false
                        setTextColor(Color.WHITE)
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                        setTypeface(null, Typeface.BOLD)
                        background = UiStyleHelper.rippleGradientRoundedBg(context, "#2090D8", "#1675B5", 12f)
                        setOnClickListener { dialog.dismiss() }
                    }
                    root.addView(btnOk, LayoutParams(LayoutParams.MATCH_PARENT, dp(44)))
                    dialog.show()
                    loadState(forceNetwork = true, fromSwipe = false)
                }
                is StampSubmitResult.Failed -> {
                    UiStyleHelper.performStampErrorHaptic(context)
                    Toast.makeText(context, result.message, Toast.LENGTH_LONG).show()
                    loadState(forceNetwork = true, fromSwipe = false)
                }
            }
        }
    }

    private fun loadMoreStamps() {
        val state = currentState ?: return
        val epoch = SessionCookieStore.sessionEpoch
        val en = DemoModeHelper.isEnglish(context)
        val nextTake = state.currentTake + 6
        btnShowMore.isEnabled = false
        topLoadingBar.visibility = View.VISIBLE
        txtStatus.text = if (en) "Loading more…" else "Haetaan lisää…"

        moreStampsJob?.cancel()
        moreStampsJob = scope.launch {
            val res = NumeronApiClient.fetchMoreStamps(context, nextTake, state.getMoreStampsUrl)
            if (SessionCookieStore.sessionEpoch != epoch || currentState !== state) return@launch
            topLoadingBar.visibility = View.INVISIBLE
            btnShowMore.isEnabled = true

            if (res != null) {
                val (newRows, hasMore) = res
                val updated = state.copy(
                    latestStamps = newRows,
                    hasMoreStamps = hasMore,
                    currentTake = newRows.size.coerceAtLeast(nextTake)
                )
                val updatedAt = System.currentTimeMillis()
                lastNetworkFetchMs = updatedAt
                currentState = updated
                withContext(Dispatchers.IO) {
                    NumeronApiClient.saveCachedStampingState(context, updated)
                }
                txtStatus.text = UiStyleHelper.formatUpdatedLabel(context, updatedAt, isCache = false)
                renderStateIfChanged(updated, forceRender = true)
            } else {
                txtStatus.text = ""
                Toast.makeText(
                    context,
                    if (en) "Could not load more stamps" else "Lisäleimausten haku epäonnistui",
                    Toast.LENGTH_SHORT
                ).show()
            }
        }
    }

    private fun setControlsBusy(busy: Boolean, statusMsg: String) {
        isSubmitting = busy
        btnPunch.isEnabled = !busy
        btnOptionsToggle.isEnabled = !busy
        btnReasonSelector.isEnabled = !busy
        editComment.isEnabled = !busy
        topLoadingBar.visibility = if (busy) View.VISIBLE else View.INVISIBLE
        txtStatus.text = statusMsg
    }

    private fun defaultDemoHistory(): String {
        val yest = LocalDate.now().minusDays(1).format(FMT_FULL_DATE)
        return "$yest | 14:30 | Ulos\n$yest | 07:00 | Sisään"
    }

    private fun buildDemoState(): StampingPageState {
        val en = DemoModeHelper.isEnglish(context)
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val isIn = prefs.getBoolean("demo_stamped_in", false)
        val defaultHist = defaultDemoHistory()
        val rawHist = prefs.getString("demo_stamp_history", defaultHist) ?: defaultHist
        val todayStr = LocalDate.now().format(FMT_FULL_DATE)

        val rows = rawHist.lineSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .mapNotNull { line ->
                val parts = line.split("|").map { it.trim() }
                if (parts.size < 3) return@mapNotNull null
                val dayDisplay = if (parts[0] == todayStr) (if (en) "Today" else "Tänään") else parts[0]
                val isRowIn = parts[2].equals("Sisään", true) || parts[2].equals("In", true)
                val dirLabel = if (en) (if (isRowIn) "In" else "Out") else (if (isRowIn) "Sisään" else "Ulos")
                StampHistoryRow("", dayDisplay, parts[1], dirLabel, isRowIn, "")
            }
            .toList()

        return StampingPageState(
            shiftTimes = "07:00 - 14:30",
            shiftWorkplace = if (en) "Demo Ward A" else "Demo-osasto A",
            shiftDetails = if (en) "Morning shift • Nurse" else "Aamuvuoro • Hoitaja",
            nextDirection = if (isIn) "OUT" else "IN",
            punchButtonText = if (en) {
                if (isIn) "Clock Out" else "Clock In"
            } else {
                if (isIn) "Leimaa Ulos" else "Leimaa Sisään"
            },
            defaultReasonCode = 0,
            reasonCodes = listOf(
                StampReasonCode(0, if (en) "Normal working time" else "Normaali työaika"),
                StampReasonCode(7, if (en) "Work matter" else "Työasia")
            ),
            latestStamps = rows,
            hasMoreStamps = false,
            currentTake = rows.size,
            verificationToken = "",
            saveStampUrl = "",
            validateStampSaveUrl = "",
            getMoreStampsUrl = "",
            fromCache = false
        )
    }

    private fun recordDemoStamp(wantIn: Boolean) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val nowDate = LocalDate.now().format(FMT_FULL_DATE)
        val nowTime = LocalTime.now().format(FMT_TIME)
        val defaultHistory = defaultDemoHistory()
        val oldHistory = prefs.getString("demo_stamp_history", defaultHistory) ?: defaultHistory
        val dirFi = if (wantIn) "Sisään" else "Ulos"
        val newHistory = ("$nowDate | $nowTime | $dirFi\n$oldHistory")
            .lineSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .take(MAX_DEMO_HISTORY_ROWS)
            .joinToString("\n")
        prefs.edit()
            .putBoolean("demo_stamped_in", wantIn)
            .putString("demo_stamp_history", newHistory)
            .apply()
    }

    private fun dp(value: Int): Int = UiStyleHelper.dp(context, value)
}
