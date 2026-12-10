package fi.numeron.vuorovahti

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.LinearLayout.HORIZONTAL
import android.widget.LinearLayout.LayoutParams
import android.widget.LinearLayout.VERTICAL
import android.widget.TextView
import fi.numeron.vuorovahti.NativeShiftsView.Companion.FMT_DATE_SINGLE
import fi.numeron.vuorovahti.NativeShiftsView.Companion.FMT_SHORT_DATE
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.YearMonth
import java.time.temporal.TemporalAdjusters
import java.time.temporal.WeekFields
import kotlinx.coroutines.Job
import android.widget.FrameLayout
import android.widget.ScrollView
import android.animation.ValueAnimator
import android.view.animation.DecelerateInterpolator

internal data class SearchRow(
    val date: LocalDate,
    val title: String,
    val subtitle: String,
    val badgeHex: String
)

internal fun NativeShiftsView.showShiftSearchSheet() {
    val altBg = UiStyleHelper.cardAltHex(context)
    val chipBg = UiStyleHelper.headerCellHex(context)

    val root = LinearLayout(context).apply {
        orientation = VERTICAL
        setPadding(dp(20), dp(4), dp(20), dp(6))
    }
    root.addView(
        TextView(context).apply {
            text = DemoModeHelper.str(context, R.string.ui_5a61bd57)
            setTextColor(UiStyleHelper.parseColorCached(UiStyleHelper.accentHex(context)))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            setTypeface(typeface, Typeface.BOLD)
            letterSpacing = 0.06f
            setPadding(0, 0, 0, dp(10))
        }
    )

    val resultsMaxH = (resources.displayMetrics.heightPixels * 0.48f).toInt().coerceAtLeast(dp(220))
    val resultsHost = LinearLayout(context).apply { orientation = VERTICAL }
    resultsHost.addView(
        TextView(context).apply {
            text = DemoModeHelper.str(context, R.string.ui_4b96051f)
            setTextColor(UiStyleHelper.parseColorCached(UiStyleHelper.textMutedHex(context)))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            setPadding(dp(4), dp(12), dp(4), dp(12))
        }
    )
    val resultsScroll = object : ScrollView(context) {
        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            val capped = View.MeasureSpec.makeMeasureSpec(resultsMaxH, View.MeasureSpec.AT_MOST)
            super.onMeasure(widthMeasureSpec, capped)
        }
    }.apply {
        overScrollMode = View.OVER_SCROLL_IF_CONTENT_SCROLLS
        addView(resultsHost, FrameLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
    }
    root.addView(resultsScroll, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

    val filterRow = LinearLayout(context).apply { orientation = HORIZONTAL }
    val filterScroll = HorizontalScrollView(context).apply {
        isHorizontalScrollBarEnabled = false
        addView(filterRow)
    }
    root.addView(
        filterScroll,
        LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
            topMargin = dp(10)
            bottomMargin = dp(4)
        }
    )

    val dialog = UiStyleHelper.createBottomSheetDialog(
        context = context,
        contentView = root,
        wrapInScrollView = false,
        canChildScrollUp = { resultsScroll.scrollY > 0 }
    )
    var searchLoadJob: Job? = null
    var resultsHeightAnimator: ValueAnimator? = null
    dialog.setOnDismissListener {
        resultsHeightAnimator?.cancel()
        resultsHeightAnimator = null
        resultsHost.animate().cancel()
        searchLoadJob?.cancel()
        searchLoadJob = null
    }

    root.addView(
        createDialogCloseButton { dialog.dismiss() },
        LayoutParams(LayoutParams.MATCH_PARENT, dp(40)).apply { topMargin = dp(6) }
    )

    var selectedFilter = "FREE_WEEKENDS"
    val filterDefs = listOf(
        "FREE_WEEKENDS" to (DemoModeHelper.str(context, R.string.ui_fba74a9e)),
        "MORNING" to (DemoModeHelper.str(context, R.string.ui_7aa8f1bd)),
        "EVENING" to (DemoModeHelper.str(context, R.string.ui_cd7d34c7)),
        "NIGHT" to (DemoModeHelper.str(context, R.string.ui_98f9b672)),
        "LEAVES" to (DemoModeHelper.str(context, R.string.ui_e4be8b72)),
        "REQUESTS" to (DemoModeHelper.str(context, R.string.nav_requests))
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
        postDelayed({
            if (isAttachedToWindow) {
                showSurroundingDaysListSheet(targetDate)
            }
        }, 140L)
    }

    fun renderFilterResults(animate: Boolean = false) {
        for ((k, b) in filterButtons) {
            val active = (k == selectedFilter)
            b.background = if (active) {
                UiStyleHelper.rippleHairlineBg(context, "#1982C4", 99f, "#44FFFFFF", strokeHex = null)
            } else {
                UiStyleHelper.rippleHairlineBg(context, chipBg, 99f, strokeHex = null)
            }
            b.setTextColor(if (active) Color.WHITE else UiStyleHelper.parseColorCached(UiStyleHelper.textSecondaryHex(context)))
        }

        val prevScrollH = resultsScroll.height
        resultsHeightAnimator?.cancel()
        resultsHost.animate().cancel()
        if (animate) {
            resultsHost.alpha = 0f
        } else {
            resultsHost.alpha = 1f
            resultsScroll.layoutParams = resultsScroll.layoutParams.apply { height = LayoutParams.WRAP_CONTENT }
        }
        resultsHost.removeAllViews()
        resultsScroll.scrollTo(0, 0)

        fun finishResultsTransition() {
            if (!animate) return
            val w = resultsScroll.width
            if (w > 0 && prevScrollH > 0) {
                val wSpec = View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY)
                val hSpec = View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
                resultsHost.measure(wSpec, hSpec)
                val targetH = resultsHost.measuredHeight.coerceAtMost(resultsMaxH)
                if (targetH > 0 && targetH != prevScrollH) {
                    resultsHeightAnimator = ValueAnimator.ofInt(prevScrollH, targetH).apply {
                        duration = 180L
                        interpolator = DecelerateInterpolator()
                        addUpdateListener { anim ->
                            resultsScroll.layoutParams = resultsScroll.layoutParams.apply {
                                height = anim.animatedValue as Int
                            }
                            resultsScroll.requestLayout()
                        }
                        var animCancelled = false
                        addListener(object : android.animation.AnimatorListenerAdapter() {
                            override fun onAnimationCancel(animation: android.animation.Animator) {
                                animCancelled = true
                            }
                            override fun onAnimationEnd(animation: android.animation.Animator) {
                                if (!animCancelled) {
                                    resultsScroll.layoutParams = resultsScroll.layoutParams.apply {
                                        height = LayoutParams.WRAP_CONTENT
                                    }
                                    resultsScroll.requestLayout()
                                }
                            }
                        })
                        start()
                    }
                }
            }
            resultsHost.animate().alpha(1f).setDuration(150L).start()
        }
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
            val anchorMonday = ShiftDomainUtils.resolvePeriodAnchorMonday(context)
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
                            DemoModeHelper.str(context, R.string.search_wk_note, wk, absNote)
                        } else {
                            DemoModeHelper.str(context, R.string.search_wk_free_weekend, wk)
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
                val dowStart = ShiftDomainUtils.getWeekdaysShort(context)[sDate.dayOfWeek.value - 1]
                val dowEnd = ShiftDomainUtils.getWeekdaysShort(context)[eDate.dayOfWeek.value - 1]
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
                        if (kind == "sick") "#C95B5B" else "#22C55E"
                    )
                )
            }
        } else if (selectedFilter == "REQUESTS") {
            run {
                val cachedReqs = ShiftRequestsHelper.loadDistinctUserRequests(context)
                    .filter { item ->
                        val fromD = item.dateFrom ?: return@filter false
                        val toD = item.dateTo ?: fromD
                        !toD.isBefore(today)
                    }
                    .sortedBy { it.dateFrom ?: LocalDate.MAX }
                val weekdaysShort = ShiftDomainUtils.getWeekdaysShort(context)
                for (item in cachedReqs.take(14)) {
                    val sDate = item.dateFrom ?: continue
                    val eDate = item.dateTo ?: sDate
                    val dowStart = weekdaysShort[sDate.dayOfWeek.value - 1]
                    val dowEnd = weekdaysShort[eDate.dayOfWeek.value - 1]
                    val rangeTitle = if (sDate == eDate) {
                        "$dowStart ${sDate.format(FMT_DATE_SINGLE)}"
                    } else {
                        "$dowStart ${sDate.format(FMT_SHORT_DATE)} – $dowEnd ${eDate.format(FMT_SHORT_DATE)}"
                    }
                    val typeLabel = item.type.ifBlank { DemoModeHelper.str(context, R.string.ui_2b9745b6) }
                    val timeStr = ShiftRequestsHelper.formatTimeRange(item)
                    val statusStr = ShiftRequestsHelper.resolveStatusLabel(context, item)
                    val sub = if (statusStr.isNotEmpty()) {
                        "$typeLabel$timeStr • $statusStr"
                    } else {
                        "$typeLabel$timeStr"
                    }
                    val badgeHex = when (ShiftRequestsHelper.resolveStatusCode(item.statusCode, item.statusDescription)) {
                        50 -> "#22C55E"
                        40 -> "#F59E0B"
                        80 -> "#C95B5B"
                        else -> UiStyleHelper.accentHex(context)
                    }
                    val targetJump = if (sDate.isBefore(today)) today else sDate
                    rows.add(SearchRow(targetJump, rangeTitle, sub, badgeHex))
                }
            }
        } else {
            val prefs = context.getSharedPreferences(ShiftDomainUtils.PREFS_NAME, Context.MODE_PRIVATE)
            val morningRgb = prefs.getInt("color_morning_rgb", SettingsDialogHelper.DEFAULT_MORNING_RGB)
            val eveningRgb = prefs.getInt("color_evening_rgb", SettingsDialogHelper.DEFAULT_EVENING_RGB)
            val nightRgb = prefs.getInt("color_night_rgb", SettingsDialogHelper.DEFAULT_NIGHT_RGB)
            val highlightOther = DemoModeHelper.isHighlightOtherLocationEnabled(context)
            val homeUnit = DemoModeHelper.resolveHomeUnitName(context)
            val sortedDates = loadedDaysMap.keys.filter { !it.isBefore(today) }.sorted()
            for (d in sortedDates) {
                if (rows.size >= 14) break
                val day = loadedDaysMap[d] ?: continue
                val dow = ShiftDomainUtils.getWeekdaysShort(context)[d.dayOfWeek.value - 1]
                for (s in day.shifts) {
                    val kind = classifyShift(s)
                    if (kind.name == selectedFilter) {
                        val rgb = pickShiftRgb(s, morningRgb, eveningRgb, nightRgb)
                        val col = String.format(java.util.Locale.US, "#%06X", 0xFFFFFF and rgb)
                        val isOtherLoc = highlightOther && isOtherLocationShift(s, homeUnit)
                        val otherPrefix = if (isOtherLoc) "↗ " else ""
                        val displayLoc = ShiftDomainUtils.formatDisplayLocation(context, s.location, homeUnit)
                        val loc = displayLoc.takeIf { it.isNotBlank() }?.let { " • $it" }.orEmpty()
                        rows.add(SearchRow(d, "$dow ${d.format(FMT_DATE_SINGLE)}", "$otherPrefix${s.startText}–${s.endText}$loc", col))
                    }
                }
            }
        }

        if (rows.isEmpty()) {
            val emptyRes = when (selectedFilter) {
                "FREE_WEEKENDS" -> R.string.search_empty_free_weekends
                "MORNING" -> R.string.search_empty_morning
                "EVENING" -> R.string.search_empty_evening
                "NIGHT" -> R.string.search_empty_night
                "LEAVES" -> R.string.search_empty_leaves
                "REQUESTS" -> R.string.search_empty_requests
                else -> R.string.ui_f9a1c7c7
            }
            resultsHost.addView(
                TextView(context).apply {
                    text = DemoModeHelper.str(context, emptyRes)
                    setTextColor(UiStyleHelper.parseColorCached(UiStyleHelper.textMutedHex(context)))
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                    setPadding(dp(4), dp(12), dp(4), dp(12))
                }
            )
            finishResultsTransition()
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
                    setColor(UiStyleHelper.parseColorCached(r.badgeHex))
                }
            }
            itemView.addView(dot, LayoutParams(dp(8), dp(8)).apply { marginEnd = dp(10) })

            val textCol = LinearLayout(context).apply { orientation = VERTICAL }
            textCol.addView(
                TextView(context).apply {
                    text = r.title
                    setTextColor(UiStyleHelper.parseColorCached(UiStyleHelper.textPrimaryHex(context)))
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                    setTypeface(typeface, Typeface.BOLD)
                    UiStyleHelper.applyTabularNums(this)
                }
            )
            textCol.addView(
                TextView(context).apply {
                    text = r.subtitle
                    setTextColor(UiStyleHelper.parseColorCached(UiStyleHelper.textMutedHex(context)))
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
        finishResultsTransition()
    }

    for ((key, label) in filterDefs) {
        val btn = Button(context).apply {
            text = label
            isAllCaps = false
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setTypeface(typeface, Typeface.BOLD)
            setPadding(dp(12), dp(2), dp(12), dp(2))
            minWidth = 0
            minimumWidth = 0
            minHeight = 0
            minimumHeight = dp(32)
            setOnClickListener {
                if (selectedFilter != key) {
                    selectedFilter = key
                    renderFilterResults(animate = true)
                }
            }
        }
        filterButtons[key] = btn
        filterRow.addView(btn, LayoutParams(LayoutParams.WRAP_CONTENT, dp(32)).apply { marginEnd = dp(6) })
    }

    dialog.show()

    searchLoadJob = scope.launch {
        val collected = withContext(Dispatchers.IO) {
            val map = LinkedHashMap<LocalDate, CalendarDisplayDay>()
            val monthsWithData = LinkedHashSet<YearMonth>()
            val nowYm = YearMonth.now()
            if (DemoModeHelper.isDemoEnabled(context)) {
                val demoShifts = DemoModeHelper.generateDemoWorkShifts(context)
                for (mOff in -1L..5L) {
                    val ym = nowYm.plusMonths(mOff)
                    val data = NumeronCacheStore.buildMonthDisplayFromCachedShifts(demoShifts, ym.year, ym.monthValue)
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
                    val disk = mem ?: NumeronCacheStore.loadMonthDisplayCache(context, ym.year, ym.monthValue)?.also { loaded ->
                        val savedAt = NumeronCacheStore.getMonthCacheSavedAtMs(context, ym.year, ym.monthValue)
                        storeMemoryMonth(ym, loaded, savedAt)
                    }
                    val data = disk ?: cachedShifts?.let {
                        NumeronCacheStore.buildMonthDisplayFromCachedShifts(it, ym.year, ym.monthValue)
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
            val horizon = resolvePeriodRange(lastShiftDate, ShiftDomainUtils.resolvePeriodAnchorMonday(context)).end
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
