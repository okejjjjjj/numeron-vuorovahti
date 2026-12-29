package fi.numeron.vuorovahti

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.YearMonth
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
    fun computeCommuteTaxEstimate_appliesYearSpecificOfficialRules() {
        // 2021: 0,25 €/km, omavastuu 750 €, max 7 000 €
        val y2021 = YearlyReportHelper.computeCommuteTaxEstimate(4000.0, 2021)
        assertEquals(1000.0, y2021.grossEur, 0.001)
        assertEquals(250.0, y2021.deductibleAmountEur, 0.001)
        assertEquals(750.0, y2021.deductibleEur, 0.001)

        // 2023: 0,30 €/km, omavastuu 750 €, max 8 400 €
        val y2023Cap = YearlyReportHelper.computeCommuteTaxEstimate(35000.0, 2023)
        assertEquals(10500.0, y2023Cap.grossEur, 0.001)
        assertEquals(8400.0, y2023Cap.deductibleAmountEur, 0.001)

        // 2025: 0,27 €/km, omavastuu 900 €, max 7 000 €
        val y2025 = YearlyReportHelper.computeCommuteTaxEstimate(4000.0, 2025)
        assertEquals(1080.0, y2025.grossEur, 0.001)
        assertEquals(180.0, y2025.deductibleAmountEur, 0.001)

        // 2026: 0,28 €/km, omavastuu 800 €, max 7 000 €
        val y2026Below = YearlyReportHelper.computeCommuteTaxEstimate(806.0, 2026)
        assertEquals(225.68, y2026Below.grossEur, 0.001)
        assertEquals(0.0, y2026Below.deductibleAmountEur, 0.001)
        assertEquals(574.32, y2026Below.remainingToDeductibleEur, 0.001)
        assertFalse(y2026Below.isRatePreliminary)

        val y2026Above = YearlyReportHelper.computeCommuteTaxEstimate(4000.0, 2026)
        assertEquals(1120.0, y2026Above.grossEur, 0.001)
        assertEquals(320.0, y2026Above.deductibleAmountEur, 0.001)

        // 2027: 0,28 €/km (arvio), omavastuu 900 €, max 7 800 €
        val y2027Cap = YearlyReportHelper.computeCommuteTaxEstimate(35000.0, 2027)
        assertEquals(7800.0, y2027Cap.deductibleAmountEur, 0.001)
        assertTrue(y2027Cap.isRatePreliminary)
        assertEquals("0,28 €/km (arvio)", YearlyReportHelper.formatCommuteTaxRate(y2027Cap, en = false))
        assertEquals("0.28 €/km (est.)", YearlyReportHelper.formatCommuteTaxRate(y2027Cap, en = true))
    }

    @Test
    fun applyLegacySalaryFallback_synthesizesEntryWhenHistoryEmpty() {
        val fallback = ShiftAllowanceHelper.applyLegacySalaryFallback(
            parsedHistory = emptyList(),
            fallbackMode = ShiftAllowanceHelper.SALARY_MODE_MONTHLY,
            fallbackValue = 3200.0,
            fallbackDivisor = 163
        )
        assertEquals(1, fallback.size)
        assertEquals(LocalDate.of(1970, 1, 1), fallback[0].effectiveFrom)
        assertEquals(3200.0, fallback[0].value, 0.001)

        val empty = ShiftAllowanceHelper.applyLegacySalaryFallback(
            parsedHistory = emptyList(),
            fallbackMode = ShiftAllowanceHelper.SALARY_MODE_MONTHLY,
            fallbackValue = 0.0,
            fallbackDivisor = 163
        )
        assertTrue(empty.isEmpty())
    }

    @Test
    fun annualVacationPayIncrement_excludesLomarahavapaaAndHandlesWeekdayVsCalendarDivisor() {
        assertTrue(ShiftAllowanceHelper.isAnnualVacationForPayIncrement("Vuosiloma", "vacation"))
        assertTrue(ShiftAllowanceHelper.isAnnualVacationForPayIncrement("Säästövapaa", "vacation"))
        assertFalse(ShiftAllowanceHelper.isAnnualVacationForPayIncrement("Lomarahavapaa", "vacation"))
        assertFalse(ShiftAllowanceHelper.isAnnualVacationForPayIncrement("Holiday bonus leave", "vacation"))
        assertFalse(ShiftAllowanceHelper.isAnnualVacationForPayIncrement("08:00–12:00 Vuosiloma", "vacation"))

        // Pelkät arkipäivät (ma–pe 5 pv) -> jakaja 21,5
        val weekdaysOnly = (8..12).map { LocalDate.of(2027, 2, it) }
        val weekdayBase = ShiftAllowanceHelper.computeVacationBasePayForDates(weekdaysOnly) { 2150.0 }
        assertEquals(500.0, weekdayBase, 0.01)

        // Viikonloppu mukana (ma–su 7 pv helmikuussa 28 pv) -> kalenteripäiväjakaja 28
        val fullWeek = (8..14).map { LocalDate.of(2027, 2, it) }
        val calWeekBase = ShiftAllowanceHelper.computeVacationBasePayForDates(fullWeek) { 2800.0 }
        assertEquals(700.0, calWeekBase, 0.01)
    }

    @Test
    fun computeVacationPayEstimate_handlesCreditYearCapAndHolidayBonusModes() {
        val kt5 = ShiftAllowanceHelper.computeVacationPayEstimate(
            creditYearAllowEuros = 5400.0,
            creditYearBasePayEuros = 36000.0,
            creditYearMonths = 12,
            fallbackAllowEuros = 1000.0,
            fallbackBasePayEuros = 18000.0,
            fallbackMonths = 6,
            fallbackYear = 2026,
            vacationCalendarDays = 30,
            vacationBasePayEuros = 3000.0,
            referenceMonthlySalary = 3000.0,
            holidayBonusMode = ShiftAllowanceHelper.HOLIDAY_BONUS_KT_5
        )
        assertNotNull(kt5)
        assertTrue(kt5!!.isCreditYearBasis)
        assertEquals(0.15, kt5.incrementPercent, 0.0001)
        assertEquals(450.0, kt5.vacationIncrementEuros!!, 0.01)
        assertEquals(1800.0, kt5.holidayBonusEuros!!, 0.01)

        val capped = ShiftAllowanceHelper.computeVacationPayEstimate(
            creditYearAllowEuros = 500.0,
            creditYearBasePayEuros = 6000.0,
            creditYearMonths = 2,
            fallbackAllowEuros = 15000.0,
            fallbackBasePayEuros = 30000.0,
            fallbackMonths = 10,
            fallbackYear = 2026,
            vacationCalendarDays = 0,
            vacationBasePayEuros = 0.0,
            referenceMonthlySalary = 3000.0,
            holidayBonusMode = ShiftAllowanceHelper.HOLIDAY_BONUS_PRIV_50
        )
        assertNotNull(capped)
        assertFalse(capped!!.isCreditYearBasis)
        assertEquals(2026, capped.basisYear)
        assertEquals(0.35, capped.incrementPercent, 0.0001)
        assertNull(capped.vacationIncrementEuros)
        assertEquals(2025.0, capped.holidayBonusEuros!!, 0.01)

        assertNull(
            ShiftAllowanceHelper.computeVacationPayEstimate(
                creditYearAllowEuros = 2000.0,
                creditYearBasePayEuros = 20000.0,
                creditYearMonths = 12,
                fallbackAllowEuros = 2000.0,
                fallbackBasePayEuros = 20000.0,
                fallbackMonths = 12,
                fallbackYear = 2026,
                vacationCalendarDays = 14,
                vacationBasePayEuros = 1400.0,
                referenceMonthlySalary = 0.0,
                holidayBonusMode = ShiftAllowanceHelper.HOLIDAY_BONUS_KT_4
            )
        )
    }

    @Test
    fun computePeriodOvertimeEstimate_handlesFullInterruptedAndHolidayPeriods() {
        val sampleShift = CalendarDisplayShift("07:00", "15:00", 420, 900, "Osasto A", "Aamu", "Hoitaja", "Osasto A")

        // 1. Täysi 3 vko jakso (ei arkipyhiä: 8.2.–28.2.2027), 20 h ylityötä -> 18 h @ 50 % + 2 h @ 100 %
        val pStart = LocalDate.of(2027, 2, 8)
        val pEnd = LocalDate.of(2027, 2, 28)
        val fullDays = (0L..14L).associate { off ->
            val d = pStart.plusDays(off)
            d to CalendarDisplayDay(d, listOf(sampleShift), emptyList(), emptyList(), false)
        }
        val fullOt = ShiftAllowanceHelper.computePeriodOvertimeEstimate(
            periodStart = pStart,
            periodEnd = pEnd,
            totalWorkedMinutes = 6885 + 1200, // 114 h 45 min + 20 h
            dayMap = fullDays,
            hourlyRate = 20.0
        )
        assertNotNull(fullOt)
        assertFalse(fullOt!!.isInterruptedPeriod)
        assertEquals(1200, fullOt.totalOvertimeMinutes)
        assertEquals(1080, fullOt.ot50Minutes)
        assertEquals(120, fullOt.ot100Minutes)
        assertEquals(220.0, fullOt.premiumEuros!!, 0.01)
        assertEquals(620.0, fullOt.totalCashEuros!!, 0.01)

        // 2. Keskeytynyt jakso: 2 viikkoa vuosilomaa (10 arkipäivää) + 5 työpäivää (14 h ylityötä)
        val intMap = LinkedHashMap<LocalDate, CalendarDisplayDay>()
        for (off in 0L..13L) {
            val d = pStart.plusDays(off)
            intMap[d] = CalendarDisplayDay(d, emptyList(), listOf(CalendarDisplayAbsence("Vuosiloma", "vacation")), emptyList(), false)
        }
        for (off in 14L..18L) {
            val d = pStart.plusDays(off)
            intMap[d] = CalendarDisplayDay(d, listOf(sampleShift), emptyList(), emptyList(), false)
        }
        val intOt = ShiftAllowanceHelper.computePeriodOvertimeEstimate(
            periodStart = pStart,
            periodEnd = pEnd,
            totalWorkedMinutes = 2295 + 840, // +14 h ylityötä
            dayMap = intMap,
            hourlyRate = 20.0
        )
        assertNotNull(intOt)
        assertTrue(intOt!!.isInterruptedPeriod)
        assertEquals(2295, intOt.thresholdMinutes)
        assertEquals(600, intOt.ot50Minutes)
        assertEquals(240, intOt.ot100Minutes)

        // 3. Arkipyhälyhennys (Vappu 1.5.2026 perjantai): raja alenee 459 min -> 6426 min
        val vappuStart = LocalDate.of(2026, 4, 20)
        val vappuEnd = LocalDate.of(2026, 5, 10)
        val vappuOt = ShiftAllowanceHelper.computePeriodOvertimeEstimate(
            periodStart = vappuStart,
            periodEnd = vappuEnd,
            totalWorkedMinutes = 6885, // 114 h 45 min -> 7 h 39 min ylityötä arkipyhän takia
            dayMap = emptyMap(),
            hourlyRate = 20.0
        )
        assertNotNull(vappuOt)
        assertEquals(6426, vappuOt!!.thresholdMinutes)
        assertEquals(459, vappuOt.totalOvertimeMinutes)
    }

    @Test
    fun partTimeWorkPercent_splitsAdditionalWorkFromOvertimeAndAveragesAcrossMonth() {
        val sampleShift = CalendarDisplayShift("07:00", "15:00", 420, 900, "Osasto A", "Aamu", "Hoitaja", "Osasto A")
        // Jakso 16/2026 (16.11.–6.12.2026, ei arkipyhiä ma–pe): 80 % raja = 5508 min (91 h 48 min)
        val pStart = LocalDate.of(2026, 11, 16)
        val pEnd = LocalDate.of(2026, 12, 6)
        val days = (0L..11L).associate { off ->
            val d = pStart.plusDays(off)
            d to CalendarDisplayDay(d, listOf(sampleShift), emptyList(), emptyList(), false)
        }

        // 1. 91 h 53 min (5513 min) 80 % työajalla -> 5 min lisätyötä, 0 min ylityötä
        val addOnly = ShiftAllowanceHelper.computePeriodOvertimeEstimate(
            periodStart = pStart,
            periodEnd = pEnd,
            totalWorkedMinutes = 5513,
            dayMap = days,
            hourlyRate = 16.42,
            workTimePercent = 80
        )
        assertNotNull(addOnly)
        assertEquals(0, addOnly!!.totalOvertimeMinutes)
        assertEquals(5, addOnly.additionalWorkMinutes)
        assertEquals(5508, addOnly.additionalWorkThresholdMinutes)
        assertEquals(1.37, addOnly.additionalWorkCashEuros!!, 0.02)

        // 2. 120 h (7200 min) 80 % työajalla -> lisätyötä 6885 - 5508 = 1377 min, ylityötä 7200 - 6885 = 315 min (50 %)
        val addAndOt = ShiftAllowanceHelper.computePeriodOvertimeEstimate(
            periodStart = pStart,
            periodEnd = pEnd,
            totalWorkedMinutes = 7200,
            dayMap = days,
            hourlyRate = 20.0,
            workTimePercent = 80
        )
        assertNotNull(addAndOt)
        assertEquals(1377, addAndOt!!.additionalWorkMinutes)
        assertEquals(315, addAndOt.totalOvertimeMinutes)
        assertEquals(315, addAndOt.ot50Minutes)
        assertEquals(0, addAndOt.ot100Minutes)

        // 3. Kuukauden keskimääräinen työaikakerroin, kun marraskuun lopun jakso (16.11.–30.11., 15/30 pv) on 100 %
        val anchor = LocalDate.of(2026, 12, 28)
        val factorUniform = ShiftAllowanceHelper.computeMonthAverageWorkTimeFactor(
            ym = YearMonth.of(2026, 11),
            anchorMonday = anchor,
            defaultPercent = 80,
            overrides = emptyMap()
        )
        assertEquals(0.80, factorUniform, 0.0001)

        val factorMixed = ShiftAllowanceHelper.computeMonthAverageWorkTimeFactor(
            ym = YearMonth.of(2026, 11),
            anchorMonday = anchor,
            defaultPercent = 80,
            overrides = mapOf(LocalDate.of(2026, 11, 16) to 100)
        )
        // 15 pv * 80 % + 15 pv * 100 % = 90 %
        assertEquals(0.90, factorMixed, 0.0001)

        // 4. Joulukuu 2026: Jakso 17 (7.12.–27.12., 21 pv) 100 %, loput 10 pv 80 % -> 80–100 %, ka. 94 %
        val decSummary = ShiftAllowanceHelper.computeRangeWorkTimeSummary(
            rangeStart = LocalDate.of(2026, 12, 1),
            rangeEnd = LocalDate.of(2026, 12, 31),
            anchorMonday = anchor,
            defaultPercent = 80,
            overrides = mapOf(LocalDate.of(2026, 12, 7) to 100)
        )
        assertTrue(decSummary.isMixed)
        assertEquals(80, decSummary.minPercent)
        assertEquals(100, decSummary.maxPercent)
        assertEquals(94, decSummary.averagePercent)
        assertEquals(1, ShiftAllowanceHelper.normalizeHolidayBonusMonth(0))
        assertEquals(6, ShiftAllowanceHelper.normalizeHolidayBonusMonth(6))
        assertEquals(7, ShiftAllowanceHelper.DEFAULT_HOLIDAY_BONUS_MONTH)
        assertEquals(12, ShiftAllowanceHelper.normalizeHolidayBonusMonth(15))
    }
}
