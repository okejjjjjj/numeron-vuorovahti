package fi.numeron.vuorovahti

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.temporal.TemporalAdjusters
import java.util.concurrent.ConcurrentHashMap

data class ShiftAllowanceSummary(
    val shiftCount: Int,
    val totalMinutes: Int,
    val eveningMinutes: Int,
    val nightMinutes: Int,
    val saturdayMinutes: Int,
    val sundayMinutes: Int
)

/**
 * Laskee arvioidut SOTE-TES:n mukaiset haittatyölisätunnit (II luku 11–13 §):
 * - Iltatyö (15 %): klo 18:00–22:00
 * - Yötyö (40 %): klo 22:00–07:00
 * - Lauantaityö (20 %): lauantai klo 06:00–18:00 (paitsi jos päivä on virallinen pyhä)
 * - Sunnuntai- ja arkipyhätyö (100 %): sunnuntait ja viralliset arkipyhät klo 00:00–24:00
 *   sekä lauantai ja arkipyhien aattopäivät (ml. joulu- ja juhannusaatto) klo 18:00–24:00
 */
object ShiftAllowanceHelper {

    private val officialHolidayCache = ConcurrentHashMap<Int, Set<LocalDate>>()

    private fun officialHolidaysForYear(year: Int): Set<LocalDate> {
        return officialHolidayCache.getOrPut(year) {
            val easter = FinnishHolidays.easterSunday(year)
            val midsummerDay = LocalDate.of(year, 6, 20)
                .with(TemporalAdjusters.nextOrSame(DayOfWeek.SATURDAY))
            val allSaintsDay = LocalDate.of(year, 10, 31)
                .with(TemporalAdjusters.nextOrSame(DayOfWeek.SATURDAY))

            setOf(
                LocalDate.of(year, 1, 1),
                LocalDate.of(year, 1, 6),
                easter.minusDays(2),
                easter,
                easter.plusDays(1),
                LocalDate.of(year, 5, 1),
                easter.plusDays(39),
                easter.plusDays(49),
                midsummerDay,
                allSaintsDay,
                LocalDate.of(year, 12, 6),
                LocalDate.of(year, 12, 25),
                LocalDate.of(year, 12, 26)
            )
        }
    }

    fun isSundayOrOfficialHoliday(date: LocalDate): Boolean {
        return date.dayOfWeek == DayOfWeek.SUNDAY || date in officialHolidaysForYear(date.year)
    }

    fun isEveOfSundayOrHoliday(date: LocalDate): Boolean {
        return date.dayOfWeek == DayOfWeek.SATURDAY || isSundayOrOfficialHoliday(date.plusDays(1))
    }

    fun computeRangeAllowances(
        startDate: LocalDate,
        endDate: LocalDate,
        dayMap: Map<LocalDate, CalendarDisplayDay>
    ): ShiftAllowanceSummary {
        var shiftCount = 0
        var totalMin = 0
        var eveningMin = 0
        var nightMin = 0
        var saturdayMin = 0
        var sundayMin = 0

        var d = startDate
        while (!d.isAfter(endDate)) {
            val shifts = dayMap[d]?.shifts.orEmpty()
            for (shift in shifts) {
                val dur = if (shift.endMinutes >= shift.startMinutes) {
                    shift.endMinutes - shift.startMinutes
                } else {
                    (24 * 60 - shift.startMinutes) + shift.endMinutes
                }
                if (dur <= 0) continue
                shiftCount++
                totalMin += dur

                var curDate = d
                var curMin = shift.startMinutes
                var remaining = dur
                while (remaining > 0) {
                    val minsInThisDay = minOf(remaining, 24 * 60 - curMin)
                    val segStart = curMin
                    val segEnd = curMin + minsInThisDay

                    // Iltatyö 18:00–22:00
                    eveningMin += overlap(segStart, segEnd, 18 * 60, 22 * 60)

                    // Yötyö 00:00–07:00 ja 22:00–24:00
                    nightMin += overlap(segStart, segEnd, 0, 7 * 60)
                    nightMin += overlap(segStart, segEnd, 22 * 60, 24 * 60)

                    // Sunnuntai / pyhä / aatto vs. lauantai
                    val sunHol = isSundayOrOfficialHoliday(curDate)
                    if (sunHol) {
                        sundayMin += minsInThisDay
                    } else {
                        val eve = isEveOfSundayOrHoliday(curDate)
                        if (eve) {
                            sundayMin += overlap(segStart, segEnd, 18 * 60, 24 * 60)
                        }
                        if (curDate.dayOfWeek == DayOfWeek.SATURDAY) {
                            saturdayMin += overlap(segStart, segEnd, 6 * 60, 18 * 60)
                        }
                    }

                    remaining -= minsInThisDay
                    curDate = curDate.plusDays(1)
                    curMin = 0
                }
            }
            d = d.plusDays(1)
        }

        return ShiftAllowanceSummary(
            shiftCount = shiftCount,
            totalMinutes = totalMin,
            eveningMinutes = eveningMin,
            nightMinutes = nightMin,
            saturdayMinutes = saturdayMin,
            sundayMinutes = sundayMin
        )
    }

    private fun overlap(aStart: Int, aEnd: Int, bStart: Int, bEnd: Int): Int {
        val s = maxOf(aStart, bStart)
        val e = minOf(aEnd, bEnd)
        return (e - s).coerceAtLeast(0)
    }

    fun formatMinutesAsHoursAndMins(minutes: Int, en: Boolean): String {
        val h = minutes / 60
        val m = minutes % 60
        val dec = String.format("%.1f", minutes / 60.0).replace(".", if (en) "." else ",")
        return if (m == 0) {
            "$h h"
        } else {
            if (en) "${h}h ${m}m ($dec h)" else "$h h $m min ($dec h)"
        }
    }

    fun formatCompactHours(minutes: Int, en: Boolean): String {
        val sep = if (en) "." else ","
        return if (minutes % 60 == 0) {
            "${minutes / 60} h"
        } else {
            String.format("%.1f", minutes / 60.0).replace(".", sep) + " h"
        }
    }
}
