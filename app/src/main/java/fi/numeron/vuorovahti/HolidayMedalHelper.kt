package fi.numeron.vuorovahti

import android.content.Context
import android.graphics.Typeface
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.animation.DecelerateInterpolator
import android.widget.LinearLayout
import android.widget.LinearLayout.HORIZONTAL
import android.widget.LinearLayout.LayoutParams
import android.widget.LinearLayout.VERTICAL
import android.widget.TextView
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.TemporalAdjusters
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong

/**
 * Pyhäpäiväputkien ja vuorotyön saavutusten mitalit vuosikoosteeseen,
 * viikkonäkymään ja kalenteriruudukkoon (piirtonäkymät eriytetty tiedostoon HolidayMedalViews.kt).
 */
object HolidayMedalHelper {

    private const val MAX_STREAK_LOOKBACK_YEARS = 30
    private const val MAX_YEAR_CACHE_SIZE = 24

    enum class HolidayKind {
        CHRISTMAS,
        MIDSUMMER,
        NEW_YEAR,
        EASTER,
        MAY_DAY,
        INDEPENDENCE,
        LEAP_DAY,
        GRAND_SLAM,
        DOUBLE,
        NIGHT_VETERAN,
        MARATHON_STREAK,
        SINGLE_OFF_GRIND,
        IRON_HEALTH,
        UNIT_NOMAD,
        RESCUE_ANGEL,
        ROAD_RUNNER,
        BETWEEN_HOLIDAYS,
        WEEKEND_WARRIOR,
        TIME_TRAVELER,
        DST_TIME_TRAVELER
    }

    enum class MedalTier(val level: Int) {
        BRONZE(1),
        SILVER(2),
        GOLD(3)
    }

    data class HolidayMedal(
        val kind: HolidayKind,
        val tier: MedalTier,
        val year: Int,
        val streakYears: Int,
        val startYear: Int,
        val metricValue: Int = 0
    )

    internal data class YearMedalSummary(
        val year: Int,
        val medals: List<HolidayMedal>,
        val dateMedals: Map<LocalDate, HolidayMedal>
    )

    private val cacheVersion = AtomicLong(1L)
    private val yearCache = ConcurrentHashMap<String, YearMedalSummary>()
    private val lastKnownYearCache = ConcurrentHashMap<String, YearMedalSummary>()

    val version: Long
        get() = cacheVersion.get()

    fun invalidateCache(clearFallback: Boolean = false) {
        cacheVersion.incrementAndGet()
        yearCache.clear()
        if (clearFallback) {
            lastKnownYearCache.clear()
        }
    }



    private fun midsummerDates(year: Int): Pair<LocalDate, LocalDate> {
        val day = LocalDate.of(year, 6, 20).with(TemporalAdjusters.nextOrSame(DayOfWeek.SATURDAY))
        return day.minusDays(1) to day
    }

    private fun easterDateSet(year: Int): Set<LocalDate> {
        val easter = FinnishHolidays.easterSunday(year)
        return setOf(
            easter.minusDays(2), // Pitkäperjantai
            easter.minusDays(1), // Lankalauantai
            easter,              // Pääsiäispäivä
            easter.plusDays(1)   // 2. pääsiäispäivä
        )
    }

    /**
     * Erittäin nopea esisuodatus: palauttaa true vain, jos päivämäärä kuuluu
     * johonkin kalenterissa näytettävään pyhä-/erikoismitali-ikkunaan.
     */
    fun isHolidayMedalCandidateDate(date: LocalDate): Boolean {
        val m = date.monthValue
        val d = date.dayOfMonth
        if (m == 12 && (d == 6 || d in 24..31)) return true
        if ((m == 3 || m == 10) && d in 24..30 && date.dayOfWeek == DayOfWeek.SATURDAY) return true
        if (m == 1 && d == 1) return true
        if (m == 2 && d == 29) return true
        if ((m == 4 && d == 30) || (m == 5 && d == 1)) return true
        if (m == 6 && d in 19..26) {
            val (eve, day) = midsummerDates(date.year)
            return date == eve || date == day
        }
        if (m == 3 || m == 4) {
            return date in easterDateSet(date.year)
        }
        return false
    }

    private fun loadMonthForMedals(
        context: Context,
        year: Int,
        month: Int,
        isDemo: Boolean,
        demoShifts: Lazy<List<WorkShift>>,
        fallbackShifts: Lazy<List<WorkShift>>
    ): MonthDisplayData? = YearDataLoader.loadMonth(
        context = context,
        year = year,
        month = month,
        isDemo = isDemo,
        demoShifts = demoShifts,
        fallbackShifts = fallbackShifts
    )

    /**
     * Tarkistaa, oliko käyttäjä töissä ko. pyhäikkunassa vuonna [year].
     * Palauttaa null, jos kyseisen pyhän kuukaudelta ei ole mitään paikallista dataa
     * (jolloin putki katkeaa rehellisesti ilman arvailua).
     */
    private fun checkWorkedHoliday(
        year: Int,
        kind: HolidayKind,
        monthProvider: (Int, Int) -> MonthDisplayData?
    ): Boolean? {
        fun getMonth(y: Int, m: Int): MonthDisplayData? = monthProvider(y, m)

        fun hasOvernightInto(md: MonthDisplayData?, prevDate: LocalDate): Boolean {
            val shifts = md?.days?.get(prevDate)?.shifts ?: return false
            return shifts.any { ShiftDomainUtils.isOvernightShift(it) }
        }

        fun hasEveEveningOrNight(md: MonthDisplayData?, eveDate: LocalDate): Boolean {
            val shifts = md?.days?.get(eveDate)?.shifts ?: return false
            return shifts.any { ShiftDomainUtils.isOvernightShift(it) || it.endMinutes >= 18 * 60 }
        }

        return when (kind) {
            HolidayKind.CHRISTMAS -> {
                val dec = getMonth(year, 12) ?: return null
                if (dec.days.isEmpty()) return null
                dec.days[LocalDate.of(year, 12, 24)]?.shifts?.isNotEmpty() == true ||
                    dec.days[LocalDate.of(year, 12, 25)]?.shifts?.isNotEmpty() == true ||
                    dec.days[LocalDate.of(year, 12, 26)]?.shifts?.isNotEmpty() == true ||
                    hasOvernightInto(dec, LocalDate.of(year, 12, 23))
            }
            HolidayKind.MIDSUMMER -> {
                val jun = getMonth(year, 6) ?: return null
                if (jun.days.isEmpty()) return null
                val (eve, day) = midsummerDates(year)
                jun.days[eve]?.shifts?.isNotEmpty() == true ||
                    jun.days[day]?.shifts?.isNotEmpty() == true ||
                    hasOvernightInto(jun, eve.minusDays(1))
            }
            HolidayKind.NEW_YEAR -> {
                val jan = getMonth(year, 1)
                val prevDec = getMonth(year - 1, 12)
                if ((jan == null || jan.days.isEmpty()) && (prevDec == null || prevDec.days.isEmpty())) {
                    return null
                }
                val jan1Worked = jan?.days?.get(LocalDate.of(year, 1, 1))?.shifts?.isNotEmpty() == true
                jan1Worked || hasEveEveningOrNight(prevDec, LocalDate.of(year - 1, 12, 31))
            }
            HolidayKind.EASTER -> {
                val dates = easterDateSet(year)
                val neededMonths = dates.map { it.monthValue }.distinct()
                val loaded = neededMonths.mapNotNull { getMonth(year, it) }.filter { it.days.isNotEmpty() }
                if (loaded.isEmpty()) return null
                val anyDirect = dates.any { d ->
                    getMonth(year, d.monthValue)?.days?.get(d)?.shifts?.isNotEmpty() == true
                }
                if (anyDirect) return true
                val thu = FinnishHolidays.easterSunday(year).minusDays(3)
                hasOvernightInto(getMonth(thu.year, thu.monthValue), thu)
            }
            HolidayKind.MAY_DAY -> {
                val may = getMonth(year, 5)
                val apr = getMonth(year, 4)
                if ((may == null || may.days.isEmpty()) && (apr == null || apr.days.isEmpty())) {
                    return null
                }
                val may1Worked = may?.days?.get(LocalDate.of(year, 5, 1))?.shifts?.isNotEmpty() == true
                may1Worked || hasEveEveningOrNight(apr, LocalDate.of(year, 4, 30))
            }
            HolidayKind.INDEPENDENCE -> {
                val dec = getMonth(year, 12) ?: return null
                if (dec.days.isEmpty()) return null
                dec.days[LocalDate.of(year, 12, 6)]?.shifts?.isNotEmpty() == true ||
                    hasOvernightInto(dec, LocalDate.of(year, 12, 5))
            }
            HolidayKind.LEAP_DAY -> {
                if (!LocalDate.of(year, 1, 1).isLeapYear) return false
                val feb = getMonth(year, 2) ?: return null
                if (feb.days.isEmpty()) return null
                feb.days[LocalDate.of(year, 2, 29)]?.shifts?.isNotEmpty() == true ||
                    hasOvernightInto(feb, LocalDate.of(year, 2, 28))
            }
            else -> null
        }
    }

    private fun tierForStreak(streak: Int): MedalTier = when {
        streak >= 4 -> MedalTier.GOLD
        streak == 3 -> MedalTier.SILVER
        else -> MedalTier.BRONZE
    }

    internal fun tierForThresholds(value: Int, bronze: Int, silver: Int, gold: Int): MedalTier? = when {
        value >= gold -> MedalTier.GOLD
        value >= silver -> MedalTier.SILVER
        value >= bronze -> MedalTier.BRONZE
        else -> null
    }

    private fun computeYearSummary(context: Context, year: Int): YearMedalSummary {
        val isDemo = DemoModeHelper.isDemoEnabled(context)
        val today = LocalDate.now()
        val ver = cacheVersion.get()
        val dayScopeKey = if (year >= today.year) "|$today" else ""
        val cacheKey = "$year|$isDemo|$ver$dayScopeKey"
        yearCache[cacheKey]?.let { return it }

        val demoShifts = lazy { if (isDemo) DemoModeHelper.generateDemoWorkShifts(context) else emptyList() }
        val fallbackShifts = lazy { if (!isDemo) CalendarSyncHelper.loadCachedShifts(context).orEmpty() else emptyList() }
        val monthMemo = HashMap<Long, MonthDisplayData?>()

        fun getCachedMonth(y: Int, m: Int): MonthDisplayData? {
            val key = (y.toLong() shl 4) or m.toLong()
            return if (monthMemo.containsKey(key)) {
                monthMemo[key]
            } else {
                loadMonthForMedals(context, y, m, isDemo, demoShifts, fallbackShifts).also {
                    monthMemo[key] = it
                }
            }
        }

        val summary = evaluateHolidayYearSummary(year = year, maxDate = today) { y, m -> getCachedMonth(y, m) }
        if (yearCache.size >= MAX_YEAR_CACHE_SIZE) {
            yearCache.clear()
        }
        if (lastKnownYearCache.size >= MAX_YEAR_CACHE_SIZE) {
            lastKnownYearCache.clear()
        }
        yearCache[cacheKey] = summary
        lastKnownYearCache["$year|$isDemo"] = summary
        return summary
    }

    internal fun evaluateHolidayYearSummary(
        year: Int,
        zone: ZoneId = ZoneId.of("Europe/Helsinki"),
        maxDate: LocalDate? = null,
        monthProvider: (Int, Int) -> MonthDisplayData?
    ): YearMedalSummary {
        if (maxDate != null && year > maxDate.year) {
            return YearMedalSummary(year = year, medals = emptyList(), dateMedals = emptyMap())
        }
        val effectiveMonthProvider: (Int, Int) -> MonthDisplayData? = if (maxDate == null) {
            monthProvider
        } else {
            { y, m ->
                when {
                    y > maxDate.year || (y == maxDate.year && m > maxDate.monthValue) -> null
                    y == maxDate.year && m == maxDate.monthValue -> {
                        val raw = monthProvider(y, m)
                        if (raw == null) {
                            null
                        } else {
                            val filtered = raw.days.filterKeys { !it.isAfter(maxDate) }
                            if (filtered.isEmpty()) null else raw.copy(days = filtered)
                        }
                    }
                    else -> monthProvider(y, m)
                }
            }
        }
        fun getCachedMonth(y: Int, m: Int): MonthDisplayData? = effectiveMonthProvider(y, m)

        val earnedMedals = ArrayList<HolidayMedal>(9)
        val dateMedals = HashMap<LocalDate, HolidayMedal>()

        fun computeStreak(kind: HolidayKind): Int {
            val workedThisYear = checkWorkedHoliday(year, kind, effectiveMonthProvider)
            if (workedThisYear != true) return 0
            var streak = 1
            for (back in 1 until MAX_STREAK_LOOKBACK_YEARS) {
                val prevWorked = checkWorkedHoliday(year - back, kind, effectiveMonthProvider)
                if (prevWorked == true) {
                    streak++
                } else {
                    break
                }
            }
            return streak
        }

        val xmasStreak = computeStreak(HolidayKind.CHRISTMAS)
        val midStreak = computeStreak(HolidayKind.MIDSUMMER)
        val nyStreak = computeStreak(HolidayKind.NEW_YEAR)
        val easterStreak = computeStreak(HolidayKind.EASTER)
        val mayDayStreak = computeStreak(HolidayKind.MAY_DAY)
        val indepStreak = computeStreak(HolidayKind.INDEPENDENCE)
        val leapWorked = checkWorkedHoliday(year, HolidayKind.LEAP_DAY, effectiveMonthProvider) == true

        var grandSlamMedal: HolidayMedal? = null
        var doubleMedal: HolidayMedal? = null
        var xmasMedal: HolidayMedal? = null
        var midMedal: HolidayMedal? = null
        var nyMedal: HolidayMedal? = null
        var easterMedal: HolidayMedal? = null
        var mayDayMedal: HolidayMedal? = null
        var indepMedal: HolidayMedal? = null
        var leapMedal: HolidayMedal? = null

        if (xmasStreak >= 1 && midStreak >= 1 && nyStreak >= 1 && easterStreak >= 1) {
            grandSlamMedal = HolidayMedal(
                kind = HolidayKind.GRAND_SLAM,
                tier = MedalTier.GOLD,
                year = year,
                streakYears = 4,
                startYear = year
            )
            earnedMedals.add(grandSlamMedal)
        } else if (xmasStreak >= 1 && midStreak >= 1) {
            val doubleStreak = minOf(xmasStreak, midStreak)
            val doubleTier = when {
                doubleStreak >= 3 -> MedalTier.GOLD
                doubleStreak == 2 -> MedalTier.SILVER
                else -> MedalTier.BRONZE
            }
            doubleMedal = HolidayMedal(
                kind = HolidayKind.DOUBLE,
                tier = doubleTier,
                year = year,
                streakYears = doubleStreak,
                startYear = year - doubleStreak + 1
            )
            earnedMedals.add(doubleMedal)
        }

        if (xmasStreak >= 2) {
            xmasMedal = HolidayMedal(
                kind = HolidayKind.CHRISTMAS,
                tier = tierForStreak(xmasStreak),
                year = year,
                streakYears = xmasStreak,
                startYear = year - xmasStreak + 1
            )
            earnedMedals.add(xmasMedal)
        }
        if (midStreak >= 2) {
            midMedal = HolidayMedal(
                kind = HolidayKind.MIDSUMMER,
                tier = tierForStreak(midStreak),
                year = year,
                streakYears = midStreak,
                startYear = year - midStreak + 1
            )
            earnedMedals.add(midMedal)
        }
        if (nyStreak >= 2) {
            nyMedal = HolidayMedal(
                kind = HolidayKind.NEW_YEAR,
                tier = tierForStreak(nyStreak),
                year = year,
                streakYears = nyStreak,
                startYear = year - nyStreak + 1
            )
            earnedMedals.add(nyMedal)
        }
        if (easterStreak >= 2) {
            easterMedal = HolidayMedal(
                kind = HolidayKind.EASTER,
                tier = tierForStreak(easterStreak),
                year = year,
                streakYears = easterStreak,
                startYear = year - easterStreak + 1
            )
            earnedMedals.add(easterMedal)
        }
        if (mayDayStreak >= 2) {
            mayDayMedal = HolidayMedal(
                kind = HolidayKind.MAY_DAY,
                tier = tierForStreak(mayDayStreak),
                year = year,
                streakYears = mayDayStreak,
                startYear = year - mayDayStreak + 1
            )
            earnedMedals.add(mayDayMedal)
        }
        if (indepStreak >= 2) {
            indepMedal = HolidayMedal(
                kind = HolidayKind.INDEPENDENCE,
                tier = tierForStreak(indepStreak),
                year = year,
                streakYears = indepStreak,
                startYear = year - indepStreak + 1
            )
            earnedMedals.add(indepMedal)
        }
        if (leapWorked) {
            leapMedal = HolidayMedal(
                kind = HolidayKind.LEAP_DAY,
                tier = MedalTier.GOLD,
                year = year,
                streakYears = 1,
                startYear = year
            )
            earnedMedals.add(leapMedal)
        }

        // Liitetään päiväkohtaiset mitalit kalenteria ja viikkonäkymää varten
        val majorFallback = grandSlamMedal ?: doubleMedal
        val effXmas = xmasMedal ?: majorFallback
        if (effXmas != null) {
            for (dNum in 24..26) {
                dateMedals[LocalDate.of(year, 12, dNum)] = effXmas
            }
        }
        val effMid = midMedal ?: majorFallback
        if (effMid != null) {
            val (eve, day) = midsummerDates(year)
            dateMedals[eve] = effMid
            dateMedals[day] = effMid
        }
        val effNy = nyMedal ?: grandSlamMedal
        if (effNy != null) {
            dateMedals[LocalDate.of(year, 1, 1)] = effNy
        }
        // 31.12. saa uudenvuoden putkimitalin vain, jos ilta-/yövuoro osui aatolle
        val dec31 = LocalDate.of(year, 12, 31)
        val dec31HasEve = getCachedMonth(year, 12)?.days?.get(dec31)?.shifts?.any {
            ShiftDomainUtils.isOvernightShift(it) || it.endMinutes >= 18 * 60
        } == true
        if (dec31HasEve) {
            val nextYearNyStreak = if (checkWorkedHoliday(year + 1, HolidayKind.NEW_YEAR, effectiveMonthProvider) == true) {
                var s = 1
                for (back in 1 until MAX_STREAK_LOOKBACK_YEARS) {
                    if (checkWorkedHoliday(year + 1 - back, HolidayKind.NEW_YEAR, effectiveMonthProvider) == true) {
                        s++
                    } else {
                        break
                    }
                }
                s
            } else {
                0
            }
            if (nextYearNyStreak >= 2) {
                dateMedals[dec31] = HolidayMedal(
                    kind = HolidayKind.NEW_YEAR,
                    tier = tierForStreak(nextYearNyStreak),
                    year = year + 1,
                    streakYears = nextYearNyStreak,
                    startYear = (year + 1) - nextYearNyStreak + 1
                )
            } else if (nextYearNyStreak == 1) {
                val nextY = year + 1
                val nextYearGrandSlam =
                    checkWorkedHoliday(nextY, HolidayKind.CHRISTMAS, effectiveMonthProvider) == true &&
                        checkWorkedHoliday(nextY, HolidayKind.MIDSUMMER, effectiveMonthProvider) == true &&
                        checkWorkedHoliday(nextY, HolidayKind.EASTER, effectiveMonthProvider) == true
                if (nextYearGrandSlam) {
                    dateMedals[dec31] = HolidayMedal(
                        kind = HolidayKind.GRAND_SLAM,
                        tier = MedalTier.GOLD,
                        year = nextY,
                        streakYears = 4,
                        startYear = nextY
                    )
                }
            }
        }
        val effEaster = easterMedal ?: grandSlamMedal
        if (effEaster != null) {
            for (d in easterDateSet(year)) {
                dateMedals[d] = effEaster
            }
        }
        if (mayDayMedal != null) {
            dateMedals[LocalDate.of(year, 5, 1)] = mayDayMedal
            val apr30 = LocalDate.of(year, 4, 30)
            val apr30HasEve = getCachedMonth(year, 4)?.days?.get(apr30)?.shifts?.any {
                ShiftDomainUtils.isOvernightShift(it) || it.endMinutes >= 18 * 60
            } == true
            if (apr30HasEve) {
                dateMedals[apr30] = mayDayMedal
            }
        }
        if (indepMedal != null) {
            dateMedals[LocalDate.of(year, 12, 6)] = indepMedal
        }
        if (leapMedal != null && LocalDate.of(year, 1, 1).isLeapYear) {
            dateMedals[LocalDate.of(year, 2, 29)] = leapMedal
        }

        // Välipäivien selviytyjä (27.–30.12., >= 2 työpäivää, ei vuosilomaa välipäivinä)
        val decForExtra = getCachedMonth(year, 12)
        if (decForExtra != null && decForExtra.days.isNotEmpty()) {
            var hasVacInBetween = false
            val workedBetweenDates = ArrayList<LocalDate>(4)
            for (dNum in 27..30) {
                val d = LocalDate.of(year, 12, dNum)
                val day = decForExtra.days[d]
                if (day != null && day.absences.any { it.kind == "vacation" }) {
                    hasVacInBetween = true
                    break
                }
                val directWorked = day?.shifts?.isNotEmpty() == true
                val overnightInto27 = dNum == 27 &&
                    decForExtra.days[LocalDate.of(year, 12, 26)]?.shifts?.any { ShiftDomainUtils.isOvernightShift(it) } == true
                if (directWorked || overnightInto27) {
                    workedBetweenDates.add(d)
                }
            }
            val betweenTier = if (!hasVacInBetween) {
                tierForThresholds(workedBetweenDates.size, bronze = 2, silver = 3, gold = 4)
            } else {
                null
            }
            if (betweenTier != null) {
                val tier = betweenTier
                val betweenMedal = HolidayMedal(
                    kind = HolidayKind.BETWEEN_HOLIDAYS,
                    tier = tier,
                    year = year,
                    streakYears = 0,
                    startYear = year,
                    metricValue = workedBetweenDates.size
                )
                earnedMedals.add(betweenMedal)
                for (d in workedBetweenDates) {
                    dateMedals.putIfAbsent(d, betweenMedal)
                }
            }

            // Aikamatkaaja (yövuoro 31.12. -> 1.1.)
            val dec31Overnight = decForExtra.days[dec31]?.shifts?.any { ShiftDomainUtils.isOvernightShift(it) } == true
            if (dec31Overnight) {
                val timeMedal = HolidayMedal(
                    kind = HolidayKind.TIME_TRAVELER,
                    tier = MedalTier.GOLD,
                    year = year,
                    streakYears = 0,
                    startYear = year,
                    metricValue = 1
                )
                earnedMedals.add(timeMedal)
                dateMedals.putIfAbsent(dec31, timeMedal)
            }
        }

        // Viikonloppusoturi (peräkkäiset työviikonloput vuoden aikana)
        var sat = LocalDate.of(year, 1, 1).with(TemporalAdjusters.nextOrSame(DayOfWeek.SATURDAY))
        var curWkndStreak = 0
        var bestWkndStreak = 0
        while (sat.year == year && (maxDate == null || !sat.isAfter(maxDate))) {
            val sun = sat.plusDays(1)
            val fri = sat.minusDays(1)
            val satMd = getCachedMonth(sat.year, sat.monthValue)?.takeIf { it.days.isNotEmpty() }
            val sunMd = if (sun.year == year) getCachedMonth(sun.year, sun.monthValue)?.takeIf { it.days.isNotEmpty() } else null
            if (satMd == null && sunMd == null) {
                curWkndStreak = 0
            } else {
                val friMd = getCachedMonth(fri.year, fri.monthValue)
                val workedSat = satMd?.days?.get(sat)?.shifts?.isNotEmpty() == true
                val workedSun = sunMd?.days?.get(sun)?.shifts?.isNotEmpty() == true
                val workedFriNight = friMd?.days?.get(fri)?.shifts?.any { ShiftDomainUtils.isOvernightShift(it) } == true
                if (workedSat || workedSun || workedFriNight) {
                    curWkndStreak++
                    if (curWkndStreak > bestWkndStreak) bestWkndStreak = curWkndStreak
                } else {
                    curWkndStreak = 0
                }
            }
            sat = sat.plusWeeks(1)
        }
        tierForThresholds(bestWkndStreak, bronze = 3, silver = 4, gold = 5)?.let { tier ->
            earnedMedals.add(
                HolidayMedal(
                    kind = HolidayKind.WEEKEND_WARRIOR,
                    tier = tier,
                    year = year,
                    streakYears = 0,
                    startYear = year,
                    metricValue = bestWkndStreak
                )
            )
        }

        // Kellonsiirtomatkaaja (yövuoro kellojen siirtoyönä)
        val dstDates = LinkedHashSet<LocalDate>()
        for (m in 1..12) {
            val md = getCachedMonth(year, m) ?: continue
            for ((date, day) in md.days) {
                if (date.year != year || day.shifts.isEmpty()) continue
                val crossesDst = day.shifts.any { sh ->
                    if (!ShiftDomainUtils.isOvernightShift(sh)) return@any false
                    val (sZdt, eZdt) = ShiftDomainUtils.resolveShiftZonedBounds(date, sh.startMinutes, sh.endMinutes, zone)
                    sZdt.offset != eZdt.offset
                }
                if (crossesDst) {
                    dstDates.add(date)
                }
            }
        }
        if (dstDates.isNotEmpty()) {
            val dstMedal = HolidayMedal(
                kind = HolidayKind.DST_TIME_TRAVELER,
                tier = if (dstDates.size >= 2) MedalTier.GOLD else MedalTier.SILVER,
                year = year,
                streakYears = 0,
                startYear = year,
                metricValue = dstDates.size
            )
            earnedMedals.add(dstMedal)
            for (d in dstDates) {
                dateMedals.putIfAbsent(d, dstMedal)
            }
        }

        return YearMedalSummary(
            year = year,
            medals = earnedMedals,
            dateMedals = dateMedals
        )
    }

    /**
     * Laskee vuoden kaikki mitalit vuosikoosteeseen: pyhäpäiväputket, erikoispäivät
     * sekä vuorotyön saavutus- ja selviytymismitalit.
     */
    fun computeYearMedals(
        context: Context,
        year: Int,
        coveredMonths: Int = 0,
        nightCount: Int = 0,
        sickDays: Int = -1,
        unitsCount: Int = 0,
        longestWorkStreakDays: Int = 0,
        longestSingleOffStreakDays: Int = 0,
        compensationCount: Int = 0,
        commuteTotalKm: Double = 0.0
    ): List<HolidayMedal> {
        val result = ArrayList<HolidayMedal>(computeYearSummary(context, year).medals)

        // Vuorotyön saavutus- ja selviytymismitalit (näkyvät vuosikoosteessa)
        if (sickDays == 0 && coveredMonths >= 10) {
            result.add(
                HolidayMedal(
                    kind = HolidayKind.IRON_HEALTH,
                    tier = MedalTier.GOLD,
                    year = year,
                    streakYears = 0,
                    startYear = year,
                    metricValue = coveredMonths
                )
            )
        }
        tierForThresholds(nightCount, bronze = 20, silver = 40, gold = 60)?.let { tier ->
            result.add(
                HolidayMedal(
                    kind = HolidayKind.NIGHT_VETERAN,
                    tier = tier,
                    year = year,
                    streakYears = 0,
                    startYear = year,
                    metricValue = nightCount
                )
            )
        }
        tierForThresholds(longestWorkStreakDays, bronze = 6, silver = 7, gold = 8)?.let { tier ->
            result.add(
                HolidayMedal(
                    kind = HolidayKind.MARATHON_STREAK,
                    tier = tier,
                    year = year,
                    streakYears = 0,
                    startYear = year,
                    metricValue = longestWorkStreakDays
                )
            )
        }
        tierForThresholds(longestSingleOffStreakDays, bronze = 9, silver = 10, gold = 11)?.let { tier ->
            result.add(
                HolidayMedal(
                    kind = HolidayKind.SINGLE_OFF_GRIND,
                    tier = tier,
                    year = year,
                    streakYears = 0,
                    startYear = year,
                    metricValue = longestSingleOffStreakDays
                )
            )
        }
        tierForThresholds(unitsCount, bronze = 3, silver = 5, gold = 7)?.let { tier ->
            result.add(
                HolidayMedal(
                    kind = HolidayKind.UNIT_NOMAD,
                    tier = tier,
                    year = year,
                    streakYears = 0,
                    startYear = year,
                    metricValue = unitsCount
                )
            )
        }
        tierForThresholds(compensationCount, bronze = 3, silver = 6, gold = 10)?.let { tier ->
            result.add(
                HolidayMedal(
                    kind = HolidayKind.RESCUE_ANGEL,
                    tier = tier,
                    year = year,
                    streakYears = 0,
                    startYear = year,
                    metricValue = compensationCount
                )
            )
        }
        val kmInt = commuteTotalKm.toInt()
        tierForThresholds(kmInt, bronze = 2500, silver = 5000, gold = 10000)?.let { tier ->
            result.add(
                HolidayMedal(
                    kind = HolidayKind.ROAD_RUNNER,
                    tier = tier,
                    year = year,
                    streakYears = 0,
                    startYear = year,
                    metricValue = kmInt
                )
            )
        }

        return result.sortedWith(
            compareByDescending<HolidayMedal> { it.tier.level }
                .thenBy { it.kind.ordinal }
        )
    }

    fun preloadYears(context: Context, years: Collection<Int>) {
        for (y in years.distinct()) {
            computeYearSummary(context, y)
        }
    }

    /**
     * Lukee päivän mitalin vain muistivälimuistista (0 levylukua UI-säikeessä).
     * Käytetään kalenteriruudukossa sen jälkeen, kun `preloadYears` on ajettu taustalla.
     */
    fun getCachedMedalForDate(
        context: Context,
        date: LocalDate,
        hasWorkShift: Boolean
    ): HolidayMedal? {
        if (!hasWorkShift) return null
        if (!isHolidayMedalCandidateDate(date)) return null
        val isDemo = DemoModeHelper.isDemoEnabled(context)
        val cacheKey = "${date.year}|$isDemo|${cacheVersion.get()}"
        val summary = yearCache[cacheKey] ?: lastKnownYearCache["${date.year}|$isDemo"] ?: return null
        return summary.dateMedals[date]
    }

    fun medalTitle(context: Context, medal: HolidayMedal): String {
        val resId = when (medal.kind) {
            HolidayKind.CHRISTMAS -> when (medal.tier) {
                MedalTier.GOLD -> R.string.medal_xmas_gold
                MedalTier.SILVER -> R.string.medal_xmas_silver
                MedalTier.BRONZE -> R.string.medal_xmas_bronze
            }
            HolidayKind.MIDSUMMER -> when (medal.tier) {
                MedalTier.GOLD -> R.string.medal_midsummer_gold
                MedalTier.SILVER -> R.string.medal_midsummer_silver
                MedalTier.BRONZE -> R.string.medal_midsummer_bronze
            }
            HolidayKind.NEW_YEAR -> when (medal.tier) {
                MedalTier.GOLD -> R.string.medal_newyear_gold
                MedalTier.SILVER -> R.string.medal_newyear_silver
                MedalTier.BRONZE -> R.string.medal_newyear_bronze
            }
            HolidayKind.EASTER -> when (medal.tier) {
                MedalTier.GOLD -> R.string.medal_easter_gold
                MedalTier.SILVER -> R.string.medal_easter_silver
                MedalTier.BRONZE -> R.string.medal_easter_bronze
            }
            HolidayKind.MAY_DAY -> when (medal.tier) {
                MedalTier.GOLD -> R.string.medal_mayday_gold
                MedalTier.SILVER -> R.string.medal_mayday_silver
                MedalTier.BRONZE -> R.string.medal_mayday_bronze
            }
            HolidayKind.INDEPENDENCE -> when (medal.tier) {
                MedalTier.GOLD -> R.string.medal_indep_gold
                MedalTier.SILVER -> R.string.medal_indep_silver
                MedalTier.BRONZE -> R.string.medal_indep_bronze
            }
            HolidayKind.LEAP_DAY -> R.string.medal_leap_title
            HolidayKind.GRAND_SLAM -> R.string.medal_grand_slam_title
            HolidayKind.DOUBLE -> R.string.medal_double_title
            HolidayKind.NIGHT_VETERAN -> R.string.medal_night_vet_title
            HolidayKind.MARATHON_STREAK -> R.string.medal_marathon_title
            HolidayKind.SINGLE_OFF_GRIND -> R.string.medal_single_off_title
            HolidayKind.IRON_HEALTH -> R.string.medal_iron_health_title
            HolidayKind.UNIT_NOMAD -> R.string.medal_unit_nomad_title
            HolidayKind.RESCUE_ANGEL -> R.string.medal_rescue_angel_title
            HolidayKind.ROAD_RUNNER -> R.string.medal_road_runner_title
            HolidayKind.BETWEEN_HOLIDAYS -> R.string.medal_between_holidays_title
            HolidayKind.WEEKEND_WARRIOR -> R.string.medal_weekend_warrior_title
            HolidayKind.TIME_TRAVELER -> R.string.medal_time_traveler_title
            HolidayKind.DST_TIME_TRAVELER -> R.string.medal_dst_traveler_title
        }
        return DemoModeHelper.str(context, resId)
    }

    fun medalSubtitle(context: Context, medal: HolidayMedal): String {
        val range = "${medal.startYear}–${medal.year}"
        return when (medal.kind) {
            HolidayKind.CHRISTMAS -> DemoModeHelper.str(context, R.string.medal_xmas_sub, medal.streakYears, range)
            HolidayKind.MIDSUMMER -> DemoModeHelper.str(context, R.string.medal_midsummer_sub, medal.streakYears, range)
            HolidayKind.NEW_YEAR -> DemoModeHelper.str(context, R.string.medal_newyear_sub, medal.streakYears, range)
            HolidayKind.EASTER -> DemoModeHelper.str(context, R.string.medal_easter_sub, medal.streakYears, range)
            HolidayKind.MAY_DAY -> DemoModeHelper.str(context, R.string.medal_mayday_sub, medal.streakYears, range)
            HolidayKind.INDEPENDENCE -> DemoModeHelper.str(context, R.string.medal_indep_sub, medal.streakYears, range)
            HolidayKind.LEAP_DAY -> DemoModeHelper.str(context, R.string.medal_leap_sub, medal.year)
            HolidayKind.GRAND_SLAM -> DemoModeHelper.str(context, R.string.medal_grand_slam_sub, medal.year)
            HolidayKind.DOUBLE -> if (medal.streakYears >= 2) {
                DemoModeHelper.str(context, R.string.medal_double_streak_sub, medal.streakYears, range)
            } else {
                DemoModeHelper.str(context, R.string.medal_double_sub, medal.year)
            }
            HolidayKind.NIGHT_VETERAN -> DemoModeHelper.str(context, R.string.medal_night_vet_sub, medal.metricValue)
            HolidayKind.MARATHON_STREAK -> DemoModeHelper.str(context, R.string.medal_marathon_sub, medal.metricValue)
            HolidayKind.SINGLE_OFF_GRIND -> DemoModeHelper.str(context, R.string.medal_single_off_sub, medal.metricValue)
            HolidayKind.IRON_HEALTH -> DemoModeHelper.str(context, R.string.medal_iron_health_sub, medal.metricValue)
            HolidayKind.UNIT_NOMAD -> DemoModeHelper.str(context, R.string.medal_unit_nomad_sub, medal.metricValue)
            HolidayKind.RESCUE_ANGEL -> DemoModeHelper.str(context, R.string.medal_rescue_angel_sub, medal.metricValue)
            HolidayKind.ROAD_RUNNER -> {
                val kmStr = String.format(Locale.US, "%,d", medal.metricValue).replace(",", " ")
                DemoModeHelper.str(context, R.string.medal_road_runner_sub, kmStr)
            }
            HolidayKind.BETWEEN_HOLIDAYS -> DemoModeHelper.str(context, R.string.medal_between_holidays_sub, medal.metricValue)
            HolidayKind.WEEKEND_WARRIOR -> DemoModeHelper.str(context, R.string.medal_weekend_warrior_sub, medal.metricValue)
            HolidayKind.TIME_TRAVELER -> DemoModeHelper.str(context, R.string.medal_time_traveler_sub, medal.year, medal.year + 1)
            HolidayKind.DST_TIME_TRAVELER -> if (medal.metricValue == 1) {
                DemoModeHelper.str(context, R.string.medal_dst_traveler_sub_one)
            } else {
                DemoModeHelper.str(context, R.string.medal_dst_traveler_sub, medal.metricValue)
            }
        }
    }

    fun tierLabel(context: Context, tier: MedalTier): String {
        val resId = when (tier) {
            MedalTier.GOLD -> R.string.medal_tier_gold
            MedalTier.SILVER -> R.string.medal_tier_silver
            MedalTier.BRONZE -> R.string.medal_tier_bronze
        }
        return DemoModeHelper.str(context, resId)
    }

    internal fun compactMedalBadgeText(medal: HolidayMedal): String = when (medal.kind) {
        HolidayKind.GRAND_SLAM -> "4/4"
        HolidayKind.DOUBLE -> if (medal.streakYears >= 2) "${medal.streakYears}" else "×2"
        HolidayKind.LEAP_DAY -> "29.2"
        HolidayKind.IRON_HEALTH -> "0"
        HolidayKind.ROAD_RUNNER -> "${medal.metricValue / 1000}k"
        HolidayKind.NIGHT_VETERAN,
        HolidayKind.MARATHON_STREAK,
        HolidayKind.SINGLE_OFF_GRIND,
        HolidayKind.UNIT_NOMAD,
        HolidayKind.RESCUE_ANGEL -> "${medal.metricValue}"
        else -> "${medal.streakYears}"
    }

    /**
     * Lisää Mitalit-kortin vuosikoosteen VUODEN NIPPELIT -osioon (profiilikortin alle).
     */
    fun appendYearMedalsCard(
        context: Context,
        parent: LinearLayout,
        medals: List<HolidayMedal>,
        animateEnabled: Boolean
    ) {
        if (medals.isEmpty()) return
        val altBg = UiStyleHelper.cardAltHex(context)
        val primaryColor = UiStyleHelper.parseColorCached(UiStyleHelper.textPrimaryHex(context))
        val secondaryColor = UiStyleHelper.parseColorCached(UiStyleHelper.textSecondaryHex(context))
        val hairlineColor = UiStyleHelper.parseColorCached(UiStyleHelper.hairlineHex(context))

        val topTier = medals.maxByOrNull { it.tier.level }?.tier ?: MedalTier.BRONZE
        val topMetalHex = UiStyleHelper.medalMetalHex(context, topTier.level)
        val (topPillBg, topPillBd, topPillFg) = UiStyleHelper.medalColors(context, topTier.level)

        val card = LinearLayout(context).apply {
            orientation = VERTICAL
            background = UiStyleHelper.cardCornerAccentBg(
                context = context,
                fillHex = altBg,
                radiusDp = 14f,
                accentHex = topMetalHex,
                strong = false
            )
            setPadding(context.dp(12), context.dp(10), context.dp(12), context.dp(10))
        }

        // Otsikkorivi + mitalimääräpilleri
        val headerRow = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, context.dp(6))
        }
        headerRow.addView(
            TextView(context).apply {
                text = DemoModeHelper.str(context, R.string.yearly_medals_kicker)
                setTextColor(UiStyleHelper.parseColorCached(topMetalHex))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
                setTypeface(typeface, Typeface.BOLD)
                isAllCaps = true
                letterSpacing = 0.06f
            },
            LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f)
        )
        headerRow.addView(
            TextView(context).apply {
                text = DemoModeHelper.str(context, R.string.yearly_medals_count_pill, medals.size)
                setTextColor(UiStyleHelper.parseColorCached(topPillFg))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f)
                setTypeface(typeface, Typeface.BOLD)
                background = UiStyleHelper.hairlineBg(context, topPillBg, 99f, topPillBd)
                setPadding(context.dp(7), context.dp(2), context.dp(7), context.dp(2))
                UiStyleHelper.applyTabularNums(this)
            }
        )
        card.addView(headerRow, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

        medals.forEachIndexed { idx, medal ->
            val (pillBg, pillBd, pillFg) = UiStyleHelper.medalColors(context, medal.tier.level)
            val row = LinearLayout(context).apply {
                orientation = HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, context.dp(4), 0, context.dp(4))
            }
            val medalView = HolidayMedalView(context, medal, animateEnabled, staggerIndex = idx)
            row.addView(
                medalView,
                LayoutParams(context.dp(42), context.dp(42)).apply { marginEnd = context.dp(10) }
            )

            val textCol = LinearLayout(context).apply { orientation = VERTICAL }
            val titleLine = LinearLayout(context).apply {
                orientation = HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            titleLine.addView(
                TextView(context).apply {
                    text = medalTitle(context, medal)
                    setTextColor(primaryColor)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
                    setTypeface(typeface, Typeface.BOLD)
                },
                LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = context.dp(6) }
            )
            titleLine.addView(
                TextView(context).apply {
                    text = tierLabel(context, medal.tier)
                    setTextColor(UiStyleHelper.parseColorCached(pillFg))
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f)
                    setTypeface(typeface, Typeface.BOLD)
                    background = UiStyleHelper.hairlineBg(context, pillBg, 99f, pillBd)
                    setPadding(context.dp(7), context.dp(2), context.dp(7), context.dp(2))
                }
            )
            textCol.addView(titleLine, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
            textCol.addView(
                TextView(context).apply {
                    text = medalSubtitle(context, medal)
                    setTextColor(secondaryColor)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.8f)
                    setPadding(0, context.dp(2), 0, 0)
                    UiStyleHelper.applyTabularNums(this)
                }
            )
            row.addView(textCol, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
            card.addView(row, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

            if (idx < medals.lastIndex) {
                card.addView(
                    View(context).apply { setBackgroundColor(hairlineColor) },
                    LayoutParams(LayoutParams.MATCH_PARENT, 1).apply {
                        topMargin = context.dp(4)
                        bottomMargin = context.dp(4)
                    }
                )
            }
        }

        parent.addView(
            card,
            LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { bottomMargin = context.dp(10) }
        )
        if (animateEnabled) {
            card.alpha = 0f
            card.translationY = UiStyleHelper.dpF(context, 8f)
            card.animate()
                .alpha(1f)
                .translationY(0f)
                .setStartDelay(45L)
                .setDuration(240L)
                .setInterpolator(DecelerateInterpolator())
                .start()
        }
    }

    /**
     * Kompakti mitalirivi viikkonäkymän päiväkorttiin (vektorimitali + otsikko + putki).
     */
    fun createWeekMedalRow(context: Context, medal: HolidayMedal): LinearLayout {
        val (bgHex, bdHex, fgHex) = UiStyleHelper.medalColors(context, medal.tier.level)
        val animEnabled = UiStyleHelper.areAnimationsEnabled(context)

        val box = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = UiStyleHelper.hairlineBg(context, bgHex, 9f, bdHex)
            setPadding(context.dp(8), context.dp(6), context.dp(10), context.dp(6))
        }
        box.addView(
            HolidayMedalView(context, medal, animEnabled),
            LayoutParams(context.dp(30), context.dp(30)).apply { marginEnd = context.dp(8) }
        )
        val textCol = LinearLayout(context).apply { orientation = VERTICAL }
        textCol.addView(
            TextView(context).apply {
                text = "${medalTitle(context, medal)} • ${tierLabel(context, medal.tier)}"
                setTextColor(UiStyleHelper.parseColorCached(fgHex))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                setTypeface(typeface, Typeface.BOLD)
            }
        )
        textCol.addView(
            TextView(context).apply {
                text = medalSubtitle(context, medal)
                setTextColor(UiStyleHelper.parseColorCached(fgHex))
                alpha = 0.85f
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                UiStyleHelper.applyTabularNums(this)
            }
        )
        box.addView(textCol, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
        return box
    }

    /**
     * Pieni 13×13 dp vektorimitalimerkki kalenteriruudukon päiväsolun yläreunaan.
     */
    fun createGridMedalBadge(context: Context, medal: HolidayMedal, contentAlpha: Float): View {
        return MiniMedalBadgeView(context, medal).apply {
            alpha = contentAlpha
            contentDescription = "${medalTitle(context, medal)}: ${medalSubtitle(context, medal)}"
        }
    }
}
