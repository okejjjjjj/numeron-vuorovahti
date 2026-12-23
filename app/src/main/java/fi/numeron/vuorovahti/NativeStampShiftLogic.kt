package fi.numeron.vuorovahti

import android.graphics.Typeface
import android.util.TypedValue
import android.view.Gravity
import android.view.View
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
import android.content.Context
import android.graphics.Canvas
import android.graphics.DashPathEffect
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.widget.Button
import android.widget.LinearLayout.VERTICAL
import androidx.core.graphics.ColorUtils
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

internal fun NativeStampView.countExactClockOutStreak(rows: List<StampHistoryRow>): Int {
    if (rows.size < 2) return 0
    val shifts = cachedWorkShifts.orEmpty().filter { !it.isAllDayLeave }
    if (shifts.isEmpty()) return 0
    var streak = 0
    var i = 0
    while (i + 1 < rows.size) {
        val cur = rows[i]
        val prev = rows[i + 1]
        if (!cur.isIn && prev.isIn) {
            val outDt = parseStampRowDateTime(cur)
            val inDt = parseStampRowDateTime(prev)
            if (outDt != null && inDt != null) {
                val actualMins = Duration.between(inDt, outDt).toMinutes()
                val matched = shifts
                    .map { it to kotlin.math.abs(Duration.between(it.start, inDt).toMinutes()) }
                    .filter { it.second <= 4L * 60L }
                    .minByOrNull { it.second }
                    ?.first
                if (matched != null) {
                    val plannedMins = Duration.between(matched.start, matched.end).toMinutes()
                    if (plannedMins > 0L && actualMins == plannedMins) {
                        streak++
                        i += 2
                        continue
                    } else {
                        break
                    }
                }
            }
        }
        i++
    }
    return streak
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
            val en = DemoModeHelper.isEnglish(context)
            val streakBanner = CareerEasterEggHelper.detectCompletedStreakFinish(
                shifts = cachedWorkShifts.orEmpty(),
                completedOutDt = completed.outDt,
                en = en
            )
            val exactStreak = countExactClockOutStreak(state.latestStamps)
            val (posBg, posBd, posFg) = UiStyleHelper.positiveColors(context)
            val (infoBg, infoBd, infoFg) = UiStyleHelper.infoColors(context)

            if (streakBanner != null) {
                txtWorkingPill.setTextColor(UiStyleHelper.parseColorCached(infoFg))
                workingPillBox.background = UiStyleHelper.hairlineBg(context, infoBg, 99f, infoBd)
                txtWorkingPill.text = "✦ ${streakBanner.message} ($inStr–$outStr)"
                workingPillBox.visibility = View.VISIBLE
            } else if (completed.deltaMinutes == 0L) {
                val bullseyeText = if (exactStreak >= 3) {
                    if (en) {
                        "Bullseye x$exactStreak! $inStr–$outStr ($durStr, ±0 min)"
                    } else {
                        "Täsmäleimaaja ×$exactStreak! $inStr–$outStr ($durStr, ±0 min)"
                    }
                } else {
                    if (en) {
                        "On the dot! $inStr–$outStr ($durStr, ±0 min)"
                    } else {
                        "Täsmälleen ajallaan! $inStr–$outStr ($durStr, ±0 min)"
                    }
                }
                txtWorkingPill.setTextColor(UiStyleHelper.parseColorCached(posFg))
                workingPillBox.background = UiStyleHelper.hairlineBg(context, posBg, 99f, posBd)
                txtWorkingPill.text = bullseyeText
                workingPillBox.visibility = View.VISIBLE
            } else {
                val label = when {
                    completed.isNightShift -> DemoModeHelper.str(context, R.string.ui_502c8ccc)
                    else -> DemoModeHelper.str(context, R.string.ui_13c1abf3)
                }
                txtWorkingPill.setTextColor(UiStyleHelper.parseColorCached(posFg))
                workingPillBox.background = UiStyleHelper.hairlineBg(context, posBg, 99f, posBd)
                txtWorkingPill.text = "$label • $inStr–$outStr ($durStr$deltaPart)"
                workingPillBox.visibility = View.VISIBLE
            }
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
    workingPulseDot.background = UiStyleHelper.ovalBg(fgColor)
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

internal enum class StampPairKind {
    COMPLETE,
    ONGOING,
    MISSING_OUT,
    MISSING_IN
}

internal data class StampPairRow(
    val kind: StampPairKind,
    val inRow: StampHistoryRow?,
    val outRow: StampHistoryRow?,
    val inDateTime: LocalDateTime?,
    val outDateTime: LocalDateTime?,
    val actualMinutes: Long?
)

internal data class PairedStampsResult(
    val pairs: List<StampPairRow>,
    val hasCutOffTail: Boolean
)

internal object StampTimelinePairing {

    private const val MAX_PAIR_SHIFT_MINUTES = 22L * 60L
    private const val MAX_ONGOING_HOURS_MINUTES = 20L * 60L

    private fun normalizedDayKey(row: StampHistoryRow): String {
        val raw = row.dayText.trim()
        val parsed = ShiftDomainUtils.parseFlexibleServerDate(raw)
        return if (parsed != null && raw.contains('.')) parsed.format(ShiftDomainUtils.FMT_DATE_SINGLE) else raw
    }

    fun pairStampHistoryRows(
        rows: List<StampHistoryRow>,
        nextDirection: String,
        hasMoreStamps: Boolean,
        now: LocalDateTime = LocalDateTime.now(),
        zone: ZoneId = ZoneId.systemDefault()
    ): PairedStampsResult {
        if (rows.isEmpty()) return PairedStampsResult(emptyList(), false)
        val pairs = ArrayList<StampPairRow>((rows.size + 1) / 2)
        var hasCutOffTail = false
        var i = 0

        while (i < rows.size) {
            val cur = rows[i]
            val curDt = ShiftDomainUtils.parseStampRowDateTime(cur)
            if (cur.isIn) {
                val isRecentTop = i == 0 && (
                    nextDirection.equals("OUT", ignoreCase = true) ||
                        (curDt != null && Duration.between(curDt.atZone(zone), now.atZone(zone)).toMinutes() in -30L..MAX_ONGOING_HOURS_MINUTES)
                    )
                pairs.add(
                    StampPairRow(
                        kind = if (isRecentTop) StampPairKind.ONGOING else StampPairKind.MISSING_OUT,
                        inRow = cur,
                        outRow = null,
                        inDateTime = curDt,
                        outDateTime = null,
                        actualMinutes = null
                    )
                )
                i++
            } else {
                val next = rows.getOrNull(i + 1)
                var matched = false
                if (next != null && next.isIn) {
                    val nextDt = ShiftDomainUtils.parseStampRowDateTime(next)
                    if (nextDt != null && curDt != null) {
                        val diffMins = Duration.between(nextDt.atZone(zone), curDt.atZone(zone)).toMinutes()
                        if (diffMins in 0L..MAX_PAIR_SHIFT_MINUTES) {
                            pairs.add(
                                StampPairRow(
                                    kind = StampPairKind.COMPLETE,
                                    inRow = next,
                                    outRow = cur,
                                    inDateTime = nextDt,
                                    outDateTime = curDt,
                                    actualMinutes = diffMins
                                )
                            )
                            i += 2
                            matched = true
                        }
                    } else if (normalizedDayKey(next) == normalizedDayKey(cur) && normalizedDayKey(cur).isNotEmpty()) {
                        pairs.add(
                            StampPairRow(
                                kind = StampPairKind.COMPLETE,
                                inRow = next,
                                outRow = cur,
                                inDateTime = nextDt,
                                outDateTime = curDt,
                                actualMinutes = null
                            )
                        )
                        i += 2
                        matched = true
                    }
                }
                if (!matched) {
                    if (i == rows.lastIndex && hasMoreStamps && pairs.isNotEmpty()) {
                        hasCutOffTail = true
                    } else {
                        pairs.add(
                            StampPairRow(
                                kind = StampPairKind.MISSING_IN,
                                inRow = null,
                                outRow = cur,
                                inDateTime = null,
                                outDateTime = curDt,
                                actualMinutes = null
                            )
                        )
                    }
                    i++
                }
            }
        }
        return PairedStampsResult(pairs, hasCutOffTail)
    }

    /**
     * Laskee näkyviin mahtuvien rivien määrän niin, että perusnäkymässä näytetään
     * [initialCompletePairs] täyttä vuoroparia (sekä mahdollinen käynnissä oleva vuoro
     * ylimpänä), ja "Näytä lisää" kasvattaa määrää [extraPairsLoaded]-lisäyksellä.
     */
    fun computeVisiblePairCount(
        pairs: List<StampPairRow>,
        initialCompletePairs: Int = 2,
        extraPairsLoaded: Int = 0
    ): Int {
        if (pairs.isEmpty()) return 0
        var completeSeen = 0
        var baseCount = 0
        val maxInitialBase = initialCompletePairs + 2
        for (p in pairs) {
            baseCount++
            if (p.kind == StampPairKind.COMPLETE) {
                completeSeen++
                if (completeSeen >= initialCompletePairs) break
            }
            if (baseCount >= maxInitialBase) break
        }
        return baseCount + extraPairsLoaded.coerceAtLeast(0)
    }
}

private class StampTimelineBarView(
    context: Context,
    private val kind: StampPairKind,
    private val ongoingFraction: Float = 0.34f
) : View(context) {

    private val posAccent = UiStyleHelper.parseColorCached(UiStyleHelper.positiveAccentHex(context))
    private val negAccent = UiStyleHelper.parseColorCached(UiStyleHelper.negativeAccentHex(context))
    private val warnAccent = UiStyleHelper.parseColorCached(UiStyleHelper.warningAccentHex(context))
    private val midSlate = ColorUtils.blendARGB(
        UiStyleHelper.parseColorCached(UiStyleHelper.textMutedHex(context)),
        UiStyleHelper.parseColorCached(UiStyleHelper.cardHex(context)),
        0.35f
    )
    private val cardColor = UiStyleHelper.parseColorCached(UiStyleHelper.cardHex(context))
    private val barThicknessPx = UiStyleHelper.dpF(context, 3f).coerceAtLeast(3f)
    private val dashLenPx = UiStyleHelper.dpF(context, 6f)
    private val dashGapPx = UiStyleHelper.dpF(context, 4.5f)
    private val warnDotRadiusPx = UiStyleHelper.dpF(context, 3.2f)

    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val dashPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = barThicknessPx
        strokeCap = Paint.Cap.ROUND
        pathEffect = DashPathEffect(floatArrayOf(dashLenPx, dashGapPx), 0f)
    }
    private val barRect = RectF()
    private var completeShader: LinearGradient? = null
    private var ongoingFadeShader: LinearGradient? = null

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (w <= 0 || h <= 0) return
        val wf = w.toFloat()
        val cy = h / 2f
        completeShader = LinearGradient(
            0f, cy, wf, cy,
            intArrayOf(posAccent, midSlate, negAccent),
            floatArrayOf(0f, 0.5f, 1f),
            Shader.TileMode.CLAMP
        )
        val solidEnd = wf * ongoingFraction.coerceIn(0.18f, 0.72f)
        ongoingFadeShader = LinearGradient(
            solidEnd, cy, wf, cy,
            intArrayOf(
                ColorUtils.setAlphaComponent(posAccent, 180),
                ColorUtils.setAlphaComponent(posAccent, 38)
            ),
            null,
            Shader.TileMode.CLAMP
        )
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 4f || h <= 0f) return
        val cy = h / 2f
        val halfT = barThicknessPx / 2f
        val r = halfT

        when (kind) {
            StampPairKind.COMPLETE -> {
                fillPaint.shader = completeShader
                barRect.set(0f, cy - halfT, w, cy + halfT)
                canvas.drawRoundRect(barRect, r, r, fillPaint)
            }
            StampPairKind.ONGOING -> {
                val solidEnd = (w * ongoingFraction.coerceIn(0.18f, 0.72f)).coerceAtLeast(barThicknessPx * 2f)
                fillPaint.shader = null
                fillPaint.color = posAccent
                barRect.set(0f, cy - halfT, solidEnd, cy + halfT)
                canvas.drawRoundRect(barRect, r, r, fillPaint)

                val dashStart = (solidEnd + dashGapPx).coerceAtMost(w)
                if (dashStart < w - 2f) {
                    dashPaint.shader = ongoingFadeShader
                    dashPaint.color = posAccent
                    canvas.drawLine(dashStart, cy, w, cy, dashPaint)
                }
            }
            StampPairKind.MISSING_OUT -> {
                dashPaint.shader = null
                dashPaint.color = ColorUtils.setAlphaComponent(warnAccent, 215)
                val lineEnd = (w - warnDotRadiusPx * 2.4f).coerceAtLeast(2f)
                canvas.drawLine(0f, cy, lineEnd, cy, dashPaint)
                fillPaint.shader = null
                fillPaint.color = warnAccent
                canvas.drawCircle(w - warnDotRadiusPx, cy, warnDotRadiusPx, fillPaint)
                fillPaint.color = cardColor
                canvas.drawCircle(w - warnDotRadiusPx, cy, warnDotRadiusPx * 0.42f, fillPaint)
            }
            StampPairKind.MISSING_IN -> {
                dashPaint.shader = null
                dashPaint.color = ColorUtils.setAlphaComponent(warnAccent, 215)
                val lineStart = (warnDotRadiusPx * 2.4f).coerceAtMost(w - 2f)
                canvas.drawLine(lineStart, cy, w, cy, dashPaint)
                fillPaint.shader = null
                fillPaint.color = warnAccent
                canvas.drawCircle(warnDotRadiusPx, cy, warnDotRadiusPx, fillPaint)
                fillPaint.color = cardColor
                canvas.drawCircle(warnDotRadiusPx, cy, warnDotRadiusPx * 0.42f, fillPaint)
            }
        }
    }
}

private fun NativeStampView.formatStampPairDayLabel(pair: StampPairRow): String {
    val today = LocalDate.now()
    val yesterday = today.minusDays(1)
    val inDate = pair.inDateTime?.toLocalDate()
    val outDate = pair.outDateTime?.toLocalDate()

    fun formatSingleDate(d: LocalDate): String = when (d) {
        today -> DemoModeHelper.str(context, R.string.ui_0f2d125f)
        yesterday -> DemoModeHelper.str(context, R.string.ui_bf3bc037)
        else -> d.format(ShiftDomainUtils.FMT_DATE_SINGLE)
    }

    if (inDate != null && outDate != null && inDate != outDate) {
        return when {
            inDate == yesterday && outDate == today ->
                "${DemoModeHelper.str(context, R.string.ui_bf3bc037)}–${DemoModeHelper.str(context, R.string.ui_0f2d125f)}"
            inDate.monthValue == outDate.monthValue && inDate.year == outDate.year ->
                "${inDate.dayOfMonth}.–${outDate.format(ShiftDomainUtils.FMT_SHORT_DATE)}"
            else ->
                "${inDate.format(ShiftDomainUtils.FMT_SHORT_DATE)}–${outDate.format(ShiftDomainUtils.FMT_SHORT_DATE)}"
        }
    }
    val singleDate = inDate ?: outDate
    if (singleDate != null) return formatSingleDate(singleDate)
    val raw = (pair.inRow?.dayText ?: pair.outRow?.dayText).orEmpty().trim()
    val parsed = ShiftDomainUtils.parseFlexibleServerDate(raw)
    return if (parsed != null && raw.contains('.')) parsed.format(ShiftDomainUtils.FMT_DATE_SINGLE) else raw
}

private fun NativeStampView.resolveStampPairDeltaMinutes(
    pair: StampPairRow,
    state: StampingPageState
): Long? {
    if (pair.kind != StampPairKind.COMPLETE) return null
    val inDt = pair.inDateTime ?: return null
    val actualMins = pair.actualMinutes ?: return null
    val shiftDate = inDt.toLocalDate()
    val zone = ZoneId.systemDefault()
    val isDemo = DemoModeHelper.isDemoEnabled(context)

    var plannedMins: Long? = null
    if (isDemo) {
        plannedMins = DemoModeHelper.getDemoPlannedShiftMinutes(context, inDt)
    } else {
        val periodStart = ShiftDomainUtils.resolvePeriodRange(context, shiftDate).start
        val baseEntry = PeriodBalanceManager.getPlannedDayBaseline(context, periodStart, shiftDate)
        if (baseEntry != null && baseEntry.minutes > 0) {
            plannedMins = baseEntry.minutes.toLong()
        } else if (!shiftDate.isBefore(LocalDate.now())) {
            val matchedCached = cachedWorkShifts.orEmpty()
                .filter { !it.isAllDayLeave }
                .map { it to abs(Duration.between(it.start, inDt).toMinutes()) }
                .filter { it.second <= 4L * 60L }
                .minByOrNull { it.second }
                ?.first
            if (matchedCached != null) {
                val dur = Duration.between(matchedCached.start.atZone(zone), matchedCached.end.atZone(zone)).toMinutes()
                if (dur > 0L) plannedMins = dur
            } else if (state.shiftTimes.isNotBlank()) {
                val fb = parseShiftBounds(state.shiftTimes, inDt)
                if (fb != null && abs(Duration.between(fb.first.atZone(zone), inDt.atZone(zone)).toMinutes()) <= 4L * 60L) {
                    val dur = Duration.between(fb.first.atZone(zone), fb.second.atZone(zone)).toMinutes()
                    if (dur > 0L) plannedMins = dur
                }
            }
        }
    }
    val planned = plannedMins ?: return null
    val delta = actualMins - planned
    return if (abs(delta) <= 8L * 60L) delta else null
}

private fun NativeStampView.computeOngoingBarFraction(inDt: LocalDateTime?, state: StampingPageState): Float {
    if (inDt == null) return 0.34f
    val now = LocalDateTime.now()
    val zone = ZoneId.systemDefault()
    val elapsedMins = Duration.between(inDt.atZone(zone), now.atZone(zone)).toMinutes().coerceAtLeast(0L)
    val bounds = if (state.shiftTimes.isNotBlank()) parseShiftBounds(state.shiftTimes, inDt) else null
    val totalMins = if (bounds != null) {
        Duration.between(bounds.first.atZone(zone), bounds.second.atZone(zone)).toMinutes().coerceAtLeast(60L)
    } else {
        480L
    }
    return (elapsedMins.toFloat() / totalMins.toFloat()).coerceIn(0.18f, 0.72f)
}

private fun NativeStampView.showStampPairEditPicker(inRow: StampHistoryRow, outRow: StampHistoryRow) {
    val mutedColor = UiStyleHelper.parseColorCached(UiStyleHelper.textMutedHex(context))
    val accentHex = UiStyleHelper.accentHex(context)
    val (posBg, posBd, posFg) = UiStyleHelper.positiveColors(context)
    val (negBg, negBd, negFg) = UiStyleHelper.negativeColors(context)

    val root = LinearLayout(context).apply {
        orientation = VERTICAL
        setPadding(dp(20), dp(4), dp(20), dp(12))
    }
    root.addView(
        TextView(context).apply {
            text = DemoModeHelper.str(context, R.string.stamp_timeline_edit_pick_title)
            setTextColor(UiStyleHelper.parseColorCached(accentHex))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            setTypeface(typeface, Typeface.BOLD)
            letterSpacing = 0.06f
            setPadding(0, 0, 0, dp(10))
        }
    )

    val dialog = UiStyleHelper.createBottomSheetDialog(context, root, accentHex = accentHex)

    if (inRow.rowId.isNotEmpty()) {
        root.addView(
            Button(context).apply {
                text = DemoModeHelper.str(context, R.string.stamp_timeline_edit_in, inRow.timeText)
                isAllCaps = false
                setTextColor(UiStyleHelper.parseColorCached(posFg))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                setTypeface(typeface, Typeface.BOLD)
                background = UiStyleHelper.rippleHairlineBg(context, posBg, 12f, strokeHex = posBd)
                UiStyleHelper.applyTabularNums(this)
                setOnClickListener {
                    UiStyleHelper.performTickHaptic(it)
                    dialog.dismiss()
                    showStampFormSheet(stampId = inRow.rowId.toLongOrNull())
                }
            },
            LayoutParams(LayoutParams.MATCH_PARENT, dp(46)).apply { bottomMargin = dp(8) }
        )
    }
    if (outRow.rowId.isNotEmpty()) {
        root.addView(
            Button(context).apply {
                text = DemoModeHelper.str(context, R.string.stamp_timeline_edit_out, outRow.timeText)
                isAllCaps = false
                setTextColor(UiStyleHelper.parseColorCached(negFg))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                setTypeface(typeface, Typeface.BOLD)
                background = UiStyleHelper.rippleHairlineBg(context, negBg, 12f, strokeHex = negBd)
                UiStyleHelper.applyTabularNums(this)
                setOnClickListener {
                    UiStyleHelper.performTickHaptic(it)
                    dialog.dismiss()
                    showStampFormSheet(stampId = outRow.rowId.toLongOrNull())
                }
            },
            LayoutParams(LayoutParams.MATCH_PARENT, dp(46)).apply { bottomMargin = dp(8) }
        )
    }
    root.addView(
        Button(context).apply {
            text = DemoModeHelper.str(context, R.string.ui_10cb154e)
            isAllCaps = false
            setTextColor(mutedColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            setTypeface(typeface, Typeface.BOLD)
            background = UiStyleHelper.rippleTransparentBg(context, 12f)
            setOnClickListener {
                UiStyleHelper.performTickHaptic(it)
                dialog.dismiss()
            }
        },
        LayoutParams(LayoutParams.MATCH_PARENT, dp(40))
    )
    dialog.show()
}

internal fun NativeStampView.renderStampsTable(
    pairs: List<StampPairRow>,
    state: StampingPageState
) {
    stampsListContainer.removeAllViews()

    val mutedHex = UiStyleHelper.textMutedHex(context)
    val mutedColor = UiStyleHelper.parseColorCached(mutedHex)
    val dividerHex = UiStyleHelper.gridDividerHex(context)
    val dividerColor = UiStyleHelper.parseColorCached(dividerHex)

    if (pairs.isEmpty()) {
        stampsListContainer.addView(
            TextView(context).apply {
                text = DemoModeHelper.str(context, R.string.ui_28b74b72)
                setTextColor(mutedColor)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
                setPadding(0, dp(6), 0, dp(6))
            }
        )
        return
    }

    val primaryColor = UiStyleHelper.parseColorCached(UiStyleHelper.textPrimaryHex(context))
    val secondaryColor = UiStyleHelper.parseColorCached(UiStyleHelper.textSecondaryHex(context))
    val hintColor = UiStyleHelper.parseColorCached(UiStyleHelper.textHintHex(context))
    val posColors = UiStyleHelper.positiveColors(context)
    val negColors = UiStyleHelper.negativeColors(context)
    val warnColors = UiStyleHelper.warningColors(context)
    val posFgColor = UiStyleHelper.parseColorCached(posColors.third)
    val negFgColor = UiStyleHelper.parseColorCached(negColors.third)
    val warnFgColor = UiStyleHelper.parseColorCached(warnColors.third)
    val subtlePosDeltaColor = ColorUtils.blendARGB(mutedColor, posFgColor, 0.35f)
    val subtleNegDeltaColor = ColorUtils.blendARGB(mutedColor, negFgColor, 0.35f)

    fun makeTimeChip(
        timeText: String,
        isIn: Boolean,
        rowId: String
    ): TextView {
        val (bgHex, bdHex, _) = if (isIn) posColors else negColors
        return TextView(context).apply {
            text = timeText
            gravity = Gravity.CENTER
            setTextColor(primaryColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            setTypeface(typeface, Typeface.BOLD)
            background = UiStyleHelper.rippleHairlineBg(context, bgHex, 8f, strokeHex = bdHex)
            setPadding(dp(9), dp(4), dp(9), dp(4))
            minimumWidth = dp(58)
            minimumHeight = dp(28)
            maxLines = 1
            UiStyleHelper.applyTabularNums(this)
            if (rowId.isNotEmpty()) {
                setOnClickListener {
                    UiStyleHelper.performTickHaptic(it)
                    showStampFormSheet(stampId = rowId.toLongOrNull())
                }
            }
        }
    }

    fun makeMissingChip(targetDate: LocalDate?, missingDir: String): TextView {
        return TextView(context).apply {
            text = DemoModeHelper.str(context, R.string.stamp_timeline_add_short)
            gravity = Gravity.CENTER
            setTextColor(warnFgColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            setTypeface(typeface, Typeface.BOLD)
            background = UiStyleHelper.rippleHairlineBg(context, warnColors.first, 8f, strokeHex = warnColors.second)
            setPadding(dp(9), dp(4), dp(9), dp(4))
            minimumWidth = dp(58)
            minimumHeight = dp(28)
            maxLines = 1
            setOnClickListener {
                UiStyleHelper.performTickHaptic(it)
                showStampFormSheet(stampId = null, prefillDate = targetDate, prefillDirection = missingDir)
            }
        }
    }

    pairs.forEachIndexed { idx, pair ->
        if (idx > 0) {
            stampsListContainer.addView(
                View(context).apply { setBackgroundColor(dividerColor) },
                LayoutParams(LayoutParams.MATCH_PARENT, 1)
            )
        }

        val itemBox = LinearLayout(context).apply {
            orientation = VERTICAL
            setPadding(dp(2), if (idx == 0) dp(4) else dp(8), dp(2), dp(8))
        }

        // Ylärivi: päivä vasemmalla + kesto & hienovarainen saldovaikutus (tai varoitus) oikealla
        val topRow = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        topRow.addView(
            TextView(context).apply {
                text = formatStampPairDayLabel(pair)
                setTextColor(secondaryColor)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                setTypeface(typeface, Typeface.BOLD)
                maxLines = 1
                UiStyleHelper.applyTabularNums(this)
            },
            LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(8) }
        )

        when (pair.kind) {
            StampPairKind.ONGOING -> {
                // Työskentelytila ja -laskuri näkyvät jo ylemmässä Tänään-kortissa
            }
            StampPairKind.COMPLETE -> {
                val metaRow = LinearLayout(context).apply {
                    orientation = HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                }
                pair.actualMinutes?.let { mins ->
                    metaRow.addView(
                        TextView(context).apply {
                            text = formatDurationCompact(mins)
                            setTextColor(mutedColor)
                            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                            maxLines = 1
                            UiStyleHelper.applyTabularNums(this)
                        }
                    )
                }
                val deltaMins = resolveStampPairDeltaMinutes(pair, state)?.takeIf { it != 0L }
                if (deltaMins != null) {
                    val deltaStr = PeriodBalanceManager.formatSignedExact(context, deltaMins.toInt())
                    val sepPrefix = if (pair.actualMinutes != null) " · " else ""
                    metaRow.addView(
                        TextView(context).apply {
                            text = "$sepPrefix$deltaStr"
                            setTextColor(if (deltaMins > 0L) subtlePosDeltaColor else subtleNegDeltaColor)
                            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                            maxLines = 1
                            UiStyleHelper.applyTabularNums(this)
                        }
                    )
                }
                if (metaRow.childCount > 0) {
                    topRow.addView(metaRow)
                }
            }
            StampPairKind.MISSING_OUT, StampPairKind.MISSING_IN -> {
                val warnTextRes = if (pair.kind == StampPairKind.MISSING_OUT) {
                    R.string.stamp_timeline_missing_out
                } else {
                    R.string.stamp_timeline_missing_in
                }
                val warnPill = LinearLayout(context).apply {
                    orientation = HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    background = UiStyleHelper.hairlineBg(context, warnColors.first, 99f, warnColors.second)
                    setPadding(dp(7), dp(2), dp(8), dp(2))
                }
                warnPill.addView(
                    ImageView(context).apply {
                        setImageDrawable(UiStyleHelper.tintedIconDrawable(context, R.drawable.ic_warning, warnColors.third))
                        scaleType = ImageView.ScaleType.FIT_CENTER
                    },
                    LayoutParams(dp(11), dp(11)).apply { marginEnd = dp(4) }
                )
                warnPill.addView(
                    TextView(context).apply {
                        text = DemoModeHelper.str(context, warnTextRes)
                        setTextColor(warnFgColor)
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
                        setTypeface(typeface, Typeface.BOLD)
                        maxLines = 1
                    }
                )
                topRow.addView(warnPill)
            }
        }

        itemBox.addView(topRow, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

        // Alarivi: [Sisään]  ─────── liitosjana ───────  [Ulos / Avoin / + Lisää]
        val barRow = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        val leftView: View = when (pair.kind) {
            StampPairKind.MISSING_IN -> makeMissingChip(pair.outDateTime?.toLocalDate(), "IN")
            else -> makeTimeChip(pair.inRow?.timeText.orEmpty(), isIn = true, rowId = pair.inRow?.rowId.orEmpty())
        }
        barRow.addView(leftView, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT))

        val barView = StampTimelineBarView(
            context = context,
            kind = pair.kind,
            ongoingFraction = if (pair.kind == StampPairKind.ONGOING) computeOngoingBarFraction(pair.inDateTime, state) else 0.34f
        ).apply {
            when (pair.kind) {
                StampPairKind.COMPLETE -> {
                    val inR = pair.inRow
                    val outR = pair.outRow
                    if (inR != null && outR != null && (inR.rowId.isNotEmpty() || outR.rowId.isNotEmpty())) {
                        setOnClickListener {
                            UiStyleHelper.performTickHaptic(it)
                            showStampPairEditPicker(inR, outR)
                        }
                    }
                }
                StampPairKind.ONGOING -> {
                    val rid = pair.inRow?.rowId.orEmpty()
                    if (rid.isNotEmpty()) {
                        setOnClickListener {
                            UiStyleHelper.performTickHaptic(it)
                            showStampFormSheet(stampId = rid.toLongOrNull())
                        }
                    }
                }
                StampPairKind.MISSING_OUT -> {
                    setOnClickListener {
                        UiStyleHelper.performTickHaptic(it)
                        showStampFormSheet(stampId = null, prefillDate = pair.inDateTime?.toLocalDate(), prefillDirection = "OUT")
                    }
                }
                StampPairKind.MISSING_IN -> {
                    setOnClickListener {
                        UiStyleHelper.performTickHaptic(it)
                        showStampFormSheet(stampId = null, prefillDate = pair.outDateTime?.toLocalDate(), prefillDirection = "IN")
                    }
                }
            }
        }
        barRow.addView(
            barView,
            LayoutParams(0, dp(20), 1f).apply {
                marginStart = dp(8)
                marginEnd = dp(8)
            }
        )

        val rightView: View = when (pair.kind) {
            StampPairKind.ONGOING -> TextView(context).apply {
                text = DemoModeHelper.str(context, R.string.stamp_timeline_open)
                gravity = Gravity.CENTER
                setTextColor(hintColor)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                background = UiStyleHelper.rippleHairlineBg(
                    context = context,
                    fillHex = UiStyleHelper.transparentHex(),
                    radiusDp = 8f,
                    strokeHex = dividerHex
                )
                alpha = 0.78f
                setPadding(dp(9), dp(4), dp(9), dp(4))
                minimumWidth = dp(58)
                minimumHeight = dp(28)
                maxLines = 1
                val rid = pair.inRow?.rowId.orEmpty()
                if (rid.isNotEmpty()) {
                    setOnClickListener {
                        UiStyleHelper.performTickHaptic(it)
                        showStampFormSheet(stampId = rid.toLongOrNull())
                    }
                }
            }
            StampPairKind.MISSING_OUT -> makeMissingChip(pair.inDateTime?.toLocalDate(), "OUT")
            else -> makeTimeChip(pair.outRow?.timeText.orEmpty(), isIn = false, rowId = pair.outRow?.rowId.orEmpty())
        }
        barRow.addView(rightView, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT))

        itemBox.addView(
            barRow,
            LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(5)
            }
        )
        stampsListContainer.addView(itemBox, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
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

    // Etsitään seuraava vähintään 3 pv mittainen tuleva lomajakso seuraavan 21 pv sisällä
    val upcomingVac = shifts
        .filter { ws ->
            if (!isVacationLeave(ws)) return@filter false
            val sDate = ws.start.toLocalDate()
            val eExcl = ws.end.toLocalDate()
            val lenDays = ChronoUnit.DAYS.between(sDate, eExcl)
            val daysUntil = ChronoUnit.DAYS.between(today, sDate)
            lenDays >= 3L && daysUntil in 1L..21L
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

internal data class NextOffStreakModel(
    val startDate: LocalDate,
    val lengthDays: Int,
    val daysUntil: Int,
    val isFreeWeekend: Boolean
)

internal fun NativeStampView.formatNextOffStreakText(model: NextOffStreakModel?): String? {
    if (model == null) return null
    val dow = ShiftDomainUtils.getWeekdaysShort(context)[model.startDate.dayOfWeek.value - 1].lowercase()
    val dateLabel = "$dow ${model.startDate.format(ShiftDomainUtils.FMT_SHORT_DATE)}"
    return if (model.isFreeWeekend && model.lengthDays == 2) {
        DemoModeHelper.str(context, R.string.stamp_next_free_weekend, dateLabel, model.daysUntil)
    } else {
        DemoModeHelper.str(context, R.string.stamp_next_free_streak, model.lengthDays, dateLabel, model.daysUntil)
    }
}

internal fun NativeStampView.findNextOffStreak(
    preloadedShifts: List<WorkShift>? = null,
    allowDiskFallback: Boolean = true
): NextOffStreakModel? {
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

    val workShifts = shifts.filter { !it.isAllDayLeave }
    if (workShifts.isEmpty()) return null

    val today = LocalDate.now()
    val lastWorkDate = workShifts.maxOf { it.start.toLocalDate() }
    val busyDates = HashSet<LocalDate>()
    for (ws in workShifts) {
        val sd = ws.start.toLocalDate()
        busyDates.add(sd)
        val ed = ws.end.toLocalDate()
        if (ed.isAfter(sd) && (ws.end.hour > 0 || ws.end.minute > 0)) {
            busyDates.add(ed)
        }
    }
    // Jos ollaan jo vähintään kahden päivän vapaalla, ei näytetä turhaa laskuria
    if (today !in busyDates && today.plusDays(1) !in busyDates) return null

    var i = 2L
    while (i <= 21L) {
        val start = today.plusDays(i)
        if (start.isAfter(lastWorkDate)) break
        if (start in busyDates) {
            i++
            continue
        }
        var end = start
        while (end.plusDays(1) !in busyDates && !end.plusDays(1).isAfter(lastWorkDate)) {
            end = end.plusDays(1)
        }
        val len = java.time.temporal.ChronoUnit.DAYS.between(start, end).toInt() + 1
        val isFreeWknd = (start.dayOfWeek == java.time.DayOfWeek.SATURDAY && len == 2)
        if (len >= 3 || isFreeWknd) {
            return NextOffStreakModel(
                startDate = start,
                lengthDays = len,
                daysUntil = i.toInt(),
                isFreeWeekend = isFreeWknd
            )
        }
        i += len.toLong()
    }
    return null
}
