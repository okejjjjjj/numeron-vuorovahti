#!/usr/bin/env python3
# Numeron Vuorovahti - Demo/tyhjennyssiivous + Kalenterihaun asettelu, rajausmerkintä & pillerivihje (patch.py)
#
# 1. DemoModeHelper.kt:
#    - Poistaa myös `demo_unit_commute_km_json` ja `demo_unit_merge_map_json` demosta poistuttaessa.
# 2. DayNotesManager.kt & SettingsSystemHelper.kt:
#    - Lisää `DayNotesManager.clearAllData(context)` (poistaa sekä oikeat että demotiedostot ja
#      nollaa muistivälimuistit) ja kutsuu sitä sekä `ShiftAllowanceHelper.invalidateSalaryCache()`-
#      metodia `wipeLocalAppData()`-tyhjennyksessä.
# 3. NativeShiftsSearchSheet.kt:
#    - Siirtää vapaatekstihakukentän tuloslistan alle suoraan suodatinpillereiden yläpuolelle.
#    - Lisää otsikkoriville selkeän rajausmerkinnän (`Vain tulevat` / `Kaikki merkinnät` / `Kaikki (12 kk)`).
#    - Lisää suodatinpillereiden oikeaan reunaan liukuvärihäivytyksen + `›`-nuolen, joka näkyy
#      automaattisesti aina kun pillereitä voi selata oikealle.
# 4. values/strings.xml & values-fi/strings.xml:
#    - Lisää rajausmerkintöjen lokalisoidut tekstit suomeksi ja englanniksi.
#
# Huom: app/build.gradle.kts-versiota ei koroteta, koska .github/workflows/build.yml hoitaa versionkorotuksen.

import re
import sys
from pathlib import Path


def find_repo_root() -> Path | None:
    for c in [Path("."), Path("numeron-vuorovahti-2-with-light-theme")]:
        if (c / "app/src/main/java/fi/numeron/vuorovahti").is_dir():
            return c
    for p in Path(".").rglob("MainActivity.kt"):
        if ".git" not in p.parts and "build" not in p.parts:
            for parent in p.parents:
                if (parent / "app/src/main/AndroidManifest.xml").exists():
                    return parent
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


NEW_SEARCH_SHEET_KT = r'''package fi.numeron.vuorovahti

import android.animation.ValueAnimator
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.InputType
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.animation.DecelerateInterpolator
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.LinearLayout.HORIZONTAL
import android.widget.LinearLayout.LayoutParams
import android.widget.LinearLayout.VERTICAL
import android.widget.ScrollView
import android.widget.TextView
import androidx.core.animation.addListener
import androidx.core.widget.doAfterTextChanged
import fi.numeron.vuorovahti.NativeShiftsView.Companion.FMT_DATE_SINGLE
import fi.numeron.vuorovahti.NativeShiftsView.Companion.FMT_SHORT_DATE
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.YearMonth
import java.time.temporal.TemporalAdjusters
import java.time.temporal.WeekFields
import java.util.Locale

internal data class SearchRow(
    val date: LocalDate,
    val title: String,
    val subtitle: String,
    val badgeHex: String
)

internal fun NativeShiftsView.showShiftSearchSheet() {
    val cardBg = UiStyleHelper.cardHex(context)
    val altBg = UiStyleHelper.cardAltHex(context)
    val chipBg = UiStyleHelper.headerCellHex(context)
    val accentHex = UiStyleHelper.accentHex(context)
    val primaryColor = UiStyleHelper.parseColorCached(UiStyleHelper.textPrimaryHex(context))
    val secondaryColor = UiStyleHelper.parseColorCached(UiStyleHelper.textSecondaryHex(context))
    val mutedColor = UiStyleHelper.parseColorCached(UiStyleHelper.textMutedHex(context))

    val root = LinearLayout(context).apply {
        orientation = VERTICAL
        setPadding(dp(20), dp(4), dp(20), dp(6))
    }

    val headerRow = LinearLayout(context).apply {
        orientation = HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(0, 0, 0, dp(8))
    }
    headerRow.addView(
        TextView(context).apply {
            text = DemoModeHelper.str(context, R.string.ui_5a61bd57)
            setTextColor(UiStyleHelper.parseColorCached(accentHex))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            setTypeface(typeface, Typeface.BOLD)
            letterSpacing = 0.06f
        },
        LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f)
    )
    val scopeBadgeTv = TextView(context).apply {
        text = DemoModeHelper.str(context, R.string.search_scope_upcoming)
        setTextColor(mutedColor)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
        setTypeface(typeface, Typeface.BOLD)
        background = UiStyleHelper.hairlineBg(context, chipBg, 99f)
        setPadding(dp(8), dp(2), dp(8), dp(2))
    }
    headerRow.addView(scopeBadgeTv, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT))
    root.addView(headerRow, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

    val resultsMaxH = (resources.displayMetrics.heightPixels * 0.44f).toInt().coerceAtLeast(dp(200))
    val resultsHost = LinearLayout(context).apply { orientation = VERTICAL }
    resultsHost.addView(
        TextView(context).apply {
            text = DemoModeHelper.str(context, R.string.ui_4b96051f)
            setTextColor(mutedColor)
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

    var searchQuery = ""
    val searchBox = LinearLayout(context).apply {
        orientation = HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        background = UiStyleHelper.hairlineBg(context, altBg, 12f)
        setPadding(dp(12), dp(2), dp(6), dp(2))
    }
    val editQuery = EditText(context).apply {
        hint = DemoModeHelper.str(context, R.string.search_query_hint)
        setTextColor(primaryColor)
        setHintTextColor(mutedColor)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
        isSingleLine = true
        inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        background = null
        setPadding(0, dp(8), dp(4), dp(8))
    }
    val btnClearQuery = TextView(context).apply {
        text = "✕"
        gravity = Gravity.CENTER
        setTextColor(mutedColor)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
        setTypeface(typeface, Typeface.BOLD)
        visibility = View.GONE
        setPadding(dp(8), dp(6), dp(8), dp(6))
        setOnClickListener {
            UiStyleHelper.performTickHaptic(it)
            editQuery.setText("")
        }
    }
    searchBox.addView(editQuery, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
    searchBox.addView(btnClearQuery, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT))
    root.addView(
        searchBox,
        LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
            topMargin = dp(8)
        }
    )

    val filterRow = LinearLayout(context).apply {
        orientation = HORIZONTAL
        setPadding(0, 0, dp(24), 0)
    }
    val filterScroll = HorizontalScrollView(context).apply {
        isHorizontalScrollBarEnabled = false
        overScrollMode = View.OVER_SCROLL_IF_CONTENT_SCROLLS
        addView(filterRow)
    }
    val cardBgColor = UiStyleHelper.parseColorCached(cardBg)
    val filterFadeRight = FrameLayout(context).apply {
        isClickable = false
        isFocusable = false
        background = GradientDrawable(
            GradientDrawable.Orientation.LEFT_RIGHT,
            intArrayOf(Color.TRANSPARENT, cardBgColor)
        )
        addView(
            TextView(context).apply {
                text = "›"
                setTextColor(mutedColor)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
                setTypeface(typeface, Typeface.BOLD)
                gravity = Gravity.CENTER_VERTICAL or Gravity.END
                setPadding(0, 0, dp(2), dp(2))
            },
            FrameLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT)
        )
    }
    fun updateFilterScrollHint() {
        val canMoreRight = filterScroll.canScrollHorizontally(1)
        filterFadeRight.visibility = if (canMoreRight) View.VISIBLE else View.GONE
    }
    filterScroll.setOnScrollChangeListener { _, _, _, _, _ ->
        updateFilterScrollHint()
    }
    val filterContainer = FrameLayout(context).apply {
        addView(filterScroll, FrameLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        addView(
            filterFadeRight,
            FrameLayout.LayoutParams(dp(30), dp(32), Gravity.END or Gravity.CENTER_VERTICAL)
        )
    }
    root.addView(
        filterContainer,
        LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
            topMargin = dp(8)
            bottomMargin = dp(4)
        }
    )

    val dialog = UiStyleHelper.createBottomSheetDialog(
        context = context,
        contentView = root,
        wrapInScrollView = false,
        dragHeaderExtraPx = dp(48),
        canChildScrollUp = { resultsScroll.scrollY > 0 || resultsScroll.canScrollVertically(-1) }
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
        "FREE_WEEKENDS" to DemoModeHelper.str(context, R.string.ui_fba74a9e),
        "MORNING" to DemoModeHelper.str(context, R.string.ui_7aa8f1bd),
        "EVENING" to DemoModeHelper.str(context, R.string.ui_cd7d34c7),
        "NIGHT" to DemoModeHelper.str(context, R.string.ui_98f9b672),
        "LEAVES" to DemoModeHelper.str(context, R.string.ui_e4be8b72),
        "REQUESTS" to DemoModeHelper.str(context, R.string.nav_requests),
        "NOTES" to DemoModeHelper.str(context, R.string.search_filter_notes),
        "COMPENSATIONS" to DemoModeHelper.str(context, R.string.search_filter_compensations),
        "OTHER_UNIT" to DemoModeHelper.str(context, R.string.search_filter_other_unit)
    )
    val filterButtons = mutableMapOf<String, Button>()
    var loadedDaysMap: Map<LocalDate, CalendarDisplayDay> = emptyMap()
    var loadedYearMonths: Set<YearMonth> = emptySet()
    var maxKnownDate: LocalDate = LocalDate.now()
    var loadedNotesMap: Map<LocalDate, String> = emptyMap()
    var loadedCompsMap: Map<LocalDate, DayCompensation> = emptyMap()
    var loadedRequestsList: List<PersonRequestItem> = emptyList()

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
        val activeQuery = searchQuery.trim()
        val isTextSearch = activeQuery.isNotEmpty()
        filterContainer.alpha = if (isTextSearch) 0.45f else 1f
        scopeBadgeTv.text = when {
            isTextSearch -> DemoModeHelper.str(context, R.string.search_scope_all_cached)
            selectedFilter == "NOTES" || selectedFilter == "COMPENSATIONS" -> DemoModeHelper.str(context, R.string.search_scope_all_entries)
            else -> DemoModeHelper.str(context, R.string.search_scope_upcoming)
        }

        for ((k, b) in filterButtons) {
            val active = (!isTextSearch && k == selectedFilter)
            b.background = if (active) {
                UiStyleHelper.rippleHairlineBg(context, "#1982C4", 99f, "#44FFFFFF", strokeHex = null)
            } else {
                UiStyleHelper.rippleHairlineBg(context, chipBg, 99f, strokeHex = null)
            }
            b.setTextColor(if (active) Color.WHITE else secondaryColor)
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
                        addListener(
                            onCancel = { animCancelled = true },
                            onEnd = {
                                if (!animCancelled) {
                                    resultsScroll.layoutParams = resultsScroll.layoutParams.apply {
                                        height = LayoutParams.WRAP_CONTENT
                                    }
                                    resultsScroll.requestLayout()
                                }
                            }
                        )
                        start()
                    }
                }
            }
            resultsHost.animate().alpha(1f).setDuration(150L).start()
        }

        val today = LocalDate.now()
        val en = DemoModeHelper.isEnglish(context)
        val rows = mutableListOf<SearchRow>()
        val prefs = context.numeronPrefs()
        val morningRgb = prefs.getInt("color_morning_rgb", SettingsDialogHelper.DEFAULT_MORNING_RGB)
        val eveningRgb = prefs.getInt("color_evening_rgb", SettingsDialogHelper.DEFAULT_EVENING_RGB)
        val nightRgb = prefs.getInt("color_night_rgb", SettingsDialogHelper.DEFAULT_NIGHT_RGB)
        val highlightOther = DemoModeHelper.isHighlightOtherLocationEnabled(context)
        val homeUnit = DemoModeHelper.resolveHomeUnitName(context)
        val weekdaysShort = ShiftDomainUtils.getWeekdaysShort(context)

        fun cleanSearchAbsenceTitle(raw: String): String {
            val trimmed = raw.trim()
            return if (trimmed.startsWith("vuosiloma, ennalta tiedetty", ignoreCase = true)) {
                "Vuosiloma"
            } else {
                trimmed
            }
        }

        if (isTextSearch) {
            val qLower = activeQuery.lowercase()
            val allDates = LinkedHashSet<LocalDate>().apply {
                addAll(loadedDaysMap.keys)
                addAll(loadedNotesMap.keys)
                addAll(loadedCompsMap.keys)
            }
            val sortedDates = allDates.sortedDescending()
            for (d in sortedDates) {
                if (rows.size >= 30) break
                val day = loadedDaysMap[d]
                val note = loadedNotesMap[d].orEmpty()
                val comp = loadedCompsMap[d]
                val dow = weekdaysShort[d.dayOfWeek.value - 1]
                val dateLabel = "$dow ${d.format(FMT_DATE_SINGLE)}"
                val dateHit = dateLabel.lowercase().contains(qLower) ||
                    d.format(ShiftDomainUtils.FMT_DATE_PADDED).contains(qLower)

                val matchedParts = mutableListOf<String>()
                var badgeHex = accentHex

                if (day != null) {
                    for (s in day.shifts) {
                        val displayLoc = ShiftDomainUtils.formatDisplayLocation(context, s.location, homeUnit)
                        val shiftHay = listOf(s.startText, s.endText, s.location, displayLoc, s.shiftName, s.role)
                            .joinToString(" ")
                            .lowercase()
                        if (dateHit || shiftHay.contains(qLower)) {
                            val rgb = pickShiftRgb(s, morningRgb, eveningRgb, nightRgb)
                            badgeHex = String.format(Locale.US, "#%06X", 0xFFFFFF and rgb)
                            val locPart = displayLoc.takeIf { it.isNotBlank() }?.let { " • $it" }.orEmpty()
                            matchedParts.add("${s.startText}–${s.endText}$locPart")
                        }
                    }
                    for (a in day.absences) {
                        val cleaned = cleanSearchAbsenceTitle(a.title)
                        if (dateHit || cleaned.lowercase().contains(qLower)) {
                            if (matchedParts.isEmpty()) {
                                badgeHex = if (a.kind == "sick") "#C95B5B" else "#16A34A"
                            }
                            matchedParts.add(cleaned)
                        }
                    }
                    if (day.hasCommentCircle && (qLower.contains("komm") || qLower.contains("comm"))) {
                        if (matchedParts.isEmpty()) badgeHex = "#F59E0B"
                        matchedParts.add(DemoModeHelper.str(context, R.string.search_numeron_comment_tag))
                    }
                }

                if (note.isNotEmpty() && (dateHit || note.lowercase().contains(qLower) || qLower.contains("muist") || qLower.contains("note") || qLower.contains("komm"))) {
                    if (matchedParts.isEmpty()) badgeHex = "#F59E0B"
                    matchedParts.add("✎ ${note.take(64)}")
                }

                if (comp != null) {
                    val amtStr = ShiftAllowanceHelper.formatEuros(comp.amountEuros, en)
                    val compHay = "$amtStr ${comp.label}".lowercase()
                    if (dateHit || compHay.contains(qLower) || qLower.contains("korv") || qLower.contains("häly")) {
                        if (matchedParts.isEmpty()) badgeHex = "#10B981"
                        val lbl = if (comp.label.isNotBlank()) " • ${comp.label}" else ""
                        matchedParts.add("+$amtStr$lbl")
                    }
                }

                if (matchedParts.isNotEmpty()) {
                    rows.add(SearchRow(d, dateLabel, matchedParts.joinToString(" • "), badgeHex))
                }
            }

            if (rows.size < 30) {
                for (item in loadedRequestsList) {
                    if (rows.size >= 30) break
                    val statusStr = ShiftRequestsHelper.resolveStatusLabel(context, item)
                    val reqHay = "${item.type} ${item.info} $statusStr".lowercase()
                    if (reqHay.contains(qLower)) {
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
                        val sub = listOf(typeLabel, item.info, statusStr).filter { it.isNotBlank() }.joinToString(" • ")
                        rows.add(SearchRow(sDate, rangeTitle, sub, accentHex))
                    }
                }
            }
        } else if (selectedFilter == "FREE_WEEKENDS") {
            val anchorMonday = ShiftDomainUtils.resolvePeriodAnchorMonday(context)
            val scheduledPeriodIndices = HashSet<Long>()
            var maxScheduledPeriodEnd: LocalDate? = null
            for ((d, day) in loadedDaysMap) {
                if (day.shifts.isNotEmpty() || day.absences.isNotEmpty()) {
                    val pr = resolvePeriodRange(d, anchorMonday)
                    scheduledPeriodIndices.add(pr.index)
                    if (maxScheduledPeriodEnd == null || pr.end.isAfter(maxScheduledPeriodEnd)) {
                        maxScheduledPeriodEnd = pr.end
                    }
                }
            }
            val effectiveHorizon = maxScheduledPeriodEnd ?: maxKnownDate

            val wf = WeekFields.ISO
            var sat = today.with(TemporalAdjusters.nextOrSame(DayOfWeek.SATURDAY))
            while (!sat.isAfter(effectiveHorizon) && rows.size < 14) {
                val sun = sat.plusDays(1)
                val satYm = YearMonth.from(sat)
                val sunYm = YearMonth.from(sun)
                val satPeriod = resolvePeriodRange(sat, anchorMonday)
                val sunPeriod = resolvePeriodRange(sun, anchorMonday)
                val inScheduledPeriod = (satPeriod.index in scheduledPeriodIndices) || (sunPeriod.index in scheduledPeriodIndices)
                if (inScheduledPeriod && (satYm in loadedYearMonths || sunYm in loadedYearMonths)) {
                    val satDay = loadedDaysMap[sat]
                    val sunDay = loadedDaysMap[sun]
                    val satBusy = (satDay?.shifts?.isNotEmpty() == true) || (satDay?.absences?.isNotEmpty() == true)
                    val sunBusy = (sunDay?.shifts?.isNotEmpty() == true) || (sunDay?.absences?.isNotEmpty() == true)
                    if (!satBusy && !sunBusy) {
                        val wk = sat.get(wf.weekOfWeekBasedYear())
                        val title = "${sat.format(FMT_SHORT_DATE)}–${sun.format(FMT_DATE_SINGLE)}"
                        val sub = DemoModeHelper.str(context, R.string.search_wk_free_weekend, wk)
                        rows.add(SearchRow(sat, title, sub, "#22C55E"))
                    }
                }
                sat = sat.plusWeeks(1)
            }
        } else if (selectedFilter == "LEAVES") {
            val leaveDays = loadedDaysMap.entries
                .filter { !it.key.isBefore(today) && it.value.absences.isNotEmpty() }
                .sortedBy { it.key }
            var idx = 0
            while (idx < leaveDays.size && rows.size < 14) {
                val startEntry = leaveDays[idx]
                val firstAbs = startEntry.value.absences.first()
                val baseTitle = cleanSearchAbsenceTitle(firstAbs.title)
                val normKey = "${firstAbs.kind}|${baseTitle.lowercase()}"
                var endDate = startEntry.key
                var nextIdx = idx + 1
                while (nextIdx < leaveDays.size) {
                    val cand = leaveDays[nextIdx]
                    val candAbs = cand.value.absences.firstOrNull()
                    val candKey = candAbs?.let { "${it.kind}|${cleanSearchAbsenceTitle(it.title).lowercase()}" }
                    if (cand.key == endDate.plusDays(1) && candKey == normKey) {
                        endDate = cand.key
                        nextIdx++
                    } else {
                        break
                    }
                }
                val title = if (startEntry.key == endDate) {
                    startEntry.key.format(FMT_DATE_SINGLE)
                } else {
                    "${startEntry.key.format(FMT_SHORT_DATE)}–${endDate.format(FMT_DATE_SINGLE)}"
                }
                val badge = if (firstAbs.kind == "sick") "#C95B5B" else "#16A34A"
                rows.add(SearchRow(startEntry.key, title, baseTitle, badge))
                idx = nextIdx
            }
        } else if (selectedFilter == "REQUESTS") {
            val upcomingReqs = loadedRequestsList
                .filter { item ->
                    val fromD = item.dateFrom ?: return@filter false
                    val toD = item.dateTo ?: fromD
                    !toD.isBefore(today)
                }
                .sortedBy { it.dateFrom ?: LocalDate.MAX }
            for (item in upcomingReqs.take(14)) {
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
                    else -> accentHex
                }
                val targetJump = if (sDate.isBefore(today)) today else sDate
                rows.add(SearchRow(targetJump, rangeTitle, sub, badgeHex))
            }
        } else if (selectedFilter == "NOTES") {
            val noteDates = LinkedHashSet<LocalDate>().apply {
                addAll(loadedNotesMap.keys)
                loadedDaysMap.forEach { (d, day) ->
                    if (day.hasCommentCircle) add(d)
                }
            }.sortedDescending()
            for (d in noteDates) {
                if (rows.size >= 24) break
                val dow = weekdaysShort[d.dayOfWeek.value - 1]
                val note = loadedNotesMap[d].orEmpty()
                val day = loadedDaysMap[d]
                val shiftPart = day?.shifts?.firstOrNull()?.let { "${it.startText}–${it.endText}" }.orEmpty()
                val textPart = when {
                    note.isNotEmpty() -> "✎ ${note.take(70)}"
                    day?.hasCommentCircle == true -> DemoModeHelper.str(context, R.string.search_numeron_comment_tag)
                    else -> ""
                }
                val sub = listOf(shiftPart, textPart).filter { it.isNotBlank() }.joinToString(" • ")
                rows.add(SearchRow(d, "$dow ${d.format(FMT_DATE_SINGLE)}", sub, "#F59E0B"))
            }
        } else if (selectedFilter == "COMPENSATIONS") {
            val compDates = loadedCompsMap.keys.sortedDescending()
            for (d in compDates) {
                if (rows.size >= 24) break
                val comp = loadedCompsMap[d] ?: continue
                val dow = weekdaysShort[d.dayOfWeek.value - 1]
                val amtStr = "+${ShiftAllowanceHelper.formatEuros(comp.amountEuros, en)}"
                val sub = if (comp.label.isNotBlank()) "$amtStr • ${comp.label}" else amtStr
                rows.add(SearchRow(d, "$dow ${d.format(FMT_DATE_SINGLE)}", sub, "#10B981"))
            }
        } else if (selectedFilter == "OTHER_UNIT") {
            val sortedDates = loadedDaysMap.keys.filter { !it.isBefore(today) }.sorted()
            for (d in sortedDates) {
                if (rows.size >= 20) break
                val day = loadedDaysMap[d] ?: continue
                val dow = weekdaysShort[d.dayOfWeek.value - 1]
                for (s in day.shifts) {
                    if (isOtherLocationShift(s, homeUnit)) {
                        val rgb = pickShiftRgb(s, morningRgb, eveningRgb, nightRgb)
                        val col = String.format(Locale.US, "#%06X", 0xFFFFFF and rgb)
                        val displayLoc = ShiftDomainUtils.formatDisplayLocation(context, s.location, homeUnit)
                        val loc = displayLoc.takeIf { it.isNotBlank() }?.let { " • $it" }.orEmpty()
                        rows.add(SearchRow(d, "$dow ${d.format(FMT_DATE_SINGLE)}", "↗ ${s.startText}–${s.endText}$loc", col))
                    }
                }
            }
        } else {
            val sortedDates = loadedDaysMap.keys.filter { !it.isBefore(today) }.sorted()
            for (d in sortedDates) {
                if (rows.size >= 14) break
                val day = loadedDaysMap[d] ?: continue
                val dow = weekdaysShort[d.dayOfWeek.value - 1]
                for (s in day.shifts) {
                    val kind = classifyShift(s)
                    if (kind.name == selectedFilter) {
                        val rgb = pickShiftRgb(s, morningRgb, eveningRgb, nightRgb)
                        val col = String.format(Locale.US, "#%06X", 0xFFFFFF and rgb)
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
            val emptyRes = if (isTextSearch) {
                R.string.search_empty_query
            } else {
                when (selectedFilter) {
                    "FREE_WEEKENDS" -> R.string.search_empty_free_weekends
                    "MORNING" -> R.string.search_empty_morning
                    "EVENING" -> R.string.search_empty_evening
                    "NIGHT" -> R.string.search_empty_night
                    "LEAVES" -> R.string.search_empty_leaves
                    "REQUESTS" -> R.string.search_empty_requests
                    "NOTES" -> R.string.search_empty_notes
                    "COMPENSATIONS" -> R.string.search_empty_compensations
                    "OTHER_UNIT" -> R.string.search_empty_other_unit
                    else -> R.string.ui_f9a1c7c7
                }
            }
            resultsHost.addView(
                TextView(context).apply {
                    text = DemoModeHelper.str(context, emptyRes)
                    setTextColor(mutedColor)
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
                    setTextColor(primaryColor)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                    setTypeface(typeface, Typeface.BOLD)
                    UiStyleHelper.applyTabularNums(this)
                }
            )
            textCol.addView(
                TextView(context).apply {
                    text = r.subtitle
                    setTextColor(mutedColor)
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

    editQuery.doAfterTextChanged { s ->
        searchQuery = s?.toString().orEmpty()
        btnClearQuery.visibility = if (searchQuery.isNotEmpty()) View.VISIBLE else View.GONE
        renderFilterResults(animate = false)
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
                if (searchQuery.isNotEmpty()) {
                    editQuery.setText("")
                }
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
    filterScroll.post { updateFilterScrollHint() }

    searchLoadJob = scope.launch {
        val collected = withContext(Dispatchers.IO) {
            val map = LinkedHashMap<LocalDate, CalendarDisplayDay>()
            val monthsWithData = LinkedHashSet<YearMonth>()
            val nowYm = YearMonth.now()
            if (DemoModeHelper.isDemoEnabled(context)) {
                val demoShifts = DemoModeHelper.generateDemoWorkShifts(context)
                for (mOff in -6L..5L) {
                    val ym = nowYm.plusMonths(mOff)
                    val data = NumeronCacheStore.buildMonthDisplayFromCachedShifts(demoShifts, ym.year, ym.monthValue)
                    if (data != null) {
                        map.putAll(data.days)
                        monthsWithData.add(ym)
                    }
                }
            } else {
                val cachedShifts by lazy { CalendarSyncHelper.loadCachedShifts(context) }
                for (mOff in -12L..5L) {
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
            val lastShiftDate = map.entries
                .filter { it.value.shifts.isNotEmpty() }
                .maxOfOrNull { it.key }
                ?: nowYm.atEndOfMonth()
            val horizon = resolvePeriodRange(lastShiftDate, ShiftDomainUtils.resolvePeriodAnchorMonday(context)).end
            val allNotes = DayNotesManager.getAllNotes(context)
            val allComps = DayNotesManager.getAllCompensations(context)
            val allReqs = ShiftRequestsHelper.loadDistinctUserRequests(context)
            arrayOf<Any>(map, monthsWithData, horizon, allNotes, allComps, allReqs)
        }
        if (dialog.isShowing) {
            @Suppress("UNCHECKED_CAST")
            loadedDaysMap = collected[0] as Map<LocalDate, CalendarDisplayDay>
            @Suppress("UNCHECKED_CAST")
            loadedYearMonths = collected[1] as Set<YearMonth>
            maxKnownDate = collected[2] as LocalDate
            @Suppress("UNCHECKED_CAST")
            loadedNotesMap = collected[3] as Map<LocalDate, String>
            @Suppress("UNCHECKED_CAST")
            loadedCompsMap = collected[4] as Map<LocalDate, DayCompensation>
            @Suppress("UNCHECKED_CAST")
            loadedRequestsList = collected[5] as List<PersonRequestItem>
            renderFilterResults()
            filterScroll.post { updateFilterScrollHint() }
        }
    }
}
'''

EN_STRINGS = [
    ("search_scope_upcoming", "Upcoming only"),
    ("search_scope_all_entries", "All entries"),
    ("search_scope_all_cached", "All (12 mo)"),
]

FI_STRINGS = [
    ("search_scope_upcoming", "Vain tulevat"),
    ("search_scope_all_entries", "Kaikki merkinnät"),
    ("search_scope_all_cached", "Kaikki (12 kk)"),
]


def patch_strings_xml(path: Path, entries: list[tuple[str, str]]) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text
    to_append = []
    for k, v in entries:
        line = f'    <string name="{k}">{v}</string>'
        pat = re.compile(rf'^[ \t]*<string name="{re.escape(k)}"[^>]*>.*?</string>[ \t]*$', re.MULTILINE | re.DOTALL)
        if pat.search(text):
            text = pat.sub(lambda _m, rep=line: rep, text, count=1)
        else:
            to_append.append(line + "\n")
    if to_append:
        if "</resources>" not in text:
            print(f"  [VIRHE] </resources> ei löytynyt: {path}")
            return False
        text = text.replace("</resources>", "".join(to_append) + "</resources>", 1)
    if text != orig:
        write_text_keep_nl(path, text, nl)
        print(f"  [PÄIVITETTY] {path.relative_to(path.parents[3])}")
        return True
    print(f"  [OK - jo sovellettu] {path.relative_to(path.parents[3])}")
    return False


def patch_demo_mode_helper(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    if '.remove("demo_unit_commute_km_json")' in text:
        print("  [OK - jo sovellettu] DemoModeHelper.kt")
        return False

    anchor = "            .remove(KEY_DEMO_EXTRAS_SEED_DATE)\n            .apply()"
    rep = (
        "            .remove(KEY_DEMO_EXTRAS_SEED_DATE)\n"
        '            .remove("demo_unit_commute_km_json")\n'
        '            .remove("demo_unit_merge_map_json")\n'
        "            .apply()"
    )
    if anchor in text:
        text = text.replace(anchor, rep, 1)
    else:
        print("  [VIRHE] KEY_DEMO_EXTRAS_SEED_DATE-ankkuria ei löytynyt: DemoModeHelper.kt")
        return False

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] DemoModeHelper.kt")
        return True
    return False


def patch_day_notes_manager(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    if "fun clearAllData(context: Context)" in text:
        print("  [OK - jo sovellettu] DayNotesManager.kt")
        return False

    anchor = "    fun getNote(context: Context, date: LocalDate): String {"
    add_fn = """    fun clearAllData(context: Context) {
        synchronized(lock) {
            try { storageFile(context, demo = false).delete() } catch (_: Exception) {}
            try { storageFile(context, demo = true).delete() } catch (_: Exception) {}
            try { compStorageFile(context, demo = false).delete() } catch (_: Exception) {}
            try { compStorageFile(context, demo = true).delete() } catch (_: Exception) {}
            notes.clear()
            compensations.clear()
            loadedForDemo = null
            compLoadedForDemo = null
            version++
        }
    }

"""
    if anchor not in text:
        print("  [VIRHE] getNote-ankkuria ei löytynyt: DayNotesManager.kt")
        return False
    text = text.replace(anchor, add_fn + anchor, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] DayNotesManager.kt")
        return True
    return False


def patch_settings_system_helper(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    if "DayNotesManager.clearAllData(appCtx)" in text and "ShiftAllowanceHelper.invalidateSalaryCache()" in text:
        print("  [OK - jo sovellettu] SettingsSystemHelper.kt")
        return False

    anchor = "        PeriodBalanceManager.clearAllBaselines(appCtx)\n"
    rep = (
        "        PeriodBalanceManager.clearAllBaselines(appCtx)\n"
        "        DayNotesManager.clearAllData(appCtx)\n"
        "        ShiftAllowanceHelper.invalidateSalaryCache()\n"
    )
    if anchor not in text:
        print("  [VIRHE] clearAllBaselines-ankkuria ei löytynyt: SettingsSystemHelper.kt")
        return False
    text = text.replace(anchor, rep, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] SettingsSystemHelper.kt")
        return True
    return False


def patch_search_sheet(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    norm_new = NEW_SEARCH_SHEET_KT.replace("\r\n", "\n")
    if text == norm_new:
        print("  [OK - jo sovellettu] NativeShiftsSearchSheet.kt")
        return False
    write_text_keep_nl(path, norm_new, nl)
    print("  [PÄIVITETTY] NativeShiftsSearchSheet.kt")
    return True


def main() -> int:
    root = find_repo_root()
    if root is None:
        print("[VIRHE] Projektin juurihakemistoa ei löytynyt.")
        return 1

    changed = 0
    for rel, entries in [
        ("app/src/main/res/values/strings.xml", EN_STRINGS),
        ("app/src/main/res/values-fi/strings.xml", FI_STRINGS),
    ]:
        p = root / rel
        if not p.exists():
            print(f"[VIRHE] Tiedostoa ei löytynyt: {rel}")
            return 1
        if patch_strings_xml(p, entries):
            changed += 1

    pkg = root / "app/src/main/java/fi/numeron/vuorovahti"
    for fname, fn in [
        ("DemoModeHelper.kt", patch_demo_mode_helper),
        ("DayNotesManager.kt", patch_day_notes_manager),
        ("SettingsSystemHelper.kt", patch_settings_system_helper),
        ("NativeShiftsSearchSheet.kt", patch_search_sheet),
    ]:
        p = pkg / fname
        if not p.exists():
            print(f"[VIRHE] Tiedostoa ei löytynyt: {fname}")
            return 1
        if fn(p):
            changed += 1

    print(f"\nValmis! Muokattuja tiedostoja: {changed}.")
    print("Huom: app/build.gradle.kts-versiota ei korotettu, koska build.yml hoitaa versionkorotuksen.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
