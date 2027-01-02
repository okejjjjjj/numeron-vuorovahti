package fi.numeron.vuorovahti

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.DashPathEffect
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PathMeasure
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.animation.DecelerateInterpolator
import android.view.animation.LinearInterpolator
import android.widget.Button
import android.widget.FrameLayout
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
import kotlin.math.roundToInt
import kotlin.math.sin

import kotlin.math.asin
import kotlin.math.sqrt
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
        TRIPLE_SHIFT_ACE,
        WEEKEND_GUARDIAN,
        STREAK_RUNNER,
        LONG_SHIFT_TITAN,
        ROAD_WARRIOR,
        RECHARGE_MASTER,
        STEADY_ANCHOR
    }

    enum class ProfileReadiness {
        READY,
        EARLY_YEAR,
        INSUFFICIENT_DATA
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

    data class CategoryStreakStat(
        val days: Int,
        val startDate: LocalDate,
        val endDate: LocalDate
    )

    data class PeriodSummaryStat(
        val periodStart: LocalDate,
        val periodEnd: LocalDate,
        val totalMinutes: Int,
        val shiftCount: Int
    )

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
        val shortestRestPrevDate: LocalDate? = null,
        val longestMorningStreak: CategoryStreakStat? = null,
        val longestEveningStreak: CategoryStreakStat? = null,
        val longestNightStreak: CategoryStreakStat? = null,
        val strongestPeriod: PeriodSummaryStat? = null,
        val lightestPeriod: PeriodSummaryStat? = null,
        val maxShiftsPeriod: PeriodSummaryStat? = null,
        val profileState: ProfileReadiness = ProfileReadiness.READY,
        val totalShiftsCount: Int = 0,
        val completedShiftsCount: Int = 0,
        val otherUnitShiftsCount: Int = 0,
        val longShiftsCount: Int = 0,
        val totalCommuteKm: Double = 0.0,
        val holidaysTotalCount: Int = 0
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

    internal fun computeCategoryStreaksPure(
        year: Int,
        allDays: Map<LocalDate, CalendarDisplayDay>,
        streakLimitDate: LocalDate
    ): Triple<CategoryStreakStat?, CategoryStreakStat?, CategoryStreakStat?> {
        val mDates = ArrayList<LocalDate>()
        val eDates = ArrayList<LocalDate>()
        val nDates = ArrayList<LocalDate>()
        for (date in allDays.keys.sorted()) {
            if (date.year != year || date.isAfter(streakLimitDate)) continue
            val day = allDays[date] ?: continue
            if (day.shifts.isEmpty()) continue
            var hasM = false
            var hasE = false
            var hasN = false
            for (bundled in ShiftDomainUtils.bundleConsecutiveDisplayShifts(day.shifts)) {
                when (ShiftDomainUtils.classifyShift(bundled.primary)) {
                    ShiftDomainUtils.ShiftCategory.MORNING -> hasM = true
                    ShiftDomainUtils.ShiftCategory.EVENING -> hasE = true
                    ShiftDomainUtils.ShiftCategory.NIGHT -> hasN = true
                }
            }
            if (hasM) mDates.add(date)
            if (hasE) eDates.add(date)
            if (hasN) nDates.add(date)
        }
        fun bestStreak(dates: List<LocalDate>): CategoryStreakStat? {
            if (dates.size < 2) return null
            var bestLen = 1
            var bestStart = dates[0]
            var bestEnd = dates[0]
            var curLen = 1
            var curStart = dates[0]
            var prev = dates[0]
            for (i in 1 until dates.size) {
                val d = dates[i]
                if (prev.plusDays(1) == d) {
                    curLen++
                } else {
                    curLen = 1
                    curStart = d
                }
                if (curLen > bestLen) {
                    bestLen = curLen
                    bestStart = curStart
                    bestEnd = d
                }
                prev = d
            }
            return if (bestLen >= 2) CategoryStreakStat(bestLen, bestStart, bestEnd) else null
        }
        return Triple(bestStreak(mDates), bestStreak(eDates), bestStreak(nDates))
    }

    internal fun computePeriodStatsPure(
        year: Int,
        allDays: Map<LocalDate, CalendarDisplayDay>,
        anchorMonday: LocalDate,
        streakLimitDate: LocalDate
    ): Triple<PeriodSummaryStat?, PeriodSummaryStat?, PeriodSummaryStat?> {
        if (allDays.isEmpty()) return Triple(null, null, null)
        val coveredYearMonths = allDays.keys.mapTo(HashSet()) { YearMonth.from(it) }
        val completedStats = ArrayList<PeriodSummaryStat>()
        val fallbackStats = ArrayList<PeriodSummaryStat>()

        var pStart = ShiftDomainUtils.resolvePeriodRange(LocalDate.of(year, 1, 1), anchorMonday).start
        val yearEnd = LocalDate.of(year, 12, 31)
        while (!pStart.isAfter(yearEnd)) {
            val pEnd = pStart.plusDays(20)
            if (pEnd.year == year) {
                var mins = 0
                var shifts = 0
                var d = pStart
                while (!d.isAfter(pEnd)) {
                    if (!d.isAfter(streakLimitDate)) {
                        val day = allDays[d]
                        if (day != null && day.shifts.isNotEmpty()) {
                            val bundled = ShiftDomainUtils.bundleConsecutiveDisplayShifts(day.shifts)
                            shifts += bundled.size
                            for (b in bundled) {
                                for (part in b.parts) {
                                    mins += ShiftDomainUtils.shiftDurationMinutes(d, part).coerceAtLeast(0)
                                }
                            }
                        }
                    }
                    d = d.plusDays(1)
                }
                if (shifts > 0 && mins > 0) {
                    val stat = PeriodSummaryStat(pStart, pEnd, mins, shifts)
                    val monthsCovered = YearMonth.from(pStart) in coveredYearMonths && YearMonth.from(pEnd) in coveredYearMonths
                    if (!pEnd.isAfter(streakLimitDate) && monthsCovered) {
                        completedStats.add(stat)
                    } else {
                        fallbackStats.add(stat)
                    }
                }
            }
            pStart = pStart.plusDays(21)
        }
        val poolForMax = if (completedStats.isNotEmpty()) completedStats else fallbackStats
        val strongest = poolForMax.maxWithOrNull(
            compareBy<PeriodSummaryStat> { it.totalMinutes }.thenBy { it.shiftCount }
        )
        val lightest = if (completedStats.size >= 2) {
            completedStats.minWithOrNull(
                compareBy<PeriodSummaryStat> { it.totalMinutes }.thenBy { it.shiftCount }
            )?.takeIf { strongest == null || it.periodStart != strongest.periodStart }
        } else {
            null
        }
        val maxShifts = poolForMax.maxWithOrNull(
            compareBy<PeriodSummaryStat> { it.shiftCount }.thenBy { it.totalMinutes }
        )
        return Triple(strongest, lightest, maxShifts)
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

    enum class CommuteMapScope {
        FINLAND,
        EUROPE,
        WORLD
    }

    internal data class CommuteCity(
        val name: String,
        val nx: Float,
        val ny: Float,
        val roundTripKm: Int,
        val lat: Double = 60.1699,
        val lon: Double = 24.9384,
        val nameEn: String = name
    ) {
        fun displayName(en: Boolean): String = if (en) nameEn else name
    }

    internal data class CommuteRouteSelection(
        val scope: CommuteMapScope,
        val origin: CommuteCity,
        val target: CommuteCity,
        val roundTripKm: Int,
        val multiplier: Double?,
        val originNx: Float,
        val originNy: Float,
        val targetNx: Float,
        val targetNy: Float
    )

    internal val HELSINKI = CommuteCity("Helsinki", 0.439f, 0.966f, 0, 60.1699, 24.9384)

    internal val FINLAND_CITIES = listOf(
        CommuteCity("Porvoo", 0.500f, 0.944f, 100, 60.3932, 25.6651),
        CommuteCity("Hämeenlinna", 0.398f, 0.885f, 200, 60.9960, 24.4643),
        CommuteCity("Lahti", 0.500f, 0.887f, 210, 60.9827, 25.6612),
        CommuteCity("Kouvola", 0.588f, 0.898f, 270, 60.8681, 26.7042),
        CommuteCity("Turku", 0.213f, 0.939f, 330, 60.4518, 22.2666),
        CommuteCity("Tampere", 0.342f, 0.836f, 360, 61.4978, 23.7610),
        CommuteCity("Lappeenranta", 0.713f, 0.879f, 450, 61.0587, 28.1887),
        CommuteCity("Mikkeli", 0.636f, 0.818f, 460, 61.6886, 27.2723),
        CommuteCity("Pori", 0.174f, 0.838f, 480, 61.4851, 21.7974),
        CommuteCity("Jyväskylä", 0.507f, 0.764f, 540, 62.2426, 25.7473),
        CommuteCity("Seinäjoki", 0.262f, 0.711f, 720, 62.7903, 22.8403),
        CommuteCity("Kuopio", 0.670f, 0.701f, 770, 62.8924, 27.6770),
        CommuteCity("Vaasa", 0.158f, 0.681f, 840, 63.0951, 21.6165),
        CommuteCity("Joensuu", 0.846f, 0.729f, 880, 62.6010, 29.7636),
        CommuteCity("Kokkola", 0.286f, 0.609f, 970, 63.8385, 23.1307),
        CommuteCity("Kajaani", 0.675f, 0.571f, 1120, 64.2222, 27.7278),
        CommuteCity("Oulu", 0.484f, 0.495f, 1215, 65.0121, 25.4651),
        CommuteCity("Rovaniemi", 0.505f, 0.350f, 1660, 66.5039, 25.7294),
        CommuteCity("Sodankylä", 0.578f, 0.260f, 1920, 67.4160, 26.5890),
        CommuteCity("Ivalo", 0.658f, 0.139f, 2240, 68.6592, 27.5389),
        CommuteCity("Utsjoki", 0.615f, 0.018f, 2560, 69.9086, 27.0275)
    )

    internal val ALL_FINLAND_HUBS: List<CommuteCity> = listOf(HELSINKI) + FINLAND_CITIES

    internal val EUROPE_CITIES = listOf(
        CommuteCity("Tukholma", 0.722f, 0.328f, 790, 59.3293, 18.0686, "Stockholm"),
        CommuteCity("Oslo", 0.597f, 0.312f, 1570, 59.9139, 10.7522, "Oslo"),
        CommuteCity("Kööpenhamina", 0.628f, 0.429f, 1770, 55.6761, 12.5683, "Copenhagen"),
        CommuteCity("Berliini", 0.642f, 0.516f, 2210, 52.5200, 13.4050, "Berlin"),
        CommuteCity("Praha", 0.660f, 0.584f, 2610, 50.0755, 14.4378, "Prague"),
        CommuteCity("Wien", 0.693f, 0.635f, 2880, 48.2082, 16.3738, "Vienna"),
        CommuteCity("Amsterdam", 0.498f, 0.520f, 3000, 52.3676, 4.9041, "Amsterdam"),
        CommuteCity("Lontoo", 0.413f, 0.544f, 3640, 51.5074, -0.1278, "London"),
        CommuteCity("Pariisi", 0.455f, 0.617f, 3820, 48.8566, 2.3522, "Paris"),
        CommuteCity("Rooma", 0.627f, 0.809f, 4400, 41.9028, 12.4964, "Rome"),
        CommuteCity("Reykjavík", 0.043f, 0.195f, 4830, 64.1466, -21.9426, "Reykjavik"),
        CommuteCity("Ateena", 0.817f, 0.918f, 4940, 37.9838, 23.7275, "Athens"),
        CommuteCity("Barcelona", 0.452f, 0.824f, 5210, 41.3874, 2.1686, "Barcelona"),
        CommuteCity("Madrid", 0.352f, 0.850f, 5900, 40.4168, -3.7038, "Madrid"),
        CommuteCity("Lissabon", 0.260f, 0.897f, 6720, 38.7223, -9.1393, "Lisbon")
    )

    internal val WORLD_CITIES = listOf(
        CommuteCity("Marrakech", 0.456f, 0.336f, 7900, 31.6295, -7.9811, "Marrakech"),
        CommuteCity("Dubai", 0.640f, 0.387f, 9050, 25.2048, 55.2708, "Dubai"),
        CommuteCity("New Delhi", 0.704f, 0.360f, 10450, 28.6139, 77.2090, "New Delhi"),
        CommuteCity("New York", 0.265f, 0.264f, 13250, 40.7128, -74.0060, "New York"),
        CommuteCity("Tokio", 0.886f, 0.304f, 15650, 35.6762, 139.6503, "Tokyo"),
        CommuteCity("Los Angeles", 0.136f, 0.317f, 18000, 34.0522, -118.2437, "Los Angeles"),
        CommuteCity("Kapkaupunki", 0.533f, 0.857f, 20950, -33.9249, 18.4241, "Cape Town"),
        CommuteCity("Rio de Janeiro", 0.354f, 0.769f, 22150, -22.9068, -43.1729, "Rio de Janeiro"),
        CommuteCity("Buenos Aires", 0.310f, 0.862f, 25900, -34.6037, -58.3816, "Buenos Aires"),
        CommuteCity("Sydney", 0.919f, 0.856f, 30400, -33.8688, 151.2093, "Sydney"),
        CommuteCity("Auckland", 0.988f, 0.880f, 33300, -36.8509, 174.7645, "Auckland")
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

    // Euroopan yksinkertaistetut vektoripolygonit (lon -24.5..34.5, lat 35.0..71.2, aspect ≈ 0.958)
    internal val EUROPE_POLYGONS: List<FloatArray> = listOf(
        floatArrayOf(
            0.320f, 0.972f, 0.264f, 0.945f, 0.268f, 0.829f, 0.259f, 0.768f, 0.385f, 0.768f,
            0.373f, 0.660f, 0.336f, 0.630f, 0.383f, 0.594f, 0.449f, 0.558f, 0.503f, 0.492f,
            0.563f, 0.478f, 0.595f, 0.373f, 0.588f, 0.434f, 0.598f, 0.475f, 0.731f, 0.461f,
            0.773f, 0.420f, 0.834f, 0.326f, 0.890f, 0.304f, 0.837f, 0.304f, 0.778f, 0.296f,
            0.781f, 0.224f, 0.846f, 0.171f, 0.824f, 0.149f, 0.759f, 0.204f, 0.707f, 0.290f,
            0.722f, 0.329f, 0.680f, 0.417f, 0.636f, 0.436f, 0.617f, 0.373f, 0.597f, 0.312f,
            0.542f, 0.365f, 0.503f, 0.298f, 0.519f, 0.240f, 0.598f, 0.185f, 0.686f, 0.077f,
            0.754f, 0.033f, 0.853f, 0.003f, 0.942f, 0.028f, 0.992f, 0.130f, 0.992f, 0.309f,
            0.992f, 0.530f, 0.937f, 0.691f, 0.900f, 0.751f, 0.907f, 0.829f, 0.859f, 0.845f,
            0.817f, 0.917f, 0.797f, 0.950f, 0.754f, 0.873f, 0.729f, 0.793f, 0.649f, 0.710f,
            0.624f, 0.738f, 0.707f, 0.834f, 0.680f, 0.917f, 0.656f, 0.840f, 0.566f, 0.740f,
            0.507f, 0.771f, 0.468f, 0.796f, 0.453f, 0.823f, 0.403f, 0.917f, 0.341f, 0.953f
        ),
        floatArrayOf(
            0.322f, 0.583f, 0.331f, 0.544f, 0.363f, 0.492f, 0.331f, 0.425f, 0.331f, 0.348f,
            0.364f, 0.348f, 0.381f, 0.387f, 0.392f, 0.448f, 0.444f, 0.506f, 0.439f, 0.555f,
            0.381f, 0.569f
        ),
        floatArrayOf(
            0.249f, 0.544f, 0.244f, 0.489f, 0.288f, 0.442f, 0.319f, 0.459f, 0.308f, 0.525f
        ),
        floatArrayOf(
            0.031f, 0.199f, 0.005f, 0.155f, 0.153f, 0.135f, 0.185f, 0.174f, 0.102f, 0.213f
        )
    )

    // Maailmankartan yksinkertaistetut mantereet (lon -165..179, lat -52..74, aspect ≈ 1.95)
    internal val WORLD_POLYGONS: List<FloatArray> = listOf(
        // Pohjois-Amerikka
        floatArrayOf(
            0.009f, 0.063f, 0.058f, 0.032f, 0.131f, 0.048f, 0.206f, 0.111f, 0.253f, 0.095f,
            0.317f, 0.167f, 0.299f, 0.230f, 0.276f, 0.262f, 0.262f, 0.310f, 0.247f, 0.389f,
            0.221f, 0.349f, 0.198f, 0.429f, 0.235f, 0.508f, 0.209f, 0.468f, 0.172f, 0.405f,
            0.140f, 0.333f, 0.119f, 0.270f, 0.116f, 0.198f, 0.081f, 0.127f, 0.041f, 0.111f
        ),
        // Etelä-Amerikka
        floatArrayOf(
            0.262f, 0.508f, 0.299f, 0.508f, 0.334f, 0.587f, 0.378f, 0.635f, 0.358f, 0.770f,
            0.314f, 0.865f, 0.279f, 1.000f, 0.262f, 0.952f, 0.273f, 0.746f, 0.244f, 0.627f,
            0.256f, 0.548f
        ),
        // Euraasia
        floatArrayOf(
            0.453f, 0.302f, 0.453f, 0.246f, 0.468f, 0.206f, 0.503f, 0.159f, 0.497f, 0.127f,
            0.538f, 0.032f, 0.567f, 0.024f, 0.610f, 0.048f, 0.698f, 0.016f, 0.799f, 0.008f,
            0.901f, 0.048f, 0.980f, 0.071f, 0.945f, 0.151f, 0.872f, 0.246f, 0.855f, 0.310f,
            0.811f, 0.413f, 0.785f, 0.508f, 0.779f, 0.571f, 0.759f, 0.460f, 0.735f, 0.413f,
            0.703f, 0.524f, 0.677f, 0.413f, 0.642f, 0.389f, 0.608f, 0.484f, 0.578f, 0.365f,
            0.584f, 0.302f, 0.561f, 0.262f, 0.544f, 0.294f, 0.520f, 0.230f, 0.526f, 0.270f,
            0.503f, 0.238f, 0.485f, 0.262f
        ),
        // Afrikka
        floatArrayOf(
            0.462f, 0.310f, 0.509f, 0.294f, 0.523f, 0.333f, 0.573f, 0.341f, 0.608f, 0.492f,
            0.628f, 0.500f, 0.596f, 0.627f, 0.576f, 0.786f, 0.538f, 0.857f, 0.515f, 0.730f,
            0.506f, 0.556f, 0.456f, 0.548f, 0.430f, 0.468f, 0.442f, 0.365f
        ),
        // Australia
        floatArrayOf(
            0.860f, 0.683f, 0.892f, 0.683f, 0.924f, 0.786f, 0.907f, 0.889f, 0.875f, 0.865f,
            0.814f, 0.857f, 0.811f, 0.762f
        ),
        // Grönlanti
        floatArrayOf(0.352f, 0.111f, 0.326f, 0.048f, 0.320f, 0.000f, 0.416f, 0.000f, 0.378f, 0.063f),
        // Iso-Britannia
        floatArrayOf(0.465f, 0.190f, 0.465f, 0.127f, 0.474f, 0.127f, 0.483f, 0.183f),
        // Japani
        floatArrayOf(0.860f, 0.333f, 0.887f, 0.310f, 0.901f, 0.246f, 0.887f, 0.262f, 0.872f, 0.310f),
        // Uusi-Seelanti
        floatArrayOf(0.983f, 0.865f, 0.997f, 0.889f, 0.968f, 0.952f, 0.977f, 0.921f)
    )

    internal fun mapPolygonsForScope(scope: CommuteMapScope): List<FloatArray> = when (scope) {
        CommuteMapScope.FINLAND -> listOf(FINLAND_BORDER, ALAND_BORDER)
        CommuteMapScope.EUROPE -> EUROPE_POLYGONS
        CommuteMapScope.WORLD -> WORLD_POLYGONS
    }

    internal fun mapAspectForScope(scope: CommuteMapScope): Float = when (scope) {
        CommuteMapScope.FINLAND -> 0.487f
        CommuteMapScope.EUROPE -> 0.958f
        CommuteMapScope.WORLD -> 1.95f
    }

    internal fun projectCityForScope(city: CommuteCity, scope: CommuteMapScope): Pair<Float, Float> = when (scope) {
        CommuteMapScope.FINLAND -> city.nx to city.ny
        CommuteMapScope.EUROPE -> Pair(
            ((city.lon - (-24.5)) / (34.5 - (-24.5))).toFloat().coerceIn(0.01f, 0.99f),
            ((71.2 - city.lat) / (71.2 - 35.0)).toFloat().coerceIn(0.01f, 0.99f)
        )
        CommuteMapScope.WORLD -> Pair(
            ((city.lon - (-165.0)) / (179.0 - (-165.0))).toFloat().coerceIn(0.01f, 0.99f),
            ((74.0 - city.lat) / (74.0 - (-52.0))).toFloat().coerceIn(0.01f, 0.99f)
        )
    }

    internal fun haversineKm(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
        val r = 6371.0
        val p1 = lat1 * PI / 180.0
        val p2 = lat2 * PI / 180.0
        val dp = (lat2 - lat1) * PI / 180.0
        val dl = (lon2 - lon1) * PI / 180.0
        val s1 = sin(dp * 0.5)
        val s2 = sin(dl * 0.5)
        val a = (s1 * s1 + cos(p1) * cos(p2) * s2 * s2).coerceIn(0.0, 1.0)
        return 2.0 * r * asin(sqrt(a))
    }

    private fun domesticRoundTripKm(origin: CommuteCity, target: CommuteCity): Int {
        if (origin.name == HELSINKI.name && target.roundTripKm > 0) return target.roundTripKm
        val raw = haversineKm(origin.lat, origin.lon, target.lat, target.lon) * 1.18 * 2.0
        return ((raw / 10.0).roundToInt() * 10).coerceAtLeast(20)
    }

    private fun internationalRoundTripKm(origin: CommuteCity, target: CommuteCity, step: Int): Int {
        val raw = haversineKm(origin.lat, origin.lon, target.lat, target.lon) * 2.0
        return ((raw / step.toDouble()).roundToInt() * step).coerceAtLeast(step)
    }

    private val ORG_SLUG_TO_CITY: List<Pair<String, String>> = listOf(
        "siunsote" to "Joensuu", "pohjoiskarjala" to "Joensuu", "joensuu" to "Joensuu",
        "pirha" to "Tampere", "pirkanmaa" to "Tampere", "tampere" to "Tampere", "tays" to "Tampere",
        "varha" to "Turku", "varsinaissuomi" to "Turku", "turku" to "Turku", "tyks" to "Turku",
        "pohde" to "Oulu", "pohjoispohjanmaa" to "Oulu", "oulu" to "Oulu", "oys" to "Oulu",
        "pshyvinvointialue" to "Kuopio", "pohjoissavo" to "Kuopio", "kuopio" to "Kuopio", "kys" to "Kuopio",
        "hyvaks" to "Jyväskylä", "keskisuomi" to "Jyväskylä", "jyvaskyla" to "Jyväskylä",
        "lapha" to "Rovaniemi", "lappi" to "Rovaniemi", "rovaniemi" to "Rovaniemi",
        "sata" to "Pori", "satakunta" to "Pori", "pori" to "Pori",
        "hyvaep" to "Seinäjoki", "etelapohjanmaa" to "Seinäjoki", "seinajoki" to "Seinäjoki",
        "ovph" to "Vaasa", "pohjanmaa" to "Vaasa", "vaasa" to "Vaasa", "vshp" to "Vaasa",
        "ekhva" to "Lappeenranta", "eksote" to "Lappeenranta", "etelakarjala" to "Lappeenranta", "lappeenranta" to "Lappeenranta",
        "eloisa" to "Mikkeli", "etelasavo" to "Mikkeli", "essote" to "Mikkeli", "mikkeli" to "Mikkeli",
        "kainuu" to "Kajaani", "kajaani" to "Kajaani",
        "kymenhva" to "Kouvola", "kymsote" to "Kouvola", "kymenlaakso" to "Kouvola", "kouvola" to "Kouvola", "kotka" to "Kouvola",
        "paijatha" to "Lahti", "phhyky" to "Lahti", "paijathame" to "Lahti", "lahti" to "Lahti",
        "omahame" to "Hämeenlinna", "kantahame" to "Hämeenlinna", "hameenlinna" to "Hämeenlinna",
        "soite" to "Kokkola", "keskipohjanmaa" to "Kokkola", "kokkola" to "Kokkola",
        "itauusimaa" to "Porvoo", "porvoo" to "Porvoo",
        "hus" to "Helsinki", "vakehyva" to "Helsinki", "luvn" to "Helsinki", "keusote" to "Helsinki",
        "helsinki" to "Helsinki", "espoo" to "Helsinki", "vantaa" to "Helsinki"
    )

    private val MUNICIPALITY_TO_HUB: Map<String, String> = mapOf(
        // Pohjois-Karjala -> Joensuu
        "outokumpu" to "Joensuu", "kontiolahti" to "Joensuu", "liperi" to "Joensuu",
        "kitee" to "Joensuu", "lieksa" to "Joensuu", "nurmes" to "Joensuu",
        "ilomantsi" to "Joensuu", "juuka" to "Joensuu", "polvijärvi" to "Joensuu",
        "rääkkylä" to "Joensuu", "tohmajärvi" to "Joensuu", "heinävesi" to "Joensuu",
        // Pirkanmaa -> Tampere
        "nokia" to "Tampere", "ylöjärvi" to "Tampere", "kangasala" to "Tampere",
        "lempäälä" to "Tampere", "pirkkala" to "Tampere", "valkeakoski" to "Tampere",
        "sastamala" to "Tampere", "akaa" to "Tampere", "orivesi" to "Tampere",
        "mänttä-vilppula" to "Tampere", "hämeenkyrö" to "Tampere", "ikaalinen" to "Tampere",
        // Varsinais-Suomi -> Turku
        "kaarina" to "Turku", "raisio" to "Turku", "naantali" to "Turku", "lieto" to "Turku",
        "salo" to "Turku", "loimaa" to "Turku", "parainen" to "Turku", "uusikaupunki" to "Turku",
        // Pohjois-Pohjanmaa -> Oulu
        "kempele" to "Oulu", "raahe" to "Oulu", "kuusamo" to "Oulu", "ylivieska" to "Oulu",
        "kalajoki" to "Oulu", "liminka" to "Oulu", "muhos" to "Oulu", "ii" to "Oulu",
        "oulainen" to "Oulu", "nivala" to "Oulu", "pudasjärvi" to "Oulu",
        // Pohjois-Savo -> Kuopio
        "iisalmi" to "Kuopio", "varkaus" to "Kuopio", "siilinjärvi" to "Kuopio",
        "suonenjoki" to "Kuopio", "leppävirta" to "Kuopio", "lapinlahti" to "Kuopio", "kiuruvesi" to "Kuopio",
        // Keski-Suomi -> Jyväskylä
        "laukaa" to "Jyväskylä", "muurame" to "Jyväskylä", "äänekoski" to "Jyväskylä",
        "jämsä" to "Jyväskylä", "keuruu" to "Jyväskylä", "saarijärvi" to "Jyväskylä", "viitasaari" to "Jyväskylä",
        // Lappi -> Rovaniemi / Sodankylä / Ivalo
        "kemi" to "Rovaniemi", "tornio" to "Rovaniemi", "keminmaa" to "Rovaniemi",
        "kemijärvi" to "Rovaniemi", "kittilä" to "Sodankylä", "kolari" to "Sodankylä",
        "inari" to "Ivalo", "muonio" to "Sodankylä", "enontekiö" to "Ivalo",
        // Satakunta -> Pori
        "rauma" to "Pori", "ulvila" to "Pori", "kankaanpää" to "Pori", "huittinen" to "Pori",
        "harjavalta" to "Pori", "kokemäki" to "Pori", "eura" to "Pori",
        // Etelä-Pohjanmaa & Pohjanmaa & Keski-Pohjanmaa
        "kurikka" to "Seinäjoki", "lapua" to "Seinäjoki", "kauhava" to "Seinäjoki",
        "ilmajoki" to "Seinäjoki", "alavus" to "Seinäjoki", "kauhajoki" to "Seinäjoki",
        "mustasaari" to "Vaasa", "pietarsaari" to "Kokkola", "närpiö" to "Vaasa",
        "kannus" to "Kokkola", "kaustinen" to "Kokkola",
        // Etelä-Karjala, Etelä-Savo, Kainuu, Kymenlaakso, Päijät-Häme, Kanta-Häme, Uusimaa
        "imatra" to "Lappeenranta", "savonlinna" to "Mikkeli", "pieksämäki" to "Mikkeli",
        "sotkamo" to "Kajaani", "kuhmo" to "Kajaani", "suomussalmi" to "Kajaani",
        "kotka" to "Kouvola", "hamina" to "Kouvola",
        "heinola" to "Lahti", "hollola" to "Lahti", "orimattila" to "Lahti",
        "riihimäki" to "Hämeenlinna", "forssa" to "Hämeenlinna", "janakkala" to "Hämeenlinna",
        "loviisa" to "Porvoo", "sipoo" to "Porvoo",
        "espoo" to "Helsinki", "vantaa" to "Helsinki", "kauniainen" to "Helsinki",
        "hyvinkää" to "Helsinki", "järvenpää" to "Helsinki", "kerava" to "Helsinki",
        "tuusula" to "Helsinki", "nurmijärvi" to "Helsinki", "kirkkonummi" to "Helsinki",
        "lohja" to "Helsinki", "vihti" to "Helsinki", "mäntsälä" to "Helsinki", "raasepori" to "Helsinki"
    )

    private val FINLAND_HUB_BY_LOWER: Map<String, CommuteCity> by lazy {
        ALL_FINLAND_HUBS.associateBy { it.name.lowercase() }
    }

    internal fun resolveCommuteOriginCityPure(
        orgRawOrUrl: String,
        unitNames: List<String> = emptyList(),
        isDemo: Boolean = false
    ): CommuteCity {
        if (isDemo) return HELSINKI
        val cleanSlug = orgRawOrUrl.lowercase()
            .removePrefix("https://")
            .removePrefix("http://")
            .substringBefore("/")
            .substringBefore(".numeronwfm")
            .replace(Regex("[^a-z0-9]"), "")
        if (cleanSlug.isNotEmpty()) {
            for ((token, cityName) in ORG_SLUG_TO_CITY) {
                if (cleanSlug == token || (token.length >= 5 && cleanSlug.contains(token))) {
                    FINLAND_HUB_BY_LOWER[cityName.lowercase()]?.let { return it }
                }
            }
        }
        for (unit in unitNames) {
            val munis = FinnishMunicipalities.extractMunicipalities(unit)
            for (m in munis) {
                FINLAND_HUB_BY_LOWER[m]?.let { return it }
                MUNICIPALITY_TO_HUB[m]?.let { hub ->
                    FINLAND_HUB_BY_LOWER[hub.lowercase()]?.let { return it }
                }
            }
        }
        return HELSINKI
    }

    internal fun resolveCommuteOriginCity(
        context: Context,
        unitNames: List<String> = emptyList()
    ): CommuteCity {
        if (DemoModeHelper.isDemoEnabled(context)) return HELSINKI
        val prefs = context.numeronPrefs()
        val orgStr = prefs.getString(PrefKeys.SERVER_URL, "").orEmpty()
            .ifBlank { prefs.getString(PrefKeys.ORG_RAW_INPUT, "").orEmpty() }
        val homeUnit = DemoModeHelper.resolveHomeUnitName(context).trim()
        val allUnits = if (homeUnit.isNotEmpty()) listOf(homeUnit) + unitNames else unitNames
        return resolveCommuteOriginCityPure(orgStr, allUnits, isDemo = false)
    }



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
        unitsCount: Int,
        otherUnitShiftsCount: Int = 0,
        totalCommuteKm: Double = 0.0,
        prevProfileKind: ProfileKind? = null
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
        val today = LocalDate.now()
        var completedShiftsCount = 0
        var longShiftsCount = 0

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
                if (!date.isAfter(today)) completedShiftsCount++
                var bundledMins = 0
                for (part in bundled.parts) {
                    val mins = ShiftDomainUtils.shiftDurationMinutes(date, part)
                    bundledMins += mins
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

                val shiftCat = ShiftDomainUtils.classifyShift(sh)
                val isLongShift = if (shiftCat == ShiftDomainUtils.ShiftCategory.NIGHT) {
                    bundledMins >= 11 * 60
                } else {
                    bundledMins >= 10 * 60
                }
                if (isLongShift) longShiftsCount++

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

        // Vuoden profiili (erottuvuuspisteytys + toistovähennys + alkuvuoden lukitus)
        val workedWeekendsCount = (coveredWeekends - freeWeekends).coerceAtLeast(0)
        val coveredHolidaysCount = holidaysMap.keys.count { it.monthValue in coveredMonths }
        val holidaysTotalCount = maxOf(holidaysWorkedCount, coveredHolidaysCount)
        val profileState = resolveProfileReadinessPure(
            year = year,
            totalShifts = totalShifts,
            completedShifts = completedShiftsCount,
            today = today
        )
        val (profileKind, m1, m2) = resolveProfileKind(
            totalShifts = totalShifts,
            morningCount = morningCount,
            eveningCount = eveningCount,
            nightCount = nightCount,
            holidaysWorkedCount = holidaysWorkedCount,
            unitsCount = unitsCount,
            yearsCount = 1,
            otherUnitShiftsCount = otherUnitShiftsCount,
            workedWeekendsCount = workedWeekendsCount,
            coveredWeekendsCount = coveredWeekends,
            longestWorkStreakDays = bestWork,
            longShiftsCount = longShiftsCount,
            totalCommuteKm = totalCommuteKm,
            longestOffStreakDays = bestOff,
            prevProfileKind = prevProfileKind,
            totalHolidaysCount = holidaysTotalCount
        )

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
        val (longestMorningStreak, longestEveningStreak, longestNightStreak) = computeCategoryStreaksPure(
            year = year,
            allDays = allDays,
            streakLimitDate = streakLimitDate
        )
        val periodAnchor = ShiftDomainUtils.resolvePeriodAnchorMonday(context)
        val firstPeriodStart = ShiftDomainUtils.resolvePeriodRange(LocalDate.of(year, 1, 1), periodAnchor).start
        val periodDaysMap = if (firstPeriodStart.year < year && allDays.keys.none { it.year == year - 1 && it.monthValue == 12 }) {
            val isDemo = DemoModeHelper.isDemoEnabled(context)
            val demoLazy = lazy { if (isDemo) DemoModeHelper.generateDemoWorkShifts(context) else emptyList() }
            val fallbackLazy = lazy { if (!isDemo) CalendarSyncHelper.loadCachedShifts(context).orEmpty() else emptyList() }
            val prevDec = YearDataLoader.loadMonthDetailed(context, year - 1, 12, isDemo, demoLazy, fallbackLazy).data
            if (prevDec != null && prevDec.days.isNotEmpty()) {
                LinkedHashMap<LocalDate, CalendarDisplayDay>(allDays.size + prevDec.days.size).apply {
                    putAll(prevDec.days)
                    putAll(allDays)
                }
            } else {
                allDays
            }
        } else {
            allDays
        }
        val (strongestPeriod, lightestPeriod, maxShiftsPeriod) = computePeriodStatsPure(
            year = year,
            allDays = periodDaysMap,
            anchorMonday = periodAnchor,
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
            shortestRestPrevDate = shortestRestPrevDate,
            longestMorningStreak = longestMorningStreak,
            longestEveningStreak = longestEveningStreak,
            longestNightStreak = longestNightStreak,
            strongestPeriod = strongestPeriod,
            lightestPeriod = lightestPeriod,
            maxShiftsPeriod = maxShiftsPeriod,
            profileState = profileState,
            totalShiftsCount = totalShifts,
            completedShiftsCount = completedShiftsCount,
            otherUnitShiftsCount = otherUnitShiftsCount,
            longShiftsCount = longShiftsCount,
            totalCommuteKm = totalCommuteKm,
            holidaysTotalCount = holidaysTotalCount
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

    internal fun pickCommuteRoutePure(
        totalKm: Double,
        origin: CommuteCity = HELSINKI
    ): CommuteRouteSelection {
        val domesticTargets = ALL_FINLAND_HUBS
            .filterNot { it.name == origin.name }
            .map { city -> city to domesticRoundTripKm(origin, city) }
            .sortedBy { it.second }
        val nearestDomestic = domesticTargets.first()
        val farthestDomestic = domesticTargets.last()

        if (totalKm <= farthestDomestic.second + 180.0) {
            val (target, rtKm, mult) = if (totalKm < nearestDomestic.second * 0.78) {
                Triple(nearestDomestic.first, nearestDomestic.second, totalKm / nearestDomestic.second.toDouble())
            } else {
                val best = domesticTargets.minByOrNull { abs(it.second - totalKm) } ?: farthestDomestic
                Triple(best.first, best.second, null)
            }
            val (ox, oy) = projectCityForScope(origin, CommuteMapScope.FINLAND)
            val (tx, ty) = projectCityForScope(target, CommuteMapScope.FINLAND)
            return CommuteRouteSelection(CommuteMapScope.FINLAND, origin, target, rtKm, mult, ox, oy, tx, ty)
        }

        val minEuropeKm = (farthestDomestic.second * 0.78).roundToInt()
        val europeTargets = EUROPE_CITIES
            .map { city -> city to internationalRoundTripKm(origin, city, 10) }
            .filter { it.second >= minEuropeKm }
            .sortedBy { it.second }
        val farthestEurope = europeTargets.lastOrNull()
        if (farthestEurope != null && totalKm <= farthestEurope.second + 350.0) {
            val best = europeTargets.minByOrNull { abs(it.second - totalKm) } ?: farthestEurope
            val (ox, oy) = projectCityForScope(origin, CommuteMapScope.EUROPE)
            val (tx, ty) = projectCityForScope(best.first, CommuteMapScope.EUROPE)
            return CommuteRouteSelection(CommuteMapScope.EUROPE, origin, best.first, best.second, null, ox, oy, tx, ty)
        }

        val worldTargets = WORLD_CITIES
            .map { city -> city to internationalRoundTripKm(origin, city, 50) }
            .sortedBy { it.second }
        val farthestWorld = worldTargets.last()
        val (target, rtKm, mult) = if (totalKm > farthestWorld.second + 1500.0) {
            Triple(farthestWorld.first, farthestWorld.second, totalKm / farthestWorld.second.toDouble())
        } else {
            val best = worldTargets.minByOrNull { abs(it.second - totalKm) } ?: farthestWorld
            Triple(best.first, best.second, null)
        }
        val (ox, oy) = projectCityForScope(origin, CommuteMapScope.WORLD)
        val (tx, ty) = projectCityForScope(target, CommuteMapScope.WORLD)
        return CommuteRouteSelection(CommuteMapScope.WORLD, origin, target, rtKm, mult, ox, oy, tx, ty)
    }

    internal fun pickCommuteRoute(
        context: Context,
        totalKm: Double,
        unitNames: List<String> = emptyList()
    ): CommuteRouteSelection = pickCommuteRoutePure(totalKm, resolveCommuteOriginCity(context, unitNames))

    internal fun resolveProfileReadinessPure(
        year: Int,
        totalShifts: Int,
        completedShifts: Int,
        today: LocalDate = LocalDate.now()
    ): ProfileReadiness {
        return when {
            year == today.year -> {
                if (today.monthValue >= 3 && totalShifts >= 25 && completedShifts >= 15) {
                    ProfileReadiness.READY
                } else {
                    ProfileReadiness.EARLY_YEAR
                }
            }
            year > today.year -> ProfileReadiness.EARLY_YEAR
            else -> if (totalShifts >= 15) ProfileReadiness.READY else ProfileReadiness.INSUFFICIENT_DATA
        }
    }

    internal fun profileTitleRes(kind: ProfileKind): Int = when (kind) {
        ProfileKind.NIGHT_OWL -> R.string.yearly_profile_night_owl
        ProfileKind.HOLIDAY_HERO -> R.string.yearly_profile_holiday_hero
        ProfileKind.UNIT_EXPLORER -> R.string.yearly_profile_unit_explorer
        ProfileKind.EVENING_FOX -> R.string.yearly_profile_evening_fox
        ProfileKind.EARLY_BIRD -> R.string.yearly_profile_early_bird
        ProfileKind.TRIPLE_SHIFT_ACE -> R.string.yearly_profile_triple_ace
        ProfileKind.WEEKEND_GUARDIAN -> R.string.yearly_profile_weekend_guardian
        ProfileKind.STREAK_RUNNER -> R.string.yearly_profile_streak_runner
        ProfileKind.LONG_SHIFT_TITAN -> R.string.yearly_profile_long_shift
        ProfileKind.ROAD_WARRIOR -> R.string.yearly_profile_road_warrior
        ProfileKind.RECHARGE_MASTER -> R.string.yearly_profile_recharge
        ProfileKind.STEADY_ANCHOR -> R.string.yearly_profile_steady
    }

    internal fun profileAccentHex(context: Context, kind: ProfileKind?): String {
        val light = UiStyleHelper.isLight(context)
        return when (kind) {
            ProfileKind.NIGHT_OWL -> if (light) "#5B4B9E" else "#A78BFA"
            ProfileKind.HOLIDAY_HERO -> if (light) "#9E6E1E" else "#E5B454"
            ProfileKind.UNIT_EXPLORER -> if (light) "#1F7A62" else "#5EC4A8"
            ProfileKind.EVENING_FOX -> if (light) "#B55824" else "#E8965A"
            ProfileKind.EARLY_BIRD -> if (light) "#2A7548" else "#78C287"
            ProfileKind.TRIPLE_SHIFT_ACE -> if (light) "#1E6B99" else "#5BB8E8"
            ProfileKind.WEEKEND_GUARDIAN -> if (light) "#3457A0" else "#7FA6F0"
            ProfileKind.STREAK_RUNNER -> if (light) "#AD3E38" else "#E57E78"
            ProfileKind.LONG_SHIFT_TITAN -> if (light) "#8C5E26" else "#D6A86C"
            ProfileKind.ROAD_WARRIOR -> if (light) "#1C7282" else "#58B8C8"
            ProfileKind.RECHARGE_MASTER -> if (light) "#226E8A" else "#6BBAD6"
            ProfileKind.STEADY_ANCHOR -> UiStyleHelper.accentHex(context)
            null -> if (light) "#425B8C" else "#8FA8D6"
        }
    }

    internal fun resolveProfileKind(
        totalShifts: Int,
        morningCount: Int,
        eveningCount: Int,
        nightCount: Int,
        holidaysWorkedCount: Int,
        unitsCount: Int,
        yearsCount: Int = 1,
        otherUnitShiftsCount: Int = 0,
        workedWeekendsCount: Int = 0,
        coveredWeekendsCount: Int = 0,
        longestWorkStreakDays: Int = 0,
        longShiftsCount: Int = 0,
        totalCommuteKm: Double = 0.0,
        longestOffStreakDays: Int = 0,
        prevProfileKind: ProfileKind? = null,
        isCareer: Boolean = false,
        effectiveYears: Double = yearsCount.coerceAtLeast(1).toDouble(),
        longStreakYearsCount: Int = 0,
        longOffYearsCount: Int = 0,
        maxUnitsInSingleYear: Int = 0,
        totalHolidaysCount: Int = 0
    ): Triple<ProfileKind, Int, Int> {
        if (totalShifts <= 0) return Triple(ProfileKind.STEADY_ANCHOR, 0, 0)
        val effYrs = effectiveYears.coerceAtLeast(1.0)
        val safeShifts = totalShifts.coerceAtLeast(1)
        val mPct = (morningCount * 100.0) / safeShifts
        val ePct = (eveningCount * 100.0) / safeShifts
        val nPct = (nightCount * 100.0) / safeShifts
        val otherUnitPct = (otherUnitShiftsCount * 100.0) / safeShifts
        val workedWkndPct = if (coveredWeekendsCount > 0) (workedWeekendsCount * 100.0) / coveredWeekendsCount else 0.0
        val freeWkndPct = if (coveredWeekendsCount > 0) {
            ((coveredWeekendsCount - workedWeekendsCount).coerceAtLeast(0) * 100.0) / coveredWeekendsCount
        } else {
            0.0
        }
        val longPct = (longShiftsCount * 100.0) / safeShifts
        val kmPerYear = totalCommuteKm / effYrs

        data class ProfileCandidate(val kind: ProfileKind, val score: Double, val m1: Int, val m2: Int)
        val candidates = ArrayList<ProfileCandidate>(11)

        if (nightCount >= (12.0 * effYrs).roundToInt() && nPct >= 22.0) {
            val perYrNights = nightCount.toDouble() / effYrs
            val score = (40.0 + (nPct - 22.0) * 2.1 + min(20.0, (perYrNights - 12.0).coerceAtLeast(0.0) * 0.5)).coerceAtMost(100.0)
            candidates.add(ProfileCandidate(ProfileKind.NIGHT_OWL, score, nightCount, nPct.roundToInt()))
        }
        val holMin = maxOf(6, (effYrs * 5.0).roundToInt())
        if (holidaysWorkedCount >= holMin) {
            val excessPerYr = (holidaysWorkedCount - holMin).toDouble() / effYrs
            val score = (40.0 + excessPerYr * 11.0).coerceAtMost(100.0)
            candidates.add(ProfileCandidate(ProfileKind.HOLIDAY_HERO, score, holidaysWorkedCount, totalHolidaysCount))
        }
        if (isCareer) {
            val activeUnits = if (maxUnitsInSingleYear > 0) maxUnitsInSingleYear else unitsCount
            if (activeUnits >= 4 && otherUnitPct >= 25.0) {
                val score = (40.0 + (activeUnits - 4) * 6.0 + (otherUnitPct - 25.0) * 1.35).coerceAtMost(100.0)
                candidates.add(ProfileCandidate(ProfileKind.UNIT_EXPLORER, score, unitsCount, otherUnitPct.roundToInt()))
            }
        } else if (unitsCount >= 4 && otherUnitPct >= 15.0) {
            val score = (40.0 + (unitsCount - 4) * 10.0 + (otherUnitPct - 15.0) * 1.1).coerceAtMost(100.0)
            candidates.add(ProfileCandidate(ProfileKind.UNIT_EXPLORER, score, unitsCount, otherUnitPct.roundToInt()))
        }
        if (totalShifts >= 25 && ePct >= 52.0) {
            val score = (40.0 + (ePct - 52.0) * 2.2).coerceAtMost(100.0)
            candidates.add(ProfileCandidate(ProfileKind.EVENING_FOX, score, ePct.roundToInt(), eveningCount))
        }
        if (totalShifts >= 25 && mPct >= 56.0) {
            val score = (40.0 + (mPct - 56.0) * 2.4).coerceAtMost(100.0)
            candidates.add(ProfileCandidate(ProfileKind.EARLY_BIRD, score, mPct.roundToInt(), morningCount))
        }
        val minCatPct = minOf(mPct, ePct, nPct)
        if (totalShifts >= 30 && minCatPct >= 18.0) {
            val score = (44.0 + (minCatPct - 18.0) * 3.6).coerceAtMost(100.0)
            candidates.add(ProfileCandidate(ProfileKind.TRIPLE_SHIFT_ACE, score, minCatPct.roundToInt(), totalShifts))
        }
        if (coveredWeekendsCount >= (16.0 * effYrs).roundToInt() && workedWkndPct >= 62.0) {
            val score = (40.0 + (workedWkndPct - 62.0) * 2.3).coerceAtMost(100.0)
            candidates.add(ProfileCandidate(ProfileKind.WEEKEND_GUARDIAN, score, workedWeekendsCount, coveredWeekendsCount))
        }
        if (isCareer) {
            val minRepeatYrs = maxOf(2, (effYrs * 0.50).roundToInt())
            if (longestWorkStreakDays >= 11 || (longestWorkStreakDays >= 7 && longStreakYearsCount >= minRepeatYrs)) {
                val repeatRatio = (longStreakYearsCount.toDouble() / effYrs).coerceIn(0.0, 1.0)
                val score = (38.0 + repeatRatio * 28.0 + (longestWorkStreakDays - 7).coerceAtLeast(0) * 4.5).coerceAtMost(92.0)
                candidates.add(ProfileCandidate(ProfileKind.STREAK_RUNNER, score, longestWorkStreakDays, 0))
            }
        } else if (longestWorkStreakDays >= 7) {
            val score = (40.0 + (longestWorkStreakDays - 7) * 12.0).coerceAtMost(100.0)
            candidates.add(ProfileCandidate(ProfileKind.STREAK_RUNNER, score, longestWorkStreakDays, 0))
        }
        if (longShiftsCount >= (10.0 * effYrs).roundToInt() && longPct >= 8.0) {
            val perYrLong = longShiftsCount.toDouble() / effYrs
            val score = (40.0 + (longPct - 8.0) * 2.2 + min(15.0, (perYrLong - 10.0).coerceAtLeast(0.0) * 0.6)).coerceAtMost(100.0)
            candidates.add(ProfileCandidate(ProfileKind.LONG_SHIFT_TITAN, score, longShiftsCount, longPct.roundToInt()))
        }
        if (kmPerYear >= 5000.0) {
            val score = (40.0 + (kmPerYear - 5000.0) / 140.0).coerceAtMost(100.0)
            candidates.add(ProfileCandidate(ProfileKind.ROAD_WARRIOR, score, totalCommuteKm.roundToInt(), 0))
        }
        if (isCareer) {
            val minOffYrs = maxOf(2, (effYrs * 0.45).roundToInt())
            if (longestOffStreakDays >= 28 &&
                freeWkndPct >= 54.0 &&
                coveredWeekendsCount >= (16.0 * effYrs).roundToInt() &&
                longOffYearsCount >= minOffYrs
            ) {
                val offRatio = (longOffYearsCount.toDouble() / effYrs).coerceIn(0.0, 1.0)
                val score = (38.0 + (freeWkndPct - 54.0) * 1.8 + offRatio * 18.0 + min(12.0, (longestOffStreakDays - 28) * 1.0)).coerceAtMost(90.0)
                candidates.add(ProfileCandidate(ProfileKind.RECHARGE_MASTER, score, longestOffStreakDays, freeWkndPct.roundToInt()))
            }
        } else if (longestOffStreakDays >= 24 && freeWkndPct >= 48.0 && coveredWeekendsCount >= 16) {
            val score = (40.0 + (longestOffStreakDays - 24) * 2.4 + (freeWkndPct - 48.0) * 1.3).coerceAtMost(100.0)
            candidates.add(ProfileCandidate(ProfileKind.RECHARGE_MASTER, score, longestOffStreakDays, freeWkndPct.roundToInt()))
        }

        if (candidates.isEmpty()) {
            return Triple(ProfileKind.STEADY_ANCHOR, totalShifts, 0)
        }

        val adjusted = if (!isCareer && prevProfileKind != null && candidates.size >= 2) {
            candidates.map { c ->
                if (c.kind == prevProfileKind) c.copy(score = (c.score - 18.0).coerceAtLeast(1.0)) else c
            }
        } else {
            candidates
        }

        val winner = adjusted.maxWithOrNull(
            compareBy<ProfileCandidate> { it.score }.thenByDescending { -it.kind.ordinal }
        ) ?: return Triple(ProfileKind.STEADY_ANCHOR, totalShifts, 0)
        return Triple(winner.kind, winner.m1, winner.m2)
    }

    private fun buildProfileSubtitleAndBadge(
        context: Context,
        kind: ProfileKind,
        metric1: Int,
        metric2: Int,
        isCareer: Boolean = false
    ): Pair<String, String> {
        val en = DemoModeHelper.isEnglish(context)
        return when (kind) {
            ProfileKind.NIGHT_OWL -> Pair(
                DemoModeHelper.str(
                    context,
                    if (isCareer) R.string.yearly_profile_night_owl_sub_career else R.string.yearly_profile_night_owl_sub,
                    metric1,
                    metric2
                ),
                DemoModeHelper.str(context, R.string.yearly_profile_badge_night, metric1, metric2)
            )
            ProfileKind.HOLIDAY_HERO -> if (metric2 > 0 && metric2 >= metric1) {
                Pair(
                    DemoModeHelper.str(context, R.string.yearly_profile_holiday_hero_sub_of, metric1, metric2),
                    DemoModeHelper.str(context, R.string.yearly_profile_badge_holidays_of, metric1, metric2)
                )
            } else {
                Pair(
                    DemoModeHelper.str(context, R.string.yearly_profile_holiday_hero_sub, metric1),
                    DemoModeHelper.str(context, R.string.yearly_profile_badge_holidays, metric1)
                )
            }
            ProfileKind.UNIT_EXPLORER -> Pair(
                DemoModeHelper.str(
                    context,
                    if (isCareer) R.string.yearly_profile_unit_explorer_sub_career else R.string.yearly_profile_unit_explorer_sub,
                    metric1
                ),
                DemoModeHelper.str(context, R.string.yearly_profile_badge_units, metric1)
            )
            ProfileKind.EVENING_FOX -> Pair(
                DemoModeHelper.str(context, R.string.yearly_profile_evening_fox_sub, metric1),
                DemoModeHelper.str(context, R.string.yearly_profile_badge_evening, metric1)
            )
            ProfileKind.EARLY_BIRD -> Pair(
                DemoModeHelper.str(context, R.string.yearly_profile_early_bird_sub, metric1),
                DemoModeHelper.str(context, R.string.yearly_profile_badge_morning, metric1)
            )
            ProfileKind.TRIPLE_SHIFT_ACE -> Pair(
                DemoModeHelper.str(context, R.string.yearly_profile_triple_ace_sub, metric1),
                DemoModeHelper.str(context, R.string.yearly_profile_badge_triple, metric1)
            )
            ProfileKind.WEEKEND_GUARDIAN -> if (metric2 > 0 && metric2 >= metric1) {
                val wkndPct = ((metric1 * 100.0) / metric2.toDouble()).roundToInt().coerceIn(0, 100)
                Pair(
                    DemoModeHelper.str(context, R.string.yearly_profile_weekend_guardian_sub_of, metric1, metric2, wkndPct),
                    DemoModeHelper.str(context, R.string.yearly_profile_badge_weekend, wkndPct)
                )
            } else {
                Pair(
                    DemoModeHelper.str(context, R.string.yearly_profile_weekend_guardian_sub, metric1, metric2),
                    DemoModeHelper.str(context, R.string.yearly_profile_badge_weekend, metric2)
                )
            }
            ProfileKind.STREAK_RUNNER -> Pair(
                DemoModeHelper.str(context, R.string.yearly_profile_streak_runner_sub, metric1),
                DemoModeHelper.str(context, R.string.yearly_profile_badge_streak, metric1)
            )
            ProfileKind.LONG_SHIFT_TITAN -> Pair(
                DemoModeHelper.str(
                    context,
                    if (isCareer) R.string.yearly_profile_long_shift_sub_career else R.string.yearly_profile_long_shift_sub,
                    metric1,
                    metric2
                ),
                DemoModeHelper.str(context, R.string.yearly_profile_badge_long, metric1)
            )
            ProfileKind.ROAD_WARRIOR -> {
                val kmFmt = ShiftDomainUtils.formatDecimal(metric1.toDouble(), en, 0)
                Pair(
                    DemoModeHelper.str(
                        context,
                        if (isCareer) R.string.yearly_profile_road_warrior_sub_career else R.string.yearly_profile_road_warrior_sub,
                        kmFmt
                    ),
                    DemoModeHelper.str(context, R.string.yearly_profile_badge_road, kmFmt)
                )
            }
            ProfileKind.RECHARGE_MASTER -> Pair(
                DemoModeHelper.str(context, R.string.yearly_profile_recharge_sub, metric1, metric2),
                DemoModeHelper.str(context, R.string.yearly_profile_badge_recharge, metric1)
            )
            ProfileKind.STEADY_ANCHOR -> Pair(
                DemoModeHelper.str(context, R.string.yearly_profile_steady_sub, metric1),
                DemoModeHelper.str(context, R.string.yearly_profile_badge_steady, metric1)
            )
        }
    }

    internal fun buildProfileExtraSummary(
        context: Context,
        stats: YearlyFunStats,
        totalCommuteKm: Double
    ): String {
        val en = DemoModeHelper.isEnglish(context)
        val parts = ArrayList<String>(4)
        if (stats.longestWorkStreakDays >= 4 && stats.profileKind != ProfileKind.STREAK_RUNNER) {
            parts.add(DemoModeHelper.str(context, R.string.yearly_profile_extra_streak, stats.longestWorkStreakDays))
        }
        if (stats.otherUnitShiftsCount > 0 && stats.profileKind != ProfileKind.UNIT_EXPLORER) {
            parts.add(DemoModeHelper.str(context, R.string.yearly_profile_extra_other_units, stats.otherUnitShiftsCount))
        }
        if (totalCommuteKm >= 100.0 && stats.profileKind != ProfileKind.ROAD_WARRIOR) {
            parts.add(DemoModeHelper.str(context, R.string.yearly_profile_extra_commute, ShiftDomainUtils.formatDecimal(totalCommuteKm, en, 0)))
        }
        if (stats.freeWeekendsCount >= 10 && stats.profileKind != ProfileKind.RECHARGE_MASTER) {
            parts.add(DemoModeHelper.str(context, R.string.yearly_profile_extra_free_wknd, stats.freeWeekendsCount))
        }
        return parts.take(2).joinToString(" • ")
    }

    private fun createThemedPillBadge(
        context: Context,
        label: String,
        accentColor: Int
    ): TextView {
        val light = UiStyleHelper.isLight(context)
        val bgCol = ColorUtils.setAlphaComponent(accentColor, if (light) 26 else 36)
        val bdCol = ColorUtils.setAlphaComponent(accentColor, if (light) 96 else 115)
        val bgDrawable = android.graphics.drawable.GradientDrawable().apply {
            shape = android.graphics.drawable.GradientDrawable.RECTANGLE
            cornerRadius = context.dp(99).toFloat()
            setColor(bgCol)
            setStroke(context.dp(1).coerceAtLeast(1), bdCol)
        }
        return TextView(context).apply {
            text = label
            setTextColor(accentColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f)
            setTypeface(typeface, Typeface.BOLD)
            background = bgDrawable
            setPadding(context.dp(8), context.dp(2), context.dp(8), context.dp(2))
            maxLines = 1
            UiStyleHelper.applyTabularNums(this)
        }
    }

    internal fun createProfileCardView(
        context: Context,
        kind: ProfileKind,
        metric1: Int,
        metric2: Int = 0,
        animEnabled: Boolean,
        kickerRes: Int = R.string.yearly_profile_kicker,
        kickerOverride: String? = null,
        extraSummary: String = "",
        isCareer: Boolean = false
    ): LinearLayout {
        val accentHex = profileAccentHex(context, kind)
        val accentColor = UiStyleHelper.parseColorCached(accentHex)
        val primaryColor = UiStyleHelper.parseColorCached(UiStyleHelper.textPrimaryHex(context))
        val secondaryColor = UiStyleHelper.parseColorCached(UiStyleHelper.textSecondaryHex(context))
        val mutedColor = UiStyleHelper.parseColorCached(UiStyleHelper.textMutedHex(context))
        val (profileSubText, badgeText) = buildProfileSubtitleAndBadge(context, kind, metric1, metric2, isCareer)

        val profileCard = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = ProfileCardBgDrawable(context, kind, accentColor)
            setPadding(context.dp(14), context.dp(14), context.dp(14), context.dp(14))
        }
        val mascotView = ProfileMascotView(context, kind, accentHex, animEnabled)
        profileCard.addView(
            mascotView,
            LayoutParams(context.dp(64), context.dp(64)).apply { marginEnd = context.dp(14) }
        )

        val profileTextCol = LinearLayout(context).apply { orientation = VERTICAL }
        val topRow = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        topRow.addView(
            TextView(context).apply {
                text = kickerOverride ?: DemoModeHelper.str(context, kickerRes)
                setTextColor(accentColor)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f)
                setTypeface(typeface, Typeface.BOLD)
                isAllCaps = true
                letterSpacing = 0.06f
                maxLines = 1
            },
            LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = context.dp(6) }
        )
        if (badgeText.isNotBlank()) {
            topRow.addView(createThemedPillBadge(context, badgeText, accentColor))
        }
        profileTextCol.addView(topRow)

        profileTextCol.addView(
            TextView(context).apply {
                text = DemoModeHelper.str(context, profileTitleRes(kind))
                setTextColor(primaryColor)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 17f)
                setTypeface(typeface, Typeface.BOLD)
                setPadding(0, context.dp(3), 0, context.dp(3))
            }
        )
        profileTextCol.addView(
            TextView(context).apply {
                text = profileSubText
                setTextColor(secondaryColor)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.2f)
                setLineSpacing(0f, 1.16f)
                UiStyleHelper.applyTabularNums(this)
            }
        )
        if (extraSummary.isNotBlank()) {
            profileTextCol.addView(
                TextView(context).apply {
                    text = extraSummary
                    setTextColor(mutedColor)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                    setPadding(0, context.dp(4), 0, 0)
                    UiStyleHelper.applyTabularNums(this)
                }
            )
        }
        profileCard.addView(profileTextCol, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
        return profileCard
    }

    internal fun createMysteryProfileCardView(
        context: Context,
        year: Int,
        state: ProfileReadiness,
        totalShifts: Int,
        animEnabled: Boolean,
        today: LocalDate = LocalDate.now(),
        prevYearButtonOut: ((TextView) -> Unit)? = null
    ): LinearLayout {
        val accentHex = profileAccentHex(context, null)
        val accentColor = UiStyleHelper.parseColorCached(accentHex)
        val primaryColor = UiStyleHelper.parseColorCached(UiStyleHelper.textPrimaryHex(context))
        val secondaryColor = UiStyleHelper.parseColorCached(UiStyleHelper.textSecondaryHex(context))
        val mutedColor = UiStyleHelper.parseColorCached(UiStyleHelper.textMutedHex(context))
        val light = UiStyleHelper.isLight(context)
        val isEarly = state == ProfileReadiness.EARLY_YEAR

        val rootCard = LinearLayout(context).apply {
            orientation = VERTICAL
            background = ProfileCardBgDrawable(context, null, accentColor)
            setPadding(context.dp(14), context.dp(14), context.dp(14), context.dp(14))
        }

        val mainRow = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val mascotView = ProfileMascotView(context, null, accentHex, animEnabled)
        mainRow.addView(
            mascotView,
            LayoutParams(context.dp(64), context.dp(64)).apply { marginEnd = context.dp(14) }
        )

        val textCol = LinearLayout(context).apply { orientation = VERTICAL }
        val topRow = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        topRow.addView(
            TextView(context).apply {
                text = DemoModeHelper.str(context, R.string.yearly_profile_kicker_year, year)
                setTextColor(accentColor)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f)
                setTypeface(typeface, Typeface.BOLD)
                isAllCaps = true
                letterSpacing = 0.06f
                maxLines = 1
            },
            LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = context.dp(6) }
        )
        val pillText = if (isEarly) {
            if (year == today.year && today.monthValue < 3) {
                DemoModeHelper.str(context, R.string.yearly_profile_mystery_pill_march)
            } else {
                DemoModeHelper.str(context, R.string.yearly_profile_mystery_pill_shifts, totalShifts.coerceAtMost(25))
            }
        } else {
            DemoModeHelper.str(context, R.string.yearly_profile_insufficient_pill, totalShifts.coerceAtMost(15))
        }
        topRow.addView(createThemedPillBadge(context, pillText, accentColor))
        textCol.addView(topRow)

        textCol.addView(
            TextView(context).apply {
                text = DemoModeHelper.str(
                    context,
                    if (isEarly) R.string.yearly_profile_mystery_title else R.string.yearly_profile_insufficient_title
                )
                setTextColor(primaryColor)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 16.5f)
                setTypeface(typeface, Typeface.BOLD)
                setPadding(0, context.dp(3), 0, context.dp(3))
            }
        )
        textCol.addView(
            TextView(context).apply {
                text = if (isEarly) {
                    DemoModeHelper.str(context, R.string.yearly_profile_mystery_body)
                } else {
                    DemoModeHelper.str(context, R.string.yearly_profile_insufficient_body, totalShifts)
                }
                setTextColor(secondaryColor)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                setLineSpacing(0f, 1.18f)
                UiStyleHelper.applyTabularNums(this)
            }
        )
        mainRow.addView(textCol, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
        rootCard.addView(mainRow)

        if (isEarly) {
            val timeFrac = if (year == today.year) {
                (today.dayOfYear.toFloat() / 60f).coerceIn(0.08f, 1f)
            } else {
                0.08f
            }
            val shiftFrac = (totalShifts.toFloat() / 25f).coerceIn(0.08f, 1f)
            val progressFrac = minOf(timeFrac, shiftFrac).coerceIn(0.10f, 0.94f)

            val trackFrame = FrameLayout(context).apply {
                background = android.graphics.drawable.GradientDrawable().apply {
                    shape = android.graphics.drawable.GradientDrawable.RECTANGLE
                    cornerRadius = context.dp(99).toFloat()
                    setColor(ColorUtils.setAlphaComponent(accentColor, if (light) 34 else 42))
                }
            }
            val fillBar = View(context).apply {
                background = android.graphics.drawable.GradientDrawable().apply {
                    shape = android.graphics.drawable.GradientDrawable.RECTANGLE
                    cornerRadius = context.dp(99).toFloat()
                    setColor(accentColor)
                }
            }
            val barH = context.dp(6)
            trackFrame.addView(fillBar, FrameLayout.LayoutParams(0, barH))
            trackFrame.post {
                val tw = trackFrame.width
                if (tw > 0) {
                    val lp = fillBar.layoutParams
                    lp.width = (tw * progressFrac).roundToInt().coerceAtLeast(context.dp(14))
                    fillBar.layoutParams = lp
                }
            }
            rootCard.addView(
                trackFrame,
                LayoutParams(LayoutParams.MATCH_PARENT, barH).apply {
                    topMargin = context.dp(11)
                    bottomMargin = context.dp(8)
                }
            )

            val footerRow = LinearLayout(context).apply {
                orientation = HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            footerRow.addView(
                TextView(context).apply {
                    text = DemoModeHelper.str(context, R.string.yearly_profile_mystery_footer)
                    setTextColor(mutedColor)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                },
                LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = context.dp(8) }
            )
            val btnPrevQuick = TextView(context).apply {
                setTextColor(accentColor)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.2f)
                setTypeface(typeface, Typeface.BOLD)
                background = UiStyleHelper.rippleHairlineBg(
                    context,
                    UiStyleHelper.headerCellHex(context),
                    99f,
                    strokeHex = accentHex
                )
                setPadding(context.dp(10), context.dp(4), context.dp(10), context.dp(4))
                maxLines = 1
                visibility = View.GONE
                UiStyleHelper.applyTabularNums(this)
            }
            footerRow.addView(btnPrevQuick)
            rootCard.addView(footerRow)
            prevYearButtonOut?.invoke(btnPrevQuick)
        }
        return rootCard
    }

    fun appendFunStatsSection(
        context: Context,
        parent: LinearLayout,
        stats: YearlyFunStats,
        totalCommuteKm: Double,
        holidayMedals: List<HolidayMedalHelper.HolidayMedal> = emptyList(),
        onOpenCalendarHighlight: ((CalendarFocusHighlight) -> Unit)? = null,
        commuteDays: Int = 0,
        unitNames: List<String> = emptyList()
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

        // 1. Pyhäpäiväputkien mitalit (vain jos ansaittu; Vuoden profiili on vuosikoosteen kärjessä)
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

        // Vuoden pisimmät yhden vuorotyypin putket (aamu / ilta / yö)
        fun addCategoryStreakRow(streak: CategoryStreakStat?, labelRes: Int, dotHex: String) {
            if (streak == null || streak.days < 2) return
            val lbl = DemoModeHelper.str(context, labelRes)
            val range = formatShortDateRange(streak.startDate, streak.endDate)
            factRows.add(
                FactRow(
                    dotHex,
                    lbl,
                    DemoModeHelper.str(context, R.string.yearly_fun_days_with_range, streak.days, range),
                    highlight = CalendarFocusHighlight(
                        startDate = streak.startDate,
                        endDate = streak.endDate,
                        label = "$lbl • $range",
                        accentHex = dotHex,
                        highlightCells = true
                    )
                )
            )
        }
        addCategoryStreakRow(stats.longestMorningStreak, R.string.yearly_fun_longest_morning_streak, posDotHex)
        addCategoryStreakRow(stats.longestEveningStreak, R.string.yearly_fun_longest_evening_streak, warnDotHex)
        addCategoryStreakRow(stats.longestNightStreak, R.string.yearly_fun_longest_night_streak, reqDotHex)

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
                background = UiStyleHelper.hairlineBg(context, altBg, 14f)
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
            parent.addView(factsCard, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { bottomMargin = context.dp(10) })
        }

        // 2b. Vahvin ja kevyin 3 viikon jakso rinnakkain
        val strongP = stats.strongestPeriod
        val lightP = stats.lightestPeriod
        if (strongP != null && lightP != null) {
            val pairRow = LinearLayout(context).apply {
                orientation = HORIZONTAL
            }
            fun buildPeriodCompareCard(
                kickerRes: Int,
                stat: PeriodSummaryStat,
                dotHex: String,
                isStrong: Boolean
            ): LinearLayout {
                val range = formatShortDateRange(stat.periodStart, stat.periodEnd)
                val hrsStr = ShiftDomainUtils.formatHoursDecimal(stat.totalMinutes, en)
                val accentCol = UiStyleHelper.parseColorCached(dotHex)
                val hl = CalendarFocusHighlight(
                    startDate = stat.periodStart,
                    endDate = stat.periodEnd,
                    label = "${DemoModeHelper.str(context, kickerRes)} • $range",
                    accentHex = dotHex,
                    highlightCells = true
                )
                return LinearLayout(context).apply {
                    orientation = VERTICAL
                    background = if (onOpenCalendarHighlight != null) {
                        UiStyleHelper.rippleHairlineBg(context, altBg, 14f)
                    } else {
                        UiStyleHelper.hairlineBg(context, altBg, 14f)
                    }
                    setPadding(context.dp(11), context.dp(9), context.dp(11), context.dp(9))
                    if (onOpenCalendarHighlight != null) {
                        setOnClickListener {
                            UiStyleHelper.performTickHaptic(it)
                            onOpenCalendarHighlight.invoke(hl)
                        }
                    }
                    addView(
                        TextView(context).apply {
                            text = DemoModeHelper.str(context, kickerRes)
                            setTextColor(accentCol)
                            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
                            setTypeface(typeface, Typeface.BOLD)
                            isAllCaps = true
                            letterSpacing = 0.05f
                        }
                    )
                    addView(
                        TextView(context).apply {
                            text = "$hrsStr h"
                            setTextColor(primaryColor)
                            setTextSize(TypedValue.COMPLEX_UNIT_SP, 17f)
                            setTypeface(typeface, Typeface.BOLD)
                            setPadding(0, context.dp(2), 0, context.dp(1))
                            UiStyleHelper.applyTabularNums(this)
                        }
                    )
                    addView(
                        TextView(context).apply {
                            text = DemoModeHelper.str(context, R.string.yearly_period_shifts_range, stat.shiftCount, range)
                            setTextColor(if (isStrong) secondaryColor else mutedColor)
                            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                            UiStyleHelper.applyTabularNums(this)
                        }
                    )
                }
            }
            val leftCard = buildPeriodCompareCard(R.string.yearly_period_strongest_kicker, strongP, warnDotHex, isStrong = true)
            val rightCard = buildPeriodCompareCard(R.string.yearly_period_lightest_kicker, lightP, posDotHex, isStrong = false)
            pairRow.addView(leftCard, LayoutParams(0, LayoutParams.MATCH_PARENT, 1f).apply { marginEnd = context.dp(4) })
            pairRow.addView(rightCard, LayoutParams(0, LayoutParams.MATCH_PARENT, 1f).apply { marginStart = context.dp(4) })
            parent.addView(pairRow, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { bottomMargin = context.dp(10) })
            animateReveal(pairRow, delayMs = 75L, enabled = animEnabled)
        }

        // 3. Dynaaminen työmatkakartta (Suomi -> Eurooppa -> Maailma) + kulkutavan valitsin
        appendCommuteMapCard(
            context = context,
            parent = parent,
            totalCommuteKm = totalCommuteKm,
            animEnabled = animEnabled,
            delayMs = 90L,
            commuteDays = commuteDays,
            unitNames = unitNames
        )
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
        showFunTimeComparison: Boolean = false,
        commuteDays: Int = 0,
        trackedYearsCount: Int = 0,
        unitNames: List<String> = emptyList()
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

        val route = pickCommuteRoute(context, totalCommuteKm, unitNames)
        val originName = route.origin.displayName(en)
        val targetName = route.target.displayName(en)
        val multiplier = route.multiplier
        val isWorldWideMap = route.scope == CommuteMapScope.WORLD
        val earthLaps = totalCommuteKm / EARTH_CIRCUMFERENCE_KM
        val earthText = if (earthLaps >= 1.0) {
            DemoModeHelper.str(
                context,
                R.string.yearly_fun_earth_laps,
                ShiftDomainUtils.formatDecimal(earthLaps, en, 1)
            )
        } else {
            val earthPct = earthLaps * 100.0
            val earthPctStr = ShiftDomainUtils.formatDecimal(earthPct, en, if (earthPct >= 10.0) 1 else 2)
            DemoModeHelper.str(context, R.string.yearly_fun_earth_pct, earthPctStr)
        }

        val mapCard = LinearLayout(context).apply {
            orientation = VERTICAL
            background = UiStyleHelper.hairlineBg(context, altBg, 14f)
            setPadding(context.dp(12), context.dp(10), context.dp(12), context.dp(10))
        }

        val topRow = LinearLayout(context).apply {
            orientation = if (isWorldWideMap) VERTICAL else HORIZONTAL
            gravity = if (isWorldWideMap) Gravity.START else Gravity.CENTER_VERTICAL
        }

        val mapView = CommuteMapView(
            context = context,
            route = route,
            en = en,
            animateEnabled = animEnabled
        )
        val mapLp = when (route.scope) {
            CommuteMapScope.WORLD -> LayoutParams(LayoutParams.MATCH_PARENT, context.dp(146)).apply { bottomMargin = context.dp(10) }
            CommuteMapScope.EUROPE -> LayoutParams(context.dp(124), context.dp(166)).apply { marginEnd = context.dp(12) }
            CommuteMapScope.FINLAND -> LayoutParams(context.dp(110), context.dp(184)).apply { marginEnd = context.dp(12) }
        }
        topRow.addView(mapView, mapLp)

        val mapKickerRes = when (route.scope) {
            CommuteMapScope.FINLAND -> R.string.yearly_fun_map_kicker
            CommuteMapScope.EUROPE -> R.string.yearly_fun_map_kicker_europe
            CommuteMapScope.WORLD -> R.string.yearly_fun_map_kicker_world
        }

        val mapInfoCol = LinearLayout(context).apply { orientation = VERTICAL }
        mapInfoCol.addView(
            TextView(context).apply {
                text = DemoModeHelper.str(context, mapKickerRes)
                setTextColor(accentColor)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
                setTypeface(typeface, Typeface.BOLD)
                isAllCaps = true
                letterSpacing = 0.05f
            }
        )
        mapInfoCol.addView(
            TextView(context).apply {
                text = "$originName ↔ $targetName"
                setTextColor(primaryColor)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
                setTypeface(typeface, Typeface.BOLD)
                setPadding(0, context.dp(2), 0, context.dp(2))
            }
        )
        val totalKmStr = ShiftDomainUtils.formatDecimal(totalCommuteKm, en, if (totalCommuteKm >= 100.0) 0 else 1)
        mapInfoCol.addView(
            TextView(context).apply {
                text = DemoModeHelper.str(context, R.string.commute_map_total_km_val, totalKmStr)
                setTextColor(accentColor)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                setTypeface(typeface, Typeface.BOLD)
                setPadding(0, 0, 0, context.dp(2))
                UiStyleHelper.applyTabularNums(this)
            }
        )
        if (commuteDays > 0) {
            val avgPerDay = totalCommuteKm / commuteDays.toDouble()
            val avgDayStr = ShiftDomainUtils.formatDecimal(avgPerDay, en, if (avgPerDay >= 100.0) 0 else 1)
            val overviewText = if (trackedYearsCount >= 2) {
                val avgYear = totalCommuteKm / trackedYearsCount.toDouble()
                val avgYearStr = ShiftDomainUtils.formatDecimal(avgYear, en, 0)
                DemoModeHelper.str(context, R.string.commute_map_overview_career, commuteDays, avgDayStr, avgYearStr)
            } else {
                DemoModeHelper.str(context, R.string.commute_map_overview_year, commuteDays, avgDayStr)
            }
            mapInfoCol.addView(
                TextView(context).apply {
                    text = overviewText
                    setTextColor(mutedColor)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                    setPadding(0, 0, 0, context.dp(4))
                    UiStyleHelper.applyTabularNums(this)
                }
            )
        }

        val routeDescText = if (multiplier != null) {
            DemoModeHelper.str(
                context,
                R.string.yearly_fun_map_route_mult,
                ShiftDomainUtils.formatDecimal(multiplier, en, 1),
                originName,
                targetName
            )
        } else {
            DemoModeHelper.str(
                context,
                R.string.yearly_fun_map_route_match,
                originName,
                targetName,
                ShiftDomainUtils.formatDecimal(route.roundTripKm.toDouble(), en, 0)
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
                text = earthText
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

        val infoLp = if (isWorldWideMap) {
            LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT)
        } else {
            LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f)
        }
        topRow.addView(mapInfoCol, infoLp)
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
        parent.addView(mapCard, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { bottomMargin = context.dp(10) })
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
    /**
     * Sävytetty korttitausta hillityllä teemakohtaisella vektorikuviolla.
     */
    private class ProfileCardBgDrawable(
        context: Context,
        private val kind: ProfileKind?,
        private val accentColor: Int
    ) : Drawable() {

        private val light = UiStyleHelper.isLight(context)
        private val baseColor = UiStyleHelper.parseColorCached(
            if (light) UiStyleHelper.cardHex(context) else UiStyleHelper.cardAltHex(context)
        )
        private val gradStart = ColorUtils.blendARGB(baseColor, accentColor, if (light) 0.14f else 0.22f)
        private val gradEnd = ColorUtils.blendARGB(baseColor, accentColor, if (light) 0.04f else 0.07f)
        private val borderCol = ColorUtils.setAlphaComponent(accentColor, if (light) 95 else 110)
        private val motifColor = ColorUtils.setAlphaComponent(accentColor, if (light) 26 else 30)
        private val motifSoftColor = ColorUtils.setAlphaComponent(accentColor, if (light) 15 else 18)
        private val radiusPx = UiStyleHelper.dpF(context, 16f)
        private val strokePx = UiStyleHelper.dpF(context, 1f).coerceAtLeast(1.2f)

        private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = strokePx
            color = borderCol
        }
        private val motifStroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            color = motifColor
        }
        private val motifFill = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            color = motifSoftColor
        }
        private val rectF = RectF()
        private val clipPath = Path()
        private val tmpPath = Path()

        override fun draw(canvas: Canvas) {
            val b = bounds
            if (b.width() <= 0 || b.height() <= 0) return
            val inset = strokePx * 0.5f
            rectF.set(b.left + inset, b.top + inset, b.right - inset, b.bottom - inset)
            bgPaint.shader = LinearGradient(
                rectF.left, rectF.top, rectF.right, rectF.bottom,
                gradStart, gradEnd, Shader.TileMode.CLAMP
            )
            canvas.drawRoundRect(rectF, radiusPx, radiusPx, bgPaint)

            clipPath.reset()
            clipPath.addRoundRect(rectF, radiusPx, radiusPx, Path.Direction.CW)
            canvas.save()
            canvas.clipPath(clipPath)
            drawSubtleMotif(canvas, rectF)
            canvas.restore()

            canvas.drawRoundRect(rectF, radiusPx, radiusPx, borderPaint)
        }

        private fun drawSubtleMotif(c: Canvas, r: RectF) {
            val rx = r.right - r.height() * 0.22f
            val ry = r.centerY()
            val h = r.height()
            motifStroke.strokeWidth = (h * 0.018f).coerceAtLeast(1.5f)
            when (kind) {
                ProfileKind.NIGHT_OWL -> {
                    c.drawCircle(rx, ry - h * 0.14f, h * 0.34f, motifFill)
                    c.drawCircle(rx + h * 0.14f, ry - h * 0.22f, h * 0.28f, bgPaint)
                    c.drawCircle(rx - h * 0.52f, ry - h * 0.24f, h * 0.03f, motifFill)
                    c.drawCircle(rx - h * 0.36f, ry + h * 0.26f, h * 0.025f, motifFill)
                }
                ProfileKind.EARLY_BIRD -> {
                    c.drawCircle(rx, r.bottom + h * 0.08f, h * 0.44f, motifFill)
                    c.drawCircle(rx, r.bottom + h * 0.08f, h * 0.62f, motifStroke)
                    c.drawCircle(rx, r.bottom + h * 0.08f, h * 0.80f, motifStroke)
                }
                ProfileKind.EVENING_FOX -> {
                    c.drawCircle(rx + h * 0.06f, ry + h * 0.10f, h * 0.46f, motifFill)
                    c.drawCircle(rx + h * 0.06f, ry + h * 0.10f, h * 0.68f, motifStroke)
                }
                ProfileKind.HOLIDAY_HERO -> {
                    c.drawCircle(rx, ry, h * 0.42f, motifStroke)
                    c.drawCircle(rx, ry, h * 0.60f, motifStroke)
                }
                ProfileKind.UNIT_EXPLORER -> {
                    c.drawCircle(rx, ry, h * 0.44f, motifStroke)
                    c.drawLine(rx - h * 0.56f, ry, rx + h * 0.56f, ry, motifStroke)
                    c.drawLine(rx, ry - h * 0.56f, rx, ry + h * 0.56f, motifStroke)
                }
                ProfileKind.TRIPLE_SHIFT_ACE -> {
                    c.drawCircle(rx, ry, h * 0.32f, motifStroke)
                    c.drawCircle(rx, ry, h * 0.52f, motifStroke)
                    c.drawCircle(rx, ry, h * 0.72f, motifStroke)
                }
                ProfileKind.WEEKEND_GUARDIAN -> {
                    c.drawCircle(rx, ry, h * 0.48f, motifStroke)
                    for (deg in 0 until 360 step 45) {
                        val rad = deg * PI / 180.0
                        val x1 = rx + (cos(rad) * h * 0.38f).toFloat()
                        val y1 = ry + (sin(rad) * h * 0.38f).toFloat()
                        val x2 = rx + (cos(rad) * h * 0.48f).toFloat()
                        val y2 = ry + (sin(rad) * h * 0.48f).toFloat()
                        c.drawLine(x1, y1, x2, y2, motifStroke)
                    }
                }
                ProfileKind.STREAK_RUNNER -> {
                    for (i in 0..3) {
                        val off = i * h * 0.18f
                        c.drawLine(r.right - h * 0.95f + off, r.bottom, r.right - h * 0.45f + off, r.top, motifStroke)
                    }
                }
                ProfileKind.LONG_SHIFT_TITAN -> {
                    tmpPath.reset()
                    tmpPath.moveTo(rx - h * 0.36f, r.top - h * 0.05f)
                    tmpPath.lineTo(rx + h * 0.36f, r.top - h * 0.05f)
                    tmpPath.lineTo(rx, ry)
                    tmpPath.close()
                    c.drawPath(tmpPath, motifFill)
                    tmpPath.reset()
                    tmpPath.moveTo(rx - h * 0.36f, r.bottom + h * 0.05f)
                    tmpPath.lineTo(rx + h * 0.36f, r.bottom + h * 0.05f)
                    tmpPath.lineTo(rx, ry)
                    tmpPath.close()
                    c.drawPath(tmpPath, motifFill)
                }
                ProfileKind.ROAD_WARRIOR -> {
                    tmpPath.reset()
                    tmpPath.moveTo(r.right - h * 0.85f, r.bottom)
                    tmpPath.quadTo(r.right - h * 0.30f, ry, r.right + h * 0.05f, r.top)
                    c.drawPath(tmpPath, motifStroke)
                    tmpPath.reset()
                    tmpPath.moveTo(r.right - h * 0.50f, r.bottom)
                    tmpPath.quadTo(r.right - h * 0.08f, ry + h * 0.05f, r.right + h * 0.22f, r.top)
                    c.drawPath(tmpPath, motifStroke)
                }
                ProfileKind.RECHARGE_MASTER -> {
                    for (k in 0..2) {
                        val yBase = r.bottom - h * (0.18f + k * 0.22f)
                        tmpPath.reset()
                        tmpPath.moveTo(r.right - h * 1.1f, yBase)
                        tmpPath.quadTo(r.right - h * 0.72f, yBase - h * 0.10f, r.right - h * 0.35f, yBase)
                        tmpPath.quadTo(r.right - h * 0.02f, yBase + h * 0.10f, r.right + h * 0.20f, yBase)
                        c.drawPath(tmpPath, motifStroke)
                    }
                }
                ProfileKind.STEADY_ANCHOR -> {
                    tmpPath.reset()
                    tmpPath.moveTo(rx - h * 0.55f, ry)
                    tmpPath.lineTo(r.right + h * 0.1f, r.top - h * 0.1f)
                    tmpPath.lineTo(r.right + h * 0.1f, r.bottom + h * 0.1f)
                    tmpPath.close()
                    c.drawPath(tmpPath, motifFill)
                }
                null -> {
                    c.drawCircle(rx, ry, h * 0.36f, motifStroke)
                    c.drawCircle(rx, ry, h * 0.58f, motifStroke)
                    c.drawCircle(rx - h * 0.45f, ry - h * 0.20f, h * 0.03f, motifFill)
                    c.drawCircle(rx - h * 0.24f, ry + h * 0.28f, h * 0.035f, motifFill)
                }
            }
        }

        override fun setAlpha(alpha: Int) {}
        override fun setColorFilter(colorFilter: ColorFilter?) {}
        @Deprecated("Deprecated in Java")
        override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
    }

    private class ProfileMascotView(
        context: Context,
        private val kind: ProfileKind?,
        accentHex: String,
        private val animateEnabled: Boolean
    ) : View(context) {

        private val isLight = UiStyleHelper.isLight(context)
        private val accentColor = UiStyleHelper.parseColorCached(accentHex)
        private val badgeBgColor = ColorUtils.setAlphaComponent(accentColor, if (isLight) 34 else 48)
        private val badgeOuterGlowColor = ColorUtils.setAlphaComponent(accentColor, if (isLight) 16 else 22)
        private val badgeStrokeColor = ColorUtils.setAlphaComponent(accentColor, if (isLight) 115 else 140)
        private val cardColor = UiStyleHelper.parseColorCached(UiStyleHelper.cardHex(context))
        private val primaryColor = UiStyleHelper.parseColorCached(UiStyleHelper.textPrimaryHex(context))
        private val warnColor = UiStyleHelper.parseColorCached(UiStyleHelper.warningIconHex(context))
        private val morningCol = UiStyleHelper.shiftCategoryColors(context).first
        private val eveningCol = UiStyleHelper.shiftCategoryColors(context).second
        private val nightCol = UiStyleHelper.shiftCategoryColors(context).third

        private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
        private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textAlign = Paint.Align.CENTER
            typeface = Typeface.DEFAULT_BOLD
        }
        private val dashEffect = DashPathEffect(floatArrayOf(6f, 6f), 0f)
        private val tmpPath = Path()
        private val tmpRect = RectF()
        private var phase: Float = 0f
        private var animator: ValueAnimator? = null

        override fun onAttachedToWindow() {
            super.onAttachedToWindow()
            if (animateEnabled && animator == null) {
                animator = ValueAnimator.ofFloat(0f, 1f).apply {
                    duration = 3600L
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
            val r = s * 0.43f

            val bob = if (animateEnabled) sin(phase * 2.0 * PI).toFloat() * s * 0.028f else 0f
            val pulse = if (animateEnabled) 0.5f + 0.5f * sin(phase * 2.0 * PI).toFloat() else 0.7f

            // Hento ulkokehä + medaljonkipohja
            fillPaint.color = badgeOuterGlowColor
            canvas.drawCircle(cx, cy, r + s * (0.045f + 0.015f * pulse), fillPaint)
            fillPaint.color = badgeBgColor
            canvas.drawCircle(cx, cy, r, fillPaint)
            strokePaint.pathEffect = null
            strokePaint.color = badgeStrokeColor
            strokePaint.strokeWidth = s * 0.028f
            canvas.drawCircle(cx, cy, r, strokePaint)

            canvas.save()
            canvas.translate(cx, cy + bob)

            when (kind) {
                ProfileKind.NIGHT_OWL -> drawOwl(canvas, s, pulse)
                ProfileKind.EARLY_BIRD -> drawEarlyBird(canvas, s, pulse)
                ProfileKind.EVENING_FOX -> drawFox(canvas, s, pulse)
                ProfileKind.HOLIDAY_HERO -> drawHolidayHero(canvas, s, pulse)
                ProfileKind.UNIT_EXPLORER -> drawCompass(canvas, s)
                ProfileKind.TRIPLE_SHIFT_ACE -> drawTripleDial(canvas, s, pulse)
                ProfileKind.WEEKEND_GUARDIAN -> drawWeekendCrownClock(canvas, s, pulse)
                ProfileKind.STREAK_RUNNER -> drawStreakFlame(canvas, s, pulse)
                ProfileKind.LONG_SHIFT_TITAN -> drawHourglass(canvas, s, pulse)
                ProfileKind.ROAD_WARRIOR -> drawRoadHorizon(canvas, s, pulse)
                ProfileKind.RECHARGE_MASTER -> drawSailboat(canvas, s, pulse)
                ProfileKind.STEADY_ANCHOR -> drawLighthouse(canvas, s, pulse)
                null -> drawMysteryEmblem(canvas, s, pulse)
            }
            canvas.restore()
        }

        private fun drawOwl(c: Canvas, s: Float, pulse: Float) {
            // Pieni sirppikuu taustalla (vektoripolku toimii myös läpinäkyvällä medaljonkipohjalla)
            fillPaint.color = ColorUtils.setAlphaComponent(warnColor, (165 + 80 * pulse).toInt().coerceIn(0, 255))
            val mx = s * 0.23f
            val my = -s * 0.22f
            val mr = s * 0.085f
            tmpPath.reset()
            tmpRect.set(mx - mr, my - mr, mx + mr, my + mr)
            tmpPath.addArc(tmpRect, 40f, 245f)
            tmpPath.cubicTo(
                mx - mr * 0.18f, my - mr * 0.35f,
                mx - mr * 0.10f, my + mr * 0.38f,
                mx + mr * 0.766f, my + mr * 0.643f
            )
            tmpPath.close()
            c.drawPath(tmpPath, fillPaint)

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

        private fun drawTripleDial(c: Canvas, s: Float, pulse: Float) {
            val r = s * 0.24f
            tmpRect.set(-r, -r, r, r)
            strokePaint.pathEffect = null
            strokePaint.strokeWidth = s * 0.082f
            val baseRot = if (animateEnabled) phase * 360f else 0f
            c.save()
            c.rotate(baseRot)
            strokePaint.color = morningCol
            c.drawArc(tmpRect, -90f, 102f, false, strokePaint)
            strokePaint.color = eveningCol
            c.drawArc(tmpRect, 30f, 102f, false, strokePaint)
            strokePaint.color = nightCol
            c.drawArc(tmpRect, 150f, 102f, false, strokePaint)
            c.restore()

            fillPaint.color = ColorUtils.setAlphaComponent(accentColor, (150 + 90 * pulse).toInt().coerceIn(0, 255))
            c.drawCircle(0f, 0f, s * (0.075f + 0.015f * pulse), fillPaint)
            fillPaint.color = cardColor
            c.drawCircle(0f, 0f, s * 0.032f, fillPaint)
        }

        private fun drawWeekendCrownClock(c: Canvas, s: Float, pulse: Float) {
            // Kruunu kellotaulun päällä
            fillPaint.color = warnColor
            tmpPath.reset()
            tmpPath.moveTo(-s * 0.13f, -s * 0.18f)
            tmpPath.lineTo(-s * 0.15f, -s * 0.28f)
            tmpPath.lineTo(-s * 0.06f, -s * 0.23f)
            tmpPath.lineTo(0f, -s * 0.30f)
            tmpPath.lineTo(s * 0.06f, -s * 0.23f)
            tmpPath.lineTo(s * 0.15f, -s * 0.28f)
            tmpPath.lineTo(s * 0.13f, -s * 0.18f)
            tmpPath.close()
            c.drawPath(tmpPath, fillPaint)

            // Kellotaulu
            val cy = s * 0.06f
            val r = s * 0.20f
            fillPaint.color = ColorUtils.setAlphaComponent(accentColor, 55)
            c.drawCircle(0f, cy, r, fillPaint)
            strokePaint.pathEffect = null
            strokePaint.color = accentColor
            strokePaint.strokeWidth = s * 0.042f
            c.drawCircle(0f, cy, r, strokePaint)

            // Viisarit
            val handAngle = if (animateEnabled) phase * 2.0 * PI else 0.7
            strokePaint.color = primaryColor
            strokePaint.strokeWidth = s * 0.034f
            c.drawLine(0f, cy, 0f, cy - r * 0.56f, strokePaint)
            c.drawLine(
                0f, cy,
                (cos(handAngle) * r * 0.50f).toFloat(),
                cy + (sin(handAngle) * r * 0.50f).toFloat(),
                strokePaint
            )
            fillPaint.color = ColorUtils.setAlphaComponent(warnColor, (170 + 80 * pulse).toInt().coerceIn(0, 255))
            c.drawCircle(0f, cy, s * 0.032f, fillPaint)
        }

        private fun drawStreakFlame(c: Canvas, s: Float, pulse: Float) {
            // Vauhtiviivat vasemmalla
            strokePaint.pathEffect = null
            strokePaint.color = ColorUtils.setAlphaComponent(accentColor, (110 + 110 * pulse).toInt().coerceIn(0, 255))
            strokePaint.strokeWidth = s * 0.032f
            val shift = if (animateEnabled) sin(phase * 2.0 * PI).toFloat() * s * 0.03f else 0f
            c.drawLine(-s * 0.28f + shift, -s * 0.08f, -s * 0.16f + shift, -s * 0.08f, strokePaint)
            c.drawLine(-s * 0.30f + shift, s * 0.04f, -s * 0.18f + shift, s * 0.04f, strokePaint)
            c.drawLine(-s * 0.25f + shift, s * 0.16f, -s * 0.15f + shift, s * 0.16f, strokePaint)

            // Ulkoliekki
            fillPaint.color = accentColor
            tmpPath.reset()
            tmpPath.moveTo(s * 0.04f, -s * (0.28f + 0.025f * pulse))
            tmpPath.quadTo(s * 0.26f, -s * 0.04f, s * 0.20f, s * 0.16f)
            tmpPath.quadTo(s * 0.06f, s * 0.29f, -s * 0.10f, s * 0.18f)
            tmpPath.quadTo(-s * 0.18f, s * 0.02f, -s * 0.05f, -s * 0.12f)
            tmpPath.quadTo(0f, -s * 0.04f, s * 0.04f, -s * (0.28f + 0.025f * pulse))
            tmpPath.close()
            c.drawPath(tmpPath, fillPaint)

            // Sisäliekki
            fillPaint.color = warnColor
            tmpPath.reset()
            tmpPath.moveTo(s * 0.04f, -s * 0.08f)
            tmpPath.quadTo(s * 0.14f, s * 0.06f, s * 0.09f, s * 0.17f)
            tmpPath.quadTo(s * 0.02f, s * 0.22f, -s * 0.04f, s * 0.15f)
            tmpPath.quadTo(-s * 0.06f, s * 0.04f, s * 0.04f, -s * 0.08f)
            tmpPath.close()
            c.drawPath(tmpPath, fillPaint)
        }

        private fun drawHourglass(c: Canvas, s: Float, pulse: Float) {
            strokePaint.pathEffect = null
            strokePaint.color = accentColor
            strokePaint.strokeWidth = s * 0.044f
            // Ylä- ja alapalkki
            c.drawLine(-s * 0.18f, -s * 0.25f, s * 0.18f, -s * 0.25f, strokePaint)
            c.drawLine(-s * 0.18f, s * 0.25f, s * 0.18f, s * 0.25f, strokePaint)

            // Lasikupit
            strokePaint.strokeWidth = s * 0.034f
            tmpPath.reset()
            tmpPath.moveTo(-s * 0.15f, -s * 0.24f)
            tmpPath.lineTo(s * 0.15f, -s * 0.24f)
            tmpPath.lineTo(0f, 0f)
            tmpPath.close()
            c.drawPath(tmpPath, strokePaint)

            tmpPath.reset()
            tmpPath.moveTo(-s * 0.15f, s * 0.24f)
            tmpPath.lineTo(s * 0.15f, s * 0.24f)
            tmpPath.lineTo(0f, 0f)
            tmpPath.close()
            c.drawPath(tmpPath, strokePaint)

            // Animoitu hiekka (yläosa pienenee, alaosa kasvaa)
            val sandLvl = if (animateEnabled) (0.25f + 0.55f * pulse) else 0.55f
            fillPaint.color = warnColor
            val topSpan = s * 0.11f * (1f - sandLvl * 0.55f)
            tmpPath.reset()
            tmpPath.moveTo(-topSpan, -s * 0.14f)
            tmpPath.lineTo(topSpan, -s * 0.14f)
            tmpPath.lineTo(0f, -s * 0.03f)
            tmpPath.close()
            c.drawPath(tmpPath, fillPaint)

            val botH = s * (0.08f + 0.09f * sandLvl)
            tmpPath.reset()
            tmpPath.moveTo(-s * 0.12f, s * 0.22f)
            tmpPath.lineTo(s * 0.12f, s * 0.22f)
            tmpPath.lineTo(0f, s * 0.22f - botH)
            tmpPath.close()
            c.drawPath(tmpPath, fillPaint)

            // Valuva hiekkavana
            strokePaint.color = warnColor
            strokePaint.strokeWidth = s * 0.024f
            c.drawLine(0f, 0f, 0f, s * 0.14f, strokePaint)
        }

        private fun drawRoadHorizon(c: Canvas, s: Float, pulse: Float) {
            // Horisontin aurinko
            fillPaint.color = ColorUtils.setAlphaComponent(warnColor, (150 + 95 * pulse).toInt().coerceIn(0, 255))
            c.drawCircle(0f, -s * 0.12f, s * (0.11f + 0.015f * pulse), fillPaint)

            // Perspektiivitie
            fillPaint.color = accentColor
            tmpPath.reset()
            tmpPath.moveTo(-s * 0.06f, -s * 0.05f)
            tmpPath.lineTo(s * 0.06f, -s * 0.05f)
            tmpPath.lineTo(s * 0.26f, s * 0.25f)
            tmpPath.lineTo(-s * 0.26f, s * 0.25f)
            tmpPath.close()
            c.drawPath(tmpPath, fillPaint)

            // Liikkuvat keskiviivat
            strokePaint.pathEffect = null
            strokePaint.color = cardColor
            strokePaint.strokeWidth = s * 0.032f
            val scroll = if (animateEnabled) phase else 0.3f
            for (k in 0..2) {
                val t = ((k / 3f) + scroll) % 1f
                val y1 = -s * 0.03f + t * s * 0.24f
                val len = s * (0.025f + t * 0.045f)
                c.drawLine(0f, y1, 0f, (y1 + len).coerceAtMost(s * 0.23f), strokePaint)
            }
        }

        private fun drawSailboat(c: Canvas, s: Float, pulse: Float) {
            val tilt = if (animateEnabled) sin(phase * 2.0 * PI).toFloat() * 5.5f else 0f
            c.save()
            c.rotate(tilt)
            // Pääpurje
            fillPaint.color = accentColor
            tmpPath.reset()
            tmpPath.moveTo(0f, -s * 0.27f)
            tmpPath.lineTo(s * 0.20f, s * 0.06f)
            tmpPath.lineTo(0f, s * 0.06f)
            tmpPath.close()
            c.drawPath(tmpPath, fillPaint)

            // Keulapurje
            fillPaint.color = ColorUtils.setAlphaComponent(warnColor, 220)
            tmpPath.reset()
            tmpPath.moveTo(-s * 0.03f, -s * 0.21f)
            tmpPath.lineTo(-s * 0.18f, s * 0.05f)
            tmpPath.lineTo(-s * 0.03f, s * 0.05f)
            tmpPath.close()
            c.drawPath(tmpPath, fillPaint)

            // Runko
            fillPaint.color = primaryColor
            tmpPath.reset()
            tmpPath.moveTo(-s * 0.22f, s * 0.10f)
            tmpPath.lineTo(s * 0.23f, s * 0.10f)
            tmpPath.lineTo(s * 0.14f, s * 0.20f)
            tmpPath.lineTo(-s * 0.15f, s * 0.20f)
            tmpPath.close()
            c.drawPath(tmpPath, fillPaint)
            c.restore()

            // Aalto alla
            strokePaint.pathEffect = null
            strokePaint.color = ColorUtils.setAlphaComponent(accentColor, (140 + 90 * pulse).toInt().coerceIn(0, 255))
            strokePaint.strokeWidth = s * 0.034f
            tmpPath.reset()
            tmpPath.moveTo(-s * 0.25f, s * 0.24f)
            tmpPath.quadTo(-s * 0.12f, s * 0.19f, 0f, s * 0.24f)
            tmpPath.quadTo(s * 0.12f, s * 0.29f, s * 0.25f, s * 0.24f)
            c.drawPath(tmpPath, strokePaint)
        }

        private fun drawMysteryEmblem(c: Canvas, s: Float, pulse: Float) {
            val orbitR = s * 0.27f
            c.save()
            if (animateEnabled) c.rotate(phase * 360f)
            strokePaint.color = ColorUtils.setAlphaComponent(accentColor, 145)
            strokePaint.strokeWidth = s * 0.028f
            strokePaint.pathEffect = dashEffect
            c.drawCircle(0f, 0f, orbitR, strokePaint)
            strokePaint.pathEffect = null

            // Kiertävät tähdet kehällä
            drawTinyStar(c, 0f, -orbitR, s * 0.055f, warnColor)
            fillPaint.color = accentColor
            c.drawCircle(orbitR * 0.86f, orbitR * 0.50f, s * 0.032f, fillPaint)
            c.drawCircle(-orbitR * 0.86f, orbitR * 0.50f, s * 0.028f, fillPaint)
            c.restore()

            // Sykkivä "?" keskellä
            textPaint.color = ColorUtils.setAlphaComponent(primaryColor, (190 + 65 * pulse).toInt().coerceIn(0, 255))
            textPaint.textSize = s * (0.36f + 0.025f * pulse)
            val fm = textPaint.fontMetrics
            val ty = -(fm.ascent + fm.descent) * 0.5f
            c.drawText("?", 0f, ty, textPaint)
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
     * Animoitu 3-tasoinen vektorikartta (Suomi / Eurooppa / Maailma), joka piirtää kaarevan
     * reitin dynaamisesta lähtökaupungista kohdekaupunkiin.
     */
    private class CommuteMapView(
        context: Context,
        private val route: CommuteRouteSelection,
        private val en: Boolean,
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

        private val mapPaths: List<Path> = mapPolygonsForScope(route.scope).map { Path() }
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
            val aspect = mapAspectForScope(route.scope)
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

            val polys = mapPolygonsForScope(route.scope)
            for (i in polys.indices) {
                buildPolygonPath(polys[i], mapPaths[i])
            }

            val sx = toX(route.originNx)
            val sy = toY(route.originNy)
            val ex = toX(route.targetNx)
            val ey = toY(route.targetNy)
            val midX = (sx + ex) / 2f
            val midY = (sy + ey) / 2f
            val dx = ex - sx
            val dy = ey - sy
            val dist = kotlin.math.hypot(dx.toDouble(), dy.toDouble()).toFloat()
            val bend = (dist * 0.22f).coerceIn(UiStyleHelper.dpF(context, 6f), UiStyleHelper.dpF(context, 26f))
            val ctrlX: Float
            val ctrlY: Float
            if (route.scope == CommuteMapScope.WORLD) {
                ctrlX = midX
                ctrlY = (midY - bend * 0.85f).coerceAtLeast(padTop * 0.5f)
            } else {
                val curveDir = if (route.targetNx >= route.originNx) -1f else 1f
                ctrlX = midX + curveDir * bend
                ctrlY = midY
            }

            fullRoutePath.reset()
            fullRoutePath.moveTo(sx, sy)
            fullRoutePath.quadTo(ctrlX, ctrlY, ex, ey)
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

            for (p in mapPaths) {
                canvas.drawPath(p, mapFillPaint)
                canvas.drawPath(p, mapStrokePaint)
            }

            val sx = toX(route.originNx)
            val sy = toY(route.originNy)
            val ex = toX(route.targetNx)
            val ey = toY(route.targetNy)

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

            // Kaupunkien nimet ilman leikkautumista tai päällekkäisyyttä
            val padLabel = UiStyleHelper.dpF(context, 5f)
            val minY = UiStyleHelper.dpF(context, 12f)
            val maxY = height - UiStyleHelper.dpF(context, 4f)
            val targetName = route.target.displayName(en)
            val targetW = labelPaint.measureText(targetName)
            val targetX = (ex - targetW / 2f).coerceIn(padLabel, (width - padLabel - targetW).coerceAtLeast(padLabel))
            val targetBelow = ey < sy && route.targetNy < 0.16f || (ey >= sy && route.targetNy < 0.86f)
            val targetY = if (targetBelow) {
                (ey + UiStyleHelper.dpF(context, 12f)).coerceAtMost(maxY)
            } else {
                (ey - UiStyleHelper.dpF(context, 6f)).coerceAtLeast(minY)
            }
            canvas.drawText(targetName, targetX, targetY, labelPaint)

            val originName = route.origin.displayName(en)
            val origW = startLabelPaint.measureText(originName)
            val origBelow = sy >= ey
            var origY = if (origBelow) {
                (sy + UiStyleHelper.dpF(context, 11f)).coerceAtMost(maxY)
            } else {
                (sy - UiStyleHelper.dpF(context, 6f)).coerceAtLeast(minY)
            }
            val origX = if (abs(origY - targetY) < UiStyleHelper.dpF(context, 11f)) {
                if (sx <= ex) {
                    (sx - origW - UiStyleHelper.dpF(context, 4f)).coerceAtLeast(padLabel)
                } else {
                    (sx + UiStyleHelper.dpF(context, 4f)).coerceAtMost((width - padLabel - origW).coerceAtLeast(padLabel))
                }
            } else {
                (sx - origW / 2f).coerceIn(padLabel, (width - padLabel - origW).coerceAtLeast(padLabel))
            }
            if (abs(origY - targetY) < UiStyleHelper.dpF(context, 10f) && abs(origX - targetX) < maxOf(origW, targetW)) {
                origY = if (sy >= ey) {
                    (sy + UiStyleHelper.dpF(context, 12f)).coerceAtMost(maxY)
                } else {
                    (sy - UiStyleHelper.dpF(context, 11f)).coerceAtLeast(minY)
                }
            }
            canvas.drawText(originName, origX, origY, startLabelPaint)
        }
    }
}
