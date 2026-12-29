package fi.numeron.vuorovahti

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PathMeasure
import android.graphics.RectF
import android.graphics.Typeface
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.animation.DecelerateInterpolator
import android.view.animation.LinearInterpolator
import android.widget.Button
import android.widget.LinearLayout
import android.widget.LinearLayout.HORIZONTAL
import android.widget.LinearLayout.LayoutParams
import android.widget.LinearLayout.VERTICAL
import android.widget.TextView
import androidx.core.graphics.ColorUtils
import java.time.DayOfWeek
import java.time.Duration
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZonedDateTime
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

/**
 * Vuosikoosteen leikkimieliset nippelitiedot, vuoden profiili + vektorimaskotti
 * sekä animoitu Suomen työmatkakartta (Auto / Pyörä / Kävely).
 * Näytetään vain sovelluksen vuosikoostenäkymässä (ei PDF-viennissä).
 */
object YearlyFunStatsHelper {

    const val PREF_COMMUTE_MODE = PrefKeys.YEARLY_COMMUTE_MODE
    internal const val EARTH_CIRCUMFERENCE_KM = 40075.0

    enum class ProfileKind {
        NIGHT_OWL,
        HOLIDAY_HERO,
        UNIT_EXPLORER,
        EVENING_FOX,
        EARLY_BIRD,
        STEADY_ANCHOR
    }

    enum class CommuteMode(val key: String, val speedKmh: Double) {
        CAR("car", 60.0),
        BIKE("bike", 18.0),
        WALK("walk", 5.0);

        companion object {
            fun fromKey(raw: String?): CommuteMode =
                values().firstOrNull { it.key == raw } ?: CAR
        }
    }

    data class YearlyFunStats(
        val year: Int,
        val profileKind: ProfileKind,
        val profileMetric1: Int,
        val profileMetric2: Int,
        val totalMinutes: Int,
        val longestWorkStreakDays: Int,
        val longestWorkStreakStart: LocalDate?,
        val longestWorkStreakEnd: LocalDate?,
        val longestOffStreakDays: Int,
        val longestOffStreakStart: LocalDate?,
        val longestOffStreakEnd: LocalDate?,
        val longestDayMinutes: Int,
        val longestDayDate: LocalDate?,
        val shortestDayMinutes: Int,
        val shortestDayDate: LocalDate?,
        val shortRestCount: Int,
        val shortestRestMinutes: Int?,
        val busiestMonth: Int?,
        val busiestMonthMinutes: Int,
        val lightestMonth: Int?,
        val lightestMonthMinutes: Int,
        val busiestWeekdayIso: Int?,
        val busiestWeekdayCount: Int,
        val freeWeekendsCount: Int,
        val coveredWeekendsCount: Int,
        val holidaysWorkedCount: Int,
        val holidayHighlightNames: List<String>,
        val earliestStartMinutes: Int?,
        val earliestStartDate: LocalDate?,
        val latestEndMinutes: Int?,
        val latestEndDate: LocalDate?,
        val latestEndWasOvernight: Boolean,
        val longestSingleOffStreakWorkDays: Int = 0,
        val longestSingleOffStreakSingleOffs: Int = 0,
        val longestSingleOffStreakStart: LocalDate? = null,
        val longestSingleOffStreakEnd: LocalDate? = null,
        val shortestRestDate: LocalDate? = null,
        val shortestRestPrevDate: LocalDate? = null
    )

    private data class FactRow(
        val dotHex: String,
        val label: String,
        val value: String,
        val highlight: CalendarFocusHighlight? = null
    )

    internal data class SingleOffWorkStreak(
        val workDays: Int,
        val singleOffDays: Int,
        val startDate: LocalDate?,
        val endDate: LocalDate?
    )

    /**
     * Laskee vuoden pisimmän työputken, jossa työpäivien välissä saa olla enintään
     * yksittäisiä vapaapäiviä (vasta >= 2 peräkkäistä vapaapäivää katkaisee putken).
     */
    internal fun isEligibleForShortestWorkday(day: CalendarDisplayDay): Boolean =
        day.shifts.isNotEmpty() && day.absences.isEmpty()

    internal data class OffAndWeekendStats(
        val bestWorkDays: Int,
        val bestWorkStart: LocalDate?,
        val bestWorkEnd: LocalDate?,
        val bestOffDays: Int,
        val bestOffStart: LocalDate?,
        val bestOffEnd: LocalDate?,
        val freeWeekends: Int,
        val coveredWeekends: Int
    )

    /**
     * Palauttaa true, jos päivä kuuluu lomaan tai muuhun poissaoloon (suoraan merkitty poissaolo,
     * kahden poissaolon väliin jäävä viikonloppu, tai täyttä ma–pe -poissaoloviikkoa seuraava
     * viikonloppu). Näitä ei lasketa tavallisiksi vapaapäiviksi eikä vapaiksi viikonlopuiksi.
     */
    internal fun isAbsenceBlockedFreeDay(
        date: LocalDate,
        absenceDates: Set<LocalDate>
    ): Boolean {
        if (date in absenceDates) return true
        val dow = date.dayOfWeek
        if (dow == DayOfWeek.SATURDAY) {
            val fri = date.minusDays(1)
            if (fri in absenceDates) {
                val nextAbs = date.plusDays(1) in absenceDates || date.plusDays(2) in absenceDates
                val fullAbsenceWeek = (0L..3L).all { fri.minusDays(it) in absenceDates }
                if (nextAbs || fullAbsenceWeek) return true
            }
        } else if (dow == DayOfWeek.SUNDAY) {
            val fri = date.minusDays(2)
            val sat = date.minusDays(1)
            val prevAbs = sat in absenceDates || fri in absenceDates
            if (prevAbs && date.plusDays(1) in absenceDates) return true
            if (fri in absenceDates && (0L..3L).all { fri.minusDays(it) in absenceDates }) return true
        }
        return false
    }

    /**
     * Yhdistää työvuorolliset jaksot/kuukaudet ja niiden väliin jäävät pelkän poissaolon
     * (esim. koko listan tai kuukauden mittaisen loman) jaksot. Viimeisten työvuorojen
     * jälkeisiä julkaisemattomia lomajaksoja tai ensimmäisiä vuoroja edeltäviä jaksoja
     * ei oteta mukaan.
     */
    internal fun resolveScheduledIndices(
        workedIndices: Set<Long>,
        absenceIndices: Set<Long>
    ): Set<Long> {
        if (workedIndices.isEmpty()) return emptySet()
        val result = HashSet<Long>(workedIndices)
        val minWorked = workedIndices.minOrNull() ?: return result
        val maxWorked = workedIndices.maxOrNull() ?: return result
        for (idx in absenceIndices) {
            if (idx > minWorked && idx < maxWorked) {
                result.add(idx)
            }
        }
        return result
    }

    internal fun computeStreaksAndWeekends(
        year: Int,
        allDays: Map<LocalDate, CalendarDisplayDay>,
        streakLimitDate: LocalDate
    ): OffAndWeekendStats {
        val workedMonths = HashSet<Long>()
        val absenceMonths = HashSet<Long>()
        val workedDates = HashSet<LocalDate>()
        val absenceDates = HashSet<LocalDate>()
        val overnightDates = HashSet<LocalDate>()
        val firstActivityByMonth = HashMap<Int, LocalDate>()

        for ((date, day) in allDays) {
            if (date.year != year) continue
            val hasShifts = day.shifts.isNotEmpty()
            val hasAbs = day.absences.isNotEmpty()
            if (hasShifts || hasAbs) {
                val prevFirst = firstActivityByMonth[date.monthValue]
                if (prevFirst == null || date.isBefore(prevFirst)) {
                    firstActivityByMonth[date.monthValue] = date
                }
            }
            if (hasAbs) {
                absenceDates.add(date)
                absenceMonths.add(date.monthValue.toLong())
            }
            if (hasShifts) {
                workedDates.add(date)
                workedMonths.add(date.monthValue.toLong())
                if (day.shifts.any { ShiftDomainUtils.isOvernightShift(it) }) {
                    overnightDates.add(date)
                }
            }
        }

        val scheduledMonths = resolveScheduledIndices(workedMonths, absenceMonths)
            .mapTo(HashSet()) { it.toInt() }

        var curWork = 0
        var curWorkStart: LocalDate? = null
        var bestWork = 0
        var bestWorkStart: LocalDate? = null
        var bestWorkEnd: LocalDate? = null

        var curOff = 0
        var curOffStart: LocalDate? = null
        var bestOff = 0
        var bestOffStart: LocalDate? = null
        var bestOffEnd: LocalDate? = null

        var prevCoveredDate: LocalDate? = null
        var seenActivityInSegment = false

        for (m in 1..12) {
            if (m !in scheduledMonths) {
                curWork = 0
                curWorkStart = null
                curOff = 0
                curOffStart = null
                prevCoveredDate = null
                seenActivityInSegment = false
                continue
            }
            val ym = YearMonth.of(year, m)
            val startsCleanJan = (m == 1) && (firstActivityByMonth[1]?.dayOfMonth ?: 32) <= 7
            if (startsCleanJan) {
                seenActivityInSegment = true
            }
            for (dNum in 1..ym.lengthOfMonth()) {
                val d = LocalDate.of(year, m, dNum)
                if (d.isAfter(streakLimitDate)) break
                if (prevCoveredDate != null && prevCoveredDate.plusDays(1) != d) {
                    curWork = 0
                    curWorkStart = null
                    curOff = 0
                    curOffStart = null
                    seenActivityInSegment = startsCleanJan
                }
                prevCoveredDate = d

                if (d in workedDates) {
                    seenActivityInSegment = true
                    if (curWork == 0) curWorkStart = d
                    curWork++
                    if (curWork > bestWork) {
                        bestWork = curWork
                        bestWorkStart = curWorkStart
                        bestWorkEnd = d
                    }
                    curOff = 0
                    curOffStart = null
                } else {
                    curWork = 0
                    curWorkStart = null
                    if (d in absenceDates) {
                        seenActivityInSegment = true
                    }
                    val isTrueOffDay = seenActivityInSegment &&
                        !isAbsenceBlockedFreeDay(d, absenceDates) &&
                        (d.minusDays(1) !in overnightDates)
                    if (isTrueOffDay) {
                        if (curOff == 0) curOffStart = d
                        curOff++
                        if (curOff > bestOff) {
                            bestOff = curOff
                            bestOffStart = curOffStart
                            bestOffEnd = d
                        }
                    } else {
                        curOff = 0
                        curOffStart = null
                    }
                }
            }
        }

        // Vapaat viikonloput (molemmat la ja su vapaita ilman työtä, perjantain yövuoroa tai poissaolojaksoa)
        var coveredWeekends = 0
        var freeWeekends = 0
        var sat = LocalDate.of(year, 1, 1)
        while (sat.dayOfWeek != DayOfWeek.SATURDAY) {
            sat = sat.plusDays(1)
        }
        while (sat.year == year && !sat.isAfter(streakLimitDate)) {
            val sun = sat.plusDays(1)
            val sunInYear = sun.year == year
            val inScheduled = sat.monthValue in scheduledMonths && (!sunInYear || sun.monthValue in scheduledMonths)
            val beforeSegmentStart = when {
                sat.monthValue == 1 -> (firstActivityByMonth[1]?.dayOfMonth ?: 32) > 7 &&
                    firstActivityByMonth[1]?.let { sat.isBefore(it) } == true
                (sat.monthValue - 1) !in scheduledMonths -> firstActivityByMonth[sat.monthValue]?.let { sat.isBefore(it) } == true
                else -> false
            }
            if (inScheduled && !beforeSegmentStart) {
                val satWorked = sat in workedDates || sat.minusDays(1) in overnightDates
                val sunWorked = sunInYear && (sun in workedDates || sat in overnightDates)
                val satAbsence = isAbsenceBlockedFreeDay(sat, absenceDates)
                val sunAbsence = sunInYear && isAbsenceBlockedFreeDay(sun, absenceDates)
                if (!satWorked && !sunWorked && (satAbsence || sunAbsence)) {
                    // Loman tai poissaolon aikainen viikonloppu jätetään pois sekä vapaista että jakajasta
                } else {
                    coveredWeekends++
                    if (!satWorked && !sunWorked) {
                        freeWeekends++
                    }
                }
            }
            sat = sat.plusWeeks(1)
        }

        return OffAndWeekendStats(
            bestWorkDays = bestWork,
            bestWorkStart = bestWorkStart,
            bestWorkEnd = bestWorkEnd,
            bestOffDays = bestOff,
            bestOffStart = bestOffStart,
            bestOffEnd = bestOffEnd,
            freeWeekends = freeWeekends,
            coveredWeekends = coveredWeekends
        )
    }

    internal fun computeSingleOffWorkStreak(
        year: Int,
        workedDates: Set<LocalDate>,
        coveredMonths: Set<Int>,
        streakLimitDate: LocalDate
    ): SingleOffWorkStreak {
        var curWork = 0
        var curGaps = 0
        var curStart: LocalDate? = null
        var pendingSingleOff = false

        var bestWork = 0
        var bestGaps = 0
        var bestStart: LocalDate? = null
        var bestEnd: LocalDate? = null

        var prevCoveredDate: LocalDate? = null
        for (m in 1..12) {
            if (m !in coveredMonths) {
                curWork = 0
                curGaps = 0
                curStart = null
                pendingSingleOff = false
                prevCoveredDate = null
                continue
            }
            val ym = YearMonth.of(year, m)
            for (dNum in 1..ym.lengthOfMonth()) {
                val d = LocalDate.of(year, m, dNum)
                if (d.isAfter(streakLimitDate)) break
                if (prevCoveredDate != null && prevCoveredDate.plusDays(1) != d) {
                    curWork = 0
                    curGaps = 0
                    curStart = null
                    pendingSingleOff = false
                }
                prevCoveredDate = d

                if (d in workedDates) {
                    if (curWork == 0) {
                        curStart = d
                        curWork = 1
                        curGaps = 0
                        pendingSingleOff = false
                    } else {
                        if (pendingSingleOff) {
                            curGaps++
                            pendingSingleOff = false
                        }
                        curWork++
                    }
                    if (curGaps > 0 && (curWork > bestWork || (curWork == bestWork && curGaps > bestGaps))) {
                        bestWork = curWork
                        bestGaps = curGaps
                        bestStart = curStart
                        bestEnd = d
                    }
                } else if (curWork > 0) {
                    if (!pendingSingleOff) {
                        pendingSingleOff = true
                    } else {
                        curWork = 0
                        curGaps = 0
                        curStart = null
                        pendingSingleOff = false
                    }
                }
            }
        }
        return SingleOffWorkStreak(
            workDays = bestWork,
            singleOffDays = bestGaps,
            startDate = bestStart,
            endDate = bestEnd
        )
    }

    internal data class CommuteCity(
        val name: String,
        val nx: Float,
        val ny: Float,
        val roundTripKm: Int
    )

    internal val HELSINKI = CommuteCity("Helsinki", 0.439f, 0.966f, 0)

    internal val FINLAND_CITIES = listOf(
        CommuteCity("Porvoo", 0.500f, 0.944f, 100),
        CommuteCity("Hämeenlinna", 0.398f, 0.885f, 200),
        CommuteCity("Lahti", 0.500f, 0.887f, 210),
        CommuteCity("Turku", 0.213f, 0.939f, 330),
        CommuteCity("Tampere", 0.342f, 0.836f, 360),
        CommuteCity("Mikkeli", 0.636f, 0.818f, 460),
        CommuteCity("Jyväskylä", 0.507f, 0.764f, 540),
        CommuteCity("Kuopio", 0.670f, 0.701f, 770),
        CommuteCity("Vaasa", 0.158f, 0.681f, 840),
        CommuteCity("Joensuu", 0.846f, 0.729f, 880),
        CommuteCity("Kajaani", 0.675f, 0.571f, 1120),
        CommuteCity("Oulu", 0.484f, 0.495f, 1215),
        CommuteCity("Rovaniemi", 0.505f, 0.350f, 1660),
        CommuteCity("Sodankylä", 0.578f, 0.260f, 1920),
        CommuteCity("Ivalo", 0.658f, 0.139f, 2240),
        CommuteCity("Utsjoki", 0.615f, 0.018f, 2560)
    )

    // Normalisoitu Suomen mantereen vektoripolygoni (leveys/korkeus ≈ 0.487, cos(65°) korjattu)
    internal val FINLAND_BORDER = floatArrayOf(
        0.439f, 0.966f, 0.311f, 0.984f, 0.271f, 1.000f, 0.213f, 0.939f,
        0.139f, 0.905f, 0.144f, 0.838f, 0.137f, 0.762f, 0.152f, 0.681f,
        0.286f, 0.609f, 0.355f, 0.572f, 0.478f, 0.495f, 0.406f, 0.424f,
        0.372f, 0.413f, 0.331f, 0.362f, 0.341f, 0.267f, 0.317f, 0.204f,
        0.216f, 0.160f, 0.068f, 0.100f, 0.127f, 0.077f, 0.224f, 0.135f,
        0.410f, 0.145f, 0.507f, 0.101f, 0.615f, 0.018f, 0.693f, 0.000f,
        0.773f, 0.014f, 0.775f, 0.101f, 0.737f, 0.157f, 0.816f, 0.213f,
        0.786f, 0.301f, 0.833f, 0.369f, 0.837f, 0.466f, 0.883f, 0.554f,
        0.871f, 0.642f, 1.000f, 0.700f, 0.921f, 0.768f, 0.828f, 0.832f,
        0.748f, 0.890f, 0.680f, 0.931f, 0.608f, 0.938f, 0.500f, 0.944f
    )

    private val ALAND_BORDER = floatArrayOf(
        0.015f, 0.973f, 0.000f, 0.953f, 0.046f, 0.948f, 0.051f, 0.978f
    )



    private fun getSavedCommuteMode(context: Context): CommuteMode {
        val raw = context.numeronPrefs().getString(PREF_COMMUTE_MODE, CommuteMode.CAR.key)
        return CommuteMode.fromKey(raw)
    }

    private fun saveCommuteMode(context: Context, mode: CommuteMode) {
        context.numeronPrefs().edit().putString(PREF_COMMUTE_MODE, mode.key).apply()
    }

    fun compute(
        context: Context,
        year: Int,
        allDays: Map<LocalDate, CalendarDisplayDay>,
        totalShifts: Int,
        totalMinutes: Int,
        morningCount: Int,
        eveningCount: Int,
        nightCount: Int,
        unitsCount: Int
    ): YearlyFunStats? {
        if (totalShifts <= 0 || allDays.isEmpty()) return null

        val coveredMonths = allDays.keys.mapTo(HashSet()) { it.monthValue }
        val workedDates = HashSet<LocalDate>()
        val monthMinutes = IntArray(13)
        val weekdayCounts = IntArray(8) // 1=Mon .. 7=Sun

        var longestDayMinutes = 0
        var longestDayDate: LocalDate? = null
        var shortestDayMinutes = Int.MAX_VALUE
        var shortestDayDate: LocalDate? = null

        var earliestMorningStart: Int? = null
        var earliestMorningDate: LocalDate? = null
        var earliestAnyStart: Int? = null
        var earliestAnyDate: LocalDate? = null

        var latestSameDayEnd: Int? = null
        var latestSameDayDate: LocalDate? = null
        var latestOvernightEnd: Int? = null
        var latestOvernightDate: LocalDate? = null

        val dayWorkBounds = ArrayList<Triple<LocalDate, ZonedDateTime, ZonedDateTime>>(totalShifts)
        val holidaysMap = FinnishHolidays.getHolidaysForYear(context, year)
        var holidaysWorkedCount = 0
        val holidayNames = LinkedHashSet<String>()

        for (date in allDays.keys.sorted()) {
            val day = allDays[date] ?: continue
            if (day.shifts.isEmpty()) continue

            workedDates.add(date)
            var dayMins = 0
            var dayFirstStart: ZonedDateTime? = null
            var dayLastEnd: ZonedDateTime? = null
            for (bundled in ShiftDomainUtils.bundleConsecutiveDisplayShifts(day.shifts)) {
                val sh = bundled.primary
                weekdayCounts[date.dayOfWeek.value]++
                for (part in bundled.parts) {
                    val mins = ShiftDomainUtils.shiftDurationMinutes(date, part)
                    dayMins += mins
                    monthMinutes[date.monthValue] += mins
                    val (pStart, pEnd) = ShiftDomainUtils.resolveShiftZonedBounds(date, part.startMinutes, part.endMinutes)
                    if (dayFirstStart == null || pStart.isBefore(dayFirstStart)) {
                        dayFirstStart = pStart
                    }
                    if (dayLastEnd == null || pEnd.isAfter(dayLastEnd)) {
                        dayLastEnd = pEnd
                    }
                }

                val sMin = sh.startMinutes.coerceIn(0, 24 * 60 - 1)
                val eMin = sh.endMinutes.coerceIn(0, 24 * 60)

                if (sMin >= 4 * 60) {
                    if (earliestMorningStart == null || sMin < earliestMorningStart) {
                        earliestMorningStart = sMin
                        earliestMorningDate = date
                    }
                }
                if (earliestAnyStart == null || sMin < earliestAnyStart) {
                    earliestAnyStart = sMin
                    earliestAnyDate = date
                }

                val isOvernight = eMin < sMin
                if (!isOvernight) {
                    if (latestSameDayEnd == null || eMin > latestSameDayEnd) {
                        latestSameDayEnd = eMin
                        latestSameDayDate = date
                    }
                } else {
                    if (latestOvernightEnd == null || eMin > latestOvernightEnd) {
                        latestOvernightEnd = eMin
                        latestOvernightDate = date
                    }
                }
            }
            if (dayFirstStart != null && dayLastEnd != null) {
                dayWorkBounds.add(Triple(date, dayFirstStart, dayLastEnd))
            }

            if (dayMins > longestDayMinutes) {
                longestDayMinutes = dayMins
                longestDayDate = date
            }
            if (isEligibleForShortestWorkday(day) && dayMins in 1 until shortestDayMinutes) {
                shortestDayMinutes = dayMins
                shortestDayDate = date
            }

            val holName = holidaysMap[date]
            if (holName != null) {
                holidaysWorkedCount++
                holidayNames.add(holName)
            }
        }

        val today = LocalDate.now()
        val endOfYear = LocalDate.of(year, 12, 31)
        val streakLimitDate = if (year == today.year && today.isBefore(endOfYear)) today else endOfYear

        val streakAndWeekendStats = computeStreaksAndWeekends(
            year = year,
            allDays = allDays,
            streakLimitDate = streakLimitDate
        )
        val bestWork = streakAndWeekendStats.bestWorkDays
        val bestWorkStart = streakAndWeekendStats.bestWorkStart
        val bestWorkEnd = streakAndWeekendStats.bestWorkEnd
        val bestOff = streakAndWeekendStats.bestOffDays
        val bestOffStart = streakAndWeekendStats.bestOffStart
        val bestOffEnd = streakAndWeekendStats.bestOffEnd
        val coveredWeekends = streakAndWeekendStats.coveredWeekends
        val freeWeekends = streakAndWeekendStats.freeWeekends

        // Lyhyet lepovälit (< 11 h) & tiukin lepoväli työpäivien välillä
        var shortRestCount = 0
        var shortestRestMinutes: Int? = null
        var shortestRestDate: LocalDate? = null
        var shortestRestPrevDate: LocalDate? = null
        if (dayWorkBounds.size >= 2) {
            var prevDate = dayWorkBounds[0].first
            var prevEnd = dayWorkBounds[0].third
            for (i in 1 until dayWorkBounds.size) {
                val (curDate, sZdt, eZdt) = dayWorkBounds[i]
                val gapMins = Duration.between(prevEnd, sZdt).toMinutes().toInt()
                if (gapMins > 15) {
                    if (gapMins < 11 * 60) {
                        shortRestCount++
                    }
                    if (gapMins <= 48 * 60) {
                        if (shortestRestMinutes == null || gapMins < shortestRestMinutes) {
                            shortestRestMinutes = gapMins
                            shortestRestDate = curDate
                            shortestRestPrevDate = prevDate
                        }
                    }
                }
                if (eZdt.isAfter(prevEnd)) {
                    prevEnd = eZdt
                    prevDate = curDate
                }
            }
        }

        // Ahkerin ja kevyin kuukausi
        val activeMonths = (1..12).filter { monthMinutes[it] > 0 }
        val busiestMonth = activeMonths.maxByOrNull { monthMinutes[it] }
        val lightestMonth = if (activeMonths.size >= 2) activeMonths.minByOrNull { monthMinutes[it] } else null

        // Työteliäin viikonpäivä
        var busiestWeekdayIso: Int? = null
        var busiestWeekdayCount = 0
        for (iso in 1..7) {
            if (weekdayCounts[iso] > busiestWeekdayCount) {
                busiestWeekdayCount = weekdayCounts[iso]
                busiestWeekdayIso = iso
            }
        }

        // Vuoden profiili
        val nightPct = (nightCount * 100) / totalShifts
        val eveningPct = (eveningCount * 100) / totalShifts
        val morningPct = (morningCount * 100) / totalShifts

        val (profileKind, m1, m2) = when {
            nightCount >= 8 && nightPct >= 20 -> Triple(ProfileKind.NIGHT_OWL, nightCount, nightPct)
            holidaysWorkedCount >= 5 -> Triple(ProfileKind.HOLIDAY_HERO, holidaysWorkedCount, 0)
            unitsCount >= 4 -> Triple(ProfileKind.UNIT_EXPLORER, unitsCount, 0)
            eveningPct >= 55 -> Triple(ProfileKind.EVENING_FOX, eveningPct, eveningCount)
            morningPct >= 58 -> Triple(ProfileKind.EARLY_BIRD, morningPct, morningCount)
            else -> Triple(ProfileKind.STEADY_ANCHOR, totalShifts, 0)
        }

        val effEarliestStart = earliestMorningStart ?: earliestAnyStart
        val effEarliestDate = if (earliestMorningStart != null) earliestMorningDate else earliestAnyDate
        val effLatestEnd = latestSameDayEnd ?: latestOvernightEnd
        val effLatestDate = if (latestSameDayEnd != null) latestSameDayDate else latestOvernightDate
        val effLatestOvernight = latestSameDayEnd == null && latestOvernightEnd != null

        val singleOffStreak = computeSingleOffWorkStreak(
            year = year,
            workedDates = workedDates,
            coveredMonths = coveredMonths,
            streakLimitDate = streakLimitDate
        )

        return YearlyFunStats(
            year = year,
            profileKind = profileKind,
            profileMetric1 = m1,
            profileMetric2 = m2,
            totalMinutes = totalMinutes,
            longestWorkStreakDays = bestWork,
            longestWorkStreakStart = bestWorkStart,
            longestWorkStreakEnd = bestWorkEnd,
            longestOffStreakDays = bestOff,
            longestOffStreakStart = bestOffStart,
            longestOffStreakEnd = bestOffEnd,
            longestDayMinutes = longestDayMinutes,
            longestDayDate = longestDayDate,
            shortestDayMinutes = if (shortestDayMinutes == Int.MAX_VALUE) 0 else shortestDayMinutes,
            shortestDayDate = shortestDayDate,
            shortRestCount = shortRestCount,
            shortestRestMinutes = shortestRestMinutes,
            busiestMonth = busiestMonth,
            busiestMonthMinutes = busiestMonth?.let { monthMinutes[it] } ?: 0,
            lightestMonth = lightestMonth,
            lightestMonthMinutes = lightestMonth?.let { monthMinutes[it] } ?: 0,
            busiestWeekdayIso = busiestWeekdayIso,
            busiestWeekdayCount = busiestWeekdayCount,
            freeWeekendsCount = freeWeekends,
            coveredWeekendsCount = coveredWeekends,
            holidaysWorkedCount = holidaysWorkedCount,
            holidayHighlightNames = holidayNames.take(3),
            earliestStartMinutes = effEarliestStart,
            earliestStartDate = effEarliestDate,
            latestEndMinutes = effLatestEnd,
            latestEndDate = effLatestDate,
            latestEndWasOvernight = effLatestOvernight,
            longestSingleOffStreakWorkDays = singleOffStreak.workDays,
            longestSingleOffStreakSingleOffs = singleOffStreak.singleOffDays,
            longestSingleOffStreakStart = singleOffStreak.startDate,
            longestSingleOffStreakEnd = singleOffStreak.endDate,
            shortestRestDate = shortestRestDate,
            shortestRestPrevDate = shortestRestPrevDate
        )
    }

    internal fun formatRestDuration(context: Context, mins: Int): String {
        val h = mins / 60
        val m = mins % 60
        return when {
            h > 0 && m > 0 -> DemoModeHelper.str(context, R.string.dur_hm, h, m)
            h > 0 -> DemoModeHelper.str(context, R.string.dur_h, h)
            else -> DemoModeHelper.str(context, R.string.dur_m, m)
        }
    }

    private fun formatShortDateRange(start: LocalDate?, end: LocalDate?): String {
        if (start == null) return ""
        val fmt = ShiftDomainUtils.FMT_SHORT_DATE
        return if (end == null || end == start) {
            start.format(fmt)
        } else {
            "${start.format(fmt)}–${end.format(fmt)}"
        }
    }

    internal fun pickCommuteCity(totalKm: Double): Pair<CommuteCity, Double?> {
        if (totalKm < 80.0) {
            val first = FINLAND_CITIES.first()
            return first to (totalKm / first.roundTripKm.toDouble())
        }
        val farthest = FINLAND_CITIES.last()
        if (totalKm > farthest.roundTripKm + 190.0) {
            return farthest to (totalKm / farthest.roundTripKm.toDouble())
        }
        val closest = FINLAND_CITIES.minByOrNull { abs(it.roundTripKm - totalKm) } ?: farthest
        return closest to null
    }

    internal fun resolveProfileKind(
        totalShifts: Int,
        morningCount: Int,
        eveningCount: Int,
        nightCount: Int,
        holidaysWorkedCount: Int,
        unitsCount: Int,
        yearsCount: Int = 1
    ): Triple<ProfileKind, Int, Int> {
        val safeShifts = totalShifts.coerceAtLeast(1)
        val nightPct = (nightCount * 100) / safeShifts
        val eveningPct = (eveningCount * 100) / safeShifts
        val morningPct = (morningCount * 100) / safeShifts
        val holidayThreshold = maxOf(5, yearsCount.coerceAtLeast(1) * 4)
        return when {
            nightCount >= 8 && nightPct >= 20 -> Triple(ProfileKind.NIGHT_OWL, nightCount, nightPct)
            holidaysWorkedCount >= holidayThreshold -> Triple(ProfileKind.HOLIDAY_HERO, holidaysWorkedCount, 0)
            unitsCount >= 4 -> Triple(ProfileKind.UNIT_EXPLORER, unitsCount, 0)
            eveningPct >= 55 -> Triple(ProfileKind.EVENING_FOX, eveningPct, eveningCount)
            morningPct >= 58 -> Triple(ProfileKind.EARLY_BIRD, morningPct, morningCount)
            else -> Triple(ProfileKind.STEADY_ANCHOR, totalShifts, 0)
        }
    }

    internal fun createProfileCardView(
        context: Context,
        kind: ProfileKind,
        metric1: Int,
        metric2: Int = 0,
        animEnabled: Boolean,
        kickerRes: Int = R.string.yearly_profile_kicker
    ): LinearLayout {
        val altBg = UiStyleHelper.cardAltHex(context)
        val accentHex = UiStyleHelper.accentHex(context)
        val primaryColor = UiStyleHelper.parseColorCached(UiStyleHelper.textPrimaryHex(context))
        val secondaryColor = UiStyleHelper.parseColorCached(UiStyleHelper.textSecondaryHex(context))

        val (profileAccentHex, profileTitleRes, profileSubText) = when (kind) {
            ProfileKind.NIGHT_OWL -> Triple(
                UiStyleHelper.requestColors(context).third,
                R.string.yearly_profile_night_owl,
                DemoModeHelper.str(context, R.string.yearly_profile_night_owl_sub, metric1, metric2)
            )
            ProfileKind.HOLIDAY_HERO -> Triple(
                UiStyleHelper.warningIconHex(context),
                R.string.yearly_profile_holiday_hero,
                DemoModeHelper.str(context, R.string.yearly_profile_holiday_hero_sub, metric1)
            )
            ProfileKind.UNIT_EXPLORER -> Triple(
                UiStyleHelper.positiveTextHex(context),
                R.string.yearly_profile_unit_explorer,
                DemoModeHelper.str(context, R.string.yearly_profile_unit_explorer_sub, metric1)
            )
            ProfileKind.EVENING_FOX -> Triple(
                UiStyleHelper.accentAltHex(context),
                R.string.yearly_profile_evening_fox,
                DemoModeHelper.str(context, R.string.yearly_profile_evening_fox_sub, metric1)
            )
            ProfileKind.EARLY_BIRD -> Triple(
                UiStyleHelper.positiveTextHex(context),
                R.string.yearly_profile_early_bird,
                DemoModeHelper.str(context, R.string.yearly_profile_early_bird_sub, metric1)
            )
            ProfileKind.STEADY_ANCHOR -> Triple(
                accentHex,
                R.string.yearly_profile_steady,
                DemoModeHelper.str(context, R.string.yearly_profile_steady_sub, metric1)
            )
        }

        val profileCard = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = UiStyleHelper.cardCornerAccentBg(
                context = context,
                fillHex = altBg,
                radiusDp = 12f,
                accentHex = profileAccentHex,
                strong = false
            )
            setPadding(context.dp(12), context.dp(10), context.dp(12), context.dp(10))
        }
        val mascotView = ProfileMascotView(context, kind, profileAccentHex, animEnabled)
        profileCard.addView(
            mascotView,
            LayoutParams(context.dp(50), context.dp(50)).apply { marginEnd = context.dp(12) }
        )

        val profileTextCol = LinearLayout(context).apply { orientation = VERTICAL }
        profileTextCol.addView(
            TextView(context).apply {
                text = DemoModeHelper.str(context, kickerRes)
                setTextColor(UiStyleHelper.parseColorCached(profileAccentHex))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
                setTypeface(typeface, Typeface.BOLD)
                isAllCaps = true
                letterSpacing = 0.06f
            }
        )
        profileTextCol.addView(
            TextView(context).apply {
                text = DemoModeHelper.str(context, profileTitleRes)
                setTextColor(primaryColor)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 15.5f)
                setTypeface(typeface, Typeface.BOLD)
                setPadding(0, context.dp(1), 0, context.dp(2))
            }
        )
        profileTextCol.addView(
            TextView(context).apply {
                text = profileSubText
                setTextColor(secondaryColor)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                UiStyleHelper.applyTabularNums(this)
            }
        )
        profileCard.addView(profileTextCol, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
        return profileCard
    }

    fun appendFunStatsSection(
        context: Context,
        parent: LinearLayout,
        stats: YearlyFunStats,
        totalCommuteKm: Double,
        holidayMedals: List<HolidayMedalHelper.HolidayMedal> = emptyList(),
        onOpenCalendarHighlight: ((CalendarFocusHighlight) -> Unit)? = null
    ) {
        val en = DemoModeHelper.isEnglish(context)
        val altBg = UiStyleHelper.cardAltHex(context)
        val accentHex = UiStyleHelper.accentHex(context)
        val accentColor = UiStyleHelper.parseColorCached(accentHex)
        val primaryColor = UiStyleHelper.parseColorCached(UiStyleHelper.textPrimaryHex(context))
        val secondaryColor = UiStyleHelper.parseColorCached(UiStyleHelper.textSecondaryHex(context))
        val mutedColor = UiStyleHelper.parseColorCached(UiStyleHelper.textMutedHex(context))
        val animEnabled = UiStyleHelper.areAnimationsEnabled(context)

        val sectionHeader = TextView(context).apply {
            text = DemoModeHelper.str(context, R.string.yearly_fun_section_header)
            setTextColor(accentColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            setTypeface(typeface, Typeface.BOLD)
            isAllCaps = true
            letterSpacing = 0.05f
            setPadding(0, context.dp(6), 0, context.dp(6))
        }
        parent.addView(sectionHeader)

        // 1. Vuoden profiilikortti + kevyesti animoitu vektorimaskotti
        val profileCard = createProfileCardView(
            context = context,
            kind = stats.profileKind,
            metric1 = stats.profileMetric1,
            metric2 = stats.profileMetric2,
            animEnabled = animEnabled
        )
        parent.addView(profileCard, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { bottomMargin = context.dp(8) })
        animateReveal(profileCard, delayMs = 20L, enabled = animEnabled)

        // 1b. Pyhäpäiväputkien mitalit (vain jos ansaittu)
        if (holidayMedals.isNotEmpty()) {
            HolidayMedalHelper.appendYearMedalsCard(context, parent, holidayMedals, animEnabled)
        }

        // 2. Nippelifaktojen kortti
        val posDotHex = UiStyleHelper.positiveTextHex(context)
        val warnDotHex = UiStyleHelper.warningIconHex(context)
        val negDotHex = UiStyleHelper.negativeTextHex(context)
        val reqDotHex = UiStyleHelper.requestColors(context).third
        val infoDotHex = accentHex

        val factRows = ArrayList<FactRow>()

        // Työaika täysinä 24 h vuorokausina
        val days24h = stats.totalMinutes / 1440.0
        if (days24h >= 0.5) {
            factRows.add(
                FactRow(
                    infoDotHex,
                    DemoModeHelper.str(context, R.string.yearly_fun_work_24h),
                    DemoModeHelper.str(context, R.string.yearly_fun_work_24h_val, ShiftDomainUtils.formatDecimal(days24h, en, 1))
                )
            )
        }

        // Pisin työputki
        if (stats.longestWorkStreakDays >= 2) {
            val lbl = DemoModeHelper.str(context, R.string.yearly_fun_longest_work_streak)
            val range = formatShortDateRange(stats.longestWorkStreakStart, stats.longestWorkStreakEnd)
            val sDate = stats.longestWorkStreakStart
            factRows.add(
                FactRow(
                    warnDotHex,
                    lbl,
                    DemoModeHelper.str(context, R.string.yearly_fun_days_with_range, stats.longestWorkStreakDays, range),
                    highlight = sDate?.let { sd ->
                        CalendarFocusHighlight(
                            startDate = sd,
                            endDate = stats.longestWorkStreakEnd ?: sd,
                            label = "$lbl • $range",
                            accentHex = warnDotHex,
                            highlightCells = true
                        )
                    }
                )
            )
        }

        // Pisin työputki ykkösvapailla (vasta >= 2 peräkkäistä vapaata katkaisee)
        if (stats.longestSingleOffStreakWorkDays >= 4 && stats.longestSingleOffStreakSingleOffs > 0) {
            val lbl = DemoModeHelper.str(context, R.string.yearly_fun_longest_single_off_streak)
            val range = formatShortDateRange(stats.longestSingleOffStreakStart, stats.longestSingleOffStreakEnd)
            val sDate = stats.longestSingleOffStreakStart
            factRows.add(
                FactRow(
                    warnDotHex,
                    lbl,
                    DemoModeHelper.str(
                        context,
                        R.string.yearly_fun_single_off_val,
                        stats.longestSingleOffStreakWorkDays,
                        stats.longestSingleOffStreakSingleOffs,
                        range
                    ),
                    highlight = sDate?.let { sd ->
                        CalendarFocusHighlight(
                            startDate = sd,
                            endDate = stats.longestSingleOffStreakEnd ?: sd,
                            label = "$lbl • $range",
                            accentHex = warnDotHex,
                            highlightCells = true
                        )
                    }
                )
            )
        }

        // Pisin vapaaputki
        if (stats.longestOffStreakDays >= 2) {
            val lbl = DemoModeHelper.str(context, R.string.yearly_fun_longest_off_streak)
            val range = formatShortDateRange(stats.longestOffStreakStart, stats.longestOffStreakEnd)
            val sDate = stats.longestOffStreakStart
            factRows.add(
                FactRow(
                    posDotHex,
                    lbl,
                    DemoModeHelper.str(context, R.string.yearly_fun_days_with_range, stats.longestOffStreakDays, range),
                    highlight = sDate?.let { sd ->
                        CalendarFocusHighlight(
                            startDate = sd,
                            endDate = stats.longestOffStreakEnd ?: sd,
                            label = "$lbl • $range",
                            accentHex = posDotHex,
                            highlightCells = true
                        )
                    }
                )
            )
        }

        // Pisin ja lyhin työpäivä
        if (stats.longestDayMinutes > 0 && stats.longestDayDate != null) {
            val lbl = DemoModeHelper.str(context, R.string.yearly_fun_longest_day)
            val hStr = ShiftDomainUtils.formatHoursDecimal(stats.longestDayMinutes, en)
            val dStr = stats.longestDayDate.format(ShiftDomainUtils.FMT_SHORT_DATE)
            factRows.add(
                FactRow(
                    warnDotHex,
                    lbl,
                    "$hStr h ($dStr)",
                    highlight = CalendarFocusHighlight(
                        startDate = stats.longestDayDate,
                        endDate = stats.longestDayDate,
                        label = "$lbl • $hStr h ($dStr)",
                        accentHex = warnDotHex,
                        highlightCells = true
                    )
                )
            )
        }
        if (stats.shortestDayMinutes in 1 until stats.longestDayMinutes && stats.shortestDayDate != null) {
            val lbl = DemoModeHelper.str(context, R.string.yearly_fun_shortest_day)
            val hStr = ShiftDomainUtils.formatHoursDecimal(stats.shortestDayMinutes, en)
            val dStr = stats.shortestDayDate.format(ShiftDomainUtils.FMT_SHORT_DATE)
            factRows.add(
                FactRow(
                    posDotHex,
                    lbl,
                    "$hStr h ($dStr)",
                    highlight = CalendarFocusHighlight(
                        startDate = stats.shortestDayDate,
                        endDate = stats.shortestDayDate,
                        label = "$lbl • $hStr h ($dStr)",
                        accentHex = posDotHex,
                        highlightCells = true
                    )
                )
            )
        }

        // Lyhyet lepovälit / tiukin palautuminen
        if (stats.shortRestCount > 0 && stats.shortestRestMinutes != null) {
            val lbl = DemoModeHelper.str(context, R.string.yearly_fun_short_rests)
            val restStr = formatRestDuration(context, stats.shortestRestMinutes)
            val restDate = stats.shortestRestDate
            val restStart = stats.shortestRestPrevDate?.takeIf { restDate != null && !it.isAfter(restDate) } ?: restDate
            factRows.add(
                FactRow(
                    negDotHex,
                    lbl,
                    DemoModeHelper.str(
                        context,
                        R.string.yearly_fun_short_rests_val,
                        stats.shortRestCount,
                        restStr
                    ),
                    highlight = if (restStart != null && restDate != null) {
                        CalendarFocusHighlight(
                            startDate = restStart,
                            endDate = restDate,
                            label = "$lbl • $restStr",
                            accentHex = negDotHex,
                            highlightCells = true
                        )
                    } else null
                )
            )
        } else if (stats.shortestRestMinutes != null) {
            val lbl = DemoModeHelper.str(context, R.string.yearly_fun_tightest_rest)
            val restStr = formatRestDuration(context, stats.shortestRestMinutes)
            val restDate = stats.shortestRestDate
            val restStart = stats.shortestRestPrevDate?.takeIf { restDate != null && !it.isAfter(restDate) } ?: restDate
            factRows.add(
                FactRow(
                    posDotHex,
                    lbl,
                    restStr,
                    highlight = if (restStart != null && restDate != null) {
                        CalendarFocusHighlight(
                            startDate = restStart,
                            endDate = restDate,
                            label = "$lbl • $restStr",
                            accentHex = posDotHex,
                            highlightCells = true
                        )
                    } else null
                )
            )
        }

        // Ahkerin & kevyin kuukausi
        val monthNames = DemoModeHelper.strArray(context, R.array.months_full)
        if (stats.busiestMonth != null && stats.busiestMonth in 1..12) {
            val lbl = DemoModeHelper.str(context, R.string.yearly_fun_busiest_month)
            val mName = monthNames.getOrElse(stats.busiestMonth - 1) { stats.busiestMonth.toString() }
            val hStr = ShiftDomainUtils.formatHoursDecimal(stats.busiestMonthMinutes, en)
            val targetYm = YearMonth.of(stats.year, stats.busiestMonth)
            factRows.add(
                FactRow(
                    infoDotHex,
                    lbl,
                    "$mName • $hStr h",
                    highlight = CalendarFocusHighlight(
                        startDate = targetYm.atDay(1),
                        endDate = targetYm.atEndOfMonth(),
                        label = "$lbl • $mName ($hStr h)",
                        accentHex = infoDotHex,
                        highlightCells = false
                    )
                )
            )
        }
        if (stats.lightestMonth != null && stats.lightestMonth != stats.busiestMonth && stats.lightestMonth in 1..12) {
            val lbl = DemoModeHelper.str(context, R.string.yearly_fun_lightest_month)
            val mName = monthNames.getOrElse(stats.lightestMonth - 1) { stats.lightestMonth.toString() }
            val hStr = ShiftDomainUtils.formatHoursDecimal(stats.lightestMonthMinutes, en)
            val targetYm = YearMonth.of(stats.year, stats.lightestMonth)
            factRows.add(
                FactRow(
                    posDotHex,
                    lbl,
                    "$mName • $hStr h",
                    highlight = CalendarFocusHighlight(
                        startDate = targetYm.atDay(1),
                        endDate = targetYm.atEndOfMonth(),
                        label = "$lbl • $mName ($hStr h)",
                        accentHex = posDotHex,
                        highlightCells = false
                    )
                )
            )
        }

        // Työteliäin viikonpäivä
        val fullWeekdays = DemoModeHelper.strArray(context, R.array.weekdays_full)
        if (stats.busiestWeekdayIso != null && stats.busiestWeekdayIso in 1..7 && stats.busiestWeekdayCount > 0) {
            val wName = fullWeekdays.getOrElse(stats.busiestWeekdayIso - 1) { "" }
            val shWord = DemoModeHelper.str(context, if (stats.busiestWeekdayCount == 1) R.string.shift_word_one else R.string.shift_word_many)
            factRows.add(
                FactRow(
                    reqDotHex,
                    DemoModeHelper.str(context, R.string.yearly_fun_busiest_weekday),
                    "$wName • ${stats.busiestWeekdayCount} $shWord"
                )
            )
        }

        // Vapaat viikonloput
        if (stats.coveredWeekendsCount > 0) {
            factRows.add(
                FactRow(
                    posDotHex,
                    DemoModeHelper.str(context, R.string.yearly_fun_free_weekends),
                    "${stats.freeWeekendsCount} / ${stats.coveredWeekendsCount}"
                )
            )
        }

        // Pyhäpäiväsankari
        if (stats.holidaysWorkedCount > 0) {
            val detail = if (stats.holidayHighlightNames.isNotEmpty()) {
                val sample = stats.holidayHighlightNames.take(2).joinToString(", ")
                DemoModeHelper.str(context, R.string.yearly_fun_holidays_with_names, stats.holidaysWorkedCount, sample)
            } else {
                DemoModeHelper.str(context, R.string.yearly_fun_holidays_count, stats.holidaysWorkedCount)
            }
            factRows.add(
                FactRow(
                    warnDotHex,
                    DemoModeHelper.str(context, R.string.yearly_fun_holidays_worked),
                    detail
                )
            )
        }

        // Aikaisin startti & myöhäisin lopetus
        if (stats.earliestStartMinutes != null && stats.latestEndMinutes != null) {
            val earlyStr = ShiftDomainUtils.formatClockMinutes(stats.earliestStartMinutes)
            val lateStr = ShiftDomainUtils.formatClockMinutes(stats.latestEndMinutes)
            val timeSummary = if (stats.latestEndWasOvernight) {
                DemoModeHelper.str(context, R.string.yearly_fun_clock_extremes_overnight, earlyStr, lateStr)
            } else {
                "$earlyStr  /  $lateStr"
            }
            factRows.add(
                FactRow(
                    infoDotHex,
                    DemoModeHelper.str(context, R.string.yearly_fun_clock_extremes),
                    timeSummary
                )
            )
        }

        if (factRows.isNotEmpty()) {
            val anyLinkable = onOpenCalendarHighlight != null && factRows.any { it.highlight != null }
            val factsCard = LinearLayout(context).apply {
                orientation = VERTICAL
                background = UiStyleHelper.hairlineBg(context, altBg, 12f)
                setPadding(context.dp(8), context.dp(8), context.dp(8), context.dp(8))
            }
            factRows.forEachIndexed { idx, item ->
                val hl = item.highlight
                val clickable = onOpenCalendarHighlight != null && hl != null
                val row = LinearLayout(context).apply {
                    orientation = HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(context.dp(4), context.dp(5), context.dp(4), context.dp(5))
                    if (onOpenCalendarHighlight != null && hl != null) {
                        background = UiStyleHelper.rippleTransparentBg(context, 8f)
                        setOnClickListener {
                            UiStyleHelper.performTickHaptic(it)
                            onOpenCalendarHighlight.invoke(hl)
                        }
                    }
                }
                val dot = View(context).apply {
                    background = UiStyleHelper.ovalBg(item.dotHex)
                }
                row.addView(dot, LayoutParams(context.dp(7), context.dp(7)).apply { marginEnd = context.dp(8) })
                row.addView(
                    TextView(context).apply {
                        text = item.label
                        setTextColor(secondaryColor)
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.2f)
                    },
                    LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = context.dp(8) }
                )
                row.addView(
                    TextView(context).apply {
                        text = item.value
                        setTextColor(primaryColor)
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.2f)
                        setTypeface(typeface, Typeface.BOLD)
                        gravity = Gravity.END
                        UiStyleHelper.applyTabularNums(this)
                    }
                )
                if (anyLinkable) {
                    if (clickable) {
                        row.addView(
                            TextView(context).apply {
                                text = "›"
                                setTextColor(mutedColor)
                                alpha = 0.72f
                                setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                                gravity = Gravity.END or Gravity.CENTER_VERTICAL
                                includeFontPadding = false
                            },
                            LayoutParams(context.dp(12), LayoutParams.WRAP_CONTENT).apply { marginStart = context.dp(4) }
                        )
                    } else {
                        row.addView(
                            View(context),
                            LayoutParams(context.dp(12), 1).apply { marginStart = context.dp(4) }
                        )
                    }
                }
                factsCard.addView(row)
                if (idx < factRows.lastIndex) {
                    factsCard.addView(
                        View(context).apply {
                            setBackgroundColor(UiStyleHelper.parseColorCached(UiStyleHelper.hairlineHex(context)))
                        },
                        LayoutParams(LayoutParams.MATCH_PARENT, 1).apply {
                            marginStart = context.dp(4)
                            marginEnd = context.dp(4)
                        }
                    )
                }
                animateReveal(row, delayMs = 45L + idx * 28L, enabled = animEnabled)
            }
            parent.addView(factsCard, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { bottomMargin = context.dp(8) })
        }

        // 3. Suomen työmatkakartta + kulkutavan valitsin (Auto / Pyörä / Kävely)
        appendCommuteMapCard(context, parent, totalCommuteKm, animEnabled, delayMs = 90L)
    }

    internal fun formatCommuteTimeComparison(
        context: Context,
        mode: CommuteMode,
        totalCommuteKm: Double,
        hours: Double
    ): String {
        val en = DemoModeHelper.isEnglish(context)
        return when (mode) {
            CommuteMode.CAR -> when {
                hours >= 37.5 -> DemoModeHelper.str(
                    context,
                    R.string.hof_commute_fun_car_weeks,
                    ShiftDomainUtils.formatDecimal(hours / 37.5, en, 1)
                )
                hours >= 4.0 -> DemoModeHelper.str(
                    context,
                    R.string.hof_commute_fun_car_movies,
                    (hours / 2.0).toInt().coerceAtLeast(1)
                )
                else -> DemoModeHelper.str(
                    context,
                    R.string.hof_commute_fun_car_sauna,
                    ShiftDomainUtils.formatDecimal(hours.coerceAtLeast(0.5), en, 1)
                )
            }
            CommuteMode.BIKE -> when {
                hours >= 45.0 -> DemoModeHelper.str(
                    context,
                    R.string.hof_commute_fun_bike_tour,
                    (hours / 4.5).toInt().coerceAtLeast(1)
                )
                hours >= 8.0 -> DemoModeHelper.str(
                    context,
                    R.string.hof_commute_fun_bike_days,
                    ShiftDomainUtils.formatDecimal(hours / 8.0, en, 1)
                )
                else -> DemoModeHelper.str(
                    context,
                    R.string.hof_commute_fun_bike_short,
                    hours.toInt().coerceAtLeast(1)
                )
            }
            CommuteMode.WALK -> when {
                hours >= 168.0 -> DemoModeHelper.str(
                    context,
                    R.string.hof_commute_fun_walk_weeks,
                    ShiftDomainUtils.formatDecimal(hours / 168.0, en, 1)
                )
                hours >= 24.0 -> DemoModeHelper.str(
                    context,
                    R.string.hof_commute_fun_walk_days,
                    ShiftDomainUtils.formatDecimal(hours / 24.0, en, 1),
                    (totalCommuteKm / 42.195).toInt().coerceAtLeast(1)
                )
                else -> DemoModeHelper.str(
                    context,
                    R.string.hof_commute_fun_walk_short,
                    (hours / 0.75).toInt().coerceAtLeast(1)
                )
            }
        }
    }

    internal fun appendCommuteMapCard(
        context: Context,
        parent: LinearLayout,
        totalCommuteKm: Double,
        animEnabled: Boolean,
        delayMs: Long = 90L,
        showFunTimeComparison: Boolean = false
    ) {
        if (totalCommuteKm < 1.0) return
        val en = DemoModeHelper.isEnglish(context)
        val altBg = UiStyleHelper.cardAltHex(context)
        val cardBg = UiStyleHelper.cardHex(context)
        val accentHex = UiStyleHelper.accentHex(context)
        val accentColor = UiStyleHelper.parseColorCached(accentHex)
        val primaryColor = UiStyleHelper.parseColorCached(UiStyleHelper.textPrimaryHex(context))
        val secondaryColor = UiStyleHelper.parseColorCached(UiStyleHelper.textSecondaryHex(context))
        val mutedColor = UiStyleHelper.parseColorCached(UiStyleHelper.textMutedHex(context))

        val (targetCity, multiplier) = pickCommuteCity(totalCommuteKm)
        val earthPct = (totalCommuteKm / EARTH_CIRCUMFERENCE_KM) * 100.0
        val earthPctStr = ShiftDomainUtils.formatDecimal(earthPct, en, if (earthPct >= 10.0) 1 else 2)

        val mapCard = LinearLayout(context).apply {
            orientation = VERTICAL
            background = UiStyleHelper.hairlineBg(context, altBg, 12f)
            setPadding(context.dp(12), context.dp(10), context.dp(12), context.dp(10))
        }

        val topRow = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        val mapView = FinlandCommuteMapView(
            context = context,
            targetCity = targetCity,
            animateEnabled = animEnabled
        )
        topRow.addView(
            mapView,
            LayoutParams(context.dp(110), context.dp(184)).apply { marginEnd = context.dp(12) }
        )

        val mapInfoCol = LinearLayout(context).apply { orientation = VERTICAL }
        mapInfoCol.addView(
            TextView(context).apply {
                text = DemoModeHelper.str(context, R.string.yearly_fun_map_kicker)
                setTextColor(accentColor)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
                setTypeface(typeface, Typeface.BOLD)
                isAllCaps = true
                letterSpacing = 0.05f
            }
        )
        mapInfoCol.addView(
            TextView(context).apply {
                text = "${HELSINKI.name} ↔ ${targetCity.name}"
                setTextColor(primaryColor)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
                setTypeface(typeface, Typeface.BOLD)
                setPadding(0, context.dp(2), 0, context.dp(3))
            }
        )

        val routeDescText = if (multiplier != null) {
            DemoModeHelper.str(
                context,
                R.string.yearly_fun_map_route_mult,
                ShiftDomainUtils.formatDecimal(multiplier, en, 1),
                targetCity.name
            )
        } else {
            DemoModeHelper.str(
                context,
                R.string.yearly_fun_map_route_match,
                targetCity.name,
                targetCity.roundTripKm
            )
        }
        mapInfoCol.addView(
            TextView(context).apply {
                text = routeDescText
                setTextColor(secondaryColor)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                UiStyleHelper.applyTabularNums(this)
            }
        )

        mapInfoCol.addView(
            TextView(context).apply {
                text = DemoModeHelper.str(context, R.string.yearly_fun_earth_pct, earthPctStr)
                setTextColor(mutedColor)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                setPadding(0, context.dp(6), 0, context.dp(8))
                UiStyleHelper.applyTabularNums(this)
            }
        )

        val travelTimeTitleTv = TextView(context).apply {
            text = DemoModeHelper.str(context, R.string.yearly_fun_travel_time_label)
            setTextColor(mutedColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
            setTypeface(typeface, Typeface.BOLD)
            isAllCaps = true
            letterSpacing = 0.04f
        }
        mapInfoCol.addView(travelTimeTitleTv)

        val travelTimeValTv = TextView(context).apply {
            setTextColor(primaryColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            setTypeface(typeface, Typeface.BOLD)
            setPadding(0, context.dp(2), 0, context.dp(1))
            UiStyleHelper.applyTabularNums(this)
        }
        mapInfoCol.addView(travelTimeValTv)

        val travelTimeSubTv = TextView(context).apply {
            setTextColor(mutedColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            UiStyleHelper.applyTabularNums(this)
        }
        mapInfoCol.addView(travelTimeSubTv)

        topRow.addView(mapInfoCol, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
        mapCard.addView(topRow, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

        val funTimeNoteTv = TextView(context).apply {
            setTextColor(secondaryColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            background = UiStyleHelper.hairlineBg(context, cardBg, 10f)
            setPadding(context.dp(10), context.dp(7), context.dp(10), context.dp(7))
            visibility = if (showFunTimeComparison) View.VISIBLE else View.GONE
            UiStyleHelper.applyTabularNums(this)
        }
        if (showFunTimeComparison) {
            mapCard.addView(
                funTimeNoteTv,
                LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                    topMargin = context.dp(8)
                }
            )
        }

        // 3-asentoinen kulkutapavalitsin: Auto / Pyörä / Kävely
        val modeBar = UiStyleHelper.SlidingSegmentBar(context, paddingDp = 3).apply {
            applyTheme(cardBg)
        }
        val modes = listOf(
            CommuteMode.CAR to R.string.yearly_commute_mode_car,
            CommuteMode.BIKE to R.string.yearly_commute_mode_bike,
            CommuteMode.WALK to R.string.yearly_commute_mode_walk
        )
        var currentMode = getSavedCommuteMode(context)

        fun updateTravelTimeText(mode: CommuteMode, animateChange: Boolean) {
            val hours = totalCommuteKm / mode.speedKmh
            val days = hours / 24.0
            val hoursStr = ShiftDomainUtils.formatDecimal(hours, en, if (hours >= 100.0) 0 else 1)
            val daysStr = ShiftDomainUtils.formatDecimal(days, en, 1)
            val speedInt = mode.speedKmh.toInt()
            val mainStr = if (days >= 0.5) {
                DemoModeHelper.str(context, R.string.yearly_fun_travel_time_val_days, hoursStr, daysStr)
            } else {
                DemoModeHelper.str(context, R.string.yearly_fun_travel_time_val_hours, hoursStr)
            }
            val subStr = DemoModeHelper.str(context, R.string.yearly_fun_travel_speed_note, speedInt)
            travelTimeValTv.text = mainStr
            travelTimeSubTv.text = subStr
            if (showFunTimeComparison) {
                funTimeNoteTv.text = formatCommuteTimeComparison(context, mode, totalCommuteKm, hours)
            }
            if (animateChange && animEnabled) {
                if (showFunTimeComparison) {
                    funTimeNoteTv.animate().cancel()
                    funTimeNoteTv.alpha = 0.35f
                    funTimeNoteTv.animate().alpha(1f).setDuration(180L).start()
                }
                travelTimeValTv.animate().cancel()
                travelTimeValTv.alpha = 0.35f
                travelTimeValTv.translationY = context.dp(4).toFloat()
                travelTimeValTv.animate()
                    .alpha(1f)
                    .translationY(0f)
                    .setDuration(180L)
                    .setInterpolator(DecelerateInterpolator())
                    .start()
            }
        }

        modes.forEachIndexed { idx, (mode, labelRes) ->
            val segBtn = Button(context).apply {
                text = DemoModeHelper.str(context, labelRes)
                isAllCaps = false
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                setPadding(context.dp(4), 0, context.dp(4), 0)
                minWidth = 0
                minimumWidth = 0
                minHeight = 0
                minimumHeight = context.dp(30)
                setOnClickListener {
                    if (currentMode != mode) {
                        UiStyleHelper.performTickHaptic(it)
                        currentMode = mode
                        saveCommuteMode(context, mode)
                        modeBar.selectIndex(idx, animate = true)
                        updateTravelTimeText(mode, animateChange = true)
                        mapView.replayRouteAnimation()
                    }
                }
            }
            modeBar.addSegmentButton(segBtn, heightDp = 30)
        }
        val initialIdx = modes.indexOfFirst { it.first == currentMode }.coerceAtLeast(0)
        modeBar.selectIndex(initialIdx, animate = false)
        updateTravelTimeText(currentMode, animateChange = false)

        mapCard.addView(
            modeBar,
            LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                topMargin = context.dp(10)
            }
        )
        parent.addView(mapCard, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { bottomMargin = context.dp(8) })
        animateReveal(mapCard, delayMs = delayMs, enabled = animEnabled)
    }

    private fun animateReveal(view: View, delayMs: Long, enabled: Boolean) {
        if (!enabled) return
        val liftPx = UiStyleHelper.dpF(view.context, 8f)
        view.alpha = 0f
        view.translationY = liftPx
        view.animate()
            .alpha(1f)
            .translationY(0f)
            .setStartDelay(delayMs.coerceAtMost(320L))
            .setDuration(240L)
            .setInterpolator(DecelerateInterpolator())
            .start()
    }

    /**
     * Kevyt vektorimaskotti vuoden profiilille (0 bittiä kuvaresursseja, 100 % teemavärit).
     */
    private class ProfileMascotView(
        context: Context,
        private val kind: ProfileKind,
        accentHex: String,
        private val animateEnabled: Boolean
    ) : View(context) {

        private val accentColor = UiStyleHelper.parseColorCached(accentHex)
        private val badgeBgColor = ColorUtils.setAlphaComponent(accentColor, if (UiStyleHelper.isLight(context)) 34 else 46)
        private val badgeStrokeColor = ColorUtils.setAlphaComponent(accentColor, if (UiStyleHelper.isLight(context)) 88 else 110)
        private val cardColor = UiStyleHelper.parseColorCached(UiStyleHelper.cardHex(context))
        private val primaryColor = UiStyleHelper.parseColorCached(UiStyleHelper.textPrimaryHex(context))
        private val warnColor = UiStyleHelper.parseColorCached(UiStyleHelper.warningIconHex(context))

        private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
        private val tmpPath = Path()
        private val tmpRect = RectF()
        private var phase: Float = 0f
        private var animator: ValueAnimator? = null

        override fun onAttachedToWindow() {
            super.onAttachedToWindow()
            if (animateEnabled && animator == null) {
                animator = ValueAnimator.ofFloat(0f, 1f).apply {
                    duration = 3200L
                    repeatCount = ValueAnimator.INFINITE
                    repeatMode = ValueAnimator.RESTART
                    interpolator = LinearInterpolator()
                    addUpdateListener {
                        phase = it.animatedValue as Float
                        invalidate()
                    }
                    start()
                }
            }
        }

        override fun onDetachedFromWindow() {
            animator?.cancel()
            animator = null
            super.onDetachedFromWindow()
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val s = min(width, height).toFloat()
            if (s <= 0f) return
            val cx = width / 2f
            val cy = height / 2f
            val r = s * 0.46f

            // Taustaympyrä
            fillPaint.color = badgeBgColor
            canvas.drawCircle(cx, cy, r, fillPaint)
            strokePaint.color = badgeStrokeColor
            strokePaint.strokeWidth = s * 0.028f
            canvas.drawCircle(cx, cy, r, strokePaint)

            val bob = if (animateEnabled) sin(phase * 2.0 * PI).toFloat() * s * 0.032f else 0f
            val pulse = if (animateEnabled) 0.5f + 0.5f * sin(phase * 2.0 * PI).toFloat() else 0.7f

            canvas.save()
            canvas.translate(cx, cy + bob)

            when (kind) {
                ProfileKind.NIGHT_OWL -> drawOwl(canvas, s, pulse)
                ProfileKind.EARLY_BIRD -> drawEarlyBird(canvas, s, pulse)
                ProfileKind.EVENING_FOX -> drawFox(canvas, s, pulse)
                ProfileKind.HOLIDAY_HERO -> drawHolidayHero(canvas, s, pulse)
                ProfileKind.UNIT_EXPLORER -> drawCompass(canvas, s)
                ProfileKind.STEADY_ANCHOR -> drawLighthouse(canvas, s, pulse)
            }
            canvas.restore()
        }

        private fun drawOwl(c: Canvas, s: Float, pulse: Float) {
            // Pieni kuu taustalla
            fillPaint.color = ColorUtils.setAlphaComponent(warnColor, (150 + 80 * pulse).toInt().coerceIn(0, 255))
            c.drawCircle(s * 0.23f, -s * 0.22f, s * 0.08f, fillPaint)
            fillPaint.color = badgeBgColor
            c.drawCircle(s * 0.26f, -s * 0.24f, s * 0.068f, fillPaint)

            // Pöllön vartalo & korvatupsut
            fillPaint.color = accentColor
            tmpRect.set(-s * 0.21f, -s * 0.16f, s * 0.21f, s * 0.26f)
            c.drawRoundRect(tmpRect, s * 0.18f, s * 0.18f, fillPaint)
            tmpPath.reset()
            tmpPath.moveTo(-s * 0.18f, -s * 0.08f)
            tmpPath.lineTo(-s * 0.22f, -s * 0.24f)
            tmpPath.lineTo(-s * 0.07f, -s * 0.14f)
            tmpPath.close()
            c.drawPath(tmpPath, fillPaint)
            tmpPath.reset()
            tmpPath.moveTo(s * 0.18f, -s * 0.08f)
            tmpPath.lineTo(s * 0.22f, -s * 0.24f)
            tmpPath.lineTo(s * 0.07f, -s * 0.14f)
            tmpPath.close()
            c.drawPath(tmpPath, fillPaint)

            // Silmät (kevyt räpäytys)
            val blinking = animateEnabled && phase in 0.88f..0.93f
            fillPaint.color = cardColor
            c.drawCircle(-s * 0.085f, -s * 0.01f, s * 0.078f, fillPaint)
            c.drawCircle(s * 0.085f, -s * 0.01f, s * 0.078f, fillPaint)
            if (blinking) {
                strokePaint.color = primaryColor
                strokePaint.strokeWidth = s * 0.03f
                c.drawLine(-s * 0.125f, -s * 0.01f, -s * 0.045f, -s * 0.01f, strokePaint)
                c.drawLine(s * 0.045f, -s * 0.01f, s * 0.125f, -s * 0.01f, strokePaint)
            } else {
                fillPaint.color = primaryColor
                c.drawCircle(-s * 0.085f, -s * 0.01f, s * 0.036f, fillPaint)
                c.drawCircle(s * 0.085f, -s * 0.01f, s * 0.036f, fillPaint)
            }

            // Nokka
            fillPaint.color = warnColor
            tmpPath.reset()
            tmpPath.moveTo(-s * 0.045f, s * 0.055f)
            tmpPath.lineTo(s * 0.045f, s * 0.055f)
            tmpPath.lineTo(0f, s * 0.135f)
            tmpPath.close()
            c.drawPath(tmpPath, fillPaint)
        }

        private fun drawEarlyBird(c: Canvas, s: Float, pulse: Float) {
            // Nouseva aurinko taustalla
            fillPaint.color = ColorUtils.setAlphaComponent(warnColor, (125 + 95 * pulse).toInt().coerceIn(0, 255))
            c.drawCircle(0f, -s * 0.06f, s * (0.20f + 0.02f * pulse), fillPaint)

            // Pieni aamulintu
            fillPaint.color = accentColor
            tmpRect.set(-s * 0.22f, -s * 0.02f, s * 0.16f, s * 0.24f)
            c.drawOval(tmpRect, fillPaint)
            c.drawCircle(s * 0.10f, -s * 0.03f, s * 0.105f, fillPaint)
            // Pyrstö
            tmpPath.reset()
            tmpPath.moveTo(-s * 0.18f, s * 0.08f)
            tmpPath.lineTo(-s * 0.29f, -s * 0.01f)
            tmpPath.lineTo(-s * 0.23f, s * 0.16f)
            tmpPath.close()
            c.drawPath(tmpPath, fillPaint)
            // Nokka
            fillPaint.color = warnColor
            tmpPath.reset()
            tmpPath.moveTo(s * 0.19f, -s * 0.05f)
            tmpPath.lineTo(s * 0.29f, -s * 0.01f)
            tmpPath.lineTo(s * 0.19f, s * 0.03f)
            tmpPath.close()
            c.drawPath(tmpPath, fillPaint)
            // Silmä
            fillPaint.color = cardColor
            c.drawCircle(s * 0.125f, -s * 0.045f, s * 0.028f, fillPaint)
        }

        private fun drawFox(c: Canvas, s: Float, pulse: Float) {
            // Iltatähti oikeassa yläkulmassa
            drawTinyStar(c, s * 0.22f, -s * 0.22f, s * (0.065f + 0.018f * pulse), warnColor)

            // Ketun korvat ja kasvot
            fillPaint.color = accentColor
            tmpPath.reset()
            tmpPath.moveTo(-s * 0.21f, -s * 0.04f)
            tmpPath.lineTo(-s * 0.20f, -s * 0.25f)
            tmpPath.lineTo(-s * 0.05f, -s * 0.11f)
            tmpPath.close()
            c.drawPath(tmpPath, fillPaint)

            tmpPath.reset()
            tmpPath.moveTo(s * 0.21f, -s * 0.04f)
            tmpPath.lineTo(s * 0.20f, -s * 0.25f)
            tmpPath.lineTo(s * 0.05f, -s * 0.11f)
            tmpPath.close()
            c.drawPath(tmpPath, fillPaint)

            tmpPath.reset()
            tmpPath.moveTo(-s * 0.22f, -s * 0.05f)
            tmpPath.lineTo(s * 0.22f, -s * 0.05f)
            tmpPath.lineTo(0f, s * 0.24f)
            tmpPath.close()
            c.drawPath(tmpPath, fillPaint)

            // Vaaleat posket
            fillPaint.color = cardColor
            tmpPath.reset()
            tmpPath.moveTo(-s * 0.13f, s * 0.06f)
            tmpPath.lineTo(0f, s * 0.23f)
            tmpPath.lineTo(s * 0.13f, s * 0.06f)
            tmpPath.lineTo(0f, s * 0.10f)
            tmpPath.close()
            c.drawPath(tmpPath, fillPaint)

            // Silmät & kuononpää
            fillPaint.color = primaryColor
            c.drawCircle(-s * 0.08f, s * 0.01f, s * 0.028f, fillPaint)
            c.drawCircle(s * 0.08f, s * 0.01f, s * 0.028f, fillPaint)
            c.drawCircle(0f, s * 0.21f, s * 0.036f, fillPaint)
        }

        private fun drawHolidayHero(c: Canvas, s: Float, pulse: Float) {
            // Kilpi
            fillPaint.color = accentColor
            tmpPath.reset()
            tmpPath.moveTo(0f, -s * 0.25f)
            tmpPath.lineTo(s * 0.22f, -s * 0.16f)
            tmpPath.lineTo(s * 0.19f, s * 0.06f)
            tmpPath.quadTo(0f, s * 0.27f, 0f, s * 0.27f)
            tmpPath.quadTo(0f, s * 0.27f, -s * 0.19f, s * 0.06f)
            tmpPath.lineTo(-s * 0.22f, -s * 0.16f)
            tmpPath.close()
            c.drawPath(tmpPath, fillPaint)

            // Tähti kilven keskellä
            drawTinyStar(c, 0f, -s * 0.01f, s * (0.125f + 0.015f * pulse), cardColor)
        }

        private fun drawCompass(c: Canvas, s: Float) {
            strokePaint.color = accentColor
            strokePaint.strokeWidth = s * 0.045f
            c.drawCircle(0f, 0f, s * 0.25f, strokePaint)

            val swayDeg = if (animateEnabled) sin(phase * 2.0 * PI).toFloat() * 14f else 0f
            c.save()
            c.rotate(-32f + swayDeg)
            // Pohjoiskärki
            fillPaint.color = accentColor
            tmpPath.reset()
            tmpPath.moveTo(0f, -s * 0.20f)
            tmpPath.lineTo(s * 0.065f, 0f)
            tmpPath.lineTo(-s * 0.065f, 0f)
            tmpPath.close()
            c.drawPath(tmpPath, fillPaint)
            // Eteläkärki
            fillPaint.color = ColorUtils.setAlphaComponent(primaryColor, 140)
            tmpPath.reset()
            tmpPath.moveTo(0f, s * 0.20f)
            tmpPath.lineTo(s * 0.065f, 0f)
            tmpPath.lineTo(-s * 0.065f, 0f)
            tmpPath.close()
            c.drawPath(tmpPath, fillPaint)
            fillPaint.color = cardColor
            c.drawCircle(0f, 0f, s * 0.032f, fillPaint)
            c.restore()
        }

        private fun drawLighthouse(c: Canvas, s: Float, pulse: Float) {
            // Valokiila
            fillPaint.color = ColorUtils.setAlphaComponent(warnColor, (70 + 90 * pulse).toInt().coerceIn(0, 255))
            tmpPath.reset()
            tmpPath.moveTo(0f, -s * 0.13f)
            tmpPath.lineTo(s * 0.30f, -s * 0.23f)
            tmpPath.lineTo(s * 0.30f, -s * 0.03f)
            tmpPath.close()
            c.drawPath(tmpPath, fillPaint)

            // Majakan torni
            fillPaint.color = accentColor
            tmpPath.reset()
            tmpPath.moveTo(-s * 0.07f, -s * 0.14f)
            tmpPath.lineTo(s * 0.07f, -s * 0.14f)
            tmpPath.lineTo(s * 0.13f, s * 0.22f)
            tmpPath.lineTo(-s * 0.13f, s * 0.22f)
            tmpPath.close()
            c.drawPath(tmpPath, fillPaint)

            // Vaalea raita ja lyhtyhuone
            fillPaint.color = cardColor
            c.drawRect(-s * 0.09f, -s * 0.01f, s * 0.09f, s * 0.07f, fillPaint)
            fillPaint.color = warnColor
            c.drawCircle(0f, -s * 0.15f, s * 0.055f, fillPaint)
            fillPaint.color = accentColor
            tmpPath.reset()
            tmpPath.moveTo(-s * 0.08f, -s * 0.19f)
            tmpPath.lineTo(0f, -s * 0.27f)
            tmpPath.lineTo(s * 0.08f, -s * 0.19f)
            tmpPath.close()
            c.drawPath(tmpPath, fillPaint)
        }

        private fun drawTinyStar(c: Canvas, x: Float, y: Float, radius: Float, colorInt: Int) {
            fillPaint.color = colorInt
            tmpPath.reset()
            for (i in 0 until 8) {
                val r = if (i % 2 == 0) radius else radius * 0.42f
                val angle = (i * PI / 4.0) - PI / 2.0
                val px = x + (cos(angle) * r).toFloat()
                val py = y + (sin(angle) * r).toFloat()
                if (i == 0) tmpPath.moveTo(px, py) else tmpPath.lineTo(px, py)
            }
            tmpPath.close()
            c.drawPath(tmpPath, fillPaint)
        }
    }

    /**
     * Animoitu Suomen vektorikartta, joka piirtää kaarevan edestakaisen reitin Helsingistä kohdekaupunkiin.
     */
    private class FinlandCommuteMapView(
        context: Context,
        private val targetCity: CommuteCity,
        private val animateEnabled: Boolean
    ) : View(context) {

        private val bgColor = UiStyleHelper.parseColorCached(UiStyleHelper.cardHex(context))
        private val mapFillColor = UiStyleHelper.parseColorCached(UiStyleHelper.headerCellHex(context))
        private val mapStrokeColor = UiStyleHelper.parseColorCached(UiStyleHelper.borderHex(context))
        private val accentColor = UiStyleHelper.parseColorCached(UiStyleHelper.accentHex(context))
        private val startDotColor = UiStyleHelper.parseColorCached(UiStyleHelper.positiveTextHex(context))
        private val textPrimaryColor = UiStyleHelper.parseColorCached(UiStyleHelper.textPrimaryHex(context))
        private val textMutedColor = UiStyleHelper.parseColorCached(UiStyleHelper.textMutedHex(context))
        private val hairlineColor = UiStyleHelper.parseColorCached(UiStyleHelper.hairlineHex(context))

        private val cardFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            color = bgColor
        }
        private val cardStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = UiStyleHelper.dpF(context, 1f)
            color = hairlineColor
        }
        private val mapFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            color = mapFillColor
        }
        private val mapStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = UiStyleHelper.dpF(context, 1.1f)
            strokeJoin = Paint.Join.ROUND
            color = mapStrokeColor
        }
        private val routeGhostPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = UiStyleHelper.dpF(context, 1.5f)
            strokeCap = Paint.Cap.ROUND
            color = ColorUtils.setAlphaComponent(accentColor, 55)
            pathEffect = DashPathEffect(floatArrayOf(UiStyleHelper.dpF(context, 3f), UiStyleHelper.dpF(context, 3f)), 0f)
        }
        private val routePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = UiStyleHelper.dpF(context, 2.2f)
            strokeCap = Paint.Cap.ROUND
            color = accentColor
        }
        private val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        private val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textSize = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 9.2f, context.resources.displayMetrics)
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            color = textPrimaryColor
        }
        private val startLabelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textSize = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 8.5f, context.resources.displayMetrics)
            color = textMutedColor
        }

        private val finlandPath = Path()
        private val alandPath = Path()
        private val fullRoutePath = Path()
        private val partialRoutePath = Path()
        private val pathMeasure = PathMeasure()
        private val bgRect = RectF()

        private var mapLeft = 0f
        private var mapTop = 0f
        private var mapW = 0f
        private var mapH = 0f

        private var routeProgress: Float = if (animateEnabled) 0f else 1f
        private var pulsePhase: Float = 0f
        private var routeAnimator: ValueAnimator? = null
        private var pulseAnimator: ValueAnimator? = null

        override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
            super.onSizeChanged(w, h, oldw, oldh)
            val padX = UiStyleHelper.dpF(context, 12f)
            val padTop = UiStyleHelper.dpF(context, 12f)
            val padBot = UiStyleHelper.dpF(context, 16f)
            val availW = (w - padX * 2f).coerceAtLeast(10f)
            val availH = (h - padTop - padBot).coerceAtLeast(10f)
            val aspect = 0.487f
            if (availW / availH > aspect) {
                mapH = availH
                mapW = availH * aspect
            } else {
                mapW = availW
                mapH = availW / aspect
            }
            mapLeft = (w - mapW) / 2f
            mapTop = padTop + (availH - mapH) / 2f
            bgRect.set(1f, 1f, w - 1f, h - 1f)

            buildPolygonPath(FINLAND_BORDER, finlandPath)
            buildPolygonPath(ALAND_BORDER, alandPath)

            val sx = toX(HELSINKI.nx)
            val sy = toY(HELSINKI.ny)
            val ex = toX(targetCity.nx)
            val ey = toY(targetCity.ny)
            val midX = (sx + ex) / 2f
            val midY = (sy + ey) / 2f
            val curveDir = if (targetCity.nx >= HELSINKI.nx) -1f else 1f
            val dx = ex - sx
            val dy = ey - sy
            val dist = kotlin.math.hypot(dx.toDouble(), dy.toDouble()).toFloat()
            val bend = (dist * 0.22f).coerceIn(UiStyleHelper.dpF(context, 6f), UiStyleHelper.dpF(context, 22f))

            fullRoutePath.reset()
            fullRoutePath.moveTo(sx, sy)
            fullRoutePath.quadTo(midX + curveDir * bend, midY, ex, ey)
            pathMeasure.setPath(fullRoutePath, false)
        }

        private fun buildPolygonPath(coords: FloatArray, out: Path) {
            out.reset()
            var i = 0
            while (i + 1 < coords.size) {
                val x = toX(coords[i])
                val y = toY(coords[i + 1])
                if (i == 0) out.moveTo(x, y) else out.lineTo(x, y)
                i += 2
            }
            out.close()
        }

        private fun toX(nx: Float): Float = mapLeft + nx * mapW
        private fun toY(ny: Float): Float = mapTop + ny * mapH

        fun replayRouteAnimation() {
            if (!animateEnabled) return
            routeAnimator?.cancel()
            routeProgress = 0f
            routeAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
                duration = 750L
                interpolator = DecelerateInterpolator()
                addUpdateListener {
                    routeProgress = it.animatedValue as Float
                    invalidate()
                }
                start()
            }
        }

        override fun onAttachedToWindow() {
            super.onAttachedToWindow()
            if (animateEnabled) {
                if (routeAnimator == null) {
                    routeProgress = 0f
                    routeAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
                        startDelay = 160L
                        duration = 950L
                        interpolator = DecelerateInterpolator()
                        addUpdateListener {
                            routeProgress = it.animatedValue as Float
                            invalidate()
                        }
                        start()
                    }
                }
                if (pulseAnimator == null) {
                    pulseAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
                        duration = 2200L
                        repeatCount = ValueAnimator.INFINITE
                        repeatMode = ValueAnimator.RESTART
                        interpolator = LinearInterpolator()
                        addUpdateListener {
                            pulsePhase = it.animatedValue as Float
                            invalidate()
                        }
                        start()
                    }
                }
            } else {
                routeProgress = 1f
            }
        }

        override fun onDetachedFromWindow() {
            routeAnimator?.cancel()
            routeAnimator = null
            pulseAnimator?.cancel()
            pulseAnimator = null
            super.onDetachedFromWindow()
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val corner = UiStyleHelper.dpF(context, 10f)
            canvas.drawRoundRect(bgRect, corner, corner, cardFillPaint)
            canvas.drawRoundRect(bgRect, corner, corner, cardStrokePaint)

            if (mapW <= 0f || mapH <= 0f) return

            // Suomen kartta + Ahvenanmaa
            canvas.drawPath(finlandPath, mapFillPaint)
            canvas.drawPath(finlandPath, mapStrokePaint)
            canvas.drawPath(alandPath, mapFillPaint)
            canvas.drawPath(alandPath, mapStrokePaint)

            val sx = toX(HELSINKI.nx)
            val sy = toY(HELSINKI.ny)
            val ex = toX(targetCity.nx)
            val ey = toY(targetCity.ny)

            // Taustakatkoviiva + animoitu reitti
            canvas.drawPath(fullRoutePath, routeGhostPaint)
            val totalLen = pathMeasure.length
            if (totalLen > 0f && routeProgress > 0f) {
                partialRoutePath.reset()
                pathMeasure.getSegment(0f, totalLen * routeProgress, partialRoutePath, true)
                canvas.drawPath(partialRoutePath, routePaint)
            }

            val dotR = UiStyleHelper.dpF(context, 3.2f)
            // Kohdekaupungin sykkivä kehä
            if (routeProgress >= 0.85f) {
                val haloR = dotR + UiStyleHelper.dpF(context, 7f) * pulsePhase
                val haloAlpha = ((1f - pulsePhase) * 120f).toInt().coerceIn(0, 120)
                dotPaint.color = ColorUtils.setAlphaComponent(accentColor, haloAlpha)
                canvas.drawCircle(ex, ey, haloR, dotPaint)
            }

            // Lähtö- ja kohdepisteet
            dotPaint.color = startDotColor
            canvas.drawCircle(sx, sy, dotR, dotPaint)
            dotPaint.color = accentColor
            canvas.drawCircle(ex, ey, dotR * 1.15f, dotPaint)
            dotPaint.color = bgColor
            canvas.drawCircle(ex, ey, dotR * 0.45f, dotPaint)

            // Kaupunkien nimet ilman leikkautumista
            val padLabel = UiStyleHelper.dpF(context, 5f)
            val tooCloseVertically = abs(targetCity.ny - HELSINKI.ny) < 0.08f

            // Kohdekaupungin nimi
            val targetName = targetCity.name
            val targetW = labelPaint.measureText(targetName)
            val targetX = (ex - targetW / 2f).coerceIn(padLabel, width - padLabel - targetW)
            val targetY = if (targetCity.ny < 0.14f) {
                ey + UiStyleHelper.dpF(context, 13f)
            } else {
                ey - UiStyleHelper.dpF(context, 6f)
            }
            canvas.drawText(targetName, targetX, targetY, labelPaint)

            // Helsinki-nimi alhaalla
            val helName = HELSINKI.name
            val helW = startLabelPaint.measureText(helName)
            val helX = if (tooCloseVertically && targetCity.nx >= HELSINKI.nx) {
                (sx - helW - UiStyleHelper.dpF(context, 3f)).coerceAtLeast(padLabel)
            } else {
                (sx - helW / 2f).coerceIn(padLabel, width - padLabel - helW)
            }
            val helY = (sy + UiStyleHelper.dpF(context, 11f)).coerceAtMost(height - UiStyleHelper.dpF(context, 4f))
            canvas.drawText(helName, helX, helY, startLabelPaint)
        }
    }
}
