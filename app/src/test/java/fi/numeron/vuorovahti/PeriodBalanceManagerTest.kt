package fi.numeron.vuorovahti

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime

class PeriodBalanceManagerTest {

    private fun shift(startMin: Int, endMin: Int, sTxt: String, eTxt: String) =
        CalendarDisplayShift(sTxt, eTxt, startMin, endMin, "Osasto B", "Vuoro", "Hoitaja", "Osasto B")

    @Test
    fun evaluatePeriodBalancePure_creditsFullPlannedHoursOnSickLeave() {
        val start = LocalDate.of(2026, 11, 16)
        val end = LocalDate.of(2026, 12, 6)
        val day1 = start
        val day2 = start.plusDays(1)
        val baseline = PeriodBaseline(
            periodStart = start,
            periodEnd = end,
            plannedDays = mapOf(
                day1 to PlannedDayEntry(480, "7:00", "15:00"),
                day2 to PlannedDayEntry(480, "13:00", "21:00")
            ),
            capturedMonths = setOf("2026-11", "2026-12"),
            updatedAtMs = 1L
        )
        val combined = mapOf(
            day1 to CalendarDisplayDay(day1, listOf(shift(7 * 60, 15 * 60, "7:00", "15:00")), emptyList(), emptyList(), false),
            day2 to CalendarDisplayDay(day2, emptyList(), listOf(CalendarDisplayAbsence("Sairausloma", "sick", 1)), emptyList(), false)
        )

        val res = PeriodBalanceManager.evaluatePeriodBalancePure(
            periodStart = start,
            periodEnd = end,
            baseline = baseline,
            combinedDayMap = combined,
            today = LocalDate.of(2026, 12, 10),
            now = LocalDateTime.of(2026, 12, 10, 12, 0)
        )

        assertEquals(960, res.plannedMinutes)
        assertEquals(960, res.effectiveMinutes)
        assertEquals(0, res.diffMinutes)
        assertEquals(1, res.creditedSickDays)
        assertEquals(480, res.creditedSickMinutes)
        assertTrue(res.dayDetails[day2]?.isCreditedSick == true)
        assertEquals(DayShiftChangeKind.NONE, res.dayDetails[day2]?.changeKind)
    }

    @Test
    fun evaluatePeriodBalancePure_tracksPartialWorkWithSickLeaveAndOvertime() {
        val start = LocalDate.of(2026, 11, 16)
        val end = LocalDate.of(2026, 12, 6)
        val day1 = start
        val day2 = start.plusDays(1)
        val day3 = start.plusDays(2)
        val baseline = PeriodBaseline(
            periodStart = start,
            periodEnd = end,
            plannedDays = mapOf(
                day1 to PlannedDayEntry(480, "7:00", "15:00"),
                day2 to PlannedDayEntry(480, "7:00", "15:00")
            ),
            capturedMonths = setOf("2026-11", "2026-12"),
            updatedAtMs = 1L
        )
        val combined = mapOf(
            day1 to CalendarDisplayDay(
                day1,
                listOf(shift(7 * 60, 11 * 60, "7:00", "11:00")),
                listOf(CalendarDisplayAbsence("Sairausloma", "sick", 1)),
                emptyList(),
                false
            ),
            day2 to CalendarDisplayDay(day2, listOf(shift(7 * 60, 15 * 60 + 30, "7:00", "15:30")), emptyList(), emptyList(), false),
            day3 to CalendarDisplayDay(day3, listOf(shift(7 * 60, 15 * 60, "7:00", "15:00")), emptyList(), emptyList(), false)
        )

        val res = PeriodBalanceManager.evaluatePeriodBalancePure(
            periodStart = start,
            periodEnd = end,
            baseline = baseline,
            combinedDayMap = combined,
            today = LocalDate.of(2026, 12, 10),
            now = LocalDateTime.of(2026, 12, 10, 12, 0)
        )

        assertEquals(960, res.plannedMinutes)
        assertEquals(480 + 510 + 480, res.effectiveMinutes)
        assertEquals(510, res.diffMinutes)
        assertEquals(1, res.creditedSickDays)
        assertEquals(240, res.creditedSickMinutes)
        assertFalse(res.dayDetails[day2]?.isCreditedSick == true)
        assertEquals(DayShiftChangeKind.ADDED, res.dayDetails[day3]?.changeKind)
    }
}
