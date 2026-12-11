package fi.numeron.vuorovahti

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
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
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

/**
 * Pyhäpäiväputkien mitalit (Joulu, Juhannus, Uusivuosi, Pääsiäinen sekä saman vuoden
 * Juhannus + Joulu -tupla) vuosikoosteeseen, viikkonäkymään ja kalenteriruudukkoon.
 *
 * Piirtää kevyet Canvas-vektorimitalit (0 Kt kuvatiedostoja, 100 % UiStyleHelper-teemavärit).
 */
object HolidayMedalHelper {

    private const val MAX_STREAK_LOOKBACK_YEARS = 8
    private const val MAX_YEAR_CACHE_SIZE = 24

    enum class HolidayKind {
        CHRISTMAS,
        MIDSUMMER,
        NEW_YEAR,
        EASTER,
        DOUBLE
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
        val startYear: Int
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

    /**
     * Erittäin nopea esisuodatus: palauttaa true vain, jos päivämäärä kuuluu
     * johonkin mitalin oikeuttavaan pyhäikkunaan (Joulu, Juhannus, Uusivuosi, Pääsiäinen).
     */
    fun isHolidayMedalCandidateDate(date: LocalDate): Boolean {
        val m = date.monthValue
        val d = date.dayOfMonth
        if (m == 12 && (d in 24..26 || d == 31)) return true
        if (m == 1 && d == 1) return true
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

        return when (kind) {
            HolidayKind.CHRISTMAS -> {
                val dec = getMonth(year, 12) ?: return null
                if (dec.days.isEmpty()) return null
                val d24 = LocalDate.of(year, 12, 24)
                val d25 = LocalDate.of(year, 12, 25)
                val d26 = LocalDate.of(year, 12, 26)
                val d23 = LocalDate.of(year, 12, 23)
                dec.days[d24]?.shifts?.isNotEmpty() == true ||
                    dec.days[d25]?.shifts?.isNotEmpty() == true ||
                    dec.days[d26]?.shifts?.isNotEmpty() == true ||
                    hasOvernightInto(dec, d23)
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
                val dec31Shifts = prevDec?.days?.get(LocalDate.of(year - 1, 12, 31))?.shifts.orEmpty()
                val dec31EveningOrNight = dec31Shifts.any {
                    ShiftDomainUtils.isOvernightShift(it) || it.endMinutes >= 18 * 60
                }
                jan1Worked || dec31EveningOrNight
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
            HolidayKind.DOUBLE -> null
        }
    }

    private fun tierForStreak(streak: Int): MedalTier = when {
        streak >= 4 -> MedalTier.GOLD
        streak == 3 -> MedalTier.SILVER
        else -> MedalTier.BRONZE
    }

    private fun computeYearSummary(context: Context, year: Int): YearMedalSummary {
        val isDemo = DemoModeHelper.isDemoEnabled(context)
        val ver = cacheVersion.get()
        val cacheKey = "$year|$isDemo|$ver"
        yearCache[cacheKey]?.let { return it }

        val demoShifts = lazy { if (isDemo) DemoModeHelper.generateDemoWorkShifts(context) else emptyList() }
        val fallbackShifts = lazy { if (!isDemo) CalendarSyncHelper.loadCachedShifts(context).orEmpty() else emptyList() }
        val monthMemo = HashMap<Long, MonthDisplayData?>()

        val earnedMedals = ArrayList<HolidayMedal>(5)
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

        var xmasMedal: HolidayMedal? = null
        var midMedal: HolidayMedal? = null
        var nyMedal: HolidayMedal? = null
        var easterMedal: HolidayMedal? = null
        var doubleMedal: HolidayMedal? = null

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
        if (xmasStreak >= 1 && midStreak >= 1) {
            doubleMedal = HolidayMedal(
                kind = HolidayKind.DOUBLE,
                tier = MedalTier.GOLD,
                year = year,
                streakYears = 1,
                startYear = year
            )
            earnedMedals.add(doubleMedal)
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

        // Liitetään päiväkohtaiset mitalit kalenteria ja viikkonäkymää varten
        val effXmas = xmasMedal ?: doubleMedal
        if (effXmas != null) {
            for (dNum in 24..26) {
                dateMedals[LocalDate.of(year, 12, dNum)] = effXmas
            }
        }
        val effMid = midMedal ?: doubleMedal
        if (effMid != null) {
            val (eve, day) = midsummerDates(year)
            dateMedals[eve] = effMid
            dateMedals[day] = effMid
        }
        if (nyMedal != null) {
            dateMedals[LocalDate.of(year, 1, 1)] = nyMedal
        }
        // Jos 31.12. liittyy seuraavan vuoden uudenvuoden putkeen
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
            dateMedals[LocalDate.of(year, 12, 31)] = HolidayMedal(
                kind = HolidayKind.NEW_YEAR,
                tier = tierForStreak(nextYearNyStreak),
                year = year + 1,
                streakYears = nextYearNyStreak,
                startYear = (year + 1) - nextYearNyStreak + 1
            )
        }
        if (easterMedal != null) {
            for (d in easterDateSet(year)) {
                dateMedals[d] = easterMedal
            }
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

    fun computeYearMedals(context: Context, year: Int): List<HolidayMedal> =
        computeYearSummary(context, year).medals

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
            HolidayKind.DOUBLE -> R.string.medal_double_title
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
            HolidayKind.DOUBLE -> DemoModeHelper.str(context, R.string.medal_double_sub, medal.year)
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

    /**
     * Lisää Pyhämitalit-kortin vuosikoosteen VUODEN NIPPELIT -osioon (profiilikortin alle).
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

        card.addView(
            TextView(context).apply {
                text = DemoModeHelper.str(context, R.string.yearly_medals_kicker)
                setTextColor(UiStyleHelper.parseColorCached(topMetalHex))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
                setTypeface(typeface, Typeface.BOLD)
                isAllCaps = true
                letterSpacing = 0.06f
                setPadding(0, 0, 0, dp(6))
            }
        )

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
                LayoutParams(dp(44), dp(46)).apply { marginEnd = dp(10) }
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
            LayoutParams(dp(28), dp(30)).apply { marginEnd = dp(8) }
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
     * Pieni 12×12 dp vektorimitalimerkki kalenteriruudukon päiväsolun yläreunaan.
     */
    fun createGridMedalBadge(context: Context, medal: HolidayMedal, contentAlpha: Float): View {
        return MiniMedalBadgeView(context, medal).apply {
            alpha = contentAlpha
            contentDescription = "${medalTitle(context, medal)}: ${medalSubtitle(context, medal)}"
        }
    }

    /**
     * Kevyt Canvas-vektorimitali (nauha, metallikehä, pyhäsymboli, putkinumero ja kevyt kiilto).
     */
    private class HolidayMedalView(
        context: Context,
        private val medal: HolidayMedal,
        private val animateEnabled: Boolean
    ) : View(context) {

        private val metalColor = UiStyleHelper.parseColorCached(UiStyleHelper.medalMetalHex(context, medal.tier.level))
        private val ribbonColor = UiStyleHelper.parseColorCached(UiStyleHelper.medalRibbonHex(context, medal.tier.level))
        private val cardColor = UiStyleHelper.parseColorCached(UiStyleHelper.cardHex(context))
        private val fgColor = UiStyleHelper.parseColorCached(UiStyleHelper.medalColors(context, medal.tier.level).third)

        private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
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
        private var shinePhase: Float = -0.5f
        private var animator: ValueAnimator? = null

        override fun onAttachedToWindow() {
            super.onAttachedToWindow()
            if (animateEnabled && animator == null) {
                animator = ValueAnimator.ofFloat(-0.6f, 2.2f).apply {
                    duration = 3800L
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
            val cy = h * 0.59f
            val r = s * 0.37f

            // 1. V-muotoinen mitalinauha yläosassa
            fillPaint.color = ribbonColor
            tmpPath.reset()
            tmpPath.moveTo(cx - r * 0.66f, ribbonTop)
            tmpPath.lineTo(cx - r * 0.10f, ribbonTop)
            tmpPath.lineTo(cx + r * 0.14f, cy - r * 0.55f)
            tmpPath.lineTo(cx - r * 0.34f, cy - r * 0.55f)
            tmpPath.close()
            canvas.drawPath(tmpPath, fillPaint)

            fillPaint.color = ColorUtils.setAlphaComponent(ribbonColor, 205)
            tmpPath.reset()
            tmpPath.moveTo(cx + r * 0.66f, ribbonTop)
            tmpPath.lineTo(cx + r * 0.10f, ribbonTop)
            tmpPath.lineTo(cx - r * 0.14f, cy - r * 0.55f)
            tmpPath.lineTo(cx + r * 0.34f, cy - r * 0.55f)
            tmpPath.close()
            canvas.drawPath(tmpPath, fillPaint)

            // 2. Mitalikiekko ja sisäkehä
            fillPaint.color = metalColor
            canvas.drawCircle(cx, cy, r, fillPaint)

            strokePaint.color = ColorUtils.setAlphaComponent(cardColor, 180)
            strokePaint.strokeWidth = (s * 0.032f).coerceAtLeast(1f)
            canvas.drawCircle(cx, cy, r * 0.80f, strokePaint)

            // 3. Keskisymboli pyhän mukaan
            val symY = cy - r * 0.10f
            when (medal.kind) {
                HolidayKind.CHRISTMAS -> drawMiniTree(canvas, cx, symY, r * 0.44f)
                HolidayKind.MIDSUMMER -> drawMiniSun(canvas, cx, symY, r * 0.38f)
                HolidayKind.NEW_YEAR -> drawStar(canvas, cx, symY, r * 0.42f, 8)
                HolidayKind.EASTER -> drawStar(canvas, cx, symY, r * 0.40f, 6)
                HolidayKind.DOUBLE -> {
                    drawStar(canvas, cx - r * 0.24f, symY, r * 0.28f, 5)
                    drawStar(canvas, cx + r * 0.24f, symY, r * 0.28f, 5)
                }
            }

            // 4. Pieni putkiluku alareunassa (vain isommassa koossa luettavuuden vuoksi)
            if (s >= UiStyleHelper.dpF(context, 34f)) {
                val badgeTxt = if (medal.kind == HolidayKind.DOUBLE) "×2" else "${medal.streakYears}"
                numPaint.textSize = r * 0.54f
                numPaint.color = cardColor
                canvas.drawText(badgeTxt, cx, cy + r * 0.66f, numPaint)
            }

            // 5. Kevyt kiiltopyyhkäisy mitalin yli
            if (animateEnabled && shinePhase in -0.35f..1.35f) {
                val save = canvas.save()
                tmpPath.reset()
                tmpPath.addCircle(cx, cy, r, Path.Direction.CW)
                canvas.clipPath(tmpPath)
                val sx = cx - r + (r * 2f) * shinePhase
                shinePaint.shader = LinearGradient(
                    sx - r * 0.45f,
                    cy - r,
                    sx + r * 0.45f,
                    cy + r,
                    intArrayOf(0x00FFFFFF, ColorUtils.setAlphaComponent(cardColor, 110), 0x00FFFFFF),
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
    }

    /**
     * Erittäin kevyt, ei-animoitu 12×12 dp mini-mitalimerkki kalenteriruudukkoon.
     */
    private class MiniMedalBadgeView(
        context: Context,
        medal: HolidayMedal
    ) : View(context) {

        private val metalColor = UiStyleHelper.parseColorCached(UiStyleHelper.medalMetalHex(context, medal.tier.level))
        private val ribbonColor = UiStyleHelper.parseColorCached(UiStyleHelper.medalRibbonHex(context, medal.tier.level))
        private val cardColor = UiStyleHelper.parseColorCached(UiStyleHelper.cardHex(context))
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        private val tmpPath = Path()

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val s = min(width, height).toFloat()
            if (s <= 0f) return
            val cx = width / 2f
            val cy = height * 0.60f
            val r = s * 0.36f

            // Pieni nauhakärki ylhäällä
            paint.color = ribbonColor
            tmpPath.reset()
            tmpPath.moveTo(cx - r * 0.65f, height * 0.04f)
            tmpPath.lineTo(cx + r * 0.65f, height * 0.04f)
            tmpPath.lineTo(cx + r * 0.25f, cy - r * 0.45f)
            tmpPath.lineTo(cx - r * 0.25f, cy - r * 0.45f)
            tmpPath.close()
            canvas.drawPath(tmpPath, paint)

            // Mitalikiekko
            paint.color = metalColor
            canvas.drawCircle(cx, cy, r, paint)

            // Keskipiste/tähti
            paint.color = cardColor
            canvas.drawCircle(cx, cy, r * 0.34f, paint)
        }
    }
}
