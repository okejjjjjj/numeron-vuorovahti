package fi.numeron.vuorovahti

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.YearMonth
import java.time.ZoneId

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
                day1 to PlannedDayBaseline(480, "7:00", "15:00"),
                day2 to PlannedDayBaseline(480, "13:00", "21:00")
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
                day1 to PlannedDayBaseline(480, "7:00", "15:00"),
                day2 to PlannedDayBaseline(480, "7:00", "15:00")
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

    @Test
    fun newPeriodSync_autoAcceptsFreshFuturePeriodAndFetchesBoundaryMonth() {
        val zone = ZoneId.of("Europe/Helsinki")
        val anchor = LocalDate.of(2026, 12, 28)
        val today = LocalDate.of(2026, 12, 17)

        // 1. Kuukausirajan ylittävä 3 viikon jakso (28.12.2026–17.1.2027) tunnistaa tammikuun lisähaun
        val decShifts = listOf(
            WorkShift("Aamu", LocalDateTime.of(2026, 12, 28, 7, 0), LocalDateTime.of(2026, 12, 28, 15, 0)),
            WorkShift("Ilta", LocalDateTime.of(2026, 12, 30, 13, 0), LocalDateTime.of(2026, 12, 30, 21, 0))
        )
        val extraForDec = ShiftSyncCoordinator.resolveBoundaryExtraMonths(
            shifts = decShifts,
            fetchedMonths = setOf(YearMonth.of(2026, 12)),
            anchorMonday = anchor,
            today = today
        )
        assertEquals(setOf(YearMonth.of(2027, 1)), extraForDec)

        // 2. Uuden tulevan jakson ADDED-vuorot hyväksytään automaattisesti;
        //    käynnissä olevan jakson tai jo olemassa olevan jakson muutokset pysyvät tarkistettavina
        fun makeChange(id: String, type: ChangeType, d: LocalDate): CalendarChangeItem {
            val sMs = d.atTime(7, 0).atZone(zone).toInstant().toEpochMilli()
            val eMs = d.atTime(15, 0).atZone(zone).toInstant().toEpochMilli()
            return CalendarChangeItem(
                id = id,
                type = type,
                calendarId = 1L,
                eventId = 10L,
                title = "Aamu",
                startMs = sMs,
                endMs = eMs,
                isAllDay = false
            )
        }

        val items = listOf(
            makeChange("new_p1", ChangeType.ADDED, LocalDate.of(2026, 12, 28)),
            makeChange("new_p2", ChangeType.ADDED, LocalDate.of(2027, 1, 4)),
            makeChange("cur_add", ChangeType.ADDED, LocalDate.of(2026, 12, 20)),
            makeChange("mod_future", ChangeType.MODIFIED, LocalDate.of(2027, 1, 5)),
            makeChange("known_period_add", ChangeType.ADDED, LocalDate.of(2027, 1, 20))
        )
        val existingWorkDates = setOf(
            LocalDate.of(2026, 12, 18),
            LocalDate.of(2027, 1, 19)
        )
        val part = CalendarSyncHelper.partitionNewPeriodAutoAcceptedChanges(
            changes = items,
            existingWorkDates = existingWorkDates,
            anchorMonday = anchor,
            today = today,
            zone = zone
        )
        assertEquals(listOf("new_p1", "new_p2"), part.autoAcceptedNewSchedule.map { it.id })
        assertEquals(listOf("cur_add", "mod_future", "known_period_add"), part.reviewableChanges.map { it.id })
    }

    @Test
    fun buildPastFetchTargetMonths_ordersNewestFirstAndClampsTo2000() {
        val nowYm = YearMonth.of(2026, 12)
        val from2007 = ShiftSyncCoordinator.buildPastFetchTargetMonths(LocalDate.of(2007, 1, 1), nowYm)
        assertEquals(240, from2007.size)
        assertEquals(YearMonth.of(2026, 12), from2007.first())
        assertEquals(YearMonth.of(2007, 1), from2007.last())

        val from1985 = ShiftSyncCoordinator.buildPastFetchTargetMonths(LocalDate.of(1985, 5, 10), nowYm)
        assertEquals(YearMonth.of(2026, 12), from1985.first())
        assertEquals(YearMonth.of(2000, 1), from1985.last())
    }
}
