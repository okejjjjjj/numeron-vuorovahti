package fi.numeron.vuorovahti

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class HolidayMedalHelperTest {

    private fun shift(startMin: Int, endMin: Int) = CalendarDisplayShift(
        startText = ShiftDomainUtils.formatClockMinutes(startMin),
        endText = ShiftDomainUtils.formatClockMinutes(endMin),
        startMinutes = startMin,
        endMinutes = endMin,
        location = "Osasto B",
        shiftName = "Vuoro",
        role = "Hoitaja",
        rawTitle = "Osasto B"
    )

    private fun monthOf(year: Int, month: Int, vararg entries: Pair<LocalDate, List<CalendarDisplayShift>>): MonthDisplayData {
        val map = entries.associate { (d, sh) ->
            d to CalendarDisplayDay(d, sh, emptyList(), emptyList(), false)
        }
        return MonthDisplayData(year, month, map)
    }

    @Test
    fun evaluateHolidayYearSummary_awardsNewYearStreakAcrossDec31AndJan1() {
        val months = mapOf(
            (2024 to 12) to monthOf(2024, 12, LocalDate.of(2024, 12, 31) to listOf(shift(13 * 60, 21 * 60))),
            (2025 to 1) to monthOf(2025, 1, LocalDate.of(2025, 1, 2) to listOf(shift(7 * 60, 15 * 60))),
            (2025 to 12) to monthOf(2025, 12, LocalDate.of(2025, 12, 31) to listOf(shift(21 * 60, 7 * 60))),
            (2026 to 1) to monthOf(2026, 1, LocalDate.of(2026, 1, 1) to listOf(shift(7 * 60, 15 * 60))),
            (2026 to 12) to monthOf(2026, 12, LocalDate.of(2026, 12, 31) to listOf(shift(13 * 60, 21 * 60))),
            (2027 to 1) to monthOf(2027, 1, LocalDate.of(2027, 1, 3) to listOf(shift(7 * 60, 15 * 60)))
        )

        val summary2026 = HolidayMedalHelper.evaluateHolidayYearSummary(2026) { y, m -> months[y to m] }
        val ny2026 = summary2026.medals.firstOrNull { it.kind == HolidayMedalHelper.HolidayKind.NEW_YEAR }
        assertNotNull(ny2026)
        assertEquals(2, ny2026!!.streakYears)
        assertEquals(HolidayMedalHelper.MedalTier.BRONZE, ny2026.tier)
        assertEquals(HolidayMedalHelper.HolidayKind.NEW_YEAR, summary2026.dateMedals[LocalDate.of(2026, 1, 1)]?.kind)

        val dec31Medal = summary2026.dateMedals[LocalDate.of(2026, 12, 31)]
        assertNotNull(dec31Medal)
        assertEquals(HolidayMedalHelper.HolidayKind.NEW_YEAR, dec31Medal!!.kind)
        assertEquals(3, dec31Medal.streakYears)
        assertEquals(HolidayMedalHelper.MedalTier.SILVER, dec31Medal.tier)
    }

    @Test
    fun evaluateHolidayYearSummary_awardsGrandSlamOnDec31EveForNextYear() {
        val easter2027 = FinnishHolidays.easterSunday(2027)
        val months = mapOf(
            (2026 to 12) to monthOf(2026, 12, LocalDate.of(2026, 12, 31) to listOf(shift(13 * 60, 21 * 60))),
            (2027 to 1) to monthOf(2027, 1, LocalDate.of(2027, 1, 4) to listOf(shift(7 * 60, 15 * 60))),
            (2027 to easter2027.monthValue) to monthOf(2027, easter2027.monthValue, easter2027 to listOf(shift(7 * 60, 15 * 60))),
            (2027 to 6) to monthOf(2027, 6, LocalDate.of(2027, 6, 25) to listOf(shift(7 * 60, 15 * 60))),
            (2027 to 12) to monthOf(2027, 12, LocalDate.of(2027, 12, 24) to listOf(shift(7 * 60, 15 * 60)))
        )

        val summary2026 = HolidayMedalHelper.evaluateHolidayYearSummary(2026) { y, m -> months[y to m] }
        val dec31Medal = summary2026.dateMedals[LocalDate.of(2026, 12, 31)]
        assertNotNull(dec31Medal)
        assertEquals(HolidayMedalHelper.HolidayKind.GRAND_SLAM, dec31Medal!!.kind)
        assertEquals(2027, dec31Medal.year)

        val summary2027 = HolidayMedalHelper.evaluateHolidayYearSummary(2027) { y, m -> months[y to m] }
        assertTrue(summary2027.medals.any { it.kind == HolidayMedalHelper.HolidayKind.GRAND_SLAM })
        assertNull(summary2026.dateMedals[LocalDate.of(2026, 12, 24)])
    }

    @Test
    fun singleOffWorkStreak_countsAcrossSingleDaysOffAndBreaksOnTwo() {
        // 5 työpäivää (2.–6.2.) + 1 vapaa (7.2.) + 5 työpäivää (8.–12.2.) = 10 työpäivää & 1 ykkösvapaa
        // Sitten 2 vapaapäivää (13.–14.2.) katkaisee putken, jonka jälkeen 3 työpäivää (15.–17.2.)
        val worked = setOf(
            LocalDate.of(2026, 2, 2),
            LocalDate.of(2026, 2, 3),
            LocalDate.of(2026, 2, 4),
            LocalDate.of(2026, 2, 5),
            LocalDate.of(2026, 2, 6),
            LocalDate.of(2026, 2, 8),
            LocalDate.of(2026, 2, 9),
            LocalDate.of(2026, 2, 10),
            LocalDate.of(2026, 2, 11),
            LocalDate.of(2026, 2, 12),
            LocalDate.of(2026, 2, 15),
            LocalDate.of(2026, 2, 16),
            LocalDate.of(2026, 2, 17)
        )
        val res = YearlyFunStatsHelper.computeSingleOffWorkStreak(
            year = 2026,
            workedDates = worked,
            coveredMonths = setOf(2),
            streakLimitDate = LocalDate.of(2026, 12, 31)
        )
        assertEquals(10, res.workDays)
        assertEquals(1, res.singleOffDays)
        assertEquals(LocalDate.of(2026, 2, 2), res.startDate)
        assertEquals(LocalDate.of(2026, 2, 12), res.endDate)

        // Mitalirajat: 6 = Pronssi, 8 = Hopea, 10 = Kulta
        assertNull(HolidayMedalHelper.tierForThresholds(5, bronze = 6, silver = 8, gold = 10))
        assertEquals(HolidayMedalHelper.MedalTier.BRONZE, HolidayMedalHelper.tierForThresholds(6, bronze = 6, silver = 8, gold = 10))
        assertEquals(HolidayMedalHelper.MedalTier.SILVER, HolidayMedalHelper.tierForThresholds(8, bronze = 6, silver = 8, gold = 10))
        assertEquals(HolidayMedalHelper.MedalTier.GOLD, HolidayMedalHelper.tierForThresholds(10, bronze = 6, silver = 8, gold = 10))
    }
}
