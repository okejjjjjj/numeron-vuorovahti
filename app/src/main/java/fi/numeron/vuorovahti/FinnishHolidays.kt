package fi.numeron.vuorovahti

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

    fun getHolidaysForYear(year: Int, en: Boolean = false): Map<LocalDate, String> {
        val targetCache = if (en) cacheEn else cacheFi
        targetCache[year]?.let { return it }

        if (targetCache.size >= MAX_CACHED_YEARS) {
            targetCache.clear()
        }

        return targetCache.getOrPut(year) {
            val easter = easterSunday(year)
            val midsummerDay = LocalDate.of(year, 6, 20)
                .with(TemporalAdjusters.nextOrSame(DayOfWeek.SATURDAY))
            val midsummerEve = midsummerDay.minusDays(1)
            val allSaintsDay = LocalDate.of(year, 10, 31)
                .with(TemporalAdjusters.nextOrSame(DayOfWeek.SATURDAY))

            val map = LinkedHashMap<LocalDate, String>(16)
            fun addHoliday(date: LocalDate, name: String) {
                val existing = map[date]
                map[date] = if (existing == null) name else "$existing / $name"
            }

            addHoliday(LocalDate.of(year, 1, 1), if (en) "New Year's Day" else "Uudenvuodenpäivä")
            addHoliday(LocalDate.of(year, 1, 6), if (en) "Epiphany" else "Loppiainen")
            addHoliday(easter.minusDays(2), if (en) "Good Friday" else "Pitkäperjantai")
            addHoliday(easter, if (en) "Easter Sunday" else "Pääsiäispäivä")
            addHoliday(easter.plusDays(1), if (en) "Easter Monday" else "2. pääsiäispäivä")
            addHoliday(LocalDate.of(year, 5, 1), if (en) "May Day" else "Vappu")
            addHoliday(easter.plusDays(39), if (en) "Ascension Day" else "Helatorstai")
            addHoliday(easter.plusDays(49), if (en) "Pentecost" else "Helluntaipäivä")
            addHoliday(midsummerEve, if (en) "Midsummer Eve" else "Juhannusaatto")
            addHoliday(midsummerDay, if (en) "Midsummer Day" else "Juhannuspäivä")
            addHoliday(allSaintsDay, if (en) "All Saints' Day" else "Pyhäinpäivä")
            addHoliday(LocalDate.of(year, 12, 6), if (en) "Independence Day" else "Itsenäisyyspäivä")
            addHoliday(LocalDate.of(year, 12, 24), if (en) "Christmas Eve" else "Jouluaatto")
            addHoliday(LocalDate.of(year, 12, 25), if (en) "Christmas Day" else "Joulupäivä")
            addHoliday(LocalDate.of(year, 12, 26), if (en) "Boxing Day" else "Tapaninpäivä")
            map
        }
    }

    fun getHolidayName(date: LocalDate, en: Boolean = false): String? {
        return getHolidaysForYear(date.year, en)[date]
    }
}
