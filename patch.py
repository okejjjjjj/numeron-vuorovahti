#!/usr/bin/env python3
# Numeron Vuorovahti - Vuosikoosteen nippelitiedot, animoitu profiilimaskotti & Suomen työmatkakartta (patch.py)
#
# 1. YearlyFunStatsHelper.kt (uusi):
#    - Laskee paikallisesta datasta vuoden profiilin (6 erilaista animoitua vektorimaskottia, 0 Kt kuvaresursseja),
#      pisimmän työ- ja vapaaputken, pisimmän/lyhimmän työpäivän, lyhyet lepovälit / tiukimman palautumisen,
#      ahkerimman/kevyimmän kuukauden, työteliäimmän viikonpäivän, vapaat viikonloput, pyhäpäivät töissä,
#      aikaisimman/myöhäisimmän kellonajan sekä työajan 24 h vuorokausina.
#    - Piirtää kuljetun työmatkan animoituna reittinä Suomen vektorikartalle (lähtö Helsinki ↔ sopivin
#      edestakainen kaupunki, tai Utsjoki-kerroin), maapallon ympärysmitan osuuden sekä kulkutavan
#      valitsimen (Auto 60 km/h · Pyörä 18 km/h · Kävely 5 km/h) matka-aika-arvioineen.
#    - Kaikki värit tulevat 100 % UiStyleHelperistä (vaalea / tumma / AMOLED), eikä koske PDF/CSV-vienteihin.
# 2. YearlyReportHelper.kt:
#    - Lisää `funStats: YearlyFunStatsHelper.YearlyFunStats? = null` `YearlyReportData`-malliin ja
#      laskee sen `computeReport`-metodissa.
#    - Näyttää nippeliosion vuosikoosteen lopussa sovelluksen näkymässä.
# 3. SettingsBackupManager.kt:
#    - Lisää `yearly_commute_mode` varmuuskopioitaviin asetuksiin.
# 4. values/strings.xml & values-fi/strings.xml:
#    - Lisää `weekdays_full`-taulukon ja kaikki nippeliosion tekstit suomeksi ja englanniksi.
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


YEARLY_FUN_STATS_HELPER_KT = r'''package fi.numeron.vuorovahti

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PathMeasure
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.provider.Settings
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
import java.util.Locale
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

/**
 * Vuosikoosteen leikkimieliset nippelitiedot, vuoden profiili + vektorimaskotti
 * sekä animoitu Suomen työmatkakartta (Auto / Pyörä / Kävely).
 * Näytetään vain sovelluksen vuosikoostenäkymässä (ei PDF/CSV-vienneissä).
 */
internal object YearlyFunStatsHelper {

    const val PREF_COMMUTE_MODE = "yearly_commute_mode"
    private const val EARTH_CIRCUMFERENCE_KM = 40075.0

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
        val latestEndWasOvernight: Boolean
    )

    private data class CommuteCity(
        val name: String,
        val nx: Float,
        val ny: Float,
        val roundTripKm: Int
    )

    private val HELSINKI = CommuteCity("Helsinki", 0.439f, 0.966f, 0)

    private val FINLAND_CITIES = listOf(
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
    private val FINLAND_BORDER = floatArrayOf(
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

        val shiftBounds = ArrayList<Pair<ZonedDateTime, ZonedDateTime>>(totalShifts)
        val holidaysMap = FinnishHolidays.getHolidaysForYear(context, year)
        var holidaysWorkedCount = 0
        val holidayNames = LinkedHashSet<String>()

        for (date in allDays.keys.sorted()) {
            val day = allDays[date] ?: continue
            if (day.shifts.isEmpty()) continue

            workedDates.add(date)
            var dayMins = 0
            for (sh in day.shifts) {
                val mins = ShiftDomainUtils.shiftDurationMinutes(date, sh)
                dayMins += mins
                monthMinutes[date.monthValue] += mins
                weekdayCounts[date.dayOfWeek.value]++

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

                shiftBounds.add(ShiftDomainUtils.resolveShiftZonedBounds(date, sh.startMinutes, sh.endMinutes))
            }

            if (dayMins > longestDayMinutes) {
                longestDayMinutes = dayMins
                longestDayDate = date
            }
            if (dayMins in 1 until shortestDayMinutes) {
                shortestDayMinutes = dayMins
                shortestDayDate = date
            }

            val holName = holidaysMap[date]
            if (holName != null) {
                holidaysWorkedCount++
                holidayNames.add(holName)
            }
        }

        // Putket: pisin työputki & pisin vapaaputki (vain katettujen kuukausien sisällä,
        // jotta puuttuva kuukausi ei synnytä keinotekoista vapaaputkea).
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

        val today = LocalDate.now()
        val endOfYear = LocalDate.of(year, 12, 31)
        val streakLimitDate = if (year == today.year && today.isBefore(endOfYear)) today else endOfYear

        var prevCoveredDate: LocalDate? = null
        for (m in 1..12) {
            if (m !in coveredMonths) {
                curWork = 0
                curWorkStart = null
                curOff = 0
                curOffStart = null
                prevCoveredDate = null
                continue
            }
            val ym = YearMonth.of(year, m)
            for (dNum in 1..ym.lengthOfMonth()) {
                val d = LocalDate.of(year, m, dNum)
                if (d.isAfter(streakLimitDate)) break
                if (prevCoveredDate != null && prevCoveredDate.plusDays(1) != d) {
                    curWork = 0
                    curWorkStart = null
                    curOff = 0
                    curOffStart = null
                }
                prevCoveredDate = d

                if (d in workedDates) {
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
                    if (curOff == 0) curOffStart = d
                    curOff++
                    if (curOff > bestOff) {
                        bestOff = curOff
                        bestOffStart = curOffStart
                        bestOffEnd = d
                    }
                    curWork = 0
                    curWorkStart = null
                }
            }
        }

        // Vapaat viikonloput (molemmat la ja su katetuissa kuukausissa)
        var coveredWeekends = 0
        var freeWeekends = 0
        var sat = LocalDate.of(year, 1, 1)
        while (sat.dayOfWeek != DayOfWeek.SATURDAY) {
            sat = sat.plusDays(1)
        }
        while (sat.year == year) {
            val sun = sat.plusDays(1)
            val sunInYear = sun.year == year
            if (sat.monthValue in coveredMonths && (!sunInYear || sun.monthValue in coveredMonths)) {
                coveredWeekends++
                if (sat !in workedDates && (!sunInYear || sun !in workedDates)) {
                    freeWeekends++
                }
            }
            sat = sat.plusWeeks(1)
        }

        // Lyhyet lepovälit (< 11 h) & tiukin lepoväli
        var shortRestCount = 0
        var shortestRestMinutes: Int? = null
        if (shiftBounds.size >= 2) {
            shiftBounds.sortBy { it.first }
            var prevEnd = shiftBounds[0].second
            for (i in 1 until shiftBounds.size) {
                val (sZdt, eZdt) = shiftBounds[i]
                val gapMins = Duration.between(prevEnd, sZdt).toMinutes().toInt()
                if (gapMins > 15) {
                    if (gapMins < 11 * 60) {
                        shortRestCount++
                    }
                    if (gapMins <= 48 * 60) {
                        if (shortestRestMinutes == null || gapMins < shortestRestMinutes) {
                            shortestRestMinutes = gapMins
                        }
                    }
                }
                if (eZdt.isAfter(prevEnd)) {
                    prevEnd = eZdt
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
            latestEndWasOvernight = effLatestOvernight
        )
    }

    private fun formatDecimal(value: Double, en: Boolean, decimals: Int = 1): String {
        val sep = if (en) "." else ","
        val safe = if (value.isFinite() && value >= 0.0) value else 0.0
        val fmt = if (decimals <= 0) "%,.0f" else "%,.${decimals}f"
        return String.format(Locale.US, fmt, safe).replace(",", " ").replace(".", sep)
    }

    private fun formatClockMinutes(mins: Int): String {
        val norm = if (mins == 24 * 60) 0 else mins.coerceIn(0, 24 * 60 - 1)
        return String.format(Locale.US, "%d:%02d", norm / 60, norm % 60)
    }

    private fun formatRestDuration(context: Context, mins: Int): String {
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

    private fun pickCommuteCity(totalKm: Double): Pair<CommuteCity, Double?> {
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

    fun appendFunStatsSection(
        context: Context,
        parent: LinearLayout,
        stats: YearlyFunStats,
        totalCommuteKm: Double
    ) {
        fun dp(v: Int): Int = context.dp(v)

        val en = DemoModeHelper.isEnglish(context)
        val altBg = UiStyleHelper.cardAltHex(context)
        val cardBg = UiStyleHelper.cardHex(context)
        val accentHex = UiStyleHelper.accentHex(context)
        val accentColor = UiStyleHelper.parseColorCached(accentHex)
        val primaryColor = UiStyleHelper.parseColorCached(UiStyleHelper.textPrimaryHex(context))
        val secondaryColor = UiStyleHelper.parseColorCached(UiStyleHelper.textSecondaryHex(context))
        val mutedColor = UiStyleHelper.parseColorCached(UiStyleHelper.textMutedHex(context))
        val animEnabled = areAnimationsEnabled(context)

        val sectionHeader = TextView(context).apply {
            text = DemoModeHelper.str(context, R.string.yearly_fun_section_header)
            setTextColor(accentColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            setTypeface(typeface, Typeface.BOLD)
            isAllCaps = true
            letterSpacing = 0.05f
            setPadding(0, dp(6), 0, dp(6))
        }
        parent.addView(sectionHeader)

        // 1. Vuoden profiilikortti + kevyesti animoitu vektorimaskotti
        val (profileAccentHex, profileTitleRes, profileSubText) = when (stats.profileKind) {
            ProfileKind.NIGHT_OWL -> Triple(
                UiStyleHelper.requestColors(context).third,
                R.string.yearly_profile_night_owl,
                DemoModeHelper.str(context, R.string.yearly_profile_night_owl_sub, stats.profileMetric1, stats.profileMetric2)
            )
            ProfileKind.HOLIDAY_HERO -> Triple(
                UiStyleHelper.warningIconHex(context),
                R.string.yearly_profile_holiday_hero,
                DemoModeHelper.str(context, R.string.yearly_profile_holiday_hero_sub, stats.profileMetric1)
            )
            ProfileKind.UNIT_EXPLORER -> Triple(
                UiStyleHelper.positiveTextHex(context),
                R.string.yearly_profile_unit_explorer,
                DemoModeHelper.str(context, R.string.yearly_profile_unit_explorer_sub, stats.profileMetric1)
            )
            ProfileKind.EVENING_FOX -> Triple(
                UiStyleHelper.accentAltHex(context),
                R.string.yearly_profile_evening_fox,
                DemoModeHelper.str(context, R.string.yearly_profile_evening_fox_sub, stats.profileMetric1)
            )
            ProfileKind.EARLY_BIRD -> Triple(
                UiStyleHelper.positiveTextHex(context),
                R.string.yearly_profile_early_bird,
                DemoModeHelper.str(context, R.string.yearly_profile_early_bird_sub, stats.profileMetric1)
            )
            ProfileKind.STEADY_ANCHOR -> Triple(
                accentHex,
                R.string.yearly_profile_steady,
                DemoModeHelper.str(context, R.string.yearly_profile_steady_sub, stats.profileMetric1)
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
            setPadding(dp(12), dp(10), dp(12), dp(10))
        }
        val mascotView = ProfileMascotView(context, stats.profileKind, profileAccentHex, animEnabled)
        profileCard.addView(
            mascotView,
            LayoutParams(dp(50), dp(50)).apply { marginEnd = dp(12) }
        )

        val profileTextCol = LinearLayout(context).apply { orientation = VERTICAL }
        profileTextCol.addView(
            TextView(context).apply {
                text = DemoModeHelper.str(context, R.string.yearly_profile_kicker)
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
                setPadding(0, dp(1), 0, dp(2))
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
        parent.addView(profileCard, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(8) })
        animateReveal(profileCard, delayMs = 20L, enabled = animEnabled)

        // 2. Nippelifaktojen kortti
        val posDotHex = UiStyleHelper.positiveTextHex(context)
        val warnDotHex = UiStyleHelper.warningIconHex(context)
        val negDotHex = UiStyleHelper.negativeTextHex(context)
        val reqDotHex = UiStyleHelper.requestColors(context).third
        val infoDotHex = accentHex

        val factRows = ArrayList<Triple<String, String, String>>()

        // Työaika täysinä 24 h vuorokausina
        val days24h = stats.totalMinutes / 1440.0
        if (days24h >= 0.5) {
            factRows.add(
                Triple(
                    infoDotHex,
                    DemoModeHelper.str(context, R.string.yearly_fun_work_24h),
                    DemoModeHelper.str(context, R.string.yearly_fun_work_24h_val, formatDecimal(days24h, en, 1))
                )
            )
        }

        // Pisin työputki
        if (stats.longestWorkStreakDays >= 2) {
            val range = formatShortDateRange(stats.longestWorkStreakStart, stats.longestWorkStreakEnd)
            factRows.add(
                Triple(
                    warnDotHex,
                    DemoModeHelper.str(context, R.string.yearly_fun_longest_work_streak),
                    DemoModeHelper.str(context, R.string.yearly_fun_days_with_range, stats.longestWorkStreakDays, range)
                )
            )
        }

        // Pisin vapaaputki
        if (stats.longestOffStreakDays >= 2) {
            val range = formatShortDateRange(stats.longestOffStreakStart, stats.longestOffStreakEnd)
            factRows.add(
                Triple(
                    posDotHex,
                    DemoModeHelper.str(context, R.string.yearly_fun_longest_off_streak),
                    DemoModeHelper.str(context, R.string.yearly_fun_days_with_range, stats.longestOffStreakDays, range)
                )
            )
        }

        // Pisin ja lyhin työpäivä
        if (stats.longestDayMinutes > 0 && stats.longestDayDate != null) {
            val hStr = ShiftDomainUtils.formatHoursDecimal(stats.longestDayMinutes, en)
            val dStr = stats.longestDayDate.format(ShiftDomainUtils.FMT_SHORT_DATE)
            factRows.add(
                Triple(
                    warnDotHex,
                    DemoModeHelper.str(context, R.string.yearly_fun_longest_day),
                    "$hStr h ($dStr)"
                )
            )
        }
        if (stats.shortestDayMinutes in 1 until stats.longestDayMinutes && stats.shortestDayDate != null) {
            val hStr = ShiftDomainUtils.formatHoursDecimal(stats.shortestDayMinutes, en)
            val dStr = stats.shortestDayDate.format(ShiftDomainUtils.FMT_SHORT_DATE)
            factRows.add(
                Triple(
                    posDotHex,
                    DemoModeHelper.str(context, R.string.yearly_fun_shortest_day),
                    "$hStr h ($dStr)"
                )
            )
        }

        // Lyhyet lepovälit / tiukin palautuminen
        if (stats.shortRestCount > 0 && stats.shortestRestMinutes != null) {
            factRows.add(
                Triple(
                    negDotHex,
                    DemoModeHelper.str(context, R.string.yearly_fun_short_rests),
                    DemoModeHelper.str(
                        context,
                        R.string.yearly_fun_short_rests_val,
                        stats.shortRestCount,
                        formatRestDuration(context, stats.shortestRestMinutes)
                    )
                )
            )
        } else if (stats.shortestRestMinutes != null) {
            factRows.add(
                Triple(
                    posDotHex,
                    DemoModeHelper.str(context, R.string.yearly_fun_tightest_rest),
                    formatRestDuration(context, stats.shortestRestMinutes)
                )
            )
        }

        // Ahkerin & kevyin kuukausi
        val monthNames = DemoModeHelper.strArray(context, R.array.months_full)
        if (stats.busiestMonth != null && stats.busiestMonth in 1..12) {
            val mName = monthNames.getOrElse(stats.busiestMonth - 1) { stats.busiestMonth.toString() }
            val hStr = ShiftDomainUtils.formatHoursDecimal(stats.busiestMonthMinutes, en)
            factRows.add(
                Triple(
                    infoDotHex,
                    DemoModeHelper.str(context, R.string.yearly_fun_busiest_month),
                    "$mName • $hStr h"
                )
            )
        }
        if (stats.lightestMonth != null && stats.lightestMonth != stats.busiestMonth && stats.lightestMonth in 1..12) {
            val mName = monthNames.getOrElse(stats.lightestMonth - 1) { stats.lightestMonth.toString() }
            val hStr = ShiftDomainUtils.formatHoursDecimal(stats.lightestMonthMinutes, en)
            factRows.add(
                Triple(
                    posDotHex,
                    DemoModeHelper.str(context, R.string.yearly_fun_lightest_month),
                    "$mName • $hStr h"
                )
            )
        }

        // Työteliäin viikonpäivä
        val fullWeekdays = DemoModeHelper.strArray(context, R.array.weekdays_full)
        if (stats.busiestWeekdayIso != null && stats.busiestWeekdayIso in 1..7 && stats.busiestWeekdayCount > 0) {
            val wName = fullWeekdays.getOrElse(stats.busiestWeekdayIso - 1) { "" }
            val shWord = DemoModeHelper.str(context, if (stats.busiestWeekdayCount == 1) R.string.shift_word_one else R.string.shift_word_many)
            factRows.add(
                Triple(
                    reqDotHex,
                    DemoModeHelper.str(context, R.string.yearly_fun_busiest_weekday),
                    "$wName • ${stats.busiestWeekdayCount} $shWord"
                )
            )
        }

        // Vapaat viikonloput
        if (stats.coveredWeekendsCount > 0) {
            factRows.add(
                Triple(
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
                Triple(
                    warnDotHex,
                    DemoModeHelper.str(context, R.string.yearly_fun_holidays_worked),
                    detail
                )
            )
        }

        // Aikaisin startti & myöhäisin lopetus
        if (stats.earliestStartMinutes != null && stats.latestEndMinutes != null) {
            val earlyStr = formatClockMinutes(stats.earliestStartMinutes)
            val lateStr = formatClockMinutes(stats.latestEndMinutes)
            val timeSummary = if (stats.latestEndWasOvernight) {
                DemoModeHelper.str(context, R.string.yearly_fun_clock_extremes_overnight, earlyStr, lateStr)
            } else {
                "$earlyStr  /  $lateStr"
            }
            factRows.add(
                Triple(
                    infoDotHex,
                    DemoModeHelper.str(context, R.string.yearly_fun_clock_extremes),
                    timeSummary
                )
            )
        }

        if (factRows.isNotEmpty()) {
            val factsCard = LinearLayout(context).apply {
                orientation = VERTICAL
                background = UiStyleHelper.hairlineBg(context, altBg, 12f)
                setPadding(dp(12), dp(8), dp(12), dp(8))
            }
            factRows.forEachIndexed { idx, (dotHex, label, value) ->
                val row = LinearLayout(context).apply {
                    orientation = HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(0, dp(4), 0, dp(4))
                }
                val dot = View(context).apply {
                    background = GradientDrawable().apply {
                        shape = GradientDrawable.OVAL
                        setColor(UiStyleHelper.parseColorCached(dotHex))
                    }
                }
                row.addView(dot, LayoutParams(dp(7), dp(7)).apply { marginEnd = dp(8) })
                row.addView(
                    TextView(context).apply {
                        text = label
                        setTextColor(secondaryColor)
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.2f)
                    },
                    LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(8) }
                )
                row.addView(
                    TextView(context).apply {
                        text = value
                        setTextColor(primaryColor)
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.2f)
                        setTypeface(typeface, Typeface.BOLD)
                        gravity = Gravity.END
                        UiStyleHelper.applyTabularNums(this)
                    }
                )
                factsCard.addView(row)
                if (idx < factRows.lastIndex) {
                    factsCard.addView(
                        View(context).apply {
                            setBackgroundColor(UiStyleHelper.parseColorCached(UiStyleHelper.hairlineHex(context)))
                        },
                        LayoutParams(LayoutParams.MATCH_PARENT, 1)
                    )
                }
                animateReveal(row, delayMs = 45L + idx * 28L, enabled = animEnabled)
            }
            parent.addView(factsCard, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(8) })
        }

        // 3. Suomen työmatkakartta + kulkutavan valitsin (Auto / Pyörä / Kävely)
        if (totalCommuteKm >= 1.0) {
            val (targetCity, multiplier) = pickCommuteCity(totalCommuteKm)
            val earthPct = (totalCommuteKm / EARTH_CIRCUMFERENCE_KM) * 100.0
            val earthPctStr = formatDecimal(earthPct, en, if (earthPct >= 10.0) 1 else 2)

            val mapCard = LinearLayout(context).apply {
                orientation = VERTICAL
                background = UiStyleHelper.hairlineBg(context, altBg, 12f)
                setPadding(dp(12), dp(10), dp(12), dp(10))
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
                LayoutParams(dp(110), dp(184)).apply { marginEnd = dp(12) }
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
                    setPadding(0, dp(2), 0, dp(3))
                }
            )

            val routeDescText = if (multiplier != null) {
                DemoModeHelper.str(
                    context,
                    R.string.yearly_fun_map_route_mult,
                    formatDecimal(multiplier, en, 1),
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
                    setPadding(0, dp(6), 0, dp(8))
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
                setPadding(0, dp(2), 0, dp(1))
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
                val hoursStr = formatDecimal(hours, en, if (hours >= 100.0) 0 else 1)
                val daysStr = formatDecimal(days, en, 1)
                val speedInt = mode.speedKmh.toInt()
                val mainStr = if (days >= 0.5) {
                    DemoModeHelper.str(context, R.string.yearly_fun_travel_time_val_days, hoursStr, daysStr)
                } else {
                    DemoModeHelper.str(context, R.string.yearly_fun_travel_time_val_hours, hoursStr)
                }
                val subStr = DemoModeHelper.str(context, R.string.yearly_fun_travel_speed_note, speedInt)
                travelTimeValTv.text = mainStr
                travelTimeSubTv.text = subStr
                if (animateChange && animEnabled) {
                    travelTimeValTv.animate().cancel()
                    travelTimeValTv.alpha = 0.35f
                    travelTimeValTv.translationY = dp(4).toFloat()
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
                    setPadding(dp(4), 0, dp(4), 0)
                    minWidth = 0
                    minimumWidth = 0
                    minHeight = 0
                    minimumHeight = dp(30)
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
                    topMargin = dp(10)
                }
            )
            parent.addView(mapCard, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(8) })
            animateReveal(mapCard, delayMs = 90L, enabled = animEnabled)
        }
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
'''

EN_STRINGS = [
    ("yearly_fun_section_header", "YEAR IN FUN FACTS"),
    ("yearly_profile_kicker", "YOUR YEAR PROFILE"),
    ("yearly_profile_night_owl", "Night Owl"),
    ("yearly_profile_night_owl_sub", "%1$d night shifts (%2$d %% of the year)"),
    ("yearly_profile_holiday_hero", "Holiday Hero"),
    ("yearly_profile_holiday_hero_sub", "On duty on %1$d public holidays or eves"),
    ("yearly_profile_unit_explorer", "Unit Explorer"),
    ("yearly_profile_unit_explorer_sub", "Worked across %1$d different units this year"),
    ("yearly_profile_evening_fox", "Evening Fox"),
    ("yearly_profile_evening_fox_sub", "%1$d %% of your shifts were evening shifts"),
    ("yearly_profile_early_bird", "Early Bird"),
    ("yearly_profile_early_bird_sub", "%1$d %% of your shifts were morning shifts"),
    ("yearly_profile_steady", "Steady All-Rounder"),
    ("yearly_profile_steady_sub", "Balanced mix across %1$d shifts"),
    ("yearly_fun_work_24h", "Total time in full days"),
    ("yearly_fun_work_24h_val", "%1$s days (24 h)"),
    ("yearly_fun_longest_work_streak", "Longest work streak"),
    ("yearly_fun_longest_off_streak", "Longest break"),
    ("yearly_fun_days_with_range", "%1$d d (%2$s)"),
    ("yearly_fun_longest_day", "Longest workday"),
    ("yearly_fun_shortest_day", "Shortest workday"),
    ("yearly_fun_short_rests", "Quick turnarounds (&lt;11 h)"),
    ("yearly_fun_short_rests_val", "%1$d × • min %2$s"),
    ("yearly_fun_tightest_rest", "Shortest rest between shifts"),
    ("yearly_fun_busiest_month", "Busiest month"),
    ("yearly_fun_lightest_month", "Lightest month"),
    ("yearly_fun_busiest_weekday", "Busiest weekday"),
    ("yearly_fun_free_weekends", "Full weekends off"),
    ("yearly_fun_holidays_worked", "Holidays worked"),
    ("yearly_fun_holidays_count", "%1$d holidays"),
    ("yearly_fun_holidays_with_names", "%1$d (e.g. %2$s)"),
    ("yearly_fun_clock_extremes", "Earliest start / latest end"),
    ("yearly_fun_clock_extremes_overnight", "%1$s / %2$s (+1 d)"),
    ("yearly_fun_map_kicker", "COMMUTE ON THE MAP"),
    ("yearly_fun_map_route_match", "Matches Helsinki ↔ %1$s round trip (~%2$d km)"),
    ("yearly_fun_map_route_mult", "%1$s × Helsinki ↔ %2$s round trip"),
    ("yearly_fun_earth_pct", "%1$s %% around the Earth"),
    ("yearly_fun_travel_time_label", "Estimated commute time"),
    ("yearly_fun_travel_time_val_days", "~%1$s h (%2$s d)"),
    ("yearly_fun_travel_time_val_hours", "~%1$s h"),
    ("yearly_fun_travel_speed_note", "At avg %1$d km/h"),
    ("yearly_commute_mode_car", "Car"),
    ("yearly_commute_mode_bike", "Bike"),
    ("yearly_commute_mode_walk", "Walk"),
]

FI_STRINGS = [
    ("yearly_fun_section_header", "VUODEN NIPPELIT"),
    ("yearly_profile_kicker", "VUODEN PROFIILI"),
    ("yearly_profile_night_owl", "Yökyöpeli"),
    ("yearly_profile_night_owl_sub", "%1$d yövuoroa (%2$d %% vuodesta)"),
    ("yearly_profile_holiday_hero", "Pyhäpäivien luottopakki"),
    ("yearly_profile_holiday_hero_sub", "Töissä %1$d pyhäpäivänä tai aattona"),
    ("yearly_profile_unit_explorer", "Osastojen kiertolainen"),
    ("yearly_profile_unit_explorer_sub", "Vuoroja %1$d eri toimipisteessä"),
    ("yearly_profile_evening_fox", "Iltavirkku"),
    ("yearly_profile_evening_fox_sub", "%1$d %% vuoroista iltavuoroja"),
    ("yearly_profile_early_bird", "Aamuvirkku"),
    ("yearly_profile_early_bird_sub", "%1$d %% vuoroista aamuvuoroja"),
    ("yearly_profile_steady", "Tasaisen varma suorittaja"),
    ("yearly_profile_steady_sub", "Monipuolinen kattaus (%1$d vuoroa)"),
    ("yearly_fun_work_24h", "Työaika vuorokausina"),
    ("yearly_fun_work_24h_val", "%1$s vrk (24 h)"),
    ("yearly_fun_longest_work_streak", "Pisin työputki"),
    ("yearly_fun_longest_off_streak", "Pisin vapaaputki"),
    ("yearly_fun_days_with_range", "%1$d pv (%2$s)"),
    ("yearly_fun_longest_day", "Pisin työpäivä"),
    ("yearly_fun_shortest_day", "Lyhin työpäivä"),
    ("yearly_fun_short_rests", "Tiukat lepovälit (&lt;11 h)"),
    ("yearly_fun_short_rests_val", "%1$d kpl • lyhin %2$s"),
    ("yearly_fun_tightest_rest", "Lyhin palautumisaika"),
    ("yearly_fun_busiest_month", "Ahkerin kuukausi"),
    ("yearly_fun_lightest_month", "Kevyin kuukausi"),
    ("yearly_fun_busiest_weekday", "Työteliäin viikonpäivä"),
    ("yearly_fun_free_weekends", "Vapaat viikonloput"),
    ("yearly_fun_holidays_worked", "Pyhäpäivät töissä"),
    ("yearly_fun_holidays_count", "%1$d pyhäpäivää"),
    ("yearly_fun_holidays_with_names", "%1$d (mm. %2$s)"),
    ("yearly_fun_clock_extremes", "Aikaisin alku / myöhäisin loppu"),
    ("yearly_fun_clock_extremes_overnight", "%1$s / %2$s (+1 pv)"),
    ("yearly_fun_map_kicker", "TYÖMATKA KARTALLA"),
    ("yearly_fun_map_route_match", "Vastaa väliä Helsinki ↔ %1$s edestakaisin (~%2$d km)"),
    ("yearly_fun_map_route_mult", "%1$s × Helsinki ↔ %2$s edestakaisin"),
    ("yearly_fun_earth_pct", "%1$s %% maapallon ympärysmitasta"),
    ("yearly_fun_travel_time_label", "Arvioitu matka-aika"),
    ("yearly_fun_travel_time_val_days", "~%1$s h (%2$s vrk)"),
    ("yearly_fun_travel_time_val_hours", "~%1$s h"),
    ("yearly_fun_travel_speed_note", "Keskinopeudella %1$d km/h"),
    ("yearly_commute_mode_car", "Auto"),
    ("yearly_commute_mode_bike", "Pyörä"),
    ("yearly_commute_mode_walk", "Kävely"),
]

EN_WEEKDAYS_ARRAY = """    <string-array name="weekdays_full">
        <item>Monday</item>
        <item>Tuesday</item>
        <item>Wednesday</item>
        <item>Thursday</item>
        <item>Friday</item>
        <item>Saturday</item>
        <item>Sunday</item>
    </string-array>
"""

FI_WEEKDAYS_ARRAY = """    <string-array name="weekdays_full">
        <item>Maanantai</item>
        <item>Tiistai</item>
        <item>Keskiviikko</item>
        <item>Torstai</item>
        <item>Perjantai</item>
        <item>Lauantai</item>
        <item>Sunnuntai</item>
    </string-array>
"""


def patch_strings_xml(path: Path, entries: list[tuple[str, str]], array_block: str, label: str) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text
    to_append = []

    if 'name="weekdays_full"' not in text:
        to_append.append(array_block)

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


def write_fun_stats_helper(path: Path) -> bool:
    norm_new = YEARLY_FUN_STATS_HELPER_KT.replace("\r\n", "\n")
    if path.exists():
        cur, nl = read_text_keep_nl(path)
        if cur == norm_new:
            print("  [OK - jo sovellettu] YearlyFunStatsHelper.kt")
            return False
        write_text_keep_nl(path, norm_new, nl)
        print("  [PÄIVITETTY] YearlyFunStatsHelper.kt")
        return True
    path.write_text(norm_new, encoding="utf-8", newline="\n")
    print("  [LUOTU] YearlyFunStatsHelper.kt")
    return True


def patch_yearly_report_helper(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    if "YearlyFunStatsHelper.appendFunStatsSection(" in text and "val funStats:" in text:
        print("  [OK - jo sovellettu] YearlyReportHelper.kt")
        return False

    # 1. Lisää funStats-kenttä YearlyReportData-luokkaan (toimii sekä missingMonths-kentällä että ilman)
    if "val funStats:" not in text:
        pat_data = re.compile(
            r'(data class YearlyReportData\([\s\S]*?)(\n    \))'
        )
        m = pat_data.search(text)
        if not m:
            print("  [VIRHE] YearlyReportData-määrittelyä ei löytynyt: YearlyReportHelper.kt")
            return False
        body = m.group(1).rstrip()
        if not body.endswith(","):
            body += ","
        replacement = body + "\n        val funStats: YearlyFunStatsHelper.YearlyFunStats? = null" + m.group(2)
        text = text[:m.start()] + replacement + text[m.end():]

    # 2. Laske funStats computeReport-paluuarvoon
    if "YearlyFunStatsHelper.compute(" not in text:
        pat_ret = re.compile(
            r'(        return YearlyReportData\([\s\S]*?)(\n        \))'
        )
        m_ret = pat_ret.search(text)
        if not m_ret:
            print("  [VIRHE] return YearlyReportData-ankkuria ei löytynyt: YearlyReportHelper.kt")
            return False
        ret_body = m_ret.group(1).rstrip()
        if not ret_body.endswith(","):
            ret_body += ","
        fun_compute_block = """        val funStats = YearlyFunStatsHelper.compute(
            context = context,
            year = year,
            allDays = allDays,
            totalShifts = totalShifts,
            totalMinutes = totalMinutes,
            morningCount = morningCount,
            eveningCount = eveningCount,
            nightCount = nightCount,
            unitsCount = units.size
        )

"""
        replacement = (
            fun_compute_block
            + ret_body
            + "\n            funStats = funStats"
            + m_ret.group(2)
        )
        text = text[:m_ret.start()] + replacement + text[m_ret.end():]

    # 3. Näytä nippeliosio vuosikoosteen lopussa ennen välimuistihuomautusta
    if "YearlyFunStatsHelper.appendFunStatsSection(" not in text:
        cache_hint_anchor = """            contentHost.addView(
                TextView(context).apply {
                    text = DemoModeHelper.str(context, R.string.yearly_cache_hint)"""
        if cache_hint_anchor not in text:
            print("  [VIRHE] yearly_cache_hint-ankkuria ei löytynyt: YearlyReportHelper.kt")
            return False
        fun_ui_block = """            report.funStats?.let { stats ->
                if (report.totalShifts > 0) {
                    val funCommuteMap = getUnitCommuteKmMap(context)
                    val funCommuteKm = report.units.sumOf { u ->
                        val oneWay = funCommuteMap[u.unitName] ?: 0.0
                        u.workedDays * 2.0 * oneWay
                    }
                    YearlyFunStatsHelper.appendFunStatsSection(
                        context = context,
                        parent = contentHost,
                        stats = stats,
                        totalCommuteKm = funCommuteKm
                    )
                }
            }

"""
        text = text.replace(cache_hint_anchor, fun_ui_block + cache_hint_anchor, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] YearlyReportHelper.kt")
        return True
    print("  [OK - jo sovellettu] YearlyReportHelper.kt")
    return False


def patch_backup_manager(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text
    if '"yearly_commute_mode"' in text:
        print("  [OK - jo sovellettu] SettingsBackupManager.kt")
        return False

    anchor = '        "unit_merge_map_json"\n    )'
    rep = '        "unit_merge_map_json",\n        "yearly_commute_mode"\n    )'
    if anchor not in text:
        print("  [VIRHE] unit_merge_map_json-ankkuria ei löytynyt: SettingsBackupManager.kt")
        return False
    text = text.replace(anchor, rep, 1)
    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] SettingsBackupManager.kt")
        return True
    return False


def main() -> int:
    root = find_repo_root()
    if root is None:
        print("[VIRHE] Projektin juurihakemistoa ei löytynyt.")
        return 1

    pkg = root / "app/src/main/java/fi/numeron/vuorovahti"
    res = root / "app/src/main/res"
    changed = 0

    for rel, entries, arr_blk in [
        ("values/strings.xml", EN_STRINGS, EN_WEEKDAYS_ARRAY),
        ("values-fi/strings.xml", FI_STRINGS, FI_WEEKDAYS_ARRAY),
    ]:
        p = res / rel
        if not p.exists():
            print(f"[VIRHE] Tiedostoa ei löytynyt: {rel}")
            return 1
        if patch_strings_xml(p, entries, arr_blk, rel):
            changed += 1

    if write_fun_stats_helper(pkg / "YearlyFunStatsHelper.kt"):
        changed += 1

    for fname, fn in [
        ("YearlyReportHelper.kt", patch_yearly_report_helper),
        ("SettingsBackupManager.kt", patch_backup_manager),
    ]:
        p = pkg / fname
        if not p.exists():
            print(f"[VIRHE] Tiedostoa ei löytynyt: {fname}")
            return 1
        if fn(p):
            changed += 1

    print(f"\nValmis! Muokattuja/luotuja tiedostoja: {changed}.")
    print("Huom: app/build.gradle.kts-versiota ei korotettu, koska build.yml hoitaa versionkorotuksen.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
