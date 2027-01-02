package fi.numeron.vuorovahti

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId

class SurprisesEasterEggTest {

    @Test
    fun detectRareDay_identifiesFriday13thLeapDayAndSolstices() {
        val helsinki = ZoneId.of("Europe/Helsinki")
        assertEquals(RareDayKind.FRIDAY_13TH, CareerEasterEggHelper.detectRareDay(LocalDate.of(2026, 11, 13), en = false, zone = helsinki)?.kind)
        assertEquals(RareDayKind.LEAP_DAY, CareerEasterEggHelper.detectRareDay(LocalDate.of(2028, 2, 29), en = false, zone = helsinki)?.kind)
        assertEquals(RareDayKind.SUMMER_SOLSTICE, CareerEasterEggHelper.detectRareDay(LocalDate.of(2026, 6, 21), en = false, zone = helsinki)?.kind)
        assertEquals(RareDayKind.WINTER_SOLSTICE, CareerEasterEggHelper.detectRareDay(LocalDate.of(2026, 12, 21), en = false, zone = helsinki)?.kind)
        assertNull(CareerEasterEggHelper.detectRareDay(LocalDate.of(2026, 12, 13), en = false, zone = helsinki))
    }

    @Test
    fun detectCompletedStreakFinish_detectsNightRunAndSixShiftRun() {
        val nightShifts = listOf(
            WorkShift("Yö", LocalDateTime.of(2026, 12, 10, 21, 0), LocalDateTime.of(2026, 12, 11, 7, 0), isAllDayLeave = false),
            WorkShift("Yö", LocalDateTime.of(2026, 12, 11, 21, 0), LocalDateTime.of(2026, 12, 12, 7, 0), isAllDayLeave = false),
            WorkShift("Yö", LocalDateTime.of(2026, 12, 12, 21, 0), LocalDateTime.of(2026, 12, 13, 7, 0), isAllDayLeave = false)
        )
        val nightBanner = CareerEasterEggHelper.detectCompletedStreakFinish(
            shifts = nightShifts,
            completedOutDt = LocalDateTime.of(2026, 12, 13, 7, 0),
            en = false
        )
        assertNotNull(nightBanner)
        assertEquals("NIGHT_STREAK", nightBanner?.kind)

        val sixShifts = (0 until 6).map { idx ->
            val d = LocalDate.of(2026, 12, 1).plusDays(idx.toLong())
            WorkShift("Aamu", d.atTime(7, 0), d.atTime(15, 0), isAllDayLeave = false)
        }
        val sixBanner = CareerEasterEggHelper.detectCompletedStreakFinish(
            shifts = sixShifts,
            completedOutDt = LocalDateTime.of(2026, 12, 6, 15, 0),
            en = false
        )
        assertNotNull(sixBanner)
        assertEquals("SIX_SHIFT_STREAK", sixBanner?.kind)
    }

    @Test
    fun detectCompletedStreakFinish_breaksOnSingleDayOffAndValidatesHost() {
        // Yksi vapaayö välissä (10.12. ja 12.12.) ei saa käynnistää yöputkibanneria
        val gappedNights = listOf(
            WorkShift("Yö", LocalDateTime.of(2026, 12, 10, 21, 0), LocalDateTime.of(2026, 12, 11, 7, 0), isAllDayLeave = false),
            WorkShift("Yö", LocalDateTime.of(2026, 12, 12, 21, 0), LocalDateTime.of(2026, 12, 13, 7, 0), isAllDayLeave = false)
        )
        assertNull(
            CareerEasterEggHelper.detectCompletedStreakFinish(
                shifts = gappedNights,
                completedOutDt = LocalDateTime.of(2026, 12, 13, 7, 0),
                en = false
            )
        )

        // Yksi vapaapäivä keskellä 6 päivävuoroa ei saa käynnistää 6 vuoron banneria
        val gappedDays = listOf(1, 2, 3, 5, 6, 7).map { dom ->
            val d = LocalDate.of(2026, 12, dom)
            WorkShift("Aamu", d.atTime(7, 0), d.atTime(15, 0), isAllDayLeave = false)
        }
        assertNull(
            CareerEasterEggHelper.detectCompletedStreakFinish(
                shifts = gappedDays,
                completedOutDt = LocalDateTime.of(2026, 12, 7, 15, 0),
                en = false
            )
        )

        // Aamu -> seuraavan päivän ilta (>24 h väli, mutta kalenteripäiväero 1) kuuluu 6 pv putkeen
        val mixedSix = listOf(
            WorkShift("Aamu", LocalDateTime.of(2026, 12, 1, 6, 0), LocalDateTime.of(2026, 12, 1, 14, 0), isAllDayLeave = false),
            WorkShift("Ilta", LocalDateTime.of(2026, 12, 2, 15, 0), LocalDateTime.of(2026, 12, 2, 23, 0), isAllDayLeave = false),
            WorkShift("Ilta", LocalDateTime.of(2026, 12, 3, 14, 0), LocalDateTime.of(2026, 12, 3, 22, 0), isAllDayLeave = false),
            WorkShift("Ilta", LocalDateTime.of(2026, 12, 4, 14, 0), LocalDateTime.of(2026, 12, 4, 22, 0), isAllDayLeave = false),
            WorkShift("Aamu", LocalDateTime.of(2026, 12, 5, 7, 0), LocalDateTime.of(2026, 12, 5, 15, 0), isAllDayLeave = false),
            WorkShift("Aamu", LocalDateTime.of(2026, 12, 6, 7, 0), LocalDateTime.of(2026, 12, 6, 15, 0), isAllDayLeave = false)
        )
        val mixedBanner = CareerEasterEggHelper.detectCompletedStreakFinish(
            shifts = mixedSix,
            completedOutDt = LocalDateTime.of(2026, 12, 6, 15, 0),
            en = false
        )
        assertNotNull(mixedBanner)
        assertEquals("SIX_SHIFT_STREAK", mixedBanner?.kind)

        // BackgroundAuthHelper host- ja HTTPS-suojaus
        assertTrue(BackgroundAuthHelper.isSameSecureHost("https://demo.numeronwfm.com", "https://demo.numeronwfm.com/Login/Login"))
        assertFalse(BackgroundAuthHelper.isSameSecureHost("https://demo.numeronwfm.com", "http://demo.numeronwfm.com/Login/Login"))
        assertFalse(BackgroundAuthHelper.isSameSecureHost("https://demo.numeronwfm.com", "https://evil.example.com/Login"))
        assertFalse(BackgroundAuthHelper.isSameSecureHost("https://demo.numeronwfm.com", "https://demo.numeronwfm.com:8443/Login"))
    }

    @Test
    fun yearlyProfile_scoringBalancesTwelveKindsAndAppliesAntiRepeatPenalty() {
        // 1. Vakiyökkö pysyy Yökyöpelinä jopa toistovähennyksellä
        val pureNight = YearlyFunStatsHelper.resolveProfileKind(
            totalShifts = 160, morningCount = 20, eveningCount = 20, nightCount = 120,
            holidaysWorkedCount = 7, unitsCount = 1, prevProfileKind = YearlyFunStatsHelper.ProfileKind.NIGHT_OWL
        )
        assertEquals(YearlyFunStatsHelper.ProfileKind.NIGHT_OWL, pureNight.first)

        // 2. Tasaväkinen kolmivuorovuosi saa Kolmivuoron taiturin, seuraavana vuonna toistovähennys vaihtaa Yökyöpeliin
        val tripleA = YearlyFunStatsHelper.resolveProfileKind(
            totalShifts = 200, morningCount = 75, eveningCount = 75, nightCount = 50,
            holidaysWorkedCount = 7, unitsCount = 2, longestWorkStreakDays = 8
        )
        assertEquals(YearlyFunStatsHelper.ProfileKind.TRIPLE_SHIFT_ACE, tripleA.first)
        val tripleB = YearlyFunStatsHelper.resolveProfileKind(
            totalShifts = 200, morningCount = 75, eveningCount = 75, nightCount = 50,
            holidaysWorkedCount = 7, unitsCount = 2, longestWorkStreakDays = 8,
            prevProfileKind = YearlyFunStatsHelper.ProfileKind.TRIPLE_SHIFT_ACE
        )
        assertEquals(YearlyFunStatsHelper.ProfileKind.NIGHT_OWL, tripleB.first)

        // 3. Uudet profiilit voittavat omilla vahvuuksillaan
        assertEquals(
            YearlyFunStatsHelper.ProfileKind.ROAD_WARRIOR,
            YearlyFunStatsHelper.resolveProfileKind(
                totalShifts = 200, morningCount = 110, eveningCount = 85, nightCount = 5,
                holidaysWorkedCount = 4, unitsCount = 2, totalCommuteKm = 11200.0
            ).first
        )
        assertEquals(
            YearlyFunStatsHelper.ProfileKind.WEEKEND_GUARDIAN,
            YearlyFunStatsHelper.resolveProfileKind(
                totalShifts = 130, morningCount = 60, eveningCount = 65, nightCount = 5,
                holidaysWorkedCount = 4, unitsCount = 1, workedWeekendsCount = 34, coveredWeekendsCount = 44
            ).first
        )
        assertEquals(
            YearlyFunStatsHelper.ProfileKind.LONG_SHIFT_TITAN,
            YearlyFunStatsHelper.resolveProfileKind(
                totalShifts = 180, morningCount = 100, eveningCount = 75, nightCount = 5,
                holidaysWorkedCount = 3, unitsCount = 1, longShiftsCount = 34
            ).first
        )
        assertEquals(
            YearlyFunStatsHelper.ProfileKind.RECHARGE_MASTER,
            YearlyFunStatsHelper.resolveProfileKind(
                totalShifts = 180, morningCount = 95, eveningCount = 80, nightCount = 5,
                holidaysWorkedCount = 3, unitsCount = 1, workedWeekendsCount = 20, coveredWeekendsCount = 46,
                longestOffStreakDays = 30
            ).first
        )

        // 4. Alkuvuoden mysteeritila ja menneen vuoden alaraja
        assertEquals(
            YearlyFunStatsHelper.ProfileReadiness.EARLY_YEAR,
            YearlyFunStatsHelper.resolveProfileReadinessPure(2027, totalShifts = 40, completedShifts = 20, today = LocalDate.of(2027, 2, 20))
        )
        assertEquals(
            YearlyFunStatsHelper.ProfileReadiness.EARLY_YEAR,
            YearlyFunStatsHelper.resolveProfileReadinessPure(2027, totalShifts = 20, completedShifts = 18, today = LocalDate.of(2027, 3, 15))
        )
        assertEquals(
            YearlyFunStatsHelper.ProfileReadiness.READY,
            YearlyFunStatsHelper.resolveProfileReadinessPure(2027, totalShifts = 28, completedShifts = 16, today = LocalDate.of(2027, 3, 15))
        )
        assertEquals(
            YearlyFunStatsHelper.ProfileReadiness.INSUFFICIENT_DATA,
            YearlyFunStatsHelper.resolveProfileReadinessPure(2025, totalShifts = 10, completedShifts = 10, today = LocalDate.of(2027, 1, 5))
        )
        assertEquals(
            YearlyFunStatsHelper.ProfileReadiness.READY,
            YearlyFunStatsHelper.resolveProfileReadinessPure(2025, totalShifts = 15, completedShifts = 15, today = LocalDate.of(2027, 1, 5))
        )
    }

    @Test
    fun careerProfileAndArchetype_avoidSingleStreakOrDaylightBottleneck() {
        // 1. Yksittäinen 9 pv putki 6 vuoden uralla ei saa kaapata aamupainotteisen hoitajan uraprofiilia
        val morningCareer = YearlyFunStatsHelper.resolveProfileKind(
            totalShifts = 1150, morningCount = 736, eveningCount = 414, nightCount = 0,
            holidaysWorkedCount = 26, unitsCount = 2, yearsCount = 6,
            otherUnitShiftsCount = 30, workedWeekendsCount = 145, coveredWeekendsCount = 288,
            longestWorkStreakDays = 9, longShiftsCount = 8, totalCommuteKm = 9000.0, longestOffStreakDays = 31,
            isCareer = true, effectiveYears = 6.0, longStreakYearsCount = 1, longOffYearsCount = 2, maxUnitsInSingleYear = 2
        )
        assertEquals(YearlyFunStatsHelper.ProfileKind.EARLY_BIRD, morningCareer.first)

        // 2. Oikea putkijuoksija (putkia toistuvasti lähes joka vuosi) voittaa edelleen uramoodissakin
        val streakCareer = YearlyFunStatsHelper.resolveProfileKind(
            totalShifts = 1150, morningCount = 600, eveningCount = 550, nightCount = 0,
            holidaysWorkedCount = 28, unitsCount = 2, yearsCount = 6,
            otherUnitShiftsCount = 40, workedWeekendsCount = 140, coveredWeekendsCount = 288,
            longestWorkStreakDays = 11, longShiftsCount = 10, totalCommuteKm = 10000.0, longestOffStreakDays = 24,
            isCareer = true, effectiveYears = 6.0, longStreakYearsCount = 5, longOffYearsCount = 1, maxUnitsInSingleYear = 2
        )
        assertEquals(YearlyFunStatsHelper.ProfileKind.STREAK_RUNNER, streakCareer.first)

        // 3. Työpaikkaa kahdesti vaihtanut (6 yksikköä 6 vuodessa, max 2/v) ei muutu Osastojen kiertolaiseksi
        val jobSwitchCareer = YearlyFunStatsHelper.resolveProfileKind(
            totalShifts = 1150, morningCount = 590, eveningCount = 560, nightCount = 0,
            holidaysWorkedCount = 24, unitsCount = 6, yearsCount = 6,
            otherUnitShiftsCount = 207, workedWeekendsCount = 140, coveredWeekendsCount = 288,
            longestWorkStreakDays = 6, longShiftsCount = 10, totalCommuteKm = 12000.0, longestOffStreakDays = 25,
            isCareer = true, effectiveYears = 6.0, longStreakYearsCount = 0, longOffYearsCount = 1, maxUnitsInSingleYear = 2
        )
        assertEquals(YearlyFunStatsHelper.ProfileKind.STEADY_ANCHOR, jobSwitchCareer.first)

        // 4. Absurdien uratilastojen arkkityyppi: 2-vuorotyön ilta-/aamupainotus voittaa päivänvalon
        val eveningTwoShift = CareerTotalsSnapshot(
            shiftCount = 600L, totalMins = 288000L, morningShifts = 210L, eveningShifts = 390L,
            nightShifts = 0L, nightMins = 0L, weekendShifts = 110L,
            totalCommuteKm = 5000.0, firstYear = 2023, lastYear = 2026, coveredMonths = 48
        )
        assertEquals("evening", CareerEasterEggHelper.resolveCareerArchetypeKeyPure(eveningTwoShift))

        val balancedDaylight = eveningTwoShift.copy(morningShifts = 300L, eveningShifts = 300L)
        assertEquals("daylight", CareerEasterEggHelper.resolveCareerArchetypeKeyPure(balancedDaylight))
    }

    @Test
    fun commuteMap_resolvesDynamicOriginAndScalesFinlandEuropeWorld() {
        // 1. Organisaatio-URL:sta päättely (hyvinvointialueet)
        assertEquals("Joensuu", YearlyFunStatsHelper.resolveCommuteOriginCityPure("https://siunsote.numeronwfm.com").name)
        assertEquals("Tampere", YearlyFunStatsHelper.resolveCommuteOriginCityPure("https://pirha.numeronwfm.com").name)
        assertEquals("Turku", YearlyFunStatsHelper.resolveCommuteOriginCityPure("https://varha.numeronwfm.com").name)
        assertEquals("Oulu", YearlyFunStatsHelper.resolveCommuteOriginCityPure("https://pohde.numeronwfm.com").name)

        // 2. Yksityinen työnantaja -> kuntatunnistus yksikkönimestä
        assertEquals(
            "Joensuu",
            YearlyFunStatsHelper.resolveCommuteOriginCityPure("https://yritys.numeronwfm.com", listOf("Outokumpu Onni")).name
        )
        assertEquals(
            "Tampere",
            YearlyFunStatsHelper.resolveCommuteOriginCityPure("https://yritys.numeronwfm.com", listOf("Nokian hoivakoti")).name
        )

        // 3. Demotila palauttaa aina Helsingin
        assertEquals("Helsinki", YearlyFunStatsHelper.resolveCommuteOriginCityPure("https://siunsote.numeronwfm.com", listOf("Joensuu"), isDemo = true).name)

        // 4. 3-tasoinen karttavalinta Joensuusta: Suomi -> Eurooppa -> Maailma
        val joensuu = YearlyFunStatsHelper.resolveCommuteOriginCityPure("siunsote")
        val domestic = YearlyFunStatsHelper.pickCommuteRoutePure(800.0, joensuu)
        assertEquals(YearlyFunStatsHelper.CommuteMapScope.FINLAND, domestic.scope)
        assertFalse(domestic.target.name == "Joensuu")

        val europe = YearlyFunStatsHelper.pickCommuteRoutePure(4500.0, joensuu)
        assertEquals(YearlyFunStatsHelper.CommuteMapScope.EUROPE, europe.scope)
        assertEquals("Joensuu", europe.origin.name)

        val world = YearlyFunStatsHelper.pickCommuteRoutePure(16000.0, joensuu)
        assertEquals(YearlyFunStatsHelper.CommuteMapScope.WORLD, world.scope)
        assertTrue(world.roundTripKm in 13000..18500)

        val careerWorld = YearlyFunStatsHelper.pickCommuteRoutePure(65000.0, joensuu)
        assertEquals(YearlyFunStatsHelper.CommuteMapScope.WORLD, careerWorld.scope)
        assertNotNull(careerWorld.multiplier)
        assertTrue((careerWorld.multiplier ?: 0.0) > 1.5)
    }

    @Test
    fun stampAccuracyThresholdArchiveMergeAndProfileTotals_workCorrectly() {
        val helsinki = ZoneId.of("Europe/Helsinki")
        val sh = CalendarDisplayShift("07:00", "15:00", 7 * 60, 15 * 60, "Osasto A", "Aamu", "", "Aamu")

        // 1. Liian pieni otanta (2 vuoroa / 4 leimausta) ei saa palauttaa vuosikoosteen leimaustarkkuutta oletusrajoilla
        val twoDays = mapOf(
            LocalDate.of(2026, 3, 2) to CalendarDisplayDay(LocalDate.of(2026, 3, 2), listOf(sh), emptyList(), emptyList(), false),
            LocalDate.of(2026, 3, 3) to CalendarDisplayDay(LocalDate.of(2026, 3, 3), listOf(sh), emptyList(), emptyList(), false)
        )
        val fourStamps = listOf(
            StampHistoryRow("1", "02.03.2026", "06:59", "Sisään", true, ""),
            StampHistoryRow("2", "02.03.2026", "15:01", "Ulos", false, ""),
            StampHistoryRow("3", "03.03.2026", "07:00", "Sisään", true, ""),
            StampHistoryRow("4", "03.03.2026", "15:02", "Ulos", false, "")
        )
        assertNull(YearlyInsightsHelper.computeStampAccuracyPure(2026, twoDays, fourStamps, helsinki))

        // 2. Riittävä otanta (15 vuoroa / 30 leimausta) hyväksytään oletusrajoilla
        val fifteenDays = LinkedHashMap<LocalDate, CalendarDisplayDay>()
        val thirtyStamps = ArrayList<StampHistoryRow>()
        for (i in 0 until 15) {
            val d = LocalDate.of(2026, 4, 1).plusDays(i.toLong())
            fifteenDays[d] = CalendarDisplayDay(d, listOf(sh), emptyList(), emptyList(), false)
            val dStr = d.format(ShiftDomainUtils.FMT_DATE_PADDED)
            thirtyStamps.add(StampHistoryRow("${i * 2 + 1}", dStr, "06:59", "Sisään", true, ""))
            thirtyStamps.add(StampHistoryRow("${i * 2 + 2}", dStr, "15:01", "Ulos", false, ""))
        }
        val acc = YearlyInsightsHelper.computeStampAccuracyPure(2026, fifteenDays, thirtyStamps, helsinki)
        assertNotNull(acc)
        assertEquals(15, acc?.matchedShifts)
        assertEquals(30, acc?.totalStampsCompared)
        assertEquals(100, acc?.onTimePercent)

        // 3. Leimausarkiston yhdistäminen dedublikoi ja päivittää muokatun rivin rowId:n perusteella
        val existing = listOf(
            StampHistoryRow("10", "01.04.2026", "07:02", "IN", true, ""),
            StampHistoryRow("11", "01.04.2026", "15:00", "OUT", false, "")
        )
        val incoming = listOf(
            StampHistoryRow("10", "01.04.2026", "06:58", "Sisään", true, ""),
            StampHistoryRow("12", "02.04.2026", "07:00", "Sisään", true, "")
        )
        val merged = NumeronCacheStore.mergeStampHistoryRowsPure(existing, incoming)
        assertEquals(3, merged.size)
        assertEquals("06:58", merged.first { it.rowId == "10" }.timeText)

        // 4. Pyhä- ja viikonloppuprofiilit palauttavat kokonaismäärän metric2-kentässä
        val holProf = YearlyFunStatsHelper.resolveProfileKind(
            totalShifts = 143, morningCount = 64, eveningCount = 79, nightCount = 0,
            holidaysWorkedCount = 9, unitsCount = 2, totalHolidaysCount = 15
        )
        assertEquals(YearlyFunStatsHelper.ProfileKind.HOLIDAY_HERO, holProf.first)
        assertEquals(9, holProf.second)
        assertEquals(15, holProf.third)

        val wkndProf = YearlyFunStatsHelper.resolveProfileKind(
            totalShifts = 185, morningCount = 105, eveningCount = 80, nightCount = 0,
            holidaysWorkedCount = 4, unitsCount = 1, workedWeekendsCount = 33, coveredWeekendsCount = 47
        )
        assertEquals(YearlyFunStatsHelper.ProfileKind.WEEKEND_GUARDIAN, wkndProf.first)
        assertEquals(33, wkndProf.second)
        assertEquals(47, wkndProf.third)
    }

    @Test
    fun stampArchiveBugsAndOriginSlugBoundary_areFixed() {
        val helsinki = ZoneId.of("Europe/Helsinki")
        val refDate = LocalDate.of(2026, 5, 10)

        // 1. "Tänään" / "Eilen" tulkitaan tallennuspäivää (referenceDate) vasten eikä kuluvaa päivää vasten
        val relRows = listOf(
            StampHistoryRow("101", "Tänään", "07:00", "Sisään", true, ""),
            StampHistoryRow("102", "Eilen", "15:00", "Ulos", false, "")
        )
        val merged1 = NumeronCacheStore.mergeStampHistoryRowsPure(emptyList(), relRows, referenceDate = refDate)
        assertEquals("10.05.2026", merged1.first { it.rowId == "101" }.dayText)
        assertEquals("09.05.2026", merged1.first { it.rowId == "102" }.dayText)

        // 2. directionText normalisoituu ("IN"/"OUT"), joten toinen yhdistäminen on täysin identtinen (ei turhaa levykirjoitusta)
        assertEquals("IN", merged1.first { it.rowId == "101" }.directionText)
        assertEquals("OUT", merged1.first { it.rowId == "102" }.directionText)
        val merged2 = NumeronCacheStore.mergeStampHistoryRowsPure(merged1, relRows, referenceDate = refDate)
        assertEquals(merged1, merged2)

        // 3. Sama rowId eri kellonajalla dedublikoituu computeStampAccuracyPure():ssa (tuoreempi voittaa)
        val sh = CalendarDisplayShift("07:00", "15:00", 7 * 60, 15 * 60, "Yksikkö A", "Aamu", "", "Aamu")
        val days = mapOf(
            LocalDate.of(2026, 5, 10) to CalendarDisplayDay(LocalDate.of(2026, 5, 10), listOf(sh), emptyList(), emptyList(), false),
            LocalDate.of(2026, 5, 11) to CalendarDisplayDay(LocalDate.of(2026, 5, 11), listOf(sh), emptyList(), emptyList(), false)
        )
        val editedRows = listOf(
            StampHistoryRow("201", "10.05.2026", "07:30", "IN", true, ""),
            StampHistoryRow("201", "10.05.2026", "07:01", "IN", true, ""),
            StampHistoryRow("202", "11.05.2026", "07:00", "IN", true, "")
        )
        val acc = YearlyInsightsHelper.computeStampAccuracyPure(
            2026, days, editedRows, helsinki, minMatchedShifts = 2, minStampsCompared = 2
        )
        assertNotNull(acc)
        assertEquals(2, acc?.totalStampsCompared)
        assertEquals(100, acc?.onTimePercent)

        // 4. Lyhyt 4 merkin tunnus ("sata") ei saa osua osittaisosumalla satunnaisiin nimiin, mutta täsmäosuma toimii
        assertEquals("Pori", YearlyFunStatsHelper.resolveCommuteOriginCityPure("https://sata.numeronwfm.com").name)
        assertEquals("Helsinki", YearlyFunStatsHelper.resolveCommuteOriginCityPure("https://satamapalvelut.numeronwfm.com").name)
    }

    @Test
    fun sixBugFixes_stampCacheArchiveBalanceMedals_workCorrectly() {
        // 1. Suhteelliset päivätekstit ("Tänään" / "Eilen") normalisoidaan tallennuspäivää vasten
        val ref = LocalDate.of(2026, 6, 15)
        val todayRow = StampHistoryRow("1", "Tänään", "07:00", "Sisään", true, "")
        val yestRow = StampHistoryRow("2", "Yesterday", "15:00", "Out", false, "")
        val concreteRow = StampHistoryRow("3", "10.06.2026", "07:00", "Sisään", true, "")
        assertEquals("15.06.2026", NumeronCacheStore.normalizeStampRowDayTextPure(todayRow, ref).dayText)
        assertEquals("14.06.2026", NumeronCacheStore.normalizeStampRowDayTextPure(yestRow, ref).dayText)
        assertEquals("10.06.2026", NumeronCacheStore.normalizeStampRowDayTextPure(concreteRow, ref).dayText)

        // 2. Vuosiarkiston poissaolomaski: lomarahavapaa -> bitti 2 (ei vuosiloma 4), osapoissaolo -> 0
        assertEquals(2, YearlyArchiveStore.encodeAbsenceMaskPure(listOf(CalendarDisplayAbsence("Lomarahavapaa", "vacation", 1))))
        assertEquals(4, YearlyArchiveStore.encodeAbsenceMaskPure(listOf(CalendarDisplayAbsence("Vuosiloma", "vacation", 1))))
        assertEquals(0, YearlyArchiveStore.encodeAbsenceMaskPure(listOf(CalendarDisplayAbsence("10:00–15:00 Sairausloma", "sick", 1))))
        assertEquals(1, YearlyArchiveStore.encodeAbsenceMaskPure(listOf(CalendarDisplayAbsence("Sairausloma", "sick", 1))))

        // 3. Tulevan kuukausirajan ylittävän jakson vapaa rajakuukausi tallennetaan, kun kuukaudessa on julkaistuja vuoroja
        val pStart = LocalDate.of(2026, 6, 28)
        val pEnd = LocalDate.of(2026, 7, 18)
        assertTrue(
            PeriodBalanceManager.shouldKeepMonthSnapshotForPeriodPure(
                monthPlannedEmpty = true,
                existing = null,
                monthKey = "2026-06",
                periodStart = pStart,
                periodEnd = pEnd,
                today = LocalDate.of(2026, 6, 15),
                monthHasAnyScheduledShifts = true
            )
        )
        assertFalse(
            PeriodBalanceManager.shouldKeepMonthSnapshotForPeriodPure(
                monthPlannedEmpty = true,
                existing = null,
                monthKey = "2026-06",
                periodStart = pStart,
                periodEnd = pEnd,
                today = LocalDate.of(2026, 6, 15),
                monthHasAnyScheduledShifts = false
            )
        )

        // 4. HolidayMedalHelper ei myönnä mitaleja tulevista vuoroista maxDate-rajalla
        val helsinki = ZoneId.of("Europe/Helsinki")
        val shNight = CalendarDisplayShift("21:00", "07:00", 21 * 60, 7 * 60, "Yksikkö A", "Yö", "", "Yö")
        val shDay = CalendarDisplayShift("07:00", "15:00", 7 * 60, 15 * 60, "Yksikkö A", "Aamu", "", "Aamu")
        fun day(d: LocalDate, s: CalendarDisplayShift) = d to CalendarDisplayDay(d, listOf(s), emptyList(), emptyList(), false)
        val months = mapOf(
            (2026 to 3) to MonthDisplayData(2026, 3, mapOf(day(LocalDate.of(2026, 3, 28), shNight))),
            (2026 to 10) to MonthDisplayData(2026, 10, mapOf(day(LocalDate.of(2026, 10, 24), shNight))),
            (2026 to 12) to MonthDisplayData(2026, 12, mapOf(
                day(LocalDate.of(2026, 12, 27), shDay),
                day(LocalDate.of(2026, 12, 28), shDay),
                day(LocalDate.of(2026, 12, 31), shNight)
            ))
        )
        val midYearSummary = HolidayMedalHelper.evaluateHolidayYearSummary(
            year = 2026,
            zone = helsinki,
            maxDate = LocalDate.of(2026, 6, 1)
        ) { y, m -> months[y to m] }
        assertNull(midYearSummary.medals.firstOrNull { it.kind == HolidayMedalHelper.HolidayKind.BETWEEN_HOLIDAYS })
        assertNull(midYearSummary.medals.firstOrNull { it.kind == HolidayMedalHelper.HolidayKind.TIME_TRAVELER })
        val dstMid = midYearSummary.medals.firstOrNull { it.kind == HolidayMedalHelper.HolidayKind.DST_TIME_TRAVELER }
        assertNotNull(dstMid)
        assertEquals(1, dstMid?.metricValue)

        val futureYearSummary = HolidayMedalHelper.evaluateHolidayYearSummary(
            year = 2027,
            zone = helsinki,
            maxDate = LocalDate.of(2026, 6, 1)
        ) { y, m -> months[y to m] }
        assertTrue(futureYearSummary.medals.isEmpty())
    }
}
