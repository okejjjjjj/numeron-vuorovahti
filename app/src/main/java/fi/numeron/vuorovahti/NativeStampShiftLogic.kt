package fi.numeron.vuorovahti

import android.graphics.Typeface
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.LinearLayout.HORIZONTAL
import android.widget.LinearLayout.LayoutParams
import android.widget.TextView
import fi.numeron.vuorovahti.NativeStampView.CompletedShiftInfo
import java.time.Duration
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import android.graphics.drawable.GradientDrawable
import android.widget.ImageView
import java.time.Instant
import java.time.YearMonth
import java.time.ZoneId
import kotlin.math.abs
import java.time.temporal.ChronoUnit

/**
 * Leimausnäkymän vuoroaikalaskenta, edistymispalkki, tilapilleri, leimaushistoriataulukko
 * ja etuajassa ulosleimauksen tunnistus (erotettu NativeStampView.kt-tiedostosta).
 */
internal fun NativeStampView.parseStampRowDateTime(row: StampHistoryRow): LocalDateTime? =
    ShiftDomainUtils.parseStampRowDateTime(row)

internal fun NativeStampView.parseShiftBounds(shiftTimes: String, referenceInDt: LocalDateTime?): Pair<LocalDateTime, LocalDateTime>? {
    val m = NativeStampView.SHIFT_BOUNDS_REGEX.find(shiftTimes) ?: return null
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
    if (eTime.isBefore(sTime)) {
        val refTime = referenceInDt?.toLocalTime() ?: LocalTime.now()
        val refMin = refTime.hour * 60 + refTime.minute
        val startMin = sTime.hour * 60 + sTime.minute
        val endPlus2Min = eTime.hour * 60 + eTime.minute + 120
        if (refMin < endPlus2Min && refMin < startMin - 60) {
            startDt = startDt.minusDays(1)
            endDt = endDt.minusDays(1)
        }
    }
    return startDt to endDt
}

internal fun NativeStampView.updateShiftProgressBar(state: StampingPageState, inDt: LocalDateTime?) {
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
    val zone = ZoneId.systemDefault()
    val shiftStartZdt = shiftStart.atZone(zone)
    val shiftEndZdt = shiftEnd.atZone(zone)
    val totalMins = Duration.between(shiftStartZdt, shiftEndZdt).toMinutes()
    if (totalMins <= 0L) {
        shiftProgressContainer.visibility = View.GONE
        return
    }
    val nowZdt = Instant.now().atZone(zone)
    val elapsedMins = Duration.between(shiftStartZdt, nowZdt).toMinutes()
    val remainingMins = Duration.between(nowZdt, shiftEndZdt).toMinutes()
    val ratio = (elapsedMins.toFloat() / totalMins.toFloat()).coerceIn(0f, 1f)
    val pct = (ratio * 100f).toInt().coerceIn(0, 100)

    val statusLabel = when {
        remainingMins > 0L -> {
            val dur = formatDurationCompact(remainingMins)
            DemoModeHelper.str(context, R.string.stamp_remaining_pct, dur, pct)
        }
        remainingMins == 0L -> {
            DemoModeHelper.str(context, R.string.ui_e5cff796)
        }
        else -> {
            val over = formatDurationCompact(-remainingMins)
            DemoModeHelper.str(context, R.string.stamp_overtime_dur, over)
        }
    }
    txtShiftRemaining.text = statusLabel
    val fillColorHex = when {
        remainingMins < 0L -> UiStyleHelper.warningAccentHex(context)
        ratio >= 0.85f -> UiStyleHelper.positiveAccentHex(context)
        else -> UiStyleHelper.accentHex(context)
    }
    shiftProgressFill.background = UiStyleHelper.roundedBg(context, fillColorHex, fillColorHex, 99f, 0)

    val fillWeight = ratio.coerceIn(0.02f, 1f)
    (shiftProgressFill.layoutParams as LayoutParams).weight = fillWeight
    (shiftProgressRest.layoutParams as LayoutParams).weight = (1f - fillWeight).coerceAtLeast(0f)
    shiftProgressTrack.requestLayout()
    shiftProgressContainer.visibility = View.VISIBLE
}

internal fun NativeStampView.detectCompletedShiftToday(state: StampingPageState): CompletedShiftInfo? {
    if (!state.nextDirection.equals("IN", ignoreCase = true)) return null
    if (state.latestStamps.size < 2) return null

    val latest = state.latestStamps[0]
    val prev = state.latestStamps[1]
    if (latest.isIn || !prev.isIn) return null

    val outDt = parseStampRowDateTime(latest) ?: return null
    val inDt = parseStampRowDateTime(prev) ?: return null
    val zone = ZoneId.systemDefault()
    val now = LocalDateTime.now()
    val inZdt = inDt.atZone(zone)
    val outZdt = outDt.atZone(zone)

    if (outDt.toLocalDate() != now.toLocalDate() || outDt.isAfter(now.plusMinutes(5))) {
        return null
    }
    val actualMins = Duration.between(inZdt, outZdt).toMinutes()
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
        val dur = Duration.between(matchedCached.start.atZone(zone), matchedCached.end.atZone(zone)).toMinutes()
        if (dur > 0L) plannedMins = dur
    } else if (state.shiftTimes.isNotBlank() && !displayedIsUpcomingLater) {
        val fb = parseShiftBounds(state.shiftTimes, inDt)
        if (fb != null && abs(Duration.between(fb.first.atZone(zone), inZdt).toMinutes()) <= 4L * 60L) {
            val dur = Duration.between(fb.first.atZone(zone), fb.second.atZone(zone)).toMinutes()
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

internal fun NativeStampView.formatDurationCompact(mins: Long): String {
    val h = mins / 60L
    val m = mins % 60L
    return when {
        h > 0L && m > 0L -> DemoModeHelper.str(context, R.string.dur_hm, h, m)
        h > 0L -> DemoModeHelper.str(context, R.string.dur_h, h)
        else -> DemoModeHelper.str(context, R.string.dur_m, m)
    }
}

internal fun NativeStampView.updateWorkingStatusPill(completedOverride: CompletedShiftInfo? = null) {
    val state = currentState
    if (state == null) {
        workingPillBox.visibility = View.GONE
        workingPulseDot.visibility = View.GONE
        stopWorkingDotPulse()
        shiftProgressContainer.visibility = View.GONE
        return
    }

    if (!state.nextDirection.equals("OUT", ignoreCase = true)) {
        shiftProgressContainer.visibility = View.GONE
        workingPulseDot.visibility = View.GONE
        stopWorkingDotPulse()
        val completed = completedOverride ?: detectCompletedShiftToday(state)
        if (completed != null) {
            val inStr = completed.inDt.format(NativeStampView.FMT_TIME)
            val outStr = completed.outDt.format(NativeStampView.FMT_TIME)
            val durStr = formatDurationCompact(completed.actualMinutes)
            val deltaPart = completed.deltaMinutes?.takeIf { it != 0L }?.let { d ->
                val sign = if (d > 0L) "+" else "−"
                val dStr = formatDurationCompact(abs(d))
                ", $sign$dStr"
            }.orEmpty()
            val label = when {
                completed.isNightShift -> DemoModeHelper.str(context, R.string.ui_502c8ccc)
                else -> DemoModeHelper.str(context, R.string.ui_13c1abf3)
            }
            val (posBg, posBd, posFg) = UiStyleHelper.positiveColors(context)
            txtWorkingPill.setTextColor(UiStyleHelper.parseColorCached(posFg))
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
    val fgColor = UiStyleHelper.parseColorCached(posFg)
    txtWorkingPill.setTextColor(fgColor)
    workingPillBox.background = UiStyleHelper.hairlineBg(context, posBg, 99f, posBd)
    workingPulseDot.background = GradientDrawable().apply {
        shape = GradientDrawable.OVAL
        setColor(fgColor)
    }
    workingPulseDot.visibility = View.VISIBLE

    if (inDt != null && !inDt.isAfter(now.plusMinutes(2))) {
        val zone = ZoneId.systemDefault()
        val mins = Duration.between(inDt.atZone(zone), Instant.now().atZone(zone)).toMinutes().coerceAtLeast(0L)
        if (mins <= 20L * 60L) {
            val timeStr = inDt.format(NativeStampView.FMT_TIME)
            val durStr = formatDurationCompact(mins)
            txtWorkingPill.text = DemoModeHelper.str(context, R.string.stamp_pill_clocked_in, timeStr, durStr)
            workingPillBox.visibility = View.VISIBLE
            startWorkingDotPulse()
            return
        }
    }

    txtWorkingPill.text = DemoModeHelper.str(context, R.string.ui_358da699)
    workingPillBox.visibility = View.VISIBLE
    startWorkingDotPulse()
}

internal data class NextShiftDisplayModel(
    val startDate: LocalDate,
    val startTime: LocalTime,
    val endTimeText: String,
    val location: String
)

internal fun NativeStampView.formatNextUpcomingShiftText(model: NextShiftDisplayModel?): String? {
    if (model == null) return null
    val daysAhead = ChronoUnit.DAYS.between(LocalDate.now(), model.startDate)
    val dow = ShiftDomainUtils.getWeekdaysShort(context)[model.startDate.dayOfWeek.value - 1]
    val whenPart = if (daysAhead in 0L..6L) {
        dow
    } else {
        "$dow ${model.startDate.format(NativeStampView.FMT_SHORT_DATE)}"
    }
    val timePart = "${model.startTime.format(NativeStampView.FMT_TIME)}–${model.endTimeText}"
    val displayLoc = ShiftDomainUtils.formatDisplayLocation(context, model.location)
    val locPart = displayLoc.takeIf { it.isNotBlank() }?.let { " • $it" }.orEmpty()
    return DemoModeHelper.str(context, R.string.stamp_next_shift, whenPart, timePart, locPart)
}

internal fun NativeStampView.findNextUpcomingShiftModel(
    preloadedShifts: List<WorkShift>? = null,
    allowDiskFallback: Boolean = true
): NextShiftDisplayModel? {
    val now = LocalDateTime.now()
    val shifts = preloadedShifts ?: if (allowDiskFallback) {
        if (DemoModeHelper.isDemoEnabled(context)) {
            DemoModeHelper.generateDemoWorkShifts(context)
        } else {
            CalendarSyncHelper.loadCachedShifts(context)
        }
    } else {
        null
    }

    val nextFromShifts = shifts
        ?.filter { !it.isAllDayLeave && it.start.isAfter(now) }
        ?.minByOrNull { it.start }

    if (nextFromShifts != null) {
        return NextShiftDisplayModel(
            startDate = nextFromShifts.start.toLocalDate(),
            startTime = nextFromShifts.start.toLocalTime(),
            endTimeText = nextFromShifts.end.format(NativeStampView.FMT_TIME),
            location = nextFromShifts.location
        )
    }

    if (allowDiskFallback && !DemoModeHelper.isDemoEnabled(context)) {
        val today = now.toLocalDate()
        val months = listOf(YearMonth.from(today), YearMonth.from(today).plusMonths(1))
        var bestDt: LocalDateTime? = null
        var bestModel: NextShiftDisplayModel? = null
        for (ym in months) {
            val monthCache = NumeronCacheStore.loadMonthDisplayCache(context, ym.year, ym.monthValue) ?: continue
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
                        bestModel = NextShiftDisplayModel(
                            startDate = d,
                            startTime = sTime,
                            endTimeText = eTime?.format(NativeStampView.FMT_TIME) ?: sh.endText,
                            location = sh.location
                        )
                    }
                }
            }
        }
        if (bestModel != null) {
            return bestModel
        }
    }
    return null
}

internal fun NativeStampView.renderStampsTable(rows: List<StampHistoryRow>) {
    stampsListContainer.removeAllViews()
    val mutedHex = UiStyleHelper.textMutedHex(context)
    val dividerColor = UiStyleHelper.parseColorCached(UiStyleHelper.gridDividerHex(context))

    if (rows.isEmpty()) {
        stampsListContainer.addView(
            TextView(context).apply {
                text = DemoModeHelper.str(context, R.string.ui_28b74b72)
                setTextColor(UiStyleHelper.parseColorCached(mutedHex))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
                setPadding(0, dp(6), 0, dp(6))
            }
        )
        return
    }

    val secondaryColor = UiStyleHelper.parseColorCached(UiStyleHelper.textSecondaryHex(context))
    val strongColor = UiStyleHelper.parseColorCached(UiStyleHelper.textStrongHex(context))
    val posColors = UiStyleHelper.positiveColors(context)
    val negColors = UiStyleHelper.negativeColors(context)
    val posFgColor = UiStyleHelper.parseColorCached(posColors.third)
    val negFgColor = UiStyleHelper.parseColorCached(negColors.third)

    val normalizedDays = rows.map { r ->
        val raw = r.dayText.trim()
        val parsed = ShiftDomainUtils.parseFlexibleServerDate(raw)
        if (parsed != null && raw.contains('.')) parsed.format(ShiftDomainUtils.FMT_DATE_SINGLE) else raw
    }
    val cardBgColor = UiStyleHelper.parseColorCached(UiStyleHelper.cardHex(context))

    for (i in rows.indices) {
        val row = rows[i]
        val curDayKey = normalizedDays[i]
        val sameAsPrev = i > 0 && normalizedDays[i - 1] == curDayKey && curDayKey.isNotEmpty()
        val sameAsNext = i < rows.lastIndex && normalizedDays[i + 1] == curDayKey && curDayKey.isNotEmpty()

        if (i > 0 && !sameAsPrev) {
            val divider = View(context).apply {
                setBackgroundColor(dividerColor)
            }
            stampsListContainer.addView(
                divider,
                LayoutParams(LayoutParams.MATCH_PARENT, 1).apply {
                    marginStart = dp(26)
                }
            )
        }

        val rowView = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(2), 0, dp(2), 0)
            minimumHeight = dp(48)
            if (row.rowId.isNotEmpty()) {
                background = UiStyleHelper.rippleTransparentBg(context, 10f)
                setOnClickListener { showStampFormSheet(stampId = row.rowId.toLongOrNull()) }
            }
        }

        // Saumaton pystyaikajana: ulottuu täyteen rivikorkeuteen ilman rakoa saman päivän parissa
        val timelineRail = FrameLayout(context)
        val lineW = dp(2)
        val railTrack = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
        }
        railTrack.addView(
            View(context).apply {
                if (sameAsPrev) setBackgroundColor(dividerColor)
            },
            LayoutParams(lineW, 0, 1f)
        )
        railTrack.addView(
            View(context).apply {
                if (sameAsNext) setBackgroundColor(dividerColor)
            },
            LayoutParams(lineW, 0, 1f)
        )
        timelineRail.addView(
            railTrack,
            FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT)
        )
        val dotCol = if (row.isIn) posFgColor else negFgColor
        timelineRail.addView(
            View(context).apply {
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(dotCol)
                    setStroke(dp(1), cardBgColor)
                }
            },
            FrameLayout.LayoutParams(dp(9), dp(9), Gravity.CENTER)
        )
        rowView.addView(
            timelineRail,
            LayoutParams(dp(20), LayoutParams.MATCH_PARENT).apply {
                marginEnd = dp(6)
            }
        )

        val dayTv = TextView(context).apply {
            text = curDayKey
            setTextColor(secondaryColor)
            alpha = if (sameAsPrev) 0.52f else 1f
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            setPadding(0, dp(10), 0, dp(10))
            UiStyleHelper.applyTabularNums(this)
        }
        rowView.addView(dayTv, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))

        val timeTv = TextView(context).apply {
            text = row.timeText
            gravity = Gravity.END
            setTextColor(strongColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f)
            setTypeface(typeface, Typeface.BOLD)
            UiStyleHelper.applyTabularNums(this)
        }
        rowView.addView(
            timeTv,
            LayoutParams(dp(56), LayoutParams.WRAP_CONTENT).apply {
                marginEnd = dp(14)
            }
        )

        val (badgeBg, badgeBorder, badgeFgHex) = if (row.isIn) posColors else negColors
        val badgeFgColor = if (row.isIn) posFgColor else negFgColor
        val dirIconRes = if (row.isIn) R.drawable.ic_notif_stamp_in else R.drawable.ic_notif_stamp_out
        val dirBadge = TextView(context).apply {
            text = DemoModeHelper.str(context, if (row.isIn) R.string.stamp_dir_in else R.string.stamp_dir_out)
            setTextColor(badgeFgColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            setTypeface(typeface, Typeface.BOLD)
            gravity = Gravity.CENTER
            compoundDrawablePadding = dp(5)
            setCompoundDrawables(
                UiStyleHelper.tintedIconDrawable(context, dirIconRes, badgeFgHex, 13),
                null,
                null,
                null
            )
            background = UiStyleHelper.hairlineBg(context, badgeBg, 9f, badgeBorder)
            setPadding(dp(8), dp(4), dp(8), dp(4))
        }
        rowView.addView(dirBadge, LayoutParams(dp(78), LayoutParams.WRAP_CONTENT))

        if (row.rowId.isNotEmpty()) {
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

internal fun NativeStampView.recentStampTimeLabel(): String? {
    val nowMs = System.currentTimeMillis()
    if (lastSuccessfulStampMs > 0L && (nowMs - lastSuccessfulStampMs) in 0L..(4L * 60_000L)) {
        return Instant.ofEpochMilli(lastSuccessfulStampMs)
            .atZone(ZoneId.systemDefault())
            .toLocalTime()
            .format(NativeStampView.FMT_TIME)
    }
    val latest = currentState?.latestStamps?.firstOrNull() ?: return null
    val dt = parseStampRowDateTime(latest) ?: return null
    val diffMins = Duration.between(dt, LocalDateTime.now()).toMinutes()
    return if (diffMins in 0L..4L) dt.format(NativeStampView.FMT_TIME) else null
}

internal fun NativeStampView.findUpcomingShiftStartForClockIn(state: StampingPageState): LocalDateTime? {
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

internal fun NativeStampView.isClockInReadyWindow(state: StampingPageState): Boolean {
    val shiftStart = findUpcomingShiftStartForClockIn(state) ?: return false
    val now = LocalDateTime.now()
    return !now.isBefore(shiftStart.minusMinutes(90))
}


internal fun NativeStampView.findActiveShiftEndForClockOut(state: StampingPageState): LocalDateTime? {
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
    return bounds?.second
}

internal fun NativeStampView.isClockOutReadyWindow(state: StampingPageState): Boolean {
    val shiftEnd = findActiveShiftEndForClockOut(state) ?: return true
    val zone = ZoneId.systemDefault()
    val nowZdt = Instant.now().atZone(zone)
    val endZdt = shiftEnd.atZone(zone)
    return nowZdt.isBefore(endZdt.minusHours(16)) || !nowZdt.isBefore(endZdt.minusMinutes(90))
}

internal fun NativeStampView.detectEarlyClockOut(state: StampingPageState): Pair<Long, LocalDateTime>? {
    val shiftEnd = findActiveShiftEndForClockOut(state) ?: return null
    val zone = ZoneId.systemDefault()
    val remainingMins = Duration.between(Instant.now().atZone(zone), shiftEnd.atZone(zone)).toMinutes()
    return if (remainingMins in 30L..(16L * 60L)) {
        remainingMins to shiftEnd
    } else {
        null
    }
}
internal data class VacationCountdownModel(
    val startDate: LocalDate,
    val daysUntil: Int,
    val shiftsRemaining: Int?
)

internal fun NativeStampView.formatVacationCountdownText(model: VacationCountdownModel?): String? {
    if (model == null) return null
    val rem = model.shiftsRemaining
    return if (rem != null && rem > 0) {
        val shWord = DemoModeHelper.str(context, if (rem == 1) R.string.shift_word_one else R.string.shift_word_many)
        DemoModeHelper.str(context, R.string.stamp_vacation_countdown_shifts_days, rem, shWord, model.daysUntil)
    } else {
        DemoModeHelper.str(context, R.string.stamp_vacation_countdown_days_only, model.daysUntil)
    }
}

internal fun NativeStampView.findUpcomingVacationCountdown(
    preloadedShifts: List<WorkShift>? = null,
    allowDiskFallback: Boolean = true
): VacationCountdownModel? {
    val shifts = preloadedShifts ?: if (allowDiskFallback) {
        if (DemoModeHelper.isDemoEnabled(context)) {
            DemoModeHelper.generateDemoWorkShifts(context)
        } else {
            CalendarSyncHelper.loadCachedShifts(context)
        }
    } else {
        null
    }
    if (shifts.isNullOrEmpty()) return null

    val today = LocalDate.now()
    val now = LocalDateTime.now()

    fun isVacationLeave(ws: WorkShift): Boolean {
        if (!ws.isAllDayLeave) return false
        val t = ws.title.lowercase()
        if (t.contains("sair") || t.contains("sick") || t.contains("hoitovapaa")) return false
        return t.contains("loma") ||
            t.contains("säästövapaa") ||
            t.contains("annual leave") ||
            t.contains("vacation")
    }

    // Älä näytä lomalaskuria, jos käyttäjä on jo lomalla tänään
    val onVacationToday = shifts.any { ws ->
        isVacationLeave(ws) &&
            !ws.start.toLocalDate().isAfter(today) &&
            ws.end.toLocalDate().isAfter(today)
    }
    if (onVacationToday) return null

    // Etsitään seuraava vähintään 3 pv mittainen tuleva lomajakso seuraavan 120 pv sisällä
    val upcomingVac = shifts
        .filter { ws ->
            if (!isVacationLeave(ws)) return@filter false
            val sDate = ws.start.toLocalDate()
            val eExcl = ws.end.toLocalDate()
            val lenDays = ChronoUnit.DAYS.between(sDate, eExcl)
            val daysUntil = ChronoUnit.DAYS.between(today, sDate)
            lenDays >= 3L && daysUntil in 1L..120L
        }
        .minByOrNull { it.start }
        ?: return null

    val vacStart = upcomingVac.start.toLocalDate()
    val daysUntil = ChronoUnit.DAYS.between(today, vacStart).toInt()
    val lastScheduledWorkDate = shifts
        .asSequence()
        .filter { !it.isAllDayLeave }
        .map { it.start.toLocalDate() }
        .maxOrNull()

    val shiftsRemaining = if (lastScheduledWorkDate != null && !vacStart.isAfter(lastScheduledWorkDate.plusDays(10))) {
        shifts.count { ws ->
            !ws.isAllDayLeave &&
                ws.end.isAfter(now) &&
                ws.start.toLocalDate().isBefore(vacStart)
        }
    } else {
        null
    }

    return VacationCountdownModel(
        startDate = vacStart,
        daysUntil = daysUntil,
        shiftsRemaining = shiftsRemaining
    )
}
