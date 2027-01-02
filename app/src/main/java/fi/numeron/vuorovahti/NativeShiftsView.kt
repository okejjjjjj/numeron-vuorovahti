package fi.numeron.vuorovahti

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Typeface
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.Button
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.core.widget.TextViewCompat
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.Duration
import java.time.LocalDate
import java.time.DayOfWeek
import java.time.YearMonth
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import org.jsoup.Jsoup
import kotlin.math.abs
import android.app.Activity
import java.time.ZonedDateTime
import java.util.concurrent.atomic.AtomicBoolean

data class CalendarFocusHighlight(
    val startDate: LocalDate,
    val endDate: LocalDate,
    val label: String,
    val accentHex: String,
    val highlightCells: Boolean = true
) {
    fun overlapsMonth(ym: YearMonth): Boolean {
        val mStart = ym.atDay(1)
        val mEnd = ym.atEndOfMonth()
        return !endDate.isBefore(mStart) && !startDate.isAfter(mEnd)
    }

    fun contains(date: LocalDate): Boolean =
        highlightCells && !date.isBefore(startDate) && !date.isAfter(endDate)
}

class NativeShiftsView(
    context: Context,
    internal val scope: CoroutineScope,
    internal val onOpenRequestSheet: (preselectedDate: LocalDate, preselectedTypeId: Int?, title: String) -> Unit,
    internal val onEditRequest: ((requestId: Int) -> Unit)? = null,
    internal val onOpenAppMenu: (() -> Unit)? = null
) : LinearLayout(context) {

    internal data class PeriodRange(
        val index: Long,
        val start: LocalDate,
        val end: LocalDate
    )

    internal data class PeriodStats(
        val shiftCount: Int,
        val totalMinutes: Int,
        val morningCount: Int,
        val eveningCount: Int,
        val nightCount: Int
    )

    internal data class WeekAbsenceSpan(
        val key: String,
        val title: String,
        val kind: String,
        val startOffset: Int,
        val endOffset: Int,
        val continuesLeft: Boolean,
        val continuesRight: Boolean,
        val lane: Int,
        val hasCurrentMonthDay: Boolean
    )

    companion object {
        internal const val PERIOD_DAYS = 21L
        internal val FMT_SHORT_DATE: DateTimeFormatter = ShiftDomainUtils.FMT_SHORT_DATE
        internal val FMT_DATE_SINGLE: DateTimeFormatter = ShiftDomainUtils.FMT_DATE_SINGLE
        internal val FMT_DATE_PADDED: DateTimeFormatter = ShiftDomainUtils.FMT_DATE_PADDED
        internal val FMT_TIME: DateTimeFormatter = ShiftDomainUtils.FMT_TIME

        internal fun getMonthsFull(context: Context): Array<String> =
            DemoModeHelper.strArray(context, R.array.months_full)
        internal fun getMonthsShort(context: Context): Array<String> =
            DemoModeHelper.strArray(context, R.array.months_short)
        internal fun getWeekdaysShort(context: Context): Array<String> =
            ShiftDomainUtils.getWeekdaysShort(context)
        internal val LEADING_NUMS_REGEX = ShiftDomainUtils.LEADING_NUMS_REGEX
        internal val MULTI_SPACE_REGEX = ShiftDomainUtils.MULTI_SPACE_REGEX
    }

    internal var displayedMonth: YearMonth = YearMonth.now()
    private var currentData: MonthDisplayData? = null
    private var adjacentDayMap: Map<LocalDate, CalendarDisplayDay> = emptyMap()
    internal var adjacentLoadedMonths: Set<String> = emptySet()
    internal var currentMonthLoaded: Boolean = false
    internal var precomputedPeriodBalances: Map<LocalDate, PeriodBalanceResult?> = emptyMap()
    internal var precomputedBalancesKey: String = ""
    private var loadJob: Job? = null
    private var prefetchJob: Job? = null
    private var absenceEnrichJob: Job? = null
    private val enrichedAbsenceWeeksLock = Any()
    private val enrichedAbsenceWeeks = HashSet<LocalDate>()
    private var lastSessionEpoch: Long = -1L
    private var lastRenderedRenderKey: String? = null
    private var lastRenderedData: MonthDisplayData? = null
    private var lastRenderedAdjacentMap: Map<LocalDate, CalendarDisplayDay>? = null
    private val memoryMonthsLock = Any()
    private val memoryMonths = LinkedHashMap<YearMonth, Pair<MonthDisplayData, Long>>()

    private var swipeDownX: Float = 0f
    private var swipeDownY: Float = 0f
    internal var lastMonthAllowance: ShiftAllowanceSummary? = null
    internal var lastMonthRequestCount: Int = 0
    internal var lastMonthCanShowVacEstimate: Boolean = false
    private val isSyncingCalendarFromShifts = AtomicBoolean(false)
    private var lastShownChangesFingerprint: String = ""

    private val topLoadingBar: ProgressBar
    private val swipeRefresh: SwipeRefreshLayout
    private val headerRow: LinearLayout
    private val txtMonthTitle: TextView
    private val btnTodayPill: TextView
    private val btnList: ImageButton
    private val btnSearch: ImageButton
    private val btnMore: ImageButton
    internal var lastStatusText: String = ""
    internal var activeFocusHighlight: CalendarFocusHighlight? = null
    private var onFocusBackToSource: (() -> Unit)? = null
    private var onFocusClearedByUser: (() -> Unit)? = null
    private val focusBannerBar: LinearLayout
    private val focusBannerDot: View
    private val focusBannerText: TextView
    private val focusBannerBackBtn: Button
    private val focusBannerCloseBtn: ImageButton
    internal val gridContainer: LinearLayout
    internal val monthSummaryCard: LinearLayout
    internal val txtSummaryMain: TextView
    internal val txtSummarySub: TextView
    internal val txtSummaryHint: TextView
    internal val sumArrow: ImageView
    internal val isTwoPaneLandscape: Boolean = UiStyleHelper.isWideLandscape(context, 600)
    internal var selectedPeriodStart: LocalDate? = null
    internal var centerPaneHost: FrameLayout? = null
    internal var centerWeekListContainer: FrameLayout? = null
    internal var rightPaneHost: FrameLayout? = null
    internal var detailPaneWeekHost: FrameLayout? = null
    internal var detailPaneScroll: ScrollView? = null
    internal var detailPaneCard: LinearLayout? = null
    internal var detailOtherReqJob: Job? = null
    internal var isCenterWeekListActive: Boolean = false
    internal var activeWeekAnchorDate: LocalDate? = null
    private var lastSideWeekListMonth: YearMonth? = null
    internal var embeddedWeekListHandle: EmbeddedWeekListHandle? = null
    internal var embeddedWeekListThemeKey: String = "" 

    init {
        orientation = VERTICAL

        topLoadingBar = UiStyleHelper.createTopLoadingBar(context)
        addView(topLoadingBar, LayoutParams(LayoutParams.MATCH_PARENT, dp(2)))

        // Yhden rivin selkeä otsikkopalkki (kuukausi vasemmalla, 3 toimintokuvaketta oikealla)
        headerRow = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(10), dp(8), dp(10), dp(6))
        }

        txtMonthTitle = TextView(context).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 20f)
            setTypeface(typeface, Typeface.BOLD)
            gravity = Gravity.START or Gravity.CENTER_VERTICAL
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            setPadding(dp(4), dp(6), dp(6), dp(6))
            compoundDrawablePadding = dp(4)
            TextViewCompat.setAutoSizeTextTypeUniformWithConfiguration(
                this,
                14,
                20,
                1,
                TypedValue.COMPLEX_UNIT_SP
            )
            setOnClickListener {
                UiStyleHelper.performTickHaptic(it)
                showMonthJumpDialog()
            }
        }
        val titleWrap = FrameLayout(context).apply {
            addView(
                txtMonthTitle,
                FrameLayout.LayoutParams(LayoutParams.MATCH_PARENT, dp(36), Gravity.START or Gravity.CENTER_VERTICAL)
            )
        }
        headerRow.addView(
            titleWrap,
            LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = dp(6)
            }
        )

        btnTodayPill = TextView(context).apply {
            text = DemoModeHelper.str(context, R.string.shifts_today_pill)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            setTypeface(typeface, Typeface.BOLD)
            gravity = Gravity.CENTER
            maxLines = 1
            setPadding(dp(8), dp(5), dp(8), dp(5))
            visibility = View.GONE
            setOnClickListener {
                UiStyleHelper.performTickHaptic(it)
                jumpToCurrentMonth()
            }
        }
        headerRow.addView(
            btnTodayPill,
            LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply {
                marginEnd = dp(6)
            }
        )

        btnList = ImageButton(context).apply {
            scaleType = ImageView.ScaleType.CENTER
            setPadding(0, 0, 0, 0)
            contentDescription = DemoModeHelper.str(context, R.string.cd_week_list)
            setOnClickListener {
                UiStyleHelper.performTickHaptic(it)
                val anchor = activeWeekAnchorDate
                    ?: if (YearMonth.now() == displayedMonth) LocalDate.now() else displayedMonth.atDay(1)
                if (isTwoPaneLandscape) {
                    toggleLandscapeWeekListMode(anchor)
                } else {
                    showSurroundingDaysListSheet(anchor)
                }
            }
        }
        headerRow.addView(btnList, LayoutParams(dp(38), dp(38)))

        btnSearch = ImageButton(context).apply {
            scaleType = ImageView.ScaleType.CENTER
            setPadding(0, 0, 0, 0)
            contentDescription = DemoModeHelper.str(context, R.string.cd_search_shifts)
            setOnClickListener {
                UiStyleHelper.performTickHaptic(it)
                showShiftSearchSheet()
            }
        }
        headerRow.addView(
            btnSearch,
            LayoutParams(dp(38), dp(38)).apply {
                marginStart = dp(6)
            }
        )

        btnMore = ImageButton(context).apply {
            scaleType = ImageView.ScaleType.CENTER
            setPadding(0, 0, 0, 0)
            contentDescription = DemoModeHelper.str(context, R.string.cd_more_actions)
            setOnClickListener {
                UiStyleHelper.performTickHaptic(it)
                onOpenAppMenu?.invoke()
            }
        }
        headerRow.addView(
            btnMore,
            LayoutParams(dp(38), dp(38)).apply {
                marginStart = dp(6)
            }
        )

        addView(headerRow, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

        focusBannerBar = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(10), dp(6), dp(6), dp(6))
            visibility = View.GONE
        }
        focusBannerDot = View(context)
        focusBannerBar.addView(
            focusBannerDot,
            LayoutParams(dp(8), dp(8)).apply { marginEnd = dp(8) }
        )
        focusBannerText = TextView(context).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.2f)
            setTypeface(typeface, Typeface.BOLD)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            UiStyleHelper.applyTabularNums(this)
        }
        focusBannerBar.addView(focusBannerText, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
        focusBannerBackBtn = Button(context).apply {
            text = DemoModeHelper.str(context, R.string.focus_banner_back_btn)
            isAllCaps = false
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            setTypeface(typeface, Typeface.BOLD)
            minWidth = 0
            minimumWidth = 0
            minHeight = 0
            minimumHeight = 0
            setPadding(dp(10), 0, dp(10), 0)
            setOnClickListener {
                UiStyleHelper.performTickHaptic(it)
                onFocusBackToSource?.invoke()
            }
        }
        focusBannerBar.addView(
            focusBannerBackBtn,
            LayoutParams(LayoutParams.WRAP_CONTENT, dp(28)).apply { marginStart = dp(6) }
        )
        focusBannerCloseBtn = ImageButton(context).apply {
            scaleType = ImageView.ScaleType.CENTER
            setPadding(0, 0, 0, 0)
            contentDescription = DemoModeHelper.str(context, R.string.focus_banner_clear_cd)
            setOnClickListener {
                UiStyleHelper.performTickHaptic(it)
                clearFocusHighlight(notifyCleared = true)
            }
        }
        focusBannerBar.addView(
            focusBannerCloseBtn,
            LayoutParams(dp(28), dp(28)).apply { marginStart = dp(4) }
        )
        addView(
            focusBannerBar,
            LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                marginStart = dp(10)
                marginEnd = dp(10)
                bottomMargin = dp(6)
            }
        )

        swipeRefresh = SwipeRefreshLayout(context).apply {
            setOnRefreshListener { loadMonth(forceNetwork = true, fromSwipe = true) }
        }

        val scroll = ScrollView(context).apply {
            isFillViewport = true
        }
        val scrollBody = LinearLayout(context).apply {
            orientation = VERTICAL
            setPadding(dp(6), 0, dp(6), dp(8))
        }
        gridContainer = LinearLayout(context).apply {
            orientation = VERTICAL
        }
        scrollBody.addView(gridContainer, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

        // Moderni kaksiosainen kuukausikoostekortti
        monthSummaryCard = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(14), dp(11), dp(14), dp(11))
            visibility = View.GONE
        }

        val sumLeft = LinearLayout(context).apply {
            orientation = VERTICAL
        }
        txtSummaryMain = TextView(context).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            setTypeface(typeface, Typeface.BOLD)
            UiStyleHelper.applyTabularNums(this)
        }
        txtSummarySub = TextView(context).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            setPadding(0, dp(2), 0, 0)
            UiStyleHelper.applyTabularNums(this)
        }
        sumLeft.addView(txtSummaryMain)
        sumLeft.addView(txtSummarySub)
        monthSummaryCard.addView(sumLeft, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))

        txtSummaryHint = TextView(context).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setTypeface(typeface, Typeface.BOLD)
        }
        monthSummaryCard.addView(
            txtSummaryHint,
            LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply {
                marginStart = dp(8)
            }
        )
        sumArrow = ImageView(context).apply {
            scaleType = ImageView.ScaleType.CENTER_INSIDE
        }
        monthSummaryCard.addView(
            sumArrow,
            LayoutParams(dp(16), dp(16)).apply {
                marginStart = dp(6)
            }
        )
        monthSummaryCard.setOnClickListener {
            val summary = lastMonthAllowance
            val canShowPaydayEst = ShiftAllowanceHelper.isSalaryEstimatesActive(context) &&
                ShiftAllowanceHelper.isPaydayConfigured(context)
            if (summary == null && lastMonthRequestCount <= 0 && !lastMonthCanShowVacEstimate && !canShowPaydayEst) {
                return@setOnClickListener
            }
            val mName = getMonthsFull(context)[displayedMonth.monthValue - 1]
            showAllowanceBottomSheet("$mName ${displayedMonth.year}", summary)
        }

        scrollBody.addView(
            monthSummaryCard,
            LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(10)
                bottomMargin = dp(6)
                marginStart = dp(2)
                marginEnd = dp(2)
            }
        )

        scroll.addView(scrollBody, FrameLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        swipeRefresh.addView(scroll)
        if (isTwoPaneLandscape) {
            val splitRow = LinearLayout(context).apply { orientation = HORIZONTAL }
            val cWeek = FrameLayout(context).apply {
                visibility = View.GONE
            }
            centerWeekListContainer = cWeek
            val cHost = FrameLayout(context).apply {
                addView(
                    swipeRefresh,
                    FrameLayout.LayoutParams(
                        FrameLayout.LayoutParams.MATCH_PARENT,
                        FrameLayout.LayoutParams.MATCH_PARENT
                    )
                )
                addView(
                    cWeek,
                    FrameLayout.LayoutParams(
                        FrameLayout.LayoutParams.MATCH_PARENT,
                        FrameLayout.LayoutParams.MATCH_PARENT
                    ).apply {
                        marginStart = dp(10)
                        marginEnd = dp(4)
                        topMargin = dp(4)
                        bottomMargin = dp(8)
                    }
                )
            }
            centerPaneHost = cHost
            splitRow.addView(cHost, LayoutParams(0, LayoutParams.MATCH_PARENT, 1.48f))

            val dCard = LinearLayout(context).apply { orientation = VERTICAL }
            val dScroll = ScrollView(context).apply {
                isFillViewport = false
                overScrollMode = View.OVER_SCROLL_IF_CONTENT_SCROLLS
                visibility = View.GONE
            }
            dScroll.addView(dCard, FrameLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
            detailPaneCard = dCard
            detailPaneScroll = dScroll

            val dWeek = FrameLayout(context).apply {
                visibility = View.VISIBLE
            }
            detailPaneWeekHost = dWeek

            val rHost = FrameLayout(context).apply {
                addView(
                    dWeek,
                    FrameLayout.LayoutParams(
                        FrameLayout.LayoutParams.MATCH_PARENT,
                        FrameLayout.LayoutParams.MATCH_PARENT
                    )
                )
                addView(
                    dScroll,
                    FrameLayout.LayoutParams(
                        FrameLayout.LayoutParams.MATCH_PARENT,
                        FrameLayout.LayoutParams.MATCH_PARENT
                    )
                )
            }
            rightPaneHost = rHost
            splitRow.addView(
                rHost,
                LayoutParams(0, LayoutParams.MATCH_PARENT, 1f).apply {
                    marginStart = dp(6)
                    marginEnd = dp(10)
                    topMargin = dp(4)
                    bottomMargin = dp(8)
                }
            )
            addView(splitRow, LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f))
        } else {
            addView(swipeRefresh, LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f))
        }

        applyThemeColors(reRenderGrid = false)
    }

    fun applyThemeColors(reRenderGrid: Boolean = true) {
        val bg = UiStyleHelper.bgHex(context)
        val card = UiStyleHelper.cardHex(context)
        val chipBg = UiStyleHelper.headerCellHex(context)
        val accent = UiStyleHelper.accentHex(context)
        val primary = UiStyleHelper.textPrimaryHex(context)
        val muted = UiStyleHelper.textMutedHex(context)
        val secondary = UiStyleHelper.textSecondaryHex(context)

        val primaryColor = UiStyleHelper.parseColorCached(primary)
        val mutedColor = UiStyleHelper.parseColorCached(muted)

        setBackgroundColor(UiStyleHelper.parseColorCached(bg))
        topLoadingBar.indeterminateTintList = ColorStateList.valueOf(UiStyleHelper.parseColorCached(accent))
        UiStyleHelper.configureSwipeRefresh(swipeRefresh)

        txtMonthTitle.setTextColor(primaryColor)
        txtMonthTitle.setCompoundDrawables(
            null,
            null,
            UiStyleHelper.tintedIconDrawable(context, R.drawable.ic_chevron_down, accent, 18),
            null
        )
        txtMonthTitle.background = UiStyleHelper.rippleTransparentBg(context, 12f)

        val (todayBg, todayBd, todayFg) = UiStyleHelper.infoColors(context)
        btnTodayPill.setTextColor(UiStyleHelper.parseColorCached(todayFg))
        btnTodayPill.background = UiStyleHelper.rippleHairlineBg(context, todayBg, 99f, strokeHex = todayBd)
        updateListToggleButtonStyle()
        btnSearch.setImageDrawable(UiStyleHelper.tintedIconDrawable(context, R.drawable.ic_search, secondary))
        btnSearch.background = UiStyleHelper.rippleHairlineBg(context, chipBg, 99f, strokeHex = null)
        btnMore.setImageDrawable(UiStyleHelper.tintedIconDrawable(context, R.drawable.ic_menu, secondary))
        btnMore.background = UiStyleHelper.rippleHairlineBg(context, chipBg, 99f, strokeHex = null)

        txtSummaryMain.setTextColor(primaryColor)
        txtSummarySub.setTextColor(mutedColor)
        txtSummaryHint.setTextColor(mutedColor)
        sumArrow.setImageDrawable(UiStyleHelper.tintedIconDrawable(context, R.drawable.ic_chevron_small, muted))
        monthSummaryCard.background = UiStyleHelper.rippleCardCornerAccentBg(context, card, 16f, accentHex = accent, strong = false)
        val cardPanelBg = UiStyleHelper.cardCornerAccentBg(context, card, 16f, accentHex = accent, strong = false)
        rightPaneHost?.background = cardPanelBg
        centerWeekListContainer?.background = UiStyleHelper.cardCornerAccentBg(context, card, 16f, accentHex = accent, strong = false)
        updateFocusBannerUi()
        val curThemeKey = UiStyleHelper.themeCacheKey(context)
        if (isTwoPaneLandscape && embeddedWeekListHandle != null && embeddedWeekListThemeKey != curThemeKey) {
            val anchor = activeWeekAnchorDate
                ?: if (YearMonth.now() == displayedMonth) LocalDate.now() else displayedMonth.atDay(1)
            val targetHost = if (isCenterWeekListActive) centerWeekListContainer else detailPaneWeekHost
            if (targetHost != null) {
                mountLandscapeWeekList(targetHost, anchor, scrollToDate = null)
            }
        }

        if (reRenderGrid) {
            renderCalendarGridIfChanged()
        }
    }

    private fun animateMonthSlide(direction: Int) {
        gridContainer.animate().cancel()
        if (!UiStyleHelper.areAnimationsEnabled(context)) {
            gridContainer.translationX = 0f
            gridContainer.alpha = 1f
            return
        }
        val shift = dp(24).toFloat() * direction
        gridContainer.translationX = shift
        gridContainer.alpha = 0.35f
        gridContainer.animate()
            .translationX(0f)
            .alpha(1f)
            .setDuration(150L)
            .start()
    }

    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                swipeDownX = ev.x
                swipeDownY = ev.y
            }
            MotionEvent.ACTION_UP -> {
                val dx = ev.x - swipeDownX
                val dy = ev.y - swipeDownY
                if (!isCenterWeekListActive && !(isTwoPaneLandscape && swipeDownX > (centerPaneHost?.right ?: swipeRefresh.right)) && abs(dx) > dp(64) && abs(dx) > abs(dy) * 1.8f) {
                    val cancelEv = MotionEvent.obtain(ev)
                    cancelEv.action = MotionEvent.ACTION_CANCEL
                    super.dispatchTouchEvent(cancelEv)
                    cancelEv.recycle()

                    UiStyleHelper.performTickHaptic(this)
                    val dir = if (dx < 0f) 1 else -1
                    displayedMonth = if (dir > 0) displayedMonth.plusMonths(1) else displayedMonth.minusMonths(1)
                    syncFocusHighlightForDisplayedMonth()
                    animateMonthSlide(dir)
                    loadMonth(forceNetwork = false, fromSwipe = false)
                    return true
                }
            }
        }
        return super.dispatchTouchEvent(ev)
    }

    fun onShow(forceNetwork: Boolean = false) {
        applyThemeColors(reRenderGrid = false)
        loadMonth(forceNetwork = forceNetwork, fromSwipe = false)
        maybeShowFirstCalendarInfoDialog()
    }

    private fun maybeShowFirstCalendarInfoDialog() {
        if (DemoModeHelper.isDemoEnabled(context)) return
        if (UrlNormalizer.getSavedBaseUrl(context).isBlank()) return
        val prefs = context.numeronPrefs()
        if (prefs.getBoolean(PrefKeys.CAL_ACTUAL_TIMES_INFO_SHOWN, false)) return

        val altBg = UiStyleHelper.cardAltHex(context)
        val accentHex = UiStyleHelper.accentHex(context)
        val primaryColor = UiStyleHelper.parseColorCached(UiStyleHelper.textPrimaryHex(context))
        val secondaryColor = UiStyleHelper.parseColorCached(UiStyleHelper.textSecondaryHex(context))
        val balanceOn = PeriodBalanceManager.isEnabled(context)
        val today = LocalDate.now()
        val (curPStart, curPEnd) = PeriodBalanceManager.getPeriodBoundsForDate(context, today)
        val periodRangeStr = "${curPStart.format(FMT_SHORT_DATE)}–${curPEnd.format(FMT_SHORT_DATE)}"
        val todayStr = today.format(FMT_SHORT_DATE)

        val root = LinearLayout(context).apply {
            orientation = VERTICAL
            setPadding(dp(20), dp(6), dp(20), dp(10))
        }
        root.addView(
            TextView(context).apply {
                text = DemoModeHelper.str(context, R.string.cal_actual_times_info_header)
                setTextColor(UiStyleHelper.parseColorCached(accentHex))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                setTypeface(typeface, Typeface.BOLD)
                letterSpacing = 0.06f
                setPadding(0, 0, 0, dp(10))
            }
        )

        fun addInfoSection(dotHex: String, titleText: String, bodyText: String, bottomMarginDp: Int) {
            val box = LinearLayout(context).apply {
                orientation = VERTICAL
                background = UiStyleHelper.hairlineBg(context, altBg, 14f)
                setPadding(dp(13), dp(10), dp(13), dp(10))
            }
            val titleRow = LinearLayout(context).apply {
                orientation = HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            titleRow.addView(
                View(context).apply { background = UiStyleHelper.ovalBg(dotHex) },
                LayoutParams(dp(7), dp(7)).apply { marginEnd = dp(8) }
            )
            titleRow.addView(
                TextView(context).apply {
                    text = titleText
                    setTextColor(primaryColor)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                    setTypeface(typeface, Typeface.BOLD)
                },
                LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f)
            )
            box.addView(titleRow)
            box.addView(
                TextView(context).apply {
                    text = bodyText
                    setTextColor(secondaryColor)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                    setLineSpacing(0f, 1.22f)
                    setPadding(0, dp(5), 0, 0)
                    UiStyleHelper.applyTabularNums(this)
                }
            )
            root.addView(
                box,
                LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                    bottomMargin = dp(bottomMarginDp)
                }
            )
        }

        addInfoSection(
            dotHex = accentHex,
            titleText = DemoModeHelper.str(context, R.string.cal_actual_times_info_sec1_title),
            bodyText = DemoModeHelper.str(context, R.string.cal_actual_times_info_body_1),
            bottomMarginDp = 10
        )
        if (balanceOn) {
            addInfoSection(
                dotHex = UiStyleHelper.positiveTextHex(context),
                titleText = DemoModeHelper.str(context, R.string.cal_actual_times_info_sec2_title),
                bodyText = DemoModeHelper.str(context, R.string.cal_actual_times_info_body_2, periodRangeStr),
                bottomMarginDp = 10
            )
            addInfoSection(
                dotHex = UiStyleHelper.warningIconHex(context),
                titleText = DemoModeHelper.str(context, R.string.cal_actual_times_info_sec3_title),
                bodyText = DemoModeHelper.str(context, R.string.cal_actual_times_info_body_3, todayStr),
                bottomMarginDp = 14
            )
        } else {
            addInfoSection(
                dotHex = UiStyleHelper.warningIconHex(context),
                titleText = DemoModeHelper.str(context, R.string.cal_actual_times_info_off_title),
                bodyText = DemoModeHelper.str(context, R.string.cal_actual_times_info_off_body),
                bottomMarginDp = 14
            )
        }
        val dialog = UiStyleHelper.createBottomSheetDialog(context, root)
        val btnOk = Button(context).apply {
            text = DemoModeHelper.str(context, R.string.cal_actual_times_info_ok)
            isAllCaps = false
            setTextColor(UiStyleHelper.onAccentColor())
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            setTypeface(typeface, Typeface.BOLD)
            background = UiStyleHelper.primaryButtonBg(context, 12f)
            setOnClickListener {
                UiStyleHelper.performTickHaptic(it)
                dialog.dismiss()
            }
        }
        root.addView(btnOk, LayoutParams(LayoutParams.MATCH_PARENT, dp(44)))
        post {
            val hostAct = context as? Activity
            if (!isAttachedToWindow || (hostAct != null && (hostAct.isFinishing || hostAct.isDestroyed))) {
                return@post
            }
            if (prefs.getBoolean(PrefKeys.CAL_ACTUAL_TIMES_INFO_SHOWN, false)) {
                return@post
            }
            prefs.edit().putBoolean(PrefKeys.CAL_ACTUAL_TIMES_INFO_SHOWN, true).apply()
            dialog.show()
        }
    }

    fun refreshFromCacheAndNetwork() {
        applyThemeColors(reRenderGrid = false)
        loadMonth(forceNetwork = true, fromSwipe = false)
    }

    fun reloadFromCacheAfterPastFetch() {
        clearMemoryMonths()
        adjacentDayMap = emptyMap()
        adjacentLoadedMonths = emptySet()
        currentMonthLoaded = false
        lastRenderedRenderKey = null
        loadMonth(forceNetwork = false, fromSwipe = false)
    }

    fun isOnCurrentMonth(): Boolean = displayedMonth == YearMonth.now()

    private fun updateFocusBannerUi() {
        val hl = activeFocusHighlight
        if (hl == null) {
            if (focusBannerBar.visibility != View.GONE) {
                UiStyleHelper.beginSmoothLayoutTransition(this, 155L)
                focusBannerBar.visibility = View.GONE
            }
            return
        }
        val cardHex = UiStyleHelper.cardHex(context)
        val primaryColor = UiStyleHelper.parseColorCached(UiStyleHelper.textPrimaryHex(context))
        val mutedHex = UiStyleHelper.textMutedHex(context)
        val (infoBg, infoBd, infoFg) = UiStyleHelper.infoColors(context)

        focusBannerBar.background = UiStyleHelper.cardCornerAccentBg(
            context = context,
            fillHex = cardHex,
            radiusDp = 12f,
            accentHex = hl.accentHex,
            strong = false
        )
        focusBannerDot.background = UiStyleHelper.roundedBg(context, hl.accentHex, UiStyleHelper.transparentHex(), 99f, 0)
        focusBannerText.text = hl.label
        focusBannerText.setTextColor(primaryColor)

        val hasBack = onFocusBackToSource != null
        focusBannerBackBtn.visibility = if (hasBack) View.VISIBLE else View.GONE
        if (hasBack) {
            focusBannerBackBtn.text = DemoModeHelper.str(context, R.string.focus_banner_back_btn)
            focusBannerBackBtn.setTextColor(UiStyleHelper.parseColorCached(infoFg))
            focusBannerBackBtn.background = UiStyleHelper.rippleHairlineBg(context, infoBg, 99f, strokeHex = infoBd)
        }
        focusBannerCloseBtn.contentDescription = DemoModeHelper.str(context, R.string.focus_banner_clear_cd)
        focusBannerCloseBtn.setImageDrawable(UiStyleHelper.tintedIconDrawable(context, R.drawable.ic_nav_close, mutedHex, 15))
        focusBannerCloseBtn.background = UiStyleHelper.rippleTransparentBg(context, 99f)
        if (focusBannerBar.visibility != View.VISIBLE) {
            UiStyleHelper.beginSmoothLayoutTransition(this, 155L)
            focusBannerBar.visibility = View.VISIBLE
        }
    }

    internal fun syncFocusHighlightForDisplayedMonth() {
        val hl = activeFocusHighlight ?: return
        if (!hl.overlapsMonth(displayedMonth)) {
            clearFocusHighlight(notifyCleared = true)
        }
    }

    fun clearFocusHighlight(notifyCleared: Boolean = false) {
        val hadAny = activeFocusHighlight != null || onFocusBackToSource != null
        val clearCb = onFocusClearedByUser
        activeFocusHighlight = null
        onFocusBackToSource = null
        onFocusClearedByUser = null
        updateFocusBannerUi()
        if (hadAny) {
            renderCalendarGridIfChanged()
        }
        if (notifyCleared) {
            clearCb?.invoke()
        }
    }

    fun jumpToHighlight(
        highlight: CalendarFocusHighlight,
        onBackToSource: (() -> Unit)? = null,
        onCleared: (() -> Unit)? = null
    ) {
        activeFocusHighlight = highlight
        onFocusBackToSource = onBackToSource
        onFocusClearedByUser = onCleared
        updateFocusBannerUi()
        val targetYm = YearMonth.from(highlight.startDate)
        val prevMonth = displayedMonth
        if (prevMonth != targetYm) {
            displayedMonth = targetYm
            animateMonthSlide(if (targetYm.isAfter(prevMonth)) 1 else -1)
        }
        applyThemeColors(reRenderGrid = false)
        loadMonth(forceNetwork = false, fromSwipe = false)
        renderCalendarGridIfChanged()
    }

    fun jumpToCurrentMonth() {
        val nowYm = YearMonth.now()
        val prevMonth = displayedMonth
        if (prevMonth != nowYm) {
            displayedMonth = nowYm
            animateMonthSlide(if (nowYm.isAfter(prevMonth)) 1 else -1)
        }
        syncFocusHighlightForDisplayedMonth()
        applyThemeColors(reRenderGrid = false)
        loadMonth(forceNetwork = false, fromSwipe = false)
    }

    fun jumpToDate(targetDate: LocalDate) {
        val targetYm = YearMonth.from(targetDate)
        val prevMonth = displayedMonth
        if (prevMonth != targetYm) {
            displayedMonth = targetYm
            animateMonthSlide(if (targetYm.isAfter(prevMonth)) 1 else -1)
        }
        syncFocusHighlightForDisplayedMonth()
        applyThemeColors(reRenderGrid = false)
        loadMonth(forceNetwork = false, fromSwipe = false)
    }

    private fun updateLocalizedLabels() {
        val monthName = getMonthsFull(context)[displayedMonth.monthValue - 1]
        txtMonthTitle.text = "$monthName ${displayedMonth.year}"
        btnTodayPill.text = DemoModeHelper.str(context, R.string.shifts_today_pill)
        val nextTodayVis = if (isOnCurrentMonth()) View.GONE else View.VISIBLE
        if (btnTodayPill.visibility != nextTodayVis) {
            UiStyleHelper.beginSmoothLayoutTransition(headerRow, 150L)
            btnTodayPill.visibility = nextTodayVis
        }
        txtSummaryHint.text = DemoModeHelper.str(context, R.string.ui_56d5a02a)
        btnList.contentDescription = DemoModeHelper.str(context, R.string.cd_week_list)
        btnSearch.contentDescription = DemoModeHelper.str(context, R.string.ui_7dce5428)
        btnMore.contentDescription = DemoModeHelper.str(context, R.string.cd_more_actions)
        updateFocusBannerUi()
    }

    private var cachedCombinedCurRef: MonthDisplayData? = null
    private var cachedCombinedAdjRef: Map<LocalDate, CalendarDisplayDay>? = null
    private var cachedCombinedMap: Map<LocalDate, CalendarDisplayDay>? = null

    internal fun buildCombinedDayMap(): Map<LocalDate, CalendarDisplayDay> {
        val cur = currentData
        val adj = adjacentDayMap
        val cached = cachedCombinedMap
        if (cached != null && cur === cachedCombinedCurRef && adj === cachedCombinedAdjRef) {
            return cached
        }
        val combined = LinkedHashMap<LocalDate, CalendarDisplayDay>(adj.size + (cur?.days?.size ?: 0))
        combined.putAll(adj)
        cur?.days?.let { combined.putAll(it) }
        cachedCombinedCurRef = cur
        cachedCombinedAdjRef = adj
        cachedCombinedMap = combined
        return combined
    }

    internal fun getMemoryMonth(ym: YearMonth): Pair<MonthDisplayData, Long>? =
        synchronized(memoryMonthsLock) { memoryMonths[ym] }

    private fun clearMemoryMonths() {
        synchronized(memoryMonthsLock) { memoryMonths.clear() }
    }

    internal fun storeMemoryMonth(ym: YearMonth, data: MonthDisplayData, fetchedAtMs: Long) {
        synchronized(memoryMonthsLock) {
            memoryMonths.remove(ym)
            memoryMonths[ym] = data to fetchedAtMs
            if (memoryMonths.size > 12) {
                val oldest = memoryMonths.keys.firstOrNull()
                if (oldest != null) memoryMonths.remove(oldest)
            }
        }
    }

    private fun loadAdjacentMonthsCacheSync(ym: YearMonth): Pair<Map<LocalDate, CalendarDisplayDay>, Set<String>> {
        val map = LinkedHashMap<LocalDate, CalendarDisplayDay>()
        val loadedKeys = LinkedHashSet<String>()
        val prevYm = ym.minusMonths(1)
        val nextYm = ym.plusMonths(1)
        if (DemoModeHelper.isDemoEnabled(context)) {
            val demoShifts = DemoModeHelper.generateDemoWorkShifts(context)
            NumeronCacheStore.buildMonthDisplayFromCachedShifts(demoShifts, prevYm.year, prevYm.monthValue)?.days?.let { map.putAll(it) }
            NumeronCacheStore.buildMonthDisplayFromCachedShifts(demoShifts, nextYm.year, nextYm.monthValue)?.days?.let { map.putAll(it) }
            HolidayMedalHelper.preloadYears(context, listOf(ym.year, prevYm.year, nextYm.year))
            return map to loadedKeys
        }
        val cachedShifts by lazy { CalendarSyncHelper.loadCachedShifts(context) }
        for (adjYm in listOf(prevYm, nextYm)) {
            val mem = getMemoryMonth(adjYm)?.first
            val disk = mem
                ?: NumeronCacheStore.loadMonthDisplayCache(context, adjYm.year, adjYm.monthValue)
                ?: YearlyArchiveStore.loadArchivedMonth(context, adjYm.year, adjYm.monthValue)
            if (disk != null) {
                loadedKeys.add(adjYm.toString())
                map.putAll(disk.days)
            } else {
                cachedShifts?.let {
                    NumeronCacheStore.buildMonthDisplayFromCachedShifts(it, adjYm.year, adjYm.monthValue)
                }?.days?.let { map.putAll(it) }
            }
        }
        HolidayMedalHelper.preloadYears(context, listOf(ym.year, prevYm.year, nextYm.year))
        return map to loadedKeys
    }

    internal fun buildPrecomputedBalancesKey(
        ym: YearMonth,
        curLoaded: Boolean,
        adjLoadedCount: Int
    ): String {
        val isDemo = DemoModeHelper.isDemoEnabled(context)
        val anchor = context.numeronPrefs().getString(PrefKeys.SHIFT_PERIOD_ANCHOR_ISO, "2026-12-28").orEmpty()
        val demoKey = if (isDemo) DemoModeHelper.getDemoShiftChangeKey(context) else ""
        return "$ym|$isDemo|${PeriodBalanceManager.version}|$curLoaded|$adjLoadedCount|$anchor|$demoKey"
    }

    private fun precomputeMonthPeriodBalancesSync(
        ym: YearMonth,
        monthData: MonthDisplayData?,
        adjMap: Map<LocalDate, CalendarDisplayDay>,
        curLoaded: Boolean,
        adjLoaded: Set<String>
    ): Pair<String, Map<LocalDate, PeriodBalanceResult?>> {
        val isDemo = DemoModeHelper.isDemoEnabled(context)
        val key = buildPrecomputedBalancesKey(ym, curLoaded, adjLoaded.size)
        val combined = LinkedHashMap<LocalDate, CalendarDisplayDay>(adjMap)
        monthData?.days?.let { combined.putAll(it) }
        val availableMonths = LinkedHashSet<String>().apply {
            if (curLoaded) add(ym.toString())
            addAll(adjLoaded)
        }
        val anchorMonday = ShiftDomainUtils.resolvePeriodAnchorMonday(context)
        val startMonday = ym.atDay(1).with(DayOfWeek.MONDAY)
        val endSunday = ym.atEndOfMonth().with(DayOfWeek.SUNDAY)
        val result = HashMap<LocalDate, PeriodBalanceResult?>(4)
        var weekStart = startMonday
        while (!weekStart.isAfter(endSunday)) {
            val period = resolvePeriodRange(weekStart, anchorMonday)
            if (!result.containsKey(period.start)) {
                result[period.start] = if (isDemo) {
                    DemoModeHelper.computeDemoPeriodBalance(context, period.start, period.end, combined)
                } else {
                    PeriodBalanceManager.computePeriodBalance(
                        context = context,
                        periodStart = period.start,
                        periodEnd = period.end,
                        combinedDayMap = combined,
                        availableMonths = availableMonths,
                        requireBalanceEnabled = false
                    )
                }
            }
            weekStart = weekStart.plusWeeks(1)
        }
        return key to result
    }

    private fun buildRenderKey(): String {
        val prefs = context.numeronPrefs()
        val en = DemoModeHelper.isEnglish(context)
        val isDemo = DemoModeHelper.isDemoEnabled(context)
        val themeKey = UiStyleHelper.themeCacheKey(context)
        val tinted = UiStyleHelper.isTintedShifts(context)
        val (morningRgb, eveningRgb, nightRgb) = UiStyleHelper.shiftCategoryColors(prefs)
        val showPeriods = prefs.getBoolean(PrefKeys.SHOW_SHIFT_PERIODS, true)
        val showHolidays = prefs.getBoolean(PrefKeys.SHOW_FINNISH_HOLIDAYS, true)
        val showShortRest = prefs.getBoolean(PrefKeys.SHOW_SHORT_REST_WARNING, true)
        val highlightOther = DemoModeHelper.isHighlightOtherLocationEnabled(context)
        val homeUnit = DemoModeHelper.resolveHomeUnitName(context)
        val balanceEnabled = PeriodBalanceManager.isEnabled(context)
        val balVer = PeriodBalanceManager.version
        val anchor = prefs.getString(PrefKeys.SHIFT_PERIOD_ANCHOR_ISO, "2026-12-28").orEmpty()
        val openChangesVer = CalendarChangeTracker.version
        val reqCacheTs = ShiftRequestsHelper.getRequestsCacheTimestamp(context)
        val dlVer = NumeronCacheStore.requestDeadlinesVersion
        val notesVer = DayNotesManager.version
        val medalVer = HolidayMedalHelper.version
        val unitMergeVer = ShiftDomainUtils.unitMergeVersion
        val salaryVer = ShiftAllowanceHelper.version
        val demoChangeKey = if (isDemo) DemoModeHelper.getDemoShiftChangeKey(context) else ""
        val focusKey = activeFocusHighlight?.let { "${it.startDate}_${it.endDate}_${it.highlightCells}_${it.accentHex}" }.orEmpty()
        return "$displayedMonth|$en|$isDemo|$demoChangeKey|$themeKey|$tinted|$morningRgb|$highlightOther|$homeUnit|$unitMergeVer|$salaryVer|$eveningRgb|$nightRgb|$showPeriods|$showHolidays|$showShortRest|$balanceEnabled|$balVer|$currentMonthLoaded|${adjacentLoadedMonths.size}|$anchor|$openChangesVer|$reqCacheTs|$dlVer|$notesVer|$medalVer|${LocalDate.now()}|$focusKey|$selectedPeriodStart|$isCenterWeekListActive"
    }

    internal fun renderCalendarGridIfChanged(forceRender: Boolean = false) {
        val key = buildRenderKey()
        val data = currentData
        val adj = adjacentDayMap
        if (!forceRender && key == lastRenderedRenderKey && data == lastRenderedData && adj == lastRenderedAdjacentMap) {
            return
        }
        lastRenderedRenderKey = key
        lastRenderedData = data
        lastRenderedAdjacentMap = adj
        renderCalendarGrid()
    }

    private fun scheduleNextMonthPrefetch(baseYm: YearMonth) {
        if (DemoModeHelper.isDemoEnabled(context)) return
        val baseUrl = UrlNormalizer.getSavedBaseUrl(context)
        if (baseUrl.isBlank()) return

        val nowMs = System.currentTimeMillis()
        val targets = listOf(baseYm.plusMonths(1), baseYm.minusMonths(1)).filter { targetYm ->
            val existingMem = getMemoryMonth(targetYm)
            existingMem == null || (nowMs - existingMem.second) >= 5L * 60_000L
        }
        if (targets.isEmpty()) return

        prefetchJob?.cancel()
        prefetchJob = scope.launch {
            val fetchedResults = coroutineScope {
                targets.map { targetYm ->
                    async(Dispatchers.IO) {
                        val savedMs = NumeronCacheStore.getMonthCacheSavedAtMs(context, targetYm.year, targetYm.monthValue)
                        if (savedMs > 0L && (System.currentTimeMillis() - savedMs) < 10L * 60_000L) {
                            val diskData = NumeronCacheStore.loadMonthDisplayCache(context, targetYm.year, targetYm.monthValue)
                            if (diskData != null) {
                                return@async Triple(targetYm, diskData, savedMs)
                            }
                        }
                        val html = NumeronApiClient.fetchMonthCalendarHtml(context, targetYm.year, targetYm.monthValue)
                            ?: return@async null
                        val parsed = withContext(Dispatchers.Default) {
                            NumeronParser.parseMonthForDisplay(html)
                        } ?: return@async null
                        NumeronCacheStore.saveMonthDisplayCache(context, parsed)
                        PeriodBalanceManager.recordMonthSnapshot(context, parsed)
                        Triple(targetYm, parsed, System.currentTimeMillis())
                    }
                }.awaitAll().filterNotNull()
            }
            for ((targetYm, parsed, ts) in fetchedResults) {
                storeMemoryMonth(targetYm, parsed, ts)
            }
            if (fetchedResults.isNotEmpty() && displayedMonth == baseYm) {
                val adjPair = withContext(Dispatchers.IO) { loadAdjacentMonthsCacheSync(baseYm) }
                adjacentDayMap = adjPair.first
                adjacentLoadedMonths = adjPair.second
                renderCalendarGridIfChanged()
            }
        }
    }

    private fun preserveKnownTimedAbsences(
        fresh: MonthDisplayData,
        previous: MonthDisplayData?
    ): MonthDisplayData {
        if (previous == null || previous.days.isEmpty()) return fresh
        var anyChanged = false
        val mergedDays = LinkedHashMap<LocalDate, CalendarDisplayDay>(fresh.days.size)
        for ((date, day) in fresh.days) {
            val prevDay = previous.days[date]
            val prevAbsences = prevDay?.absences.orEmpty()
            var dayChanged = false
            var workingDay = day

            // Säilytetään jo /Calendar/List-näkymästä rikastetut oikeat työpisteet, jos tuore
            // kuukausinäkymä palautti monivuoropäivälle pelkän "2 työtä" -tiivistelmän.
            val freshMissingLoc = workingDay.shifts.isNotEmpty() && workingDay.shifts.any {
                it.location.isBlank() || ShiftDomainUtils.isGenericShiftPlaceholder(it.location)
            }
            val prevShifts = prevDay?.shifts.orEmpty()
            val prevHasRealLocs = prevShifts.isNotEmpty() && prevShifts.all {
                it.location.isNotBlank() && !ShiftDomainUtils.isGenericShiftPlaceholder(it.location)
            }
            if (freshMissingLoc && prevHasRealLocs) {
                val freshSpanStart = workingDay.shifts.minOf { it.startMinutes }
                val freshSpanEnd = workingDay.shifts.maxOf { it.endMinutes }
                val prevSpanStart = prevShifts.minOf { it.startMinutes }
                val prevSpanEnd = prevShifts.maxOf { it.endMinutes }
                if (freshSpanStart == prevSpanStart && freshSpanEnd == prevSpanEnd) {
                    workingDay = workingDay.copy(shifts = prevShifts)
                    dayChanged = true
                }
            }

            if (workingDay.absences.isEmpty() || prevAbsences.isEmpty()) {
                if (dayChanged) anyChanged = true
                mergedDays[date] = workingDay
                continue
            }
            val updatedAbs = workingDay.absences.map { freshAbs ->
                if (ShiftDomainUtils.parseAbsenceTimeRange(freshAbs.title) != null) {
                    freshAbs
                } else {
                    val freshBase = ShiftDomainUtils.stripAnyAbsenceTimePrefix(freshAbs.title).lowercase()
                    val match = prevAbsences.firstOrNull { prevAbs ->
                        ShiftDomainUtils.parseAbsenceTimeRange(prevAbs.title) != null && (
                            ShiftDomainUtils.stripAnyAbsenceTimePrefix(prevAbs.title).lowercase() == freshBase ||
                                (ShiftDomainUtils.isPartialAbsence(freshAbs.title) && ShiftDomainUtils.isPartialAbsence(prevAbs.title))
                            )
                    }
                    if (match != null) {
                        dayChanged = true
                        freshAbs.copy(title = match.title)
                    } else {
                        freshAbs
                    }
                }
            }
            if (dayChanged) {
                anyChanged = true
                mergedDays[date] = workingDay.copy(absences = updatedAbs)
            } else {
                mergedDays[date] = workingDay
            }
        }
        return if (anyChanged) fresh.copy(days = mergedDays) else fresh
    }

    internal fun mergeDayListAbsencesFromWeek(entries: List<DayListEntry>) {
        if (entries.isEmpty() || DemoModeHelper.isDemoEnabled(context)) return
        val relevantEntries = entries.filter { entry ->
            entry.absences.any { ShiftDomainUtils.parseAbsenceTimeRange(it.title) != null } ||
                entry.shifts.any { it.location.isNotBlank() && !ShiftDomainUtils.isGenericShiftPlaceholder(it.location) }
        }
        if (relevantEntries.isEmpty()) return

        val appCtx = context.applicationContext
        val byMonth = relevantEntries.groupBy { YearMonth.from(it.date) }
        scope.launch {
            val updatedMonths = withContext(Dispatchers.IO) {
                val result = LinkedHashMap<YearMonth, MonthDisplayData>()
                for ((targetYm, monthEntries) in byMonth) {
                    val diskExisting = NumeronCacheStore.loadMonthDisplayCache(appCtx, targetYm.year, targetYm.monthValue)
                    val archivedExisting = if (diskExisting == null) {
                        YearlyArchiveStore.loadArchivedMonth(appCtx, targetYm.year, targetYm.monthValue)
                    } else {
                        null
                    }
                    val existing = getMemoryMonth(targetYm)?.first ?: diskExisting ?: archivedExisting ?: continue
                    val saveToArchiveOnly = (diskExisting == null && archivedExisting != null)
                    var monthChanged = false
                    val newDays = LinkedHashMap<LocalDate, CalendarDisplayDay>(existing.days)
                    for (entry in monthEntries) {
                        val day = newDays[entry.date] ?: continue
                        var dayChanged = false
                        var nextShifts = day.shifts
                        var nextAbs = day.absences

                        val hasMissingShiftLoc = day.shifts.isNotEmpty() && day.shifts.any {
                            it.location.isBlank() || ShiftDomainUtils.isGenericShiftPlaceholder(it.location)
                        }
                        val entryHasRealShiftLoc = entry.shifts.isNotEmpty() && entry.shifts.any {
                            it.location.isNotBlank() && !ShiftDomainUtils.isGenericShiftPlaceholder(it.location)
                        }
                        if (hasMissingShiftLoc && entryHasRealShiftLoc) {
                            nextShifts = entry.shifts
                            dayChanged = true
                        }

                        val timedList = entry.absences.filter { ShiftDomainUtils.parseAbsenceTimeRange(it.title) != null }
                        if (timedList.isNotEmpty() && day.absences.isNotEmpty()) {
                            val usedTimedIdx = HashSet<Int>()
                            nextAbs = day.absences.map { oldAbs ->
                                if (ShiftDomainUtils.parseAbsenceTimeRange(oldAbs.title) != null) {
                                    oldAbs
                                } else {
                                    val oldBase = ShiftDomainUtils.stripAnyAbsenceTimePrefix(oldAbs.title).lowercase()
                                    val matchIdx = timedList.indices.firstOrNull { idx ->
                                        idx !in usedTimedIdx && (
                                            ShiftDomainUtils.stripAnyAbsenceTimePrefix(timedList[idx].title).lowercase() == oldBase ||
                                                (ShiftDomainUtils.isPartialAbsence(oldAbs.title) && ShiftDomainUtils.isPartialAbsence(timedList[idx].title))
                                            )
                                    }
                                    if (matchIdx != null) {
                                        usedTimedIdx.add(matchIdx)
                                        dayChanged = true
                                        oldAbs.copy(title = timedList[matchIdx].title)
                                    } else {
                                        oldAbs
                                    }
                                }
                            }
                        }
                        if (dayChanged) {
                            monthChanged = true
                            newDays[entry.date] = day.copy(shifts = nextShifts, absences = nextAbs)
                        }
                    }
                    if (monthChanged) {
                        val updated = existing.copy(days = newDays)
                        if (saveToArchiveOnly) {
                            YearlyArchiveStore.archiveMonth(appCtx, updated, onlyCompletedPast = true)
                        } else {
                            NumeronCacheStore.saveMonthDisplayCache(appCtx, updated)
                        }
                        result[targetYm] = updated
                    }
                }
                if (result.isNotEmpty()) {
                    HolidayMedalHelper.preloadYears(appCtx, result.keys.map { it.year })
                }
                result
            }
            if (updatedMonths.isEmpty()) return@launch
            val nowMs = System.currentTimeMillis()
            var needsRedraw = false
            for ((targetYm, updated) in updatedMonths) {
                val prevTs = getMemoryMonth(targetYm)?.second ?: nowMs
                storeMemoryMonth(targetYm, updated, prevTs)
                if (targetYm == displayedMonth) {
                    currentData = updated
                    needsRedraw = true
                } else if (targetYm == displayedMonth.minusMonths(1) || targetYm == displayedMonth.plusMonths(1)) {
                    val adjMap = LinkedHashMap(adjacentDayMap)
                    adjMap.putAll(updated.days)
                    adjacentDayMap = adjMap
                    needsRedraw = true
                }
            }
            if (needsRedraw) {
                renderCalendarGridIfChanged()
            }
        }
    }

    private fun schedulePartialAbsenceTimeEnrichment(data: MonthDisplayData?) {
        if (data == null || DemoModeHelper.isDemoEnabled(context)) return
        if (UrlNormalizer.getSavedBaseUrl(context).isBlank()) return
        val candidateWeeks = LinkedHashSet<LocalDate>()
        for (day in data.days.values) {
            val needsTime = day.absences.any { a ->
                ShiftDomainUtils.parseAbsenceTimeRange(a.title) == null &&
                    (day.shifts.isNotEmpty() || ShiftDomainUtils.isPartialAbsence(a.title))
            }
            val needsShiftUnit = day.shifts.any {
                it.location.isBlank() || ShiftDomainUtils.isGenericShiftPlaceholder(it.location)
            }
            if (needsTime || needsShiftUnit) {
                candidateWeeks.add(day.date.with(DayOfWeek.MONDAY))
            }
        }
        if (candidateWeeks.isEmpty()) return
        val weeksToFetch = synchronized(enrichedAbsenceWeeksLock) {
            candidateWeeks.filter { enrichedAbsenceWeeks.add(it) }.take(4)
        }
        if (weeksToFetch.isEmpty()) return

        val appCtx = context.applicationContext
        val epoch = SessionCookieStore.sessionEpoch
        absenceEnrichJob?.cancel()
        detailOtherReqJob?.cancel()
        absenceEnrichJob = scope.launch {
            val fetchedEntries = withContext(Dispatchers.IO) {
                if (BackgroundAuthHelper.isCredentialBlocked(appCtx)) return@withContext emptyList<DayListEntry>()
                val acc = ArrayList<DayListEntry>()
                for (weekMon in weeksToFetch) {
                    val list = try {
                        NumeronApiClient.fetchDayListEntries(appCtx, weekMon)
                    } catch (_: Exception) {
                        null
                    }
                    if (list != null) {
                        acc.addAll(list)
                    }
                }
                acc
            }
            if (SessionCookieStore.sessionEpoch != epoch) return@launch
            if (fetchedEntries.isNotEmpty()) {
                mergeDayListAbsencesFromWeek(fetchedEntries)
            }
        }
    }

    internal fun loadMonth(forceNetwork: Boolean, fromSwipe: Boolean = false) {
        val ym = displayedMonth
        updateLocalizedLabels()
        loadJob?.cancel()

        val epoch = SessionCookieStore.sessionEpoch
        if (epoch != lastSessionEpoch) {
            lastSessionEpoch = epoch
            clearMemoryMonths()
            synchronized(enrichedAbsenceWeeksLock) { enrichedAbsenceWeeks.clear() }
            adjacentDayMap = emptyMap()
            adjacentLoadedMonths = emptySet()
            currentMonthLoaded = false
            lastRenderedRenderKey = null
            lastRenderedData = null
        }

        if (DemoModeHelper.isDemoEnabled(context)) {
            val appCtx = context.applicationContext
            AppCoroutines.launchIo { DayNotesManager.preload(appCtx) }
            swipeRefresh.isRefreshing = false
            topLoadingBar.visibility = View.INVISIBLE
            lastStatusText = "Demo"
            val demoShifts = DemoModeHelper.generateDemoWorkShifts(context)
            currentData = NumeronCacheStore.buildMonthDisplayFromCachedShifts(demoShifts, ym.year, ym.monthValue)
                ?: MonthDisplayData(ym.year, ym.monthValue, emptyMap())
            val adjMap = LinkedHashMap<LocalDate, CalendarDisplayDay>()
            val prevYm = ym.minusMonths(1)
            val nextYm = ym.plusMonths(1)
            NumeronCacheStore.buildMonthDisplayFromCachedShifts(demoShifts, prevYm.year, prevYm.monthValue)?.days?.let { adjMap.putAll(it) }
            NumeronCacheStore.buildMonthDisplayFromCachedShifts(demoShifts, nextYm.year, nextYm.monthValue)?.days?.let { adjMap.putAll(it) }
            HolidayMedalHelper.preloadYears(context, listOf(ym.year, prevYm.year, nextYm.year))
            adjacentDayMap = adjMap
            adjacentLoadedMonths = setOf(prevYm.toString(), nextYm.toString())
            currentMonthLoaded = true
            val demoPre = precomputeMonthPeriodBalancesSync(ym, currentData, adjMap, true, adjacentLoadedMonths)
            precomputedBalancesKey = demoPre.first
            precomputedPeriodBalances = demoPre.second
            renderCalendarGridIfChanged()
            return
        }

        val baseUrl = UrlNormalizer.getSavedBaseUrl(context)
        if (baseUrl.isBlank()) {
            swipeRefresh.isRefreshing = false
            topLoadingBar.visibility = View.INVISIBLE
            lastStatusText = DemoModeHelper.str(context, R.string.ui_100fa311)
            currentData = MonthDisplayData(ym.year, ym.monthValue, emptyMap())
            adjacentDayMap = emptyMap()
            adjacentLoadedMonths = emptySet()
            currentMonthLoaded = false
            renderCalendarGridIfChanged()
            return
        }

        val memEntry = getMemoryMonth(ym)
        if (memEntry != null) {
            currentData = memEntry.first
            currentMonthLoaded = true
            if (!forceNetwork && (System.currentTimeMillis() - memEntry.second) < 120_000L) {
                swipeRefresh.isRefreshing = false
                topLoadingBar.visibility = View.INVISIBLE
                lastStatusText = UiStyleHelper.formatUpdatedLabel(context, memEntry.second, isCache = false)
                loadJob = scope.launch {
                    val prep = withContext(Dispatchers.IO) {
                        PeriodBalanceManager.preload(context)
                        DayNotesManager.preload(context)
                        val adj = loadAdjacentMonthsCacheSync(ym)
                        val bals = precomputeMonthPeriodBalancesSync(ym, memEntry.first, adj.first, true, adj.second)
                        adj to bals
                    }
                    if (ym == displayedMonth) {
                        adjacentDayMap = prep.first.first
                        adjacentLoadedMonths = prep.first.second
                        precomputedBalancesKey = prep.second.first
                        precomputedPeriodBalances = prep.second.second
                        renderCalendarGridIfChanged()
                        scheduleNextMonthPrefetch(ym)
                        schedulePartialAbsenceTimeEnrichment(memEntry.first)
                    }
                }
                return
            }
            renderCalendarGridIfChanged()
        }

        loadJob = scope.launch {
            val isArchivedPastMonth = ym.isBefore(YearMonth.now().minusMonths(24))
            var cachedMonth: MonthDisplayData? = memEntry?.first
            var cachedAtMs: Long = memEntry?.second ?: 0L
            var hasAnyCache = (cachedMonth != null)

            val diskLoad = withContext(Dispatchers.IO) {
                PeriodBalanceManager.preload(context)
                DayNotesManager.preload(context)
                val adjPair = loadAdjacentMonthsCacheSync(ym)
                if (cachedMonth == null) {
                    val mCache = NumeronCacheStore.loadMonthDisplayCache(context, ym.year, ym.monthValue)
                    val mSaved = NumeronCacheStore.getMonthCacheSavedAtMs(context, ym.year, ym.monthValue)
                    val archivedMonth = if (mCache == null) {
                        YearlyArchiveStore.loadArchivedMonth(context, ym.year, ym.monthValue)
                    } else {
                        null
                    }
                    val fallback = archivedMonth ?: if (mCache == null) {
                        CalendarSyncHelper.loadCachedShifts(context)?.let {
                            NumeronCacheStore.buildMonthDisplayFromCachedShifts(it, ym.year, ym.monthValue)
                        }
                    } else {
                        null
                    }
                    val resolvedMonth = mCache ?: fallback
                    val curLoadedFlag = (mCache != null) || (archivedMonth != null)
                    val fromArchive = (mCache == null && archivedMonth != null)
                    val bals = precomputeMonthPeriodBalancesSync(ym, resolvedMonth, adjPair.first, curLoadedFlag, adjPair.second)
                    arrayOf<Any?>(resolvedMonth, mSaved, adjPair, curLoadedFlag, bals, fromArchive)
                } else {
                    val bals = precomputeMonthPeriodBalancesSync(ym, cachedMonth, adjPair.first, true, adjPair.second)
                    arrayOf<Any?>(cachedMonth, cachedAtMs, adjPair, true, bals, false)
                }
            }
            if (ym != displayedMonth) return@launch

            @Suppress("UNCHECKED_CAST")
            val adjPair = diskLoad[2] as Pair<Map<LocalDate, CalendarDisplayDay>, Set<String>>
            adjacentDayMap = adjPair.first
            adjacentLoadedMonths = adjPair.second
            currentMonthLoaded = (diskLoad[3] as? Boolean) == true
            @Suppress("UNCHECKED_CAST")
            val preBals = diskLoad[4] as Pair<String, Map<LocalDate, PeriodBalanceResult?>>
            precomputedBalancesKey = preBals.first
            precomputedPeriodBalances = preBals.second
            val loadedFromArchive = (diskLoad[5] as? Boolean) == true
            if (cachedMonth == null) {
                cachedMonth = diskLoad[0] as? MonthDisplayData
                cachedAtMs = (diskLoad[1] as? Long) ?: 0L
                hasAnyCache = (cachedMonth != null)
                currentData = cachedMonth ?: MonthDisplayData(ym.year, ym.monthValue, emptyMap())
            }
            renderCalendarGridIfChanged()

            // Yli 24 kk vanhat arkistokuukaudet näytetään suoraan arkistosta ilman turhaa verkkopyyntöä
            if (!forceNetwork && isArchivedPastMonth && loadedFromArchive) {
                cachedMonth?.let { storeMemoryMonth(ym, it, System.currentTimeMillis()) }
                swipeRefresh.isRefreshing = false
                topLoadingBar.visibility = View.INVISIBLE
                lastStatusText = DemoModeHelper.str(context, R.string.shifts_status_archived)
                return@launch
            }

            if (!fromSwipe) {
                topLoadingBar.visibility = View.VISIBLE
            }
            lastStatusText = if (!forceNetwork && hasAnyCache) {
                DemoModeHelper.str(context, R.string.ui_b5ccad75)
            } else {
                DemoModeHelper.str(context, R.string.ui_5899a79a)
            }

            val html = NumeronApiClient.fetchMonthCalendarHtml(context, ym.year, ym.monthValue)
            if (ym != displayedMonth) return@launch

            swipeRefresh.isRefreshing = false
            topLoadingBar.visibility = View.INVISIBLE
            if (html != null) {
                val doc = withContext(Dispatchers.Default) { Jsoup.parse(html) }
                val parsedRaw = withContext(Dispatchers.Default) {
                    NumeronParser.parseMonthForDisplayDoc(doc)
                }
                val parsed = parsedRaw?.let { preserveKnownTimedAbsences(it, cachedMonth) }
                if (parsed != null) {
                    val fetchedAt = System.currentTimeMillis()
                    val netBals = withContext(Dispatchers.IO) {
                        if (isArchivedPastMonth) {
                            YearlyArchiveStore.archiveMonth(context, parsed, onlyCompletedPast = true)
                        } else {
                            NumeronCacheStore.saveMonthDisplayCache(context, parsed)
                            PeriodBalanceManager.recordMonthSnapshot(context, parsed)
                        }
                        HolidayMedalHelper.preloadYears(context, listOf(ym.year, ym.minusMonths(1).year, ym.plusMonths(1).year))
                        precomputeMonthPeriodBalancesSync(ym, parsed, adjacentDayMap, true, adjacentLoadedMonths)
                    }
                    storeMemoryMonth(ym, parsed, fetchedAt)
                    currentData = parsed
                    currentMonthLoaded = true
                    precomputedBalancesKey = netBals.first
                    precomputedPeriodBalances = netBals.second
                    lastStatusText = UiStyleHelper.formatUpdatedLabel(context, fetchedAt, isCache = false)
                    renderCalendarGridIfChanged()
                    if (isArchivedPastMonth) {
                        return@launch
                    }
                    scheduleNextMonthPrefetch(ym)
                    schedulePartialAbsenceTimeEnrichment(parsed)

                    val syncEnabled = context.numeronPrefs()
                        .getBoolean(PrefKeys.SYNC_CALENDAR_ENABLED, false)
                    val baseUrlForSync = UrlNormalizer.getSavedBaseUrl(context)
                    val circleDatesForComments = parsed.days.values
                        .filter { it.hasCommentCircle }
                        .mapTo(mutableSetOf()) { it.date }
                    if (!DemoModeHelper.isDemoEnabled(context) &&
                        !syncEnabled &&
                        baseUrlForSync.isNotBlank() &&
                        circleDatesForComments.isNotEmpty() &&
                        !BackgroundAuthHelper.isCredentialBlocked(context)
                    ) {
                        val appCtxComments = context.applicationContext
                        val parsedDocForComments = doc
                        AppCoroutines.launchIo {
                            try {
                                val workShiftsForComments = NumeronParser.parseCalendarDoc(parsedDocForComments).orEmpty()
                                if (workShiftsForComments.isNotEmpty()) {
                                    NumeronParser.enrichShiftsWithListCommentsFromCircleDates(
                                        context = appCtxComments,
                                        baseUrl = baseUrlForSync,
                                        circleDates = circleDatesForComments,
                                        shifts = workShiftsForComments
                                    )
                                }
                            } catch (_: Exception) {
                            }
                        }
                    }
                    if (!DemoModeHelper.isDemoEnabled(context) &&
                        syncEnabled &&
                        baseUrlForSync.isNotBlank() &&
                        isSyncingCalendarFromShifts.compareAndSet(false, true)
                    ) {
                        val appCtx = context.applicationContext
                        AppCoroutines.launchIo {
                            try {
                                val parsedWorkShifts = NumeronParser.parseCalendarDoc(doc)
                                if (parsedWorkShifts != null) {
                                    val circleDates = mutableSetOf<LocalDate>().apply {
                                        parsed.days.values.forEach { day ->
                                            if (day.hasCommentCircle) add(day.date)
                                        }
                                    }
                                    val combinedWorkShifts = ArrayList<WorkShift>(parsedWorkShifts)
                                    val monthYearMonth = YearMonth.of(ym.year, ym.monthValue)
                                    val fetchedMonthSet = LinkedHashSet<YearMonth>().apply { add(monthYearMonth) }
                                    val anchorMonday = ShiftDomainUtils.resolvePeriodAnchorMonday(appCtx)
                                    val boundaryExtras = ShiftSyncCoordinator.resolveBoundaryExtraMonths(
                                        shifts = combinedWorkShifts,
                                        fetchedMonths = fetchedMonthSet,
                                        anchorMonday = anchorMonday
                                    )
                                    var fetchedExtraMonth = false
                                    for (extraYm in boundaryExtras) {
                                        val extraHtml = NumeronApiClient.fetchMonthCalendarHtml(appCtx, extraYm.year, extraYm.monthValue)
                                            ?: continue
                                        val extraDoc = Jsoup.parse(extraHtml)
                                        val extraDisplay = NumeronParser.parseMonthForDisplayDoc(extraDoc)
                                        val extraWork = NumeronParser.parseCalendarDoc(extraDoc) ?: continue
                                        if (extraDisplay != null) {
                                            NumeronCacheStore.saveMonthDisplayCache(appCtx, extraDisplay)
                                            PeriodBalanceManager.recordMonthSnapshot(appCtx, extraDisplay)
                                            extraDisplay.days.values.forEach { day ->
                                                if (day.hasCommentCircle) circleDates.add(day.date)
                                            }
                                        } else {
                                            circleDates.addAll(NumeronParser.extractCircleDatesFromDoc(extraDoc))
                                        }
                                        combinedWorkShifts.addAll(extraWork)
                                        fetchedMonthSet.add(extraYm)
                                        fetchedExtraMonth = true
                                    }
                                    val enriched = NumeronParser.mergeConsecutiveLeaves(
                                        NumeronParser.enrichShiftsWithListCommentsFromCircleDates(
                                            context = appCtx,
                                            baseUrl = baseUrlForSync,
                                            circleDates = circleDates,
                                            shifts = combinedWorkShifts
                                        )
                                    )
                                    val allShifts = CalendarSyncHelper.mergeAndSaveCachedShifts(appCtx, fetchedMonthSet, enriched)
                                    val calId = CalendarSyncHelper.getTargetCalendarId(appCtx)
                                    val partition = if (calId != null) {
                                        CalendarSyncHelper.syncShiftsToCalendarDetailed(appCtx, calId, allShifts, syncedMonths = fetchedMonthSet)
                                    } else {
                                        CalendarSyncHelper.SyncChangePartition(emptyList(), emptyList())
                                    }
                                    val refreshedAdj = if (fetchedExtraMonth) loadAdjacentMonthsCacheSync(ym) else null
                                    ShiftReminderScheduler.scheduleShiftReminders(appCtx, calId)
                                    val reviewable = partition.reviewableChanges
                                    val autoAccepted = partition.autoAcceptedNewSchedule
                                    if (reviewable.isNotEmpty() || autoAccepted.isNotEmpty() || refreshedAdj != null) {
                                        withContext(Dispatchers.Main) {
                                            val hostAct = context as? Activity
                                            if (!isAttachedToWindow || (hostAct != null && (hostAct.isFinishing || hostAct.isDestroyed))) {
                                                return@withContext
                                            }
                                            if (refreshedAdj != null && displayedMonth == ym) {
                                                adjacentDayMap = refreshedAdj.first
                                                adjacentLoadedMonths = refreshedAdj.second
                                            }
                                            renderCalendarGridIfChanged(forceRender = true)
                                            if (reviewable.isNotEmpty()) {
                                                val fp = reviewable.joinToString("|") {
                                                    "${it.type.name}:${it.title}:${it.startMs}:${it.endMs}"
                                                }
                                                if (fp != lastShownChangesFingerprint) {
                                                    lastShownChangesFingerprint = fp
                                                    val sum = CalendarChangeTracker.formatSummary(context, reviewable)
                                                    Toast.makeText(
                                                        context,
                                                        DemoModeHelper.str(context, R.string.sync_cal_updated_summary, sum),
                                                        Toast.LENGTH_SHORT
                                                    ).show()
                                                    CalendarChangeTracker.showManageChangesDialog(context) {
                                                        renderCalendarGridIfChanged(forceRender = true)
                                                    }
                                                }
                                            } else if (autoAccepted.isNotEmpty()) {
                                                val fp = "AUTO:" + autoAccepted.joinToString("|") {
                                                    "${it.title}:${it.startMs}:${it.endMs}"
                                                }
                                                if (fp != lastShownChangesFingerprint) {
                                                    lastShownChangesFingerprint = fp
                                                    Toast.makeText(
                                                        context,
                                                        DemoModeHelper.str(context, R.string.sync_new_schedule_toast, autoAccepted.size),
                                                        Toast.LENGTH_SHORT
                                                    ).show()
                                                }
                                            }
                                        }
                                    }
                                }
                            } catch (_: Exception) {
                            } finally {
                                isSyncingCalendarFromShifts.set(false)
                            }
                        }
                    }
                    return@launch
                }
            }

            lastStatusText = if (hasAnyCache) {
                UiStyleHelper.formatUpdatedLabel(context, cachedAtMs, isCache = true)
                    .ifEmpty { DemoModeHelper.str(context, R.string.ui_528cc520) }
            } else {
                DemoModeHelper.str(context, R.string.ui_317a4389)
            }
        }
    }

    internal data class PeriodNumbering(
        val number: Int,
        val year: Int
    )

    private fun majorityYearOfPeriod(periodStart: LocalDate): Int {
        var countStartYear = 0
        val startYear = periodStart.year
        for (offset in 0 until PERIOD_DAYS.toInt()) {
            if (periodStart.plusDays(offset.toLong()).year == startYear) {
                countStartYear++
            }
        }
        return if (countStartYear * 2 >= PERIOD_DAYS.toInt()) startYear else startYear + 1
    }

    internal fun resolvePeriodNumbering(periodStart: LocalDate, anchorMonday: LocalDate): PeriodNumbering {
        val k = Math.floorDiv(ChronoUnit.DAYS.between(anchorMonday, periodStart), PERIOD_DAYS)
        val targetYear = majorityYearOfPeriod(periodStart)
        var firstKInYear = k
        while (majorityYearOfPeriod(anchorMonday.plusDays((firstKInYear - 1L) * PERIOD_DAYS)) == targetYear) {
            firstKInYear--
        }
        val num = ((k - firstKInYear) + 1L).coerceAtLeast(1L).toInt()
        return PeriodNumbering(
            number = num,
            year = targetYear
        )
    }

    internal fun resolvePeriodRange(date: LocalDate, anchorMonday: LocalDate): PeriodRange {
        val r = ShiftDomainUtils.resolvePeriodRange(date, anchorMonday)
        return PeriodRange(r.index, r.start, r.end)
    }

    internal fun classifyShift(shift: CalendarDisplayShift): ShiftDomainUtils.ShiftCategory =
        ShiftDomainUtils.classifyShift(shift)

    internal fun formatShiftBreakdown(morning: Int, evening: Int, night: Int): String {
        val parts = mutableListOf<String>()
        if (morning > 0) parts.add(DemoModeHelper.str(context, R.string.breakdown_morn, morning))
        if (evening > 0) parts.add(DemoModeHelper.str(context, R.string.breakdown_eve, evening))
        if (night > 0) parts.add(DemoModeHelper.str(context, R.string.breakdown_night, night))
        return parts.joinToString(" / ")
    }

    internal fun createDialogCloseButton(onClick: () -> Unit): Button =
        UiStyleHelper.createSheetCloseButton(context, dialog = null, onClick = onClick)

    internal fun computePeriodStats(
        periodStart: LocalDate,
        periodEnd: LocalDate,
        combinedMap: Map<LocalDate, CalendarDisplayDay>
    ): PeriodStats {
        var count = 0
        var mins = 0
        var morning = 0
        var evening = 0
        var night = 0
        var d = periodStart
        while (!d.isAfter(periodEnd)) {
            val day = combinedMap[d]
            if (day != null) {
                for (bundled in ShiftDomainUtils.bundleConsecutiveDisplayShifts(day.shifts)) {
                    count++
                    for (part in bundled.parts) {
                        mins += ShiftDomainUtils.shiftDurationMinutes(d, part)
                    }
                    when (classifyShift(bundled.primary)) {
                        ShiftDomainUtils.ShiftCategory.NIGHT -> night++
                        ShiftDomainUtils.ShiftCategory.EVENING -> evening++
                        ShiftDomainUtils.ShiftCategory.MORNING -> morning++
                    }
                }
            }
            d = d.plusDays(1)
        }
        return PeriodStats(count, mins, morning, evening, night)
    }

    internal fun computeShortRestMinutes(
        date: LocalDate,
        combinedMap: Map<LocalDate, CalendarDisplayDay>
    ): Long? {
        val todayShifts = combinedMap[date]?.shifts.orEmpty()
        if (todayShifts.isEmpty()) return null

        val zone = ZoneId.systemDefault()
        val firstToday = todayShifts.minByOrNull { it.startMinutes } ?: return null
        val firstStartZdt = ShiftDomainUtils.resolveShiftZonedBounds(
            date,
            firstToday.startMinutes,
            firstToday.endMinutes,
            zone
        ).first

        var latestPrevEnd: ZonedDateTime? = null
        val prevDate = date.minusDays(1)
        combinedMap[prevDate]?.shifts?.forEach { prevShift ->
            val prevEndZdt = ShiftDomainUtils.resolveShiftZonedBounds(
                prevDate,
                prevShift.startMinutes,
                prevShift.endMinutes,
                zone
            ).second
            if (!prevEndZdt.isAfter(firstStartZdt) && (latestPrevEnd == null || prevEndZdt.isAfter(latestPrevEnd))) {
                latestPrevEnd = prevEndZdt
            }
        }

        val prevEnd = latestPrevEnd ?: return null
        val restMins = Duration.between(prevEnd, firstStartZdt).toMinutes()
        return if (restMins in 0L..659L) restMins else null
    }

    internal fun openShareMenu() {
        val ym = displayedMonth
        val monthName = getMonthsFull(context)[ym.monthValue - 1]
        val monthTitle = "$monthName ${ym.year}"
        val anchorMonday = ShiftDomainUtils.resolvePeriodAnchorMonday(context)
        val refDate = if (YearMonth.now() == ym) LocalDate.now() else ym.atDay(1)
        val period = resolvePeriodRange(refDate, anchorMonday)

        ScheduleShareHelper.showShareDialog(
            context = context,
            ym = ym,
            monthTitle = monthTitle,
            allDayMap = buildCombinedDayMap(),
            periodStart = period.start,
            periodEnd = period.end
        )
    }

    internal fun updateListToggleButtonStyle() {
        val chipBg = UiStyleHelper.headerCellHex(context)
        val secondary = UiStyleHelper.textSecondaryHex(context)
        if (isTwoPaneLandscape && isCenterWeekListActive) {
            btnList.setImageDrawable(
                UiStyleHelper.tintedIconDrawable(context, R.drawable.ic_nav_shifts, UiStyleHelper.onAccentTextHex())
            )
            btnList.background = UiStyleHelper.primaryButtonBg(context, 99f)
            btnList.contentDescription = DemoModeHelper.str(context, R.string.nav_shifts)
        } else {
            btnList.setImageDrawable(UiStyleHelper.tintedIconDrawable(context, R.drawable.ic_list, secondary))
            btnList.background = UiStyleHelper.rippleHairlineBg(context, chipBg, 99f, strokeHex = null)
            btnList.contentDescription = DemoModeHelper.str(context, R.string.cd_week_list)
        }
    }

    internal fun handleBackPress(): Boolean {
        if (isTwoPaneLandscape && isCenterWeekListActive) {
            exitLandscapeWeekListMode()
            return true
        }
        return false
    }

    internal fun toggleLandscapeWeekListMode(anchorDate: LocalDate) {
        if (!isTwoPaneLandscape) {
            showSurroundingDaysListSheet(anchorDate)
            return
        }
        if (isCenterWeekListActive) {
            exitLandscapeWeekListMode()
        } else {
            enterLandscapeWeekListMode(anchorDate)
        }
    }

    internal fun mountLandscapeWeekList(
        targetHost: FrameLayout,
        anchorDate: LocalDate,
        scrollToDate: LocalDate?
    ) {
        embeddedWeekListHandle?.cancel?.invoke()
        embeddedWeekListHandle = null
        centerWeekListContainer?.removeAllViews()
        detailPaneWeekHost?.removeAllViews()

        val handle = buildWeekListCore(
            initialDate = anchorDate,
            isEmbedded = true,
            isActive = { isAttachedToWindow && targetHost.visibility == View.VISIBLE },
            onDismissForAction = null,
            onBeforeReturnAction = null,
            onWeekChanged = { newAnchor ->
                activeWeekAnchorDate = newAnchor
                if (isTwoPaneLandscape && isCenterWeekListActive) {
                    val period = resolvePeriodRange(newAnchor, ShiftDomainUtils.resolvePeriodAnchorMonday(context))
                    val targetYm = YearMonth.from(newAnchor)
                    val monthChanged = targetYm != displayedMonth
                    val periodChanged = selectedPeriodStart != period.start
                    selectedPeriodStart = period.start
                    if (monthChanged) {
                        displayedMonth = targetYm
                        syncFocusHighlightForDisplayedMonth()
                        loadMonth(forceNetwork = false, fromSwipe = false)
                    } else if (periodChanged) {
                        post {
                            if (isAttachedToWindow) renderCalendarGridIfChanged(forceRender = true)
                        }
                    }
                }
            }
        )
        embeddedWeekListHandle = handle
        embeddedWeekListThemeKey = UiStyleHelper.themeCacheKey(context)
        activeWeekAnchorDate = anchorDate
        targetHost.addView(
            handle.rootView,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        )
        handle.loadWeek(anchorDate, scrollToDate)
    }

    internal fun showWeekInLandscapePane(targetDate: LocalDate, scrollToDate: LocalDate? = targetDate) {
        if (!isTwoPaneLandscape) {
            showSurroundingDaysListSheet(targetDate)
            return
        }
        activeWeekAnchorDate = targetDate
        val targetHost = if (isCenterWeekListActive) centerWeekListContainer else detailPaneWeekHost
        val existing = embeddedWeekListHandle
        if (targetHost != null && existing != null && existing.rootView.parent === targetHost) {
            existing.loadWeek(targetDate, scrollToDate)
        } else if (targetHost != null) {
            mountLandscapeWeekList(targetHost, targetDate, scrollToDate)
        }
    }

    internal fun ensureLandscapeSideWeekList(ym: YearMonth) {
        if (!isTwoPaneLandscape || isCenterWeekListActive) return
        val host = detailPaneWeekHost ?: return
        val existing = embeddedWeekListHandle
        if (existing != null && existing.rootView.parent === host && lastSideWeekListMonth == ym) {
            return
        }
        lastSideWeekListMonth = ym
        val cur = activeWeekAnchorDate
        val gridStart = ym.atDay(1).with(DayOfWeek.MONDAY)
        val gridEnd = ym.atEndOfMonth().with(DayOfWeek.SUNDAY)
        val fallback = if (YearMonth.now() == ym) LocalDate.now() else ym.atDay(1)
        val desired = if (cur != null && !cur.isBefore(gridStart) && !cur.isAfter(gridEnd)) cur else fallback
        if (existing != null && existing.rootView.parent === host) {
            existing.loadWeek(desired, desired)
        } else {
            mountLandscapeWeekList(host, desired, scrollToDate = desired)
        }
    }

    internal fun enterLandscapeWeekListMode(anchorDate: LocalDate) {
        val centerHost = centerWeekListContainer ?: return
        isCenterWeekListActive = true
        activeWeekAnchorDate = anchorDate
        swipeRefresh.visibility = View.GONE
        centerHost.visibility = View.VISIBLE
        detailPaneWeekHost?.visibility = View.GONE
        detailPaneScroll?.visibility = View.VISIBLE
        val period = resolvePeriodRange(anchorDate, ShiftDomainUtils.resolvePeriodAnchorMonday(context))
        selectedPeriodStart = period.start
        updateListToggleButtonStyle()
        mountLandscapeWeekList(centerHost, anchorDate, scrollToDate = anchorDate)
        renderCalendarGridIfChanged(forceRender = true)
    }

    internal fun exitLandscapeWeekListMode() {
        val sideHost = detailPaneWeekHost ?: return
        val anchor = activeWeekAnchorDate
            ?: if (YearMonth.now() == displayedMonth) LocalDate.now() else displayedMonth.atDay(1)
        isCenterWeekListActive = false
        detailOtherReqJob?.cancel()
        detailOtherReqJob = null
        centerWeekListContainer?.visibility = View.GONE
        swipeRefresh.visibility = View.VISIBLE
        detailPaneScroll?.visibility = View.GONE
        sideHost.visibility = View.VISIBLE
        updateListToggleButtonStyle()
        lastSideWeekListMonth = displayedMonth
        mountLandscapeWeekList(sideHost, anchor, scrollToDate = anchor)
        renderCalendarGridIfChanged(forceRender = true)
    }

    private fun renderCalendarGrid() = renderCalendarGridInternal()

    internal fun showAllowanceBottomSheet(
        periodTitle: String,
        summary: ShiftAllowanceSummary?,
        onDismissReturn: (() -> Unit)? = null
    ) {
        val monthStart = displayedMonth.atDay(1)
        val monthEnd = displayedMonth.atEndOfMonth()
        val combinedMap = buildCombinedDayMap()
        val loadedMonths = LinkedHashSet<String>().apply {
            if (currentMonthLoaded) add(displayedMonth.toString())
            addAll(adjacentLoadedMonths)
        }
        ShiftSummaryCardsHelper.showAllowanceBottomSheet(
            context = context,
            periodTitle = periodTitle,
            summary = summary,
            rangeStart = monthStart,
            rangeEnd = monthEnd,
            combinedMap = combinedMap,
            onRequestClick = { reqStart, _ ->
                openTargetFromRequest(reqStart) {
                    val retYm = displayedMonth
                    val retName = getMonthsFull(context)[retYm.monthValue - 1]
                    showAllowanceBottomSheet("$retName ${retYm.year}", lastMonthAllowance, onDismissReturn)
                }
            },
            onDismissReturn = onDismissReturn,
            onSalaryUpdated = {
                renderCalendarGridIfChanged(forceRender = true)
            },
            initialLoadedMonths = loadedMonths
        )
    }

    internal fun isOtherLocationShift(shift: CalendarDisplayShift, homeUnitRaw: String): Boolean {
        if (shift.location.isBlank()) return false
        return ShiftDomainUtils.isOtherLocation(
            homeUnitRaw,
            ShiftDomainUtils.getUnitMergeMap(context),
            shift.location,
            shift.rawTitle
        )
    }

    internal fun pickShiftRgb(
        shift: CalendarDisplayShift,
        morningRgb: Int,
        eveningRgb: Int,
        nightRgb: Int
    ): Int = when (classifyShift(shift)) {
        ShiftDomainUtils.ShiftCategory.NIGHT -> nightRgb
        ShiftDomainUtils.ShiftCategory.EVENING -> eveningRgb
        ShiftDomainUtils.ShiftCategory.MORNING -> morningRgb
    }

    internal fun openTargetFromRequest(
        reqStart: LocalDate,
        onReturnToParent: () -> Unit
    ) {
        val targetYm = YearMonth.from(reqStart)
        if (targetYm != displayedMonth) {
            displayedMonth = targetYm
            loadMonth(forceNetwork = false, fromSwipe = false)
        }
        showSurroundingDaysListSheet(reqStart, onDismissReturn = onReturnToParent)
    }
    override fun onDetachedFromWindow() {
        loadJob?.cancel()
        prefetchJob?.cancel()
        absenceEnrichJob?.cancel()
        detailOtherReqJob?.cancel()
        detailOtherReqJob = null
        embeddedWeekListHandle?.cancel?.invoke()
        embeddedWeekListHandle = null
        lastSideWeekListMonth = null
        gridContainer.animate().cancel()
        super.onDetachedFromWindow()
    }

}
