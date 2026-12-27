package fi.numeron.vuorovahti

import android.animation.ObjectAnimator
import android.animation.PropertyValuesHolder
import android.animation.ValueAnimator
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.text.InputFilter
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
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import android.graphics.drawable.Drawable
import android.text.TextUtils
import android.text.Spannable
import android.text.SpannableStringBuilder
import android.text.style.ImageSpan
import androidx.core.widget.doAfterTextChanged
import androidx.core.animation.addListener

class NativeStampView(
    context: Context,
    internal val scope: CoroutineScope,
    private val onOpenSettings: () -> Unit,
    private val onOpenAppMenu: (() -> Unit)? = null,
    private val onOpenCalendarDate: ((LocalDate) -> Unit)? = null
) : LinearLayout(context) {

    companion object {
        private const val INITIAL_COMPLETE_STAMP_PAIRS = 2
        private const val STAMP_PAIRS_PAGE_STEP = 4
        private const val BULLETINS_REFRESH_INTERVAL_MS = 5L * 60_000L
        internal val FMT_TIME: DateTimeFormatter = ShiftDomainUtils.FMT_TIME
        internal val FMT_SHORT_DATE: DateTimeFormatter = ShiftDomainUtils.FMT_SHORT_DATE
        internal val FMT_FULL_DATE: DateTimeFormatter = ShiftDomainUtils.FMT_DATE_PADDED
        internal val SHIFT_BOUNDS_REGEX = Regex("(\\d{1,2}):(\\d{2})\\s*[-–—]\\s*(\\d{1,2}):(\\d{2})")
        private val SHIFT_TIME_SPLIT_REGEX = Regex("\\s*[–—-]\\s*")
    }

    internal data class CompletedShiftInfo(
        val inDt: LocalDateTime,
        val outDt: LocalDateTime,
        val actualMinutes: Long,
        val deltaMinutes: Long?,
        val isNightShift: Boolean,
        val displayedShiftIsUpcomingLater: Boolean
    )

    internal var currentState: StampingPageState? = null
    internal var selectedReasonCodeId: Int = 0
    private var isSubmitting: Boolean = false
    private var isOptionsExpanded: Boolean = false
    internal var lastSuccessfulStampMs: Long = 0L
    internal var lastNetworkFetchMs: Long = 0L
    private var lastSessionEpoch: Long = -1L
    private var lastDemoMode: Boolean? = null
    private var lastRenderedState: StampingPageState? = null
    private var lastRenderedNextShift: String? = null
    private var lastRenderedLangEn: Boolean? = null
    private var lastRenderedDemo: Boolean? = null
    private var lastRenderedThemeKey: String? = null
    private var lastRenderedBalanceKey: String? = null
    private var lastRenderedCompletedKey: String? = null
    private var lastRenderedClockInReady: Boolean? = null
    private var lastRenderedClockOutReady: Boolean? = null
    private var cachedNextShiftModel: NextShiftDisplayModel? = null
    private var cachedVacationCountdown: VacationCountdownModel? = null
    private var cachedNextOffStreak: NextOffStreakModel? = null
    internal var cachedWorkShifts: List<WorkShift>? = null
    private var cachedPeriodBalance: PeriodBalanceResult? = null
    private var extraStampPairsLoaded: Int = 0
    private var lastRenderedExtraPairs: Int = 0
    private var currentBulletins: List<BulletinItem> = emptyList()
    private var currentLatestBulletinDeadline: PeriodRequestDeadline? = null
    private var lastBulletinsFetchMs: Long = 0L
    private var loadJob: Job? = null
    private var moreStampsJob: Job? = null
    private var bulletinsJob: Job? = null
    private var pendingAutoFinishRunnable: Runnable? = null

    private val tickerHandler = Handler(Looper.getMainLooper())
    private val liveDurationRunnable = object : Runnable {
        override fun run() {
            if (!isAttachedToWindow || windowVisibility != View.VISIBLE || !isShown) return
            val state = currentState
            if (state != null) {
                renderStateIfChanged(state)
            }
            if (currentBulletins.isNotEmpty()) renderBulletinsCard()
            tickerHandler.postDelayed(this, 30_000L)
        }
    }

    private val topLoadingBar: ProgressBar
    private val swipeRefresh: SwipeRefreshLayout
    private val todayCard: LinearLayout
    private val stampCard: LinearLayout
    private val historyCard: LinearLayout
    private val bulletinsCard: LinearLayout
    private val txtBulletinsCaption: TextView
    private val bulletinUnreadDot: View
    private val btnAllBulletins: Button
    private val bulletinLatestRow: LinearLayout
    private val txtBulletinLatestTitle: TextView
    private val txtBulletinLatestMeta: TextView
    private val imgBulletinIcon: ImageView
    private val imgBulletinChevron: ImageView
    private val btnDismissLatestBulletin: ImageButton
    private val appAnnouncementsCard: NativeStampAnnouncementsCard

    private val txtScreenTitle: TextView
    private val btnMenu: ImageButton
    private val txtTodayCaption: TextView
    private val btnRefresh: ImageButton
    private val txtStatus: TextView
    internal val workingPillBox: LinearLayout
    internal val workingPulseDot: View
    internal val txtWorkingPill: TextView
    private var workingDotAnimator: ObjectAnimator? = null
    private var punchColorAnimator: ValueAnimator? = null
    private var lastPunchVisualMode: String? = null
    private var lastPunchColors: Pair<Int, Int>? = null
    private val txtShiftTimes: TextView
    private val txtShiftWorkplace: TextView
    private val txtShiftDetails: TextView
    private val shiftHeroDivider: View
    internal val shiftProgressContainer: LinearLayout
    internal val txtShiftRemaining: TextView
    internal val shiftProgressTrack: LinearLayout
    internal val shiftProgressFill: View
    internal val shiftProgressRest: View
    private val txtPeriodBalance: TextView
    private val txtNextShift: TextView
    private val txtVacationCountdown: TextView
    private val txtNextOffStreak: TextView

    private val txtStampCaption: TextView
    private val btnPunch: Button
    private val btnOptionsToggle: Button
    private val optionsContainer: LinearLayout
    private val reasonOptionsList: LinearLayout
    private val txtCommentLabel: TextView
    private val editComment: EditText
    private val btnForgotten: Button
    private val btnDayExtrasWrap: FrameLayout
    private val btnDayExtras: ImageButton
    private val dayExtrasDot: View
    private val txtDayExtrasSummary: TextView

    private val txtLatestCaption: TextView
    internal val stampsListContainer: LinearLayout
    private val showMoreDivider: View
    private val btnShowMore: Button

    init {
        orientation = VERTICAL

        topLoadingBar = UiStyleHelper.createTopLoadingBar(context)
        addView(topLoadingBar, LayoutParams(LayoutParams.MATCH_PARENT, dp(2)))

        // Yhden rivin kehyksetön otsikkopalkki (yhtenäinen Toiveet- ja Vuorot-välilehtien kanssa)
        val headerRow = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(14), dp(8), dp(10), dp(6))
        }
        txtScreenTitle = TextView(context).apply {
            text = DemoModeHelper.str(context, R.string.nav_stamp)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 20f)
            setTypeface(typeface, Typeface.BOLD)
            maxLines = 1
        }
        headerRow.addView(txtScreenTitle, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))

        btnMenu = ImageButton(context).apply {
            scaleType = ImageView.ScaleType.CENTER
            setPadding(0, 0, 0, 0)
            contentDescription = DemoModeHelper.str(context, R.string.cd_more_actions)
            setOnClickListener {
                UiStyleHelper.performTickHaptic(it)
                onOpenAppMenu?.invoke() ?: onOpenSettings()
            }
        }
        headerRow.addView(btnMenu, LayoutParams(dp(38), dp(38)))
        addView(headerRow, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

        swipeRefresh = SwipeRefreshLayout(context).apply {
            setOnRefreshListener { loadState(forceNetwork = true, fromSwipe = true) }
        }

        val scroll = ScrollView(context).apply {
            isFillViewport = true
        }
        val isWideLand = UiStyleHelper.isWideLandscape(context, 600)
        val rootContent = LinearLayout(context).apply {
            orientation = if (isWideLand) HORIZONTAL else VERTICAL
            setPadding(dp(14), dp(4), dp(14), dp(16))
        }
        val leftCol = if (isWideLand) {
            LinearLayout(context).apply { orientation = VERTICAL }
        } else {
            rootContent
        }
        val content = if (isWideLand) {
            LinearLayout(context).apply { orientation = VERTICAL }
        } else {
            rootContent
        }
        if (isWideLand) {
            rootContent.addView(leftCol, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(12) })
            rootContent.addView(content, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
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
            setTypeface(typeface, Typeface.BOLD)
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
            contentDescription = DemoModeHelper.str(context, R.string.cd_refresh)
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
            setTypeface(typeface, Typeface.BOLD)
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

        val shiftHeroRow = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(12), 0, dp(4))
        }

        txtShiftTimes = TextView(context).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 27f)
            setTypeface(typeface, Typeface.BOLD)
            letterSpacing = -0.02f
            setLineSpacing(0f, 0.96f)
            includeFontPadding = false
            UiStyleHelper.applyTabularNums(this)
        }
        shiftHeroRow.addView(txtShiftTimes, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT))

        shiftHeroDivider = View(context).apply {
            visibility = View.GONE
        }
        shiftHeroRow.addView(
            shiftHeroDivider,
            LayoutParams(dp(2), dp(42)).apply {
                marginStart = dp(14)
                marginEnd = dp(14)
            }
        )

        val shiftMetaCol = LinearLayout(context).apply {
            orientation = VERTICAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val workplaceRow = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL or Gravity.END
        }
        txtShiftWorkplace = TextView(context).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
            setTypeface(typeface, Typeface.BOLD)
            maxLines = 2
        }
        workplaceRow.addView(txtShiftWorkplace, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))

        txtPeriodBalance = TextView(context).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setTypeface(typeface, Typeface.BOLD)
            maxLines = 1
            gravity = Gravity.END
            visibility = View.GONE
            UiStyleHelper.applyTabularNums(this)
        }
        workplaceRow.addView(
            txtPeriodBalance,
            LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply {
                marginStart = dp(8)
            }
        )
        shiftMetaCol.addView(workplaceRow, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

        txtShiftDetails = TextView(context).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            setPadding(0, dp(3), 0, 0)
        }
        shiftMetaCol.addView(txtShiftDetails, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

        shiftHeroRow.addView(shiftMetaCol, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))

        btnDayExtrasWrap = FrameLayout(context)
        btnDayExtras = ImageButton(context).apply {
            scaleType = ImageView.ScaleType.CENTER
            setPadding(0, 0, 0, 0)
            contentDescription = DemoModeHelper.str(context, R.string.stamp_day_extras_btn)
            setOnClickListener {
                UiStyleHelper.performTickHaptic(it)
                val targetDate = resolveDayExtrasTargetDate(currentState)
                DayExtrasDialogs.showAddChooserDialog(context, targetDate) {
                    updateDayExtrasButton()
                }
            }
        }
        btnDayExtrasWrap.addView(
            btnDayExtras,
            FrameLayout.LayoutParams(dp(34), dp(34))
        )
        dayExtrasDot = View(context).apply {
            visibility = View.GONE
        }
        btnDayExtrasWrap.addView(
            dayExtrasDot,
            FrameLayout.LayoutParams(dp(8), dp(8), Gravity.TOP or Gravity.END)
        )
        shiftHeroRow.addView(
            btnDayExtrasWrap,
            LayoutParams(dp(34), dp(34)).apply {
                marginStart = dp(10)
            }
        )
        todayCard.addView(shiftHeroRow, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

        // Vuoron edistymispalkki
        shiftProgressContainer = LinearLayout(context).apply {
            orientation = VERTICAL
            visibility = View.GONE
            setPadding(0, dp(14), 0, 0)
        }
        txtShiftRemaining = TextView(context).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setTypeface(typeface, Typeface.BOLD)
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
        shiftProgressContainer.addView(shiftProgressTrack, LayoutParams(LayoutParams.MATCH_PARENT, dp(6)))
        todayCard.addView(shiftProgressContainer, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

        txtNextShift = TextView(context).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            gravity = Gravity.CENTER_VERTICAL
            compoundDrawablePadding = dp(8)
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

        txtVacationCountdown = TextView(context).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            visibility = View.GONE
            UiStyleHelper.applyTabularNums(this)
        }
        todayCard.addView(
            txtVacationCountdown,
            LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(7)
            }
        )

        txtNextOffStreak = TextView(context).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            visibility = View.GONE
            UiStyleHelper.applyTabularNums(this)
        }
        todayCard.addView(
            txtNextOffStreak,
            LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(4)
            }
        )

        txtDayExtrasSummary = TextView(context).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            setTypeface(typeface, Typeface.BOLD)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            gravity = Gravity.CENTER_VERTICAL
            compoundDrawablePadding = dp(6)
            setPadding(dp(2), dp(2), dp(2), dp(2))
            background = UiStyleHelper.rippleTransparentBg(context, 8f)
            visibility = View.GONE
            UiStyleHelper.applyTabularNums(this)
            setOnClickListener {
                UiStyleHelper.performTickHaptic(it)
                val targetDate = resolveDayExtrasTargetDate(currentState)
                DayExtrasDialogs.showAddChooserDialog(context, targetDate) {
                    updateDayExtrasButton()
                }
            }
        }
        todayCard.addView(
            txtDayExtrasSummary,
            LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(6)
            }
        )

        leftCol.addView(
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
            setTypeface(typeface, Typeface.BOLD)
            letterSpacing = 0.08f
            gravity = Gravity.CENTER_VERTICAL
            compoundDrawablePadding = dp(6)
            setPadding(0, 0, 0, dp(10))
        }
        stampCard.addView(txtStampCaption, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

        val initNeutralHex = UiStyleHelper.headerCellHex(context)
        val initBorderHex = UiStyleHelper.borderHex(context)
        val initNeutralColor = UiStyleHelper.parseColorCached(initNeutralHex)
        btnPunch = Button(context).apply {
            isAllCaps = false
            isEnabled = false
            setTextColor(UiStyleHelper.parseColorCached(UiStyleHelper.textSecondaryHex(context)))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 17f)
            setTypeface(typeface, Typeface.BOLD)
            background = UiStyleHelper.hairlineBg(context, initNeutralHex, 12f, initBorderHex)
            setPadding(dp(14), dp(15), dp(14), dp(15))
            minHeight = dp(56)
            minimumHeight = dp(56)
            UiStyleHelper.attachPressScale(this)
            setOnClickListener { handlePunchClick() }
        }
        lastPunchVisualMode = "INIT"
        lastPunchColors = initNeutralColor to initNeutralColor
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

        reasonOptionsList = LinearLayout(context).apply {
            orientation = VERTICAL
        }
        optionsContainer.addView(
            reasonOptionsList,
            LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(8)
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
            doAfterTextChanged {
                updateOptionsToggleText()
            }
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
            setTypeface(typeface, Typeface.BOLD)
            background = UiStyleHelper.rippleTransparentBg(context, 10f)
            gravity = Gravity.START or Gravity.CENTER_VERTICAL
            setPadding(dp(4), dp(8), dp(10), dp(4))
            minHeight = 0
            minimumHeight = dp(38)
            compoundDrawablePadding = dp(5)
            setOnClickListener {
                showStampFormSheet(stampId = null)
            }
        }
        stampCard.addView(
            btnForgotten,
            LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(6)
            }
        )

        leftCol.addView(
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
            setTypeface(typeface, Typeface.BOLD)
            letterSpacing = 0.08f
            setPadding(0, 0, 0, dp(8))
        }
        historyCard.addView(txtLatestCaption, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

        stampsListContainer = LinearLayout(context).apply {
            orientation = VERTICAL
        }
        historyCard.addView(stampsListContainer, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

        showMoreDivider = View(context).apply {
            visibility = View.GONE
        }
        historyCard.addView(
            showMoreDivider,
            LayoutParams(LayoutParams.MATCH_PARENT, dp(1)).apply {
                topMargin = dp(2)
            }
        )

        btnShowMore = Button(context).apply {
            isAllCaps = false
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            setTypeface(typeface, Typeface.BOLD)
            background = UiStyleHelper.rippleTransparentBg(context, 10f)
            gravity = Gravity.START or Gravity.CENTER_VERTICAL
            setPadding(dp(4), dp(10), dp(4), dp(4))
            minHeight = 0
            minimumHeight = dp(40)
            visibility = View.GONE
            setOnClickListener { loadMoreStamps() }
        }
        historyCard.addView(btnShowMore, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

        content.addView(
            historyCard,
            LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(12)
            }
        )

        // === KORTTI 4: TIEDOTTEET ===
        bulletinsCard = LinearLayout(context).apply {
            orientation = VERTICAL
            setPadding(dp(16), dp(14), dp(16), dp(12))
            visibility = View.GONE
        }

        val bulletinsHeader = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, dp(6))
        }
        txtBulletinsCaption = TextView(context).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            setTypeface(typeface, Typeface.BOLD)
            letterSpacing = 0.08f
        }
        bulletinsHeader.addView(txtBulletinsCaption, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT))

        bulletinUnreadDot = View(context).apply {
            visibility = View.GONE
        }
        bulletinsHeader.addView(
            bulletinUnreadDot,
            LayoutParams(dp(7), dp(7)).apply {
                marginStart = dp(7)
            }
        )

        bulletinsHeader.addView(View(context), LayoutParams(0, 1, 1f))

        btnAllBulletins = Button(context).apply {
            visibility = View.GONE
            isAllCaps = false
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            setTypeface(typeface, Typeface.BOLD)
            background = UiStyleHelper.rippleTransparentBg(context, 10f)
            setPadding(dp(8), dp(4), dp(4), dp(4))
            minHeight = 0
            minimumHeight = dp(32)
            minWidth = 0
            minimumWidth = 0
            setOnClickListener {
                val visible = NativeBulletinsSheet.filterVisibleBulletins(context, currentBulletins)
                if (visible.isEmpty()) return@setOnClickListener
                UiStyleHelper.performTickHaptic(it)
                NativeBulletinsSheet.showAllBulletinsSheet(
                    context = context,
                    items = currentBulletins,
                    onSeenChanged = { renderBulletinsCard() },
                    onOpenCalendarDate = onOpenCalendarDate
                )
            }
        }
        bulletinsHeader.addView(btnAllBulletins, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT))
        bulletinsCard.addView(bulletinsHeader, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

        bulletinLatestRow = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = UiStyleHelper.rippleTransparentBg(context, 10f)
            setPadding(dp(4), dp(8), dp(2), dp(6))
            setOnClickListener {
                val latest = NativeBulletinsSheet.filterVisibleBulletins(context, currentBulletins).firstOrNull()
                    ?: return@setOnClickListener
                UiStyleHelper.performTickHaptic(it)
                NativeBulletinsSheet.showBulletinDetailSheet(
                    context = context,
                    item = latest,
                    onSeenChanged = { renderBulletinsCard() },
                    onOpenCalendarDate = onOpenCalendarDate
                )
            }
        }

        imgBulletinIcon = ImageView(context).apply {
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            setPadding(dp(8), dp(8), dp(8), dp(8))
        }
        bulletinLatestRow.addView(
            imgBulletinIcon,
            LayoutParams(dp(38), dp(38)).apply {
                marginEnd = dp(12)
            }
        )

        val bulletinTextCol = LinearLayout(context).apply {
            orientation = VERTICAL
        }
        txtBulletinLatestTitle = TextView(context).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f)
            setTypeface(typeface, Typeface.BOLD)
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
        }
        bulletinTextCol.addView(txtBulletinLatestTitle, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

        txtBulletinLatestMeta = TextView(context).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setPadding(0, dp(3), 0, 0)
            UiStyleHelper.applyTabularNums(this)
        }
        bulletinTextCol.addView(txtBulletinLatestMeta, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

        bulletinLatestRow.addView(bulletinTextCol, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))

        btnDismissLatestBulletin = ImageButton(context).apply {
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            setOnClickListener {
                val latest = NativeBulletinsSheet.filterVisibleBulletins(context, currentBulletins).firstOrNull()
                    ?: return@setOnClickListener
                UiStyleHelper.performTickHaptic(it)
                NativeBulletinsSheet.hideBulletin(context, latest)
                renderBulletinsCard()
                Toast.makeText(
                    context,
                    DemoModeHelper.str(context, R.string.ui_4ecdda68),
                    Toast.LENGTH_SHORT
                ).show()
            }
        }
        bulletinLatestRow.addView(
            btnDismissLatestBulletin,
            LayoutParams(dp(34), dp(34)).apply {
                marginStart = dp(8)
                marginEnd = dp(8)
            }
        )

        imgBulletinChevron = ImageView(context).apply {
            scaleType = ImageView.ScaleType.CENTER_INSIDE
        }
        bulletinLatestRow.addView(
            imgBulletinChevron,
            LayoutParams(dp(18), dp(18)).apply {
                marginStart = dp(4)
            }
        )
        bulletinsCard.addView(bulletinLatestRow, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

        content.addView(
            bulletinsCard,
            LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(12)
            }
        )

        // === KORTTI 5: VUOROVAHDIN OMAT TIEDOTTEET (eriytetty NativeStampAnnouncementsCard.kt) ===
        appAnnouncementsCard = NativeStampAnnouncementsCard(context)
        content.addView(appAnnouncementsCard.rootView, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        scroll.addView(rootContent, FrameLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        swipeRefresh.addView(scroll)
        addView(swipeRefresh, LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f))

        applyThemeColors(reRenderState = false)
    }

    internal fun getCommentDraft(): String = editComment.text?.toString().orEmpty()

    internal fun restoreCommentDraft(text: String) {
        editComment.setText(text)
        editComment.setSelection(text.length)
        updateOptionsToggleText()
    }

    fun applyThemeColors(reRenderState: Boolean = true) {
        val bg = UiStyleHelper.bgHex(context)
        val card = UiStyleHelper.cardHex(context)
        val cardAlt = UiStyleHelper.cardAltHex(context)
        val headerBtn = UiStyleHelper.headerCellHex(context)
        val accent = UiStyleHelper.accentHex(context)
        val mutedColor = UiStyleHelper.parseColorCached(UiStyleHelper.textMutedHex(context))
        val secondaryColor = UiStyleHelper.parseColorCached(UiStyleHelper.textSecondaryHex(context))
        val primaryColor = UiStyleHelper.parseColorCached(UiStyleHelper.textPrimaryHex(context))
        val strongColor = UiStyleHelper.parseColorCached(UiStyleHelper.textStrongHex(context))
        val accentColor = UiStyleHelper.parseColorCached(accent)

        setBackgroundColor(UiStyleHelper.parseColorCached(bg))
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
        historyCard.background = UiStyleHelper.hairlineBg(context, card, 16f)
        bulletinsCard.background = UiStyleHelper.hairlineBg(context, card, 16f)
        appAnnouncementsCard.applyTheme()

        txtScreenTitle.setTextColor(primaryColor)
        btnMenu.setImageDrawable(UiStyleHelper.tintedIconDrawable(context, R.drawable.ic_menu, UiStyleHelper.textSecondaryHex(context)))
        btnMenu.background = UiStyleHelper.rippleHairlineBg(context, headerBtn, 99f, strokeHex = null)
        txtTodayCaption.setTextColor(mutedColor)
        txtStatus.setTextColor(mutedColor)
        txtShiftTimes.setTextColor(strongColor)
        txtShiftWorkplace.setTextColor(accentColor)
        updatePeriodBalanceBanner()
        txtShiftDetails.setTextColor(secondaryColor)
        shiftHeroDivider.background = UiStyleHelper.roundedBg(context, UiStyleHelper.borderHex(context), UiStyleHelper.transparentHex(), 99f, 0)
        txtShiftRemaining.setTextColor(secondaryColor)
        txtNextShift.setTextColor(UiStyleHelper.parseColorCached(UiStyleHelper.textSoftHex(context)))
        txtVacationCountdown.setTextColor(mutedColor)
        txtVacationCountdown.alpha = 0.85f
        txtNextOffStreak.setTextColor(mutedColor)
        txtNextOffStreak.alpha = 0.72f

        txtStampCaption.setTextColor(mutedColor)
        btnOptionsToggle.setTextColor(primaryColor)
        txtCommentLabel.setTextColor(mutedColor)
        editComment.setTextColor(strongColor)
        editComment.setHintTextColor(UiStyleHelper.parseColorCached(UiStyleHelper.textHintHex(context)))
        btnForgotten.setTextColor(accentColor)
        btnForgotten.setCompoundDrawables(
            UiStyleHelper.tintedIconDrawable(context, R.drawable.ic_plus, accent, 15),
            null,
            null,
            null
        )
        updateDayExtrasButton()

        val borderHex = UiStyleHelper.borderHex(context)
        val mutedHex = UiStyleHelper.textMutedHex(context)
        val (infoBgHex, infoBdHex, infoFgHex) = UiStyleHelper.infoColors(context)

        txtStampCaption.setCompoundDrawables(
            UiStyleHelper.tintedIconDrawable(context, R.drawable.ic_nav_stamp, mutedHex, 13),
            null,
            null,
            null
        )
        txtNextShift.setCompoundDrawables(
            UiStyleHelper.tintedIconDrawable(context, R.drawable.ic_nav_shifts, mutedHex, 15),
            null,
            null,
            null
        )

        txtLatestCaption.setTextColor(mutedColor)
        showMoreDivider.setBackgroundColor(UiStyleHelper.parseColorCached(UiStyleHelper.gridDividerHex(context)))
        btnShowMore.setTextColor(accentColor)
        btnShowMore.setCompoundDrawables(
            null,
            null,
            UiStyleHelper.tintedIconDrawable(context, R.drawable.ic_chevron_right, mutedHex, 16),
            null
        )
        txtBulletinsCaption.setTextColor(mutedColor)
        btnAllBulletins.setTextColor(accentColor)
        txtBulletinLatestTitle.setTextColor(strongColor)
        txtBulletinLatestMeta.setTextColor(mutedColor)
        bulletinUnreadDot.background = UiStyleHelper.ovalBg(accentColor)
        applyBulletinBadgeStyle(currentLatestBulletinDeadline)
        imgBulletinChevron.setImageDrawable(
            UiStyleHelper.tintedIconDrawable(context, R.drawable.ic_chevron_small, mutedHex)
        )
        btnDismissLatestBulletin.setImageDrawable(
            UiStyleHelper.tintedIconDrawable(context, R.drawable.ic_nav_close, mutedHex, 15)
        )
        btnDismissLatestBulletin.background = UiStyleHelper.rippleTransparentBg(context, 99f)


        btnRefresh.setImageDrawable(UiStyleHelper.tintedIconDrawable(context, R.drawable.ic_refresh, accent))
        btnRefresh.background = UiStyleHelper.rippleHairlineBg(context, headerBtn, 99f, strokeHex = borderHex)
        txtNextShift.background = UiStyleHelper.hairlineBg(context, headerBtn, 12f, strokeHex = borderHex)
        btnOptionsToggle.background = UiStyleHelper.rippleHairlineBg(context, headerBtn, 12f, strokeHex = borderHex)
        updateOptionsToggleText()
        editComment.background = UiStyleHelper.hairlineBg(context, headerBtn, 12f, strokeHex = UiStyleHelper.borderHex(context))
        shiftProgressTrack.background = UiStyleHelper.roundedBg(context, cardAlt, UiStyleHelper.transparentHex(), 99f, 0)

        if (reRenderState) {
            currentState?.let { renderStateIfChanged(it) }
        }
    }

    internal fun startWorkingDotPulse() {
        if (!isShown) return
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

    internal fun stopWorkingDotPulse() {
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
        finalDrawable: Drawable
    ) {
        val prevTextColor = btnPunch.currentTextColor
        val prevMode = lastPunchVisualMode
        val prevColors = lastPunchColors
        lastPunchVisualMode = mode
        lastPunchColors = startColor to endColor
        punchColorAnimator?.cancel()
        punchColorAnimator = null

        if (prevMode != null && prevMode != mode && prevColors != null && (prevColors.first != startColor || prevColors.second != endColor) && isAttachedToWindow) {
            val radiusPx = UiStyleHelper.dpF(context, 12f)
            val strokeCol = strokeHex?.takeIf { it.isNotEmpty() }?.let { UiStyleHelper.parseColorCached(it) }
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
            btnPunch.background = RippleDrawable(ColorStateList.valueOf(UiStyleHelper.parseColorCached(rippleHex)), animGrad, mask)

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
                    if (prevTextColor != textColor) {
                        btnPunch.setTextColor(ColorUtils.blendARGB(prevTextColor, textColor, f))
                    }
                }
                addListener(
                    onCancel = { cancelled = true },
                    onEnd = {
                        punchColorAnimator = null
                        if (!cancelled) {
                            btnPunch.setTextColor(textColor)
                            btnPunch.background = finalDrawable
                        }
                    }
                )
                start()
            }
        } else {
            btnPunch.setTextColor(textColor)
            btnPunch.background = finalDrawable
        }
    }

    private fun scheduleAutoFinish(delayMs: Long, onFinished: () -> Unit) {
        pendingAutoFinishRunnable?.let { removeCallbacks(it) }
        val r = Runnable {
            pendingAutoFinishRunnable = null
            if (isAttachedToWindow) {
                onFinished()
            }
        }
        pendingAutoFinishRunnable = r
        postDelayed(r, delayMs)
    }

    private fun syncTickerAndPulseVisibility() {
        if (isAttachedToWindow && windowVisibility == View.VISIBLE && isShown) {
            tickerHandler.removeCallbacks(liveDurationRunnable)
            tickerHandler.postDelayed(liveDurationRunnable, 30_000L)
            if (workingPillBox.visibility == View.VISIBLE && workingPulseDot.visibility == View.VISIBLE) {
                startWorkingDotPulse()
            }
        } else {
            tickerHandler.removeCallbacks(liveDurationRunnable)
            stopWorkingDotPulse()
        }
    }

    fun onHide() {
        tickerHandler.removeCallbacks(liveDurationRunnable)
        stopWorkingDotPulse()
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        syncTickerAndPulseVisibility()
    }

    override fun onVisibilityChanged(changedView: View, visibility: Int) {
        super.onVisibilityChanged(changedView, visibility)
        syncTickerAndPulseVisibility()
    }

    override fun onWindowVisibilityChanged(visibility: Int) {
        super.onWindowVisibilityChanged(visibility)
        if (visibility == View.VISIBLE && isShown) {
            val state = currentState
            if (state != null) {
                renderStateIfChanged(state)
            }
        }
        syncTickerAndPulseVisibility()
    }

    override fun onDetachedFromWindow() {
        tickerHandler.removeCallbacks(liveDurationRunnable)
        pendingAutoFinishRunnable?.let { removeCallbacks(it) }
        pendingAutoFinishRunnable = null
        stopWorkingDotPulse()
        punchColorAnimator?.cancel()
        punchColorAnimator = null
        loadJob?.cancel()
        moreStampsJob?.cancel()
        bulletinsJob?.cancel()
        super.onDetachedFromWindow()
    }

    fun onShow(forceNetwork: Boolean = false) {
        applyThemeColors(reRenderState = false)
        updateLocalizedLabels()
        loadState(forceNetwork = forceNetwork, fromSwipe = false)
        val appCtx = context.applicationContext
        AppCoroutines.launchIo {
            NumeronApiClient.prefetchForgottenStampTemplate(appCtx)
        }
    }

    fun refreshFromNetwork() {
        NumeronApiClient.invalidateStampEditPanelCache()
        applyThemeColors(reRenderState = false)
        updateLocalizedLabels()
        loadState(forceNetwork = true, fromSwipe = false)
    }

    fun performAutoStamp(wantIn: Boolean, onFinished: () -> Unit) {
        loadJob?.cancel()
        moreStampsJob?.cancel()
        bulletinsJob?.cancel()
        applyThemeColors(reRenderState = false)
        updateLocalizedLabels()
        if (DemoModeHelper.isDemoEnabled(context)) {
            val prefs = context.numeronPrefs()
            val currentlyIn = prefs.getBoolean(PrefKeys.DEMO_STAMPED_IN, false)
            val dirLabel = DemoModeHelper.str(context, if (wantIn) R.string.stamp_dir_in else R.string.stamp_dir_out)
            if (wantIn != currentlyIn) {
                DemoModeHelper.recordDemoStamp(context, wantIn)
                UiStyleHelper.performStampSuccessHaptic(context)
                ShiftReminderReceiver.recordLocalStampCompleted(context, stampedIn = wantIn)
                ShiftWidgetProvider.updateAllWidgets(context)
                QuickStampTileService.requestTileUpdate(context)
                Toast.makeText(
                    context,
                    DemoModeHelper.str(context, R.string.stamp_demo_clocked, dirLabel),
                    Toast.LENGTH_SHORT
                ).show()
            } else {
                UiStyleHelper.performStampInfoHaptic(context)
                Toast.makeText(
                    context,
                    DemoModeHelper.str(context, R.string.stamp_demo_already, dirLabel),
                    Toast.LENGTH_SHORT
                ).show()
            }
            loadState(forceNetwork = false, fromSwipe = false)
            scheduleAutoFinish(1200L, onFinished)
            return
        }

        val expectedDir = if (wantIn) "IN" else "OUT"
        val dirLabel = DemoModeHelper.str(context, if (wantIn) R.string.stamp_dir_in else R.string.stamp_dir_out)
        setControlsBusy(true, DemoModeHelper.str(context, R.string.stamp_status_stamping, dirLabel))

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
                    ShiftReminderReceiver.recordLocalStampCompleted(context, stampedIn = wantIn)
                    ShiftWidgetProvider.updateAllWidgets(context)
                    QuickStampTileService.requestTileUpdate(context)
                    Toast.makeText(
                        context,
                        DemoModeHelper.str(context, R.string.stamp_confirmed_dir, dirLabel),
                        Toast.LENGTH_SHORT
                    ).show()
                    scheduleAutoFinish(1200L, onFinished)
                }
                is StampSubmitResult.AlreadyInDirection -> {
                    UiStyleHelper.performStampInfoHaptic(context)
                    ShiftReminderReceiver.recordLocalStampCompleted(context, stampedIn = wantIn)
                    Toast.makeText(
                        context,
                        DemoModeHelper.str(context, R.string.stamp_already_dir, dirLabel),
                        Toast.LENGTH_LONG
                    ).show()
                    loadState(forceNetwork = true, fromSwipe = false)
                    scheduleAutoFinish(1400L, onFinished)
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
        txtScreenTitle.text = DemoModeHelper.str(context, R.string.nav_stamp)
        btnMenu.contentDescription = DemoModeHelper.str(context, R.string.cd_more_actions)
        txtTodayCaption.text = DemoModeHelper.str(context, R.string.ui_c6fe4149)
        txtStampCaption.text = DemoModeHelper.str(context, R.string.ui_9739d358)
        txtCommentLabel.text = DemoModeHelper.str(context, R.string.ui_07970f68)
        editComment.hint = DemoModeHelper.str(context, R.string.ui_168fad48)
        btnForgotten.text = DemoModeHelper.str(context, R.string.ui_b92978a4)
        updateDayExtrasButton()
        txtLatestCaption.text = DemoModeHelper.str(context, R.string.ui_d5cddb57)
        btnShowMore.text = DemoModeHelper.str(context, R.string.ui_942d7be7)
        txtBulletinsCaption.text = DemoModeHelper.str(context, R.string.ui_12952415)
        btnDismissLatestBulletin.contentDescription = DemoModeHelper.str(context, R.string.ui_d6f3ec95)
        appAnnouncementsCard.updateLocalizedLabels()
        renderBulletinsCard()
        updateVacationCountdownView()
        updateOptionsToggleText()
    }

    internal fun resolveDayExtrasTargetDate(state: StampingPageState?): LocalDate {
        if (state != null) {
            if (state.nextDirection.equals("OUT", ignoreCase = true)) {
                state.latestStamps.firstOrNull { it.isIn }
                    ?.let { parseStampRowDateTime(it)?.toLocalDate() }
                    ?.let { return it }
            }
            val completed = detectCompletedShiftToday(state)
            if (completed != null && !completed.displayedShiftIsUpcomingLater) {
                return completed.inDt.toLocalDate()
            }
        }
        return LocalDate.now()
    }

    internal fun updateDayExtrasButton() {
        val hasAccount = DemoModeHelper.isDemoEnabled(context) || UrlNormalizer.getSavedBaseUrl(context).isNotBlank()
        if (!hasAccount) {
            btnDayExtrasWrap.visibility = View.GONE
            txtDayExtrasSummary.visibility = View.GONE
            return
        }
        btnDayExtrasWrap.visibility = View.VISIBLE
        val targetDate = resolveDayExtrasTargetDate(currentState)
        val note = DayNotesManager.getNote(context, targetDate)
        val comp = DayNotesManager.getCompensation(context, targetDate)
        val hasAny = comp != null || note.isNotEmpty()
        val en = DemoModeHelper.isEnglish(context)
        val headerBtn = UiStyleHelper.headerCellHex(context)
        val ringBgHex = UiStyleHelper.heroStartHex(context)
        val fgHex = when {
            comp != null -> UiStyleHelper.compensationDotHex(context)
            note.isNotEmpty() -> UiStyleHelper.commentDotHex(context)
            else -> UiStyleHelper.accentHex(context)
        }
        val fgColor = UiStyleHelper.parseColorCached(fgHex)
        val strokeHex = if (hasAny) {
            String.format(java.util.Locale.US, "#%08X", ColorUtils.setAlphaComponent(fgColor, 140))
        } else {
            UiStyleHelper.borderHex(context)
        }
        btnDayExtras.setImageDrawable(
            UiStyleHelper.tintedIconDrawable(context, R.drawable.ic_day_note, fgHex, 18)
        )
        btnDayExtras.background = UiStyleHelper.rippleHairlineBg(context, headerBtn, 99f, strokeHex = strokeHex)

        if (hasAny) {
            dayExtrasDot.background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(fgColor)
                setStroke(dp(1).coerceAtLeast(1), UiStyleHelper.parseColorCached(ringBgHex))
            }
            dayExtrasDot.visibility = View.VISIBLE
            val summaryText = when {
                comp != null && note.isNotEmpty() -> {
                    val compStr = ShiftAllowanceHelper.formatEuros(comp.amountEuros, en)
                    "$compStr • ${DemoModeHelper.str(context, R.string.stamp_day_extras_note_short)}"
                }
                comp != null -> {
                    val compStr = ShiftAllowanceHelper.formatEuros(comp.amountEuros, en)
                    DemoModeHelper.str(context, R.string.day_comp_card_prefix, compStr)
                }
                else -> {
                    val shortNote = if (note.length > 26) note.take(26) + "…" else note
                    DemoModeHelper.str(context, R.string.day_note_prefix, shortNote)
                }
            }
            val dotPx = dp(7)
            val summaryDot = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(fgColor)
                setBounds(0, 0, dotPx, dotPx)
            }
            txtDayExtrasSummary.text = summaryText
            txtDayExtrasSummary.setTextColor(fgColor)
            txtDayExtrasSummary.setCompoundDrawables(summaryDot, null, null, null)
            txtDayExtrasSummary.visibility = View.VISIBLE
            btnDayExtras.contentDescription = summaryText
        } else {
            dayExtrasDot.visibility = View.GONE
            txtDayExtrasSummary.visibility = View.GONE
            btnDayExtras.contentDescription = DemoModeHelper.str(context, R.string.stamp_day_extras_btn)
        }
    }

    private fun updateVacationCountdownView() {
        val txt = formatVacationCountdownText(cachedVacationCountdown)
        if (txt != null) {
            txtVacationCountdown.text = txt
            txtVacationCountdown.visibility = View.VISIBLE
            txtNextOffStreak.visibility = View.GONE
        } else {
            txtVacationCountdown.visibility = View.GONE
            val clockedIn = currentState?.nextDirection.equals("OUT", ignoreCase = true)
            val offTxt = if (clockedIn) null else formatNextOffStreakText(cachedNextOffStreak)
            if (offTxt != null) {
                txtNextOffStreak.text = offTxt
                txtNextOffStreak.visibility = View.VISIBLE
            } else {
                txtNextOffStreak.visibility = View.GONE
            }
        }
    }

    internal fun updateOptionsToggleText() {
        val state = currentState
        val activeRc = state?.reasonCodes?.firstOrNull { it.id == selectedReasonCodeId }
            ?: state?.reasonCodes?.firstOrNull()
        val activeId = activeRc?.id ?: selectedReasonCodeId
        val defaultId = state?.defaultReasonCode ?: 0
        val rcLabel = activeRc?.label?.trim()?.takeIf { it.isNotEmpty() } ?: DemoModeHelper.str(context, R.string.ui_079a731b)
        val comment = editComment.text?.toString()?.trim().orEmpty()
        btnOptionsToggle.text = if (!isOptionsExpanded && comment.isNotEmpty()) {
            val shortNote = if (comment.length > 18) comment.take(18) + "…" else comment
            "$rcLabel  •  \"$shortNote\""
        } else {
            rcLabel
        }
        val accentHex = UiStyleHelper.accentHex(context)
        val mutedHex = UiStyleHelper.textMutedHex(context)
        val secondaryHex = UiStyleHelper.textSecondaryHex(context)
        val iconHex = if (activeId != defaultId) accentHex else secondaryHex
        val chevronColor = if (isOptionsExpanded) accentHex else mutedHex
        val rcIconRes = UiStyleHelper.reasonCodeIconRes(rcLabel, activeId)
        btnOptionsToggle.compoundDrawablePadding = dp(8)
        btnOptionsToggle.setCompoundDrawables(
            UiStyleHelper.tintedIconDrawable(context, rcIconRes, iconHex, 16),
            null,
            UiStyleHelper.tintedIconDrawable(context, R.drawable.ic_chevron_down, chevronColor, 18),
            null
        )
        renderInlineReasonOptions()
    }

    private fun renderInlineReasonOptions() {
        reasonOptionsList.removeAllViews()
        val state = currentState
        val codes = state?.reasonCodes.orEmpty()
        val activeId = codes.firstOrNull { it.id == selectedReasonCodeId }?.id
            ?: codes.firstOrNull()?.id
            ?: selectedReasonCodeId
        val otherCodes = codes.filter { it.id != activeId }
        if (otherCodes.isEmpty()) {
            reasonOptionsList.visibility = View.GONE
            return
        }
        reasonOptionsList.visibility = View.VISIBLE
        val rowBgHex = UiStyleHelper.cardAltHex(context)
        val borderHex = UiStyleHelper.borderHex(context)
        val mutedHex = UiStyleHelper.textMutedHex(context)
        val secondaryColor = UiStyleHelper.parseColorCached(UiStyleHelper.textSecondaryHex(context))

        otherCodes.forEachIndexed { idx, code ->
            val row = LinearLayout(context).apply {
                orientation = HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = UiStyleHelper.rippleHairlineBg(context, rowBgHex, 10f, strokeHex = borderHex)
                setPadding(dp(12), dp(9), dp(12), dp(9))
                isEnabled = !isSubmitting
                setOnClickListener {
                    if (isSubmitting) return@setOnClickListener
                    UiStyleHelper.performTickHaptic(it)
                    try {
                        TransitionManager.beginDelayedTransition(
                            stampCard,
                            AutoTransition().apply { duration = 150L }
                        )
                    } catch (_: Exception) {
                    }
                    selectedReasonCodeId = code.id
                    updateOptionsToggleText()
                }
            }
            val iconIv = ImageView(context).apply {
                scaleType = ImageView.ScaleType.CENTER_INSIDE
                setImageDrawable(
                    UiStyleHelper.tintedIconDrawable(
                        context,
                        UiStyleHelper.reasonCodeIconRes(code.label, code.id),
                        mutedHex,
                        16
                    )
                )
            }
            row.addView(iconIv, LayoutParams(dp(18), dp(18)).apply { marginEnd = dp(10) })
            row.addView(
                TextView(context).apply {
                    text = code.label.trim()
                    setTextColor(secondaryColor)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
                },
                LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f)
            )
            reasonOptionsList.addView(
                row,
                LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                    if (idx < otherCodes.lastIndex) bottomMargin = dp(6)
                }
            )
        }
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
        val bal = cachedPeriodBalance
        if (!PeriodBalanceManager.isEnabled(context) ||
            DemoModeHelper.isDemoEnabled(context) ||
            bal == null ||
            bal.diffMinutes == 0
        ) {
            txtPeriodBalance.visibility = View.GONE
            return
        }
        val diffStr = PeriodBalanceManager.formatSignedExact(context, bal.diffMinutes)
        txtPeriodBalance.text = DemoModeHelper.str(context, R.string.grid_balance_short, diffStr)
        val fgHex = if (bal.diffMinutes > 0) {
            UiStyleHelper.positiveTextHex(context)
        } else {
            UiStyleHelper.negativeTextHex(context)
        }
        txtPeriodBalance.setTextColor(UiStyleHelper.parseColorCached(fgHex))
        txtPeriodBalance.alpha = 0.88f
        txtPeriodBalance.visibility = View.VISIBLE
    }

    internal fun renderStateIfChanged(state: StampingPageState, forceRender: Boolean = false) {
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
        val nextShiftText = resolveNextShiftTextFromMemory()
        val clockInReady = isDemo || !state.nextDirection.equals("IN", ignoreCase = true) || isClockInReadyWindow(state)
        val clockOutReady = isDemo || !state.nextDirection.equals("OUT", ignoreCase = true) || isClockOutReadyWindow(state)
        if (!forceRender &&
            isSameVisualState(lastRenderedState, state) &&
            lastRenderedNextShift == nextShiftText &&
            lastRenderedLangEn == en &&
            lastRenderedDemo == isDemo &&
            lastRenderedThemeKey == themeKey &&
            lastRenderedBalanceKey == balKey &&
            lastRenderedCompletedKey == compKey &&
            lastRenderedClockInReady == clockInReady &&
            lastRenderedClockOutReady == clockOutReady &&
            lastRenderedExtraPairs == extraStampPairsLoaded
        ) {
            updateWorkingStatusPill(comp)
            updateVacationCountdownView()
            updateOptionsToggleText()
            updateDayExtrasButton()
            return
        }
        lastRenderedState = state
        lastRenderedNextShift = nextShiftText
        lastRenderedLangEn = en
        lastRenderedDemo = isDemo
        lastRenderedThemeKey = themeKey
        lastRenderedBalanceKey = balKey
        lastRenderedCompletedKey = compKey
        lastRenderedClockInReady = clockInReady
        lastRenderedClockOutReady = clockOutReady
        lastRenderedExtraPairs = extraStampPairsLoaded
        renderState(state, comp, nextShiftText)
    }

    internal fun loadState(forceNetwork: Boolean, fromSwipe: Boolean = false) {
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
            cachedNextShiftModel = null
            cachedVacationCountdown = null
            cachedWorkShifts = null
            cachedPeriodBalance = null
            lastRenderedCompletedKey = null
            lastRenderedClockInReady = null
            lastRenderedClockOutReady = null
            extraStampPairsLoaded = 0
            currentBulletins = emptyList()
            lastBulletinsFetchMs = 0L
        }

        if (isDemo) {
            swipeRefresh.isRefreshing = false
            topLoadingBar.visibility = View.INVISIBLE
            txtStatus.text = DemoModeHelper.str(context, R.string.status_demo_label)
            btnPunch.setOnClickListener { handlePunchClick() }
            val demoShifts = DemoModeHelper.generateDemoWorkShifts(context)
            cachedWorkShifts = demoShifts
            cachedNextShiftModel = findNextUpcomingShiftModel(demoShifts, allowDiskFallback = false)
            cachedVacationCountdown = findUpcomingVacationCountdown(demoShifts, allowDiskFallback = false)
            cachedNextOffStreak = findNextOffStreak(demoShifts, allowDiskFallback = false)
            currentBulletins = DemoModeHelper.generateDemoBulletins(context)
            renderBulletinsCard()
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
            cachedVacationCountdown = null
            cachedNextOffStreak = null
            txtVacationCountdown.visibility = View.GONE
            txtNextOffStreak.visibility = View.GONE
            txtShiftTimes.visibility = View.VISIBLE
            txtShiftTimes.alpha = 1f
            txtShiftTimes.setTextColor(UiStyleHelper.parseColorCached(UiStyleHelper.textStrongHex(context)))
            txtShiftTimes.text = DemoModeHelper.str(context, R.string.ui_53c64688)
            txtShiftWorkplace.visibility = View.VISIBLE
            txtShiftWorkplace.alpha = 1f
            txtShiftWorkplace.setTextColor(UiStyleHelper.parseColorCached(UiStyleHelper.accentHex(context)))
            txtShiftWorkplace.text = DemoModeHelper.str(context, R.string.ui_d2107101)
            txtShiftDetails.visibility = View.GONE
            txtShiftDetails.alpha = 1f
            shiftHeroDivider.visibility = View.GONE
            btnDayExtrasWrap.visibility = View.GONE
            txtDayExtrasSummary.visibility = View.GONE
            lastRenderedState = null
            currentBulletins = emptyList()
            bulletinsCard.visibility = View.GONE
            appAnnouncementsCard.hide()
            btnPunch.isEnabled = true
            btnPunch.text = DemoModeHelper.str(context, R.string.ui_698c8260)
            val (priStart, priEnd) = UiStyleHelper.primaryButtonGradient(context)
            applyPunchButtonStyle(
                mode = "SETTINGS",
                startColor = UiStyleHelper.parseColorCached(priStart),
                endColor = UiStyleHelper.parseColorCached(priEnd),
                textColor = Color.WHITE,
                rippleHex = UiStyleHelper.whiteRippleHex(),
                strokeHex = UiStyleHelper.subtleWhiteStrokeHex(),
                finalDrawable = UiStyleHelper.primaryButtonBg(context, 12f)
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
            renderBulletinsCard()
            loadBulletinsAsync(forceNetwork = false, epoch = epoch)
            loadJob = scope.launch {
                val bal = withContext(Dispatchers.IO) {
                    val b = PeriodBalanceManager.computeCurrentPeriodBalance(context)
                    val nm = cachedNextShiftModel ?: findNextUpcomingShiftModel(cachedWorkShifts, allowDiskFallback = true)
                    val vc = cachedVacationCountdown ?: findUpcomingVacationCountdown(cachedWorkShifts, allowDiskFallback = true)
                    val no = cachedNextOffStreak ?: findNextOffStreak(cachedWorkShifts, allowDiskFallback = true)
                    arrayOf<Any?>(b, nm, vc, no)
                }
                if (SessionCookieStore.sessionEpoch != epoch) return@launch
                cachedPeriodBalance = bal[0] as? PeriodBalanceResult
                if (cachedNextShiftModel == null && bal[1] != null) {
                    cachedNextShiftModel = bal[1] as? NextShiftDisplayModel
                }
                if (cachedVacationCountdown == null && bal[2] != null) {
                    cachedVacationCountdown = bal[2] as? VacationCountdownModel
                }
                if (cachedNextOffStreak == null && bal[3] != null) {
                    cachedNextOffStreak = bal[3] as? NextOffStreakModel
                }
                renderStateIfChanged(existing)
            }
            return
        }

        loadJob = scope.launch {
            var cached: StampingPageState? = existing
            var cachedAtMs: Long = lastNetworkFetchMs

            val diskResult = withContext(Dispatchers.IO) {
                val diskState = if (cached == null) NumeronCacheStore.loadCachedStampingState(context) else cached
                val diskMs = if (cached == null) NumeronCacheStore.getStampingCacheSavedAtMs(context) else cachedAtMs
                val shifts = if (forceNetwork || cachedWorkShifts == null) {
                    CalendarSyncHelper.loadCachedShifts(context)
                } else {
                    cachedWorkShifts
                }
                val nextShift = findNextUpcomingShiftModel(shifts, allowDiskFallback = true)
                val bal = PeriodBalanceManager.computeCurrentPeriodBalance(context)
                val cachedBuls = if (currentBulletins.isEmpty()) {
                    NumeronCacheStore.loadCachedBulletins(context)
                } else {
                    currentBulletins
                }
                val vacCd = findUpcomingVacationCountdown(shifts, allowDiskFallback = false)
                val nextOff = findNextOffStreak(shifts, allowDiskFallback = false)
                arrayOf<Any?>(diskState, diskMs, nextShift, bal, shifts, cachedBuls, vacCd, nextOff)
            }
            if (SessionCookieStore.sessionEpoch != epoch) return@launch

            cached = diskResult[0] as? StampingPageState
            cachedAtMs = (diskResult[1] as? Long) ?: 0L
            cachedNextShiftModel = diskResult[2] as? NextShiftDisplayModel
            cachedVacationCountdown = diskResult[6] as? VacationCountdownModel
            cachedNextOffStreak = diskResult[7] as? NextOffStreakModel
            cachedPeriodBalance = diskResult[3] as? PeriodBalanceResult
            @Suppress("UNCHECKED_CAST")
            cachedWorkShifts = diskResult[4] as? List<WorkShift>
            @Suppress("UNCHECKED_CAST")
            val diskBulletins = diskResult[5] as? List<BulletinItem>
            if (diskBulletins != null && currentBulletins.isEmpty()) {
                currentBulletins = diskBulletins
            }
            renderBulletinsCard()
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
                txtStatus.text = DemoModeHelper.str(context, R.string.ui_5c37539c)
                Toast.makeText(
                    context,
                    DemoModeHelper.str(context, R.string.ui_8fb23563),
                    Toast.LENGTH_LONG
                ).show()
                return@launch
            }

            if (!fromSwipe) {
                topLoadingBar.visibility = View.VISIBLE
            }
            txtStatus.text = if (cached != null && !forceNetwork) {
                DemoModeHelper.str(context, R.string.ui_b5ccad75)
            } else {
                DemoModeHelper.str(context, R.string.ui_5899a79a)
            }

            val fresh = NumeronApiClient.fetchStampingState(context, forceRefreshSession = false)
            if (SessionCookieStore.sessionEpoch != epoch) return@launch
            loadBulletinsAsync(forceNetwork = forceNetwork, epoch = epoch)

            swipeRefresh.isRefreshing = false
            topLoadingBar.visibility = View.INVISIBLE
            if (fresh != null) {
                val fetchedAt = System.currentTimeMillis()
                lastNetworkFetchMs = fetchedAt
                currentState = fresh
                selectedReasonCodeId = fresh.defaultReasonCode
                val (loadedShifts, nextShiftModel) = withContext(Dispatchers.IO) {
                    val shifts = cachedWorkShifts ?: CalendarSyncHelper.loadCachedShifts(context)
                    shifts to findNextUpcomingShiftModel(shifts, allowDiskFallback = true)
                }
                if (SessionCookieStore.sessionEpoch != epoch) return@launch
                cachedWorkShifts = loadedShifts
                cachedNextShiftModel = nextShiftModel
                txtStatus.text = UiStyleHelper.formatUpdatedLabel(context, fetchedAt, isCache = false)
                renderStateIfChanged(fresh)
                ShiftWidgetProvider.updateAllWidgets(context)
                QuickStampTileService.requestTileUpdate(context)
            } else {
                txtStatus.text = if (cached != null) {
                    UiStyleHelper.formatUpdatedLabel(context, cachedAtMs, isCache = true)
                        .ifEmpty { DemoModeHelper.str(context, R.string.ui_528cc520) }
                } else {
                    DemoModeHelper.str(context, R.string.ui_df52076b)
                }
            }
        }
    }

    private fun resolveNextShiftTextFromMemory(): String? {
        val now = LocalDateTime.now()
        val fromShifts = findNextUpcomingShiftModel(cachedWorkShifts, allowDiskFallback = false)
        val model = fromShifts ?: cachedNextShiftModel?.takeIf {
            LocalDateTime.of(it.startDate, it.startTime).isAfter(now)
        }
        return formatNextUpcomingShiftText(model)
    }

    private fun renderState(
        state: StampingPageState,
        completed: CompletedShiftInfo? = detectCompletedShiftToday(state),
        nextShiftText: String? = resolveNextShiftTextFromMemory()
    ) {
        val dimDisplayedShift = completed != null && !completed.displayedShiftIsUpcomingLater

        updateWorkingStatusPill(completed)
        updatePeriodBalanceBanner()

        if (state.shiftTimes.isNotEmpty()) {
            txtShiftTimes.visibility = View.VISIBLE
            val timeParts = state.shiftTimes.split(SHIFT_TIME_SPLIT_REGEX, limit = 2)
            txtShiftTimes.text = if (timeParts.size == 2 && timeParts[0].contains(':') && timeParts[1].contains(':')) {
                "${timeParts[0].trim()}\n${timeParts[1].trim()}"
            } else {
                state.shiftTimes
            }
            txtShiftTimes.setTextColor(UiStyleHelper.parseColorCached(if (dimDisplayedShift) UiStyleHelper.textMutedHex(context) else UiStyleHelper.textStrongHex(context)))
            txtShiftTimes.alpha = if (dimDisplayedShift) 0.78f else 1f
        } else {
            txtShiftTimes.visibility = View.GONE
            txtShiftTimes.alpha = 1f
        }

        if (state.shiftWorkplace.isNotEmpty()) {
            txtShiftWorkplace.visibility = View.VISIBLE
            txtShiftWorkplace.text = ShiftDomainUtils.formatDisplayLocation(context, state.shiftWorkplace)
            txtShiftWorkplace.setTextColor(UiStyleHelper.parseColorCached(if (dimDisplayedShift) UiStyleHelper.accentSoftHex(context) else UiStyleHelper.accentHex(context)))
            txtShiftWorkplace.alpha = if (dimDisplayedShift) 0.75f else 1f
        } else if (state.shiftTimes.isEmpty()) {
            txtShiftWorkplace.visibility = View.VISIBLE
            if (completed != null && completed.isNightShift) {
                txtShiftWorkplace.text = DemoModeHelper.str(context, R.string.ui_2db03d7b)
                txtShiftWorkplace.setTextColor(UiStyleHelper.parseColorCached(UiStyleHelper.textMutedHex(context)))
                txtShiftWorkplace.alpha = 0.95f
            } else {
                txtShiftWorkplace.text = DemoModeHelper.str(context, R.string.ui_186065c3)
                txtShiftWorkplace.setTextColor(UiStyleHelper.parseColorCached(UiStyleHelper.accentHex(context)))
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

        val hasRightMeta = txtShiftWorkplace.visibility == View.VISIBLE || txtShiftDetails.visibility == View.VISIBLE || txtPeriodBalance.visibility == View.VISIBLE
        shiftHeroDivider.visibility = if (txtShiftTimes.visibility == View.VISIBLE && hasRightMeta) View.VISIBLE else View.GONE
        shiftHeroDivider.alpha = if (dimDisplayedShift) 0.55f else 0.85f

        val showNextShift = state.shiftTimes.isEmpty() || dimDisplayedShift
        if (showNextShift) {
            if (nextShiftText != null) {
                txtNextShift.text = nextShiftText
                txtNextShift.visibility = View.VISIBLE
            } else {
                txtNextShift.visibility = View.GONE
            }
        } else {
            txtNextShift.visibility = View.GONE
        }
        updateVacationCountdownView()

        updateOptionsToggleText()
        updateDayExtrasButton()

        val isOutNext = state.nextDirection.equals("OUT", ignoreCase = true)
        btnPunch.isEnabled = !isSubmitting && (state.nextDirection == "IN" || state.nextDirection == "OUT")
        val punchLabel = if (state.nextDirection == "IN" || state.nextDirection == "OUT") {
            DemoModeHelper.str(context, if (isOutNext) R.string.stamp_btn_clock_out else R.string.stamp_btn_clock_in)
        } else {
            state.punchButtonText.ifEmpty {
                DemoModeHelper.str(context, if (isOutNext) R.string.stamp_btn_clock_out else R.string.stamp_btn_clock_in)
            }
        }
        val isDemoMode = DemoModeHelper.isDemoEnabled(context)
        val isEarlyOut = isOutNext &&
            !isDemoMode &&
            !isClockOutReadyWindow(state)
        val isUnscheduledIn = !isOutNext && completed == null &&
            !isDemoMode &&
            state.nextDirection.equals("IN", ignoreCase = true) &&
            !isClockInReadyWindow(state)
        val isNeutralPunchBtn = if (isOutNext) isEarlyOut else (completed != null || isUnscheduledIn)
        val punchIconRes = if (isOutNext) R.drawable.ic_notif_stamp_out else R.drawable.ic_notif_stamp_in
        val punchIconHex = if (isNeutralPunchBtn) UiStyleHelper.textSecondaryHex(context) else UiStyleHelper.onAccentTextHex()
        val punchIcon = UiStyleHelper.tintedIconDrawable(context, punchIconRes, punchIconHex, 19)
        if (punchIcon != null) {
            val ssb = SpannableStringBuilder("  ").append(punchLabel)
            val align = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) ImageSpan.ALIGN_CENTER else ImageSpan.ALIGN_BOTTOM
            ssb.setSpan(ImageSpan(punchIcon, align), 0, 1, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
            btnPunch.text = ssb
        } else {
            btnPunch.text = punchLabel
        }
        val stampCardHex = UiStyleHelper.cardHex(context)
        if (isOutNext && isEarlyOut) {
            val neutralColor = UiStyleHelper.parseColorCached(UiStyleHelper.headerCellHex(context))
            val borderHex = UiStyleHelper.borderHex(context)
            val neutRipple = UiStyleHelper.neutralRippleHex(context)
            applyPunchButtonStyle(
                mode = "EARLY_OUT",
                startColor = neutralColor,
                endColor = neutralColor,
                textColor = UiStyleHelper.parseColorCached(UiStyleHelper.textSecondaryHex(context)),
                rippleHex = neutRipple,
                strokeHex = borderHex,
                finalDrawable = UiStyleHelper.rippleHairlineBg(
                    context,
                    UiStyleHelper.headerCellHex(context),
                    12f,
                    neutRipple,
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
        } else if (isOutNext) {
            val (outStart, outEnd) = UiStyleHelper.negativeButtonGradient(context)
            applyPunchButtonStyle(
                mode = "OUT",
                startColor = UiStyleHelper.parseColorCached(outStart),
                endColor = UiStyleHelper.parseColorCached(outEnd),
                textColor = Color.WHITE,
                rippleHex = UiStyleHelper.whiteRippleHex(),
                strokeHex = UiStyleHelper.subtleWhiteStrokeHex(),
                finalDrawable = UiStyleHelper.negativeButtonBg(context, 12f)
            )
            stampCard.background = UiStyleHelper.cardCornerAccentBg(
                context = context,
                fillHex = stampCardHex,
                radiusDp = 16f,
                accentHex = UiStyleHelper.negativeAccentHex(context),
                strong = true
            )
        } else if (completed != null) {
            val (_, posBorder, _) = UiStyleHelper.positiveColors(context)
            val neutralColor = UiStyleHelper.parseColorCached(UiStyleHelper.headerCellHex(context))
            val posRipple = UiStyleHelper.positiveRippleHex(context)
            applyPunchButtonStyle(
                mode = "DONE",
                startColor = neutralColor,
                endColor = neutralColor,
                textColor = UiStyleHelper.parseColorCached(UiStyleHelper.textSecondaryHex(context)),
                rippleHex = posRipple,
                strokeHex = posBorder,
                finalDrawable = UiStyleHelper.rippleHairlineBg(
                    context,
                    UiStyleHelper.headerCellHex(context),
                    12f,
                    posRipple,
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
        } else if (isUnscheduledIn) {
            val neutralColor = UiStyleHelper.parseColorCached(UiStyleHelper.headerCellHex(context))
            val borderHex = UiStyleHelper.borderHex(context)
            val neutRipple = UiStyleHelper.neutralRippleHex(context)
            applyPunchButtonStyle(
                mode = "UNSCHEDULED_IN",
                startColor = neutralColor,
                endColor = neutralColor,
                textColor = UiStyleHelper.parseColorCached(UiStyleHelper.textSecondaryHex(context)),
                rippleHex = neutRipple,
                strokeHex = borderHex,
                finalDrawable = UiStyleHelper.rippleHairlineBg(
                    context,
                    UiStyleHelper.headerCellHex(context),
                    12f,
                    neutRipple,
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
            val (inStart, inEnd) = UiStyleHelper.positiveButtonGradient(context)
            applyPunchButtonStyle(
                mode = "IN",
                startColor = UiStyleHelper.parseColorCached(inStart),
                endColor = UiStyleHelper.parseColorCached(inEnd),
                textColor = Color.WHITE,
                rippleHex = UiStyleHelper.whiteRippleHex(),
                strokeHex = UiStyleHelper.subtleWhiteStrokeHex(),
                finalDrawable = UiStyleHelper.positiveButtonBg(context, 12f)
            )
            stampCard.background = UiStyleHelper.cardCornerAccentBg(
                context = context,
                fillHex = stampCardHex,
                radiusDp = 16f,
                accentHex = UiStyleHelper.positiveAccentHex(context),
                strong = true
            )
        }

        val pairedStamps = StampTimelinePairing.pairStampHistoryRows(
            rows = state.latestStamps,
            nextDirection = state.nextDirection,
            hasMoreStamps = state.hasMoreStamps
        )
        val visibleCount = StampTimelinePairing.computeVisiblePairCount(
            pairs = pairedStamps.pairs,
            initialCompletePairs = INITIAL_COMPLETE_STAMP_PAIRS,
            extraPairsLoaded = extraStampPairsLoaded
        )
        renderStampsTable(pairedStamps.pairs.take(visibleCount), state)
        val hasMoreToReveal = pairedStamps.pairs.size > visibleCount ||
            pairedStamps.hasCutOffTail ||
            state.hasMoreStamps
        showMoreDivider.visibility = if (hasMoreToReveal) View.VISIBLE else View.GONE
        btnShowMore.visibility = if (hasMoreToReveal) View.VISIBLE else View.GONE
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
            val headerTxt = when {
                recentTime != null -> DemoModeHelper.str(context, R.string.ui_5896ebea)
                completedToday != null -> DemoModeHelper.str(context, R.string.ui_d30f5d41)
                earlyClockOut != null -> DemoModeHelper.str(context, R.string.ui_24eafef5)
                upcomingShiftStart != null -> DemoModeHelper.str(context, R.string.ui_74bab051)
                else -> DemoModeHelper.str(context, R.string.ui_21710f05)
            }
            val outTimeStr = completedToday?.outDt?.format(FMT_TIME).orEmpty()
            val bodyTxt = when {
                recentTime != null -> {
                    DemoModeHelper.str(context, R.string.stamp_confirm_recent, recentTime)
                }
                completedToday != null -> {
                    DemoModeHelper.str(context, R.string.stamp_confirm_completed_today, outTimeStr)
                }
                earlyClockOut != null -> {
                    val (remMins, endDt) = earlyClockOut
                    val endStr = endDt.format(FMT_TIME)
                    val remStr = formatDurationCompact(remMins)
                    DemoModeHelper.str(context, R.string.stamp_confirm_early_out, endStr, remStr)
                }
                upcomingShiftStart != null -> {
                    val startStr = upcomingShiftStart.format(FMT_TIME)
                    DemoModeHelper.str(context, R.string.stamp_confirm_early_in, startStr)
                }
                else -> {
                    DemoModeHelper.str(context, R.string.ui_49e624ac)
                }
            }
            UiStyleHelper.showConfirmBottomSheet(
                context = context,
                header = headerTxt,
                message = bodyTxt,
                positiveLabel = DemoModeHelper.str(context, R.string.ui_faead0f5),
                style = UiStyleHelper.ConfirmStyle.WARNING,
                onPositive = { executePunchNow() }
            )
            return
        }

        executePunchNow()
    }

    private fun executePunchNow() {

        if (DemoModeHelper.isDemoEnabled(context)) {
            val prefs = context.numeronPrefs()
            val currentlyIn = prefs.getBoolean(PrefKeys.DEMO_STAMPED_IN, false)
            val wantIn = !currentlyIn
            DemoModeHelper.recordDemoStamp(context, wantIn)
            UiStyleHelper.performStampSuccessHaptic(context)
            editComment.setText("")
            ShiftReminderReceiver.recordLocalStampCompleted(context, stampedIn = wantIn)
            ShiftWidgetProvider.updateAllWidgets(context)
            QuickStampTileService.requestTileUpdate(context)
            val dirLabel = DemoModeHelper.str(context, if (wantIn) R.string.stamp_dir_in else R.string.stamp_dir_out)
            Toast.makeText(
                context,
                DemoModeHelper.str(context, R.string.stamp_demo_recorded, dirLabel),
                Toast.LENGTH_SHORT
            ).show()
            loadState(forceNetwork = false, fromSwipe = false)
            return
        }

        val state = currentState
        val comment = editComment.text?.toString()?.trim().orEmpty()
        setControlsBusy(true, DemoModeHelper.str(context, R.string.ui_e2f208fc))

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
                    val dirLabel = DemoModeHelper.str(context, if (result.directionUsed == "IN") R.string.stamp_dir_in else R.string.stamp_dir_out)
                    result.updatedState?.let {
                        currentState = it
                        selectedReasonCodeId = it.defaultReasonCode
                        txtStatus.text = UiStyleHelper.formatUpdatedLabel(context, lastSuccessfulStampMs, isCache = false)
                        renderStateIfChanged(it, forceRender = true)
                    }
                    ShiftReminderReceiver.recordLocalStampCompleted(
                        context,
                        stampedIn = result.directionUsed.equals("IN", ignoreCase = true)
                    )
                    ShiftWidgetProvider.updateAllWidgets(context)
                    QuickStampTileService.requestTileUpdate(context)
                    Toast.makeText(
                        context,
                        DemoModeHelper.str(context, R.string.stamp_confirmed_dir, dirLabel),
                        Toast.LENGTH_SHORT
                    ).show()
                }
                is StampSubmitResult.AlreadyInDirection -> {
                    UiStyleHelper.performStampInfoHaptic(context)
                    ShiftReminderReceiver.recordLocalStampCompleted(
                        context,
                        stampedIn = result.nextDirection.equals("OUT", ignoreCase = true)
                    )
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
                            text = DemoModeHelper.str(context, R.string.ui_4fe7881f)
                            setTextColor(UiStyleHelper.parseColorCached(UiStyleHelper.negativeTextHex(context)))
                            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                            setTypeface(typeface, Typeface.BOLD)
                            letterSpacing = 0.06f
                        }
                    )
                    root.addView(
                        TextView(context).apply {
                            text = result.message
                            setTextColor(UiStyleHelper.parseColorCached(UiStyleHelper.textSoftHex(context)))
                            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f)
                            setPadding(0, dp(8), 0, dp(16))
                        }
                    )
                    val dialog = UiStyleHelper.createBottomSheetDialog(context, root)
                    val btnOk = Button(context).apply {
                        text = DemoModeHelper.str(context, R.string.common_ok)
                        isAllCaps = false
                        setTextColor(UiStyleHelper.onAccentColor())
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                        setTypeface(typeface, Typeface.BOLD)
                        background = UiStyleHelper.primaryButtonBg(context, 12f)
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

    fun refreshBulletinsDisplay() {
        if (DemoModeHelper.isDemoEnabled(context)) {
            currentBulletins = DemoModeHelper.generateDemoBulletins(context)
            renderBulletinsCard()
            return
        }
        scope.launch {
            val cached = withContext(Dispatchers.IO) {
                NumeronCacheStore.loadCachedBulletins(context)
            }
            if (!isAttachedToWindow) return@launch
            if (cached != null) {
                currentBulletins = cached
            }
            renderBulletinsCard()
        }
    }

    private fun renderAppBulletinsCard() {
        appAnnouncementsCard.render()
        MainActivity.refreshStampUnreadBadge(context)
    }

    private fun applyBulletinBadgeStyle(parsedDeadline: PeriodRequestDeadline?) {
        val (bgHex, bdHex, fgHex) = UiStyleHelper.resolveDeadlineBadgeColors(context, parsedDeadline?.deadlineDate)
        imgBulletinIcon.setImageDrawable(
            UiStyleHelper.tintedIconDrawable(context, R.drawable.ic_bulletin_megaphone, fgHex, 20)
        )
        imgBulletinIcon.background = UiStyleHelper.hairlineBg(context, bgHex, 10f, bdHex)
    }

    private fun renderBulletinsCard() {
        renderAppBulletinsCard()
        val items = NativeBulletinsSheet.filterVisibleBulletins(context, currentBulletins)
        if (items.isEmpty()) {
            bulletinsCard.visibility = View.GONE
            return
        }
        val latest = items.first()
        txtBulletinsCaption.text = DemoModeHelper.str(context, R.string.ui_12952415)
        val unread = NativeBulletinsSheet.isLatestBulletinUnread(context, latest)
        bulletinUnreadDot.visibility = if (unread) View.VISIBLE else View.GONE
        if (items.size > 1) {
            btnAllBulletins.text = DemoModeHelper.str(context, R.string.bulletins_show_all_count, items.size)
            btnAllBulletins.visibility = View.VISIBLE
        } else {
            btnAllBulletins.visibility = View.GONE
        }
        val compactRequestHeadline = ShiftDomainUtils.formatCompactRequestBulletinHeadline(context, latest)
        txtBulletinLatestTitle.text = compactRequestHeadline
            ?: latest.title.ifBlank { DemoModeHelper.str(context, R.string.ui_37bb6ee3) }
        val parsedDeadline = if (compactRequestHeadline != null) {
            ShiftDomainUtils.parseRequestDeadlineFromBulletin(latest)
        } else {
            null
        }
        currentLatestBulletinDeadline = parsedDeadline
        applyBulletinBadgeStyle(parsedDeadline)
        val tapHint = DemoModeHelper.str(context, R.string.ui_62d564a9)
        val metaLead = if (parsedDeadline != null) {
            val startFmt = if (parsedDeadline.periodStart.year == parsedDeadline.periodEnd.year) {
                parsedDeadline.periodStart.format(ShiftDomainUtils.FMT_SHORT_DATE)
            } else {
                parsedDeadline.periodStart.format(ShiftDomainUtils.FMT_DATE_SINGLE)
            }
            val endFmt = parsedDeadline.periodEnd.format(ShiftDomainUtils.FMT_DATE_SINGLE)
            "$startFmt–$endFmt"
        } else {
            latest.dateText
        }
        txtBulletinLatestMeta.text = if (metaLead.isNotBlank()) {
            "$metaLead  •  $tapHint"
        } else {
            tapHint
        }
        bulletinsCard.visibility = View.VISIBLE
    }

    private fun loadBulletinsAsync(forceNetwork: Boolean, epoch: Long) {
        if (DemoModeHelper.isDemoEnabled(context)) return
        val nowMs = System.currentTimeMillis()
        if (!forceNetwork && lastBulletinsFetchMs > 0L && (nowMs - lastBulletinsFetchMs) < BULLETINS_REFRESH_INTERVAL_MS) {
            return
        }
        bulletinsJob?.cancel()
        bulletinsJob = scope.launch {
            val fetched = NumeronBulletinsApi.fetchBulletins(context)
            if (SessionCookieStore.sessionEpoch != epoch || DemoModeHelper.isDemoEnabled(context)) {
                return@launch
            }
            if (fetched != null) {
                lastBulletinsFetchMs = System.currentTimeMillis()
                currentBulletins = fetched
                renderBulletinsCard()
            }
        }
    }

    private fun loadMoreStamps() {
        val state = currentState ?: return
        extraStampPairsLoaded += STAMP_PAIRS_PAGE_STEP
        val pairedNow = StampTimelinePairing.pairStampHistoryRows(
            rows = state.latestStamps,
            nextDirection = state.nextDirection,
            hasMoreStamps = state.hasMoreStamps
        )
        val targetVisibleCount = StampTimelinePairing.computeVisiblePairCount(
            pairs = pairedNow.pairs,
            initialCompletePairs = INITIAL_COMPLETE_STAMP_PAIRS,
            extraPairsLoaded = extraStampPairsLoaded
        )
        if (DemoModeHelper.isDemoEnabled(context) ||
            !state.hasMoreStamps ||
            pairedNow.pairs.size >= targetVisibleCount
        ) {
            renderStateIfChanged(state, forceRender = true)
            return
        }
        val epoch = SessionCookieStore.sessionEpoch
        val nextTake = maxOf(state.currentTake + STAMP_PAIRS_PAGE_STEP * 2, targetVisibleCount * 2 + 2)
        btnShowMore.isEnabled = false
        topLoadingBar.visibility = View.VISIBLE
        txtStatus.text = DemoModeHelper.str(context, R.string.ui_66b9ec9d)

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
                    NumeronCacheStore.saveCachedStampingState(context, updated)
                }
                txtStatus.text = UiStyleHelper.formatUpdatedLabel(context, updatedAt, isCache = false)
                renderStateIfChanged(updated, forceRender = true)
            } else {
                txtStatus.text = ""
                Toast.makeText(
                    context,
                    DemoModeHelper.str(context, R.string.ui_74326c40),
                    Toast.LENGTH_SHORT
                ).show()
            }
        }
    }

    private fun setControlsBusy(busy: Boolean, statusMsg: String) {
        isSubmitting = busy
        btnPunch.isEnabled = !busy
        btnOptionsToggle.isEnabled = !busy
        reasonOptionsList.alpha = if (busy) 0.55f else 1f
        for (i in 0 until reasonOptionsList.childCount) {
            reasonOptionsList.getChildAt(i).isEnabled = !busy
        }
        editComment.isEnabled = !busy
        topLoadingBar.visibility = if (busy) View.VISIBLE else View.INVISIBLE
        txtStatus.text = statusMsg
    }

    private fun buildDemoState(): StampingPageState {
        val prefs = context.numeronPrefs()
        val isIn = prefs.getBoolean(PrefKeys.DEMO_STAMPED_IN, false)
        val today = LocalDate.now()
        val rows = DemoModeHelper.getDemoStampHistoryRows(context)

        val todayDemoShift = (cachedWorkShifts ?: DemoModeHelper.generateDemoWorkShifts(context))
            .firstOrNull { !it.isAllDayLeave && it.start.toLocalDate() == today }
        val shiftTimesText = if (todayDemoShift != null) {
            "${todayDemoShift.start.toLocalTime().format(FMT_TIME)} - ${todayDemoShift.end.toLocalTime().format(FMT_TIME)}"
        } else {
            "07:00 - 15:00"
        }
        val workplaceText = todayDemoShift?.location?.takeIf { it.isNotBlank() }
            ?: DemoModeHelper.str(context, R.string.ui_121a8b54)
        val detailsText = todayDemoShift?.description?.takeIf { it.isNotBlank() }
            ?: DemoModeHelper.str(context, R.string.ui_386c8914)

        return StampingPageState(
            shiftTimes = shiftTimesText,
            shiftWorkplace = workplaceText,
            shiftDetails = detailsText,
            nextDirection = if (isIn) "OUT" else "IN",
            punchButtonText = DemoModeHelper.str(context, if (isIn) R.string.stamp_btn_clock_out else R.string.stamp_btn_clock_in),
            defaultReasonCode = 0,
            reasonCodes = listOf(
                StampReasonCode(0, DemoModeHelper.str(context, R.string.ui_079a731b)),
                StampReasonCode(7, DemoModeHelper.str(context, R.string.ui_3ad5a658))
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

}
