package fi.numeron.vuorovahti

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.YearMonth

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

        // Mitalirajat: 9 = Pronssi, 10 = Hopea, 11+ = Kulta
        assertNull(HolidayMedalHelper.tierForThresholds(8, bronze = 9, silver = 10, gold = 11))
        assertEquals(HolidayMedalHelper.MedalTier.BRONZE, HolidayMedalHelper.tierForThresholds(9, bronze = 9, silver = 10, gold = 11))
        assertEquals(HolidayMedalHelper.MedalTier.SILVER, HolidayMedalHelper.tierForThresholds(10, bronze = 9, silver = 10, gold = 11))
        assertEquals(HolidayMedalHelper.MedalTier.GOLD, HolidayMedalHelper.tierForThresholds(11, bronze = 9, silver = 10, gold = 11))
    }

    @Test
    fun shortestWorkdayEligibility_excludesDaysWithAbsences() {
        val d = LocalDate.of(2026, 4, 10)
        val normalDay = CalendarDisplayDay(d, listOf(shift(7 * 60, 14 * 60)), emptyList(), emptyList(), false)
        val partialSickDay = CalendarDisplayDay(
            d,
            listOf(shift(7 * 60, 10 * 60)),
            listOf(CalendarDisplayAbsence("10:00–15:00 Osapoissaolo, yllättävä", "sick", 1)),
            emptyList(),
            false
        )
        assertTrue(YearlyFunStatsHelper.isEligibleForShortestWorkday(normalDay))
        assertTrue(!YearlyFunStatsHelper.isEligibleForShortestWorkday(partialSickDay))
    }

    @Test
    fun computeStreaksAndWeekends_excludesVacationAbsencesEmptyMonthsAndFriNights() {
        val days = LinkedHashMap<LocalDate, CalendarDisplayDay>()

        // 1. Täysin tyhjä kuukausi (tammikuu) ei saa synnyttää 31 pv vapaaputkea tai vapaita viikonloppuja
        days[LocalDate.of(2025, 1, 1)] = CalendarDisplayDay(LocalDate.of(2025, 1, 1), emptyList(), emptyList(), emptyList(), false)

        // 2. Heinäkuu 2025: 2 viikon ma–pe vuosiloma (7.–11.7. & 14.–18.7.), viikonloput 12.–13.7. ja 19.–20.7. tyhjiä
        //    -> ei kumpaakaan viikonloppua vapaiksi eikä loma-aikaa vapaaputkeen!
        //    Normaali työpäivä 2.7., 3.–6.7. (to–su) 4 pv oikea vapaaputki ja 1 vapaa viikonloppu (5.–6.7.).
        //    Perjantai 25.7. yövuoro 21:00–07:00 -> la–su 26.–27.7. ei vapaa viikonloppu.
        days[LocalDate.of(2025, 7, 2)] = CalendarDisplayDay(LocalDate.of(2025, 7, 2), listOf(shift(7 * 60, 15 * 60)), emptyList(), emptyList(), false)
        for (dNum in listOf(7, 8, 9, 10, 11, 14, 15, 16, 17, 18)) {
            val d = LocalDate.of(2025, 7, dNum)
            days[d] = CalendarDisplayDay(d, emptyList(), listOf(CalendarDisplayAbsence("Vuosiloma", "vacation", 1)), emptyList(), false)
        }
        days[LocalDate.of(2025, 7, 21)] = CalendarDisplayDay(LocalDate.of(2025, 7, 21), listOf(shift(7 * 60, 15 * 60)), emptyList(), emptyList(), false)
        days[LocalDate.of(2025, 7, 25)] = CalendarDisplayDay(LocalDate.of(2025, 7, 25), listOf(shift(21 * 60, 7 * 60)), emptyList(), emptyList(), false)
        days[LocalDate.of(2025, 7, 28)] = CalendarDisplayDay(LocalDate.of(2025, 7, 28), listOf(shift(7 * 60, 15 * 60)), emptyList(), emptyList(), false)

        val stats = YearlyFunStatsHelper.computeStreaksAndWeekends(
            year = 2025,
            allDays = days,
            streakLimitDate = LocalDate.of(2025, 12, 31)
        )

        // Oikea pisin vapaaputki: 3.–6.7. = 4 pv (ei 14 pv lomaa, ei 31 pv tyhjää tammikuuta)
        assertEquals(4, stats.bestOffDays)
        assertEquals(LocalDate.of(2025, 7, 3), stats.bestOffStart)
        assertEquals(LocalDate.of(2025, 7, 6), stats.bestOffEnd)

        // Heinäkuun viikonloput: 5.–6.7. vapaa, 12.–13.7. & 19.–20.7. lomaviikonloppuja (pois), 26.–27.7. pe-yövuoro (ei vapaa)
        assertEquals(1, stats.freeWeekends)
        assertEquals(2, stats.coveredWeekends)

        // 1 päivän perjantaisairaus ei poista normaalia vapaata viikonloppua
        val singleFriSick = setOf(LocalDate.of(2025, 8, 8))
        assertTrue(!YearlyFunStatsHelper.isAbsenceBlockedFreeDay(LocalDate.of(2025, 8, 9), singleFriSick))
        assertTrue(!YearlyFunStatsHelper.isAbsenceBlockedFreeDay(LocalDate.of(2025, 8, 10), singleFriSick))
    }

    @Test
    fun calendarFocusHighlight_overlapsCrossMonthStreakAndChecksCellFlag() {
        val streak = CalendarFocusHighlight(
            startDate = LocalDate.of(2026, 5, 29),
            endDate = LocalDate.of(2026, 6, 4),
            label = "Pisin työputki",
            accentHex = "#F59E0B",
            highlightCells = true
        )
        assertTrue(!streak.overlapsMonth(YearMonth.of(2026, 4)))
        assertTrue(streak.overlapsMonth(YearMonth.of(2026, 5)))
        assertTrue(streak.overlapsMonth(YearMonth.of(2026, 6)))
        assertTrue(!streak.overlapsMonth(YearMonth.of(2026, 7)))

        assertTrue(streak.contains(LocalDate.of(2026, 5, 29)))
        assertTrue(streak.contains(LocalDate.of(2026, 6, 2)))
        assertTrue(!streak.contains(LocalDate.of(2026, 6, 5)))

        val monthOnly = CalendarFocusHighlight(
            startDate = LocalDate.of(2026, 12, 1),
            endDate = LocalDate.of(2026, 12, 31),
            label = "Ahkerin kuukausi",
            accentHex = "#5CA4D6",
            highlightCells = false
        )
        assertTrue(monthOnly.overlapsMonth(YearMonth.of(2026, 12)))
        assertTrue(!monthOnly.overlapsMonth(YearMonth.of(2026, 11)))
        assertTrue(!monthOnly.contains(LocalDate.of(2026, 12, 15)))
    }

    @Test
    fun computeStreaksAndWeekends_handlesFullVacationMonthBetweenWorkedMonthsAndIgnoresFutureVacationOnly() {
        // 1. resolveScheduledIndices: säilyttää väliin jäävän täyden lomajakson, pudottaa tulevan ja alkuun jäävän
        val resolved = YearlyFunStatsHelper.resolveScheduledIndices(
            workedIndices = setOf(6L, 8L),
            absenceIndices = setOf(1L, 7L, 10L)
        )
        assertEquals(setOf(6L, 7L, 8L), resolved)

        // 2. Täysi lomakuukausi (heinäkuu 2026) kahden työllisen kuukauden (kesä- ja elokuu) välissä:
        //    - Kesäkuussa töitä 29.–30.6.
        //    - Heinäkuussa 0 työvuoroa, 3 viikon ma–pe vuosiloma 6.–10.7., 13.–17.7., 20.–24.7.
        //      -> 4.–5.7. vapaa vkl, 11.–12.7. / 18.–19.7. / 25.–26.7. lomaviikonloppuja (pois),
        //      -> 27.7.–2.8. (7 pv) aito vapaaputki ja 1.–2.8. aito vapaa viikonloppu ennen ma 3.8. töitä.
        val days2026 = LinkedHashMap<LocalDate, CalendarDisplayDay>()
        for (dNum in listOf(29, 30)) {
            val d = LocalDate.of(2026, 6, dNum)
            days2026[d] = CalendarDisplayDay(d, listOf(shift(7 * 60, 15 * 60)), emptyList(), emptyList(), false)
        }
        for (dNum in (6..10) + (13..17) + (20..24)) {
            val d = LocalDate.of(2026, 7, dNum)
            days2026[d] = CalendarDisplayDay(d, emptyList(), listOf(CalendarDisplayAbsence("Vuosiloma", "vacation", 1)), emptyList(), false)
        }
        for (dNum in listOf(3, 8, 15, 22, 29)) {
            val d = LocalDate.of(2026, 8, dNum)
            days2026[d] = CalendarDisplayDay(d, listOf(shift(7 * 60, 15 * 60)), emptyList(), emptyList(), false)
        }
        val stats2026 = YearlyFunStatsHelper.computeStreaksAndWeekends(
            year = 2026,
            allDays = days2026,
            streakLimitDate = LocalDate.of(2026, 8, 31)
        )
        assertEquals(7, stats2026.bestOffDays)
        assertEquals(LocalDate.of(2026, 7, 27), stats2026.bestOffStart)
        assertEquals(LocalDate.of(2026, 8, 2), stats2026.bestOffEnd)
        assertEquals(2, stats2026.freeWeekends)
        assertEquals(6, stats2026.coveredWeekends)

        // 3. Julkaisematon tuleva lomakuukausi (helmikuu 2027 pelkällä lomalla 20.–21.2. ilman työvuoroja)
        val days2027 = LinkedHashMap<LocalDate, CalendarDisplayDay>()
        days2027[LocalDate.of(2027, 1, 4)] = CalendarDisplayDay(
            LocalDate.of(2027, 1, 4),
            listOf(shift(7 * 60, 15 * 60)),
            emptyList(),
            emptyList(),
            false
        )
        for (dNum in listOf(20, 21)) {
            val d = LocalDate.of(2027, 2, dNum)
            days2027[d] = CalendarDisplayDay(d, emptyList(), listOf(CalendarDisplayAbsence("Vuosiloma", "vacation", 1)), emptyList(), false)
        }
        val stats2027 = YearlyFunStatsHelper.computeStreaksAndWeekends(
            year = 2027,
            allDays = days2027,
            streakLimitDate = LocalDate.of(2027, 2, 28)
        )
        assertEquals(5, stats2027.coveredWeekends)
        assertEquals(5, stats2027.freeWeekends)
    }

    @Test
    fun evaluateHolidayYearSummary_awardsNewAchievementMedals() {
        val helsinki = java.time.ZoneId.of("Europe/Helsinki")
        val months = mapOf(
            (2026 to 3) to monthOf(2026, 3, LocalDate.of(2026, 3, 28) to listOf(shift(21 * 60, 7 * 60))),
            (2026 to 5) to monthOf(
                2026, 5,
                LocalDate.of(2026, 5, 2) to listOf(shift(7 * 60, 15 * 60)),
                LocalDate.of(2026, 5, 10) to listOf(shift(7 * 60, 15 * 60)),
                LocalDate.of(2026, 5, 16) to listOf(shift(7 * 60, 15 * 60))
            ),
            (2026 to 10) to monthOf(2026, 10, LocalDate.of(2026, 10, 24) to listOf(shift(21 * 60, 7 * 60))),
            (2026 to 12) to monthOf(
                2026, 12,
                LocalDate.of(2026, 12, 27) to listOf(shift(7 * 60, 15 * 60)),
                LocalDate.of(2026, 12, 28) to listOf(shift(7 * 60, 15 * 60)),
                LocalDate.of(2026, 12, 29) to listOf(shift(13 * 60, 21 * 60)),
                LocalDate.of(2026, 12, 31) to listOf(shift(21 * 60, 7 * 60))
            )
        )
        val summary = HolidayMedalHelper.evaluateHolidayYearSummary(2026, helsinki) { y, m -> months[y to m] }
        val between = summary.medals.firstOrNull { it.kind == HolidayMedalHelper.HolidayKind.BETWEEN_HOLIDAYS }
        assertNotNull(between)
        assertEquals(HolidayMedalHelper.MedalTier.SILVER, between!!.tier)
        assertEquals(3, between.metricValue)

        val wknd = summary.medals.firstOrNull { it.kind == HolidayMedalHelper.HolidayKind.WEEKEND_WARRIOR }
        assertNotNull(wknd)
        assertEquals(HolidayMedalHelper.MedalTier.BRONZE, wknd!!.tier)
        assertEquals(3, wknd.metricValue)

        val nyTravel = summary.medals.firstOrNull { it.kind == HolidayMedalHelper.HolidayKind.TIME_TRAVELER }
        assertNotNull(nyTravel)
        assertEquals(HolidayMedalHelper.MedalTier.GOLD, nyTravel!!.tier)

        val dstTravel = summary.medals.firstOrNull { it.kind == HolidayMedalHelper.HolidayKind.DST_TIME_TRAVELER }
        assertNotNull(dstTravel)
        assertEquals(HolidayMedalHelper.MedalTier.GOLD, dstTravel!!.tier)
        assertEquals(2, dstTravel.metricValue)
    }
}
