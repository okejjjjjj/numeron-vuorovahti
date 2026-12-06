package fi.numeron.vuorovahti

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Typeface
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.LinearLayout.HORIZONTAL
import android.widget.LinearLayout.LayoutParams
import android.widget.LinearLayout.VERTICAL
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import fi.numeron.vuorovahti.NativeShiftsView.Companion.EN_WEEKDAYS
import fi.numeron.vuorovahti.NativeShiftsView.Companion.FI_WEEKDAYS
import fi.numeron.vuorovahti.NativeShiftsView.Companion.FMT_DATE_PADDED
import fi.numeron.vuorovahti.NativeShiftsView.Companion.FMT_DATE_SINGLE
import fi.numeron.vuorovahti.NativeShiftsView.Companion.FMT_SHORT_DATE
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.YearMonth
import kotlin.math.abs
import android.view.KeyEvent
import java.time.temporal.WeekFields
import android.widget.Toast

internal fun NativeShiftsView.buildDemoWeekEntries(wkMon: LocalDate): List<DayListEntry> {
    val demoShifts = DemoModeHelper.generateDemoWorkShifts(context)
    val weekLabel = "${wkMon.format(FMT_SHORT_DATE)}–${wkMon.plusDays(6).format(FMT_DATE_SINGLE)}"
    val monthCache = HashMap<YearMonth, MonthDisplayData?>()
    val entries = ArrayList<DayListEntry>(7)
    for (off in 0L..6L) {
        val d = wkMon.plusDays(off)
        val ym = YearMonth.from(d)
        val monthData = monthCache.getOrPut(ym) {
            NumeronCacheStore.buildMonthDisplayFromCachedShifts(demoShifts, ym.year, ym.monthValue)
        }
        val dayData = monthData?.days?.get(d)
        val comments = if (d == LocalDate.now()) {
            listOf(DemoModeHelper.str(context, R.string.ui_84aaccd8))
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

internal fun NativeShiftsView.isNewRequestBlockedForPeriod(targetDate: LocalDate): Boolean =
    ShiftDomainUtils.isNewRequestBlockedForPeriod(context, targetDate)

internal fun NativeShiftsView.showSurroundingDaysListSheet(initialDate: LocalDate, onDismissReturn: (() -> Unit)? = null) {
    val en = DemoModeHelper.isEnglish(context)
    val accentHex = UiStyleHelper.accentHex(context)
    val accentColor = UiStyleHelper.parseColorCached(accentHex)
    val cardHex = UiStyleHelper.cardHex(context)
    val altBg = UiStyleHelper.cardAltHex(context)
    val btnBg = UiStyleHelper.headerCellHex(context)
    val primaryColor = UiStyleHelper.parseColorCached(UiStyleHelper.textPrimaryHex(context))
    val softColor = UiStyleHelper.parseColorCached(UiStyleHelper.textSoftHex(context))
    val mutedColor = UiStyleHelper.parseColorCached(UiStyleHelper.textMutedHex(context))
    val holidayColor = UiStyleHelper.parseColorCached(UiStyleHelper.holidayTextHex(context))
    val prefs = context.getSharedPreferences("NumeronPrefs", Context.MODE_PRIVATE)
    val morningRgb = prefs.getInt("color_morning_rgb", SettingsDialogHelper.DEFAULT_MORNING_RGB)
    val eveningRgb = prefs.getInt("color_evening_rgb", SettingsDialogHelper.DEFAULT_EVENING_RGB)
    val nightRgb = prefs.getInt("color_night_rgb", SettingsDialogHelper.DEFAULT_NIGHT_RGB)
    val showHolidays = prefs.getBoolean("show_finnish_holidays", true)
    val showShortRest = prefs.getBoolean("show_short_rest_warning", true)
    val highlightOther = prefs.getBoolean("highlight_other_location_shifts", false)
    val homeUnit = prefs.getString("home_unit_name", "").orEmpty()

    val screenH = resources.displayMetrics.heightPixels
    val listMaxH = (screenH * 0.66f).toInt().coerceAtLeast(dp(340))

    val root = LinearLayout(context).apply {
        orientation = VERTICAL
        setPadding(dp(18), dp(2), dp(18), dp(6))
    }

    root.addView(
        TextView(context).apply {
            text = DemoModeHelper.str(context, R.string.ui_24b39b86)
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
        text = DemoModeHelper.str(context, R.string.ui_448458fe)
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
        text = DemoModeHelper.str(context, R.string.ui_ccadf1b8)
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
    val weekFields = WeekFields.ISO

    fun renderEntries(entries: List<DayListEntry>, focusDate: LocalDate?) {
        itemsHost.removeAllViews()
        var targetView: View? = null
        val weekHasWorkOrAbsence = entries.any { it.shifts.isNotEmpty() || it.absences.isNotEmpty() }
        val combinedMap = buildCombinedDayMap()
        val cachedUserRequests = ShiftRequestsHelper.loadDistinctUserRequests(context)
        val anchorMonday = ShiftDomainUtils.resolvePeriodAnchorMonday(context)
        val balanceEnabled = PeriodBalanceManager.isEnabled(context) && !DemoModeHelper.isDemoEnabled(context)
        val availableMonths = combinedMap.keys.mapTo(LinkedHashSet()) { YearMonth.from(it).toString() }
        val periodBalanceCache = HashMap<LocalDate, PeriodBalanceResult?>()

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
                    text = DemoModeHelper.str(context, R.string.ui_0e466331)
                    setTextColor(softColor)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                    setTypeface(null, Typeface.BOLD)
                    background = UiStyleHelper.rippleHairlineBg(context, btnBg, 99f)
                    setPadding(dp(8), dp(3), dp(8), dp(3))
                    setOnClickListener {
                        UiStyleHelper.performTickHaptic(it)
                        returnedToParent = true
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

            val entryPeriod = resolvePeriodRange(entry.date, anchorMonday)
            val entryDayBalance = if (balanceEnabled) {
                periodBalanceCache.getOrPut(entryPeriod.start) {
                    PeriodBalanceManager.computePeriodBalance(
                        context = context,
                        periodStart = entryPeriod.start,
                        periodEnd = entryPeriod.end,
                        combinedDayMap = combinedMap,
                        availableMonths = availableMonths
                    )
                }?.dayDetails?.get(entry.date)
            } else {
                null
            }

            var dayHasContent = false
            val entryShortRestMins = if (showShortRest) computeShortRestMinutes(entry.date, combinedMap) else null
            if (entryShortRestMins != null) {
                dayHasContent = true
                val rh = entryShortRestMins / 60L
                val rm = entryShortRestMins % 60L
                val durStr = if (en) {
                    if (rm > 0L) "${rh}h ${rm}m" else "${rh}h"
                } else {
                    if (rm > 0L) "$rh h $rm min" else "$rh h"
                }
                val (wBg, wBd, wFg) = UiStyleHelper.warningColors(context)
                dayCard.addView(
                    TextView(context).apply {
                        text = if (en) {
                            "Short rest: $durStr since previous shift"
                        } else {
                            "Lyhyt lepoaika: $durStr edellisestä vuorosta"
                        }
                        setTextColor(UiStyleHelper.parseColorCached(wFg))
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                        setTypeface(null, Typeface.BOLD)
                        compoundDrawablePadding = dp(6)
                        setCompoundDrawables(
                            UiStyleHelper.tintedIconDrawable(context, R.drawable.ic_warning, UiStyleHelper.warningIconHex(context), 14),
                            null,
                            null,
                            null
                        )
                        background = UiStyleHelper.hairlineBg(context, wBg, 8f, wBd)
                        setPadding(dp(10), dp(6), dp(10), dp(6))
                        UiStyleHelper.applyTabularNums(this)
                    },
                    LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { topMargin = dp(6) }
                )
            }
            if (entryDayBalance != null && entryDayBalance.isCreditedSick) {
                dayHasContent = true
                val credMin = (entryDayBalance.plannedMinutes - entryDayBalance.actualMinutes).coerceAtLeast(0)
                val credH = PeriodBalanceManager.formatHoursDecimal(credMin, en)
                val timesPart = if (entryDayBalance.plannedStartText.isNotEmpty()) {
                    " ${entryDayBalance.plannedStartText}–${entryDayBalance.plannedEndText}"
                } else {
                    ""
                }
                val (nBg, nBd, nFg) = UiStyleHelper.negativeColors(context)
                dayCard.addView(
                    TextView(context).apply {
                        text = if (en) {
                            "Credited sick leave:$timesPart ($credH h) — no negative balance"
                        } else {
                            "Hyvitetty sairausloma:$timesPart ($credH h) — ei kerrytä miinussaldoa"
                        }
                        setTextColor(UiStyleHelper.parseColorCached(nFg))
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                        setTypeface(null, Typeface.BOLD)
                        background = UiStyleHelper.hairlineBg(context, nBg, 8f, nBd)
                        setPadding(dp(10), dp(6), dp(10), dp(6))
                        UiStyleHelper.applyTabularNums(this)
                    },
                    LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { topMargin = dp(6) }
                )
            }
            for (sh in entry.shifts) {
                dayHasContent = true
                val bgRgb = pickShiftRgb(sh, morningRgb, eveningRgb, nightRgb)
                val fgCol = UiStyleHelper.shiftBadgeTextColor(context, bgRgb)
                val isOtherLocList = highlightOther && isOtherLocationShift(sh, homeUnit)
                val locClean = sh.location.replace(NativeShiftsView.LEADING_NUMS_REGEX, "").trim()
                val locWithTag = if (isOtherLocList) {
                    val tag = DemoModeHelper.str(context, R.string.ui_d38cd966)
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

            val showPastWeekComparison = balanceEnabled &&
                hasPastPlannedVsActualDiff(entry.date, entry.shifts, entryDayBalance)
            if (showPastWeekComparison && entryDayBalance != null) {
                dayHasContent = true
                val diffMin = entryDayBalance.actualMinutes - entryDayBalance.plannedMinutes
                val diffStr = PeriodBalanceManager.formatSignedExact(diffMin, en)
                val plannedDur = formatShiftDurationExact(entryDayBalance.plannedMinutes, en)
                val actualDur = formatShiftDurationExact(entryDayBalance.actualMinutes, en)
                val (cBg, cBd, cFg) = when {
                    diffMin > 0 -> UiStyleHelper.positiveColors(context)
                    diffMin < 0 -> UiStyleHelper.negativeColors(context)
                    else -> UiStyleHelper.infoColors(context)
                }
                val cmpBox = LinearLayout(context).apply {
                    orientation = VERTICAL
                    background = UiStyleHelper.hairlineBg(context, cBg, 8f, cBd)
                    setPadding(dp(10), dp(5), dp(10), dp(5))
                }
                cmpBox.addView(
                    TextView(context).apply {
                        text = if (en) {
                            "Planned: ${entryDayBalance.plannedStartText}–${entryDayBalance.plannedEndText} ($plannedDur)"
                        } else {
                            "Suunniteltu: ${entryDayBalance.plannedStartText}–${entryDayBalance.plannedEndText} ($plannedDur)"
                        }
                        setTextColor(mutedColor)
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                        UiStyleHelper.applyTabularNums(this)
                    }
                )
                cmpBox.addView(
                    TextView(context).apply {
                        text = if (en) {
                            "Actual: ${entry.shifts.first().startText}–${entry.shifts.last().endText} ($actualDur) • $diffStr"
                        } else {
                            "Toteutunut: ${entry.shifts.first().startText}–${entry.shifts.last().endText} ($actualDur) • $diffStr"
                        }
                        setTextColor(UiStyleHelper.parseColorCached(cFg))
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                        setTypeface(null, Typeface.BOLD)
                        setPadding(0, dp(1), 0, 0)
                        UiStyleHelper.applyTabularNums(this)
                    }
                )
                dayCard.addView(
                    cmpBox,
                    LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { topMargin = dp(6) }
                )
            }

            if (entryDayBalance != null &&
                !entryDayBalance.isCreditedSick &&
                entryDayBalance.changeKind != DayShiftChangeKind.NONE &&
                !(showPastWeekComparison && entryDayBalance.changeKind == DayShiftChangeKind.CHANGED)
            ) {
                val relDate = entryDayBalance.relatedMoveDate
                val relLabel = if (relDate != null) {
                    val relDow = (if (en) EN_WEEKDAYS else FI_WEEKDAYS)[relDate.dayOfWeek.value - 1]
                    "$relDow ${relDate.format(FMT_SHORT_DATE)}"
                } else {
                    ""
                }
                val chNote = when (entryDayBalance.changeKind) {
                    DayShiftChangeKind.CHANGED -> if (en) {
                        "Changed from original: ${entryDayBalance.plannedStartText}–${entryDayBalance.plannedEndText}"
                    } else {
                        "Muuttunut alkuperäisestä: ${entryDayBalance.plannedStartText}–${entryDayBalance.plannedEndText}"
                    }
                    DayShiftChangeKind.REMOVED -> {
                        val base = if (en) {
                            "Original shift removed (${entryDayBalance.plannedStartText}–${entryDayBalance.plannedEndText})"
                        } else {
                            "Alkuperäinen vuoro poistunut (${entryDayBalance.plannedStartText}–${entryDayBalance.plannedEndText})"
                        }
                        if (relLabel.isNotEmpty()) "$base • → $relLabel" else base
                    }
                    DayShiftChangeKind.ADDED -> {
                        val base = DemoModeHelper.str(context, R.string.ui_8ae24e96)
                        if (relLabel.isNotEmpty()) "$base • ← $relLabel" else base
                    }
                    DayShiftChangeKind.NONE -> ""
                }
                if (chNote.isNotEmpty()) {
                    dayHasContent = true
                    val (iBg, iBd, iFg) = UiStyleHelper.infoColors(context)
                    dayCard.addView(
                        TextView(context).apply {
                            text = chNote
                            setTextColor(UiStyleHelper.parseColorCached(iFg))
                            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                            setTypeface(null, Typeface.BOLD)
                            background = UiStyleHelper.hairlineBg(context, iBg, 8f, iBd)
                            setPadding(dp(10), dp(5), dp(10), dp(5))
                            UiStyleHelper.applyTabularNums(this)
                        },
                        LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { topMargin = dp(6) }
                    )
                }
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
                        setTextColor(UiStyleHelper.parseColorCached(abFg))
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
                        text = (DemoModeHelper.str(context, R.string.ui_ab145813)) + entry.comments.joinToString("; ")
                        setTextColor(UiStyleHelper.parseColorCached(cFg))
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
                val prefix = DemoModeHelper.str(context, R.string.ui_08f75b9d)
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
                        setTextColor(UiStyleHelper.parseColorCached(rFg))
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
                            val blockReason = getNewRequestBlockReason(entry.date, en)
                            if (blockReason != null) {
                                Toast.makeText(context, blockReason, Toast.LENGTH_SHORT).show()
                                return@setOnClickListener
                            }
                            UiStyleHelper.performTickHaptic(it)
                            returnedToParent = true
                            dialog.dismiss()
                            onOpenRequestSheet(entry.date, oReq.requestTypeId, oReq.typeName)
                        }
                    }
                    rRow.addView(
                        TextView(context).apply {
                            text = oReq.typeName
                            setTextColor(UiStyleHelper.parseColorCached(rFg))
                            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                            setTypeface(null, Typeface.BOLD)
                        },
                        LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f)
                    )
                    rRow.addView(
                        TextView(context).apply {
                            text = oReq.count.toString()
                            setTextColor(UiStyleHelper.parseColorCached(rFg))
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
                        text = DemoModeHelper.str(context, R.string.ui_be5b76af)
                        setTextColor(mutedColor)
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                        setPadding(0, dp(4), 0, 0)
                    }
                )
            } else if (!dayHasContent) {
                dayCard.addView(
                    TextView(context).apply {
                        text = DemoModeHelper.str(context, R.string.ui_a638e01a)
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
        if (keyCode == KeyEvent.KEYCODE_BACK &&
            event.action == KeyEvent.ACTION_UP &&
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
