package fi.numeron.vuorovahti

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.temporal.TemporalAdjusters
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.time.Duration
import java.time.ZoneId

data class ShiftAllowanceSummary(
    val shiftCount: Int,
    val totalMinutes: Int,
    val eveningMinutes: Int,
    val nightMinutes: Int,
    val saturdayMinutes: Int,
    val sundayMinutes: Int,
    val dstAdjustmentMinutes: Int = 0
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

    private const val MAX_CACHED_YEARS = 32
    private val officialHolidayCache = ConcurrentHashMap<Int, Set<LocalDate>>()

    private fun officialHolidaysForYear(year: Int): Set<LocalDate> {
        officialHolidayCache[year]?.let { return it }
        if (officialHolidayCache.size >= MAX_CACHED_YEARS) {
            officialHolidayCache.clear()
        }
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
        dayMap: Map<LocalDate, CalendarDisplayDay>,
        zone: ZoneId = ZoneId.systemDefault()
    ): ShiftAllowanceSummary {
        var shiftCount = 0
        var totalMin = 0
        var eveningMin = 0
        var nightMin = 0
        var saturdayMin = 0
        var sundayMin = 0
        var dstAdjMin = 0
        val zoneRules = zone.rules

        var d = startDate
        while (!d.isAfter(endDate)) {
            val shifts = dayMap[d]?.shifts.orEmpty()
            for (shift in shifts) {
                val wallDur = ShiftDomainUtils.shiftDurationMinutes(shift.startMinutes, shift.endMinutes)
                val (startZdt, endZdt) = ShiftDomainUtils.resolveShiftZonedBounds(
                    d,
                    shift.startMinutes,
                    shift.endMinutes,
                    zone
                )
                val dur = Duration.between(startZdt, endZdt).toMinutes().toInt()
                if (dur <= 0) continue
                shiftCount++
                totalMin += dur
                if (wallDur > 0 && dur != wallDur) {
                    dstAdjMin += (dur - wallDur)
                }

                // Käydään vuoro läpi todellisina aikaväleinä pilkkoen keskiyön ja kellojen siirron rajoilta,
                // jolloin jokaisen välin sisällä kellonaika etenee 1:1 todellisen työajan kanssa.
                var cur = startZdt
                while (cur.isBefore(endZdt)) {
                    val curDate = cur.toLocalDate()
                    val nextMidnight = curDate.plusDays(1).atStartOfDay(zone)
                    var segEndZdt = if (nextMidnight.isAfter(cur) && nextMidnight.isBefore(endZdt)) {
                        nextMidnight
                    } else {
                        endZdt
                    }
                    val nextTrans = zoneRules.nextTransition(cur.toInstant())
                    if (nextTrans != null) {
                        val transZdt = nextTrans.instant.atZone(zone)
                        if (transZdt.isAfter(cur) && transZdt.isBefore(segEndZdt)) {
                            segEndZdt = transZdt
                        }
                    }

                    val minsInSeg = Duration.between(cur, segEndZdt).toMinutes().toInt()
                    if (minsInSeg <= 0) break

                    val segStart = cur.hour * 60 + cur.minute
                    val segEnd = (segStart + minsInSeg).coerceAtMost(24 * 60)

                    // Iltatyö 18:00–22:00
                    eveningMin += overlap(segStart, segEnd, 18 * 60, 22 * 60)

                    // Yötyö 00:00–07:00 ja 22:00–24:00
                    nightMin += overlap(segStart, segEnd, 0, 7 * 60)
                    nightMin += overlap(segStart, segEnd, 22 * 60, 24 * 60)

                    // Sunnuntai / pyhä / aatto vs. lauantai
                    if (isSundayOrOfficialHoliday(curDate)) {
                        sundayMin += minsInSeg
                    } else {
                        if (isEveOfSundayOrHoliday(curDate)) {
                            sundayMin += overlap(segStart, segEnd, 18 * 60, 24 * 60)
                        }
                        if (curDate.dayOfWeek == DayOfWeek.SATURDAY) {
                            saturdayMin += overlap(segStart, segEnd, 6 * 60, 18 * 60)
                        }
                    }

                    cur = segEndZdt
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
            sundayMinutes = sundayMin,
            dstAdjustmentMinutes = dstAdjMin
        )
    }

    private fun overlap(aStart: Int, aEnd: Int, bStart: Int, bEnd: Int): Int {
        val s = maxOf(aStart, bStart)
        val e = minOf(aEnd, bEnd)
        return (e - s).coerceAtLeast(0)
    }

    fun formatMinutesAsHoursAndMins(context: android.content.Context, minutes: Int): String {
        val en = DemoModeHelper.isEnglish(context)
        val safeMin = minutes.coerceAtLeast(0)
        val h = safeMin / 60
        val m = safeMin % 60
        if (m == 0) return DemoModeHelper.str(context, R.string.dur_h, h)
        val dec = String.format(Locale.US, "%.1f", safeMin / 60.0).replace(".", if (en) "." else ",")
        return DemoModeHelper.str(context, R.string.dur_hm_dec, h, m, dec)
    }

}
