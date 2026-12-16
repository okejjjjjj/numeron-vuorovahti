package fi.numeron.vuorovahti

import android.content.Context
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.temporal.TemporalAdjusters
import java.util.concurrent.ConcurrentHashMap

/**
 * Laskee Suomen viralliset arkipyhät sekä juhannus- ja jouluaaton paikallisesti
 * ilman verkkopyyntöjä (Gregoriaaninen Meeus/Jones/Butcher-pääsiäisalgoritmi).
 */
object FinnishHolidays {

    private const val MAX_CACHED_YEARS = 32
    private val cacheFi = ConcurrentHashMap<Int, Map<LocalDate, String>>()
    private val cacheEn = ConcurrentHashMap<Int, Map<LocalDate, String>>()

    fun easterSunday(year: Int): LocalDate {
        val a = year % 19
        val b = year / 100
        val c = year % 100
        val d = b / 4
        val e = b % 4
        val f = (b + 8) / 25
        val g = (b - f + 1) / 3
        val h = (19 * a + b - d - g + 15) % 30
        val i = c / 4
        val k = c % 4
        val l = (32 + 2 * e + 2 * i - h - k) % 7
        val m = (a + 11 * h + 22 * l) / 451
        val month = (h + l - 7 * m + 114) / 31
        val day = ((h + l - 7 * m + 114) % 31) + 1
        return LocalDate.of(year, month, day)
    }

    fun getHolidaysForYear(context: Context, year: Int): Map<LocalDate, String> {
        val en = DemoModeHelper.isEnglish(context)
        val targetCache = if (en) cacheEn else cacheFi
        targetCache[year]?.let { return it }

        if (targetCache.size >= MAX_CACHED_YEARS) {
            targetCache.clear()
        }

        val names = DemoModeHelper.strArrayByLang(context, en, R.array.finnish_holidays)
        return targetCache.getOrPut(year) {
            val easter = easterSunday(year)
            val midsummerDay = LocalDate.of(year, 6, 20)
                .with(TemporalAdjusters.nextOrSame(DayOfWeek.SATURDAY))
            val midsummerEve = midsummerDay.minusDays(1)
            val allSaintsDay = LocalDate.of(year, 10, 31)
                .with(TemporalAdjusters.nextOrSame(DayOfWeek.SATURDAY))

            val map = LinkedHashMap<LocalDate, String>(16)
            fun addHoliday(date: LocalDate, idx: Int) {
                val name = names.getOrNull(idx) ?: return
                val existing = map[date]
                map[date] = if (existing == null) name else "$existing / $name"
            }

            addHoliday(LocalDate.of(year, 1, 1), 0)
            addHoliday(LocalDate.of(year, 1, 6), 1)
            addHoliday(easter.minusDays(2), 2)
            addHoliday(easter, 3)
            addHoliday(easter.plusDays(1), 4)
            addHoliday(LocalDate.of(year, 5, 1), 5)
            addHoliday(easter.plusDays(39), 6)
            addHoliday(easter.plusDays(49), 7)
            addHoliday(midsummerEve, 8)
            addHoliday(midsummerDay, 9)
            addHoliday(allSaintsDay, 10)
            addHoliday(LocalDate.of(year, 12, 6), 11)
            addHoliday(LocalDate.of(year, 12, 24), 12)
            addHoliday(LocalDate.of(year, 12, 25), 13)
            addHoliday(LocalDate.of(year, 12, 26), 14)
            map
        }
    }

    fun getHolidayName(context: Context, date: LocalDate): String? {
        return getHolidaysForYear(context, date.year)[date]
    }
}
