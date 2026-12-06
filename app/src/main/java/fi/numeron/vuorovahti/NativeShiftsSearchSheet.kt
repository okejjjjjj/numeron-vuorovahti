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
import fi.numeron.vuorovahti.NativeShiftsView.Companion.EN_WEEKDAYS
import fi.numeron.vuorovahti.NativeShiftsView.Companion.FI_WEEKDAYS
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

internal data class SearchRow(
    val date: LocalDate,
    val title: String,
    val subtitle: String,
    val badgeHex: String
)

internal fun NativeShiftsView.showShiftSearchSheet() {
    val en = DemoModeHelper.isEnglish(context)
    val altBg = UiStyleHelper.cardAltHex(context)
    val chipBg = UiStyleHelper.headerCellHex(context)

    val root = LinearLayout(context).apply {
        orientation = VERTICAL
        setPadding(dp(20), dp(4), dp(20), dp(6))
    }
    root.addView(
        TextView(context).apply {
            text = DemoModeHelper.str(context, R.string.ui_5a61bd57)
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
            text = DemoModeHelper.str(context, R.string.ui_4b96051f)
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
        "FREE_WEEKENDS" to (DemoModeHelper.str(context, R.string.ui_fba74a9e)),
        "MORNING" to (DemoModeHelper.str(context, R.string.ui_7aa8f1bd)),
        "EVENING" to (DemoModeHelper.str(context, R.string.ui_cd7d34c7)),
        "NIGHT" to (DemoModeHelper.str(context, R.string.ui_98f9b672)),
        "LEAVES" to (DemoModeHelper.str(context, R.string.ui_e4be8b72))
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
            val period = resolvePeriodRange(targetDate, ShiftDomainUtils.resolvePeriodAnchorMonday(context))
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
            val prefs = context.getSharedPreferences("NumeronPrefs", Context.MODE_PRIVATE)
            val morningRgb = prefs.getInt("color_morning_rgb", SettingsDialogHelper.DEFAULT_MORNING_RGB)
            val eveningRgb = prefs.getInt("color_evening_rgb", SettingsDialogHelper.DEFAULT_EVENING_RGB)
            val nightRgb = prefs.getInt("color_night_rgb", SettingsDialogHelper.DEFAULT_NIGHT_RGB)
            val highlightOther = prefs.getBoolean("highlight_other_location_shifts", true)
            val homeUnit = prefs.getString("home_unit_name", "").orEmpty()
            val sortedDates = loadedDaysMap.keys.filter { !it.isBefore(today) }.sorted()
            for (d in sortedDates) {
                if (rows.size >= 14) break
                val day = loadedDaysMap[d] ?: continue
                val dow = (if (en) EN_WEEKDAYS else FI_WEEKDAYS)[d.dayOfWeek.value - 1]
                for (s in day.shifts) {
                    val kind = classifyShift(s)
                    if (kind.name == selectedFilter) {
                        val rgb = pickShiftRgb(s, morningRgb, eveningRgb, nightRgb)
                        val col = String.format(java.util.Locale.US, "#%06X", 0xFFFFFF and rgb)
                        val isOtherLoc = highlightOther && isOtherLocationShift(s, homeUnit)
                        val otherPrefix = if (isOtherLoc) "↗ " else ""
                        val loc = s.location.takeIf { it.isNotBlank() }?.let { " • $it" }.orEmpty()
                        rows.add(SearchRow(d, "$dow ${d.format(FMT_DATE_SINGLE)}", "$otherPrefix${s.startText}–${s.endText}$loc", col))
                    }
                }
            }
        }

        if (rows.isEmpty()) {
            resultsHost.addView(
                TextView(context).apply {
                    text = DemoModeHelper.str(context, R.string.ui_f9a1c7c7)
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
