package fi.numeron.vuorovahti

import android.annotation.SuppressLint
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.Button
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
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
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.YearMonth
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.time.temporal.TemporalAdjusters
import java.time.temporal.WeekFields
import java.time.ZoneOffset
import java.time.Instant
import org.jsoup.Jsoup
import kotlin.math.abs
import kotlin.math.ceil

class NativeShiftsView(
    private val context: Context,
    private val scope: CoroutineScope,
    private val onOpenRequestSheet: (preselectedDate: LocalDate, preselectedTypeId: Int?, title: String) -> Unit
) : LinearLayout(context) {

    private enum class ShiftKind { MORNING, EVENING, NIGHT }

    private data class PeriodRange(
        val index: Long,
        val start: LocalDate,
        val end: LocalDate
    )

    private data class PeriodStats(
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

    private data class SearchRow(
        val date: LocalDate,
        val title: String,
        val subtitle: String,
        val badgeHex: String
    )

    private class PeriodAccentGroup(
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

    companion object {
        private const val PERIOD_DAYS = 21L
        private val FMT_SHORT_DATE: DateTimeFormatter = DateTimeFormatter.ofPattern("d.M.")
        private val FMT_DATE_SINGLE: DateTimeFormatter = DateTimeFormatter.ofPattern("d.M.yyyy")
        private val FMT_DATE_PADDED: DateTimeFormatter = DateTimeFormatter.ofPattern("dd.MM.yyyy")
        private val FMT_TIME: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm")

        private val FI_MONTHS = arrayOf(
            "Tammikuu", "Helmikuu", "Maaliskuu", "Huhtikuu", "Toukokuu", "Kesäkuu",
            "Heinäkuu", "Elokuu", "Syyskuu", "Lokakuu", "Marraskuu", "Joulukuu"
        )
        private val EN_MONTHS = arrayOf(
            "January", "February", "March", "April", "May", "June",
            "July", "August", "September", "October", "November", "December"
        )
        private val FI_SHORT_MONTHS = arrayOf(
            "Tammi", "Helmi", "Maalis", "Huhti", "Touko", "Kesä",
            "Heinä", "Elo", "Syys", "Loka", "Marras", "Joulu"
        )
        private val EN_SHORT_MONTHS = arrayOf(
            "Jan", "Feb", "Mar", "Apr", "May", "Jun",
            "Jul", "Aug", "Sep", "Oct", "Nov", "Dec"
        )
        private val FI_WEEKDAYS = arrayOf("Ma", "Ti", "Ke", "To", "Pe", "La", "Su")
        private val EN_WEEKDAYS = arrayOf("Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun")
    }

    private var displayedMonth: YearMonth = YearMonth.now()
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
    private var isSyncingCalendarFromShifts: Boolean = false
    private var lastShownChangesFingerprint: String = ""

    private val topLoadingBar: ProgressBar
    private val swipeRefresh: SwipeRefreshLayout
    private val txtMonthTitle: TextView
    private val btnList: ImageButton
    private val btnSearch: ImageButton
    private val btnMore: ImageButton
    private var lastStatusText: String = ""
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

    private fun buildCombinedDayMap(): Map<LocalDate, CalendarDisplayDay> {
        val combined = LinkedHashMap<LocalDate, CalendarDisplayDay>(adjacentDayMap.size + (currentData?.days?.size ?: 0))
        combined.putAll(adjacentDayMap)
        currentData?.days?.let { combined.putAll(it) }
        return combined
    }

    private fun getMemoryMonth(ym: YearMonth): Pair<MonthDisplayData, Long>? =
        synchronized(memoryMonthsLock) { memoryMonths[ym] }

    private fun clearMemoryMonths() {
        synchronized(memoryMonthsLock) { memoryMonths.clear() }
    }

    private fun storeMemoryMonth(ym: YearMonth, data: MonthDisplayData, fetchedAtMs: Long) {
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
        return "$displayedMonth|$en|$isDemo|$themeKey|$tinted|$morningRgb|$highlightOther|$homeUnit|$eveningRgb|$nightRgb|$showPeriods|$showHolidays|$showShortRest|$balanceEnabled|$balVer|$currentMonthLoaded|${adjacentLoadedMonths.size}|$anchor|$openChangesKey|$reqCacheTs|${LocalDate.now()}"
    }

    private fun renderCalendarGridIfChanged(forceRender: Boolean = false) {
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

    private fun loadMonth(forceNetwork: Boolean, fromSwipe: Boolean = false) {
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
                        scope.launch(Dispatchers.IO) {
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

    private data class PeriodNumbering(
        val number: Int,
        val year: Int
    ) {
        val numberText: String get() = number.toString()
    }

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

    private fun resolvePeriodNumbering(periodStart: LocalDate, periodEnd: LocalDate, anchorMonday: LocalDate): PeriodNumbering {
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

    private fun resolvePeriodAnchorMonday(): LocalDate {
        val prefs = context.getSharedPreferences("NumeronPrefs", Context.MODE_PRIVATE)
        val raw = prefs.getString("shift_period_anchor_iso", "2026-12-28").orEmpty().trim()
        val parsed = try {
            LocalDate.parse(raw)
        } catch (_: Exception) {
            LocalDate.of(2026, 12, 28)
        }
        return parsed.with(DayOfWeek.MONDAY)
    }

    private fun resolvePeriodRange(date: LocalDate, anchorMonday: LocalDate): PeriodRange {
        val monday = date.with(DayOfWeek.MONDAY)
        val idx = Math.floorDiv(ChronoUnit.DAYS.between(anchorMonday, monday), PERIOD_DAYS)
        val start = anchorMonday.plusDays(idx * PERIOD_DAYS)
        return PeriodRange(idx, start, start.plusDays(PERIOD_DAYS - 1L))
    }

    private fun classifyShift(shift: CalendarDisplayShift): ShiftKind {
        val crossesMidnight = shift.endMinutes < shift.startMinutes
        return when {
            crossesMidnight || shift.startMinutes >= 20 * 60 || shift.startMinutes < 4 * 60 -> ShiftKind.NIGHT
            shift.startMinutes >= 11 * 60 + 30 -> ShiftKind.EVENING
            else -> ShiftKind.MORNING
        }
    }

    private fun shiftDurationMinutes(shift: CalendarDisplayShift): Int =
        if (shift.endMinutes >= shift.startMinutes) {
            shift.endMinutes - shift.startMinutes
        } else {
            (24 * 60 - shift.startMinutes) + shift.endMinutes
        }

    private fun formatShiftBreakdown(morning: Int, evening: Int, night: Int, en: Boolean): String {
        val parts = mutableListOf<String>()
        if (morning > 0) parts.add(if (en) "$morning morn" else "$morning aamu")
        if (evening > 0) parts.add(if (en) "$evening eve" else "$evening ilta")
        if (night > 0) parts.add(if (en) "$night night" else "$night yö")
        return parts.joinToString(" / ")
    }

    private fun createDialogCloseButton(en: Boolean, onClick: () -> Unit): Button =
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
                    mins += shiftDurationMinutes(shift)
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

    private fun computeShortRestMinutes(
        date: LocalDate,
        combinedMap: Map<LocalDate, CalendarDisplayDay>
    ): Long? {
        val todayShifts = combinedMap[date]?.shifts.orEmpty()
        if (todayShifts.isEmpty()) return null

        val firstToday = todayShifts.minByOrNull { it.startMinutes } ?: return null
        val firstStartDt = LocalDateTime.of(
            date,
            LocalTime.of((firstToday.startMinutes / 60).coerceIn(0, 23), (firstToday.startMinutes % 60).coerceIn(0, 59))
        )

        var latestPrevEnd: LocalDateTime? = null
        val prevDate = date.minusDays(1)
        combinedMap[prevDate]?.shifts?.forEach { prevShift ->
            val endDate = if (prevShift.endMinutes < prevShift.startMinutes) date else prevDate
            val endDt = LocalDateTime.of(
                endDate,
                LocalTime.of((prevShift.endMinutes / 60).coerceIn(0, 23), (prevShift.endMinutes % 60).coerceIn(0, 59))
            )
            if (!endDt.isAfter(firstStartDt) && (latestPrevEnd == null || endDt.isAfter(latestPrevEnd))) {
                latestPrevEnd = endDt
            }
        }

        val prevEnd = latestPrevEnd ?: return null
        val restMins = Duration.between(prevEnd, firstStartDt).toMinutes()
        return if (restMins in 0L..659L) restMins else null
    }

    private fun showMoreActionsSheet() {
        val en = DemoModeHelper.isEnglish(context)
        val altBg = UiStyleHelper.cardAltHex(context)
        val accentHex = UiStyleHelper.accentHex(context)
        val primaryColor = Color.parseColor(UiStyleHelper.textPrimaryHex(context))
        val mutedColor = Color.parseColor(UiStyleHelper.textMutedHex(context))

        val root = LinearLayout(context).apply {
            orientation = VERTICAL
            setPadding(dp(20), dp(4), dp(20), dp(6))
        }

        root.addView(
            TextView(context).apply {
                text = if (en) "CALENDAR ACTIONS" else "KALENTERIN TOIMINNOT"
                setTextColor(Color.parseColor(accentHex))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                setTypeface(null, Typeface.BOLD)
                letterSpacing = 0.06f
            }
        )

        if (lastStatusText.isNotBlank()) {
            root.addView(
                TextView(context).apply {
                    text = lastStatusText
                    setTextColor(mutedColor)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                    setPadding(0, dp(3), 0, dp(12))
                    UiStyleHelper.applyTabularNums(this)
                }
            )
        } else {
            root.addView(View(context), LayoutParams(1, dp(10)))
        }

        val dialog = UiStyleHelper.createBottomSheetDialog(context, root)

        fun addActionRow(label: String, iconRes: Int?, iconTintHex: String, onClick: () -> Unit) {
            val row = LinearLayout(context).apply {
                orientation = HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = UiStyleHelper.rippleHairlineBg(context, altBg, 12f, strokeHex = null)
                setPadding(dp(14), dp(12), dp(12), dp(12))
                setOnClickListener {
                    UiStyleHelper.performTickHaptic(it)
                    dialog.dismiss()
                    onClick()
                }
            }
            if (iconRes != null) {
                row.addView(
                    ImageView(context).apply {
                        setImageDrawable(UiStyleHelper.tintedIconDrawable(context, iconRes, iconTintHex, 18))
                        scaleType = ImageView.ScaleType.CENTER_INSIDE
                    },
                    LayoutParams(dp(20), dp(20)).apply { marginEnd = dp(12) }
                )
            }
            row.addView(
                TextView(context).apply {
                    text = label
                    setTextColor(primaryColor)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f)
                    setTypeface(null, Typeface.BOLD)
                },
                LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f)
            )
            row.addView(
                ImageView(context).apply {
                    setImageDrawable(UiStyleHelper.tintedIconDrawable(context, R.drawable.ic_chevron_small, UiStyleHelper.textMutedHex(context)))
                    scaleType = ImageView.ScaleType.CENTER_INSIDE
                },
                LayoutParams(dp(16), dp(16))
            )
            root.addView(
                row,
                LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                    bottomMargin = dp(8)
                }
            )
        }

        if (!isOnCurrentMonth()) {
            addActionRow(
                label = if (en) "Jump to today" else "Siirry tähän kuukauteen",
                iconRes = R.drawable.ic_nav_shifts,
                iconTintHex = accentHex
            ) {
                jumpToCurrentMonth()
            }
        }

        addActionRow(
            label = if (en) "Refresh month" else "Päivitä kuukausi",
            iconRes = R.drawable.ic_refresh,
            iconTintHex = accentHex
        ) {
            loadMonth(forceNetwork = true, fromSwipe = false)
        }

        addActionRow(
            label = if (en) "Share shifts" else "Jaa työvuorot",
            iconRes = R.drawable.ic_share,
            iconTintHex = UiStyleHelper.textSecondaryHex(context)
        ) {
            openShareMenu()
        }

        root.addView(
            createDialogCloseButton(en) { dialog.dismiss() },
            LayoutParams(LayoutParams.MATCH_PARENT, dp(40)).apply { topMargin = dp(2) }
        )
        dialog.show()
    }

    private fun openShareMenu() {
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

    private fun showPeriodSummaryDialog(
        periodStart: LocalDate,
        periodEnd: LocalDate,
        stats: PeriodStats,
        periodBalance: PeriodBalanceResult?,
        combinedMap: Map<LocalDate, CalendarDisplayDay>,
        onDismissReturn: (() -> Unit)? = null
    ) {
        val en = DemoModeHelper.isEnglish(context)
        val altBg = UiStyleHelper.cardAltHex(context)
        val btnBg = UiStyleHelper.headerCellHex(context)

        val root = LinearLayout(context).apply {
            orientation = VERTICAL
            setPadding(dp(20), dp(4), dp(20), dp(6))
        }

        val pNum = resolvePeriodNumbering(periodStart, periodEnd, resolvePeriodAnchorMonday())
        val fullRange = "${periodStart.format(FMT_DATE_SINGLE)} – ${periodEnd.format(FMT_DATE_SINGLE)}"
        val cardTitleText = if (en) {
            "List ${pNum.number}/${pNum.year} ($fullRange)"
        } else {
            "Lista ${pNum.number}/${pNum.year} ($fullRange)"
        }
        root.addView(
            TextView(context).apply {
                text = if (en) "3-WEEK SHIFT PERIOD" else "3 VIIKON TYÖVUOROLISTA"
                setTextColor(Color.parseColor(UiStyleHelper.accentHex(context)))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                setTypeface(null, Typeface.BOLD)
                letterSpacing = 0.06f
            }
        )
        root.addView(
            TextView(context).apply {
                text = cardTitleText
                setTextColor(Color.parseColor(UiStyleHelper.textPrimaryHex(context)))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 17.5f)
                setTypeface(null, Typeface.BOLD)
                setPadding(0, dp(3), 0, dp(12))
                UiStyleHelper.applyTabularNums(this)
            }
        )

        val summaryBox = LinearLayout(context).apply {
            orientation = VERTICAL
            background = UiStyleHelper.hairlineBg(context, altBg, 14f)
            setPadding(dp(14), dp(12), dp(14), dp(12))
        }

        if (stats.shiftCount > 0) {
            val hoursStr = ScheduleShareHelper.formatHours(stats.totalMinutes, en)
            val word = if (en) {
                if (stats.shiftCount == 1) "shift" else "shifts"
            } else {
                if (stats.shiftCount == 1) "vuoro" else "vuoroa"
            }
            summaryBox.addView(
                TextView(context).apply {
                    text = "${stats.shiftCount} $word  •  $hoursStr h"
                    setTextColor(Color.parseColor(UiStyleHelper.textStrongHex(context)))
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 18f)
                    setTypeface(null, Typeface.BOLD)
                    UiStyleHelper.applyTabularNums(this)
                }
            )
            val breakdown = formatShiftBreakdown(stats.morningCount, stats.eveningCount, stats.nightCount, en)
            if (breakdown.isNotEmpty()) {
                summaryBox.addView(
                    TextView(context).apply {
                        text = breakdown
                        setTextColor(Color.parseColor(UiStyleHelper.textMutedHex(context)))
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
                        setPadding(0, dp(4), 0, 0)
                        UiStyleHelper.applyTabularNums(this)
                    }
                )
            }
        } else {
            summaryBox.addView(
                TextView(context).apply {
                    text = if (en) "No shifts loaded for this period yet" else "Ei ladattuja vuoroja tälle jaksolle"
                    setTextColor(Color.parseColor(UiStyleHelper.textMutedHex(context)))
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
                }
            )
        }
        root.addView(
            summaryBox,
            LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(10)
            }
        )

        val dialog = UiStyleHelper.createBottomSheetDialog(context, root)

        if (PeriodBalanceManager.isEnabled(context) && !DemoModeHelper.isDemoEnabled(context)) {
            val balBox = LinearLayout(context).apply {
                orientation = VERTICAL
                background = UiStyleHelper.hairlineBg(context, altBg, 14f)
                setPadding(dp(14), dp(12), dp(14), dp(12))
            }

            if (periodBalance != null) {
                val planH = PeriodBalanceManager.formatHoursDecimal(periodBalance.plannedMinutes, en)
                val effH = PeriodBalanceManager.formatHoursDecimal(periodBalance.effectiveMinutes, en)
                val diffExact = PeriodBalanceManager.formatSignedExact(periodBalance.diffMinutes, en)
                val diffColor = when {
                    periodBalance.diffMinutes > 0 -> UiStyleHelper.positiveTextHex(context)
                    periodBalance.diffMinutes < 0 -> UiStyleHelper.negativeTextHex(context)
                    else -> UiStyleHelper.textSecondaryHex(context)
                }

                balBox.addView(
                    TextView(context).apply {
                        val frozenTag = if (periodBalance.isFrozenSummary) (if (en) " (archived)" else " (arkistoitu)") else ""
                        text = (if (en) "Period balance: $diffExact" else "Jakson saldo: $diffExact") + frozenTag
                        setTextColor(Color.parseColor(diffColor))
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 15.5f)
                        setTypeface(null, Typeface.BOLD)
                        UiStyleHelper.applyTabularNums(this)
                    }
                )
                val sickNote = if (periodBalance.creditedSickDays > 0) {
                    val sickH = PeriodBalanceManager.formatHoursDecimal(periodBalance.creditedSickMinutes, en)
                    if (en) " (incl. ${periodBalance.creditedSickDays} sick leave credited: $sickH h)"
                    else " (sis. ${periodBalance.creditedSickDays} hyvitetty SL: $sickH h)"
                } else {
                    ""
                }
                balBox.addView(
                    TextView(context).apply {
                        text = if (en) {
                            "Published plan: $planH h  •  Credited total: $effH h$sickNote"
                        } else {
                            "Julkaistu lista: $planH h  •  Hyväksiluettu: $effH h$sickNote"
                        }
                        setTextColor(Color.parseColor(UiStyleHelper.textSecondaryHex(context)))
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                        setPadding(0, dp(4), 0, 0)
                        UiStyleHelper.applyTabularNums(this)
                    }
                )

                val balActions = LinearLayout(context).apply {
                    orientation = HORIZONTAL
                    setPadding(0, dp(10), 0, 0)
                }
                fun showBalanceConfirmDialog(isRemove: Boolean) {
                    val cRoot = LinearLayout(context).apply {
                        orientation = VERTICAL
                        setPadding(dp(20), dp(4), dp(20), dp(6))
                    }
                    cRoot.addView(
                        TextView(context).apply {
                            text = if (isRemove) {
                                if (en) "REMOVE BALANCE TRACKING" else "POISTA SALDOSEURANTA"
                            } else {
                                if (en) "UPDATE COMPARISON HOURS" else "PÄIVITÄ VERTAILUTUNNIT"
                            }
                            setTextColor(
                                Color.parseColor(
                                    if (isRemove) UiStyleHelper.negativeTextHex(context) else UiStyleHelper.accentHex(context)
                                )
                            )
                            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                            setTypeface(null, Typeface.BOLD)
                            letterSpacing = 0.06f
                        }
                    )
                    cRoot.addView(
                        TextView(context).apply {
                            text = if (isRemove) {
                                if (en) {
                                    "Removes saved comparison hours and balance tracking for this list only. Shifts and hours in the calendar remain unchanged."
                                } else {
                                    "Poistaa tallennetut vertailutunnit ja saldoseurannan vain tästä listasta. Kalenterin vuorot ja tunnit säilyvät ennallaan."
                                }
                            } else {
                                if (en) {
                                    "Overwrites saved comparison hours for this list with the currently loaded hours and resets the balance difference to ±0."
                                } else {
                                    "Korvaa tämän listan tallennetut vertailutunnit nyt näkyvillä tunneilla ja nollaa saldon erotuksen (±0)."
                                }
                            }
                            setTextColor(Color.parseColor(UiStyleHelper.textSecondaryHex(context)))
                            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
                            setPadding(0, dp(8), 0, dp(14))
                            UiStyleHelper.applyTabularNums(this)
                        }
                    )
                    val cDialog = UiStyleHelper.createBottomSheetDialog(context, cRoot)
                    val cRow = LinearLayout(context).apply {
                        orientation = HORIZONTAL
                    }
                    val btnConfirm = Button(context).apply {
                        text = if (isRemove) {
                            if (en) "Remove" else "Poista"
                        } else {
                            if (en) "Update" else "Päivitä"
                        }
                        isAllCaps = false
                        setTextColor(Color.WHITE)
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
                        setTypeface(null, Typeface.BOLD)
                        background = if (isRemove) {
                            UiStyleHelper.rippleGradientRoundedBg(context, "#DC2626", "#991B1B", 12f)
                        } else {
                            UiStyleHelper.rippleGradientRoundedBg(context, "#2090D8", "#1675B5", 12f)
                        }
                        setOnClickListener {
                            cDialog.dismiss()
                            if (isRemove) {
                                PeriodBalanceManager.removeBaseline(context, periodStart)
                                dialog.dismiss()
                                renderCalendarGridIfChanged(forceRender = true)
                                Toast.makeText(
                                    context,
                                    if (en) "Period balance cleared" else "Jakson saldoseuranta poistettu",
                                    Toast.LENGTH_SHORT
                                ).show()
                            } else if (PeriodBalanceManager.saveManualBaseline(context, periodStart, periodEnd, combinedMap)) {
                                dialog.dismiss()
                                renderCalendarGridIfChanged(forceRender = true)
                                Toast.makeText(
                                    context,
                                    if (en) "Comparison hours updated" else "Vertailutunnit päivitetty",
                                    Toast.LENGTH_SHORT
                                ).show()
                            }
                        }
                    }
                    val btnCancel = Button(context).apply {
                        text = if (en) "Cancel" else "Peruuta"
                        isAllCaps = false
                        setTextColor(Color.parseColor(UiStyleHelper.textMutedHex(context)))
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
                        background = UiStyleHelper.rippleHairlineBg(context, btnBg, 12f)
                        setOnClickListener { cDialog.dismiss() }
                    }
                    cRow.addView(btnConfirm, LayoutParams(0, dp(42), 1f).apply { marginEnd = dp(8) })
                    cRow.addView(btnCancel, LayoutParams(0, dp(42), 1f))
                    cRoot.addView(cRow)
                    cDialog.show()
                }

                val btnResetBase = Button(context).apply {
                    text = if (en) "Update comparison hours" else "Päivitä vertailutunnit"
                    isAllCaps = false
                    setTextColor(Color.parseColor(UiStyleHelper.accentHex(context)))
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                    setTypeface(null, Typeface.BOLD)
                    background = UiStyleHelper.rippleHairlineBg(context, btnBg, 10f)
                    setPadding(dp(8), dp(4), dp(8), dp(4))
                    minHeight = 0
                    minimumHeight = dp(36)
                    setOnClickListener { showBalanceConfirmDialog(isRemove = false) }
                }
                val btnClearBase = Button(context).apply {
                    val (negBg, negBd, negFg) = UiStyleHelper.negativeColors(context)
                    text = if (en) "Remove tracking" else "Poista seuranta"
                    isAllCaps = false
                    setTextColor(Color.parseColor(negFg))
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                    setTypeface(null, Typeface.BOLD)
                    background = UiStyleHelper.rippleHairlineBg(context, negBg, 10f, "#33F87171", negBd)
                    setPadding(dp(8), dp(4), dp(8), dp(4))
                    minHeight = 0
                    minimumHeight = dp(36)
                    setOnClickListener { showBalanceConfirmDialog(isRemove = true) }
                }
                balActions.addView(btnResetBase, LayoutParams(0, dp(36), 1.3f).apply { marginEnd = dp(8) })
                balActions.addView(btnClearBase, LayoutParams(0, dp(36), 1f))
                balBox.addView(balActions, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
            } else {
                val isFuture = periodStart.isAfter(LocalDate.now())
                balBox.addView(
                    TextView(context).apply {
                        text = if (isFuture) {
                            if (en) "Comparison hours will be saved automatically once the period's shifts are loaded."
                            else "Vertailutunnit tallentuvat automaattisesti, kun listan vuorot on ladattu."
                        } else {
                            if (en) "No original comparison hours are saved for this period. Tracking starts automatically from the next new schedule."
                            else "Tälle jaksolle ei ole tallennettu alkuperäisiä vertailutunteja. Seuranta alkaa automaattisesti seuraavasta uudesta listasta."
                        }
                        setTextColor(Color.parseColor(UiStyleHelper.textMutedHex(context)))
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                    }
                )
                if (stats.shiftCount > 0) {
                    val btnStartNow = Button(context).apply {
                        text = if (en) "Start tracking with these shifts" else "Aloita seuranta näillä vuoroilla"
                        isAllCaps = false
                        setTextColor(Color.parseColor(UiStyleHelper.accentHex(context)))
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                        setTypeface(null, Typeface.BOLD)
                        background = UiStyleHelper.rippleHairlineBg(context, btnBg, 10f)
                        setPadding(dp(10), dp(6), dp(10), dp(6))
                        minHeight = 0
                        minimumHeight = dp(38)
                        setOnClickListener {
                            if (PeriodBalanceManager.saveManualBaseline(context, periodStart, periodEnd, combinedMap)) {
                                dialog.dismiss()
                                renderCalendarGridIfChanged(forceRender = true)
                                Toast.makeText(
                                    context,
                                    if (en) "Comparison hours saved for this period" else "Vertailutunnit tallennettu tälle jaksolle",
                                    Toast.LENGTH_SHORT
                                ).show()
                            }
                        }
                    }
                    balBox.addView(
                        btnStartNow,
                        LayoutParams(LayoutParams.MATCH_PARENT, dp(38)).apply {
                            topMargin = dp(8)
                        }
                    )
                }
            }

            root.addView(
                balBox,
                LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                    bottomMargin = dp(10)
                }
            )
        }

        // SOTE-TES haittatyölisäerittely 3 viikon jaksolta
        val periodAllow = ShiftAllowanceHelper.computeRangeAllowances(periodStart, periodEnd, combinedMap)
        if (periodAllow.shiftCount > 0) {
            val allowBox = buildAllowanceCardView(periodAllow, en)
            root.addView(
                allowBox,
                LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                    bottomMargin = dp(12)
                }
            )
        }

        var navigatingToChild = false
        var returnedToParent = false
        fun returnOnce() {
            if (!returnedToParent && onDismissReturn != null) {
                returnedToParent = true
                onDismissReturn.invoke()
            }
        }
        dialog.setOnDismissListener {
            if (!navigatingToChild) {
                returnOnce()
            }
        }

        val periodReqBox = buildRequestsSummaryCardView(
            rangeStart = periodStart,
            rangeEnd = periodEnd,
            combinedMap = combinedMap,
            en = en,
            onRequestClick = { reqStart, reqEnd ->
                navigatingToChild = true
                dialog.dismiss()
                openTargetFromRequest(reqStart, reqEnd, combinedMap) {
                    showPeriodSummaryDialog(periodStart, periodEnd, stats, periodBalance, combinedMap, onDismissReturn)
                }
            }
        )
        if (periodReqBox != null) {
            root.addView(
                periodReqBox,
                LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                    bottomMargin = dp(12)
                }
            )
        }

        val shareRow = LinearLayout(context).apply {
            orientation = HORIZONTAL
        }
        val btnShareImg = Button(context).apply {
            text = if (en) "Share PNG" else "Jaa kuvana"
            isAllCaps = false
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            setTypeface(null, Typeface.BOLD)
            background = UiStyleHelper.rippleGradientRoundedBg(context, "#2090D8", "#1675B5", 12f)
            UiStyleHelper.attachPressScale(this)
            setOnClickListener {
                dialog.dismiss()
                ScheduleShareHelper.sharePeriodDirectly(context, periodStart, periodEnd, combinedMap, asImage = true)
            }
        }
        val btnShareTxt = Button(context).apply {
            text = if (en) "Share text" else "Jaa tekstinä"
            isAllCaps = false
            setTextColor(Color.parseColor(UiStyleHelper.textSoftHex(context)))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            setTypeface(null, Typeface.BOLD)
            background = UiStyleHelper.rippleHairlineBg(context, btnBg, 12f)
            setOnClickListener {
                dialog.dismiss()
                ScheduleShareHelper.sharePeriodDirectly(context, periodStart, periodEnd, combinedMap, asImage = false)
            }
        }
        shareRow.addView(btnShareImg, LayoutParams(0, dp(44), 1f).apply { marginEnd = dp(8) })
        shareRow.addView(btnShareTxt, LayoutParams(0, dp(44), 1f))
        root.addView(shareRow)

        root.addView(
            createDialogCloseButton(en) {
                navigatingToChild = false
                dialog.dismiss()
            },
            LayoutParams(LayoutParams.MATCH_PARENT, dp(40)).apply {
                topMargin = dp(6)
            }
        )

        dialog.show()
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
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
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
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f)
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
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 9.5f)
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
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f)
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
                .replace(Regex("""^\d{1,2}:\d{2}\s*[–-]\s*\d{1,2}:\d{2}\s+"""), "")
                .replace(Regex("""\s+"""), " ")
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
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 9.5f)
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
                        totalMinutes += shiftDurationMinutes(shift)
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
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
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
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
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
                    val isModifiedShift = date in movedOrModifiedDates
                    val timeLines = "${shift.startText}\n${shift.endText}"
                    val label = when {
                        isOtherLoc && isModifiedShift -> "↗ ~ $timeLines"
                        isOtherLoc -> "↗ $timeLines"
                        isModifiedShift -> "~ $timeLines"
                        else -> timeLines
                    }
                    val baseBadgeBg = UiStyleHelper.shiftBadgeDrawable(context, bgRgb, 6f)
                    val badge = TextView(context).apply {
                        text = label
                        setTextColor(fgColor)
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f)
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
                                setTextSize(TypedValue.COMPLEX_UNIT_SP, 9.5f)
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
                                setTextSize(TypedValue.COMPLEX_UNIT_SP, 8f)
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
                            setTextSize(TypedValue.COMPLEX_UNIT_SP, 9.5f)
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
                            setTextSize(TypedValue.COMPLEX_UNIT_SP, 9.5f)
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
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 8.5f)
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
                            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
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
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 9.5f)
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

    private fun getNewRequestBlockReason(targetDate: LocalDate, en: Boolean): String? {
        val prefs = context.getSharedPreferences("NumeronPrefs", Context.MODE_PRIVATE)
        val rawAnchor = prefs.getString("shift_period_anchor_iso", "2026-12-28").orEmpty().trim()
        val parsedAnchor = try {
            LocalDate.parse(rawAnchor)
        } catch (_: Exception) {
            LocalDate.of(2026, 12, 28)
        }
        val anchorMonday = parsedAnchor.with(DayOfWeek.MONDAY)
        val targetMonday = targetDate.with(DayOfWeek.MONDAY)
        val todayMonday = LocalDate.now().with(DayOfWeek.MONDAY)
        val targetIdx = Math.floorDiv(ChronoUnit.DAYS.between(anchorMonday, targetMonday), PERIOD_DAYS)
        val currentIdx = Math.floorDiv(ChronoUnit.DAYS.between(anchorMonday, todayMonday), PERIOD_DAYS)
        return when {
            targetIdx < currentIdx -> if (en) {
                "You cannot submit requests for a past list"
            } else {
                "Et voi esittää toiveita menneelle listalle"
            }
            targetIdx == currentIdx -> if (en) {
                "You cannot submit requests for the current list"
            } else {
                "Et voi esittää toiveita meneillään olevalle listalle"
            }
            targetIdx == currentIdx + 1L -> if (en) {
                "You cannot submit requests for the next list"
            } else {
                "Et voi esittää toiveita seuraavalle listalle"
            }
            else -> null
        }
    }

    private fun showDayDetailsDialog(
        date: LocalDate,
        dayData: CalendarDisplayDay?,
        holidayName: String?,
        shortRestMins: Long?,
        dayBalance: DayBalanceInfo?,
        onDismissReturn: (() -> Unit)? = null
    ) {
        val en = DemoModeHelper.isEnglish(context)
        val dowStr = (if (en) EN_WEEKDAYS else FI_WEEKDAYS)[date.dayOfWeek.value - 1]
        val dateStr = date.format(FMT_DATE_PADDED)

        val altBg = UiStyleHelper.cardAltHex(context)
        val btnBg = UiStyleHelper.headerCellHex(context)

        val root = LinearLayout(context).apply {
            orientation = VERTICAL
            setPadding(dp(20), dp(4), dp(20), dp(6))
        }

        val titleTv = TextView(context).apply {
            text = "$dowStr $dateStr"
            setTextColor(Color.parseColor(UiStyleHelper.textPrimaryHex(context)))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 19f)
            setTypeface(null, Typeface.BOLD)
            UiStyleHelper.applyTabularNums(this)
        }
        root.addView(titleTv)

        val contentBox = LinearLayout(context).apply {
            orientation = VERTICAL
            setPadding(0, dp(12), 0, dp(10))
        }

        if (shortRestMins != null) {
            val h = shortRestMins / 60L
            val m = shortRestMins % 60L
            val durStr = if (en) {
                if (m > 0L) "${h}h ${m}m" else "${h}h"
            } else {
                if (m > 0L) "$h h $m min" else "$h h"
            }
            contentBox.addView(
                TextView(context).apply {
                    text = if (en) {
                        "Short rest: $durStr since previous shift"
                    } else {
                        "Lyhyt lepoaika: $durStr edellisestä vuorosta"
                    }
                    val (wBg, wBd, wFg) = UiStyleHelper.warningColors(context)
                    setTextColor(Color.parseColor(wFg))
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                    setTypeface(null, Typeface.BOLD)
                    compoundDrawablePadding = dp(7)
                    setCompoundDrawables(
                        UiStyleHelper.tintedIconDrawable(context, R.drawable.ic_warning, UiStyleHelper.warningIconHex(context), 15),
                        null,
                        null,
                        null
                    )
                    background = UiStyleHelper.hairlineBg(context, wBg, 12f, wBd)
                    setPadding(dp(12), dp(9), dp(12), dp(9))
                    UiStyleHelper.applyTabularNums(this)
                },
                LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                    bottomMargin = dp(8)
                }
            )
        }

        if (dayBalance != null) {
            if (dayBalance.isCreditedSick) {
                val credMin = (dayBalance.plannedMinutes - dayBalance.actualMinutes).coerceAtLeast(0)
                val credH = PeriodBalanceManager.formatHoursDecimal(credMin, en)
                val timesPart = if (dayBalance.plannedStartText.isNotEmpty()) {
                    " ${dayBalance.plannedStartText}–${dayBalance.plannedEndText}"
                } else {
                    ""
                }
                contentBox.addView(
                    TextView(context).apply {
                        text = if (en) {
                            "Credited sick leave:$timesPart ($credH h) — no negative balance"
                        } else {
                            "Hyvitetty sairausloma:$timesPart ($credH h) — ei kerrytä miinussaldoa"
                        }
                        val (nBg, nBd, nFg) = UiStyleHelper.negativeColors(context)
                        setTextColor(Color.parseColor(nFg))
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                        setTypeface(null, Typeface.BOLD)
                        background = UiStyleHelper.hairlineBg(context, nBg, 12f, nBd)
                        setPadding(dp(12), dp(9), dp(12), dp(9))
                        UiStyleHelper.applyTabularNums(this)
                    },
                    LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                        bottomMargin = dp(8)
                    }
                )
            } else if (dayBalance.diffMinutes != 0) {
                val diffStr = PeriodBalanceManager.formatSignedExact(dayBalance.diffMinutes, en)
                val planInfo = if (dayBalance.plannedMinutes > 0 && dayBalance.plannedStartText.isNotEmpty()) {
                    if (en) " (plan ${dayBalance.plannedStartText}–${dayBalance.plannedEndText})"
                    else " (alkup. ${dayBalance.plannedStartText}–${dayBalance.plannedEndText})"
                } else if (dayBalance.plannedMinutes == 0) {
                    if (en) " (added shift)" else " (lisävuoro)"
                } else {
                    ""
                }
                val isPos = dayBalance.diffMinutes > 0
                contentBox.addView(
                    TextView(context).apply {
                        val (bBg, bBd, bFg) = if (isPos) UiStyleHelper.positiveColors(context) else UiStyleHelper.negativeColors(context)
                        text = (if (en) "Balance impact: " else "Saldovaikutus: ") + diffStr + planInfo
                        setTextColor(Color.parseColor(bFg))
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                        setTypeface(null, Typeface.BOLD)
                        background = UiStyleHelper.hairlineBg(context, bBg, 12f, bBd)
                        setPadding(dp(12), dp(9), dp(12), dp(9))
                        UiStyleHelper.applyTabularNums(this)
                    },
                    LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                        bottomMargin = dp(8)
                    }
                )
            }
        }

        var hasAny = false
        dayData?.shifts?.forEach { shift ->
            hasAny = true
            val card = LinearLayout(context).apply {
                orientation = VERTICAL
                background = UiStyleHelper.cardCornerAccentBg(
                    context = context,
                    fillHex = altBg,
                    radiusDp = 14f,
                    accentHex = UiStyleHelper.accentHex(context),
                    strong = true
                )
                setPadding(dp(14), dp(12), dp(14), dp(12))
            }
            card.addView(
                TextView(context).apply {
                    text = "${shift.startText} – ${shift.endText}"
                    setTextColor(Color.parseColor(UiStyleHelper.accentHex(context)))
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 17f)
                    setTypeface(null, Typeface.BOLD)
                    UiStyleHelper.applyTabularNums(this)
                }
            )
            val cleanLoc = shift.location.replace(Regex("^\\d+\\s*"), "").trim()
            if (cleanLoc.isNotEmpty()) {
                card.addView(
                    TextView(context).apply {
                        text = cleanLoc
                        setTextColor(Color.parseColor(UiStyleHelper.textPrimaryHex(context)))
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f)
                        setTypeface(null, Typeface.BOLD)
                        setPadding(0, dp(3), 0, 0)
                    }
                )
            }
            val sub = listOf(shift.shiftName, shift.role).filter { it.isNotBlank() }.joinToString(" • ")
            if (sub.isNotEmpty()) {
                card.addView(
                    TextView(context).apply {
                        text = sub
                        setTextColor(Color.parseColor(UiStyleHelper.textMutedHex(context)))
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                        setPadding(0, dp(2), 0, 0)
                    }
                )
            }
            contentBox.addView(
                card,
                LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                    bottomMargin = dp(8)
                }
            )
        }

        dayData?.absences?.forEach { absItem ->
            hasAny = true
            val borderHex = when (absItem.kind) {
                "vacation" -> "#5522C55E"
                "sick" -> "#55F87171"
                else -> "#4464748B"
            }
            val tv = TextView(context).apply {
                text = absItem.title
                setTextColor(Color.parseColor(UiStyleHelper.textPrimaryHex(context)))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                setTypeface(null, Typeface.BOLD)
                background = UiStyleHelper.hairlineBg(context, altBg, 12f, borderHex)
                setPadding(dp(12), dp(10), dp(12), dp(10))
            }
            contentBox.addView(
                tv,
                LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                    bottomMargin = dp(8)
                }
            )
        }

        if (holidayName != null) {
            contentBox.addView(
                TextView(context).apply {
                    val (hBg, hBd, hFg) = UiStyleHelper.negativeColors(context)
                    text = holidayName
                    setTextColor(Color.parseColor(hFg))
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
                    setTypeface(null, Typeface.BOLD)
                    background = UiStyleHelper.hairlineBg(context, hBg, 12f, hBd)
                    setPadding(dp(12), dp(9), dp(12), dp(9))
                },
                LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                    bottomMargin = dp(8)
                }
            )
        }

        val mergedDayRequests = ShiftRequestsHelper.mergeRequestsForDate(
            date = date,
            displayRequests = dayData?.requests.orEmpty(),
            cachedRequests = ShiftRequestsHelper.loadDistinctUserRequests(context)
        )
        mergedDayRequests.forEach { (reqTitle, matchedReq) ->
            hasAny = true
            val statusText = ShiftRequestsHelper.resolveStatusLabel(matchedReq, en)
            val timeRangeText = ShiftRequestsHelper.formatTimeRange(matchedReq)
            val prefix = if (en) "My request: " else "Oma toive: "
            val displayText = if (statusText.isNotEmpty()) {
                "$prefix$reqTitle$timeRangeText • $statusText"
            } else {
                "$prefix$reqTitle$timeRangeText"
            }
            val (rBg, rBd, rFg) = when {
                matchedReq == null -> UiStyleHelper.requestColors(context)
                matchedReq.statusCode == 50 -> UiStyleHelper.positiveColors(context)
                matchedReq.statusCode == 40 -> UiStyleHelper.warningColors(context)
                matchedReq.statusCode == 80 -> UiStyleHelper.negativeColors(context)
                else -> UiStyleHelper.infoColors(context)
            }
            val tv = TextView(context).apply {
                text = displayText
                setTextColor(Color.parseColor(rFg))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
                setTypeface(null, Typeface.BOLD)
                background = UiStyleHelper.hairlineBg(context, rBg, 12f, rBd)
                setPadding(dp(12), dp(10), dp(12), dp(10))
                UiStyleHelper.applyTabularNums(this)
            }
            contentBox.addView(
                tv,
                LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                    bottomMargin = dp(8)
                }
            )
        }
        if (!hasAny) {
            contentBox.addView(
                TextView(context).apply {
                    text = if (en) "No scheduled shifts" else "Ei merkittyjä vuoroja"
                    setTextColor(Color.parseColor(UiStyleHelper.textMutedHex(context)))
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                    setPadding(dp(2), dp(2), dp(2), dp(4))
                }
            )
        }

        val (cBg, cBd, cFg) = UiStyleHelper.commentColors(context)
        val commentTv = TextView(context).apply {
            setTextColor(Color.parseColor(cFg))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            background = UiStyleHelper.hairlineBg(context, cBg, 12f, cBd)
            setPadding(dp(12), dp(9), dp(12), dp(9))
            visibility = if (dayData?.hasCommentCircle == true && !DemoModeHelper.isDemoEnabled(context)) View.VISIBLE else View.GONE
            text = if (en) "Loading shift comment..." else "Haetaan vuorokommenttia..."
        }
        contentBox.addView(
            commentTv,
            LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(8)
            }
        )

        val otherRequestsBox = LinearLayout(context).apply {
            orientation = VERTICAL
            background = UiStyleHelper.cardCornerAccentBg(
                context = context,
                fillHex = altBg,
                radiusDp = 14f,
                accentHex = UiStyleHelper.accentHex(context),
                strong = false
            )
            setPadding(dp(12), dp(10), dp(12), dp(10))
            visibility = View.GONE
        }
        contentBox.addView(
            otherRequestsBox,
            LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(8)
            }
        )

        val dayChanges = if (!DemoModeHelper.isDemoEnabled(context)) {
            val sysZone = ZoneId.systemDefault()
            CalendarChangeTracker.getLastChanges(context).filter { ch ->
                val zone = if (ch.isAllDay) ZoneOffset.UTC else sysZone
                val sDate = Instant.ofEpochMilli(ch.startMs).atZone(zone).toLocalDate()
                val eDateRaw = Instant.ofEpochMilli(ch.endMs).atZone(zone).toLocalDate()
                val eDate = if (ch.isAllDay && eDateRaw.isAfter(sDate)) eDateRaw.minusDays(1) else eDateRaw
                val onNewSpan = !date.isBefore(sDate) && !date.isAfter(eDate)
                val onOldDate = ch.prevStartMs?.let { pStart ->
                    date == Instant.ofEpochMilli(pStart).atZone(zone).toLocalDate()
                } == true
                onNewSpan || onOldDate
            }
        } else {
            emptyList()
        }

        if (dayChanges.isNotEmpty()) {
            val (iBg, iBd, iFgHex) = UiStyleHelper.infoColors(context)
            val chCard = LinearLayout(context).apply {
                orientation = VERTICAL
                background = UiStyleHelper.hairlineBg(context, iBg, 12f, iBd)
                setPadding(dp(12), dp(10), dp(12), dp(10))
            }
            chCard.addView(
                TextView(context).apply {
                    text = if (en) "CALENDAR SYNC CHANGES" else "KALENTERISYNKRONOINNIN MUUTOKSET"
                    setTextColor(Color.parseColor(iFgHex))
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                    setTypeface(null, Typeface.BOLD)
                    letterSpacing = 0.05f
                }
            )
            for (ch in dayChanges) {
                val baseDisplay = CalendarChangeTracker.formatChangeDisplay(ch, en)
                val extraMoveInfo = if (!ch.isAllDay && ch.prevStartMs != null && ch.prevEndMs != null) {
                    val zone = ZoneId.systemDefault()
                    val oldStart = Instant.ofEpochMilli(ch.prevStartMs).atZone(zone).toLocalDateTime()
                    val oldEnd = Instant.ofEpochMilli(ch.prevEndMs).atZone(zone).toLocalDateTime()
                    val newStart = Instant.ofEpochMilli(ch.startMs).atZone(zone).toLocalDateTime()
                    val newEnd = Instant.ofEpochMilli(ch.endMs).atZone(zone).toLocalDateTime()
                    if (oldStart.toLocalDate() != newStart.toLocalDate() || oldEnd.toLocalDate() != newEnd.toLocalDate()) {
                        val oldStr = "${oldStart.format(FMT_DATE_PADDED)} ${oldStart.format(FMT_TIME)}–${oldEnd.format(FMT_TIME)}"
                        val newStr = "${newStart.format(FMT_DATE_PADDED)} ${newStart.format(FMT_TIME)}–${newEnd.format(FMT_TIME)}"
                        if (en) "Moved: $oldStr → $newStr" else "Siirtynyt: $oldStr → $newStr"
                    } else {
                        null
                    }
                } else {
                    null
                }
                val fullDisplay = if (extraMoveInfo != null && extraMoveInfo !in baseDisplay) {
                    "$baseDisplay\n$extraMoveInfo"
                } else {
                    baseDisplay
                }
                chCard.addView(
                    TextView(context).apply {
                        text = fullDisplay
                        setTextColor(Color.parseColor(UiStyleHelper.textPrimaryHex(context)))
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                        setPadding(0, dp(4), 0, 0)
                        UiStyleHelper.applyTabularNums(this)
                    }
                )
            }
            contentBox.addView(
                chCard,
                LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                    bottomMargin = dp(8)
                }
            )
        }

        root.addView(contentBox)

        val dialog = UiStyleHelper.createBottomSheetDialog(context, root)

        if (dayChanges.isNotEmpty()) {
            val btnManageChanges = Button(context).apply {
                text = if (en) "Manage changes" else "Hallitse muutoksia"
                isAllCaps = false
                setTextColor(Color.parseColor(UiStyleHelper.accentHex(context)))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
                setTypeface(null, Typeface.BOLD)
                background = UiStyleHelper.rippleHairlineBg(context, btnBg, 12f)
                setOnClickListener {
                    UiStyleHelper.performTickHaptic(it)
                    dialog.dismiss()
                    CalendarChangeTracker.showManageChangesDialog(context) {
                        renderCalendarGridIfChanged(forceRender = true)
                    }
                }
            }
            root.addView(
                btnManageChanges,
                LayoutParams(LayoutParams.MATCH_PARENT, dp(42)).apply {
                    bottomMargin = dp(6)
                }
            )
        }

        if (!DemoModeHelper.isDemoEnabled(context)) {
            val baseUrl = UrlNormalizer.getSavedBaseUrl(context)

            val requestBlockReason = getNewRequestBlockReason(date, en)
            val isRequestDayAllowed = (requestBlockReason == null)
            val btnAddReq = Button(context).apply {
                text = if (en) "Add Request" else "Lisää toive"
                isAllCaps = false
                setTextColor(Color.WHITE)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                setTypeface(null, Typeface.BOLD)
                background = UiStyleHelper.rippleGradientRoundedBg(context, "#2090D8", "#1675B5", 12f)
                compoundDrawablePadding = dp(5)
                setCompoundDrawables(
                    UiStyleHelper.tintedIconDrawable(context, R.drawable.ic_plus, "#FFFFFF", 15),
                    null,
                    null,
                    null
                )
                alpha = if (isRequestDayAllowed) 1f else 0.38f
                if (isRequestDayAllowed) {
                    UiStyleHelper.attachPressScale(this)
                }
                setOnClickListener {
                    if (!isRequestDayAllowed) {
                        Toast.makeText(context, requestBlockReason, Toast.LENGTH_SHORT).show()
                        return@setOnClickListener
                    }
                    dialog.dismiss()
                    if (baseUrl.isNotBlank()) {
                        onOpenRequestSheet(
                            date,
                            null,
                            if (en) "New request ($dateStr)" else "Uusi toive ($dateStr)"
                        )
                    }
                }
            }
            val btnShowDay = Button(context).apply {
            text = if (en) "Show week" else "Näytä viikko"
            isAllCaps = false
            setTextColor(Color.parseColor(UiStyleHelper.textSoftHex(context)))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            setTypeface(null, Typeface.BOLD)
            background = UiStyleHelper.rippleHairlineBg(context, btnBg, 12f)
            setOnClickListener {
                UiStyleHelper.performTickHaptic(it)
                dialog.dismiss()
                showSurroundingDaysListSheet(date)
            }
        }
        val dayActionRow = LinearLayout(context).apply {
            orientation = HORIZONTAL
        }
        dayActionRow.addView(btnAddReq, LayoutParams(0, dp(44), 1f).apply { marginEnd = dp(8) })
        dayActionRow.addView(btnShowDay, LayoutParams(0, dp(44), 1f))
        root.addView(dayActionRow, LayoutParams(LayoutParams.MATCH_PARENT, dp(44)))

            if (baseUrl.isNotBlank()) {
                scope.launch {
                    val details = withContext(Dispatchers.IO) {
                        val cookies = SessionCookieStore.getCookieHeader(context, baseUrl)
                        NumeronParser.fetchDayDetails(baseUrl, cookies, date)
                    }
                    if (!dialog.isShowing) return@launch
                    if (details != null) {
                        if (details.comments.isNotEmpty()) {
                            commentTv.text = (if (en) "Note: " else "Huomio: ") + details.comments.joinToString("\n")
                            commentTv.visibility = View.VISIBLE
                        } else {
                            commentTv.visibility = View.GONE
                        }

                        val showOtherRequests = !date.isBefore(LocalDate.now()) && !hasAnyEntryInWeek(date)
                        if (showOtherRequests && details.otherRequests.isNotEmpty()) {
                            otherRequestsBox.removeAllViews()
                            val headerLabel = details.otherDepartmentTitle.ifEmpty {
                                if (en) "OTHER EMPLOYEES' REQUESTS" else "MUIDEN ESITTÄMÄT TOIVEET"
                            }
                            otherRequestsBox.addView(
                                TextView(context).apply {
                                    text = headerLabel
                                    setTextColor(Color.parseColor(UiStyleHelper.accentHex(context)))
                                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                                    setTypeface(null, Typeface.BOLD)
                                    setPadding(0, 0, 0, dp(6))
                                }
                            )
                            val (rBg, rBd, rFg) = UiStyleHelper.requestColors(context)
                            for (oReq in details.otherRequests) {
                                val row = LinearLayout(context).apply {
                                    orientation = HORIZONTAL
                                    gravity = Gravity.CENTER_VERTICAL
                                    background = UiStyleHelper.rippleHairlineBg(context, rBg, 10f, strokeHex = rBd)
                                    setPadding(dp(10), dp(8), dp(10), dp(8))
                                    setOnClickListener {
                                        UiStyleHelper.performTickHaptic(it)
                                        dialog.dismiss()
                                        onOpenRequestSheet(date, oReq.requestTypeId, oReq.typeName)
                                    }
                                }
                                row.addView(
                                    TextView(context).apply {
                                        text = oReq.typeName
                                        setTextColor(Color.parseColor(rFg))
                                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                                        setTypeface(null, Typeface.BOLD)
                                    },
                                    LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f)
                                )
                                row.addView(
                                    TextView(context).apply {
                                        text = oReq.count.toString()
                                        setTextColor(Color.parseColor(rFg))
                                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                                        setTypeface(null, Typeface.BOLD)
                                        setPadding(dp(8), dp(2), dp(8), dp(2))
                                        UiStyleHelper.applyTabularNums(this)
                                    }
                                )
                                otherRequestsBox.addView(
                                    row,
                                    LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                                        bottomMargin = dp(4)
                                    }
                                )
                            }
                            otherRequestsBox.visibility = View.VISIBLE
                        } else {
                            otherRequestsBox.visibility = View.GONE
                        }
                    } else {
                        commentTv.visibility = View.GONE
                        otherRequestsBox.visibility = View.GONE
                    }
                }
            }
        }

        var returnedToParent = false
        dialog.setOnDismissListener {
            if (!returnedToParent && onDismissReturn != null) {
                returnedToParent = true
                onDismissReturn.invoke()
            }
        }

        root.addView(
            createDialogCloseButton(en) {
                dialog.dismiss()
            },
            LayoutParams(LayoutParams.MATCH_PARENT, dp(40)).apply {
                topMargin = dp(6)
            }
        )

        dialog.show()
    }

    private fun showMonthJumpDialog() {
        val en = DemoModeHelper.isEnglish(context)
        val shortNames = if (en) EN_SHORT_MONTHS else FI_SHORT_MONTHS
        var selectedYear = displayedMonth.year
        val realNow = YearMonth.now()
        val altBg = UiStyleHelper.cardAltHex(context)
        val btnBg = UiStyleHelper.headerCellHex(context)

        val root = LinearLayout(context).apply {
            orientation = VERTICAL
            setPadding(dp(20), dp(4), dp(20), dp(6))
        }

        root.addView(
            TextView(context).apply {
                text = if (en) "JUMP TO MONTH & YEAR" else "SIIRRY KUUKAUTEEN JA VUOTEEN"
                setTextColor(Color.parseColor(UiStyleHelper.accentHex(context)))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                setTypeface(null, Typeface.BOLD)
                letterSpacing = 0.06f
                gravity = Gravity.CENTER
                setPadding(0, 0, 0, dp(12))
            }
        )

        val yearRow = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = UiStyleHelper.hairlineBg(context, altBg, 14f)
            setPadding(dp(8), dp(6), dp(8), dp(6))
        }

        val yearLabel = TextView(context).apply {
            text = selectedYear.toString()
            setTextColor(Color.parseColor(UiStyleHelper.textPrimaryHex(context)))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 18f)
            setTypeface(null, Typeface.BOLD)
            gravity = Gravity.CENTER
            UiStyleHelper.applyTabularNums(this)
        }

        val gridHost = LinearLayout(context).apply {
            orientation = VERTICAL
            setPadding(0, dp(12), 0, dp(12))
        }

        val dialog = UiStyleHelper.createBottomSheetDialog(context, root)

        fun renderMonths() {
            yearLabel.text = selectedYear.toString()
            gridHost.removeAllViews()
            for (r in 0..3) {
                val mRow = LinearLayout(context).apply {
                    orientation = HORIZONTAL
                }
                for (c in 0..2) {
                    val mVal = r * 3 + c + 1
                    val isSelected = (selectedYear == displayedMonth.year && mVal == displayedMonth.monthValue)
                    val isCurrent = (selectedYear == realNow.year && mVal == realNow.monthValue)
                    val btn = Button(context).apply {
                        text = shortNames[mVal - 1]
                        isAllCaps = false
                        setTextColor(if (isSelected) Color.WHITE else Color.parseColor(UiStyleHelper.textSoftHex(context)))
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
                        setTypeface(null, Typeface.BOLD)
                        background = if (isSelected) {
                            UiStyleHelper.rippleGradientRoundedBg(context, "#2090D8", "#1675B5", 10f)
                        } else if (isCurrent) {
                            UiStyleHelper.rippleHairlineBg(context, altBg, 10f, strokeHex = UiStyleHelper.accentHex(context))
                        } else {
                            UiStyleHelper.rippleHairlineBg(context, altBg, 10f, strokeHex = null)
                        }
                        setOnClickListener {
                            dialog.dismiss()
                            displayedMonth = YearMonth.of(selectedYear, mVal)
                            loadMonth(forceNetwork = false, fromSwipe = false)
                        }
                    }
                    mRow.addView(
                        btn,
                        LayoutParams(0, dp(42), 1f).apply {
                            setMargins(dp(3), dp(3), dp(3), dp(3))
                        }
                    )
                }
                gridHost.addView(mRow, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
            }
        }

        val btnPrevYear = ImageButton(context).apply {
            setImageDrawable(UiStyleHelper.tintedIconDrawable(context, R.drawable.ic_chevron_left, UiStyleHelper.accentHex(context)))
            scaleType = ImageView.ScaleType.CENTER
            background = UiStyleHelper.rippleHairlineBg(context, btnBg, 10f, strokeHex = null)
            setOnClickListener {
                selectedYear -= 1
                renderMonths()
            }
        }
        val btnNextYear = ImageButton(context).apply {
            setImageDrawable(UiStyleHelper.tintedIconDrawable(context, R.drawable.ic_chevron_right, UiStyleHelper.accentHex(context)))
            scaleType = ImageView.ScaleType.CENTER
            background = UiStyleHelper.rippleHairlineBg(context, btnBg, 10f, strokeHex = null)
            setOnClickListener {
                selectedYear += 1
                renderMonths()
            }
        }

        yearRow.addView(btnPrevYear, LayoutParams(dp(42), dp(38)))
        yearRow.addView(yearLabel, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
        yearRow.addView(btnNextYear, LayoutParams(dp(42), dp(38)))

        root.addView(yearRow)
        root.addView(gridHost)

        val footer = LinearLayout(context).apply {
            orientation = HORIZONTAL
        }
        val btnNow = Button(context).apply {
            text = if (en) "Current month" else "Nykyinen kuukausi"
            isAllCaps = false
            setTextColor(Color.parseColor(UiStyleHelper.accentHex(context)))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            setTypeface(null, Typeface.BOLD)
            background = UiStyleHelper.rippleHairlineBg(context, btnBg, 12f)
            setOnClickListener {
                dialog.dismiss()
                jumpToCurrentMonth()
            }
        }
        val btnCancel = Button(context).apply {
            text = if (en) "Cancel" else "Peruuta"
            isAllCaps = false
            setTextColor(Color.parseColor(UiStyleHelper.textMutedHex(context)))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            background = UiStyleHelper.rippleTransparentBg(context, 12f)
            setOnClickListener { dialog.dismiss() }
        }
        footer.addView(btnNow, LayoutParams(0, dp(42), 1f).apply { marginEnd = dp(8) })
        footer.addView(btnCancel, LayoutParams(0, dp(42), 1f))
        root.addView(footer)

        renderMonths()
        dialog.show()
    }

    private fun buildAllowanceCardView(summary: ShiftAllowanceSummary, en: Boolean): LinearLayout =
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

    private fun showShiftSearchSheet() {
        val en = DemoModeHelper.isEnglish(context)
        val altBg = UiStyleHelper.cardAltHex(context)
        val chipBg = UiStyleHelper.headerCellHex(context)

        val root = LinearLayout(context).apply {
            orientation = VERTICAL
            setPadding(dp(20), dp(4), dp(20), dp(6))
        }
        root.addView(
            TextView(context).apply {
                text = if (en) "QUICK SHIFT & FREE WEEKEND FINDER" else "VUOROJEN JA VAPAAVIIKONLOPPUJEN HAKU"
                setTextColor(Color.parseColor(UiStyleHelper.accentHex(context)))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                setTypeface(null, Typeface.BOLD)
                letterSpacing = 0.06f
                setPadding(0, 0, 0, dp(10))
            }
        )

        val filterRow = LinearLayout(context).apply { orientation = HORIZONTAL }
        val filterScroll = HorizontalScrollView(context).apply {
            isHorizontalScrollBarEnabled = false
            addView(filterRow)
        }
        root.addView(
            filterScroll,
            LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(10)
            }
        )

        val resultsHost = LinearLayout(context).apply { orientation = VERTICAL }
        resultsHost.addView(
            TextView(context).apply {
                text = if (en) "Searching cached months…" else "Haetaan ladatuista kuukausista…"
                setTextColor(Color.parseColor(UiStyleHelper.textMutedHex(context)))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                setPadding(dp(4), dp(12), dp(4), dp(12))
            }
        )
        root.addView(resultsHost, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

        val dialog = UiStyleHelper.createBottomSheetDialog(context, root)

        root.addView(
            createDialogCloseButton(en) { dialog.dismiss() },
            LayoutParams(LayoutParams.MATCH_PARENT, dp(40)).apply { topMargin = dp(6) }
        )

        var selectedFilter = "FREE_WEEKENDS"
        val filterDefs = listOf(
            "FREE_WEEKENDS" to (if (en) "Free weekends" else "Vapaat vkl"),
            "MORNING" to (if (en) "Morning" else "Aamut"),
            "EVENING" to (if (en) "Evening" else "Illat"),
            "NIGHT" to (if (en) "Night" else "Yöt"),
            "LEAVES" to (if (en) "Leaves" else "Lomat")
        )
        val filterButtons = mutableMapOf<String, Button>()
        var loadedDaysMap: Map<LocalDate, CalendarDisplayDay> = emptyMap()
        var loadedYearMonths: Set<YearMonth> = emptySet()
        var maxKnownDate: LocalDate = LocalDate.now()

        fun jumpToDate(targetDate: LocalDate) {
            dialog.dismiss()
            val targetYm = YearMonth.from(targetDate)
            if (displayedMonth != targetYm) {
                displayedMonth = targetYm
                loadMonth(forceNetwork = false, fromSwipe = false)
            }
            val prefs = context.getSharedPreferences("NumeronPrefs", Context.MODE_PRIVATE)
            val dayData = loadedDaysMap[targetDate]
            val holiday = if (prefs.getBoolean("show_finnish_holidays", true)) {
                FinnishHolidays.getHolidayName(targetDate, en)
            } else null
            val shortRestMins = if (prefs.getBoolean("show_short_rest_warning", true)) {
                computeShortRestMinutes(targetDate, loadedDaysMap)
            } else null
            val dayBalance = if (PeriodBalanceManager.isEnabled(context) && !DemoModeHelper.isDemoEnabled(context)) {
                val period = resolvePeriodRange(targetDate, resolvePeriodAnchorMonday())
                val available = loadedYearMonths.mapTo(LinkedHashSet()) { it.toString() }
                PeriodBalanceManager.computePeriodBalance(
                    context = context,
                    periodStart = period.start,
                    periodEnd = period.end,
                    combinedDayMap = loadedDaysMap,
                    availableMonths = available
                )?.dayDetails?.get(targetDate)
            } else null
            postDelayed({
                if (isAttachedToWindow) {
                    showDayDetailsDialog(targetDate, dayData, holiday, shortRestMins, dayBalance)
                }
            }, 140L)
        }

        fun renderFilterResults() {
            for ((k, b) in filterButtons) {
                val active = (k == selectedFilter)
                b.background = if (active) {
                    UiStyleHelper.rippleHairlineBg(context, "#1982C4", 99f, "#44FFFFFF", strokeHex = null)
                } else {
                    UiStyleHelper.rippleHairlineBg(context, chipBg, 99f, strokeHex = null)
                }
                b.setTextColor(if (active) Color.WHITE else Color.parseColor(UiStyleHelper.textSecondaryHex(context)))
            }

            resultsHost.removeAllViews()
            val today = LocalDate.now()
            val rows = mutableListOf<SearchRow>()

            fun cleanSearchAbsenceTitle(raw: String): String {
                val trimmed = raw.trim()
                return if (trimmed.startsWith("vuosiloma, ennalta tiedetty", ignoreCase = true)) {
                    "Vuosiloma"
                } else {
                    trimmed
                }
            }

            if (selectedFilter == "FREE_WEEKENDS") {
                val anchorMonday = resolvePeriodAnchorMonday()
                val scheduledPeriodIndices = HashSet<Long>()
                var maxScheduledPeriodEnd: LocalDate? = null
                for ((d, day) in loadedDaysMap) {
                    if (day.shifts.isNotEmpty()) {
                        val period = resolvePeriodRange(d, anchorMonday)
                        scheduledPeriodIndices.add(period.index)
                        if (maxScheduledPeriodEnd == null || period.end.isAfter(maxScheduledPeriodEnd)) {
                            maxScheduledPeriodEnd = period.end
                        }
                    }
                }
                val limitDate = maxScheduledPeriodEnd
                var sat = today.with(TemporalAdjusters.nextOrSame(DayOfWeek.SATURDAY))
                while (limitDate != null && !sat.isAfter(limitDate) && !sat.isAfter(maxKnownDate) && rows.size < 10) {
                    val sun = sat.plusDays(1)
                    val periodIdx = resolvePeriodRange(sat, anchorMonday).index
                    if (periodIdx in scheduledPeriodIndices &&
                        YearMonth.from(sat) in loadedYearMonths &&
                        YearMonth.from(sun) in loadedYearMonths
                    ) {
                        val satShifts = loadedDaysMap[sat]?.shifts.orEmpty()
                        val sunShifts = loadedDaysMap[sun]?.shifts.orEmpty()
                        if (satShifts.isEmpty() && sunShifts.isEmpty()) {
                            val wk = sat.get(WeekFields.ISO.weekOfWeekBasedYear())
                            val absNote = (loadedDaysMap[sat]?.absences.orEmpty() + loadedDaysMap[sun]?.absences.orEmpty())
                                .map { cleanSearchAbsenceTitle(it.title) }
                                .distinct()
                                .joinToString(", ")
                            val sub = if (absNote.isNotEmpty()) {
                                (if (en) "Wk $wk • $absNote" else "Vko $wk • $absNote")
                            } else {
                                if (en) "Wk $wk • Sat & Sun off" else "Vko $wk • La & Su vapaana"
                            }
                            rows.add(SearchRow(sat, "${sat.format(FMT_SHORT_DATE)}–${sun.format(FMT_DATE_SINGLE)}", sub, "#22C55E"))
                        }
                    }
                    sat = sat.plusWeeks(1)
                }
            } else if (selectedFilter == "LEAVES") {
                val datesByKey = LinkedHashMap<Pair<String, String>, Pair<String, MutableSet<LocalDate>>>()
                for ((d, day) in loadedDaysMap) {
                    for (a in day.absences) {
                        val cleanTitle = cleanSearchAbsenceTitle(a.title)
                        val key = a.kind to cleanTitle.lowercase()
                        val entry = datesByKey.getOrPut(key) { cleanTitle to mutableSetOf() }
                        entry.second.add(d)
                    }
                }
                val spans = mutableListOf<Triple<LocalDate, LocalDate, Pair<String, String>>>()
                for ((key, pair) in datesByKey) {
                    val (displayTitle, dateSet) = pair
                    val sorted = dateSet.sorted()
                    if (sorted.isEmpty()) continue
                    var runStart = sorted[0]
                    var runEnd = sorted[0]
                    for (i in 1 until sorted.size) {
                        val cur = sorted[i]
                        if (cur == runEnd.plusDays(1)) {
                            runEnd = cur
                        } else {
                            if (!runEnd.isBefore(today)) {
                                spans.add(Triple(runStart, runEnd, displayTitle to key.first))
                            }
                            runStart = cur
                            runEnd = cur
                        }
                    }
                    if (!runEnd.isBefore(today)) {
                        spans.add(Triple(runStart, runEnd, displayTitle to key.first))
                    }
                }
                spans.sortBy { it.first }
                for ((sDate, eDate, info) in spans.take(14)) {
                    val (displayTitle, kind) = info
                    val dowStart = (if (en) EN_WEEKDAYS else FI_WEEKDAYS)[sDate.dayOfWeek.value - 1]
                    val dowEnd = (if (en) EN_WEEKDAYS else FI_WEEKDAYS)[eDate.dayOfWeek.value - 1]
                    val rangeTitle = if (sDate == eDate) {
                        "$dowStart ${sDate.format(FMT_DATE_SINGLE)}"
                    } else {
                        "$dowStart ${sDate.format(FMT_SHORT_DATE)} – $dowEnd ${eDate.format(FMT_SHORT_DATE)}"
                    }
                    val targetJump = if (sDate.isBefore(today)) today else sDate
                    rows.add(
                        SearchRow(
                            targetJump,
                            rangeTitle,
                            displayTitle,
                            if (kind == "sick") "#EF4444" else "#22C55E"
                        )
                    )
                }
            } else {
                val sortedDates = loadedDaysMap.keys.filter { !it.isBefore(today) }.sorted()
                for (d in sortedDates) {
                    if (rows.size >= 14) break
                    val day = loadedDaysMap[d] ?: continue
                    val dow = (if (en) EN_WEEKDAYS else FI_WEEKDAYS)[d.dayOfWeek.value - 1]
                    for (s in day.shifts) {
                        val kind = classifyShift(s)
                        if (kind.name == selectedFilter) {
                            val col = when (kind) {
                                ShiftKind.NIGHT -> "#A855F7"
                                ShiftKind.EVENING -> "#F59E0B"
                                ShiftKind.MORNING -> "#22C55E"
                            }
                            val loc = s.location.takeIf { it.isNotBlank() }?.let { " • $it" }.orEmpty()
                            rows.add(SearchRow(d, "$dow ${d.format(FMT_DATE_SINGLE)}", "${s.startText}–${s.endText}$loc", col))
                        }
                    }
                }
            }

            if (rows.isEmpty()) {
                resultsHost.addView(
                    TextView(context).apply {
                        text = if (en) {
                            "No matches found in loaded months. Browse forward in the calendar to load future schedules."
                        } else {
                            "Ei osumia ladatuista kuukausista. Selaa kalenteria eteenpäin ladataksesi tulevia listoja."
                        }
                        setTextColor(Color.parseColor(UiStyleHelper.textMutedHex(context)))
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                        setPadding(dp(4), dp(12), dp(4), dp(12))
                    }
                )
                return
            }

            for (r in rows) {
                val itemView = LinearLayout(context).apply {
                    orientation = HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    background = UiStyleHelper.rippleHairlineBg(context, altBg, 12f, strokeHex = null)
                    setPadding(dp(12), dp(10), dp(10), dp(10))
                    setOnClickListener { jumpToDate(r.date) }
                }
                val dot = View(context).apply {
                    background = GradientDrawable().apply {
                        shape = GradientDrawable.OVAL
                        setColor(Color.parseColor(r.badgeHex))
                    }
                }
                itemView.addView(dot, LayoutParams(dp(8), dp(8)).apply { marginEnd = dp(10) })

                val textCol = LinearLayout(context).apply { orientation = VERTICAL }
                textCol.addView(
                    TextView(context).apply {
                        text = r.title
                        setTextColor(Color.parseColor(UiStyleHelper.textPrimaryHex(context)))
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                        setTypeface(null, Typeface.BOLD)
                        UiStyleHelper.applyTabularNums(this)
                    }
                )
                textCol.addView(
                    TextView(context).apply {
                        text = r.subtitle
                        setTextColor(Color.parseColor(UiStyleHelper.textMutedHex(context)))
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                        UiStyleHelper.applyTabularNums(this)
                    }
                )
                itemView.addView(textCol, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))

                val arrow = ImageView(context).apply {
                    setImageDrawable(UiStyleHelper.tintedIconDrawable(context, R.drawable.ic_chevron_small, UiStyleHelper.textMutedHex(context)))
                }
                itemView.addView(arrow, LayoutParams(dp(16), dp(16)))
                resultsHost.addView(
                    itemView,
                    LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                        bottomMargin = dp(6)
                    }
                )
            }
        }

        for ((key, label) in filterDefs) {
            val btn = Button(context).apply {
                text = label
                isAllCaps = false
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                setTypeface(null, Typeface.BOLD)
                setPadding(dp(12), dp(2), dp(12), dp(2))
                minWidth = 0
                minimumWidth = 0
                minHeight = 0
                minimumHeight = dp(32)
                setOnClickListener {
                    selectedFilter = key
                    renderFilterResults()
                }
            }
            filterButtons[key] = btn
            filterRow.addView(btn, LayoutParams(LayoutParams.WRAP_CONTENT, dp(32)).apply { marginEnd = dp(6) })
        }

        dialog.show()

        scope.launch {
            val collected = withContext(Dispatchers.IO) {
                val map = LinkedHashMap<LocalDate, CalendarDisplayDay>()
                val monthsWithData = LinkedHashSet<YearMonth>()
                val nowYm = YearMonth.now()
                if (DemoModeHelper.isDemoEnabled(context)) {
                    val demoShifts = DemoModeHelper.generateDemoWorkShifts(context)
                    for (mOff in -1L..5L) {
                        val ym = nowYm.plusMonths(mOff)
                        val data = NumeronApiClient.buildMonthDisplayFromCachedShifts(demoShifts, ym.year, ym.monthValue)
                        if (data != null) {
                            map.putAll(data.days)
                            monthsWithData.add(ym)
                        }
                    }
                } else {
                    val cachedShifts by lazy { CalendarSyncHelper.loadCachedShifts(context) }
                    for (mOff in -1L..5L) {
                        val ym = nowYm.plusMonths(mOff)
                        val mem = getMemoryMonth(ym)?.first
                        val disk = mem ?: NumeronApiClient.loadMonthDisplayCache(context, ym.year, ym.monthValue)?.also { loaded ->
                            val savedAt = NumeronApiClient.getMonthCacheSavedAtMs(context, ym.year, ym.monthValue)
                            storeMemoryMonth(ym, loaded, savedAt)
                        }
                        val data = disk ?: cachedShifts?.let {
                            NumeronApiClient.buildMonthDisplayFromCachedShifts(it, ym.year, ym.monthValue)
                        }
                        if (data != null) {
                            map.putAll(data.days)
                            if (disk != null || data.days.values.any { it.shifts.isNotEmpty() || it.absences.isNotEmpty() }) {
                                monthsWithData.add(ym)
                            }
                        }
                    }
                }
                // Rajataan vapaa-viikonloppuhaku viimeisimmän työvuoron sisältävän 3 viikon jakson loppuun
                val lastShiftDate = map.entries
                    .filter { it.value.shifts.isNotEmpty() }
                    .maxOfOrNull { it.key }
                    ?: nowYm.atEndOfMonth()
                val horizon = resolvePeriodRange(lastShiftDate, resolvePeriodAnchorMonday()).end
                Triple(map, monthsWithData, horizon)
            }
            if (dialog.isShowing) {
                loadedDaysMap = collected.first
                loadedYearMonths = collected.second
                maxKnownDate = collected.third
                renderFilterResults()
            }
        }
    }

    private fun buildDemoWeekEntries(wkMon: LocalDate): List<DayListEntry> {
        val en = DemoModeHelper.isEnglish(context)
        val demoShifts = DemoModeHelper.generateDemoWorkShifts(context)
        val weekLabel = "${wkMon.format(FMT_SHORT_DATE)}–${wkMon.plusDays(6).format(FMT_DATE_SINGLE)}"
        val monthCache = HashMap<YearMonth, MonthDisplayData?>()
        val entries = ArrayList<DayListEntry>(7)
        for (off in 0L..6L) {
            val d = wkMon.plusDays(off)
            val ym = YearMonth.from(d)
            val monthData = monthCache.getOrPut(ym) {
                NumeronApiClient.buildMonthDisplayFromCachedShifts(demoShifts, ym.year, ym.monthValue)
            }
            val dayData = monthData?.days?.get(d)
            val comments = if (d == LocalDate.now()) {
                listOf(if (en) "Demo shift synced across views" else "Demovuoro synkronoitu eri näkymiin")
            } else {
                emptyList()
            }
            entries.add(
                DayListEntry(
                    date = d,
                    weekLabel = weekLabel,
                    shifts = dayData?.shifts.orEmpty(),
                    absences = dayData?.absences.orEmpty(),
                    comments = comments,
                    otherDepartmentTitle = "",
                    otherRequests = emptyList()
                )
            )
        }
        return entries
    }

    private fun isNewRequestBlockedForPeriod(targetDate: LocalDate): Boolean {
        val prefs = context.getSharedPreferences("NumeronPrefs", Context.MODE_PRIVATE)
        val rawAnchor = prefs.getString("shift_period_anchor_iso", "2026-12-28").orEmpty().trim()
        val parsedAnchor = try {
            LocalDate.parse(rawAnchor)
        } catch (_: Exception) {
            LocalDate.of(2026, 12, 28)
        }
        val anchorMonday = parsedAnchor.with(DayOfWeek.MONDAY)
        val targetMonday = targetDate.with(DayOfWeek.MONDAY)
        val todayMonday = LocalDate.now().with(DayOfWeek.MONDAY)
        val targetIdx = Math.floorDiv(ChronoUnit.DAYS.between(anchorMonday, targetMonday), PERIOD_DAYS)
        val currentIdx = Math.floorDiv(ChronoUnit.DAYS.between(anchorMonday, todayMonday), PERIOD_DAYS)
        return targetIdx < currentIdx + 2L
    }

    private fun showSurroundingDaysListSheet(initialDate: LocalDate, onDismissReturn: (() -> Unit)? = null) {
        val en = DemoModeHelper.isEnglish(context)
        val accentHex = UiStyleHelper.accentHex(context)
        val accentColor = Color.parseColor(accentHex)
        val cardHex = UiStyleHelper.cardHex(context)
        val altBg = UiStyleHelper.cardAltHex(context)
        val btnBg = UiStyleHelper.headerCellHex(context)
        val primaryColor = Color.parseColor(UiStyleHelper.textPrimaryHex(context))
        val softColor = Color.parseColor(UiStyleHelper.textSoftHex(context))
        val mutedColor = Color.parseColor(UiStyleHelper.textMutedHex(context))
        val holidayColor = Color.parseColor(UiStyleHelper.holidayTextHex(context))
        val prefs = context.getSharedPreferences("NumeronPrefs", Context.MODE_PRIVATE)
        val morningRgb = prefs.getInt("color_morning_rgb", SettingsDialogHelper.DEFAULT_MORNING_RGB)
        val eveningRgb = prefs.getInt("color_evening_rgb", SettingsDialogHelper.DEFAULT_EVENING_RGB)
        val nightRgb = prefs.getInt("color_night_rgb", SettingsDialogHelper.DEFAULT_NIGHT_RGB)
        val showHolidays = prefs.getBoolean("show_finnish_holidays", true)
        val highlightOther = prefs.getBoolean("highlight_other_location_shifts", true)
        val homeUnit = prefs.getString("home_unit_name", "").orEmpty()

        val screenH = resources.displayMetrics.heightPixels
        val listMaxH = (screenH * 0.66f).toInt().coerceAtLeast(dp(340))

        val root = LinearLayout(context).apply {
            orientation = VERTICAL
            setPadding(dp(18), dp(2), dp(18), dp(6))
        }

        root.addView(
            TextView(context).apply {
                text = if (en) "WEEKLY LIST (MON–SUN)" else "VIIKKOLUETTELO (MA–SU)"
                setTextColor(accentColor)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                setTypeface(null, Typeface.BOLD)
                letterSpacing = 0.06f
            }
        )
        val initMonday = initialDate.with(DayOfWeek.MONDAY)
        val initSunday = initMonday.plusDays(6)
        val headerTitleTv = TextView(context).apply {
            text = "${initMonday.format(FMT_SHORT_DATE)}–${initSunday.format(FMT_DATE_SINGLE)}"
            setTextColor(primaryColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 18f)
            setTypeface(null, Typeface.BOLD)
            setPadding(0, dp(2), 0, dp(10))
            UiStyleHelper.applyTabularNums(this)
        }
        root.addView(headerTitleTv)

        val rangeNavRow = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val btnEarlier = Button(context).apply {
            text = if (en) "← Prev week" else "← Edellinen viikko"
            isAllCaps = false
            setTextColor(softColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            setTypeface(null, Typeface.BOLD)
            background = UiStyleHelper.rippleHairlineBg(context, btnBg, 10f)
            setPadding(dp(8), dp(4), dp(8), dp(4))
            minHeight = 0
            minimumHeight = dp(36)
        }
        val btnLater = Button(context).apply {
            text = if (en) "Next week →" else "Seuraava viikko →"
            isAllCaps = false
            setTextColor(softColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            setTypeface(null, Typeface.BOLD)
            background = UiStyleHelper.rippleHairlineBg(context, btnBg, 10f)
            setPadding(dp(8), dp(4), dp(8), dp(4))
            minHeight = 0
            minimumHeight = dp(36)
        }
        rangeNavRow.addView(btnEarlier, LayoutParams(0, dp(36), 1f).apply { marginEnd = dp(8) })
        rangeNavRow.addView(btnLater, LayoutParams(0, dp(36), 1f))
        root.addView(
            rangeNavRow,
            LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(10) }
        )

        var onWeekSwipe: ((Int) -> Unit)? = null
        val listScroll = object : ScrollView(context) {
            private var downX = 0f
            private var downY = 0f
            override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
                when (ev.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        downX = ev.x
                        downY = ev.y
                    }
                    MotionEvent.ACTION_UP -> {
                        val dx = ev.x - downX
                        val dy = ev.y - downY
                        if (abs(dx) > dp(64) && abs(dx) > abs(dy) * 1.4f) {
                            val cancelEv = MotionEvent.obtain(ev)
                            cancelEv.action = MotionEvent.ACTION_CANCEL
                            super.dispatchTouchEvent(cancelEv)
                            cancelEv.recycle()
                            UiStyleHelper.performTickHaptic(this)
                            onWeekSwipe?.invoke(if (dx < 0f) 1 else -1)
                            return true
                        }
                    }
                }
                return super.dispatchTouchEvent(ev)
            }
        }.apply {
            overScrollMode = View.OVER_SCROLL_IF_CONTENT_SCROLLS
        }
        val itemsHost = LinearLayout(context).apply {
            orientation = VERTICAL
        }
        listScroll.addView(
            itemsHost,
            FrameLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT)
        )
        root.addView(listScroll, LayoutParams(LayoutParams.MATCH_PARENT, listMaxH))

        val dialog = UiStyleHelper.createBottomSheetDialog(
            context = context,
            contentView = root,
            accentHex = accentHex,
            wrapInScrollView = false,
            dragHeaderExtraPx = dp(64),
            canChildScrollUp = { listScroll.scrollY > 0 }
        )

        var returnedToParent = false
        dialog.setOnDismissListener {
            if (!returnedToParent && onDismissReturn != null) {
                returnedToParent = true
                onDismissReturn.invoke()
            }
        }

        root.addView(
            createDialogCloseButton(en) {
                dialog.dismiss()
            },
            LayoutParams(LayoutParams.MATCH_PARENT, dp(40)).apply { topMargin = dp(6) }
        )
        dialog.show()

        var activeAnchor = initialDate
        var activeJob: Job? = null
        val weekFields = java.time.temporal.WeekFields.ISO

        fun renderEntries(entries: List<DayListEntry>, focusDate: LocalDate?) {
            itemsHost.removeAllViews()
            var targetView: View? = null
            val weekHasWorkOrAbsence = entries.any { it.shifts.isNotEmpty() || it.absences.isNotEmpty() }
            val combinedMap = buildCombinedDayMap()
            val cachedUserRequests = ShiftRequestsHelper.loadDistinctUserRequests(context)

            for (entry in entries) {
                val isSelectedDay = entry.date == focusDate
                val dayCard = LinearLayout(context).apply {
                    orientation = VERTICAL
                    background = if (isSelectedDay) {
                        UiStyleHelper.cardCornerAccentBg(
                            context = context,
                            fillHex = cardHex,
                            radiusDp = 14f,
                            accentHex = accentHex,
                            strong = true
                        )
                    } else {
                        UiStyleHelper.hairlineBg(context, altBg, 14f)
                    }
                    setPadding(dp(13), dp(11), dp(13), dp(11))
                }
                if (entry.date == focusDate) {
                    targetView = dayCard
                }

                val dow = (if (en) EN_WEEKDAYS else FI_WEEKDAYS)[entry.date.dayOfWeek.value - 1]
                val holiday = if (showHolidays) FinnishHolidays.getHolidayName(entry.date, en) else null

                val dayHeaderRow = LinearLayout(context).apply {
                    orientation = HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                }
                dayHeaderRow.addView(
                    TextView(context).apply {
                        text = "$dow ${entry.date.format(FMT_SHORT_DATE)}"
                        setTextColor(if (isSelectedDay) accentColor else primaryColor)
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                        setTypeface(null, Typeface.BOLD)
                        UiStyleHelper.applyTabularNums(this)
                    }
                )
                if (holiday != null) {
                    dayHeaderRow.addView(
                        TextView(context).apply {
                            text = holiday
                            setTextColor(holidayColor)
                            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                            setTypeface(null, Typeface.BOLD)
                            setPadding(dp(8), 0, 0, 0)
                        },
                        LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f)
                    )
                } else {
                    dayHeaderRow.addView(
                        View(context),
                        LayoutParams(0, 1, 1f)
                    )
                }
                if (!DemoModeHelper.isDemoEnabled(context) &&
                    UrlNormalizer.getSavedBaseUrl(context).isNotBlank() &&
                    !isNewRequestBlockedForPeriod(entry.date)
                ) {
                    val quickAddChip = TextView(context).apply {
                        text = if (en) "+ Request" else "+ Toive"
                        setTextColor(softColor)
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                        setTypeface(null, Typeface.BOLD)
                        background = UiStyleHelper.rippleHairlineBg(context, btnBg, 99f)
                        setPadding(dp(8), dp(3), dp(8), dp(3))
                        setOnClickListener {
                            UiStyleHelper.performTickHaptic(it)
                            dialog.dismiss()
                            onOpenRequestSheet(
                                entry.date,
                                null,
                                if (en) "New request (${entry.date.format(FMT_DATE_PADDED)})"
                                else "Uusi toive (${entry.date.format(FMT_DATE_PADDED)})"
                            )
                        }
                    }
                    dayHeaderRow.addView(
                        quickAddChip,
                        LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply {
                            marginStart = dp(6)
                        }
                    )
                }
                dayCard.addView(dayHeaderRow)

                var dayHasContent = false
                for (sh in entry.shifts) {
                    dayHasContent = true
                    val bgRgb = pickShiftRgb(sh, morningRgb, eveningRgb, nightRgb)
                    val fgCol = UiStyleHelper.shiftBadgeTextColor(context, bgRgb)
                    val isOtherLocList = highlightOther && isOtherLocationShift(sh, homeUnit)
                    val locClean = sh.location.replace(Regex("^\\d+\\s*"), "").trim()
                    val locWithTag = if (isOtherLocList) {
                        val tag = if (en) "Other location" else "Muu kohde"
                        if (locClean.isNotEmpty()) "$locClean ($tag)" else tag
                    } else {
                        locClean
                    }
                    val detailLine = listOf(
                        (if (isOtherLocList) "↗ " else "") + "${sh.startText}–${sh.endText}",
                        locWithTag,
                        listOf(sh.shiftName, sh.role).filter { it.isNotBlank() }.joinToString(" • ")
                    ).filter { it.isNotBlank() }.joinToString(" • ")
                    val baseListBg = UiStyleHelper.shiftBadgeDrawable(context, bgRgb, 8f)

                    dayCard.addView(
                        TextView(context).apply {
                            text = detailLine
                            setTextColor(fgCol)
                            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                            setTypeface(null, Typeface.BOLD)
                            background = if (isOtherLocList) wrapOtherLocationDrawable(context, baseListBg, 8f) else baseListBg
                            setPadding(dp(10), dp(6), dp(10), dp(6))
                            UiStyleHelper.applyTabularNums(this)
                        },
                        LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { topMargin = dp(6) }
                    )
                }

                for (absItem in entry.absences) {
                    dayHasContent = true
                    val (abBg, abBd, abFg) = when (absItem.kind) {
                        "sick" -> UiStyleHelper.negativeColors(context)
                        "vacation" -> UiStyleHelper.positiveColors(context)
                        else -> UiStyleHelper.infoColors(context)
                    }
                    dayCard.addView(
                        TextView(context).apply {
                            text = absItem.title
                            setTextColor(Color.parseColor(abFg))
                            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                            setTypeface(null, Typeface.BOLD)
                            background = UiStyleHelper.hairlineBg(context, abBg, 8f, abBd)
                            setPadding(dp(10), dp(6), dp(10), dp(6))
                        },
                        LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { topMargin = dp(6) }
                    )
                }

                if (entry.comments.isNotEmpty()) {
                    dayHasContent = true
                    val (cBg, cBd, cFg) = UiStyleHelper.commentColors(context)
                    dayCard.addView(
                        TextView(context).apply {
                            text = (if (en) "Note: " else "Huomio: ") + entry.comments.joinToString("; ")
                            setTextColor(Color.parseColor(cFg))
                            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                            background = UiStyleHelper.hairlineBg(context, cBg, 8f, cBd)
                            setPadding(dp(10), dp(6), dp(10), dp(6))
                        },
                        LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { topMargin = dp(6) }
                    )
                }

                val dayDisplayRequests = (
                    combinedMap[entry.date]
                        ?: getMemoryMonth(YearMonth.from(entry.date))?.first?.days?.get(entry.date)
                    )?.requests.orEmpty()
                val mergedDayRequests = ShiftRequestsHelper.mergeRequestsForDate(
                    date = entry.date,
                    displayRequests = dayDisplayRequests,
                    cachedRequests = cachedUserRequests
                )
                mergedDayRequests.forEach { (reqTitle, matchedReq) ->
                    dayHasContent = true
                    val statusText = ShiftRequestsHelper.resolveStatusLabel(matchedReq, en)
                    val timeRangeText = ShiftRequestsHelper.formatTimeRange(matchedReq)
                    val prefix = if (en) "My request: " else "Oma toive: "
                    val displayText = if (statusText.isNotEmpty()) {
                        "$prefix$reqTitle$timeRangeText • $statusText"
                    } else {
                        "$prefix$reqTitle$timeRangeText"
                    }
                    val (rBg, rBd, rFg) = when {
                        matchedReq == null -> UiStyleHelper.requestColors(context)
                        matchedReq.statusCode == 50 -> UiStyleHelper.positiveColors(context)
                        matchedReq.statusCode == 40 -> UiStyleHelper.warningColors(context)
                        matchedReq.statusCode == 80 -> UiStyleHelper.negativeColors(context)
                        else -> UiStyleHelper.infoColors(context)
                    }
                    dayCard.addView(
                        TextView(context).apply {
                            text = displayText
                            setTextColor(Color.parseColor(rFg))
                            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                            setTypeface(null, Typeface.BOLD)
                            background = UiStyleHelper.hairlineBg(context, rBg, 8f, rBd)
                            setPadding(dp(10), dp(6), dp(10), dp(6))
                            UiStyleHelper.applyTabularNums(this)
                        },
                        LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { topMargin = dp(6) }
                    )
                }

                if (!weekHasWorkOrAbsence && entry.otherRequests.isNotEmpty()) {
                    dayHasContent = true
                    val (rBg, rBd, rFg) = UiStyleHelper.requestColors(context)
                    val reqSub = LinearLayout(context).apply {
                        orientation = VERTICAL
                        setPadding(0, dp(6), 0, 0)
                    }
                    if (entry.otherDepartmentTitle.isNotEmpty()) {
                        reqSub.addView(
                            TextView(context).apply {
                                text = entry.otherDepartmentTitle
                                setTextColor(mutedColor)
                                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                                setTypeface(null, Typeface.BOLD)
                                setPadding(0, 0, 0, dp(4))
                            }
                        )
                    }
                    for (oReq in entry.otherRequests) {
                        val rRow = LinearLayout(context).apply {
                            orientation = HORIZONTAL
                            gravity = Gravity.CENTER_VERTICAL
                            background = UiStyleHelper.rippleHairlineBg(context, rBg, 8f, strokeHex = rBd)
                            setPadding(dp(10), dp(6), dp(10), dp(6))
                            setOnClickListener {
                                UiStyleHelper.performTickHaptic(it)
                                dialog.dismiss()
                                onOpenRequestSheet(entry.date, oReq.requestTypeId, oReq.typeName)
                            }
                        }
                        rRow.addView(
                            TextView(context).apply {
                                text = oReq.typeName
                                setTextColor(Color.parseColor(rFg))
                                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                                setTypeface(null, Typeface.BOLD)
                            },
                            LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f)
                        )
                        rRow.addView(
                            TextView(context).apply {
                                text = oReq.count.toString()
                                setTextColor(Color.parseColor(rFg))
                                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                                setTypeface(null, Typeface.BOLD)
                                UiStyleHelper.applyTabularNums(this)
                            }
                        )
                        reqSub.addView(
                            rRow,
                            LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(4) }
                        )
                    }
                    dayCard.addView(reqSub)
                }

                if (entry.shifts.isEmpty() && entry.absences.isEmpty() && entry.comments.isEmpty() && mergedDayRequests.isEmpty() && (weekHasWorkOrAbsence || entry.otherRequests.isEmpty())) {
                    dayCard.addView(
                        TextView(context).apply {
                            text = if (en) "No shifts or requests" else "Ei vuoroja tai toiveita"
                            setTextColor(mutedColor)
                            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                            setPadding(0, dp(4), 0, 0)
                        }
                    )
                } else if (!dayHasContent) {
                    dayCard.addView(
                        TextView(context).apply {
                            text = if (en) "No scheduled shifts" else "Ei merkittyjä vuoroja"
                            setTextColor(mutedColor)
                            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                            setPadding(0, dp(4), 0, 0)
                        }
                    )
                }

                itemsHost.addView(
                    dayCard,
                    LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(8) }
                )
            }

            if (targetView != null) {
                listScroll.post {
                    if (dialog.isShowing) {
                        val yPos = (targetView.top - dp(8)).coerceAtLeast(0)
                        listScroll.scrollTo(0, yPos)
                    }
                }
            }
        }

        fun loadWeek(targetAnchor: LocalDate, scrollToDate: LocalDate?) {
            activeAnchor = targetAnchor
            val wkMon = targetAnchor.with(DayOfWeek.MONDAY)
            val wkSun = wkMon.plusDays(6)
            val wkNum = wkMon.get(weekFields.weekOfWeekBasedYear())
            val wkPrefix = if (en) "Wk $wkNum" else "Vk $wkNum"
            headerTitleTv.text = "$wkPrefix • ${wkMon.format(FMT_SHORT_DATE)}–${wkSun.format(FMT_DATE_SINGLE)}"

            itemsHost.removeAllViews()
            itemsHost.addView(
                ProgressBar(context).apply {
                    isIndeterminate = true
                    indeterminateTintList = ColorStateList.valueOf(accentColor)
                    setPadding(0, dp(24), 0, dp(24))
                },
                LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply {
                    gravity = Gravity.CENTER_HORIZONTAL
                }
            )
            activeJob?.cancel()
            activeJob = scope.launch {
                val list = if (DemoModeHelper.isDemoEnabled(context)) {
                    buildDemoWeekEntries(wkMon)
                } else {
                    NumeronApiClient.fetchDayListEntries(context, targetAnchor)
                }
                if (dialog.isShowing && activeAnchor == targetAnchor) {
                    renderEntries(list, scrollToDate)
                }
            }
        }

        val initMondayRef = initialDate.with(DayOfWeek.MONDAY)

        btnEarlier.setOnClickListener {
            UiStyleHelper.performTickHaptic(it)
            loadWeek(activeAnchor.minusWeeks(1), scrollToDate = null)
        }
        btnLater.setOnClickListener {
            UiStyleHelper.performTickHaptic(it)
            loadWeek(activeAnchor.plusWeeks(1), scrollToDate = null)
        }

        dialog.setOnKeyListener { _, keyCode, event ->
            if (keyCode == android.view.KeyEvent.KEYCODE_BACK &&
                event.action == android.view.KeyEvent.ACTION_UP &&
                activeAnchor.with(DayOfWeek.MONDAY) != initMondayRef
            ) {
                UiStyleHelper.performTickHaptic(listScroll)
                loadWeek(initialDate, scrollToDate = initialDate)
                true
            } else {
                false
            }
        }

        onWeekSwipe = { dir ->
            val nextAnchor = if (dir > 0) activeAnchor.plusWeeks(1) else activeAnchor.minusWeeks(1)
            loadWeek(nextAnchor, scrollToDate = null)
        }

        loadWeek(initialDate, scrollToDate = initialDate)
    }

    private fun normalizeLocationToken(raw: String): String {
        val noLeadingNums = raw.replace(Regex("^\\d+\\s*"), " ")
        return noLeadingNums.lowercase().replace(Regex("[^a-zåäö0-9]+"), " ").trim().replace(Regex("\\s+"), " ")
    }

    private fun isOtherLocationShift(shift: CalendarDisplayShift, homeUnitRaw: String): Boolean {
        if (shift.location.isBlank()) return false
        val homeTokens = homeUnitRaw
            .split(",", ";", "|")
            .map { normalizeLocationToken(it) }
            .filter { it.length >= 2 }
        if (homeTokens.isEmpty()) return false

        val candidates = listOf(shift.location, shift.rawTitle)
            .map { normalizeLocationToken(it) }
            .filter { it.isNotEmpty() }
        if (candidates.isEmpty()) return false

        val matchesHome = candidates.any { cand ->
            homeTokens.any { h ->
                cand.contains(h) || (cand.length >= 3 && h.contains(cand))
            }
        }
        return !matchesHome
    }

    private fun wrapOtherLocationDrawable(
        context: Context,
        baseDrawable: android.graphics.drawable.Drawable,
        radiusDp: Float
    ): android.graphics.drawable.Drawable {
        val r = UiStyleHelper.dpF(context, radiusDp)
        val stroke = android.graphics.drawable.GradientDrawable().apply {
            shape = android.graphics.drawable.GradientDrawable.RECTANGLE
            cornerRadius = r
            setColor(android.graphics.Color.TRANSPARENT)
            setStroke(UiStyleHelper.dp(context, 2), android.graphics.Color.parseColor("#F59E0B"))
        }
        return android.graphics.drawable.LayerDrawable(arrayOf(baseDrawable, stroke))
    }

    private fun pickShiftRgb(
        shift: CalendarDisplayShift,
        morningRgb: Int,
        eveningRgb: Int,
        nightRgb: Int
    ): Int = when (classifyShift(shift)) {
        ShiftKind.NIGHT -> nightRgb
        ShiftKind.EVENING -> eveningRgb
        ShiftKind.MORNING -> morningRgb
    }

    private fun hasAnyEntryInWeek(date: LocalDate): Boolean =
        ShiftRequestsHelper.hasAnyEntryInWeek(context, date, buildCombinedDayMap())

    private fun buildRequestsSummaryCardView(
        rangeStart: LocalDate,
        rangeEnd: LocalDate,
        combinedMap: Map<LocalDate, CalendarDisplayDay>,
        en: Boolean,
        onRequestClick: ((LocalDate, LocalDate?) -> Unit)? = null
    ): LinearLayout? =
        ShiftSummaryCardsHelper.buildRequestsSummaryCardView(context, rangeStart, rangeEnd, combinedMap, en, onRequestClick)

    private fun openTargetFromRequest(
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
        val targetYm = java.time.YearMonth.from(reqStart)
        if (targetYm != displayedMonth) {
            displayedMonth = targetYm
            renderCalendarGridIfChanged(forceRender = true)
        }
        val dayData = combinedMap[reqStart]
            ?: (getMemoryMonth(targetYm)?.first?.days?.get(reqStart)
                ?: NumeronApiClient.loadMonthDisplayCache(context, targetYm.year, targetYm.monthValue)?.days?.get(reqStart))
        val holidayName = if (context.getSharedPreferences("NumeronPrefs", Context.MODE_PRIVATE).getBoolean("show_finnish_holidays", true)) {
            FinnishHolidays.getHolidayName(reqStart, DemoModeHelper.isEnglish(context))
        } else {
            null
        }
        showDayDetailsDialog(
            date = reqStart,
            dayData = dayData,
            holidayName = holidayName,
            shortRestMins = null,
            dayBalance = null,
            onDismissReturn = onReturnToParent
        )
    }
    private fun dp(value: Int): Int = UiStyleHelper.dp(context, value)
}
