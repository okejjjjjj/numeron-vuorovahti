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

    @Test
    fun resolvePaydayDatesForRangePure_includesMainAndOverridePayouts() {
        val anchor = LocalDate.of(2026, 12, 28)
        val overrides = mapOf(LocalDate.of(2026, 11, 16) to LocalDate.of(2026, 12, 31))
        val dates = ShiftAllowanceHelper.resolvePaydayDatesForRangePure(
            rangeStart = LocalDate.of(2026, 12, 1),
            rangeEnd = LocalDate.of(2026, 12, 31),
            anchorMonday = anchor,
            paydayDay = 15,
            payoutRule = ShiftAllowanceHelper.PAYOUT_RULE_NEXT_MONTH_PAYDAY,
            overrides = overrides
        )
        assertTrue(LocalDate.of(2026, 12, 15) in dates)
        assertTrue(LocalDate.of(2026, 12, 31) in dates)
    }
    @Test
    fun computeCategoryStreaksAndPeriodStatsPure_detectsStreaksAndExtremes() {
        fun mkShift(sH: Int, eH: Int) = CalendarDisplayShift(
            startText = "%02d:00".format(sH),
            endText = "%02d:00".format(eH),
            startMinutes = sH * 60,
            endMinutes = eH * 60,
            location = "Osasto A",
            shiftName = "Vuoro",
            role = "",
            rawTitle = "Vuoro"
        )
        fun mkDay(d: LocalDate, sH: Int, eH: Int) = d to CalendarDisplayDay(
            date = d,
            shifts = listOf(mkShift(sH, eH)),
            absences = emptyList(),
            requests = emptyList(),
            hasCommentCircle = false
        )
        // Anchor: 2026-01-05 (Mon) -> P1: 5.1.-25.1., P2: 26.1.-15.2.
        val anchor = LocalDate.of(2026, 1, 5)
        val dayMap = mapOf(
            // 3 consecutive morning shifts in P1
            mkDay(LocalDate.of(2026, 1, 5), 7, 15),
            mkDay(LocalDate.of(2026, 1, 6), 7, 15),
            mkDay(LocalDate.of(2026, 1, 7), 7, 15),
            // 2 consecutive night shifts in P1
            mkDay(LocalDate.of(2026, 1, 10), 21, 7),
            mkDay(LocalDate.of(2026, 1, 11), 21, 7),
            // 2 consecutive evening shifts in P2 (lighter period)
            mkDay(LocalDate.of(2026, 1, 28), 13, 21),
            mkDay(LocalDate.of(2026, 1, 29), 13, 21),
            // Cover February so P2 end month is covered
            mkDay(LocalDate.of(2026, 2, 2), 7, 15)
        )
        val (mS, eS, nS) = YearlyFunStatsHelper.computeCategoryStreaksPure(
            year = 2026,
            allDays = dayMap,
            streakLimitDate = LocalDate.of(2026, 12, 31)
        )
        assertEquals(3, mS?.days)
        assertEquals(2, eS?.days)
        assertEquals(2, nS?.days)

        val (strong, light, maxSh) = YearlyFunStatsHelper.computePeriodStatsPure(
            year = 2026,
            allDays = dayMap,
            anchorMonday = anchor,
            streakLimitDate = LocalDate.of(2026, 12, 31)
        )
        assertEquals(LocalDate.of(2026, 1, 5), strong?.periodStart)
        assertEquals(5, strong?.shiftCount)
        assertEquals(LocalDate.of(2026, 1, 26), light?.periodStart)
        assertEquals(3, light?.shiftCount)
        assertEquals(5, maxSh?.shiftCount)
    }
    @Test
    fun computeStampAccuracyPure_calculatesOnTimeAndDeltas() {
        val mShift = CalendarDisplayShift(
            startText = "07:00",
            endText = "15:00",
            startMinutes = 7 * 60,
            endMinutes = 15 * 60,
            location = "Osasto A",
            shiftName = "Aamu",
            role = "",
            rawTitle = "Aamu"
        )
        val allDays = mapOf(
            LocalDate.of(2026, 3, 2) to CalendarDisplayDay(LocalDate.of(2026, 3, 2), listOf(mShift), emptyList(), emptyList(), false),
            LocalDate.of(2026, 3, 3) to CalendarDisplayDay(LocalDate.of(2026, 3, 3), listOf(mShift), emptyList(), emptyList(), false)
        )
        val stamps = listOf(
            StampHistoryRow("1", "02.03.2026", "06:58", "Sisään", true, ""),
            StampHistoryRow("2", "02.03.2026", "15:02", "Ulos", false, ""),
            StampHistoryRow("3", "03.03.2026", "06:52", "Sisään", true, ""),
            StampHistoryRow("4", "03.03.2026", "15:00", "Ulos", false, "")
        )
        val acc = YearlyInsightsHelper.computeStampAccuracyPure(2026, allDays, stamps, helsinkiZone, minMatchedShifts = 2, minStampsCompared = 2)
        assertNotNull(acc)
        assertEquals(2, acc!!.matchedShifts)
        assertEquals(4, acc.totalStampsCompared)
        assertEquals(3, acc.onTimeCount)
        assertEquals(75, acc.onTimePercent)
        assertEquals(-5.0, acc.avgStartDeltaMinutes!!, 0.01)
        assertEquals(1.0, acc.avgEndDeltaMinutes!!, 0.01)
    }

    @Test
    fun resolvePaydayDatesForRangePure_omitsMainPaydayWhenExcludedForHourly() {
        val anchor = LocalDate.of(2026, 12, 28)
        val dates = ShiftAllowanceHelper.resolvePaydayDatesForRangePure(
            rangeStart = LocalDate.of(2026, 12, 1),
            rangeEnd = LocalDate.of(2026, 12, 31),
            anchorMonday = anchor,
            paydayDay = 15,
            payoutRule = ShiftAllowanceHelper.PAYOUT_RULE_MONTH_END,
            includeMainPaydayForMonth = { false }
        )
        assertFalse(LocalDate.of(2026, 12, 15) in dates)
        assertTrue(LocalDate.of(2026, 12, 31) in dates)
    }
    @Test
    fun computePeriodStatsPure_includesCrossYearPeriodInEndYear() {
        val sh = CalendarDisplayShift("07:00", "15:00", 7 * 60, 15 * 60, "Osasto A", "Aamu", "", "Aamu")
        fun mkDay(d: LocalDate) = d to CalendarDisplayDay(d, listOf(sh), emptyList(), emptyList(), false)
        // Cross-year period: 2026-12-28 .. 2027-01-17 (ends in 2027)
        val anchor = LocalDate.of(2026, 12, 28)
        val dayMap = mapOf(
            mkDay(LocalDate.of(2026, 12, 29)),
            mkDay(LocalDate.of(2026, 12, 30)),
            mkDay(LocalDate.of(2027, 1, 4)),
            mkDay(LocalDate.of(2027, 1, 5))
        )
        val (strong, _, maxSh) = YearlyFunStatsHelper.computePeriodStatsPure(
            year = 2027,
            allDays = dayMap,
            anchorMonday = anchor,
            streakLimitDate = LocalDate.of(2027, 12, 31)
        )
        assertEquals(LocalDate.of(2026, 12, 28), strong?.periodStart)
        assertEquals(4, maxSh?.shiftCount)
    }
    @Test
    fun computeStampAccuracyPure_matchesMidnightStartClockInFromPrevEvening() {
        val midnightShift = CalendarDisplayShift("00:00", "08:00", 0, 8 * 60, "Osasto A", "Yö", "", "Yö")
        val allDays = mapOf(
            LocalDate.of(2026, 1, 1) to CalendarDisplayDay(LocalDate.of(2026, 1, 1), listOf(midnightShift), emptyList(), emptyList(), false),
            LocalDate.of(2026, 1, 2) to CalendarDisplayDay(LocalDate.of(2026, 1, 2), listOf(midnightShift), emptyList(), emptyList(), false)
        )
        val stamps = listOf(
            StampHistoryRow("1", "31.12.2025", "23:56", "Sisään", true, ""),
            StampHistoryRow("2", "01.01.2026", "23:58", "Sisään", true, "")
        )
        val acc = YearlyInsightsHelper.computeStampAccuracyPure(2026, allDays, stamps, helsinkiZone, minMatchedShifts = 2, minStampsCompared = 2)
        assertNotNull(acc)
        assertEquals(2, acc!!.matchedShifts)
        assertEquals(100, acc.onTimePercent)
        assertEquals(-3.0, acc.avgStartDeltaMinutes!!, 0.01)
    }
    @Test
    fun computeHourlyMinutes_aggregatesShiftHoursAcrossMidnight() {
        val nightShift = CalendarDisplayShift("22:00", "02:00", 22 * 60, 2 * 60, "Osasto A", "Yö", "", "Yö")
        val allDays = mapOf(
            LocalDate.of(2026, 5, 1) to CalendarDisplayDay(LocalDate.of(2026, 5, 1), listOf(nightShift), emptyList(), emptyList(), false)
        )
        val hm = YearlyInsightsHelper.computeHourlyMinutes(allDays, 2026)
        assertEquals(60, hm[22])
        assertEquals(60, hm[23])
        assertEquals(60, hm[0])
        assertEquals(60, hm[1])
        assertEquals(0, hm[2])
    }

    @Test
    fun computeSalaryProgressionPure_handlesMonthlySingleAndMixed() {
        // Yksi porras ei riitä kehityskäyrään
        assertNull(
            YearlyShowcaseHelper.computeSalaryProgressionPure(
                listOf(SalaryHistoryEntry(LocalDate.of(1970, 1, 1), ShiftAllowanceHelper.SALARY_MODE_MONTHLY, 2600.0, 163))
            )
        )

        // Kolme kuukausipalkkaporrasta (järjestämättömänä syötteenä)
        val monthly = YearlyShowcaseHelper.computeSalaryProgressionPure(
            listOf(
                SalaryHistoryEntry(LocalDate.of(2025, 6, 1), ShiftAllowanceHelper.SALARY_MODE_MONTHLY, 2950.0, 163),
                SalaryHistoryEntry(LocalDate.of(1970, 1, 1), ShiftAllowanceHelper.SALARY_MODE_MONTHLY, 2500.0, 163),
                SalaryHistoryEntry(LocalDate.of(2024, 6, 1), ShiftAllowanceHelper.SALARY_MODE_MONTHLY, 2750.0, 163)
            )
        )
        assertNotNull(monthly)
        assertFalse(monthly!!.isHourlyBasis)
        assertFalse(monthly.isMixedMode)
        assertEquals(3, monthly.steps.size)
        assertEquals(2, monthly.raiseCount)
        assertEquals(450.0, monthly.totalDeltaAmount, 0.01)
        assertEquals(18.0, monthly.totalDeltaPercent!!, 0.01)
        assertNull(monthly.steps[0].deltaAmount)
        assertEquals(250.0, monthly.steps[1].deltaAmount!!, 0.01)
        assertEquals(10.0, monthly.steps[1].deltaPercent!!, 0.01)

        // Sekatila (tuntipalkka -> kuukausipalkka) vertaillaan tuntipalkkana
        val mixed = YearlyShowcaseHelper.computeSalaryProgressionPure(
            listOf(
                SalaryHistoryEntry(LocalDate.of(2023, 1, 1), ShiftAllowanceHelper.SALARY_MODE_HOURLY, 15.0, 163),
                SalaryHistoryEntry(LocalDate.of(2025, 1, 1), ShiftAllowanceHelper.SALARY_MODE_MONTHLY, 2934.0, 163)
            )
        )
        assertNotNull(mixed)
        assertTrue(mixed!!.isHourlyBasis)
        assertTrue(mixed.isMixedMode)
        assertEquals(15.0, mixed.firstComparable, 0.01)
        assertEquals(18.0, mixed.latestComparable, 0.01)
        assertEquals(3.0, mixed.totalDeltaAmount, 0.01)
        assertEquals(20.0, mixed.totalDeltaPercent!!, 0.01)
    }

    @Test
    fun taxHistory_enforcesCurrentYearOnlyAnd45PercentPastCoverage() {
        val today = LocalDate.of(2026, 12, 30)
        val entries = listOf(
            // 2024: alkaa 1.8.2024 -> 153 / 366 = 41.8 % (<= 45 %) -> vain brutto
            TaxHistoryEntry(LocalDate.of(2024, 8, 1), 22.0),
            // 2025: alkaa 1.7.2025 -> 184 / 365 = 50.4 % (> 45 %) -> netto sallittu
            TaxHistoryEntry(LocalDate.of(2025, 7, 1), 20.0),
            // 2026: kuluva vuosi kahdella portaalla
            TaxHistoryEntry(LocalDate.of(2026, 1, 1), 18.0),
            TaxHistoryEntry(LocalDate.of(2026, 7, 1), 22.0)
        )

        // 2024: alle 45 % -> ei nettoarviota vuodelle eikä yksittäiselle päivälle
        val cov2024 = ShiftAllowanceHelper.computeYearlyTaxCoveragePure(entries, 2024, today)
        assertFalse(cov2024.isSufficientForNet)
        assertNull(ShiftAllowanceHelper.resolveTaxPercentForDatePure(entries, LocalDate.of(2024, 10, 15), today))

        // 2025: yli 45 % -> netto sallittu, 1.7. alkaen 20 %, ennen sitä null
        val cov2025 = ShiftAllowanceHelper.computeYearlyTaxCoveragePure(entries, 2025, today)
        assertTrue(cov2025.isSufficientForNet)
        assertEquals(20.0, cov2025.weightedAverageTaxPercent!!, 0.01)
        assertNull(ShiftAllowanceHelper.resolveTaxPercentForDatePure(entries, LocalDate.of(2025, 5, 15), today))
        assertEquals(20.0, ShiftAllowanceHelper.resolveTaxPercentForDatePure(entries, LocalDate.of(2025, 9, 15), today)!!, 0.01)

        // 2026: kuluva vuosi -> painotettu keskiarvo ja päiväkohtainen haku toimivat
        val cov2026 = ShiftAllowanceHelper.computeYearlyTaxCoveragePure(entries, 2026, today)
        assertTrue(cov2026.isSufficientForNet)
        assertEquals(18.0, ShiftAllowanceHelper.resolveTaxPercentForDatePure(entries, LocalDate.of(2026, 3, 15), today)!!, 0.01)
        assertEquals(22.0, ShiftAllowanceHelper.resolveTaxPercentForDatePure(entries, LocalDate.of(2026, 11, 15), today)!!, 0.01)

        // 2027: 2026 veroprosentti EI valu seuraavalle vuodelle
        assertNull(ShiftAllowanceHelper.resolveTaxPercentForDatePure(entries, LocalDate.of(2027, 1, 15), today))
        val cov2027 = ShiftAllowanceHelper.computeYearlyTaxCoveragePure(entries, 2027, today)
        assertFalse(cov2027.isSufficientForNet)

        // Legacy-fallback kohdistuu vain kuluvalle vuodelle
        val legacy = ShiftAllowanceHelper.applyLegacyTaxFallback(emptyList(), 21.5, today)
        assertEquals(1, legacy.size)
        assertEquals(LocalDate.of(2026, 1, 1), legacy[0].effectiveFrom)
        assertNull(ShiftAllowanceHelper.resolveTaxPercentForDatePure(legacy, LocalDate.of(2025, 12, 15), today))
    }

    @Test
    fun computeProratedMonthlySalaryValuePure_proratesMidMonthRaiseAndModeSwitch() {
        val hist = listOf(
            SalaryHistoryEntry(LocalDate.of(1970, 1, 1), ShiftAllowanceHelper.SALARY_MODE_MONTHLY, 2500.0, 163),
            SalaryHistoryEntry(LocalDate.of(2025, 6, 15), ShiftAllowanceHelper.SALARY_MODE_MONTHLY, 2800.0, 163),
            SalaryHistoryEntry(LocalDate.of(2026, 4, 1), ShiftAllowanceHelper.SALARY_MODE_MONTHLY, 2950.0, 163)
        )
        // Toukokuu 2025: pelkkä vanha palkka
        assertEquals(
            2500.0,
            ShiftAllowanceHelper.computeProratedMonthlySalaryValuePure(hist, YearMonth.of(2025, 5))!!,
            0.01
        )
        // Kesäkuu 2025 (30 pv): 14 pv × 2500 + 16 pv × 2800 = 79 800 / 30 = 2660.0
        assertEquals(
            2660.0,
            ShiftAllowanceHelper.computeProratedMonthlySalaryValuePure(hist, YearMonth.of(2025, 6))!!,
            0.01
        )
        // Huhtikuu 2026: uusi palkka kuun 1. päivästä alkaen
        assertEquals(
            2950.0,
            ShiftAllowanceHelper.computeProratedMonthlySalaryValuePure(hist, YearMonth.of(2026, 4))!!,
            0.01
        )
        // Palkkamuodon vaihdos kesken kuun (tunti -> kuukausi 16.6. alkaen: 15/30 kuukaudesta)
        val switchHist = listOf(
            SalaryHistoryEntry(LocalDate.of(2025, 1, 1), ShiftAllowanceHelper.SALARY_MODE_HOURLY, 16.0, 163),
            SalaryHistoryEntry(LocalDate.of(2025, 6, 16), ShiftAllowanceHelper.SALARY_MODE_MONTHLY, 3000.0, 163)
        )
        assertNull(ShiftAllowanceHelper.computeProratedMonthlySalaryValuePure(switchHist, YearMonth.of(2025, 5)))
        assertEquals(
            1500.0,
            ShiftAllowanceHelper.computeProratedMonthlySalaryValuePure(switchHist, YearMonth.of(2025, 6))!!,
            0.01
        )
    }

    @Test
    fun computeTaxIncomeLimitProgressPure_tracksPaceAndExceedance() {
        val proj = ShiftAllowanceHelper.computeTaxIncomeLimitProgressPure(
            annualGrossEuros = 24000.0,
            limitEuros = 36000.0,
            coveredMonths = 6,
            isCurrentYear = true
        )!!
        assertEquals(12000.0, proj.remainingEuros, 0.01)
        assertEquals(48000.0, proj.projectedFullYearGrossEuros!!, 0.01)
        assertEquals(9, proj.projectedExceedMonth)

        val over = ShiftAllowanceHelper.computeTaxIncomeLimitProgressPure(
            annualGrossEuros = 38500.0,
            limitEuros = 36000.0,
            coveredMonths = 11,
            isCurrentYear = true
        )!!
        assertEquals(-2500.0, over.remainingEuros, 0.01)
        assertNull(over.projectedExceedMonth)

        val safe = ShiftAllowanceHelper.computeTaxIncomeLimitProgressPure(
            annualGrossEuros = 15000.0,
            limitEuros = 36000.0,
            coveredMonths = 6,
            isCurrentYear = true
        )!!
        assertEquals(30000.0, safe.projectedFullYearGrossEuros!!, 0.01)
        assertNull(safe.projectedExceedMonth)
    }

    @Test
    fun computeTaxIncomeLimitProgressPure_separatesOneOffHolidayBonusFromMonthlyPace() {
        // Heinäkuu (7 kk): 7 x 3000 € peruspalkka + 1800 € kertaluonteinen lomaraha = 22 800 €
        // Oikea vuosiennuste = 36 000 + 1800 = 37 800 € (ei 22 800 / 7 * 12 = 39 086 €)
        val postBonus = ShiftAllowanceHelper.computeTaxIncomeLimitProgressPure(
            annualGrossEuros = 22800.0,
            limitEuros = 38000.0,
            coveredMonths = 7,
            isCurrentYear = true,
            oneOffHolidayBonusIncludedEuros = 1800.0,
            annualHolidayBonusEstimateEuros = 1800.0,
            holidayBonusPayoutMonth = 7
        )!!
        assertEquals(37800.0, postBonus.projectedFullYearGrossEuros!!, 0.01)
        assertNull(postBonus.projectedExceedMonth)

        // Toukokuu (5 kk) ennen heinäkuun lomarahaa: 5 x 3000 € = 15 000 €, lomaraha 2000 € heinäkuussa
        // Vuosiennuste = 36 000 + 2000 = 38 000 € -> ylittää 37 000 € rajan joulukuussa (kk 12)
        val preBonus = ShiftAllowanceHelper.computeTaxIncomeLimitProgressPure(
            annualGrossEuros = 15000.0,
            limitEuros = 37000.0,
            coveredMonths = 5,
            isCurrentYear = true,
            oneOffHolidayBonusIncludedEuros = 0.0,
            annualHolidayBonusEstimateEuros = 2000.0,
            holidayBonusPayoutMonth = 7
        )!!
        assertEquals(38000.0, preBonus.projectedFullYearGrossEuros!!, 0.01)
        assertEquals(12, preBonus.projectedExceedMonth)
    }

    @Test
    fun clearPrefKeyLists_protectTaxAndPaydayAndClearTaxHistory() {
        val ovKeys = ShiftAllowanceHelper.PERIOD_WORK_PERCENT_OVERRIDE_PREF_KEYS
        assertTrue(PrefKeys.ALLOWANCE_PERIOD_WORK_PERCENT_JSON in ovKeys)
        assertFalse(PrefKeys.ALLOWANCE_PAYDAY_DAY in ovKeys)
        assertFalse(PrefKeys.ALLOWANCE_TAX_PERCENT in ovKeys)
        assertFalse(PrefKeys.ALLOWANCE_WORK_PERCENT_HISTORY_JSON in ovKeys)

        val allKeys = ShiftAllowanceHelper.SALARY_SETTINGS_CLEAR_PREF_KEYS
        assertTrue(PrefKeys.ALLOWANCE_TAX_HISTORY_JSON in allKeys)
        assertTrue(PrefKeys.ALLOWANCE_TAX_INCOME_LIMIT_EUROS in allKeys)
    }

    @Test
    fun nextYearTaxCard_opensInNovemberAndAppliesToNextYearDatesOnly() {
        assertFalse(ShiftAllowanceHelper.canEnterNextYearTaxCard(LocalDate.of(2026, 10, 31)))
        assertEquals(2026, ShiftAllowanceHelper.maxAllowedTaxCardYear(LocalDate.of(2026, 10, 31)))
        assertTrue(ShiftAllowanceHelper.canEnterNextYearTaxCard(LocalDate.of(2026, 11, 1)))
        assertEquals(2027, ShiftAllowanceHelper.maxAllowedTaxCardYear(LocalDate.of(2026, 11, 1)))
        assertTrue(ShiftAllowanceHelper.canEnterNextYearTaxCard(LocalDate.of(2026, 12, 30)))

        val entries = listOf(
            TaxHistoryEntry(LocalDate.of(2026, 1, 1), 20.0),
            TaxHistoryEntry(LocalDate.of(2027, 1, 1), 18.5)
        )
        val novToday = LocalDate.of(2026, 11, 15)
        assertEquals(20.0, ShiftAllowanceHelper.resolveTaxPercentForDatePure(entries, novToday, novToday)!!, 0.001)
        assertEquals(20.0, ShiftAllowanceHelper.resolveTaxPercentForDatePure(entries, LocalDate.of(2026, 12, 31), novToday)!!, 0.001)
        assertEquals(18.5, ShiftAllowanceHelper.resolveTaxPercentForDatePure(entries, LocalDate.of(2027, 1, 15), novToday)!!, 0.001)
        assertTrue(ShiftAllowanceHelper.computeYearlyTaxCoveragePure(entries, 2027, novToday).isSufficientForNet)

        val serialized = ShiftAllowanceHelper.serializeTaxIncomeLimitsMapPure(mapOf(2026 to 36000.0, 2027 to 41500.0))
        val parsed = ShiftAllowanceHelper.parseTaxIncomeLimitsMapPure(serialized)
        assertEquals(36000.0, parsed[2026]!!, 0.01)
        assertEquals(41500.0, parsed[2027]!!, 0.01)
    }

    @Test
    fun tesProfilesAndCustomAllowances_computeWindowsRatesAndDecPushCorrectly() {
        val sat = LocalDate.of(2026, 12, 12)
        val satShift = CalendarDisplayShift("06:00", "22:00", 6 * 60, 22 * 60, "Osasto A", "Pitkä", "Hoitaja", "Osasto A")
        val satMap = mapOf(sat to CalendarDisplayDay(sat, listOf(satShift), emptyList(), emptyList(), false))

        // SOSTES: ilta 18-21 (3h), yö 21-06 (1h klo 21-22), la 06-20 (14h), aatto 20-24 (2h)
        val sostesRules = ShiftAllowanceHelper.presetRulesForProfile(ShiftAllowanceHelper.TES_PROFILE_SOSTES)
        val sostesSum = ShiftAllowanceHelper.computeRangeAllowances(sat, sat, satMap, helsinkiZone, sostesRules)
        assertEquals(180, sostesSum.eveningMinutes)
        assertEquals(60, sostesSum.nightMinutes)
        assertEquals(14 * 60, sostesSum.saturdayMinutes)
        assertEquals(120, sostesSum.sundayMinutes)
        assertEquals(6900, sostesRules.fullPeriodRegularMinutes)
        assertEquals(460, sostesRules.holidayReductionMinutes)

        // TPTES: ilta 18-22 (4h), yö 22-07 (1h klo 06-07), la 07-18 (11h), aatto 18-24 (4h), yöprosentti 45 %
        val tptesRules = ShiftAllowanceHelper.presetRulesForProfile(ShiftAllowanceHelper.TES_PROFILE_TPTES)
        val tptesSum = ShiftAllowanceHelper.computeRangeAllowances(sat, sat, satMap, helsinkiZone, tptesRules)
        assertEquals(240, tptesSum.eveningMinutes)
        assertEquals(60, tptesSum.nightMinutes)
        assertEquals(11 * 60, tptesSum.saturdayMinutes)
        assertEquals(240, tptesSum.sundayMinutes)
        assertEquals(45.0, tptesRules.nightRate, 0.001)

        // Jouluaatto (24.12.) koko päivä +100 % SOTE/SOSTES/TPTES-säännöillä
        val xmasEve = LocalDate.of(2026, 12, 24)
        val xmasDayShift = CalendarDisplayShift("07:00", "15:00", 7 * 60, 15 * 60, "Osasto A", "Aamu", "Hoitaja", "Osasto A")
        val xmasMap = mapOf(xmasEve to CalendarDisplayDay(xmasEve, listOf(xmasDayShift), emptyList(), emptyList(), false))
        val xmasSum = ShiftAllowanceHelper.computeRangeAllowances(xmasEve, xmasEve, xmasMap, helsinkiZone)
        assertEquals(480, xmasSum.sundayMinutes)

        // Omat lisät kiinteällä €/h -tilalla + serialisointi
        val customEur = AllowanceTesRules(
            profileKey = ShiftAllowanceHelper.TES_PROFILE_CUSTOM,
            isCustom = true,
            rateMode = ShiftAllowanceHelper.ALLOWANCE_RATE_MODE_EURO,
            eveningStartHour = 18,
            eveningEndHour = 24,
            eveningRate = 1.33,
            nightStartHour = 0,
            nightEndHour = 6,
            nightRate = 2.50,
            saturdayStartHour = 13,
            saturdayEndHour = 24,
            saturdayRate = 0.0,
            sundayRatePercent = 100.0,
            eveStartHour = 24,
            fullDayMajorEves = false,
            fullPeriodRegularMinutes = ShiftAllowanceHelper.FULL_PERIOD_REGULAR_MINUTES,
            holidayReductionMinutes = ShiftAllowanceHelper.ARKIPYHA_REDUCTION_MINUTES
        )
        val roundTrip = ShiftAllowanceHelper.parseCustomRulesPure(ShiftAllowanceHelper.serializeCustomRulesPure(customEur))!!
        assertEquals(ShiftAllowanceHelper.ALLOWANCE_RATE_MODE_EURO, roundTrip.rateMode)
        assertEquals(1.33, roundTrip.eveningRate, 0.001)
        assertEquals(2.50, roundTrip.nightRate, 0.001)
        assertEquals(0.0, roundTrip.saturdayRate, 0.001)
        assertEquals(24, roundTrip.eveStartHour)
        val customSum = ShiftAllowanceHelper.computeRangeAllowances(sat, sat, satMap, helsinkiZone, roundTrip)
        assertEquals(240, customSum.eveningMinutes)
        assertEquals(0, customSum.saturdayMinutes)
        assertEquals(0, customSum.sundayMinutes)
        assertEquals(5.32, ShiftAllowanceHelper.computeRuleAllowanceEurosPure(240, 18.0, 1.33, isEuroMode = true), 0.001)

        // Joulukuun loppupuolen kertaluonteinen verokortin push-ilmoitus (15.-31.12.)
        assertNull(ShiftNotificationHelper.shouldSendDecemberTaxCardReminderPure(LocalDate.of(2026, 12, 14), false, true, true, false, 0))
        assertEquals(2027, ShiftNotificationHelper.shouldSendDecemberTaxCardReminderPure(LocalDate.of(2026, 12, 15), false, true, true, false, 0))
        assertNull(ShiftNotificationHelper.shouldSendDecemberTaxCardReminderPure(LocalDate.of(2026, 12, 20), false, true, true, false, 2027))
        assertNull(ShiftNotificationHelper.shouldSendDecemberTaxCardReminderPure(LocalDate.of(2026, 12, 20), false, true, true, true, 0))
        assertNull(ShiftNotificationHelper.shouldSendDecemberTaxCardReminderPure(LocalDate.of(2026, 12, 20), false, true, false, false, 0))
        assertNull(ShiftNotificationHelper.shouldSendDecemberTaxCardReminderPure(LocalDate.of(2026, 12, 20), true, true, true, false, 0))
    }

    @Test
    fun computeCareerAllowanceEurosPure_handlesSingleExactAndInterpolatedHistory() {
        val years = listOf(2022, 2023, 2024, 2025, 2026).map { y ->
            YearlyShowcaseHelper.YearlyAllowanceInput(
                year = y,
                eveningMinutes = 600,
                nightMinutes = 0,
                saturdayMinutes = 0,
                sundayMinutes = 600,
                eveningEuros = 25.0,
                nightEuros = 0.0,
                saturdayEuros = 0.0,
                sundayEuros = 170.0,
                compensationCount = if (y == 2026) 1 else 0,
                compensationTotalEuros = if (y == 2026) 100.0 else 0.0
            )
        }
        val soteRules = ShiftAllowanceHelper.presetRulesForProfile(ShiftAllowanceHelper.TES_PROFILE_SOTE)

        // 1) Vain yksi palkka monivuotisella uralla -> null (pysyy tuntinäkymässä)
        assertNull(
            YearlyShowcaseHelper.computeCareerAllowanceEurosPure(
                yearlyInputs = years,
                salaryHistory = listOf(SalaryHistoryEntry(LocalDate.of(1970, 1, 1), ShiftAllowanceHelper.SALARY_MODE_MONTHLY, 2950.0, 163)),
                tesRules = soteRules,
                currentYear = 2026
            )
        )

        // 2) Kattava vuosittainen palkkahistoria -> EXACT_HISTORY (summaa tarkat vuosikoosteiden eurot + korvaukset)
        val denseHistory = listOf(
            SalaryHistoryEntry(LocalDate.of(2022, 1, 1), ShiftAllowanceHelper.SALARY_MODE_MONTHLY, 2500.0, 163),
            SalaryHistoryEntry(LocalDate.of(2023, 6, 1), ShiftAllowanceHelper.SALARY_MODE_MONTHLY, 2620.0, 163),
            SalaryHistoryEntry(LocalDate.of(2024, 6, 1), ShiftAllowanceHelper.SALARY_MODE_MONTHLY, 2750.0, 163),
            SalaryHistoryEntry(LocalDate.of(2025, 6, 1), ShiftAllowanceHelper.SALARY_MODE_MONTHLY, 2860.0, 163),
            SalaryHistoryEntry(LocalDate.of(2026, 6, 1), ShiftAllowanceHelper.SALARY_MODE_MONTHLY, 2950.0, 163)
        )
        val exact = YearlyShowcaseHelper.computeCareerAllowanceEurosPure(years, denseHistory, soteRules, currentYear = 2026)
        assertNotNull(exact)
        assertEquals(YearlyShowcaseHelper.CareerEuroMode.EXACT_HISTORY, exact!!.mode)
        assertEquals(125.0, exact.eveningEuros, 0.01)
        assertEquals(850.0, exact.sundayEuros, 0.01)
        assertEquals(1, exact.compensationCount)
        assertEquals(100.0, exact.compensationTotalEuros, 0.01)
        assertEquals(1075.0, exact.combinedEuros, 0.01)

        // 3) Alkupalkka (EPOCH) + viimeisin palkka -> INTERPOLATED_RAISES tasaisella vuotuisella korotuksella
        val startAndLatest = listOf(
            SalaryHistoryEntry(LocalDate.of(1970, 1, 1), ShiftAllowanceHelper.SALARY_MODE_HOURLY, 15.0, 163),
            SalaryHistoryEntry(LocalDate.of(2026, 1, 1), ShiftAllowanceHelper.SALARY_MODE_HOURLY, 19.0, 163)
        )
        val interp = YearlyShowcaseHelper.computeCareerAllowanceEurosPure(years, startAndLatest, soteRules, currentYear = 2026)
        assertNotNull(interp)
        assertEquals(YearlyShowcaseHelper.CareerEuroMode.INTERPOLATED_RAISES, interp!!.mode)
        assertNotNull(interp.annualizedRaisePercent)
        // (19/15)^(1/4) - 1 ≈ +6.09 %/v
        assertTrue(interp.annualizedRaisePercent!! in 5.8..6.4)
        // 50 h sunnuntaita @ 15..19 €/h on tiukasti 750 € ja 950 € välissä
        assertTrue(interp.sundayEuros > 780.0 && interp.sundayEuros < 920.0)
        assertEquals(interp.totalAllowanceEuros + 100.0, interp.combinedEuros, 0.01)

        // 4) Palkkakehityksen keskimääräinen vuosikasvu (CAGR)
        val prog = YearlyShowcaseHelper.computeSalaryProgressionPure(startAndLatest, careerFirstYear = 2022)
        assertNotNull(prog)
        assertNotNull(prog!!.annualizedPercent)
        assertTrue(prog.annualizedPercent!! in 5.8..6.4)
    }

    @Test
    fun serviceTimeExperienceBonusAndCareerEarningsYoY_computeAccurately() {
        // 1) Palvelusajan laskennallinen alkupäivä myös tulevaisuuden viitepäivästä ("15 v täyttyy 1.6.2027")
        val derivedStart = ShiftAllowanceHelper.computeServiceStartFromDurationPure(LocalDate.of(2027, 6, 1), 15, 0)
        assertEquals(LocalDate.of(2012, 6, 1), derivedStart)

        // 2) Työkokemuslisän voimaantulo seuraavan kalenterikuukauden alusta (kuun 1. pv vs kesken kuun)
        assertEquals(
            LocalDate.of(2026, 9, 1),
            ShiftAllowanceHelper.resolveExperienceBonusEffectiveDatePure(LocalDate.of(2021, 9, 1), 5)
        )
        assertEquals(
            LocalDate.of(2026, 10, 1),
            ShiftAllowanceHelper.resolveExperienceBonusEffectiveDatePure(LocalDate.of(2021, 9, 15), 5)
        )
        // SOTE 5 v (+3 %) & 10 v (+8 %), TPTES 4 v (+6 %) & 7 v (+11 %)
        val sStart = LocalDate.of(2021, 9, 1)
        assertEquals(0.0, ShiftAllowanceHelper.resolveExperienceBonusPercentPure(sStart, LocalDate.of(2026, 8, 31), ShiftAllowanceHelper.TES_PROFILE_SOTE, true), 0.001)
        assertEquals(3.0, ShiftAllowanceHelper.resolveExperienceBonusPercentPure(sStart, LocalDate.of(2026, 9, 1), ShiftAllowanceHelper.TES_PROFILE_SOTE, true), 0.001)
        assertEquals(8.0, ShiftAllowanceHelper.resolveExperienceBonusPercentPure(sStart, LocalDate.of(2031, 9, 1), ShiftAllowanceHelper.TES_PROFILE_SOTE, true), 0.001)
        assertEquals(0.0, ShiftAllowanceHelper.resolveExperienceBonusPercentPure(sStart, LocalDate.of(2031, 9, 1), ShiftAllowanceHelper.TES_PROFILE_SOTE, false), 0.001)
        assertEquals(6.0, ShiftAllowanceHelper.resolveExperienceBonusPercentPure(sStart, LocalDate.of(2025, 9, 1), ShiftAllowanceHelper.TES_PROFILE_TPTES, true), 0.001)
        assertEquals(11.0, ShiftAllowanceHelper.resolveExperienceBonusPercentPure(sStart, LocalDate.of(2028, 9, 1), ShiftAllowanceHelper.TES_PROFILE_TPTES, true), 0.001)

        // 3) Automaattinen lomarahaporras (vajaa 1. lomanmääräytymisvuosi, normaali 5 %, 15 v -> 6 %)
        val r2022 = ShiftAllowanceHelper.resolveHolidayBonusRuleForYearPure(
            ShiftAllowanceHelper.HOLIDAY_BONUS_AUTO,
            LocalDate.of(2021, 9, 1),
            2022,
            ShiftAllowanceHelper.TES_PROFILE_SOTE
        )
        assertEquals(ShiftAllowanceHelper.HOLIDAY_BONUS_KT_4, r2022.effectiveMode)
        assertEquals(7, r2022.creditMonths)

        val r2023 = ShiftAllowanceHelper.resolveHolidayBonusRuleForYearPure(
            ShiftAllowanceHelper.HOLIDAY_BONUS_AUTO,
            LocalDate.of(2021, 9, 1),
            2023,
            ShiftAllowanceHelper.TES_PROFILE_SOTE
        )
        assertEquals(ShiftAllowanceHelper.HOLIDAY_BONUS_KT_5, r2023.effectiveMode)
        assertEquals(12, r2023.creditMonths)
        assertEquals(28, r2023.vacationDaysHint)

        val r2027Long = ShiftAllowanceHelper.resolveHolidayBonusRuleForYearPure(
            ShiftAllowanceHelper.HOLIDAY_BONUS_AUTO,
            LocalDate.of(2012, 3, 1),
            2027,
            ShiftAllowanceHelper.TES_PROFILE_SOTE
        )
        assertEquals(ShiftAllowanceHelper.HOLIDAY_BONUS_KT_6, r2027Long.effectiveMode)
        assertEquals(38, r2027Long.vacationDaysHint)

        // 4) Fiksattu aukkojen tunnistus: 7 porrasta, vain 2022-2023 osuu aukkoon 10/2021-4/2024
        val sevenSteps = listOf(
            SalaryHistoryEntry(LocalDate.of(2021, 9, 1), ShiftAllowanceHelper.SALARY_MODE_MONTHLY, 2020.0, 163),
            SalaryHistoryEntry(LocalDate.of(2021, 10, 1), ShiftAllowanceHelper.SALARY_MODE_MONTHLY, 2087.77, 163),
            SalaryHistoryEntry(LocalDate.of(2024, 4, 1), ShiftAllowanceHelper.SALARY_MODE_MONTHLY, 2258.90, 163),
            SalaryHistoryEntry(LocalDate.of(2024, 12, 1), ShiftAllowanceHelper.SALARY_MODE_MONTHLY, 2326.64, 163),
            SalaryHistoryEntry(LocalDate.of(2025, 12, 1), ShiftAllowanceHelper.SALARY_MODE_MONTHLY, 2432.75, 163),
            SalaryHistoryEntry(LocalDate.of(2026, 8, 1), ShiftAllowanceHelper.SALARY_MODE_MONTHLY, 2590.0, 163),
            SalaryHistoryEntry(LocalDate.of(2026, 12, 1), ShiftAllowanceHelper.SALARY_MODE_MONTHLY, 2677.04, 163)
        )
        val allowInputs = (2021..2026).map { y ->
            YearlyShowcaseHelper.YearlyAllowanceInput(y, 600, 0, 0, 600, 20.0, 0.0, 0.0, 150.0, 0, 0.0)
        }
        val gapEst = YearlyShowcaseHelper.computeCareerAllowanceEurosPure(allowInputs, sevenSteps, currentYear = 2026)!!
        assertEquals(YearlyShowcaseHelper.CareerEuroMode.INTERPOLATED_RAISES, gapEst.mode)
        assertEquals(listOf(2022, 2023), gapEst.interpolatedYears)
        assertEquals(listOf("10/2021–4/2024"), gapEst.interpolatedGapLabels)

        // 5) Koko uran palkkatulot & reilu samojen kuukausien vuosivertailu (+/- €)
        val m2021Active = BooleanArray(12) { it >= 8 } // syys-joulu (4 kk)
        val m2021Base = DoubleArray(12) { if (it >= 8) 2000.0 else 0.0 }
        val m2021Allow = DoubleArray(12) { if (it >= 8) 300.0 else 0.0 }

        val m2022Active = BooleanArray(12) { true } // kaikki 12 kk
        val m2022Base = DoubleArray(12) { 2100.0 }
        val m2022Allow = DoubleArray(12) { 350.0 }

        val m2023Active = BooleanArray(12) { true }
        val m2023Base = DoubleArray(12) { 2300.0 }
        val m2023Allow = DoubleArray(12) { 400.0 }

        val earnings = YearlyShowcaseHelper.computeCareerEarningsPure(
            yearlyInputs = listOf(
                YearlyShowcaseHelper.YearlyEarningsInput(2021, m2021Active, m2021Base, m2021Allow, 0.0, 0.0, 0.0, 7),
                YearlyShowcaseHelper.YearlyEarningsInput(2022, m2022Active, m2022Base, m2022Allow, 200.0, 100.0, 1000.0, 7),
                YearlyShowcaseHelper.YearlyEarningsInput(2023, m2023Active, m2023Base, m2023Allow, 300.0, 150.0, 1100.0, 7)
            ),
            today = LocalDate.of(2026, 12, 31)
        )!!
        assertEquals(28, earnings.totalCoveredMonths)
        assertEquals(2, earnings.yearComparisons.size)
        // 2023 vs 2022 = täysi vuosi (12 kk): (2300+400)*12 + 300+150+1100 = 33950 vs (2100+350)*12 + 200+100+1000 = 30700 -> +3250 €
        val cmp23 = earnings.yearComparisons.first { it.curYear == 2023 }
        assertTrue(cmp23.isFullYear)
        assertEquals(3250.0, cmp23.deltaEuros, 0.01)
        // 2022 vs 2021 = vain yhteiset 4 kk (syys-joulu): (2100+350)*4=9800 vs (2000+300)*4=9200 -> +600 €
        val cmp22 = earnings.yearComparisons.first { it.curYear == 2022 }
        assertFalse(cmp22.isFullYear)
        assertEquals(listOf(9, 10, 11, 12), cmp22.commonMonths)
        assertEquals(600.0, cmp22.deltaEuros, 0.01)
    }

    @Test
    fun fringeBenefits_computeTaxFreeBikeTaxablePhoneAndNetDeductionsAccurately() {
        val bike = FringeBenefitEntry(
            id = "bike1",
            name = "Työsuhdepyörä",
            kind = ShiftAllowanceHelper.BENEFIT_KIND_TAX_FREE_DEDUCTION,
            monthlyAmount = 100.0,
            startDate = LocalDate.of(2025, 1, 1),
            endDate = LocalDate.of(2026, 12, 31)
        )
        val phone = FringeBenefitEntry(
            id = "phone1",
            name = "Puhelinetu",
            kind = ShiftAllowanceHelper.BENEFIT_KIND_TAXABLE_ON_TOP,
            monthlyAmount = 20.0,
            startDate = LocalDate.of(2026, 7, 1),
            endDate = null
        )
        val lunch = FringeBenefitEntry(
            id = "lunch1",
            name = "Lounasetu",
            kind = ShiftAllowanceHelper.BENEFIT_KIND_NET_DEDUCTION,
            monthlyAmount = 50.0,
            startDate = LocalDate.of(2026, 1, 1),
            endDate = LocalDate.of(2026, 3, 31)
        )

        // Serialisointi + palautus
        val parsed = ShiftAllowanceHelper.parseBenefitsPure(ShiftAllowanceHelper.serializeBenefitsPure(listOf(bike, phone, lunch)))
        assertEquals(3, parsed.size)

        // Kuukausikohtainen aktiivisuus (tammi: pyörä + lounas; heinä: pyörä + puhelin; 2027/1: vain puhelin)
        val jan26 = ShiftAllowanceHelper.computeMonthlyBenefitsImpactPure(parsed, YearMonth.of(2026, 1))
        assertEquals(100.0, jan26.taxFreeDeductionEuros, 0.001)
        assertEquals(0.0, jan26.taxableOnTopEuros, 0.001)
        assertEquals(50.0, jan26.netDeductionEuros, 0.001)

        val jul26 = ShiftAllowanceHelper.computeMonthlyBenefitsImpactPure(parsed, YearMonth.of(2026, 7))
        assertEquals(100.0, jul26.taxFreeDeductionEuros, 0.001)
        assertEquals(20.0, jul26.taxableOnTopEuros, 0.001)
        assertEquals(0.0, jul26.netDeductionEuros, 0.001)

        val jan27 = ShiftAllowanceHelper.computeMonthlyBenefitsImpactPure(parsed, YearMonth.of(2027, 1))
        assertEquals(0.0, jan27.taxFreeDeductionEuros, 0.001)
        assertEquals(20.0, jan27.taxableOnTopEuros, 0.001)

        // Vuositason laskenta: 32 194,05 € brutto - 1 200 € verovapaa pyörä = 30 994,05 € verotettava,
        // mutta sivukulut (8,19 %) edelleen 32 194,05 € brutosta!
        val all12 = BooleanArray(12) { true }
        val yrImpact = ShiftAllowanceHelper.computeYearlyBenefitsImpactPure(listOf(bike), 2026, all12, 12)
        assertEquals(1200.0, yrImpact.taxFreeDeductionEuros, 0.01)

        val ded = ShiftAllowanceHelper.computeYearlyDeductionEstimatePure(
            basePayEuros = 25583.85,
            extrasAndVacationEuros = 6610.20,
            taxPercent = 11.0,
            includeStatutory = true,
            statutoryPercent = 8.19,
            unionMode = ShiftAllowanceHelper.UNION_FEE_MODE_PERCENT,
            unionRateOrFixed = 0.87,
            activeMonthsCount = 12,
            coveredMonths = 12,
            taxFreeBenefitsEuros = yrImpact.taxFreeDeductionEuros
        )!!
        assertEquals(32194.05, ded.annualGrossEuros, 0.01)
        assertEquals(30994.05, ded.taxableAnnualIncomeEuros, 0.01)
        assertEquals(30994.05 * 0.11, ded.taxEuros, 0.02)
        assertEquals(32194.05 * 0.0819, ded.statutoryEuros, 0.02)
        assertEquals(30994.05 * 0.0087, ded.unionEuros, 0.02)

        // Veronalainen puhelinetu (+20 €/kk) nostaa veroja & sivukuluja mutta ei tuo rahaa tilille
        val netWithoutPhone = ShiftAllowanceHelper.computeMonthlyNetWithBenefitsPure(
            3000.0, 20.0, true, 8.0, ShiftAllowanceHelper.UNION_FEE_MODE_PERCENT, 0.0, BenefitsImpactSummary()
        )
        val netWithPhone = ShiftAllowanceHelper.computeMonthlyNetWithBenefitsPure(
            3000.0, 20.0, true, 8.0, ShiftAllowanceHelper.UNION_FEE_MODE_PERCENT, 0.0, BenefitsImpactSummary(taxableOnTopEuros = 20.0)
        )
        assertEquals(20.0 * 0.28, netWithoutPhone - netWithPhone, 0.01)
    }

    @Test
    fun resolveAllowancePayoutDatesPure_respectsCustomTesRules() {
        val anchor = LocalDate.of(2026, 1, 5)
        val shiftDate = LocalDate.of(2026, 1, 7)
        val dayShift = CalendarDisplayShift(
            startText = "09:00",
            endText = "18:00",
            startMinutes = 9 * 60,
            endMinutes = 18 * 60,
            location = "Osasto",
            shiftName = "Päivä",
            role = "",
            rawTitle = "Päivä"
        )
        val dayMap = mapOf(
            shiftDate to CalendarDisplayDay(
                date = shiftDate,
                shifts = listOf(dayShift),
                absences = emptyList(),
                requests = emptyList(),
                hasCommentCircle = false
            )
        )
        val defaultDates = ShiftAllowanceHelper.resolveAllowancePayoutDatesPure(
            rangeStart = LocalDate.of(2026, 1, 1),
            rangeEnd = LocalDate.of(2026, 1, 31),
            anchorMonday = anchor,
            paydayDay = 15,
            payoutRule = ShiftAllowanceHelper.PAYOUT_RULE_NEXT_MONTH_PAYDAY,
            dayMap = dayMap
        )
        assertTrue(defaultDates.isEmpty())

        val customRules = ShiftAllowanceHelper.presetRulesForProfile(ShiftAllowanceHelper.TES_PROFILE_SOTE).copy(
            profileKey = ShiftAllowanceHelper.TES_PROFILE_CUSTOM,
            isCustom = true,
            eveningStartHour = 17
        )
        val customDates = ShiftAllowanceHelper.resolveAllowancePayoutDatesPure(
            rangeStart = LocalDate.of(2026, 1, 1),
            rangeEnd = LocalDate.of(2026, 1, 31),
            anchorMonday = anchor,
            paydayDay = 15,
            payoutRule = ShiftAllowanceHelper.PAYOUT_RULE_NEXT_MONTH_PAYDAY,
            dayMap = dayMap,
            rules = customRules
        )
        assertEquals(1, customDates.size)
    }
}
