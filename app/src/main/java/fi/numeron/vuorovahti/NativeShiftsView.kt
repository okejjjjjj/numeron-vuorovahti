package fi.numeron.vuorovahti

import android.annotation.SuppressLint
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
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
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.DayOfWeek
import java.time.Duration
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.time.temporal.WeekFields
import java.time.ZoneOffset
import java.time.Instant
import org.jsoup.Jsoup
import kotlin.math.abs
import android.app.Activity
import android.graphics.drawable.Drawable
import android.graphics.drawable.LayerDrawable
import android.graphics.Paint
import java.time.ZonedDateTime

class NativeShiftsView(
    context: Context,
    internal val scope: CoroutineScope,
    internal val onOpenRequestSheet: (preselectedDate: LocalDate, preselectedTypeId: Int?, title: String) -> Unit
) : LinearLayout(context) {

    internal enum class ShiftKind { MORNING, EVENING, NIGHT }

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

    private data class WeekAbsenceSpan(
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
        internal val FMT_SHORT_DATE: DateTimeFormatter = DateTimeFormatter.ofPattern("d.M.")
        internal val FMT_DATE_SINGLE: DateTimeFormatter = DateTimeFormatter.ofPattern("d.M.yyyy")
        internal val FMT_DATE_PADDED: DateTimeFormatter = DateTimeFormatter.ofPattern("dd.MM.yyyy")
        internal val FMT_TIME: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm")

        private val FI_MONTHS = arrayOf(
            "Tammikuu", "Helmikuu", "Maaliskuu", "Huhtikuu", "Toukokuu", "Kesäkuu",
            "Heinäkuu", "Elokuu", "Syyskuu", "Lokakuu", "Marraskuu", "Joulukuu"
        )
        private val EN_MONTHS = arrayOf(
            "January", "February", "March", "April", "May", "June",
            "July", "August", "September", "October", "November", "December"
        )
        internal val FI_SHORT_MONTHS = arrayOf(
            "Tammi", "Helmi", "Maalis", "Huhti", "Touko", "Kesä",
            "Heinä", "Elo", "Syys", "Loka", "Marras", "Joulu"
        )
        internal val EN_SHORT_MONTHS = arrayOf(
            "Jan", "Feb", "Mar", "Apr", "May", "Jun",
            "Jul", "Aug", "Sep", "Oct", "Nov", "Dec"
        )
        internal val FI_WEEKDAYS get() = ShiftDomainUtils.FI_WEEKDAYS
        internal val EN_WEEKDAYS get() = ShiftDomainUtils.EN_WEEKDAYS
        internal val LEADING_NUMS_REGEX = Regex("^\\d+\\s*")
        private val MULTI_SPACE_REGEX = Regex("\\s+")
        private val ABSENCE_TIME_PREFIX_REGEX = Regex("^\\d{1,2}:\\d{2}\\s*[–-]\\s*\\d{1,2}:\\d{2}\\s+")
    }

    internal var displayedMonth: YearMonth = YearMonth.now()
    private var currentData: MonthDisplayData? = null
    private var adjacentDayMap: Map<LocalDate, CalendarDisplayDay> = emptyMap()
    private var adjacentLoadedMonths: Set<String> = emptySet()
    private var currentMonthLoaded: Boolean = false
    private var loadJob: Job? = null
    private var prefetchJob: Job? = null
    private var lastSessionEpoch: Long = -1L
    private var lastRenderedRenderKey: String? = null
    private var lastRenderedData: MonthDisplayData? = null
    private var lastRenderedAdjacentMap: Map<LocalDate, CalendarDisplayDay>? = null
    private val memoryMonthsLock = Any()
    private val memoryMonths = LinkedHashMap<YearMonth, Pair<MonthDisplayData, Long>>()

    private var swipeDownX: Float = 0f
    private var swipeDownY: Float = 0f
    private var lastMonthAllowance: ShiftAllowanceSummary? = null
    @Volatile
    private var isSyncingCalendarFromShifts: Boolean = false
    private var calendarSyncJob: Job? = null
    private var lastShownChangesFingerprint: String = ""

    private val topLoadingBar: ProgressBar
    private val swipeRefresh: SwipeRefreshLayout
    private val txtMonthTitle: TextView
    private val btnList: ImageButton
    private val btnSearch: ImageButton
    private val btnMore: ImageButton
    internal var lastStatusText: String = ""
    private val gridContainer: LinearLayout
    private val monthSummaryCard: LinearLayout
    private val txtSummaryMain: TextView
    private val txtSummarySub: TextView
    private val txtSummaryHint: TextView
    private val sumArrow: ImageView

    init {
        orientation = VERTICAL

        topLoadingBar = UiStyleHelper.createTopLoadingBar(context)
        addView(topLoadingBar, LayoutParams(LayoutParams.MATCH_PARENT, dp(2)))

        // Yhden rivin selkeä otsikkopalkki (kuukausi vasemmalla, 3 toimintokuvaketta oikealla)
        val headerRow = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), dp(8), dp(10), dp(6))
        }

        txtMonthTitle = TextView(context).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 20f)
            setTypeface(null, Typeface.BOLD)
            gravity = Gravity.START or Gravity.CENTER_VERTICAL
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            setPadding(dp(4), dp(6), dp(8), dp(6))
            compoundDrawablePadding = dp(5)
            setOnClickListener {
                UiStyleHelper.performTickHaptic(it)
                showMonthJumpDialog()
            }
        }
        val titleWrap = FrameLayout(context).apply {
            addView(
                txtMonthTitle,
                FrameLayout.LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT, Gravity.START or Gravity.CENTER_VERTICAL)
            )
        }
        headerRow.addView(
            titleWrap,
            LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = dp(8)
            }
        )

        btnList = ImageButton(context).apply {
            scaleType = ImageView.ScaleType.CENTER
            setPadding(0, 0, 0, 0)
            contentDescription = "Viikkoluettelo"
            setOnClickListener {
                UiStyleHelper.performTickHaptic(it)
                val anchor = if (YearMonth.now() == displayedMonth) LocalDate.now() else displayedMonth.atDay(1)
                showSurroundingDaysListSheet(anchor)
            }
        }
        headerRow.addView(btnList, LayoutParams(dp(38), dp(38)))

        btnSearch = ImageButton(context).apply {
            scaleType = ImageView.ScaleType.CENTER
            setPadding(0, 0, 0, 0)
            contentDescription = "Etsi vuoroja ja vapaita"
            setOnClickListener {
                UiStyleHelper.performTickHaptic(it)
                showShiftSearchSheet()
            }
        }
        headerRow.addView(
            btnSearch,
            LayoutParams(dp(38), dp(38)).apply {
                marginStart = dp(8)
            }
        )

        btnMore = ImageButton(context).apply {
            scaleType = ImageView.ScaleType.CENTER
            setPadding(0, 0, 0, 0)
            contentDescription = "Lisää toimintoja"
            setOnClickListener {
                UiStyleHelper.performTickHaptic(it)
                showMoreActionsSheet()
            }
        }
        headerRow.addView(
            btnMore,
            LayoutParams(dp(38), dp(38)).apply {
                marginStart = dp(8)
            }
        )

        addView(headerRow, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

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
            setTypeface(null, Typeface.BOLD)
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
            setTypeface(null, Typeface.BOLD)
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
            val summary = lastMonthAllowance ?: return@setOnClickListener
            val en = DemoModeHelper.isEnglish(context)
            val mName = (if (en) EN_MONTHS else FI_MONTHS)[displayedMonth.monthValue - 1]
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
        addView(swipeRefresh, LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f))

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

        val primaryColor = Color.parseColor(primary)
        val mutedColor = Color.parseColor(muted)

        setBackgroundColor(Color.parseColor(bg))
        topLoadingBar.indeterminateTintList = ColorStateList.valueOf(Color.parseColor(accent))
        UiStyleHelper.configureSwipeRefresh(swipeRefresh)

        txtMonthTitle.setTextColor(primaryColor)
        txtMonthTitle.setCompoundDrawables(
            null,
            null,
            UiStyleHelper.tintedIconDrawable(context, R.drawable.ic_chevron_down, accent, 18),
            null
        )
        txtMonthTitle.background = UiStyleHelper.rippleTransparentBg(context, 12f)

        btnList.setImageDrawable(UiStyleHelper.tintedIconDrawable(context, R.drawable.ic_list, secondary))
        btnList.background = UiStyleHelper.rippleHairlineBg(context, chipBg, 99f, strokeHex = null)
        btnSearch.setImageDrawable(UiStyleHelper.tintedIconDrawable(context, R.drawable.ic_search, secondary))
        btnSearch.background = UiStyleHelper.rippleHairlineBg(context, chipBg, 99f, strokeHex = null)
        btnMore.setImageDrawable(UiStyleHelper.tintedIconDrawable(context, R.drawable.ic_more, secondary))
        btnMore.background = UiStyleHelper.rippleHairlineBg(context, chipBg, 99f, strokeHex = null)

        txtSummaryMain.setTextColor(primaryColor)
        txtSummarySub.setTextColor(mutedColor)
        txtSummaryHint.setTextColor(mutedColor)
        sumArrow.setImageDrawable(UiStyleHelper.tintedIconDrawable(context, R.drawable.ic_chevron_small, muted))
        monthSummaryCard.background = UiStyleHelper.rippleCardCornerAccentBg(context, card, 16f, accentHex = accent, strong = false)

        if (reRenderGrid) {
            renderCalendarGridIfChanged()
        }
    }

    private fun animateMonthSlide(direction: Int) {
        gridContainer.animate().cancel()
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
                if (abs(dx) > dp(64) && abs(dx) > abs(dy) * 1.8f) {
                    val cancelEv = MotionEvent.obtain(ev)
                    cancelEv.action = MotionEvent.ACTION_CANCEL
                    super.dispatchTouchEvent(cancelEv)
                    cancelEv.recycle()

                    UiStyleHelper.performTickHaptic(this)
                    val dir = if (dx < 0f) 1 else -1
                    displayedMonth = if (dir > 0) displayedMonth.plusMonths(1) else displayedMonth.minusMonths(1)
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
    }

    fun refreshFromCacheAndNetwork() {
        applyThemeColors(reRenderGrid = false)
        loadMonth(forceNetwork = true, fromSwipe = false)
    }

    fun isOnCurrentMonth(): Boolean = displayedMonth == YearMonth.now()

    fun jumpToCurrentMonth() {
        val nowYm = YearMonth.now()
        val prevMonth = displayedMonth
        if (prevMonth != nowYm) {
            displayedMonth = nowYm
            animateMonthSlide(if (nowYm.isAfter(prevMonth)) 1 else -1)
        }
        applyThemeColors(reRenderGrid = false)
        loadMonth(forceNetwork = false, fromSwipe = false)
    }

    private fun updateLocalizedLabels() {
        val en = DemoModeHelper.isEnglish(context)
        val monthName = (if (en) EN_MONTHS else FI_MONTHS)[displayedMonth.monthValue - 1]
        txtMonthTitle.text = "$monthName ${displayedMonth.year}"
        txtSummaryHint.text = if (en) "Allowances" else "Lisät"
        btnList.contentDescription = if (en) "Weekly list" else "Viikkoluettelo"
        btnSearch.contentDescription = if (en) "Search shifts and free weekends" else "Etsi vuoroja ja vapaita"
        btnMore.contentDescription = if (en) "More actions" else "Lisää toimintoja"
    }

    internal fun buildCombinedDayMap(): Map<LocalDate, CalendarDisplayDay> {
        val combined = LinkedHashMap<LocalDate, CalendarDisplayDay>(adjacentDayMap.size + (currentData?.days?.size ?: 0))
        combined.putAll(adjacentDayMap)
        currentData?.days?.let { combined.putAll(it) }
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
            NumeronApiClient.buildMonthDisplayFromCachedShifts(demoShifts, prevYm.year, prevYm.monthValue)?.days?.let { map.putAll(it) }
            NumeronApiClient.buildMonthDisplayFromCachedShifts(demoShifts, nextYm.year, nextYm.monthValue)?.days?.let { map.putAll(it) }
            return map to loadedKeys
        }
        val cachedShifts by lazy { CalendarSyncHelper.loadCachedShifts(context) }
        for (adjYm in listOf(prevYm, nextYm)) {
            val mem = getMemoryMonth(adjYm)?.first
            val disk = mem ?: NumeronApiClient.loadMonthDisplayCache(context, adjYm.year, adjYm.monthValue)
            if (disk != null) {
                loadedKeys.add(adjYm.toString())
                map.putAll(disk.days)
            } else {
                cachedShifts?.let {
                    NumeronApiClient.buildMonthDisplayFromCachedShifts(it, adjYm.year, adjYm.monthValue)
                }?.days?.let { map.putAll(it) }
            }
        }
        return map to loadedKeys
    }

    private fun buildRenderKey(): String {
        val prefs = context.getSharedPreferences("NumeronPrefs", Context.MODE_PRIVATE)
        val en = DemoModeHelper.isEnglish(context)
        val isDemo = DemoModeHelper.isDemoEnabled(context)
        val themeKey = UiStyleHelper.themeCacheKey(context)
        val tinted = UiStyleHelper.isTintedShifts(context)
        val morningRgb = prefs.getInt("color_morning_rgb", SettingsDialogHelper.DEFAULT_MORNING_RGB)
        val eveningRgb = prefs.getInt("color_evening_rgb", SettingsDialogHelper.DEFAULT_EVENING_RGB)
        val nightRgb = prefs.getInt("color_night_rgb", SettingsDialogHelper.DEFAULT_NIGHT_RGB)
        val showPeriods = prefs.getBoolean("show_shift_periods", true)
        val showHolidays = prefs.getBoolean("show_finnish_holidays", true)
        val showShortRest = prefs.getBoolean("show_short_rest_warning", true)
        val highlightOther = prefs.getBoolean("highlight_other_location_shifts", true)
        val homeUnit = prefs.getString("home_unit_name", "").orEmpty()
        val balanceEnabled = PeriodBalanceManager.isEnabled(context)
        val balVer = PeriodBalanceManager.version
        val anchor = prefs.getString("shift_period_anchor_iso", "2026-12-28").orEmpty()
        val openChangesKey = CalendarChangeTracker.getLastChanges(context)
            .joinToString(";") { "${it.id}:${it.type.name}" }
        val reqCacheTs = ShiftRequestsHelper.getRequestsCacheTimestamp(context)
        val dlVer = NumeronCacheStore.requestDeadlinesVersion
        return "$displayedMonth|$en|$isDemo|$themeKey|$tinted|$morningRgb|$highlightOther|$homeUnit|$eveningRgb|$nightRgb|$showPeriods|$showHolidays|$showShortRest|$balanceEnabled|$balVer|$currentMonthLoaded|${adjacentLoadedMonths.size}|$anchor|$openChangesKey|$reqCacheTs|$dlVer|${LocalDate.now()}"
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
                        val savedMs = NumeronApiClient.getMonthCacheSavedAtMs(context, targetYm.year, targetYm.monthValue)
                        if (savedMs > 0L && (System.currentTimeMillis() - savedMs) < 10L * 60_000L) {
                            val diskData = NumeronApiClient.loadMonthDisplayCache(context, targetYm.year, targetYm.monthValue)
                            if (diskData != null) {
                                return@async Triple(targetYm, diskData, savedMs)
                            }
                        }
                        val html = NumeronApiClient.fetchMonthCalendarHtml(context, targetYm.year, targetYm.monthValue)
                            ?: return@async null
                        val parsed = withContext(Dispatchers.Default) {
                            NumeronParser.parseMonthForDisplay(html)
                        } ?: return@async null
                        NumeronApiClient.saveMonthDisplayCache(context, parsed)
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

    internal fun loadMonth(forceNetwork: Boolean, fromSwipe: Boolean = false) {
        val ym = displayedMonth
        val en = DemoModeHelper.isEnglish(context)
        updateLocalizedLabels()
        loadJob?.cancel()

        val epoch = SessionCookieStore.sessionEpoch
        if (epoch != lastSessionEpoch) {
            lastSessionEpoch = epoch
            clearMemoryMonths()
            adjacentDayMap = emptyMap()
            adjacentLoadedMonths = emptySet()
            currentMonthLoaded = false
            lastRenderedRenderKey = null
            lastRenderedData = null
        }

        if (DemoModeHelper.isDemoEnabled(context)) {
            swipeRefresh.isRefreshing = false
            topLoadingBar.visibility = View.INVISIBLE
            lastStatusText = "Demo"
            val demoShifts = DemoModeHelper.generateDemoWorkShifts(context)
            currentData = NumeronApiClient.buildMonthDisplayFromCachedShifts(demoShifts, ym.year, ym.monthValue)
                ?: MonthDisplayData(ym.year, ym.monthValue, emptyMap())
            val adjMap = LinkedHashMap<LocalDate, CalendarDisplayDay>()
            val prevYm = ym.minusMonths(1)
            val nextYm = ym.plusMonths(1)
            NumeronApiClient.buildMonthDisplayFromCachedShifts(demoShifts, prevYm.year, prevYm.monthValue)?.days?.let { adjMap.putAll(it) }
            NumeronApiClient.buildMonthDisplayFromCachedShifts(demoShifts, nextYm.year, nextYm.monthValue)?.days?.let { adjMap.putAll(it) }
            adjacentDayMap = adjMap
            adjacentLoadedMonths = emptySet()
            currentMonthLoaded = false
            renderCalendarGridIfChanged()
            return
        }

        val baseUrl = UrlNormalizer.getSavedBaseUrl(context)
        if (baseUrl.isBlank()) {
            swipeRefresh.isRefreshing = false
            topLoadingBar.visibility = View.INVISIBLE
            lastStatusText = if (en) "Set organization in Settings" else "Aseta organisaatio asetuksista"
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
                    val adjPair = withContext(Dispatchers.IO) { loadAdjacentMonthsCacheSync(ym) }
                    if (ym == displayedMonth) {
                        adjacentDayMap = adjPair.first
                        adjacentLoadedMonths = adjPair.second
                        renderCalendarGridIfChanged()
                        scheduleNextMonthPrefetch(ym)
                    }
                }
                return
            }
            renderCalendarGridIfChanged()
        }

        loadJob = scope.launch {
            var cachedMonth: MonthDisplayData? = memEntry?.first
            var cachedAtMs: Long = memEntry?.second ?: 0L
            var hasAnyCache = (cachedMonth != null)

            val diskLoad = withContext(Dispatchers.IO) {
                val adjPair = loadAdjacentMonthsCacheSync(ym)
                if (cachedMonth == null) {
                    val mCache = NumeronApiClient.loadMonthDisplayCache(context, ym.year, ym.monthValue)
                    val mSaved = NumeronApiClient.getMonthCacheSavedAtMs(context, ym.year, ym.monthValue)
                    val fallback = if (mCache == null) {
                        CalendarSyncHelper.loadCachedShifts(context)?.let {
                            NumeronApiClient.buildMonthDisplayFromCachedShifts(it, ym.year, ym.monthValue)
                        }
                    } else {
                        null
                    }
                    arrayOf<Any?>(mCache ?: fallback, mSaved, adjPair, mCache != null)
                } else {
                    arrayOf<Any?>(cachedMonth, cachedAtMs, adjPair, true)
                }
            }
            if (ym != displayedMonth) return@launch

            @Suppress("UNCHECKED_CAST")
            val adjPair = diskLoad[2] as Pair<Map<LocalDate, CalendarDisplayDay>, Set<String>>
            adjacentDayMap = adjPair.first
            adjacentLoadedMonths = adjPair.second
            currentMonthLoaded = (diskLoad[3] as? Boolean) == true
            if (cachedMonth == null) {
                cachedMonth = diskLoad[0] as? MonthDisplayData
                cachedAtMs = (diskLoad[1] as? Long) ?: 0L
                hasAnyCache = (cachedMonth != null)
                currentData = cachedMonth ?: MonthDisplayData(ym.year, ym.monthValue, emptyMap())
            }
            renderCalendarGridIfChanged()

            if (!fromSwipe) {
                topLoadingBar.visibility = View.VISIBLE
            }
            lastStatusText = if (!forceNetwork && hasAnyCache) {
                if (en) "Updating…" else "Päivitetään…"
            } else {
                if (en) "Loading…" else "Ladataan…"
            }

            val html = NumeronApiClient.fetchMonthCalendarHtml(context, ym.year, ym.monthValue)
            if (ym != displayedMonth) return@launch

            swipeRefresh.isRefreshing = false
            topLoadingBar.visibility = View.INVISIBLE
            if (html != null) {
                val doc = withContext(Dispatchers.Default) { Jsoup.parse(html) }
                val parsed = withContext(Dispatchers.Default) {
                    NumeronParser.parseMonthForDisplayDoc(doc)
                }
                if (parsed != null) {
                    val fetchedAt = System.currentTimeMillis()
                    withContext(Dispatchers.IO) {
                        NumeronApiClient.saveMonthDisplayCache(context, parsed)
                        PeriodBalanceManager.recordMonthSnapshot(context, parsed)
                    }
                    storeMemoryMonth(ym, parsed, fetchedAt)
                    currentData = parsed
                    currentMonthLoaded = true
                    lastStatusText = UiStyleHelper.formatUpdatedLabel(context, fetchedAt, isCache = false)
                    renderCalendarGridIfChanged()
                    scheduleNextMonthPrefetch(ym)

                    val syncEnabled = context.getSharedPreferences("NumeronPrefs", Context.MODE_PRIVATE)
                        .getBoolean("sync_calendar_enabled", false)
                    val baseUrlForSync = UrlNormalizer.getSavedBaseUrl(context)
                    if (!DemoModeHelper.isDemoEnabled(context) &&
                        syncEnabled &&
                        baseUrlForSync.isNotBlank() &&
                        !isSyncingCalendarFromShifts
                    ) {
                        isSyncingCalendarFromShifts = true
                        calendarSyncJob = scope.launch(Dispatchers.IO) {
                            try {
                                val parsedWorkShifts = NumeronParser.parseCalendarDoc(doc)
                                if (parsedWorkShifts != null) {
                                    val cookies = SessionCookieStore.getCookieHeader(context, baseUrlForSync)
                                    val circleDates = mutableSetOf<LocalDate>().apply {
                                        parsed.days.values.forEach { day ->
                                            if (day.hasCommentCircle) add(day.date)
                                        }
                                    }
                                    val enriched = NumeronParser.enrichShiftsWithListCommentsFromCircleDates(
                                        baseUrl = baseUrlForSync,
                                        cookieHeader = cookies,
                                        circleDates = circleDates,
                                        shifts = parsedWorkShifts
                                    )
                                    val monthYearMonth = YearMonth.of(ym.year, ym.monthValue)
                                    val fetchedMonthSet = setOf(monthYearMonth)
                                    val allShifts = CalendarSyncHelper.mergeAndSaveCachedShifts(context, fetchedMonthSet, enriched)
                                    val calId = CalendarSyncHelper.getTargetCalendarId(context)
                                    val detected = if (calId != null) {
                                        CalendarSyncHelper.syncShiftsToCalendar(context, calId, allShifts, syncedMonths = fetchedMonthSet)
                                    } else {
                                        emptyList()
                                    }
                                    CalendarSyncHelper.scheduleShiftReminders(context, calId)
                                    if (detected.isNotEmpty()) {
                                        withContext(Dispatchers.Main) {
                                            val hostAct = context as? Activity
                                            if (!isAttachedToWindow || (hostAct != null && (hostAct.isFinishing || hostAct.isDestroyed))) {
                                                return@withContext
                                            }
                                            renderCalendarGridIfChanged(forceRender = true)
                                            val fp = detected.joinToString("|") {
                                                "${it.type.name}:${it.title}:${it.startMs}:${it.endMs}"
                                            }
                                            if (fp != lastShownChangesFingerprint) {
                                                lastShownChangesFingerprint = fp
                                                val sum = CalendarChangeTracker.formatSummary(detected, en)
                                                Toast.makeText(
                                                    context,
                                                    if (en) "Calendar updated: $sum" else "Kalenteria päivitetty: $sum",
                                                    Toast.LENGTH_SHORT
                                                ).show()
                                                CalendarChangeTracker.showManageChangesDialog(context) {
                                                    renderCalendarGridIfChanged(forceRender = true)
                                                }
                                            }
                                        }
                                    }
                                }
                            } catch (_: Exception) {
                            } finally {
                                isSyncingCalendarFromShifts = false
                            }
                        }
                    }
                    return@launch
                }
            }

            lastStatusText = if (hasAnyCache) {
                UiStyleHelper.formatUpdatedLabel(context, cachedAtMs, isCache = true)
                    .ifEmpty { if (en) "Offline cache" else "Välimuisti" }
            } else {
                if (en) "Could not load" else "Lataus epäonnistui"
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

    internal fun resolvePeriodNumbering(periodStart: LocalDate, periodEnd: LocalDate, anchorMonday: LocalDate): PeriodNumbering {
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

    internal fun resolvePeriodAnchorMonday(): LocalDate =
        ShiftDomainUtils.resolvePeriodAnchorMonday(context)

    internal fun resolvePeriodRange(date: LocalDate, anchorMonday: LocalDate): PeriodRange {
        val r = ShiftDomainUtils.resolvePeriodRange(date, anchorMonday)
        return PeriodRange(r.index, r.start, r.end)
    }

    internal fun classifyShift(shift: CalendarDisplayShift): ShiftKind = when (ShiftDomainUtils.classifyShift(shift)) {
        ShiftDomainUtils.ShiftCategory.NIGHT -> ShiftKind.NIGHT
        ShiftDomainUtils.ShiftCategory.EVENING -> ShiftKind.EVENING
        ShiftDomainUtils.ShiftCategory.MORNING -> ShiftKind.MORNING
    }

    private fun shiftDurationMinutes(date: LocalDate, shift: CalendarDisplayShift): Int = ShiftDomainUtils.shiftDurationMinutes(date, shift)

    internal fun formatShiftBreakdown(morning: Int, evening: Int, night: Int, en: Boolean): String {
        val parts = mutableListOf<String>()
        if (morning > 0) parts.add(if (en) "$morning morn" else "$morning aamu")
        if (evening > 0) parts.add(if (en) "$evening eve" else "$evening ilta")
        if (night > 0) parts.add(if (en) "$night night" else "$night yö")
        return parts.joinToString(" / ")
    }

    internal fun createDialogCloseButton(en: Boolean, onClick: () -> Unit): Button =
        Button(context).apply {
            text = if (en) "Close" else "Sulje"
            isAllCaps = false
            setTextColor(Color.parseColor(UiStyleHelper.textMutedHex(context)))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            background = UiStyleHelper.rippleTransparentBg(context, 12f)
            setOnClickListener { onClick() }
        }

    private fun computePeriodStats(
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
                for (shift in day.shifts) {
                    count++
                    mins += shiftDurationMinutes(d, shift)
                    when (classifyShift(shift)) {
                        ShiftKind.NIGHT -> night++
                        ShiftKind.EVENING -> evening++
                        ShiftKind.MORNING -> morning++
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
        val en = DemoModeHelper.isEnglish(context)
        val ym = displayedMonth
        val monthName = (if (en) EN_MONTHS else FI_MONTHS)[ym.monthValue - 1]
        val monthTitle = "$monthName ${ym.year}"
        val anchorMonday = resolvePeriodAnchorMonday()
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

    @SuppressLint("ClickableViewAccessibility")
    private fun renderCalendarGrid() {
        gridContainer.removeAllViews()
        val en = DemoModeHelper.isEnglish(context)
        val ym = displayedMonth
        val today = LocalDate.now()
        val combinedMap = buildCombinedDayMap()

        val prefs = context.getSharedPreferences("NumeronPrefs", Context.MODE_PRIVATE)
        val morningRgb = prefs.getInt("color_morning_rgb", SettingsDialogHelper.DEFAULT_MORNING_RGB)
        val eveningRgb = prefs.getInt("color_evening_rgb", SettingsDialogHelper.DEFAULT_EVENING_RGB)
        val nightRgb = prefs.getInt("color_night_rgb", SettingsDialogHelper.DEFAULT_NIGHT_RGB)
        val showShiftPeriods = prefs.getBoolean("show_shift_periods", true)
        val showHolidays = prefs.getBoolean("show_finnish_holidays", true)
        val showShortRest = prefs.getBoolean("show_short_rest_warning", true)
        val highlightOther = prefs.getBoolean("highlight_other_location_shifts", true)
        val homeUnit = prefs.getString("home_unit_name", "").orEmpty()
        val anchorMonday = resolvePeriodAnchorMonday()

        // Ratkaistaan teemavärit kerran ennen viikko- ja päiväsilmukoita
        val accentHex = UiStyleHelper.accentHex(context)
        val accentAltHex = UiStyleHelper.accentAltHex(context)
        val periodBarStartHex = UiStyleHelper.periodBarStartHex(context)
        val periodBarMidHex = UiStyleHelper.periodBarMidHex(context)
        val textMutedHex = UiStyleHelper.textMutedHex(context)
        val warningIconHex = UiStyleHelper.warningIconHex(context)
        val otherMonthCellHex = UiStyleHelper.otherMonthCellHex(context)
        val holidayCellHex = UiStyleHelper.holidayCellHex(context)
        val todayCellHex = UiStyleHelper.todayCellHex(context)
        val pastWeekendCellHex = UiStyleHelper.pastWeekendCellHex(context)
        val pastCellHex = UiStyleHelper.pastCellHex(context)
        val weekendCellHex = UiStyleHelper.weekendCellHex(context)
        val cardHex = UiStyleHelper.cardHex(context)
        val cardAltHex = UiStyleHelper.cardAltHex(context)
        val (reqBg, reqBd, reqFgHex) = UiStyleHelper.requestColors(context)

        val dividerColor = Color.parseColor(UiStyleHelper.gridDividerHex(context))
        val textHintColor = Color.parseColor(UiStyleHelper.textHintHex(context))
        val textMutedColor = Color.parseColor(textMutedHex)
        val textSoftColor = Color.parseColor(UiStyleHelper.textSoftHex(context))
        val weekendTextColor = Color.parseColor(UiStyleHelper.weekendTextHex(context))
        val holidayTextColor = Color.parseColor(UiStyleHelper.holidayTextHex(context))
        val holidaySubTextColor = Color.parseColor(UiStyleHelper.holidaySubTextHex(context))
        val otherMonthTextColor = Color.parseColor(UiStyleHelper.otherMonthTextHex(context))
        val otherMonthWeekendTextColor = Color.parseColor(UiStyleHelper.otherMonthWeekendTextHex(context))
        val otherMonthHolidayTextColor = Color.parseColor(UiStyleHelper.otherMonthHolidayTextHex(context))
        val todayCircleTextColor = Color.parseColor(UiStyleHelper.todayCircleTextHex(context))
        val accentColor = Color.parseColor(accentHex)
        val positiveTextColor = Color.parseColor(UiStyleHelper.positiveTextHex(context))
        val negativeTextColor = Color.parseColor(UiStyleHelper.negativeTextHex(context))
        val commentDotColor = Color.parseColor("#F59E0B")
        val sickSubTextColor = Color.parseColor("#FECACA")
        val vacBgColor = Color.parseColor("#15803D")
        val sickBgColor = Color.parseColor("#B91C1C")
        val otherAbsBgColor = Color.parseColor("#334155")
        val otherAbsFgColor = Color.parseColor("#F1F5F9")

        // Pehmeä viikonpäiväotsikkorivi ilman raskaita ristikon pystyviivoja
        val headerRow = LinearLayout(context).apply {
            orientation = HORIZONTAL
            setPadding(0, dp(4), 0, dp(6))
        }
        val dayHeaders = if (en) {
            arrayOf("Wk", "Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun")
        } else {
            arrayOf("Vko", "Ma", "Ti", "Ke", "To", "Pe", "La", "Su")
        }
        for (i in dayHeaders.indices) {
            val isWeekendHeader = (i == 6 || i == 7)
            val tv = TextView(context).apply {
                text = dayHeaders[i]
                gravity = Gravity.CENTER
                setTextColor(
                    when {
                        i == 0 -> textHintColor
                        isWeekendHeader -> weekendTextColor
                        else -> textMutedColor
                    }
                )
                setTextSize(TypedValue.COMPLEX_UNIT_SP, if (i == 0) 9.5f else 11.5f)
                setTypeface(null, Typeface.BOLD)
            }
            val lp = if (i == 0) LayoutParams(dp(24), LayoutParams.WRAP_CONTENT) else LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f)
            headerRow.addView(tv, lp)
        }
        gridContainer.addView(headerRow, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

        val headerDivider = View(context).apply { setBackgroundColor(dividerColor) }
        gridContainer.addView(headerDivider, LayoutParams(LayoutParams.MATCH_PARENT, 1))

        val firstOfMonth = ym.atDay(1)
        val lastOfMonth = ym.atEndOfMonth()
        val startMonday = firstOfMonth.with(DayOfWeek.MONDAY)
        val endSunday = lastOfMonth.with(DayOfWeek.SUNDAY)

        var weekStart = startMonday
        val weekFields = WeekFields.ISO

        val availableMonths = LinkedHashSet<String>().apply {
            if (currentMonthLoaded) add(ym.toString())
            addAll(adjacentLoadedMonths)
        }
        val balanceEnabled = PeriodBalanceManager.isEnabled(context) && !DemoModeHelper.isDemoEnabled(context)
        val periodBalanceCache = HashMap<LocalDate, PeriodBalanceResult?>()
        val cachedUserRequests = ShiftRequestsHelper.loadDistinctUserRequests(context)

        val systemZone = ZoneId.systemDefault()
        val openCalendarChanges = if (!DemoModeHelper.isDemoEnabled(context)) {
            CalendarChangeTracker.getLastChanges(context)
        } else {
            emptyList()
        }
        val movedOrModifiedDates = HashSet<LocalDate>()
        for (ch in openCalendarChanges) {
            val zone = if (ch.isAllDay) ZoneOffset.UTC else systemZone
            if (ch.type == ChangeType.MODIFIED) {
                val sDate = Instant.ofEpochMilli(ch.startMs).atZone(zone).toLocalDate()
                val eDateRaw = Instant.ofEpochMilli(ch.endMs).atZone(zone).toLocalDate()
                val eDate = if (ch.isAllDay && eDateRaw.isAfter(sDate)) eDateRaw.minusDays(1) else eDateRaw
                var cur = sDate
                while (!cur.isAfter(eDate)) {
                    movedOrModifiedDates.add(cur)
                    cur = cur.plusDays(1)
                }
            } else if (!ch.isAllDay) {
                val sDate = Instant.ofEpochMilli(ch.startMs).atZone(zone).toLocalDate()
                movedOrModifiedDates.add(sDate)
                ch.prevStartMs?.let { pStart ->
                    movedOrModifiedDates.add(Instant.ofEpochMilli(pStart).atZone(zone).toLocalDate())
                }
            }
        }

        // Kuukausikoosteen laskurit
        var shiftCount = 0
        var totalMinutes = 0
        var morningCount = 0
        var eveningCount = 0
        var nightCount = 0

        var isFirstWeekRow = true
        var currentPeriodGroup: LinearLayout? = null

        while (!weekStart.isAfter(endSunday)) {
            val period = resolvePeriodRange(weekStart, anchorMonday)
            val periodStart = period.start
            val periodEnd = period.end
            val isPeriodStartRow = (weekStart == periodStart)
            val periodAccentHex = if (abs(period.index) % 2L == 0L) accentHex else accentAltHex
            val periodAccentColor = Color.parseColor(periodAccentHex)

            val periodBalance = if (balanceEnabled) {
                periodBalanceCache.getOrPut(periodStart) {
                    PeriodBalanceManager.computePeriodBalance(
                        context = context,
                        periodStart = periodStart,
                        periodEnd = periodEnd,
                        combinedDayMap = combinedMap,
                        availableMonths = availableMonths
                    )
                }
            } else {
                null
            }

            // 3 viikon työvuorolistajakson otsikkopalkki
            if (showShiftPeriods && (isPeriodStartRow || weekStart == startMonday)) {
                val pStats = computePeriodStats(periodStart, periodEnd, combinedMap)
                val periodGroup = PeriodAccentGroup(
                    context = context,
                    accentRgb = periodAccentColor,
                    alphaInt = if (isPeriodStartRow) 235 else 195
                )
                gridContainer.addView(
                    periodGroup,
                    LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                        topMargin = if (isFirstWeekRow) dp(6) else dp(8)
                        bottomMargin = dp(2)
                    }
                )
                currentPeriodGroup = periodGroup

                val periodBar = LinearLayout(context).apply {
                    orientation = HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    background = UiStyleHelper.rippleHairlineBg(
                        context = context,
                        fillHex = if (isPeriodStartRow) periodBarStartHex else periodBarMidHex,
                        radiusDp = 8f,
                        strokeHex = null
                    )
                    setPadding(dp(10), dp(6), dp(6), dp(5))
                    setOnClickListener {
                        showPeriodSummaryDialog(periodStart, periodEnd, pStats, periodBalance, combinedMap)
                    }
                }

                val periodContent = LinearLayout(context).apply {
                    orientation = VERTICAL
                }

                val topLine = LinearLayout(context).apply {
                    orientation = HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                }
                val pNum = resolvePeriodNumbering(periodStart, periodEnd, anchorMonday)
                val shortRange = "${periodStart.format(FMT_SHORT_DATE)}–${periodEnd.format(FMT_SHORT_DATE)}"
                val listHeaderText = if (en) {
                    "List ${pNum.number}/${pNum.year} ($shortRange)"
                } else {
                    "Lista ${pNum.number}/${pNum.year} ($shortRange)"
                }
                val pTv = TextView(context).apply {
                    text = listHeaderText
                    setTextColor(if (isPeriodStartRow) periodAccentColor else textMutedColor)
                    UiStyleHelper.applyCappedTextSize(this, 10.5f)
                    setTypeface(null, if (isPeriodStartRow) Typeface.BOLD else Typeface.NORMAL)
                    maxLines = 1
                    UiStyleHelper.applyTabularNums(this)
                }
                topLine.addView(pTv, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT))

                if (pStats.shiftCount > 0) {
                    val pHours = ScheduleShareHelper.formatHours(pStats.totalMinutes, en)
                    val unitShort = if (en) "sh" else "v"
                    val pBreakdown = formatShiftBreakdown(pStats.morningCount, pStats.eveningCount, pStats.nightCount, en)
                    val pBreakdownSuffix = if (pBreakdown.isNotEmpty()) " • $pBreakdown" else ""

                    val hTv = TextView(context).apply {
                        text = "${pStats.shiftCount} $unitShort • $pHours h$pBreakdownSuffix"
                        gravity = Gravity.END
                        setTextColor(if (isPeriodStartRow) textSoftColor else textMutedColor)
                        UiStyleHelper.applyCappedTextSize(this, 10f)
                        setTypeface(null, Typeface.BOLD)
                        maxLines = 1
                        ellipsize = TextUtils.TruncateAt.END
                        UiStyleHelper.applyTabularNums(this)
                    }
                    topLine.addView(
                        hTv,
                        LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f).apply {
                            marginStart = dp(6)
                        }
                    )
                } else {
                    val periodDeadline = ShiftDomainUtils.findRequestDeadlineForDate(context, periodStart)
                    if (periodDeadline != null && !today.isAfter(periodDeadline.deadlineDate)) {
                        val dlShort = periodDeadline.deadlineDate.format(FMT_SHORT_DATE)
                        val daysLeft = ChronoUnit.DAYS.between(today, periodDeadline.deadlineDate)
                        val dlLabel = if (en) "Requests by $dlShort" else "Toiveet $dlShort asti"
                        val dlColor = if (daysLeft <= 3L) {
                            Color.parseColor(UiStyleHelper.warningIconHex(context))
                        } else {
                            periodAccentColor
                        }
                        val dlTv = TextView(context).apply {
                            text = dlLabel
                            gravity = Gravity.END
                            setTextColor(dlColor)
                            UiStyleHelper.applyCappedTextSize(this, 10f)
                            setTypeface(null, Typeface.BOLD)
                            maxLines = 1
                            ellipsize = TextUtils.TruncateAt.END
                            UiStyleHelper.applyTabularNums(this)
                        }
                        topLine.addView(
                            dlTv,
                            LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f).apply {
                                marginStart = dp(6)
                            }
                        )
                    }
                }
                periodContent.addView(topLine, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

                if (periodBalance != null) {
                    val balRow = LinearLayout(context).apply {
                        orientation = HORIZONTAL
                        gravity = Gravity.CENTER_VERTICAL
                        setPadding(0, dp(2), 0, 0)
                    }
                    val planH = PeriodBalanceManager.formatHoursDecimal(periodBalance.plannedMinutes, en)
                    val sickTag = if (periodBalance.creditedSickDays > 0) {
                        if (en) " • ${periodBalance.creditedSickDays} SL credited" else " • ${periodBalance.creditedSickDays} SL hyvitetty"
                    } else {
                        ""
                    }
                    val origTv = TextView(context).apply {
                        text = (if (en) "Plan $planH h" else "Alkup. $planH h") + sickTag
                        setTextColor(textMutedColor)
                        UiStyleHelper.applyCappedTextSize(this, 9.5f)
                        maxLines = 1
                        ellipsize = TextUtils.TruncateAt.END
                        UiStyleHelper.applyTabularNums(this)
                    }
                    balRow.addView(origTv, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f).apply {
                        marginEnd = dp(6)
                    })

                    val signedStr = PeriodBalanceManager.formatSignedHours(periodBalance.diffMinutes, en)
                    val balColor = when {
                        periodBalance.diffMinutes > 0 -> positiveTextColor
                        periodBalance.diffMinutes < 0 -> negativeTextColor
                        else -> textMutedColor
                    }
                    val balTv = TextView(context).apply {
                        text = if (en) "Bal $signedStr" else "Saldo $signedStr"
                        setTextColor(balColor)
                        UiStyleHelper.applyCappedTextSize(this, 10f)
                        setTypeface(null, Typeface.BOLD)
                        maxLines = 1
                        UiStyleHelper.applyTabularNums(this)
                    }
                    balRow.addView(balTv, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT))
                    periodContent.addView(balRow, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
                }

                periodBar.addView(periodContent, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
                val periodArrow = ImageView(context).apply {
                    setImageDrawable(
                        UiStyleHelper.tintedIconDrawable(
                            context,
                            R.drawable.ic_chevron_small,
                            textMutedHex
                        )
                    )
                    scaleType = ImageView.ScaleType.CENTER_INSIDE
                }
                periodBar.addView(
                    periodArrow,
                    LayoutParams(dp(14), dp(14)).apply {
                        marginStart = dp(4)
                    }
                )

                periodGroup.addView(
                    periodBar,
                    LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                        bottomMargin = dp(3)
                    }
                )
            } else if (!isFirstWeekRow) {
                val weekDivider = View(context).apply { setBackgroundColor(dividerColor) }
                val dividerTarget = currentPeriodGroup ?: gridContainer
                dividerTarget.addView(
                    weekDivider,
                    LayoutParams(LayoutParams.MATCH_PARENT, 1).apply {
                        if (currentPeriodGroup != null) marginStart = dp(4)
                    }
                )
            }
            isFirstWeekRow = false

            // Kerää viikon säännölliset (ei-hyvitetyt) poissaolot ja yhdistä peräkkäiset päivät yhtenäisiksi palkeiksi
            val weekDates = Array(7) { off -> weekStart.plusDays(off.toLong()) }
            val weekDayData = Array(7) { off -> combinedMap[weekDates[off]] }
            val weekDayBalances = Array(7) { off -> periodBalance?.dayDetails?.get(weekDates[off]) }
            fun normAbsenceKeyTitle(raw: String): String = raw
                .replace(ABSENCE_TIME_PREFIX_REGEX, "")
                .replace(MULTI_SPACE_REGEX, " ")
                .trim()
                .lowercase()

            val weekRegularKeysByDay = Array(7) { off ->
                val dd = weekDayData[off]
                val db = weekDayBalances[off]
                val map = LinkedHashMap<String, Pair<String, String>>()
                dd?.absences?.forEach { absItem ->
                    val isCredited = absItem.kind == "sick" &&
                        db?.isCreditedSick == true &&
                        db.plannedStartText.isNotEmpty() &&
                        dd.shifts.isEmpty()
                    if (!isCredited) {
                        val k = "${absItem.kind}|${normAbsenceKeyTitle(absItem.title)}"
                        if (!map.containsKey(k)) map[k] = absItem.title to absItem.kind
                    }
                }
                map
            }
            val weekSpans = mutableListOf<WeekAbsenceSpan>()
            val spannedKeysByDay = Array(7) { HashSet<String>() }
            val seenRunKeys = HashSet<String>()
            val laneOccupancy = mutableListOf<BooleanArray>()

            for (startOff in 0..6) {
                for ((key, pair) in weekRegularKeysByDay[startOff]) {
                    val runTag = "$startOff|$key"
                    if (runTag in seenRunKeys) continue
                    var endOff = startOff
                    while (endOff + 1 <= 6 &&
                        weekRegularKeysByDay[endOff + 1].containsKey(key)
                    ) {
                        endOff++
                        seenRunKeys.add("$endOff|$key")
                    }
                    val (spanTitle, spanKind) = pair
                    val targetNorm = normAbsenceKeyTitle(spanTitle)
                    val prevWeekAbs = if (startOff == 0) combinedMap[weekDates[0].minusDays(1)]?.absences.orEmpty() else emptyList()
                    val nextWeekAbs = if (endOff == 6) combinedMap[weekDates[6].plusDays(1)]?.absences.orEmpty() else emptyList()
                    val contLeft = startOff == 0 && prevWeekAbs.any {
                        it.kind == spanKind && normAbsenceKeyTitle(it.title) == targetNorm
                    }
                    val contRight = endOff == 6 && nextWeekAbs.any {
                        it.kind == spanKind && normAbsenceKeyTitle(it.title) == targetNorm
                    }
                    if (endOff > startOff || contLeft || contRight) {
                        var chosenLane = -1
                        for (l in laneOccupancy.indices) {
                            if ((startOff..endOff).none { laneOccupancy[l][it] }) {
                                chosenLane = l
                                break
                            }
                        }
                        if (chosenLane == -1) {
                            chosenLane = laneOccupancy.size
                            laneOccupancy.add(BooleanArray(7))
                        }
                        var anyInMonth = false
                        for (dOff in startOff..endOff) {
                            laneOccupancy[chosenLane][dOff] = true
                            spannedKeysByDay[dOff].add(key)
                            val d = weekDates[dOff]
                            if (d.monthValue == ym.monthValue && d.year == ym.year) anyInMonth = true
                        }
                        weekSpans.add(
                            WeekAbsenceSpan(
                                key = key,
                                title = spanTitle,
                                kind = spanKind,
                                startOffset = startOff,
                                endOffset = endOff,
                                continuesLeft = contLeft,
                                continuesRight = contRight,
                                lane = chosenLane,
                                hasCurrentMonthDay = anyInMonth
                            )
                        )
                    }
                }
            }
            val row = LinearLayout(context).apply {
                orientation = HORIZONTAL
                minimumHeight = dp(74)
                setPadding(0, dp(2), 0, dp(2))
            }

            // Viikkonumero (yhtenäinen jaksoraita piirretään PeriodAccentGroupin reunaan)
            val weekNum = weekStart.get(weekFields.weekOfWeekBasedYear())
            val wkTv = TextView(context).apply {
                text = weekNum.toString()
                gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
                setTextColor(textMutedColor)
                UiStyleHelper.applyCappedTextSize(this, 9.5f)
                setPadding(dp(5), dp(5), dp(2), dp(4))
                UiStyleHelper.applyTabularNums(this)
            }
            row.addView(wkTv, LayoutParams(dp(24), LayoutParams.MATCH_PARENT))

            val dayCells = arrayOfNulls<LinearLayout>(7)
            val dayClickActions = arrayOfNulls<() -> Unit>(7)
            val spanStartPlaceholders = HashMap<WeekAbsenceSpan, View>()

            for (offset in 0..6) {
                val date = weekDates[offset]
                val isCurrentMonth = (date.monthValue == ym.monthValue && date.year == ym.year)
                val contentAlpha = if (isCurrentMonth) 1f else 0.45f
                val isToday = (date == today)
                val isPast = date.isBefore(today)
                val isWeekend = (offset == 5 || offset == 6)
                val holidayName = if (showHolidays) FinnishHolidays.getHolidayName(date, en) else null
                val dayData = weekDayData[offset]
                val dayBalance = weekDayBalances[offset]
                val shortRestMins = if (showShortRest) computeShortRestMinutes(date, combinedMap) else null

                if (isCurrentMonth && dayData != null) {
                    for (shift in dayData.shifts) {
                        shiftCount++
                        totalMinutes += shiftDurationMinutes(date, shift)
                        when (classifyShift(shift)) {
                            ShiftKind.NIGHT -> nightCount++
                            ShiftKind.EVENING -> eveningCount++
                            ShiftKind.MORNING -> morningCount++
                        }
                    }
                }

                val cellBgColor = when {
                    !isCurrentMonth -> otherMonthCellHex
                    holidayName != null -> holidayCellHex
                    isToday -> todayCellHex
                    isPast -> if (isWeekend) pastWeekendCellHex else pastCellHex
                    isWeekend -> weekendCellHex
                    else -> cardHex
                }

                val clickAction: () -> Unit = { showDayDetailsDialog(date, dayData, holidayName, shortRestMins, dayBalance) }
                dayClickActions[offset] = clickAction

                val cell = LinearLayout(context).apply {
                    orientation = VERTICAL
                    background = UiStyleHelper.softCalendarCellBg(context, cellBgColor)
                    setPadding(dp(2), dp(3), dp(2), dp(3))
                    minimumHeight = dp(72)
                    setOnClickListener { clickAction() }
                }
                dayCells[offset] = cell

                // 0. Päivänumero (tänään kirkas korostusympyrä) + varoitusikoni + kommenttipallukka
                val topRow = LinearLayout(context).apply {
                    orientation = HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(0, 0, 0, dp(3))
                }

                val numWrap = FrameLayout(context)
                val numTv = TextView(context).apply {
                    text = date.dayOfMonth.toString()
                    gravity = Gravity.CENTER
                    includeFontPadding = false
                    UiStyleHelper.applyTabularNums(this)
                    if (isToday) {
                        setTextColor(todayCircleTextColor)
                        UiStyleHelper.applyCappedTextSize(this, 11f)
                        setTypeface(null, Typeface.BOLD)
                        background = GradientDrawable().apply {
                            shape = GradientDrawable.OVAL
                            setColor(accentColor)
                        }
                    } else {
                        setTextColor(
                            when {
                                !isCurrentMonth && holidayName != null -> otherMonthHolidayTextColor
                                !isCurrentMonth && isWeekend -> otherMonthWeekendTextColor
                                !isCurrentMonth -> otherMonthTextColor
                                holidayName != null -> holidayTextColor
                                isWeekend -> weekendTextColor
                                else -> textSoftColor
                            }
                        )
                        UiStyleHelper.applyCappedTextSize(this, 11.5f)
                        setTypeface(null, Typeface.BOLD)
                        setPadding(dp(2), 0, 0, 0)
                    }
                }
                if (isToday) {
                    numWrap.addView(numTv, FrameLayout.LayoutParams(dp(21), dp(21), Gravity.START or Gravity.CENTER_VERTICAL))
                } else {
                    numWrap.addView(numTv, FrameLayout.LayoutParams(LayoutParams.WRAP_CONTENT, dp(21), Gravity.START or Gravity.CENTER_VERTICAL))
                }
                topRow.addView(numWrap, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))

                if (shortRestMins != null) {
                    val warnIv = ImageView(context).apply {
                        setImageDrawable(UiStyleHelper.tintedIconDrawable(context, R.drawable.ic_warning, warningIconHex))
                        scaleType = ImageView.ScaleType.FIT_CENTER
                        alpha = contentAlpha
                    }
                    topRow.addView(
                        warnIv,
                        LayoutParams(dp(11), dp(11)).apply {
                            marginEnd = dp(2)
                        }
                    )
                }

                if (dayData?.hasCommentCircle == true) {
                    val dot = View(context).apply {
                        background = GradientDrawable().apply {
                            shape = GradientDrawable.OVAL
                            setColor(commentDotColor)
                        }
                        alpha = contentAlpha
                    }
                    topRow.addView(
                        dot,
                        LayoutParams(dp(6), dp(6)).apply {
                            marginEnd = dp(2)
                        }
                    )
                }
                cell.addView(topRow, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

                // 1. TYÖVUOROT AINA YLHÄÄLLÄ (tasaisessa linjassa joka päiväsolussa)
                dayData?.shifts?.forEach { shift ->
                    val bgRgb = pickShiftRgb(shift, morningRgb, eveningRgb, nightRgb)
                    val fgColor = UiStyleHelper.shiftBadgeTextColor(context, bgRgb)
                    val isOtherLoc = highlightOther && isOtherLocationShift(shift, homeUnit)
                    val isAddedFromPlan = dayBalance?.changeKind == DayShiftChangeKind.ADDED
                    val isModifiedShift = dayBalance?.changeKind == DayShiftChangeKind.CHANGED ||
                        date in movedOrModifiedDates
                    val timeLines = "${shift.startText}\n${shift.endText}"
                    val label = when {
                        isOtherLoc && isAddedFromPlan -> "↗ + $timeLines"
                        isOtherLoc && isModifiedShift -> "↗ ~ $timeLines"
                        isOtherLoc -> "↗ $timeLines"
                        isAddedFromPlan -> "+ $timeLines"
                        isModifiedShift -> "~ $timeLines"
                        else -> timeLines
                    }
                    val baseBadgeBg = UiStyleHelper.shiftBadgeDrawable(context, bgRgb, 6f)
                    val badge = TextView(context).apply {
                        text = label
                        setTextColor(fgColor)
                        UiStyleHelper.applyCappedTextSize(this, 10f)
                        setTypeface(null, Typeface.BOLD)
                        gravity = Gravity.CENTER
                        maxLines = 2
                        includeFontPadding = false
                        setLineSpacing(dp(1).toFloat(), 1f)
                        UiStyleHelper.applyTabularNums(this)
                        background = if (isOtherLoc) wrapOtherLocationDrawable(context, baseBadgeBg, 6f) else baseBadgeBg
                        setPadding(dp(2), dp(3), dp(2), dp(3))
                        alpha = contentAlpha
                    }
                    cell.addView(
                        badge,
                        LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                            bottomMargin = dp(2)
                        }
                    )
                }

                // 1b. ALKUPERÄISESTÄ LISTASTA POISTUNUT / SIIRTYNYT VUORO (haalea yliviivattu alkuperäinen aika)
                if (dayData?.shifts.isNullOrEmpty() &&
                    dayData?.absences.isNullOrEmpty() &&
                    dayBalance?.changeKind == DayShiftChangeKind.REMOVED &&
                    dayBalance.plannedStartText.isNotEmpty()
                ) {
                    val removedBadge = TextView(context).apply {
                        text = "${dayBalance.plannedStartText}\n${dayBalance.plannedEndText}"
                        setTextColor(textMutedColor)
                        UiStyleHelper.applyCappedTextSize(this, 9.5f)
                        setTypeface(null, Typeface.NORMAL)
                        paintFlags = paintFlags or Paint.STRIKE_THRU_TEXT_FLAG
                        gravity = Gravity.CENTER
                        maxLines = 2
                        includeFontPadding = false
                        setLineSpacing(dp(1).toFloat(), 1f)
                        UiStyleHelper.applyTabularNums(this)
                        background = UiStyleHelper.hairlineBg(context, cardAltHex, 6f)
                        setPadding(dp(2), dp(3), dp(2), dp(3))
                        alpha = contentAlpha * 0.78f
                    }
                    cell.addView(
                        removedBadge,
                        LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                            bottomMargin = dp(2)
                        }
                    )
                }

                // 2. POISSAOLOT (hyvitetty sairausloma / tilavaraukset yhtenäisille lomapalkeille / yksittäispäivät)
                dayData?.absences?.forEach { absItem ->
                    if (absItem.kind == "sick" &&
                        dayBalance?.isCreditedSick == true &&
                        dayBalance.plannedStartText.isNotEmpty() &&
                        dayData.shifts.isEmpty()
                    ) {
                        val sickBox = LinearLayout(context).apply {
                            orientation = VERTICAL
                            gravity = Gravity.CENTER
                            background = UiStyleHelper.hairlineBg(context, "#991B1B", 6f, "#66F87171")
                            setPadding(dp(2), dp(3), dp(2), dp(3))
                            alpha = contentAlpha
                        }
                        sickBox.addView(
                            TextView(context).apply {
                                text = "${dayBalance.plannedStartText}\n${dayBalance.plannedEndText}"
                                setTextColor(Color.WHITE)
                                UiStyleHelper.applyCappedTextSize(this, 9.5f)
                                setTypeface(null, Typeface.BOLD)
                                gravity = Gravity.CENTER
                                maxLines = 2
                                includeFontPadding = false
                                UiStyleHelper.applyTabularNums(this)
                            },
                            LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT)
                        )
                        sickBox.addView(
                            TextView(context).apply {
                                text = if (en) "SL cred." else "SL hyv."
                                setTextColor(sickSubTextColor)
                                UiStyleHelper.applyCappedTextSize(this, 8f)
                                setTypeface(null, Typeface.BOLD)
                                gravity = Gravity.CENTER
                                maxLines = 1
                                includeFontPadding = false
                            },
                            LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT)
                        )
                        cell.addView(
                            sickBox,
                            LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                                bottomMargin = dp(2)
                            }
                        )
                    }
                }

                val maxLaneForDay = weekSpans
                    .filter { offset in it.startOffset..it.endOffset }
                    .maxOfOrNull { it.lane } ?: -1
                if (maxLaneForDay >= 0) {
                    for (laneIdx in 0..maxLaneForDay) {
                        val placeholder = TextView(context).apply {
                            text = "A"
                            UiStyleHelper.applyCappedTextSize(this, 9.5f)
                            setTypeface(null, Typeface.BOLD)
                            maxLines = 1
                            includeFontPadding = false
                            setPadding(0, dp(2), 0, dp(2))
                            visibility = View.INVISIBLE
                        }
                        cell.addView(
                            placeholder,
                            LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                                bottomMargin = dp(2)
                            }
                        )
                        val startingSpan = weekSpans.firstOrNull { it.lane == laneIdx && it.startOffset == offset }
                        if (startingSpan != null) {
                            spanStartPlaceholders[startingSpan] = placeholder
                        }
                    }
                }

                val prevDate = date.minusDays(1)
                val nextDate = date.plusDays(1)
                val prevAbsences = combinedMap[prevDate]?.absences.orEmpty()
                val nextAbsences = combinedMap[nextDate]?.absences.orEmpty()

                dayData?.absences?.forEach { absItem ->
                    val isCredited = absItem.kind == "sick" &&
                        dayBalance?.isCreditedSick == true &&
                        dayBalance.plannedStartText.isNotEmpty() &&
                        dayData.shifts.isEmpty()
                    val itemNormTitle = normAbsenceKeyTitle(absItem.title)
                    val itemKey = "${absItem.kind}|$itemNormTitle"
                    if (!isCredited && itemKey !in spannedKeysByDay[offset]) {
                        val connectedLeft = prevAbsences.any {
                            normAbsenceKeyTitle(it.title) == itemNormTitle
                        }
                        val connectedRight = nextAbsences.any {
                            normAbsenceKeyTitle(it.title) == itemNormTitle
                        }
                        val (bgColor, fgColor) = when (absItem.kind) {
                            "vacation" -> vacBgColor to Color.WHITE
                            "sick" -> sickBgColor to Color.WHITE
                            else -> otherAbsBgColor to otherAbsFgColor
                        }
                        val r = dp(5).toFloat()
                        val rL = if (connectedLeft) 0f else r
                        val rR = if (connectedRight) 0f else r
                        val badge = TextView(context).apply {
                            text = if (connectedLeft && offset > 0) " " else absItem.title
                            setTextColor(fgColor)
                            UiStyleHelper.applyCappedTextSize(this, 9.5f)
                            setTypeface(null, Typeface.BOLD)
                            maxLines = 1
                            ellipsize = TextUtils.TruncateAt.END
                            includeFontPadding = false
                            background = GradientDrawable().apply {
                                shape = GradientDrawable.RECTANGLE
                                setColor(bgColor)
                                cornerRadii = floatArrayOf(rL, rL, rR, rR, rR, rR, rL, rL)
                            }
                            setPadding(if (connectedLeft && offset > 0) 0 else dp(3), dp(2), if (connectedRight && offset < 6) 0 else dp(3), dp(2))
                            alpha = contentAlpha
                        }
                        cell.addView(
                            badge,
                            LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                                bottomMargin = dp(2)
                            }
                        )
                    }
                }


                // 3. ARKIPYHÄ MAHDOLLISEN TYÖVUORON ALLA
                if (holidayName != null) {
                    val holTv = TextView(context).apply {
                        text = holidayName
                        setTextColor(holidaySubTextColor)
                        UiStyleHelper.applyCappedTextSize(this, 8.5f)
                        setTypeface(null, Typeface.BOLD)
                        maxLines = 1
                        ellipsize = TextUtils.TruncateAt.END
                        includeFontPadding = false
                        setPadding(dp(2), dp(1), dp(1), dp(1))
                        alpha = contentAlpha
                    }
                    cell.addView(
                        holTv,
                        LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                            bottomMargin = dp(2)
                        }
                    )
                }

                // 4. TOIVEET: pelkkä statusvärillinen ✦-merkki ilman tekstiä tai laatikkoa ruudukossa
                val mergedReqBadges = ShiftRequestsHelper.mergeRequestsForDate(
                    date = date,
                    displayRequests = dayData?.requests.orEmpty(),
                    cachedRequests = cachedUserRequests
                )
                if (mergedReqBadges.isNotEmpty()) {
                    val markerRow = LinearLayout(context).apply {
                        orientation = HORIZONTAL
                        gravity = Gravity.START or Gravity.CENTER_VERTICAL
                        setPadding(dp(2), 0, dp(2), dp(2))
                    }
                    val posColors = UiStyleHelper.positiveColors(context)
                    val warnColors = UiStyleHelper.warningColors(context)
                    val negColors = UiStyleHelper.negativeColors(context)
                    val infoColors = UiStyleHelper.infoColors(context)
                    mergedReqBadges.forEach { (_, matchedReq) ->
                        val (_, _, markerFgHex) = when {
                            matchedReq == null -> Triple(reqBg, reqBd, reqFgHex)
                            matchedReq.statusCode == 50 -> posColors
                            matchedReq.statusCode == 40 -> warnColors
                            matchedReq.statusCode == 80 -> negColors
                            else -> infoColors
                        }
                        val starTv = TextView(context).apply {
                            text = "✦"
                            setTextColor(Color.parseColor(markerFgHex))
                            UiStyleHelper.applyCappedTextSize(this, 10.5f)
                            setTypeface(null, Typeface.BOLD)
                            maxLines = 1
                            includeFontPadding = false
                            setPadding(0, 0, dp(2), 0)
                            alpha = contentAlpha
                        }
                        markerRow.addView(
                            starTv,
                            LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT)
                        )
                    }
                    cell.addView(
                        markerRow,
                        LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT)
                    )
                }
                row.addView(
                    cell,
                    LayoutParams(0, LayoutParams.MATCH_PARENT, 1f).apply {
                        marginStart = dp(1)
                        marginEnd = dp(1)
                    }
                )
            }

            val weekTarget = currentPeriodGroup ?: gridContainer
            if (weekSpans.isEmpty()) {
                weekTarget.addView(row, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
            } else {
                val weekFrame = FrameLayout(context).apply {
                    clipChildren = false
                    clipToPadding = false
                }
                weekFrame.addView(row, FrameLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

                val spanBindings = mutableListOf<Triple<WeekAbsenceSpan, TextView, View>>()
                for (span in weekSpans) {
                    val placeholder = spanStartPlaceholders[span] ?: continue
                    val (bgColor, fgColor) = when (span.kind) {
                        "vacation" -> vacBgColor to Color.WHITE
                        "sick" -> sickBgColor to Color.WHITE
                        else -> otherAbsBgColor to otherAbsFgColor
                    }
                    val r = dp(5).toFloat()
                    val rL = if (span.continuesLeft) 0f else r
                    val rR = if (span.continuesRight) 0f else r
                    var lastTapX = -1f
                    val spanTv = TextView(context).apply {
                        text = span.title
                        setTextColor(fgColor)
                        UiStyleHelper.applyCappedTextSize(this, 9.5f)
                        setTypeface(null, Typeface.BOLD)
                        gravity = Gravity.CENTER_VERTICAL or Gravity.START
                        maxLines = 1
                        ellipsize = TextUtils.TruncateAt.END
                        includeFontPadding = false
                        background = GradientDrawable().apply {
                            shape = GradientDrawable.RECTANGLE
                            setColor(bgColor)
                            cornerRadii = floatArrayOf(rL, rL, rR, rR, rR, rR, rL, rL)
                        }
                        setPadding(dp(5), dp(2), dp(5), dp(2))
                        alpha = if (span.hasCurrentMonthDay) 1f else 0.45f
                        visibility = View.INVISIBLE
                        setOnTouchListener { _, ev ->
                            when (ev.actionMasked) {
                                MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP -> lastTapX = ev.x
                                MotionEvent.ACTION_CANCEL -> lastTapX = -1f
                            }
                            false
                        }
                        setOnClickListener { v ->
                            val spanDays = (span.endOffset - span.startOffset + 1).coerceAtLeast(1)
                            val frac = if (v.width > 0 && lastTapX >= 0f) (lastTapX / v.width.toFloat()).coerceIn(0f, 0.9999f) else 0f
                            val tappedOffset = (span.startOffset + (frac * spanDays).toInt()).coerceIn(span.startOffset, span.endOffset)
                            dayClickActions[tappedOffset]?.invoke()
                        }
                    }
                    weekFrame.addView(
                        spanTv,
                        FrameLayout.LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT, Gravity.TOP or Gravity.START)
                    )
                    spanBindings.add(Triple(span, spanTv, placeholder))
                }

                val applySpanBounds: () -> Unit = {
                    val insetPx = dp(2)
                    for ((span, spanTv, placeholder) in spanBindings) {
                        val startCell = dayCells[span.startOffset] ?: continue
                        val endCell = dayCells[span.endOffset] ?: continue
                        val leftPx = if (span.continuesLeft) 0 else startCell.left + insetPx
                        val rightPx = if (span.continuesRight) row.width else endCell.right - insetPx
                        val targetW = (rightPx - leftPx).coerceAtLeast(0)
                        val targetH = placeholder.height
                        val topPx = row.top + startCell.top + placeholder.top
                        if (targetW > 0 && targetH > 0) {
                            val lp = spanTv.layoutParams as FrameLayout.LayoutParams
                            val changed = lp.width != targetW || lp.height != targetH || lp.leftMargin != leftPx || lp.topMargin != topPx
                            if (changed) {
                                lp.width = targetW
                                lp.height = targetH
                                lp.leftMargin = leftPx
                                lp.topMargin = topPx
                                spanTv.layoutParams = lp
                                spanTv.requestLayout()
                            }
                            spanTv.measure(
                                MeasureSpec.makeMeasureSpec(targetW, MeasureSpec.EXACTLY),
                                MeasureSpec.makeMeasureSpec(targetH, MeasureSpec.EXACTLY)
                            )
                            spanTv.layout(leftPx, topPx, leftPx + targetW, topPx + targetH)
                            if (spanTv.visibility != View.VISIBLE) {
                                spanTv.visibility = View.VISIBLE
                            }
                        }
                    }
                }
                row.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
                    applySpanBounds()
                    row.post { applySpanBounds() }
                }
                weekFrame.post { applySpanBounds() }
                weekTarget.addView(weekFrame, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
            }
            weekStart = weekStart.plusWeeks(1)
        }

        // Kaksiosainen kuukausikooste + SOTE-TES lisälaskenta napautukselle
        if (shiftCount > 0) {
            lastMonthAllowance = ShiftAllowanceHelper.computeRangeAllowances(firstOfMonth, lastOfMonth, combinedMap)
            val hoursStr = ScheduleShareHelper.formatHours(totalMinutes, en)
            val breakdown = formatShiftBreakdown(morningCount, eveningCount, nightCount, en)

            val shiftWord = if (en) {
                if (shiftCount == 1) "shift" else "shifts"
            } else {
                if (shiftCount == 1) "vuoro" else "vuoroa"
            }
            txtSummaryMain.text = "$shiftCount $shiftWord  •  $hoursStr h"
            if (breakdown.isNotEmpty()) {
                txtSummarySub.text = breakdown
                txtSummarySub.visibility = View.VISIBLE
            } else {
                txtSummarySub.visibility = View.GONE
            }

            txtSummaryHint.text = if (en) "Allowances" else "Lisät"
            monthSummaryCard.visibility = View.VISIBLE
        } else {
            lastMonthAllowance = null
            monthSummaryCard.visibility = View.GONE
        }
    }

    internal fun buildAllowanceCardView(summary: ShiftAllowanceSummary, en: Boolean): LinearLayout =
        ShiftSummaryCardsHelper.buildAllowanceCardView(context, summary, en)

    private fun showAllowanceBottomSheet(
        periodTitle: String,
        summary: ShiftAllowanceSummary,
        onDismissReturn: (() -> Unit)? = null
    ) {
        val monthStart = displayedMonth.atDay(1)
        val monthEnd = displayedMonth.atEndOfMonth()
        val combinedMap = buildCombinedDayMap()
        ShiftSummaryCardsHelper.showAllowanceBottomSheet(
            context = context,
            periodTitle = periodTitle,
            summary = summary,
            rangeStart = monthStart,
            rangeEnd = monthEnd,
            combinedMap = combinedMap,
            onRequestClick = { reqStart, reqEnd ->
                openTargetFromRequest(reqStart, reqEnd, combinedMap) {
                    showAllowanceBottomSheet(periodTitle, summary, onDismissReturn)
                }
            },
            onDismissReturn = onDismissReturn
        )
    }

    internal fun isOtherLocationShift(shift: CalendarDisplayShift, homeUnitRaw: String): Boolean {
        if (shift.location.isBlank()) return false
        return ShiftDomainUtils.isOtherLocation(homeUnitRaw, shift.location, shift.rawTitle)
    }

    internal fun wrapOtherLocationDrawable(
        context: Context,
        baseDrawable: Drawable,
        radiusDp: Float
    ): Drawable {
        val r = UiStyleHelper.dpF(context, radiusDp)
        val stroke = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = r
            setColor(Color.TRANSPARENT)
            setStroke(UiStyleHelper.dp(context, 2), Color.parseColor("#F59E0B"))
        }
        return LayerDrawable(arrayOf(baseDrawable, stroke))
    }

    internal fun pickShiftRgb(
        shift: CalendarDisplayShift,
        morningRgb: Int,
        eveningRgb: Int,
        nightRgb: Int
    ): Int = when (classifyShift(shift)) {
        ShiftKind.NIGHT -> nightRgb
        ShiftKind.EVENING -> eveningRgb
        ShiftKind.MORNING -> morningRgb
    }

    internal fun hasAnyEntryInWeek(date: LocalDate): Boolean =
        ShiftRequestsHelper.hasAnyEntryInWeek(context, date, buildCombinedDayMap())

    internal fun buildRequestsSummaryCardView(
        rangeStart: LocalDate,
        rangeEnd: LocalDate,
        combinedMap: Map<LocalDate, CalendarDisplayDay>,
        en: Boolean,
        onRequestClick: ((LocalDate, LocalDate?) -> Unit)? = null
    ): LinearLayout? =
        ShiftSummaryCardsHelper.buildRequestsSummaryCardView(context, rangeStart, rangeEnd, combinedMap, en, onRequestClick)

    internal fun openTargetFromRequest(
        reqStart: LocalDate,
        reqEnd: LocalDate?,
        combinedMap: Map<LocalDate, CalendarDisplayDay>,
        onReturnToParent: () -> Unit
    ) {
        val isMultiDay = reqEnd != null && reqEnd.isAfter(reqStart)
        val hasWeekendSpan = if (reqEnd != null) {
            var cursor = reqStart
            var foundWeekend = false
            while (!cursor.isAfter(reqEnd)) {
                if (cursor.dayOfWeek.value >= 6) {
                    foundWeekend = true
                    break
                }
                cursor = cursor.plusDays(1)
            }
            foundWeekend
        } else {
            reqStart.dayOfWeek.value >= 6
        }
        if (isMultiDay || hasWeekendSpan) {
            showSurroundingDaysListSheet(reqStart, onDismissReturn = onReturnToParent)
            return
        }
        val targetYm = YearMonth.from(reqStart)
        if (targetYm != displayedMonth) {
            displayedMonth = targetYm
            loadMonth(forceNetwork = false, fromSwipe = false)
        }
        val holidayName = if (context.getSharedPreferences("NumeronPrefs", Context.MODE_PRIVATE).getBoolean("show_finnish_holidays", true)) {
            FinnishHolidays.getHolidayName(reqStart, DemoModeHelper.isEnglish(context))
        } else {
            null
        }
        val prefs = context.getSharedPreferences("NumeronPrefs", Context.MODE_PRIVATE)
        val showShortRest = prefs.getBoolean("show_short_rest_warning", true)
        fun resolveDetailsMeta(dayMap: Map<LocalDate, CalendarDisplayDay>): Pair<Long?, DayBalanceInfo?> {
            val restMins = if (showShortRest) computeShortRestMinutes(reqStart, dayMap) else null
            val balInfo = if (PeriodBalanceManager.isEnabled(context) && !DemoModeHelper.isDemoEnabled(context)) {
                val period = resolvePeriodRange(reqStart, resolvePeriodAnchorMonday())
                val availMonths = dayMap.keys.mapTo(LinkedHashSet()) { YearMonth.from(it).toString() }
                PeriodBalanceManager.computePeriodBalance(
                    context = context,
                    periodStart = period.start,
                    periodEnd = period.end,
                    combinedDayMap = dayMap,
                    availableMonths = availMonths
                )?.dayDetails?.get(reqStart)
            } else {
                null
            }
            return restMins to balInfo
        }
        val inMemoryDay = combinedMap[reqStart] ?: getMemoryMonth(targetYm)?.first?.days?.get(reqStart)
        if (inMemoryDay != null) {
            val (restMins, balInfo) = resolveDetailsMeta(combinedMap)
            showDayDetailsDialog(
                date = reqStart,
                dayData = inMemoryDay,
                holidayName = holidayName,
                shortRestMins = restMins,
                dayBalance = balInfo,
                onDismissReturn = onReturnToParent
            )
            return
        }
        scope.launch {
            val loadedDay = withContext(Dispatchers.IO) {
                NumeronApiClient.loadMonthDisplayCache(context, targetYm.year, targetYm.monthValue)?.also { loaded ->
                    val savedAt = NumeronApiClient.getMonthCacheSavedAtMs(context, targetYm.year, targetYm.monthValue)
                    storeMemoryMonth(targetYm, loaded, savedAt)
                }?.days?.get(reqStart)
            }
            val hostAct = context as? Activity
            if (!isAttachedToWindow || (hostAct != null && (hostAct.isFinishing || hostAct.isDestroyed))) {
                return@launch
            }
            val freshCombined = buildCombinedDayMap()
            val (restMins, balInfo) = resolveDetailsMeta(freshCombined)
            showDayDetailsDialog(
                date = reqStart,
                dayData = loadedDay ?: freshCombined[reqStart],
                holidayName = holidayName,
                shortRestMins = restMins,
                dayBalance = balInfo,
                onDismissReturn = onReturnToParent
            )
        }
    }
    override fun onDetachedFromWindow() {
        loadJob?.cancel()
        prefetchJob?.cancel()
        gridContainer.animate().cancel()
        super.onDetachedFromWindow()
    }

    internal fun dp(value: Int): Int = UiStyleHelper.dp(context, value)
}
