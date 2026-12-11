#!/usr/bin/env python3
# Numeron Vuorovahti - Laajennetut mitalit, kunnianauharivistö & vuosiarkiston varmuuskopiopäivitys (patch.py)
#
# Toimii idempotentisti sekä puhtaalla pohjalla että aiemman pyhämitalipatchin päällä!
#
# 1. HolidayMedalHelper.kt:
#    - 9 pyhä- ja kalenterimitalia (näkyvät vuosikoosteessa, viikkonäkymässä ja kalenteriruudukossa):
#      Joulu, Juhannus, Uusivuosi, Pääsiäinen, Vappuvahti (30.4.–1.5.), Sinivalkoinen vuoro (6.12.),
#      Karkauspäivän harvinaisuus (29.2., Kulta), Pyhäpäivien tupla (1 v Pronssi / 2 v Hopea / 3+ v Kulta) ja Pyhäpäivien Grand Slam (Kulta).
#    - 7 vuorotyön saavutus- ja selviytymismitalia (vuosikoosteen mitalikortissa):
#      Yövuoroveteraani (20/40/60+), Maratonputki (6/7/8+ pv), Pikakääntöjen selviytyjä (5/10/15+),
#      Rautakunto (0 SL-päivää / >=10 kk, Kulta), Osastokiertolainen (3/5/7+ toimipistettä),
#      Pelastava enkeli (3/6/10+ kertakorvausta) ja Maantiekiitäjä (2500/5000/10000+ km).
#    - Komeat Canvas-vektorimitalit (kaksivärinen kunnianauha, metallisolki, 3D-gradienttikiekko,
#      kultamitalin laakerikaaret, mitalikohtaiset symbolit, kiiltoanimaatio) sekä kunnianauharivistö
#      (HonorRibbonRackView) vuosikoosteen mitalikortin yläosaan (0 Kt kuvatiedostoja).
# 2. UiStyleHelper.kt:
#    - Lisää/päivittää keskitetyt mitali- ja kunnianauhavärit (`medalColors`, `medalMetalHex`,
#      `medalRibbonHex`, `medalRibbonColors`) vaalealle, tummalle ja AMOLED-teemalle.
# 3. SettingsBackupManager.kt:
#    - Arkistoi kaikki päättyneet kuukaudet (`YearlyArchiveStore.archiveCompletedCachedMonths(context)`)
#      heti ennen JSON-varmuuskopion muodostamista, jotta koko historia ja mitalit siirtyvät aina mukaan.
# 4. YearlyReportHelper.kt, YearlyFunStatsHelper.kt, NativeShiftsView.kt, NativeShiftsGridRenderer.kt,
#    NativeShiftsWeekListSheet.kt, NumeronCacheStore.kt, YearlyArchiveStore.kt, DemoModeHelper.kt:
#    - Kytkee mitalit ja vuosisaavutukset kaikkiin näkymiin ja välimuistin invalidointiin.
# 5. values/strings.xml & values-fi/strings.xml:
#    - Lisää kaikki uudet mitali- ja kunnianauhatekstit suomeksi ja englanniksi (Android XML -suojattu).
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


HOLIDAY_MEDAL_HELPER_KT = r'''package fi.numeron.vuorovahti

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.provider.Settings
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

    private fun areAnimationsEnabled(context: Context): Boolean {
        return try {
            Settings.Global.getFloat(
                context.contentResolver,
                Settings.Global.ANIMATOR_DURATION_SCALE,
                1f
            ) > 0f
        } catch (_: Exception) {
            true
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

    private fun ribbonStyleKey(kind: HolidayKind): String = when (kind) {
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
    ): MonthDisplayData? {
        return if (isDemo) {
            NumeronCacheStore.buildMonthDisplayFromCachedShifts(demoShifts.value, year, month)
        } else {
            NumeronCacheStore.loadMonthDisplayCache(context, year, month)
                ?: YearlyArchiveStore.loadArchivedMonth(context, year, month)
                ?: fallbackShifts.value.takeIf { it.isNotEmpty() }?.let {
                    NumeronCacheStore.buildMonthDisplayFromCachedShifts(it, year, month)
                }
        }
    }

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
            val medalView = HolidayMedalView(context, medal, animateEnabled)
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
        val animEnabled = areAnimationsEnabled(context)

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
        private val animateEnabled: Boolean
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
        private var shinePhase: Float = -0.5f
        private var animator: ValueAnimator? = null

        override fun onAttachedToWindow() {
            super.onAttachedToWindow()
            if (animateEnabled && animator == null) {
                animator = ValueAnimator.ofFloat(-0.6f, 2.3f).apply {
                    duration = 3900L
                    repeatCount = ValueAnimator.INFINITE
                    repeatMode = ValueAnimator.RESTART
                    interpolator = LinearInterpolator()
                    addUpdateListener {
                        shinePhase = it.animatedValue as Float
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

            // 2. Metallisävytetty mitalikiekko (3D-gradientti + kohoreunus)
            metalDiscPaint.shader = LinearGradient(
                cx - r,
                cy - r,
                cx + r,
                cy + r,
                intArrayOf(metalHighlight, metalColor, metalShadow),
                floatArrayOf(0f, 0.48f, 1f),
                Shader.TileMode.CLAMP
            )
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

            // 5. Viisto kiiltopyyhkäisy mitalin yli
            if (animateEnabled && shinePhase in -0.35f..1.35f) {
                val save = canvas.save()
                tmpPath.reset()
                tmpPath.addCircle(cx, cy, r, Path.Direction.CW)
                canvas.clipPath(tmpPath)
                val sx = cx - r + (r * 2f) * shinePhase
                shinePaint.shader = LinearGradient(
                    sx - r * 0.48f,
                    cy - r,
                    sx + r * 0.48f,
                    cy + r,
                    intArrayOf(0x00FFFFFF, ColorUtils.setAlphaComponent(Color.WHITE, 125), 0x00FFFFFF),
                    floatArrayOf(0f, 0.5f, 1f),
                    Shader.TileMode.CLAMP
                )
                canvas.drawCircle(cx, cy, r, shinePaint)
                canvas.restoreToCount(save)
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
            fillPaint.color = cardColor
            val halfW = size * 0.92f
            val halfH = size * 0.64f
            val arm = size * 0.28f
            val crossX = cx - size * 0.20f
            tmpRect.set(cx - halfW, cy - halfH, cx + halfW, cy + halfH)
            c.drawRoundRect(tmpRect, size * 0.12f, size * 0.12f, fillPaint)
            fillPaint.color = ribbonColor
            c.drawRect(cx - halfW, cy - arm / 2f, cx + halfW, cy + arm / 2f, fillPaint)
            c.drawRect(crossX - arm / 2f, cy - halfH, crossX + arm / 2f, cy + halfH, fillPaint)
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
'''
UI_MEDAL_COLORS_BLOCK = r'''    // === Pyhäpäivä- ja saavutusmitalien sävyt (1 = Pronssi, 2 = Hopea, 3 = Kulta) ===
    fun medalColors(context: Context, tier: Int): Triple<String, String, String> = when (tier) {
        3 -> if (isLight(context)) Triple("#F7F0DB", "#D9BE72", "#8A6318")
        else Triple("#2C2412", "#55D4AF4E", "#EAD082")
        2 -> if (isLight(context)) Triple("#ECEFF4", "#B6C2D1", "#4A5B70")
        else Triple("#1E2530", "#5594A6BC", "#C6D3E3")
        else -> if (isLight(context)) Triple("#F5EBE4", "#CFA082", "#8C4E27")
        else Triple("#2B1F18", "#55C2855A", "#D99E73")
    }

    fun medalMetalHex(context: Context, tier: Int): String = when (tier) {
        3 -> if (isLight(context)) "#C49222" else "#E3BC54"
        2 -> if (isLight(context)) "#7D8FA3" else "#BAC8D9"
        else -> if (isLight(context)) "#B56E3E" else "#D49263"
    }

    fun medalRibbonHex(context: Context, tier: Int): String = when (tier) {
        3 -> if (isLight(context)) "#9E4B4B" else "#C97878"
        2 -> if (isLight(context)) "#2B74A6" else "#5CA4D6"
        else -> if (isLight(context)) "#2D6F56" else "#63A689"
    }

    fun medalRibbonColors(context: Context, styleKey: String, tier: Int): Pair<String, String> = when (styleKey) {
        "independence" -> if (isLight(context)) "#1E5AA8" to "#F2F6FA" else "#3C7FD4" to "#E8F0F8"
        "christmas" -> if (isLight(context)) "#9C3434" to "#DFB654" else "#B84A4A" to "#E8C56B"
        "midsummer" -> if (isLight(context)) "#256E9E" to "#E0B956" else "#3F8CC0" to "#E8C56B"
        "mayday" -> if (isLight(context)) "#7646A6" to "#DFB654" else "#9262C4" to "#E8C56B"
        "royal" -> if (isLight(context)) "#872B42" to "#E2BC5A" else "#A8425B" to "#ECCB72"
        "night" -> if (isLight(context)) "#3F4685" to "#C9D4E8" else "#5A63AD" to "#D3DDF0"
        "health" -> if (isLight(context)) "#246B52" to "#DFB654" else "#3E8F72" to "#E8C56B"
        "fire" -> if (isLight(context)) "#A84E28" to "#E6C165" else "#C76940" to "#ECCC7A"
        else -> when (tier) {
            3 -> if (isLight(context)) "#9E4B4B" to "#E3BC54" else "#C26A6A" to "#E8C56B"
            2 -> if (isLight(context)) "#2B74A6" to "#C8D5E6" else "#4C94C7" to "#DCE6F2"
            else -> if (isLight(context)) "#2D6F56" to "#D49A6E" else "#4B9177" to "#E0AA80"
        }
    }'''

EN_STRINGS = [
    ("yearly_medals_kicker", "MEDALS &amp; HONOR RIBBONS"),
    ("yearly_medals_count_pill", "%1$d earned"),
    ("medal_tier_bronze", "Bronze"),
    ("medal_tier_silver", "Silver"),
    ("medal_tier_gold", "Gold"),
    ("medal_xmas_bronze", "Christmas Regular"),
    ("medal_xmas_silver", "Christmas Stalwart"),
    ("medal_xmas_gold", "Christmas Legend"),
    ("medal_xmas_sub", "%1$d Christmases in a row (%2$s)"),
    ("medal_midsummer_bronze", "Midsummer Guard"),
    ("medal_midsummer_silver", "Midsummer Hero"),
    ("medal_midsummer_gold", "Midsummer Legend"),
    ("medal_midsummer_sub", "%1$d Midsummers in a row (%2$s)"),
    ("medal_newyear_bronze", "New Year\\\'s Watch"),
    ("medal_newyear_silver", "New Year\\\'s Regular"),
    ("medal_newyear_gold", "New Year\\\'s Legend"),
    ("medal_newyear_sub", "%1$d New Years in a row (%2$s)"),
    ("medal_easter_bronze", "Easter Regular"),
    ("medal_easter_silver", "Easter Stalwart"),
    ("medal_easter_gold", "Easter Legend"),
    ("medal_easter_sub", "%1$d Easters in a row (%2$s)"),
    ("medal_mayday_bronze", "May Day Watch"),
    ("medal_mayday_silver", "May Day Regular"),
    ("medal_mayday_gold", "May Day Legend"),
    ("medal_mayday_sub", "%1$d May Days in a row (%2$s)"),
    ("medal_indep_bronze", "Independence Watch"),
    ("medal_indep_silver", "Blue &amp; White Regular"),
    ("medal_indep_gold", "Independence Legend"),
    ("medal_indep_sub", "%1$d Independence Days in a row (%2$s)"),
    ("medal_leap_title", "Leap Day Rarity"),
    ("medal_leap_sub", "On duty on February 29, %1$d"),
    ("medal_grand_slam_title", "Holiday Grand Slam"),
    ("medal_grand_slam_sub", "Easter, Midsummer, Christmas &amp; New Year in %1$d"),
    ("medal_double_title", "Holiday Double"),
    ("medal_double_sub", "Worked both Midsummer &amp; Christmas in %1$d"),
    ("medal_double_streak_sub", "%1$d years in a row: Midsummer &amp; Christmas (%2$s)"),
    ("medal_night_vet_title", "Night Shift Veteran"),
    ("medal_night_vet_sub", "%1$d night shifts during the year"),
    ("medal_marathon_title", "Marathon Streak"),
    ("medal_marathon_sub", "%1$d consecutive workdays without a day off"),
    ("medal_turnaround_title", "Turnaround Survivor"),
    ("medal_turnaround_sub", "%1$d short rest turnarounds (&lt;11 h)"),
    ("medal_iron_health_title", "Iron Health"),
    ("medal_iron_health_sub", "0 sick leave days (%1$d months tracked)"),
    ("medal_unit_nomad_title", "Unit Explorer"),
    ("medal_unit_nomad_sub", "Worked across %1$d different units"),
    ("medal_rescue_angel_title", "Rescue Angel"),
    ("medal_rescue_angel_sub", "%1$d logged call-outs or shift bonuses"),
    ("medal_road_runner_title", "Road Runner"),
    ("medal_road_runner_sub", "%1$s km commuted during the year"),
]

FI_STRINGS = [
    ("yearly_medals_kicker", "MITALIT &amp; KUNNIANAUHAT"),
    ("yearly_medals_count_pill", "%1$d kpl"),
    ("medal_tier_bronze", "Pronssi"),
    ("medal_tier_silver", "Hopea"),
    ("medal_tier_gold", "Kulta"),
    ("medal_xmas_bronze", "Joulun luottopakki"),
    ("medal_xmas_silver", "Joulun vakiokasvo"),
    ("medal_xmas_gold", "Joululegenda"),
    ("medal_xmas_sub", "%1$d joulua putkeen (%2$s)"),
    ("medal_midsummer_bronze", "Juhannuksen päivystäjä"),
    ("medal_midsummer_silver", "Keskikesän sankari"),
    ("medal_midsummer_gold", "Juhannuslegenda"),
    ("medal_midsummer_sub", "%1$d juhannusta putkeen (%2$s)"),
    ("medal_newyear_bronze", "Vuodenvaihteen vahti"),
    ("medal_newyear_silver", "Uudenvuoden vakiokasvo"),
    ("medal_newyear_gold", "Uudenvuoden legenda"),
    ("medal_newyear_sub", "%1$d uuttavuotta putkeen (%2$s)"),
    ("medal_easter_bronze", "Pääsiäisen luottopakki"),
    ("medal_easter_silver", "Pääsiäisen vakiokasvo"),
    ("medal_easter_gold", "Pääsiäislegenda"),
    ("medal_easter_sub", "%1$d pääsiäistä putkeen (%2$s)"),
    ("medal_mayday_bronze", "Vappuvahti"),
    ("medal_mayday_silver", "Vapun vakiokasvo"),
    ("medal_mayday_gold", "Vappulegenda"),
    ("medal_mayday_sub", "%1$d vappua putkeen (%2$s)"),
    ("medal_indep_bronze", "Sinivalkoinen vuoro"),
    ("medal_indep_silver", "Itsenäisyyspäivän vahti"),
    ("medal_indep_gold", "Itsenäisyyspäivän legenda"),
    ("medal_indep_sub", "%1$d itsenäisyyspäivää putkeen (%2$s)"),
    ("medal_leap_title", "Karkauspäivän harvinaisuus"),
    ("medal_leap_sub", "Töissä karkauspäivänä 29.2.%1$d"),
    ("medal_grand_slam_title", "Pyhäpäivien Grand Slam"),
    ("medal_grand_slam_sub", "Pääsiäinen, juhannus, joulu &amp; uusivuosi %1$d"),
    ("medal_double_title", "Pyhäpäivien tupla"),
    ("medal_double_sub", "Töissä sekä juhannuksena että jouluna %1$d"),
    ("medal_double_streak_sub", "%1$d vuotta putkeen juhannus &amp; joulu (%2$s)"),
    ("medal_night_vet_title", "Yövuoroveteraani"),
    ("medal_night_vet_sub", "%1$d yövuoroa vuoden aikana"),
    ("medal_marathon_title", "Maratonputki"),
    ("medal_marathon_sub", "%1$d peräkkäistä työpäivää ilman välivapaata"),
    ("medal_turnaround_title", "Pikakääntöjen selviytyjä"),
    ("medal_turnaround_sub", "%1$d tiukkaa lepoväliä (&lt;11 h)"),
    ("medal_iron_health_title", "Rautakunto"),
    ("medal_iron_health_sub", "0 sairauspoissaolopäivää (%1$d kk katettu)"),
    ("medal_unit_nomad_title", "Osastokiertolainen"),
    ("medal_unit_nomad_sub", "Vuoroja %1$d eri toimipisteessä"),
    ("medal_rescue_angel_title", "Pelastava enkeli"),
    ("medal_rescue_angel_sub", "%1$d kirjattua kertakorvausta vuoden aikana"),
    ("medal_road_runner_title", "Maantiekiitäjä"),
    ("medal_road_runner_sub", "%1$s km kuljettuja työmatkoja vuodessa"),
]


def patch_strings_xml(path: Path, entries: list[tuple[str, str]], label: str) -> bool:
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
            print(f"  [VIRHE] </resources> ei löytynyt: {label}")
            return False
        text = text.replace("</resources>", "".join(to_append) + "</resources>", 1)
    if text != orig:
        write_text_keep_nl(path, text, nl)
        print(f"  [PÄIVITETTY] {label}")
        return True
    print(f"  [OK - jo sovellettu] {label}")
    return False


def write_holiday_medal_helper(path: Path) -> bool:
    norm_new = HOLIDAY_MEDAL_HELPER_KT.replace("\r\n", "\n")
    if path.exists():
        cur, nl = read_text_keep_nl(path)
        if cur == norm_new:
            print("  [OK - jo sovellettu] HolidayMedalHelper.kt")
            return False
        write_text_keep_nl(path, norm_new, nl)
        print("  [PÄIVITETTY] HolidayMedalHelper.kt")
        return True
    path.write_text(norm_new, encoding="utf-8", newline="\n")
    print("  [LUOTU] HolidayMedalHelper.kt")
    return True


def patch_ui_style_helper(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text
    if "fun medalRibbonColors(context: Context, styleKey: String, tier: Int)" in text:
        print("  [OK - jo sovellettu] UiStyleHelper.kt")
        return False

    # Jos aiempi pyhämitalipatchi on jo asentanut medalColors/medalMetalHex/medalRibbonHex, korvataan lohko laajennetulla
    old_block_pat = re.compile(
        r'    // === Pyhäpäivämitalien sävyt[\s\S]*?    fun medalRibbonHex\(context: Context, tier: Int\): String = when \(tier\) \{[\s\S]*?\n    \}'
    )
    if old_block_pat.search(text):
        text = old_block_pat.sub(lambda _m: UI_MEDAL_COLORS_BLOCK, text, count=1)
    else:
        anchor = "    fun otherLocationStrokeHex(context: Context): String = warningAccentHex(context)"
        if anchor not in text:
            print("  [VIRHE] otherLocationStrokeHex-ankkuria ei löytynyt: UiStyleHelper.kt")
            return False
        text = text.replace(anchor, anchor + "\n\n" + UI_MEDAL_COLORS_BLOCK, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] UiStyleHelper.kt")
        return True
    return False


def patch_settings_backup_manager(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text
    if "YearlyArchiveStore.archiveCompletedCachedMonths(context)" in text:
        print("  [OK - jo sovellettu] SettingsBackupManager.kt")
        return False

    anchor = '        return JSONObject().apply {\n'
    if anchor not in text:
        print("  [VIRHE] buildBackupJson return-ankkuria ei löytynyt: SettingsBackupManager.kt")
        return False
    text = text.replace(
        anchor,
        "        YearlyArchiveStore.archiveCompletedCachedMonths(context)\n" + anchor,
        1,
    )
    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] SettingsBackupManager.kt")
        return True
    return False


def patch_yearly_fun_stats_helper(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text
    if "HolidayMedalHelper.appendYearMedalsCard(" in text:
        print("  [OK - jo sovellettu] YearlyFunStatsHelper.kt")
        return False

    old_sig = """    fun appendFunStatsSection(
        context: Context,
        parent: LinearLayout,
        stats: YearlyFunStats,
        totalCommuteKm: Double
    ) {"""
    new_sig = """    fun appendFunStatsSection(
        context: Context,
        parent: LinearLayout,
        stats: YearlyFunStats,
        totalCommuteKm: Double,
        holidayMedals: List<HolidayMedalHelper.HolidayMedal> = emptyList()
    ) {"""
    if old_sig not in text:
        print("  [VIRHE] appendFunStatsSection-signatuuria ei löytynyt: YearlyFunStatsHelper.kt")
        return False
    text = text.replace(old_sig, new_sig, 1)

    anchor_profile_end = "        animateReveal(profileCard, delayMs = 20L, enabled = animEnabled)\n"
    if anchor_profile_end not in text:
        print("  [VIRHE] profileCard animateReveal-ankkuria ei löytynyt: YearlyFunStatsHelper.kt")
        return False
    text = text.replace(
        anchor_profile_end,
        anchor_profile_end
        + "\n        // 1b. Pyhäpäiväputkien ja vuorotyön saavutusmitalit (vain jos ansaittu)\n"
        + "        if (holidayMedals.isNotEmpty()) {\n"
        + "            HolidayMedalHelper.appendYearMedalsCard(context, parent, holidayMedals, animEnabled)\n"
        + "        }\n",
        1,
    )

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] YearlyFunStatsHelper.kt")
        return True
    return False


def patch_yearly_report_helper(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    full_medal_calc = """        val holidayMedals = if (includeComparison && workedDates.isNotEmpty()) {
            HolidayMedalHelper.computeYearMedals(
                context = context,
                year = year,
                coveredMonths = coveredMonths,
                nightCount = nightCount,
                sickDays = sickDates.size,
                unitsCount = units.size,
                longestWorkStreakDays = funStats?.longestWorkStreakDays ?: 0,
                shortRestCount = funStats?.shortRestCount ?: 0,
                compensationCount = extras.allowances.compensationCount,
                commuteTotalKm = extras.commuteTotalKm
            )
        } else {
            emptyList()
        }"""

    if "commuteTotalKm = extras.commuteTotalKm" in text and "holidayMedals = report.holidayMedals" in text:
        print("  [OK - jo sovellettu] YearlyReportHelper.kt")
        return False

    # 1. Lisää kenttä YearlyReportData-luokkaan, jos puuttuu
    if "val holidayMedals:" not in text:
        old_data = "        val extras: YearlyReportExtrasHelper.YearlyExtrasData? = null\n    )"
        new_data = (
            "        val extras: YearlyReportExtrasHelper.YearlyExtrasData? = null,\n"
            "        val holidayMedals: List<HolidayMedalHelper.HolidayMedal> = emptyList()\n"
            "    )"
        )
        if old_data not in text:
            print("  [VIRHE] YearlyReportData extras-ankkuria ei löytynyt: YearlyReportHelper.kt")
            return False
        text = text.replace(old_data, new_data, 1)

    # 2. Päivitä aiempi 2-argumenttinen kutsu TAI lisää uusi laskenta computeReport-metodiin
    old_short_calc = """        val holidayMedals = if (includeComparison && workedDates.isNotEmpty()) {
            HolidayMedalHelper.computeYearMedals(context, year)
        } else {
            emptyList()
        }"""
    if old_short_calc in text:
        text = text.replace(old_short_calc, full_medal_calc, 1)
    elif "HolidayMedalHelper.computeYearMedals(" not in text:
        anchor_ret_head = "        return YearlyReportData("
        old_ret = "            extras = extras\n        )"
        new_ret = "            extras = extras,\n            holidayMedals = holidayMedals\n        )"
        if anchor_ret_head not in text or old_ret not in text:
            print("  [VIRHE] return YearlyReportData-ankkuria ei löytynyt: YearlyReportHelper.kt")
            return False
        text = text.replace(anchor_ret_head, full_medal_calc + "\n\n" + anchor_ret_head, 1)
        text = text.replace(old_ret, new_ret, 1)

    # 3. Välitä mitalit appendFunStatsSection-kutsuun, jos puuttuu
    if "holidayMedals = report.holidayMedals" not in text:
        old_call = """                    YearlyFunStatsHelper.appendFunStatsSection(
                        context = context,
                        parent = contentHost,
                        stats = stats,
                        totalCommuteKm = funCommuteKm
                    )"""
        new_call = """                    YearlyFunStatsHelper.appendFunStatsSection(
                        context = context,
                        parent = contentHost,
                        stats = stats,
                        totalCommuteKm = funCommuteKm,
                        holidayMedals = report.holidayMedals
                    )"""
        if old_call not in text:
            print("  [VIRHE] appendFunStatsSection-kutsua ei löytynyt: YearlyReportHelper.kt")
            return False
        text = text.replace(old_call, new_call, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] YearlyReportHelper.kt")
        return True
    print("  [OK - jo sovellettu] YearlyReportHelper.kt")
    return False


def patch_native_shifts_view(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text
    if "HolidayMedalHelper.preloadYears(" in text and "HolidayMedalHelper.version" in text:
        print("  [OK - jo sovellettu] NativeShiftsView.kt")
        return False

    a_adj_end = "        return map to loadedKeys\n    }"
    if "HolidayMedalHelper.preloadYears(" not in text:
        a_demo_ret = """            NumeronCacheStore.buildMonthDisplayFromCachedShifts(demoShifts, nextYm.year, nextYm.monthValue)?.days?.let { map.putAll(it) }
            return map to loadedKeys"""
        if a_demo_ret in text:
            text = text.replace(
                a_demo_ret,
                "            NumeronCacheStore.buildMonthDisplayFromCachedShifts(demoShifts, nextYm.year, nextYm.monthValue)?.days?.let { map.putAll(it) }\n"
                "            HolidayMedalHelper.preloadYears(context, listOf(ym.year, prevYm.year, nextYm.year))\n"
                "            return map to loadedKeys",
                1,
            )
        if a_adj_end not in text:
            print("  [VIRHE] loadAdjacentMonthsCacheSync return-ankkuria ei löytynyt: NativeShiftsView.kt")
            return False
        text = text.replace(
            a_adj_end,
            "        HolidayMedalHelper.preloadYears(context, listOf(ym.year, prevYm.year, nextYm.year))\n"
            + a_adj_end,
            1,
        )

    a_demo_load = """            adjacentDayMap = adjMap
            adjacentLoadedMonths = emptySet()
            currentMonthLoaded = false
            renderCalendarGridIfChanged()"""
    if "HolidayMedalHelper.preloadYears(context, listOf(ym.year, prevYm.year, nextYm.year))\n            adjacentDayMap = adjMap" not in text:
        if a_demo_load in text:
            text = text.replace(
                a_demo_load,
                "            HolidayMedalHelper.preloadYears(context, listOf(ym.year, prevYm.year, nextYm.year))\n"
                + a_demo_load,
                1,
            )

    old_key = "        val notesVer = DayNotesManager.version\n"
    new_key = "        val notesVer = DayNotesManager.version\n        val medalVer = HolidayMedalHelper.version\n"
    if "val medalVer = HolidayMedalHelper.version" not in text:
        if old_key not in text:
            print("  [VIRHE] notesVer-ankkuria ei löytynyt: NativeShiftsView.kt")
            return False
        text = text.replace(old_key, new_key, 1)
        text = text.replace("|$notesVer|", "|$notesVer|$medalVer|", 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] NativeShiftsView.kt")
        return True
    return False


def patch_grid_renderer(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text
    if "HolidayMedalHelper.getCachedMedalForDate(" in text:
        if "LayoutParams(dp(12), dp(12))" in text:
            text = text.replace("LayoutParams(dp(12), dp(12))", "LayoutParams(dp(13), dp(13))", 1)
            write_text_keep_nl(path, text, nl)
            print("  [PÄIVITETTY] NativeShiftsGridRenderer.kt")
            return True
        print("  [OK - jo sovellettu] NativeShiftsGridRenderer.kt")
        return False

    anchor = "            if (shortRestMins != null) {"
    medal_block = """            val hasWorkForMedal = dayData?.shifts?.isNotEmpty() == true ||
                combinedMap[date.minusDays(1)]?.shifts?.any { ShiftDomainUtils.isOvernightShift(it) } == true
            val dayMedal = if (showHolidays && hasWorkForMedal) {
                HolidayMedalHelper.getCachedMedalForDate(context, date, hasWorkShift = true)
            } else {
                null
            }
            if (dayMedal != null) {
                topRow.addView(
                    HolidayMedalHelper.createGridMedalBadge(context, dayMedal, contentAlpha),
                    LayoutParams(dp(13), dp(13)).apply {
                        marginEnd = dp(2)
                    }
                )
            }

"""
    if anchor not in text:
        print("  [VIRHE] shortRestMins-ankkuria ei löytynyt: NativeShiftsGridRenderer.kt")
        return False
    text = text.replace(anchor, medal_block + anchor, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] NativeShiftsGridRenderer.kt")
        return True
    return False


def patch_week_list_sheet(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text
    if "HolidayMedalHelper.createWeekMedalRow(" in text:
        print("  [OK - jo sovellettu] NativeShiftsWeekListSheet.kt")
        return False

    old_io = """                ShiftRequestsHelper.loadDistinctUserRequests(context)
            }"""
    new_io = """                HolidayMedalHelper.preloadYears(context, listOf(wkMon.year, wkSun.year))
                ShiftRequestsHelper.loadDistinctUserRequests(context)
            }"""
    if "HolidayMedalHelper.preloadYears(context, listOf(wkMon.year, wkSun.year))" not in text:
        if old_io not in text:
            print("  [VIRHE] loadWeek IO-ankkuria ei löytynyt: NativeShiftsWeekListSheet.kt")
            return False
        text = text.replace(old_io, new_io, 1)

    anchor_empty = "            if (existingPersonalNote.isEmpty() && existingCompensation == null && incomingOvernightShifts.isEmpty() && entry.shifts.isEmpty() && entry.absences.isEmpty() && entry.comments.isEmpty() && mergedDayRequests.isEmpty() && (weekHasWorkOrAbsence || entry.otherRequests.isEmpty())) {"
    medal_ui = """            val hasWorkForMedal = entry.shifts.isNotEmpty() || incomingOvernightShifts.isNotEmpty()
            val entryMedal = if (showHolidays && hasWorkForMedal) {
                HolidayMedalHelper.getCachedMedalForDate(context, entry.date, hasWorkShift = true)
            } else {
                null
            }
            if (entryMedal != null) {
                dayHasContent = true
                dayCard.addView(
                    HolidayMedalHelper.createWeekMedalRow(context, entryMedal),
                    LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { topMargin = dp(6) }
                )
            }

"""
    if anchor_empty not in text:
        print("  [VIRHE] empty-day-ankkuria ei löytynyt: NativeShiftsWeekListSheet.kt")
        return False
    text = text.replace(anchor_empty, medal_ui + anchor_empty, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] NativeShiftsWeekListSheet.kt")
        return True
    return False


def patch_cache_invalidations(pkg: Path) -> int:
    changed = 0

    # NumeronCacheStore.kt
    p_ncs = pkg / "NumeronCacheStore.kt"
    t, nl = read_text_keep_nl(p_ncs)
    orig = t
    if "HolidayMedalHelper.invalidateCache()" not in t:
        a1 = "            YearlyArchiveStore.archiveMonth(context, data, onlyCompletedPast = true)"
        if a1 in t:
            t = t.replace(a1, a1 + "\n            HolidayMedalHelper.invalidateCache()", 1)
        a_clear_end = """        synchronized(requestsMemLock) {
            cachedRequestsByFilter.clear()
            requestsCacheVersion++
        }"""
        if a_clear_end in t:
            t = t.replace(a_clear_end, a_clear_end + "\n        HolidayMedalHelper.invalidateCache()", 1)
    if t != orig:
        write_text_keep_nl(p_ncs, t, nl)
        print("  [PÄIVITETTY] NumeronCacheStore.kt")
        changed += 1
    else:
        print("  [OK - jo sovellettu] NumeronCacheStore.kt")

    # YearlyArchiveStore.kt
    p_yas = pkg / "YearlyArchiveStore.kt"
    t, nl = read_text_keep_nl(p_yas)
    orig = t
    if "HolidayMedalHelper.invalidateCache()" not in t:
        a_persist = """            ShiftDomainUtils.writeFileAtomically(archiveFile(appCtx), raw)
            true"""
        if a_persist in t:
            t = t.replace(
                a_persist,
                "            ShiftDomainUtils.writeFileAtomically(archiveFile(appCtx), raw)\n"
                "            HolidayMedalHelper.invalidateCache()\n"
                "            true",
                1,
            )
        a_clr = """            try {
                archiveFile(appCtx).delete()
            } catch (_: Exception) {
            }"""
        if a_clr in t:
            t = t.replace(a_clr, a_clr + "\n            HolidayMedalHelper.invalidateCache()", 1)
    if t != orig:
        write_text_keep_nl(p_yas, t, nl)
        print("  [PÄIVITETTY] YearlyArchiveStore.kt")
        changed += 1
    else:
        print("  [OK - jo sovellettu] YearlyArchiveStore.kt")

    # DemoModeHelper.kt
    p_dmh = pkg / "DemoModeHelper.kt"
    t, nl = read_text_keep_nl(p_dmh)
    orig = t
    if "HolidayMedalHelper.invalidateCache()" not in t:
        a_demo_clr = "        AppAnnouncementsHelper.clearDemoState()"
        if a_demo_clr in t:
            t = t.replace(a_demo_clr, a_demo_clr + "\n        HolidayMedalHelper.invalidateCache()", 1)
    if t != orig:
        write_text_keep_nl(p_dmh, t, nl)
        print("  [PÄIVITETTY] DemoModeHelper.kt")
        changed += 1
    else:
        print("  [OK - jo sovellettu] DemoModeHelper.kt")

    return changed


def main() -> int:
    root = find_repo_root()
    if root is None:
        print("[VIRHE] Projektin juurihakemistoa ei löytynyt.")
        return 1

    pkg = root / "app/src/main/java/fi/numeron/vuorovahti"
    res = root / "app/src/main/res"
    changed = 0

    for rel, entries in [
        ("values/strings.xml", EN_STRINGS),
        ("values-fi/strings.xml", FI_STRINGS),
    ]:
        p = res / rel
        if not p.exists():
            print(f"[VIRHE] Tiedostoa ei löytynyt: {rel}")
            return 1
        if patch_strings_xml(p, entries, rel):
            changed += 1

    if write_holiday_medal_helper(pkg / "HolidayMedalHelper.kt"):
        changed += 1

    for fname, fn in [
        ("UiStyleHelper.kt", patch_ui_style_helper),
        ("SettingsBackupManager.kt", patch_settings_backup_manager),
        ("YearlyFunStatsHelper.kt", patch_yearly_fun_stats_helper),
        ("YearlyReportHelper.kt", patch_yearly_report_helper),
        ("NativeShiftsView.kt", patch_native_shifts_view),
        ("NativeShiftsGridRenderer.kt", patch_grid_renderer),
        ("NativeShiftsWeekListSheet.kt", patch_week_list_sheet),
    ]:
        p = pkg / fname
        if not p.exists():
            print(f"[VIRHE] Tiedostoa ei löytynyt: {fname}")
            return 1
        if fn(p):
            changed += 1

    changed += patch_cache_invalidations(pkg)

    print(f"\nValmis! Muokattuja/luotuja tiedostoja: {changed}.")
    print("Huom: app/build.gradle.kts-versiota ei korotettu, koska build.yml hoitaa versionkorotuksen.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
