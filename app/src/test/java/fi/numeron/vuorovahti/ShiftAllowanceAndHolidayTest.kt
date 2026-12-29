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

    @Test
    fun resolveSalaryBasisForRange_tracksRaisesAndFlagsHistoricalUnboundedEstimates() {
        val epoch = LocalDate.of(1970, 1, 1)
        val today = LocalDate.of(2026, 12, 29)
        val raiseDate = LocalDate.of(2026, 6, 1)
        val history = listOf(
            SalaryHistoryEntry(epoch, ShiftAllowanceHelper.SALARY_MODE_MONTHLY, 2850.0, 163),
            SalaryHistoryEntry(raiseDate, ShiftAllowanceHelper.SALARY_MODE_MONTHLY, 2980.0, 163)
        )

        // 1. Vanha kuukausi ennen korotusta: käyttää vanhaa palkkaa, yläraja 1.6.2026, huomautus päällä
        val marBasis = ShiftAllowanceHelper.resolveSalaryBasisForRange(
            history = history,
            rangeStart = LocalDate.of(2026, 3, 1),
            rangeEnd = LocalDate.of(2026, 3, 31),
            today = today
        )
        assertNotNull(marBasis)
        assertEquals(1, marBasis!!.slices.size)
        assertEquals(2850.0, marBasis.slices[0].entry.value, 0.001)
        assertEquals(raiseDate, marBasis.slices[0].validUntilExclusive)
        assertTrue(marBasis.isHistoricalRange)
        assertTrue(marBasis.hasUnboundedOrLaterStart)

        // 2. Korotuksen ylittävä 3 viikon jakso: molemmat palkat mukana järjestyksessä
        val crossBasis = ShiftAllowanceHelper.resolveSalaryBasisForRange(
            history = history,
            rangeStart = LocalDate.of(2026, 5, 25),
            rangeEnd = LocalDate.of(2026, 6, 14),
            today = today
        )
        assertNotNull(crossBasis)
        assertEquals(2, crossBasis!!.slices.size)
        assertEquals(2850.0, crossBasis.slices[0].entry.value, 0.001)
        assertEquals(2980.0, crossBasis.slices[1].entry.value, 0.001)
        assertTrue(crossBasis.isHistoricalRange)
        assertTrue(crossBasis.hasUnboundedOrLaterStart)

        // 3. Korotuksen jälkeinen mennyt kuukausi: täsmällinen alkupäivä tiedossa -> ei epävarmuusvaroitusta
        val octBasis = ShiftAllowanceHelper.resolveSalaryBasisForRange(
            history = history,
            rangeStart = LocalDate.of(2026, 10, 1),
            rangeEnd = LocalDate.of(2026, 10, 31),
            today = today
        )
        assertNotNull(octBasis)
        assertEquals(1, octBasis!!.slices.size)
        assertEquals(2980.0, octBasis.slices[0].entry.value, 0.001)
        assertTrue(octBasis.isHistoricalRange)
        assertFalse(octBasis.hasUnboundedOrLaterStart)

        // 4. Kuluva kuukausi: ei historiallinen
        val decBasis = ShiftAllowanceHelper.resolveSalaryBasisForRange(
            history = history,
            rangeStart = LocalDate.of(2026, 12, 1),
            rangeEnd = LocalDate.of(2026, 12, 31),
            today = today
        )
        assertNotNull(decBasis)
        assertFalse(decBasis!!.isHistoricalRange)
        assertFalse(decBasis.hasUnboundedOrLaterStart)
    }

    @Test
    fun computeNetEuros_appliesDeductionAndClampsSafely() {
        // 3000 € brutto, 20,5 % vero + 8,0 % sivukulut = 28,5 % pidätys -> 2145 €
        assertEquals(2145.0, ShiftAllowanceHelper.computeNetEuros(3000.0, 28.5), 0.01)
        // 3000 € brutto, 20,5 % vero + 8,0 % sivukulut + 1,2 % AY-jäsenmaksu = 29,7 % pidätys -> 2109 €
        assertEquals(2109.0, ShiftAllowanceHelper.computeNetEuros(3000.0, 29.7), 0.01)
        // Pelkkä 20 % vero -> 800 €
        assertEquals(800.0, ShiftAllowanceHelper.computeNetEuros(1000.0, 20.0), 0.01)
        // Yli maksimin (75 %) rajataan turvallisesti
        assertEquals(250.0, ShiftAllowanceHelper.computeNetEuros(1000.0, 95.0), 0.01)
        // Negatiivinen tai nolla brutto palauttaa 0
        assertEquals(0.0, ShiftAllowanceHelper.computeNetEuros(0.0, 25.0), 0.001)
        assertEquals(0.0, ShiftAllowanceHelper.computeNetEuros(-50.0, 25.0), 0.001)
    }

    @Test
    fun paydayAndPayoutSchedule_matchesMeitaAndMultiOrgRules() {
        // 1. Pankkipäiväsiirto viikonlopuilta ja arkipyhiltä (Meitan 2026 maksupäivät)
        assertEquals(LocalDate.of(2026, 1, 15), ShiftAllowanceHelper.resolvePaydayForMonth(YearMonth.of(2026, 1), 15))
        assertEquals(LocalDate.of(2026, 2, 13), ShiftAllowanceHelper.resolvePaydayForMonth(YearMonth.of(2026, 2), 15))
        assertEquals(LocalDate.of(2026, 3, 13), ShiftAllowanceHelper.resolvePaydayForMonth(YearMonth.of(2026, 3), 15))
        assertEquals(LocalDate.of(2026, 8, 14), ShiftAllowanceHelper.resolvePaydayForMonth(YearMonth.of(2026, 8), 15))
        assertEquals(LocalDate.of(2026, 11, 13), ShiftAllowanceHelper.resolvePaydayForMonth(YearMonth.of(2026, 11), 15))
        // Helatorstai 14.5.2026 -> edeltävä pankkipäivä ke 13.5.2026
        assertEquals(LocalDate.of(2026, 5, 13), ShiftAllowanceHelper.resolvePaydayForMonth(YearMonth.of(2026, 5), 14))
        // Kuun loppu: 31.1.2026 la -> pe 30.1., 31.12.2026 to -> 31.12.
        assertEquals(
            LocalDate.of(2026, 1, 30),
            ShiftAllowanceHelper.resolvePaydayForMonth(YearMonth.of(2026, 1), ShiftAllowanceHelper.PAYDAY_MONTH_END)
        )
        assertEquals(
            LocalDate.of(2026, 12, 31),
            ShiftAllowanceHelper.resolvePaydayForMonth(YearMonth.of(2026, 12), ShiftAllowanceHelper.PAYDAY_MONTH_END)
        )

        // 2. Seuraavan kuun pääpalkassa (niputtaa 2 jakson kuukaudet touko->kesä & loka->marras)
        val anchor = LocalDate.of(2026, 12, 28)
        val novPeriods = ShiftAllowanceHelper.findPeriodsPaidInMonthPure(
            targetYm = YearMonth.of(2026, 11),
            anchorMonday = anchor,
            paydayDay = 15,
            payoutRule = ShiftAllowanceHelper.PAYOUT_RULE_NEXT_MONTH_PAYDAY
        )
        assertEquals(
            listOf(
                LocalDate.of(2026, 9, 14) to LocalDate.of(2026, 10, 4),
                LocalDate.of(2026, 10, 5) to LocalDate.of(2026, 10, 25)
            ),
            novPeriods
        )

        // 3. Kuun lopun lisäajo (>= 14 pv käsittelyviive)
        assertEquals(
            LocalDate.of(2026, 1, 30),
            ShiftAllowanceHelper.resolvePeriodPayoutDatePure(
                periodStart = LocalDate.of(2025, 12, 15),
                periodEnd = LocalDate.of(2026, 1, 4),
                paydayDay = 15,
                payoutRule = ShiftAllowanceHelper.PAYOUT_RULE_MONTH_END
            )
        )
        assertEquals(
            LocalDate.of(2026, 6, 30),
            ShiftAllowanceHelper.resolvePeriodPayoutDatePure(
                periodStart = LocalDate.of(2026, 5, 11),
                periodEnd = LocalDate.of(2026, 5, 31),
                paydayDay = 15,
                payoutRule = ShiftAllowanceHelper.PAYOUT_RULE_MONTH_END
            )
        )

        // 4. Liukuva maksupäivä (>= 14 pv viive): 4.10. + 14 = 18.10. -> 25. pv tili pe 23.10., 15. pv tili 13.11.
        assertEquals(
            LocalDate.of(2026, 10, 23),
            ShiftAllowanceHelper.resolvePeriodPayoutDatePure(
                periodStart = LocalDate.of(2026, 9, 14),
                periodEnd = LocalDate.of(2026, 10, 4),
                paydayDay = 25,
                payoutRule = ShiftAllowanceHelper.PAYOUT_RULE_NEXT_PAYDAY_MIN_LAG
            )
        )
        assertEquals(
            LocalDate.of(2026, 11, 13),
            ShiftAllowanceHelper.resolvePeriodPayoutDatePure(
                periodStart = LocalDate.of(2026, 9, 14),
                periodEnd = LocalDate.of(2026, 10, 4),
                paydayDay = 15,
                payoutRule = ShiftAllowanceHelper.PAYOUT_RULE_NEXT_PAYDAY_MIN_LAG
            )
        )

        // 5. Vuodenvaihteen jaksopoikkeus (16.11.–6.12. siirretty 31.12.2026): siirtyy joulukuulle eikä tuplaudu tammikuussa
        val decOverride = mapOf(LocalDate.of(2026, 11, 16) to LocalDate.of(2026, 12, 31))
        val decPeriods = ShiftAllowanceHelper.findPeriodsPaidInMonthPure(
            targetYm = YearMonth.of(2026, 12),
            anchorMonday = anchor,
            paydayDay = 15,
            payoutRule = ShiftAllowanceHelper.PAYOUT_RULE_NEXT_MONTH_PAYDAY,
            overrides = decOverride
        )
        assertEquals(2, decPeriods.size)
        assertEquals(LocalDate.of(2026, 10, 26), decPeriods[0].first)
        assertEquals(LocalDate.of(2026, 11, 16), decPeriods[1].first)
        val jan27Periods = ShiftAllowanceHelper.findPeriodsPaidInMonthPure(
            targetYm = YearMonth.of(2027, 1),
            anchorMonday = anchor,
            paydayDay = 15,
            payoutRule = ShiftAllowanceHelper.PAYOUT_RULE_NEXT_MONTH_PAYDAY,
            overrides = decOverride
        )
        assertEquals(listOf(LocalDate.of(2026, 12, 7) to LocalDate.of(2026, 12, 27)), jan27Periods)
    }

    @Test
    fun computeMonthlyNetEuros_appliesPercentAndFixedUnionFee() {
        assertEquals(2133.0, ShiftAllowanceHelper.computeMonthlyNetEuros(3000.0, 28.5, 12.0), 0.01)
        assertEquals(0.0, ShiftAllowanceHelper.computeMonthlyNetEuros(10.0, 30.0, 15.0), 0.001)
    }
    @Test
    fun detectPeriodWorkPercentMismatchPure_detectsMismatchAndIgnoresAbsencesAndVacation() {
        val pStart = LocalDate.of(2026, 2, 2)
        val pEnd = pStart.plusDays(20)
        val emptyMap = emptyMap<LocalDate, CalendarDisplayDay>()

        val fullOnPart = ShiftAllowanceHelper.detectPeriodWorkPercentMismatchPure(
            periodStart = pStart,
            periodEnd = pEnd,
            totalWorkedMinutes = 6885,
            configuredPercent = 80,
            dayMap = emptyMap
        )
        assertNotNull(fullOnPart)
        assertEquals(100, fullOnPart!!.suggestedPercent)

        val singleExtraShift = ShiftAllowanceHelper.detectPeriodWorkPercentMismatchPure(
            periodStart = pStart,
            periodEnd = pEnd,
            totalWorkedMinutes = 5988,
            configuredPercent = 80,
            dayMap = emptyMap
        )
        assertNull(singleExtraShift)

        val partOnFull = ShiftAllowanceHelper.detectPeriodWorkPercentMismatchPure(
            periodStart = pStart,
            periodEnd = pEnd,
            totalWorkedMinutes = 5508,
            configuredPercent = 100,
            dayMap = emptyMap
        )
        assertNotNull(partOnFull)
        assertEquals(80, partOnFull!!.suggestedPercent)

        val sickMap = mapOf(
            pStart to CalendarDisplayDay(
                date = pStart,
                shifts = emptyList(),
                absences = listOf(CalendarDisplayAbsence("Lomarahavapaa", "vacation", 1)),
                requests = emptyList(),
                hasCommentCircle = false
            )
        )
        assertNull(
            ShiftAllowanceHelper.detectPeriodWorkPercentMismatchPure(
                periodStart = pStart,
                periodEnd = pEnd,
                totalWorkedMinutes = 5508,
                configuredPercent = 100,
                dayMap = sickMap
            )
        )

        val vacMap = (0L..4L).associate { off ->
            val d = pStart.plusDays(off)
            d to CalendarDisplayDay(
                date = d,
                shifts = emptyList(),
                absences = listOf(CalendarDisplayAbsence("Vuosiloma", "vacation", 1)),
                requests = emptyList(),
                hasCommentCircle = false
            )
        }
        assertNull(
            ShiftAllowanceHelper.detectPeriodWorkPercentMismatchPure(
                periodStart = pStart,
                periodEnd = pEnd,
                totalWorkedMinutes = 3672,
                configuredPercent = 80,
                dayMap = vacMap
            )
        )
    }

    @Test
    fun resolveAllowancePayoutDatesPure_filtersEmptyPeriodsAndRespectsOverrides() {
        val anchor = LocalDate.of(2026, 12, 28)
        val decStart = LocalDate.of(2026, 12, 1)
        val decEnd = LocalDate.of(2026, 12, 31)
        val eveShift = CalendarDisplayShift(
            startText = "13:00",
            endText = "21:00",
            startMinutes = 13 * 60,
            endMinutes = 21 * 60,
            location = "Osasto A",
            shiftName = "Iltavuoro",
            role = "",
            rawTitle = "Iltavuoro"
        )
        fun dayWithEve(d: LocalDate) = d to CalendarDisplayDay(
            date = d,
            shifts = listOf(eveShift),
            absences = emptyList(),
            requests = emptyList(),
            hasCommentCircle = false
        )

        // 1. Ilman 28.–31.12. lisävuoroja ja ilman poikkeusta -> vain 15.1.2027
        val decMapNoLate = mapOf(
            dayWithEve(LocalDate.of(2026, 12, 3)),
            dayWithEve(LocalDate.of(2026, 12, 12))
        )
        assertEquals(
            listOf(LocalDate.of(2027, 1, 15)),
            ShiftAllowanceHelper.resolveAllowancePayoutDatesPure(
                rangeStart = decStart,
                rangeEnd = decEnd,
                anchorMonday = anchor,
                paydayDay = 15,
                payoutRule = ShiftAllowanceHelper.PAYOUT_RULE_NEXT_MONTH_PAYDAY,
                dayMap = decMapNoLate,
                zone = helsinkiZone
            )
        )

        // 2. Vuodenvaihteen poikkeus 16.11.–6.12. -> 31.12.2026 (ei vielä 28.–31.12. vuoroja)
        val decOverride = mapOf(LocalDate.of(2026, 11, 16) to LocalDate.of(2026, 12, 31))
        assertEquals(
            listOf(LocalDate.of(2026, 12, 31), LocalDate.of(2027, 1, 15)),
            ShiftAllowanceHelper.resolveAllowancePayoutDatesPure(
                rangeStart = decStart,
                rangeEnd = decEnd,
                anchorMonday = anchor,
                paydayDay = 15,
                payoutRule = ShiftAllowanceHelper.PAYOUT_RULE_NEXT_MONTH_PAYDAY,
                overrides = decOverride,
                dayMap = decMapNoLate,
                zone = helsinkiZone
            )
        )

        // 3. Iltavuoro myös 29.12. -> 15.2.2027 lisätään mukaan järjestyksessä
        val decMapWithLate = decMapNoLate + dayWithEve(LocalDate.of(2026, 12, 29))
        assertEquals(
            listOf(LocalDate.of(2026, 12, 31), LocalDate.of(2027, 1, 15), LocalDate.of(2027, 2, 15)),
            ShiftAllowanceHelper.resolveAllowancePayoutDatesPure(
                rangeStart = decStart,
                rangeEnd = decEnd,
                anchorMonday = anchor,
                paydayDay = 15,
                payoutRule = ShiftAllowanceHelper.PAYOUT_RULE_NEXT_MONTH_PAYDAY,
                overrides = decOverride,
                dayMap = decMapWithLate,
                zone = helsinkiZone
            )
        )
    }

    @Test
    fun computeYearlyDeductionEstimatePure_handlesPercentAndFixedUnionModes() {
        // 1. Prosenttiperusteinen AY: 30 000 € brutto, 11 % vero + 8,19 % sivukulut + 1,1 % AY = 20,29 %
        val pctEst = ShiftAllowanceHelper.computeYearlyDeductionEstimatePure(
            basePayEuros = 24000.0,
            extrasAndVacationEuros = 6000.0,
            taxPercent = 11.0,
            includeStatutory = true,
            statutoryPercent = 8.19,
            unionMode = ShiftAllowanceHelper.UNION_FEE_MODE_PERCENT,
            unionRateOrFixed = 1.1,
            activeMonthsCount = 12,
            coveredMonths = 12
        )
        assertNotNull(pctEst)
        assertEquals(30000.0, pctEst!!.annualGrossEuros, 0.01)
        assertEquals(3300.0, pctEst.taxEuros, 0.01)
        assertEquals(2457.0, pctEst.statutoryEuros, 0.01)
        assertEquals(330.0, pctEst.unionEuros, 0.01)
        assertEquals(6087.0, pctEst.totalDeductionsEuros, 0.01)
        assertEquals(23913.0, pctEst.netEuros, 0.01)

        // 2. Kiinteä €/kk-kassamaksu: 12 €/kk × 10 aktiivista kuukautta = 120 €
        val fixedEst = ShiftAllowanceHelper.computeYearlyDeductionEstimatePure(
            basePayEuros = 20000.0,
            extrasAndVacationEuros = 0.0,
            taxPercent = 20.0,
            includeStatutory = false,
            statutoryPercent = 8.0,
            unionMode = ShiftAllowanceHelper.UNION_FEE_MODE_FIXED,
            unionRateOrFixed = 12.0,
            activeMonthsCount = 10,
            coveredMonths = 10
        )
        assertNotNull(fixedEst)
        assertEquals(0.0, fixedEst!!.statutoryEuros, 0.001)
        assertEquals(120.0, fixedEst.unionEuros, 0.001)
        assertEquals(10, fixedEst.unionMonthsCount)
        assertEquals(15880.0, fixedEst.netEuros, 0.01)

        // 3. Pieni brutto rajautuu nollaan
        val clamped = ShiftAllowanceHelper.computeYearlyDeductionEstimatePure(
            basePayEuros = 50.0,
            extrasAndVacationEuros = 0.0,
            taxPercent = 30.0,
            includeStatutory = false,
            statutoryPercent = 0.0,
            unionMode = ShiftAllowanceHelper.UNION_FEE_MODE_FIXED,
            unionRateOrFixed = 100.0,
            activeMonthsCount = 1,
            coveredMonths = 1
        )
        assertNotNull(clamped)
        assertEquals(0.0, clamped!!.netEuros, 0.001)
    }
    @Test
    fun resolveAllowancePayoutDatesPure_returnsEmptyWhenNoAllowancesInRange() {
        val anchor = LocalDate.of(2026, 12, 28)
        val morningOnlyShift = CalendarDisplayShift(
            startText = "07:00",
            endText = "15:00",
            startMinutes = 7 * 60,
            endMinutes = 15 * 60,
            location = "Osasto A",
            shiftName = "Aamuvuoro",
            role = "",
            rawTitle = "Aamuvuoro"
        )
        val tueOnlyMap = mapOf(
            LocalDate.of(2026, 12, 1) to CalendarDisplayDay(
                date = LocalDate.of(2026, 12, 1),
                shifts = listOf(morningOnlyShift),
                absences = emptyList(),
                requests = emptyList(),
                hasCommentCircle = false
            )
        )
        assertEquals(
            emptyList<LocalDate>(),
            ShiftAllowanceHelper.resolveAllowancePayoutDatesPure(
                rangeStart = LocalDate.of(2026, 12, 1),
                rangeEnd = LocalDate.of(2026, 12, 31),
                anchorMonday = anchor,
                paydayDay = 15,
                payoutRule = ShiftAllowanceHelper.PAYOUT_RULE_NEXT_MONTH_PAYDAY,
                dayMap = tueOnlyMap,
                zone = helsinkiZone
            )
        )
    }
}
