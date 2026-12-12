package fi.numeron.vuorovahti

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.animation.DecelerateInterpolator
import android.view.animation.LinearInterpolator
import android.widget.LinearLayout
import android.widget.LinearLayout.HORIZONTAL
import android.widget.LinearLayout.LayoutParams
import android.widget.LinearLayout.VERTICAL
import android.widget.TextView
import androidx.core.graphics.ColorUtils
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.temporal.TemporalAdjusters
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

/**
 * Pyhäpäiväputkien ja vuorotyön saavutusten mitalit sekä kunnianauhat vuosikoosteeseen,
 * viikkonäkymään ja kalenteriruudukkoon.
 *
 * Piirtää kevyet Canvas-vektorimitalit ja kunnianauharivistön (0 Kt kuvatiedostoja,
 * 100 % UiStyleHelper-teemavärit vaaleaan, tummaan ja AMOLED-teemaan).
 */
object HolidayMedalHelper {

    private const val MAX_STREAK_LOOKBACK_YEARS = 8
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
        QUICK_TURNAROUND,
        IRON_HEALTH,
        UNIT_NOMAD,
        RESCUE_ANGEL,
        ROAD_RUNNER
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

    private data class YearMedalSummary(
        val year: Int,
        val medals: List<HolidayMedal>,
        val dateMedals: Map<LocalDate, HolidayMedal>
    )

    private val cacheVersion = AtomicLong(1L)
    private val yearCache = ConcurrentHashMap<String, YearMedalSummary>()

    val version: Long
        get() = cacheVersion.get()

    fun invalidateCache() {
        cacheVersion.incrementAndGet()
        yearCache.clear()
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

    internal fun ribbonStyleKey(kind: HolidayKind): String = when (kind) {
        HolidayKind.INDEPENDENCE -> "independence"
        HolidayKind.CHRISTMAS -> "christmas"
        HolidayKind.MIDSUMMER -> "midsummer"
        HolidayKind.MAY_DAY -> "mayday"
        HolidayKind.GRAND_SLAM, HolidayKind.DOUBLE, HolidayKind.LEAP_DAY -> "royal"
        HolidayKind.NIGHT_VETERAN -> "night"
        HolidayKind.IRON_HEALTH -> "health"
        HolidayKind.MARATHON_STREAK, HolidayKind.QUICK_TURNAROUND -> "fire"
        else -> "default"
    }

    /**
     * Erittäin nopea esisuodatus: palauttaa true vain, jos päivämäärä kuuluu
     * johonkin kalenterissa näytettävään pyhä-/erikoismitali-ikkunaan.
     */
    fun isHolidayMedalCandidateDate(date: LocalDate): Boolean {
        val m = date.monthValue
        val d = date.dayOfMonth
        if (m == 12 && (d == 6 || d in 24..26 || d == 31)) return true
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
        context: Context,
        year: Int,
        kind: HolidayKind,
        isDemo: Boolean,
        demoShifts: Lazy<List<WorkShift>>,
        fallbackShifts: Lazy<List<WorkShift>>,
        monthMemo: HashMap<Long, MonthDisplayData?>
    ): Boolean? {
        fun getMonth(y: Int, m: Int): MonthDisplayData? {
            val key = (y.toLong() shl 4) or m.toLong()
            return if (monthMemo.containsKey(key)) {
                monthMemo[key]
            } else {
                loadMonthForMedals(context, y, m, isDemo, demoShifts, fallbackShifts).also {
                    monthMemo[key] = it
                }
            }
        }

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

    private fun tierForThresholds(value: Int, bronze: Int, silver: Int, gold: Int): MedalTier? = when {
        value >= gold -> MedalTier.GOLD
        value >= silver -> MedalTier.SILVER
        value >= bronze -> MedalTier.BRONZE
        else -> null
    }

    private fun computeYearSummary(context: Context, year: Int): YearMedalSummary {
        val isDemo = DemoModeHelper.isDemoEnabled(context)
        val ver = cacheVersion.get()
        val cacheKey = "$year|$isDemo|$ver"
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

        val earnedMedals = ArrayList<HolidayMedal>(9)
        val dateMedals = HashMap<LocalDate, HolidayMedal>()

        fun computeStreak(kind: HolidayKind): Int {
            val workedThisYear = checkWorkedHoliday(context, year, kind, isDemo, demoShifts, fallbackShifts, monthMemo)
            if (workedThisYear != true) return 0
            var streak = 1
            for (back in 1 until MAX_STREAK_LOOKBACK_YEARS) {
                val prevWorked = checkWorkedHoliday(context, year - back, kind, isDemo, demoShifts, fallbackShifts, monthMemo)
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
        val leapWorked = checkWorkedHoliday(context, year, HolidayKind.LEAP_DAY, isDemo, demoShifts, fallbackShifts, monthMemo) == true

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
            val nextYearNyStreak = if (checkWorkedHoliday(context, year + 1, HolidayKind.NEW_YEAR, isDemo, demoShifts, fallbackShifts, monthMemo) == true) {
                var s = 1
                for (back in 1 until MAX_STREAK_LOOKBACK_YEARS) {
                    if (checkWorkedHoliday(context, year + 1 - back, HolidayKind.NEW_YEAR, isDemo, demoShifts, fallbackShifts, monthMemo) == true) {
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
                    checkWorkedHoliday(context, nextY, HolidayKind.CHRISTMAS, isDemo, demoShifts, fallbackShifts, monthMemo) == true &&
                        checkWorkedHoliday(context, nextY, HolidayKind.MIDSUMMER, isDemo, demoShifts, fallbackShifts, monthMemo) == true &&
                        checkWorkedHoliday(context, nextY, HolidayKind.EASTER, isDemo, demoShifts, fallbackShifts, monthMemo) == true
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

        val summary = YearMedalSummary(
            year = year,
            medals = earnedMedals,
            dateMedals = dateMedals
        )
        if (yearCache.size >= MAX_YEAR_CACHE_SIZE) {
            yearCache.clear()
        }
        yearCache[cacheKey] = summary
        return summary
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
        shortRestCount: Int = 0,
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
        tierForThresholds(shortRestCount, bronze = 5, silver = 10, gold = 15)?.let { tier ->
            result.add(
                HolidayMedal(
                    kind = HolidayKind.QUICK_TURNAROUND,
                    tier = tier,
                    year = year,
                    streakYears = 0,
                    startYear = year,
                    metricValue = shortRestCount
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
        val summary = yearCache[cacheKey] ?: return null
        return summary.dateMedals[date]
    }

    fun getMedalForDate(
        context: Context,
        date: LocalDate,
        hasWorkShift: Boolean
    ): HolidayMedal? {
        if (!hasWorkShift) return null
        if (!isHolidayMedalCandidateDate(date)) return null
        return computeYearSummary(context, date.year).dateMedals[date]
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
            HolidayKind.QUICK_TURNAROUND -> R.string.medal_turnaround_title
            HolidayKind.IRON_HEALTH -> R.string.medal_iron_health_title
            HolidayKind.UNIT_NOMAD -> R.string.medal_unit_nomad_title
            HolidayKind.RESCUE_ANGEL -> R.string.medal_rescue_angel_title
            HolidayKind.ROAD_RUNNER -> R.string.medal_road_runner_title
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
            HolidayKind.QUICK_TURNAROUND -> DemoModeHelper.str(context, R.string.medal_turnaround_sub, medal.metricValue)
            HolidayKind.IRON_HEALTH -> DemoModeHelper.str(context, R.string.medal_iron_health_sub, medal.metricValue)
            HolidayKind.UNIT_NOMAD -> DemoModeHelper.str(context, R.string.medal_unit_nomad_sub, medal.metricValue)
            HolidayKind.RESCUE_ANGEL -> DemoModeHelper.str(context, R.string.medal_rescue_angel_sub, medal.metricValue)
            HolidayKind.ROAD_RUNNER -> {
                val kmStr = String.format(Locale.US, "%,d", medal.metricValue).replace(",", " ")
                DemoModeHelper.str(context, R.string.medal_road_runner_sub, kmStr)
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

    private fun compactMedalBadgeText(medal: HolidayMedal): String = when (medal.kind) {
        HolidayKind.GRAND_SLAM -> "4/4"
        HolidayKind.DOUBLE -> if (medal.streakYears >= 2) "${medal.streakYears}" else "×2"
        HolidayKind.LEAP_DAY -> "29.2"
        HolidayKind.IRON_HEALTH -> "0"
        HolidayKind.ROAD_RUNNER -> "${medal.metricValue / 1000}k"
        HolidayKind.NIGHT_VETERAN,
        HolidayKind.MARATHON_STREAK,
        HolidayKind.QUICK_TURNAROUND,
        HolidayKind.UNIT_NOMAD,
        HolidayKind.RESCUE_ANGEL -> "${medal.metricValue}"
        else -> "${medal.streakYears}"
    }

    /**
     * Lisää komean Mitalit & kunnianauhat -kortin vuosikoosteen VUODEN NIPPELIT -osioon (profiilikortin alle).
     */
    /**
     * Muodostaa kaikki mitalityypit ja -tasot kehitysgalleriaa varten täsmälleen
     * samoilla tietorakenteilla ja esitystavoilla kuin vuosikoosteessa.
     */
    internal fun buildAllPreviewMedals(
        tierFilter: MedalTier? = null,
        year: Int = LocalDate.now().year
    ): List<HolidayMedal> {
        val tiers = if (tierFilter != null) {
            listOf(tierFilter)
        } else {
            listOf(MedalTier.GOLD, MedalTier.SILVER, MedalTier.BRONZE)
        }
        val leapYear = generateSequence(year) { it - 1 }.first { LocalDate.of(it, 1, 1).isLeapYear }
        val result = ArrayList<HolidayMedal>(42)

        for (tier in tiers) {
            val holidayStreak = when (tier) {
                MedalTier.GOLD -> 4
                MedalTier.SILVER -> 3
                MedalTier.BRONZE -> 2
            }
            for (kind in HolidayKind.values()) {
                when (kind) {
                    HolidayKind.LEAP_DAY -> if (tier == MedalTier.GOLD) {
                        result.add(HolidayMedal(kind, MedalTier.GOLD, leapYear, streakYears = 1, startYear = leapYear))
                    }
                    HolidayKind.GRAND_SLAM -> if (tier == MedalTier.GOLD) {
                        result.add(HolidayMedal(kind, MedalTier.GOLD, year, streakYears = 4, startYear = year))
                    }
                    HolidayKind.IRON_HEALTH -> if (tier == MedalTier.GOLD) {
                        result.add(HolidayMedal(kind, MedalTier.GOLD, year, streakYears = 0, startYear = year, metricValue = 12))
                    }
                    HolidayKind.CHRISTMAS,
                    HolidayKind.MIDSUMMER,
                    HolidayKind.NEW_YEAR,
                    HolidayKind.EASTER,
                    HolidayKind.MAY_DAY,
                    HolidayKind.INDEPENDENCE -> {
                        result.add(
                            HolidayMedal(
                                kind = kind,
                                tier = tier,
                                year = year,
                                streakYears = holidayStreak,
                                startYear = year - holidayStreak + 1
                            )
                        )
                    }
                    HolidayKind.DOUBLE -> {
                        val dblStreak = when (tier) {
                            MedalTier.GOLD -> 3
                            MedalTier.SILVER -> 2
                            MedalTier.BRONZE -> 1
                        }
                        result.add(
                            HolidayMedal(
                                kind = kind,
                                tier = tier,
                                year = year,
                                streakYears = dblStreak,
                                startYear = year - dblStreak + 1
                            )
                        )
                    }
                    HolidayKind.NIGHT_VETERAN -> {
                        val v = when (tier) { MedalTier.GOLD -> 60; MedalTier.SILVER -> 40; MedalTier.BRONZE -> 20 }
                        result.add(HolidayMedal(kind, tier, year, streakYears = 0, startYear = year, metricValue = v))
                    }
                    HolidayKind.MARATHON_STREAK -> {
                        val v = when (tier) { MedalTier.GOLD -> 8; MedalTier.SILVER -> 7; MedalTier.BRONZE -> 6 }
                        result.add(HolidayMedal(kind, tier, year, streakYears = 0, startYear = year, metricValue = v))
                    }
                    HolidayKind.QUICK_TURNAROUND -> {
                        val v = when (tier) { MedalTier.GOLD -> 15; MedalTier.SILVER -> 10; MedalTier.BRONZE -> 5 }
                        result.add(HolidayMedal(kind, tier, year, streakYears = 0, startYear = year, metricValue = v))
                    }
                    HolidayKind.UNIT_NOMAD -> {
                        val v = when (tier) { MedalTier.GOLD -> 7; MedalTier.SILVER -> 5; MedalTier.BRONZE -> 3 }
                        result.add(HolidayMedal(kind, tier, year, streakYears = 0, startYear = year, metricValue = v))
                    }
                    HolidayKind.RESCUE_ANGEL -> {
                        val v = when (tier) { MedalTier.GOLD -> 10; MedalTier.SILVER -> 6; MedalTier.BRONZE -> 3 }
                        result.add(HolidayMedal(kind, tier, year, streakYears = 0, startYear = year, metricValue = v))
                    }
                    HolidayKind.ROAD_RUNNER -> {
                        val v = when (tier) { MedalTier.GOLD -> 10000; MedalTier.SILVER -> 5000; MedalTier.BRONZE -> 2500 }
                        result.add(HolidayMedal(kind, tier, year, streakYears = 0, startYear = year, metricValue = v))
                    }
                }
            }
        }
        return result.sortedWith(
            compareByDescending<HolidayMedal> { it.tier.level }
                .thenBy { it.kind.ordinal }
        )
    }

    fun appendYearMedalsCard(
        context: Context,
        parent: LinearLayout,
        medals: List<HolidayMedal>,
        animateEnabled: Boolean
    ) {
        if (medals.isEmpty()) return
        fun dp(v: Int): Int = context.dp(v)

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
                radiusDp = 12f,
                accentHex = topMetalHex,
                strong = false
            )
            setPadding(dp(12), dp(10), dp(12), dp(10))
        }

        // Otsikkorivi + mitalimääräpilleri
        val headerRow = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, dp(6))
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
                setPadding(dp(7), dp(2), dp(7), dp(2))
                UiStyleHelper.applyTabularNums(this)
            }
        )
        card.addView(headerRow, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

        // Kunnianauharivistö (Ribbon Rack), kun ansaittuja mitaleja on vähintään 2
        if (medals.size >= 2) {
            val rackRows = ((medals.size - 1) / 5) + 1
            val rackHeightDp = rackRows * 20 + (rackRows - 1) * 5 + 10
            val rackBox = LinearLayout(context).apply {
                orientation = VERTICAL
                gravity = Gravity.CENTER
                background = UiStyleHelper.hairlineBg(context, UiStyleHelper.cardHex(context), 10f)
                setPadding(dp(8), dp(6), dp(8), dp(6))
            }
            rackBox.addView(
                HonorRibbonRackView(context, medals),
                LayoutParams(LayoutParams.MATCH_PARENT, dp(rackHeightDp))
            )
            card.addView(
                rackBox,
                LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                    bottomMargin = dp(8)
                }
            )
        }

        medals.forEachIndexed { idx, medal ->
            val (pillBg, pillBd, pillFg) = UiStyleHelper.medalColors(context, medal.tier.level)
            val row = LinearLayout(context).apply {
                orientation = HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, dp(4), 0, dp(4))
            }
            val medalView = HolidayMedalView(context, medal, animateEnabled, staggerIndex = idx)
            row.addView(
                medalView,
                LayoutParams(dp(46), dp(50)).apply { marginEnd = dp(10) }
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
                LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(6) }
            )
            titleLine.addView(
                TextView(context).apply {
                    text = tierLabel(context, medal.tier)
                    setTextColor(UiStyleHelper.parseColorCached(pillFg))
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f)
                    setTypeface(typeface, Typeface.BOLD)
                    background = UiStyleHelper.hairlineBg(context, pillBg, 99f, pillBd)
                    setPadding(dp(7), dp(2), dp(7), dp(2))
                }
            )
            textCol.addView(titleLine, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
            textCol.addView(
                TextView(context).apply {
                    text = medalSubtitle(context, medal)
                    setTextColor(secondaryColor)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.8f)
                    setPadding(0, dp(2), 0, 0)
                    UiStyleHelper.applyTabularNums(this)
                }
            )
            row.addView(textCol, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
            card.addView(row, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

            if (idx < medals.lastIndex) {
                card.addView(
                    View(context).apply { setBackgroundColor(hairlineColor) },
                    LayoutParams(LayoutParams.MATCH_PARENT, 1).apply {
                        topMargin = dp(4)
                        bottomMargin = dp(4)
                    }
                )
            }
        }

        parent.addView(
            card,
            LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(8) }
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
        fun dp(v: Int): Int = context.dp(v)
        val (bgHex, bdHex, fgHex) = UiStyleHelper.medalColors(context, medal.tier.level)
        val animEnabled = UiStyleHelper.areAnimationsEnabled(context)

        val box = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = UiStyleHelper.hairlineBg(context, bgHex, 9f, bdHex)
            setPadding(dp(8), dp(6), dp(10), dp(6))
        }
        box.addView(
            HolidayMedalView(context, medal, animEnabled),
            LayoutParams(dp(32), dp(34)).apply { marginEnd = dp(8) }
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

    /**
     * Komea kunnianauharivistö (Ribbon Rack) vuosikoosteen mitalikortin yläosaan.
     * Piirtää jokaisesta mitalista kudotun nauhalaatan pystyraidoilla ja tasotähdillä (1=Pronssi, 2=Hopea, 3=Kulta).
     */
    private class HonorRibbonRackView(
        context: Context,
        private val medals: List<HolidayMedal>
    ) : View(context) {

        private val borderColor = UiStyleHelper.parseColorCached(UiStyleHelper.borderHex(context))
        private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = UiStyleHelper.dpF(context, 0.9f)
            color = borderColor
        }
        private val weavePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = UiStyleHelper.dpF(context, 0.7f)
        }
        private val tmpRect = RectF()
        private val tmpPath = Path()

        private val ribbonPairs = medals.map { m ->
            val (mainHex, stripeHex) = UiStyleHelper.medalRibbonColors(context, ribbonStyleKey(m.kind), m.tier.level)
            val metalHex = UiStyleHelper.medalMetalHex(context, m.tier.level)
            Triple(
                UiStyleHelper.parseColorCached(mainHex),
                UiStyleHelper.parseColorCached(stripeHex),
                UiStyleHelper.parseColorCached(metalHex)
            )
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val w = width.toFloat()
            val h = height.toFloat()
            if (w <= 0f || h <= 0f || medals.isEmpty()) return

            val maxPerRow = 5
            val totalRows = ((medals.size - 1) / maxPerRow) + 1
            val gapX = UiStyleHelper.dpF(context, 5f)
            val gapY = UiStyleHelper.dpF(context, 5f)
            val tileH = UiStyleHelper.dpF(context, 16f)
            val maxTileW = UiStyleHelper.dpF(context, 48f)
            val availW = (w - UiStyleHelper.dpF(context, 4f)).coerceAtLeast(40f)
            val tileW = min(maxTileW, (availW - gapX * (maxPerRow - 1)) / maxPerRow)
            val totalGridH = totalRows * tileH + (totalRows - 1) * gapY
            val startY = ((h - totalGridH) / 2f).coerceAtLeast(0f)
            val corner = UiStyleHelper.dpF(context, 3f)

            for (rowIdx in 0 until totalRows) {
                val from = rowIdx * maxPerRow
                val to = min(medals.size, from + maxPerRow)
                val countInRow = to - from
                val rowW = countInRow * tileW + (countInRow - 1) * gapX
                val startX = (w - rowW) / 2f
                val top = startY + rowIdx * (tileH + gapY)

                for (i in 0 until countInRow) {
                    val mIdx = from + i
                    val medal = medals[mIdx]
                    val (mainCol, stripeCol, metalCol) = ribbonPairs[mIdx]
                    val left = startX + i * (tileW + gapX)
                    val right = left + tileW
                    val bottom = top + tileH

                    val save = canvas.save()
                    tmpRect.set(left, top, right, bottom)
                    tmpPath.reset()
                    tmpPath.addRoundRect(tmpRect, corner, corner, Path.Direction.CW)
                    canvas.clipPath(tmpPath)

                    // Päänauha
                    fillPaint.color = mainCol
                    canvas.drawRect(tmpRect, fillPaint)

                    // Reunaraidat ja keskiraaita
                    val edgeStripeW = tileW * 0.11f
                    val centerStripeW = tileW * 0.22f
                    fillPaint.color = stripeCol
                    canvas.drawRect(left + tileW * 0.12f, top, left + tileW * 0.12f + edgeStripeW, bottom, fillPaint)
                    canvas.drawRect(right - tileW * 0.12f - edgeStripeW, top, right - tileW * 0.12f, bottom, fillPaint)
                    canvas.drawRect((left + right - centerStripeW) / 2f, top, (left + right + centerStripeW) / 2f, bottom, fillPaint)

                    // Hieno vaakakudontaraita tekstuuriksi
                    weavePaint.color = ColorUtils.setAlphaComponent(Color.BLACK, 24)
                    var wy = top + UiStyleHelper.dpF(context, 2.5f)
                    while (wy < bottom) {
                        canvas.drawLine(left, wy, right, wy, weavePaint)
                        wy += UiStyleHelper.dpF(context, 3f)
                    }

                    // Pieni metallinen tasomerkki keskellä (1 = Pronssi, 2 = Hopea, 3 = Kulta)
                    val pipCount = medal.tier.level
                    val pipR = UiStyleHelper.dpF(context, 2.1f)
                    val pipGap = UiStyleHelper.dpF(context, 5.2f)
                    val pipStartX = (left + right) / 2f - ((pipCount - 1) * pipGap) / 2f
                    val pipCy = (top + bottom) / 2f
                    for (p in 0 until pipCount) {
                        val px = pipStartX + p * pipGap
                        fillPaint.color = ColorUtils.setAlphaComponent(Color.BLACK, 90)
                        canvas.drawCircle(px, pipCy + 0.6f, pipR * 1.15f, fillPaint)
                        fillPaint.color = metalCol
                        canvas.drawCircle(px, pipCy, pipR, fillPaint)
                    }

                    canvas.restoreToCount(save)
                    canvas.drawRoundRect(tmpRect, corner, corner, strokePaint)
                }
            }
        }
    }

    /**
     * Komea Canvas-vektorimitali:
     * - kaksivärinen laskostettu kunnianauha ja metallisolki
     * - 3D-sävytetty pronssi-/hopea-/kultakiekko ja laakerikehä (Kulta)
     * - mitalikohtainen vektorisymboli, kompakti lukumäärämerkintä ja viisto kiiltopyyhkäisy
     */
    private class HolidayMedalView(
        context: Context,
        private val medal: HolidayMedal,
        private val animateEnabled: Boolean,
        private val staggerIndex: Int = 0
    ) : View(context) {

        private val metalColor = UiStyleHelper.parseColorCached(UiStyleHelper.medalMetalHex(context, medal.tier.level))
        private val metalHighlight = ColorUtils.blendARGB(metalColor, Color.WHITE, 0.36f)
        private val metalShadow = ColorUtils.blendARGB(metalColor, Color.BLACK, 0.24f)
        private val ribbonPair = UiStyleHelper.medalRibbonColors(context, ribbonStyleKey(medal.kind), medal.tier.level)
        private val ribbonColor = UiStyleHelper.parseColorCached(ribbonPair.first)
        private val ribbonStripeColor = UiStyleHelper.parseColorCached(ribbonPair.second)
        private val cardColor = UiStyleHelper.parseColorCached(UiStyleHelper.cardHex(context))

        private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        private val metalDiscPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
        private val shinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        private val numPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            textAlign = Paint.Align.CENTER
            fontFeatureSettings = "tnum"
        }
        private val tmpPath = Path()
        private val tmpRect = RectF()
        private val shineColor = ColorUtils.blendARGB(metalHighlight, Color.WHITE, 0.55f)
        private val shineTransparent = ColorUtils.setAlphaComponent(shineColor, 0)
        private val maxShineAlpha = if (UiStyleHelper.isLight(context)) 62 else 52
        private val shineMatrix = Matrix()
        private var cachedShaderW: Float = 0f
        private var cachedShaderH: Float = 0f
        private var shineBaseShader: LinearGradient? = null
        private var shineProgress: Float = -1f
        private var wasShiningLastFrame: Boolean = false
        private var animator: ValueAnimator? = null

        private fun ensureShadersForSize(w: Float, h: Float, cx: Float, cy: Float, r: Float) {
            if (cachedShaderW == w && cachedShaderH == h && metalDiscPaint.shader != null) return
            cachedShaderW = w
            cachedShaderH = h
            metalDiscPaint.shader = LinearGradient(
                cx - r,
                cy - r,
                cx + r,
                cy + r,
                intArrayOf(metalHighlight, metalColor, metalShadow),
                floatArrayOf(0f, 0.48f, 1f),
                Shader.TileMode.CLAMP
            )
            val dirX = 0.80f
            val dirY = 0.60f
            val bandHalf = 0.44f * r
            val midAlpha = (maxShineAlpha * 0.55f).toInt()
            val edgeAlpha = (maxShineAlpha * 0.12f).toInt()
            shineBaseShader = LinearGradient(
                -dirX * bandHalf,
                -dirY * bandHalf,
                dirX * bandHalf,
                dirY * bandHalf,
                intArrayOf(
                    shineTransparent,
                    ColorUtils.setAlphaComponent(shineColor, edgeAlpha),
                    ColorUtils.setAlphaComponent(shineColor, midAlpha),
                    ColorUtils.setAlphaComponent(shineColor, maxShineAlpha),
                    ColorUtils.setAlphaComponent(shineColor, midAlpha),
                    ColorUtils.setAlphaComponent(shineColor, edgeAlpha),
                    shineTransparent
                ),
                floatArrayOf(0f, 0.16f, 0.34f, 0.50f, 0.66f, 0.84f, 1f),
                Shader.TileMode.CLAMP
            )
        }

        override fun onAttachedToWindow() {
            super.onAttachedToWindow()
            if (animateEnabled && animator == null) {
                val phaseOffset = 0.06f + (staggerIndex % 6) * 0.12f
                val sweepFraction = 0.25f
                animator = ValueAnimator.ofFloat(0f, 1f).apply {
                    duration = 5600L
                    repeatCount = ValueAnimator.INFINITE
                    repeatMode = ValueAnimator.RESTART
                    interpolator = LinearInterpolator()
                    addUpdateListener {
                        val raw = it.animatedValue as Float
                        val shifted = (raw - phaseOffset + 1f) % 1f
                        if (shifted < sweepFraction) {
                            shineProgress = shifted / sweepFraction
                            wasShiningLastFrame = true
                            invalidate()
                        } else {
                            shineProgress = -1f
                            if (wasShiningLastFrame) {
                                wasShiningLastFrame = false
                                invalidate()
                            }
                        }
                    }
                    start()
                }
            }
        }

        override fun onDetachedFromWindow() {
            animator?.cancel()
            animator = null
            shineProgress = -1f
            wasShiningLastFrame = false
            super.onDetachedFromWindow()
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val w = width.toFloat()
            val h = height.toFloat()
            if (w <= 0f || h <= 0f) return
            val s = min(w, h)
            val cx = w / 2f
            val ribbonTop = h * 0.04f
            val cy = h * 0.61f
            val r = s * 0.36f

            // 1. Kaksivärinen laskostettu kunnianauha yläosassa
            val claspY = cy - r * 0.98f
            val ribHalfTop = r * 0.72f
            val ribHalfBot = r * 0.34f

            // Vasen nauhasiipi
            fillPaint.color = ribbonColor
            tmpPath.reset()
            tmpPath.moveTo(cx - ribHalfTop, ribbonTop)
            tmpPath.lineTo(cx - r * 0.08f, ribbonTop)
            tmpPath.lineTo(cx + r * 0.08f, claspY + r * 0.25f)
            tmpPath.lineTo(cx - ribHalfBot, claspY + r * 0.25f)
            tmpPath.close()
            canvas.drawPath(tmpPath, fillPaint)

            // Vasemman siiven keskiraaita
            fillPaint.color = ribbonStripeColor
            tmpPath.reset()
            tmpPath.moveTo(cx - ribHalfTop * 0.64f, ribbonTop)
            tmpPath.lineTo(cx - ribHalfTop * 0.42f, ribbonTop)
            tmpPath.lineTo(cx - ribHalfBot * 0.22f, claspY + r * 0.25f)
            tmpPath.lineTo(cx - ribHalfBot * 0.56f, claspY + r * 0.25f)
            tmpPath.close()
            canvas.drawPath(tmpPath, fillPaint)

            // Oikea nauhasiipi (kevyesti tummempi taitos)
            fillPaint.color = ColorUtils.blendARGB(ribbonColor, Color.BLACK, 0.14f)
            tmpPath.reset()
            tmpPath.moveTo(cx + ribHalfTop, ribbonTop)
            tmpPath.lineTo(cx + r * 0.08f, ribbonTop)
            tmpPath.lineTo(cx - r * 0.08f, claspY + r * 0.25f)
            tmpPath.lineTo(cx + ribHalfBot, claspY + r * 0.25f)
            tmpPath.close()
            canvas.drawPath(tmpPath, fillPaint)

            // Oikean siiven keskiraaita
            fillPaint.color = ColorUtils.blendARGB(ribbonStripeColor, Color.BLACK, 0.10f)
            tmpPath.reset()
            tmpPath.moveTo(cx + ribHalfTop * 0.64f, ribbonTop)
            tmpPath.lineTo(cx + ribHalfTop * 0.42f, ribbonTop)
            tmpPath.lineTo(cx + ribHalfBot * 0.22f, claspY + r * 0.25f)
            tmpPath.lineTo(cx + ribHalfBot * 0.56f, claspY + r * 0.25f)
            tmpPath.close()
            canvas.drawPath(tmpPath, fillPaint)

            // 1b. Metallinen kiinnityssolki & rengas nauhan ja mitalin välissä
            fillPaint.color = metalHighlight
            tmpRect.set(cx - r * 0.40f, claspY - r * 0.14f, cx + r * 0.40f, claspY + r * 0.05f)
            canvas.drawRoundRect(tmpRect, r * 0.08f, r * 0.08f, fillPaint)
            strokePaint.color = metalShadow
            strokePaint.strokeWidth = (s * 0.045f).coerceAtLeast(1.1f)
            canvas.drawCircle(cx, claspY + r * 0.07f, r * 0.14f, strokePaint)

            // 2. Metallisävytetty mitalikiekko (esivälimuistitettu 3D-gradientti + kohoreunus)
            ensureShadersForSize(w, h, cx, cy, r)
            canvas.drawCircle(cx, cy, r, metalDiscPaint)

            // Ulkovarjoraita ja sisäkehä
            strokePaint.color = ColorUtils.setAlphaComponent(metalShadow, 185)
            strokePaint.strokeWidth = (s * 0.028f).coerceAtLeast(1f)
            canvas.drawCircle(cx, cy, r - strokePaint.strokeWidth * 0.5f, strokePaint)

            strokePaint.color = ColorUtils.setAlphaComponent(cardColor, 175)
            strokePaint.strokeWidth = (s * 0.026f).coerceAtLeast(0.9f)
            canvas.drawCircle(cx, cy, r * 0.82f, strokePaint)

            // Kultamitalin laakerikaaret kehän sivuille
            if (medal.tier == MedalTier.GOLD && s >= UiStyleHelper.dpF(context, 30f)) {
                strokePaint.color = ColorUtils.setAlphaComponent(metalHighlight, 210)
                strokePaint.strokeWidth = (s * 0.024f).coerceAtLeast(0.9f)
                tmpRect.set(cx - r * 0.69f, cy - r * 0.69f, cx + r * 0.69f, cy + r * 0.69f)
                canvas.drawArc(tmpRect, 140f, 80f, false, strokePaint)
                canvas.drawArc(tmpRect, -40f, 80f, false, strokePaint)
            }

            // 3. Keskisymboli mitalin mukaan
            val isLarge = s >= UiStyleHelper.dpF(context, 36f)
            val symY = if (isLarge) cy - r * 0.14f else cy
            val symScale = if (isLarge) r * 0.42f else r * 0.48f
            when (medal.kind) {
                HolidayKind.CHRISTMAS -> drawMiniTree(canvas, cx, symY, symScale)
                HolidayKind.MIDSUMMER -> drawMiniSun(canvas, cx, symY, symScale * 0.90f)
                HolidayKind.NEW_YEAR -> drawStar(canvas, cx, symY, symScale, 8)
                HolidayKind.EASTER -> drawStar(canvas, cx, symY, symScale * 0.95f, 6)
                HolidayKind.MAY_DAY -> drawBalloon(canvas, cx, symY, symScale * 0.92f)
                HolidayKind.INDEPENDENCE -> drawNordicCross(canvas, cx, symY, symScale * 0.90f)
                HolidayKind.LEAP_DAY -> drawDiamond(canvas, cx, symY, symScale * 0.95f)
                HolidayKind.GRAND_SLAM -> drawCrown(canvas, cx, symY, symScale * 0.95f)
                HolidayKind.DOUBLE -> {
                    drawStar(canvas, cx - symScale * 0.52f, symY, symScale * 0.62f, 5)
                    drawStar(canvas, cx + symScale * 0.52f, symY, symScale * 0.62f, 5)
                }
                HolidayKind.NIGHT_VETERAN -> drawCrescent(canvas, cx, symY, symScale * 0.88f)
                HolidayKind.MARATHON_STREAK -> drawFlame(canvas, cx, symY, symScale * 0.95f)
                HolidayKind.QUICK_TURNAROUND -> drawBolt(canvas, cx, symY, symScale * 0.95f)
                HolidayKind.IRON_HEALTH -> drawShield(canvas, cx, symY, symScale * 0.92f)
                HolidayKind.UNIT_NOMAD -> drawCompassRose(canvas, cx, symY, symScale * 0.95f)
                HolidayKind.RESCUE_ANGEL -> drawHeart(canvas, cx, symY, symScale * 0.92f)
                HolidayKind.ROAD_RUNNER -> drawWingedChevron(canvas, cx, symY, symScale * 0.95f)
            }

            // 4. Pieni lukumäärämerkintä alareunassa (vain isommassa vuosikoostemitalissa)
            if (isLarge) {
                val badgeTxt = compactMedalBadgeText(medal)
                numPaint.textSize = if (badgeTxt.length >= 4) r * 0.40f else r * 0.48f
                numPaint.color = cardColor
                canvas.drawText(badgeTxt, cx, cy + r * 0.66f, numPaint)
            }

            // 5. Hienovarainen, pehmeä viisto metallikiilto (nolla-allokaatio Matrix-siirrolla)
            val baseShader = shineBaseShader
            if (animateEnabled && baseShader != null && shineProgress in 0f..1f) {
                val u = shineProgress
                val smooth = u * u * (3f - 2f * u)
                val motion = 0.85f * u + 0.15f * smooth
                val edgeFade = when {
                    u < 0.10f -> {
                        val t = u / 0.10f
                        t * t * (3f - 2f * t)
                    }
                    u > 0.90f -> {
                        val t = (1f - u) / 0.10f
                        t * t * (3f - 2f * t)
                    }
                    else -> 1f
                }
                val paintAlpha = (255f * edgeFade).toInt().coerceIn(0, 255)
                if (paintAlpha > 4) {
                    val save = canvas.save()
                    tmpPath.reset()
                    tmpPath.addCircle(cx, cy, r, Path.Direction.CW)
                    canvas.clipPath(tmpPath)
                    val offset = (-1.65f + 3.30f * motion) * r
                    val mx = cx + 0.80f * offset
                    val my = cy + 0.60f * offset
                    shineMatrix.setTranslate(mx, my)
                    baseShader.setLocalMatrix(shineMatrix)
                    shinePaint.shader = baseShader
                    shinePaint.alpha = paintAlpha
                    canvas.drawCircle(cx, cy, r, shinePaint)
                    canvas.restoreToCount(save)
                }
            }
        }

        private fun drawMiniTree(c: Canvas, cx: Float, cy: Float, size: Float) {
            fillPaint.color = cardColor
            tmpPath.reset()
            tmpPath.moveTo(cx, cy - size * 0.95f)
            tmpPath.lineTo(cx + size * 0.72f, cy + size * 0.05f)
            tmpPath.lineTo(cx + size * 0.34f, cy + size * 0.05f)
            tmpPath.lineTo(cx + size * 0.86f, cy + size * 0.78f)
            tmpPath.lineTo(cx - size * 0.86f, cy + size * 0.78f)
            tmpPath.lineTo(cx - size * 0.34f, cy + size * 0.05f)
            tmpPath.lineTo(cx - size * 0.72f, cy + size * 0.05f)
            tmpPath.close()
            c.drawPath(tmpPath, fillPaint)
        }

        private fun drawMiniSun(c: Canvas, cx: Float, cy: Float, size: Float) {
            fillPaint.color = cardColor
            c.drawCircle(cx, cy, size * 0.52f, fillPaint)
            strokePaint.color = cardColor
            strokePaint.strokeWidth = (size * 0.22f).coerceAtLeast(1.1f)
            for (i in 0 until 8) {
                val a = i * PI / 4.0
                val x1 = cx + (cos(a) * size * 0.72f).toFloat()
                val y1 = cy + (sin(a) * size * 0.72f).toFloat()
                val x2 = cx + (cos(a) * size * 1.05f).toFloat()
                val y2 = cy + (sin(a) * size * 1.05f).toFloat()
                c.drawLine(x1, y1, x2, y2, strokePaint)
            }
        }

        private fun drawStar(c: Canvas, cx: Float, cy: Float, radius: Float, points: Int) {
            fillPaint.color = cardColor
            tmpPath.reset()
            val total = points * 2
            for (i in 0 until total) {
                val rr = if (i % 2 == 0) radius else radius * 0.44f
                val angle = (i * PI / points) - PI / 2.0
                val px = cx + (cos(angle) * rr).toFloat()
                val py = cy + (sin(angle) * rr).toFloat()
                if (i == 0) tmpPath.moveTo(px, py) else tmpPath.lineTo(px, py)
            }
            tmpPath.close()
            c.drawPath(tmpPath, fillPaint)
        }

        private fun drawBalloon(c: Canvas, cx: Float, cy: Float, size: Float) {
            fillPaint.color = cardColor
            tmpRect.set(cx - size * 0.62f, cy - size * 0.90f, cx + size * 0.62f, cy + size * 0.46f)
            c.drawOval(tmpRect, fillPaint)
            strokePaint.color = cardColor
            strokePaint.strokeWidth = (size * 0.16f).coerceAtLeast(1f)
            tmpPath.reset()
            tmpPath.moveTo(cx, cy + size * 0.46f)
            tmpPath.quadTo(cx + size * 0.22f, cy + size * 0.72f, cx - size * 0.12f, cy + size * 0.98f)
            c.drawPath(tmpPath, strokePaint)
        }

        private fun drawNordicCross(c: Canvas, cx: Float, cy: Float, size: Float) {
            // Suomen lipun viralliset mittasuhteet: leveys:korkeus = 18:11, risti 3/11, salkopuoli 5/18
            val halfW = size * 0.94f
            val halfH = halfW * (11f / 18f)
            val arm = (halfH * 2f) * (3f / 11f)
            val crossX = (cx - halfW) + (halfW * 2f) * (6.5f / 18f)
            val cornerR = size * 0.12f

            tmpRect.set(cx - halfW, cy - halfH, cx + halfW, cy + halfH)
            val save = c.save()
            tmpPath.reset()
            tmpPath.addRoundRect(tmpRect, cornerR, cornerR, Path.Direction.CW)
            c.clipPath(tmpPath)

            // Puhdas valkoinen lippupohja (toimii myös tummassa ja AMOLED-teemassa)
            fillPaint.color = Color.WHITE
            c.drawRect(tmpRect, fillPaint)

            // Siniristi (hieman syvennetty teeman sininen valkoista vasten)
            val flagBlue = ColorUtils.blendARGB(ribbonColor, Color.BLACK, 0.20f)
            fillPaint.color = flagBlue
            c.drawRect(cx - halfW, cy - arm / 2f, cx + halfW, cy + arm / 2f, fillPaint)
            c.drawRect(crossX - arm / 2f, cy - halfH, crossX + arm / 2f, cy + halfH, fillPaint)
            c.restoreToCount(save)

            // Ohut reunaviiva erottaa valkoisen lipun terävästi myös hopea- ja kultamitalista
            strokePaint.color = ColorUtils.setAlphaComponent(metalShadow, 175)
            strokePaint.strokeWidth = (size * 0.08f).coerceAtLeast(1f)
            c.drawRoundRect(tmpRect, cornerR, cornerR, strokePaint)
        }

        private fun drawDiamond(c: Canvas, cx: Float, cy: Float, size: Float) {
            fillPaint.color = cardColor
            tmpPath.reset()
            tmpPath.moveTo(cx, cy - size * 0.90f)
            tmpPath.lineTo(cx + size * 0.74f, cy)
            tmpPath.lineTo(cx, cy + size * 0.90f)
            tmpPath.lineTo(cx - size * 0.74f, cy)
            tmpPath.close()
            c.drawPath(tmpPath, fillPaint)
        }

        private fun drawCrown(c: Canvas, cx: Float, cy: Float, size: Float) {
            fillPaint.color = cardColor
            tmpPath.reset()
            tmpPath.moveTo(cx - size * 0.85f, cy + size * 0.62f)
            tmpPath.lineTo(cx - size * 0.92f, cy - size * 0.35f)
            tmpPath.lineTo(cx - size * 0.38f, cy + size * 0.08f)
            tmpPath.lineTo(cx, cy - size * 0.68f)
            tmpPath.lineTo(cx + size * 0.38f, cy + size * 0.08f)
            tmpPath.lineTo(cx + size * 0.92f, cy - size * 0.35f)
            tmpPath.lineTo(cx + size * 0.85f, cy + size * 0.62f)
            tmpPath.close()
            c.drawPath(tmpPath, fillPaint)
        }

        private fun drawCrescent(c: Canvas, cx: Float, cy: Float, size: Float) {
            fillPaint.color = cardColor
            c.drawCircle(cx - size * 0.08f, cy, size * 0.76f, fillPaint)
            fillPaint.color = metalColor
            c.drawCircle(cx + size * 0.28f, cy - size * 0.16f, size * 0.62f, fillPaint)
            drawStar(c, cx + size * 0.44f, cy - size * 0.28f, size * 0.30f, 4)
        }

        private fun drawFlame(c: Canvas, cx: Float, cy: Float, size: Float) {
            fillPaint.color = cardColor
            tmpPath.reset()
            tmpPath.moveTo(cx, cy - size * 0.95f)
            tmpPath.quadTo(cx + size * 0.82f, cy - size * 0.10f, cx + size * 0.48f, cy + size * 0.68f)
            tmpPath.quadTo(cx, cy + size * 0.98f, cx - size * 0.48f, cy + size * 0.68f)
            tmpPath.quadTo(cx - size * 0.82f, cy - size * 0.10f, cx, cy - size * 0.95f)
            tmpPath.close()
            c.drawPath(tmpPath, fillPaint)
        }

        private fun drawBolt(c: Canvas, cx: Float, cy: Float, size: Float) {
            fillPaint.color = cardColor
            tmpPath.reset()
            tmpPath.moveTo(cx + size * 0.16f, cy - size * 0.95f)
            tmpPath.lineTo(cx - size * 0.56f, cy + size * 0.06f)
            tmpPath.lineTo(cx + size * 0.02f, cy + size * 0.06f)
            tmpPath.lineTo(cx - size * 0.18f, cy + size * 0.95f)
            tmpPath.lineTo(cx + size * 0.56f, cy - size * 0.10f)
            tmpPath.lineTo(cx - size * 0.02f, cy - size * 0.10f)
            tmpPath.close()
            c.drawPath(tmpPath, fillPaint)
        }

        private fun drawShield(c: Canvas, cx: Float, cy: Float, size: Float) {
            fillPaint.color = cardColor
            tmpPath.reset()
            tmpPath.moveTo(cx, cy - size * 0.88f)
            tmpPath.lineTo(cx + size * 0.72f, cy - size * 0.56f)
            tmpPath.lineTo(cx + size * 0.62f, cy + size * 0.22f)
            tmpPath.quadTo(cx, cy + size * 0.92f, cx, cy + size * 0.92f)
            tmpPath.quadTo(cx, cy + size * 0.92f, cx - size * 0.62f, cy + size * 0.22f)
            tmpPath.lineTo(cx - size * 0.72f, cy - size * 0.56f)
            tmpPath.close()
            c.drawPath(tmpPath, fillPaint)
        }

        private fun drawCompassRose(c: Canvas, cx: Float, cy: Float, size: Float) {
            drawStar(c, cx, cy, size * 0.95f, 4)
            fillPaint.color = metalColor
            c.drawCircle(cx, cy, size * 0.20f, fillPaint)
        }

        private fun drawHeart(c: Canvas, cx: Float, cy: Float, size: Float) {
            fillPaint.color = cardColor
            tmpPath.reset()
            tmpPath.moveTo(cx, cy + size * 0.82f)
            tmpPath.cubicTo(cx - size * 0.95f, cy + size * 0.22f, cx - size * 0.90f, cy - size * 0.72f, cx, cy - size * 0.22f)
            tmpPath.cubicTo(cx + size * 0.90f, cy - size * 0.72f, cx + size * 0.95f, cy + size * 0.22f, cx, cy + size * 0.82f)
            tmpPath.close()
            c.drawPath(tmpPath, fillPaint)
        }

        private fun drawWingedChevron(c: Canvas, cx: Float, cy: Float, size: Float) {
            strokePaint.color = cardColor
            strokePaint.strokeWidth = (size * 0.26f).coerceAtLeast(1.3f)
            tmpPath.reset()
            tmpPath.moveTo(cx - size * 0.68f, cy - size * 0.28f)
            tmpPath.lineTo(cx, cy - size * 0.76f)
            tmpPath.lineTo(cx + size * 0.68f, cy - size * 0.28f)
            c.drawPath(tmpPath, strokePaint)
            tmpPath.reset()
            tmpPath.moveTo(cx - size * 0.68f, cy + size * 0.42f)
            tmpPath.lineTo(cx, cy - size * 0.06f)
            tmpPath.lineTo(cx + size * 0.68f, cy + size * 0.42f)
            c.drawPath(tmpPath, strokePaint)
        }
    }

    /**
     * Erittäin kevyt, ei-animoitu 13×13 dp mini-mitalimerkki kalenteriruudukkoon (kaksivärinen nauha + metallikiekko).
     */
    private class MiniMedalBadgeView(
        context: Context,
        medal: HolidayMedal
    ) : View(context) {

        private val metalColor = UiStyleHelper.parseColorCached(UiStyleHelper.medalMetalHex(context, medal.tier.level))
        private val ribbonPair = UiStyleHelper.medalRibbonColors(context, ribbonStyleKey(medal.kind), medal.tier.level)
        private val ribbonColor = UiStyleHelper.parseColorCached(ribbonPair.first)
        private val ribbonStripeColor = UiStyleHelper.parseColorCached(ribbonPair.second)
        private val cardColor = UiStyleHelper.parseColorCached(UiStyleHelper.cardHex(context))
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        private val tmpPath = Path()

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val s = min(width, height).toFloat()
            if (s <= 0f) return
            val cx = width / 2f
            val cy = height * 0.62f
            val r = s * 0.35f

            // Pieni kaksivärinen nauha ylhäällä
            paint.color = ribbonColor
            tmpPath.reset()
            tmpPath.moveTo(cx - r * 0.72f, height * 0.04f)
            tmpPath.lineTo(cx + r * 0.72f, height * 0.04f)
            tmpPath.lineTo(cx + r * 0.28f, cy - r * 0.42f)
            tmpPath.lineTo(cx - r * 0.28f, cy - r * 0.42f)
            tmpPath.close()
            canvas.drawPath(tmpPath, paint)

            paint.color = ribbonStripeColor
            canvas.drawRect(cx - r * 0.14f, height * 0.04f, cx + r * 0.14f, cy - r * 0.42f, paint)

            // Mitalikiekko + keskikiilto
            paint.color = metalColor
            canvas.drawCircle(cx, cy, r, paint)
            paint.color = cardColor
            canvas.drawCircle(cx, cy, r * 0.32f, paint)
        }
    }
}
