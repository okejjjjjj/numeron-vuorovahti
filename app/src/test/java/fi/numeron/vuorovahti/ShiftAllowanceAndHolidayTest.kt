package fi.numeron.vuorovahti

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

class ShiftAllowanceAndHolidayTest {

    private val helsinkiZone = ZoneId.of("Europe/Helsinki")

    @Test
    fun easterSunday_matchesKnownCalendarDates() {
        assertEquals(LocalDate.of(2024, 3, 31), FinnishHolidays.easterSunday(2024))
        assertEquals(LocalDate.of(2025, 4, 20), FinnishHolidays.easterSunday(2025))
        assertEquals(LocalDate.of(2026, 4, 5), FinnishHolidays.easterSunday(2026))
        assertEquals(LocalDate.of(2027, 3, 28), FinnishHolidays.easterSunday(2027))
    }

    @Test
    fun holidayAndEveDetection_matchesFinnishSoteTesRules() {
        assertTrue(ShiftAllowanceHelper.isSundayOrOfficialHoliday(LocalDate.of(2026, 12, 6)))
        assertTrue(ShiftAllowanceHelper.isSundayOrOfficialHoliday(LocalDate.of(2026, 12, 25)))
        assertFalse(ShiftAllowanceHelper.isSundayOrOfficialHoliday(LocalDate.of(2026, 12, 24)))
        assertTrue(ShiftAllowanceHelper.isEveOfSundayOrHoliday(LocalDate.of(2026, 12, 24)))
    }

    @Test
    fun computeRangeAllowances_calculatesEveningSaturdayAndSundayCorrectly() {
        val sat = LocalDate.of(2026, 12, 12)
        val shift = CalendarDisplayShift("13:00", "21:00", 13 * 60, 21 * 60, "Osasto B", "Ilta", "Hoitaja", "Osasto B")
        val dayMap = mapOf(
            sat to CalendarDisplayDay(sat, listOf(shift), emptyList(), emptyList(), false)
        )
        val summary = ShiftAllowanceHelper.computeRangeAllowances(sat, sat, dayMap, helsinkiZone)
        assertEquals(1, summary.shiftCount)
        assertEquals(480, summary.totalMinutes)
        assertEquals(180, summary.eveningMinutes)
        assertEquals(0, summary.nightMinutes)
        assertEquals(300, summary.saturdayMinutes)
        assertEquals(180, summary.sundayMinutes)
        assertEquals(0, summary.dstAdjustmentMinutes)
    }

    @Test
    fun computeRangeAllowances_tracksAutumnDstExtraHour() {
        val autumnEve = LocalDate.of(2026, 10, 24)
        val nightShift = CalendarDisplayShift("21:00", "7:00", 21 * 60, 7 * 60, "Osasto B", "Yö", "Hoitaja", "Osasto B")
        val dayMap = mapOf(
            autumnEve to CalendarDisplayDay(autumnEve, listOf(nightShift), emptyList(), emptyList(), false)
        )
        val summary = ShiftAllowanceHelper.computeRangeAllowances(autumnEve, autumnEve, dayMap, helsinkiZone)
        assertEquals(660, summary.totalMinutes)
        assertEquals(60, summary.dstAdjustmentMinutes)
        assertEquals(60, summary.eveningMinutes)
        assertEquals(600, summary.nightMinutes)
    }

    @Test
    fun computeCommuteTaxEstimate_applies028RateAnd900Deductible() {
        val below = YearlyReportHelper.computeCommuteTaxEstimate(806.0)
        assertEquals(225.68, below.grossEur, 0.001)
        assertEquals(0.0, below.deductibleAmountEur, 0.001)
        assertEquals(674.32, below.remainingToDeductibleEur, 0.001)

        val above = YearlyReportHelper.computeCommuteTaxEstimate(4000.0)
        assertEquals(1120.0, above.grossEur, 0.001)
        assertEquals(220.0, above.deductibleAmountEur, 0.001)
        assertEquals(0.0, above.remainingToDeductibleEur, 0.001)

        val capped = YearlyReportHelper.computeCommuteTaxEstimate(35000.0)
        assertEquals(7000.0, capped.deductibleAmountEur, 0.001)
    }
}
