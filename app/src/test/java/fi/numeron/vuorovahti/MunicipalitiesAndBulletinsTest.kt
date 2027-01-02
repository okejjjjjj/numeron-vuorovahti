package fi.numeron.vuorovahti

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.time.LocalDate
import java.time.LocalDateTime

class MunicipalitiesAndBulletinsTest {

    @Test
    fun finnishMunicipalities_detectsExtractsAndStripsInflectedForms() {
        assertTrue(FinnishMunicipalities.isMunicipality("Joensuu"))
        assertTrue(FinnishMunicipalities.isMunicipality("helsinki"))
        assertFalse(FinnishMunicipalities.isMunicipality("Osasto 4B"))

        val extracted = FinnishMunicipalities.extractMunicipalities("Keskussairaala, Joensuu")
        assertTrue(extracted.contains("joensuu"))

        val stripped = FinnishMunicipalities.stripMunicipalities(
            "Keskussairaala, Joensuu",
            setOf("joensuu")
        )
        assertEquals("Keskussairaala", stripped)

        // Jos koko nimi on pelkkä kunta, palautetaan alkuperäinen teksti (ei tyhjää)
        assertEquals(
            "Joensuu",
            FinnishMunicipalities.stripMunicipalities("Joensuu", setOf("joensuu"))
        )
    }

    @Test
    fun parseRequestDeadlineFromBulletin_extractsPeriodRangeAndDeadline() {
        val item = BulletinItem(
            title = "Työvuorotoiveet jakso 2/2027",
            dateText = "01.01.2027",
            htmlBody = "<p>Jakson 18.1.&ndash;7.2.2027 toiveet tulee jättää 4.1.2027 mennessä.</p>"
        )
        val parsed = ShiftDomainUtils.parseRequestDeadlineFromBulletin(item)
        assertNotNull(parsed)
        assertEquals(LocalDate.of(2027, 1, 18), parsed?.periodStart)
        assertEquals(LocalDate.of(2027, 2, 7), parsed?.periodEnd)
        assertEquals(LocalDate.of(2027, 1, 4), parsed?.deadlineDate)
        assertEquals("2/2027", parsed?.periodLabel)

        val unrelated = BulletinItem(
            title = "Kahvihuoneen siivous",
            dateText = "01.01.2027",
            htmlBody = "<p>Muistakaa tyhjentää jääkaappi perjantaina.</p>"
        )
        assertNull(ShiftDomainUtils.parseRequestDeadlineFromBulletin(unrelated))
    }

    @Test
    fun stripAnyAbsenceTimePrefix_handlesHyphenEnDashAndEmDash() {
        assertEquals("Sairausloma", ShiftDomainUtils.stripAnyAbsenceTimePrefix("7:00-15:00 Sairausloma"))
        assertEquals("Sairausloma", ShiftDomainUtils.stripAnyAbsenceTimePrefix("07:00–15:00 Sairausloma"))
        assertEquals("Osapoissaolo", ShiftDomainUtils.stripAnyAbsenceTimePrefix("12:15 — 14:00 Osapoissaolo"))
        assertEquals("Vuosiloma", ShiftDomainUtils.stripAnyAbsenceTimePrefix("Vuosiloma"))
    }

    @Test
    fun writeFileAtomically_writesAndOverwritesWithoutLeavingTmpFile() {
        val dir = Files.createTempDirectory("vv_atomic_test").toFile()
        try {
            val target = File(dir, "sample.json")
            ShiftDomainUtils.writeFileAtomically(target, "{\"v\":1}")
            assertEquals("{\"v\":1}", target.readText(Charsets.UTF_8))
            assertFalse(File(dir, "sample.json.tmp").exists())

            ShiftDomainUtils.writeFileAtomically(target, "{\"v\":2}")
            assertEquals("{\"v\":2}", target.readText(Charsets.UTF_8))
            assertFalse(File(dir, "sample.json.tmp").exists())
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun collectFullDayLeaveDatesInRange_filtersLeavesAndApprovedOffButNotPartialOrNoDayOff() {
        val periodStart = LocalDate.of(2027, 2, 8)
        val periodEnd = LocalDate.of(2027, 2, 28)

        val cachedShifts = listOf(
            // Koko päivän vuosiloma 15.2.–17.2. (end exclusive 18.2.)
            WorkShift(
                title = "Vuosiloma",
                start = LocalDateTime.of(2027, 2, 15, 0, 0),
                end = LocalDateTime.of(2027, 2, 18, 0, 0),
                isAllDayLeave = true
            ),
            // Tavallinen työvuoro ei ole loma
            WorkShift(
                title = "Aamu",
                start = LocalDateTime.of(2027, 2, 20, 7, 0),
                end = LocalDateTime.of(2027, 2, 20, 15, 0),
                isAllDayLeave = false
            )
        )

        val monthCache = MonthDisplayData(
            year = 2027,
            month = 2,
            days = mapOf(
                // Koko päivän poissaolo -> mukaan
                LocalDate.of(2027, 2, 22) to CalendarDisplayDay(
                    date = LocalDate.of(2027, 2, 22),
                    shifts = emptyList(),
                    absences = listOf(CalendarDisplayAbsence("Hoitovapaa", "other")),
                    requests = emptyList(),
                    hasCommentCircle = false
                ),
                // Osapoissaolo / kellonajallinen poissaolo -> EI suodata koko päivää
                LocalDate.of(2027, 2, 23) to CalendarDisplayDay(
                    date = LocalDate.of(2027, 2, 23),
                    shifts = emptyList(),
                    absences = listOf(CalendarDisplayAbsence("07:00–11:00 Osapoissaolo", "other")),
                    requests = emptyList(),
                    hasCommentCircle = false
                )
            )
        )

        fun req(id: Int, type: String, day: LocalDate, status: Int) = PersonRequestItem(
            id = id,
            type = type,
            dateFrom = day,
            dateTo = day,
            timeFromText = "",
            timeToText = "",
            info = "",
            statusCode = status,
            statusDescription = "",
            belongsToSeries = false,
            approvedBy = "",
            approvedDateMs = null
        )

        val requests = listOf(
            req(1, "Vuosiloma", LocalDate.of(2027, 2, 25), 50),        // hyväksytty -> mukaan
            req(2, "Vapaapäivä", LocalDate.of(2027, 2, 26), 50),       // hyväksytty -> mukaan
            req(3, "Vuosiloma", LocalDate.of(2027, 2, 27), 10),        // vasta odottaa -> ei mukaan
            req(4, "Ei vapaapäivää", LocalDate.of(2027, 2, 28), 50),   // ei ole vapaa -> ei mukaan
            req(5, "Aamu tai vapaa", LocalDate.of(2027, 2, 19), 50)    // ehdollinen -> ei mukaan
        )

        val covered = NativeBulletinsSheet.collectFullDayLeaveDatesInRange(
            rangeStart = periodStart,
            rangeEnd = periodEnd,
            cachedShifts = cachedShifts,
            monthCaches = listOf(monthCache),
            cachedRequests = requests
        )

        assertEquals(
            setOf(
                LocalDate.of(2027, 2, 15),
                LocalDate.of(2027, 2, 16),
                LocalDate.of(2027, 2, 17),
                LocalDate.of(2027, 2, 22),
                LocalDate.of(2027, 2, 25),
                LocalDate.of(2027, 2, 26)
            ),
            covered
        )
    }

    @Test
    fun collectActiveRequestsByDateInRange_mapsNonRejectedAndPrioritizesApproved() {
        val periodStart = LocalDate.of(2027, 2, 8)
        val periodEnd = LocalDate.of(2027, 2, 28)

        fun makeReq(id: Int, type: String, from: LocalDate, to: LocalDate, status: Int) = PersonRequestItem(
            id = id,
            type = type,
            dateFrom = from,
            dateTo = to,
            timeFromText = "",
            timeToText = "",
            info = "",
            statusCode = status,
            statusDescription = "",
            belongsToSeries = false,
            approvedBy = "",
            approvedDateMs = null
        )

        val items = listOf(
            makeReq(1, "Vapaapäivä", LocalDate.of(2027, 2, 20), LocalDate.of(2027, 2, 20), 10),     // odottaa
            makeReq(2, "Aamuvuoro", LocalDate.of(2027, 2, 20), LocalDate.of(2027, 2, 20), 50),      // hyväksytty -> prioriteetti
            makeReq(3, "Vapaapäivä", LocalDate.of(2027, 2, 21), LocalDate.of(2027, 2, 21), 80),     // hylätty -> ei mukaan
            makeReq(4, "Viikonloppuvapaa", LocalDate.of(2027, 2, 27), LocalDate.of(2027, 2, 28), 10)
        )

        val mapped = NativeBulletinsSheet.collectActiveRequestsByDateInRange(periodStart, periodEnd, items)
        assertEquals(2, mapped[LocalDate.of(2027, 2, 20)]?.id)
        assertNull(mapped[LocalDate.of(2027, 2, 21)])
        assertEquals(4, mapped[LocalDate.of(2027, 2, 27)]?.id)
        assertEquals(4, mapped[LocalDate.of(2027, 2, 28)]?.id)
    }

    @Test
    fun appAnnouncements_shareFriendTipTriggersOnlyForActiveNonDemoUsers() {
        assertFalse(AppAnnouncementsHelper.shouldShowShareFriendTip(isDemo = true, realDays = 30L, activeDays = 15, alreadyShared = false))
        assertFalse(AppAnnouncementsHelper.shouldShowShareFriendTip(isDemo = false, realDays = 30L, activeDays = 15, alreadyShared = true))
        assertFalse(AppAnnouncementsHelper.shouldShowShareFriendTip(isDemo = false, realDays = 20L, activeDays = 10, alreadyShared = false))
        assertFalse(AppAnnouncementsHelper.shouldShowShareFriendTip(isDemo = false, realDays = 30L, activeDays = 4, alreadyShared = false))
        assertTrue(AppAnnouncementsHelper.shouldShowShareFriendTip(isDemo = false, realDays = 21L, activeDays = 5, alreadyShared = false))
        assertTrue(AppAnnouncementsHelper.shouldShowShareFriendTip(isDemo = false, realDays = 60L, activeDays = 12, alreadyShared = false))
    }

    @Test
    fun appAnnouncements_conditionalTipsRespectUserStateAndDataDepth() {
        // Past fetch tip stays hidden if already fetched or dismissed as new employee
        assertFalse(AppAnnouncementsHelper.shouldShowPastFetchTip(false, false, 5L, 2, pastAlreadyFetched = true, careerPromptDismissed = false))
        assertFalse(AppAnnouncementsHelper.shouldShowPastFetchTip(false, false, 5L, 2, pastAlreadyFetched = false, careerPromptDismissed = true))
        assertFalse(AppAnnouncementsHelper.shouldShowPastFetchTip(false, false, 2L, 2, pastAlreadyFetched = false, careerPromptDismissed = false))
        assertTrue(AppAnnouncementsHelper.shouldShowPastFetchTip(false, false, 3L, 2, pastAlreadyFetched = false, careerPromptDismissed = false))

        // Widgets tip triggers on day 4+ whenever user has no home-screen widget yet
        assertFalse(AppAnnouncementsHelper.shouldShowWidgetsTip(false, 3L, hasAnyWidget = false))
        assertFalse(AppAnnouncementsHelper.shouldShowWidgetsTip(false, 10L, hasAnyWidget = true))
        assertFalse(AppAnnouncementsHelper.shouldShowWidgetsTip(true, 10L, hasAnyWidget = false))
        assertTrue(AppAnnouncementsHelper.shouldShowWidgetsTip(false, 4L, hasAnyWidget = false))

        // Tax card reminder covers both December (next year) and January (current year)
        assertEquals(2027, AppAnnouncementsHelper.resolveTaxCardReminderTargetYearPure(LocalDate.of(2026, 12, 15), false, true, setOf(2026)))
        assertEquals(2027, AppAnnouncementsHelper.resolveTaxCardReminderTargetYearPure(LocalDate.of(2027, 1, 5), false, true, setOf(2026)))
        assertNull(AppAnnouncementsHelper.resolveTaxCardReminderTargetYearPure(LocalDate.of(2027, 1, 5), false, true, setOf(2026, 2027)))
        assertNull(AppAnnouncementsHelper.resolveTaxCardReminderTargetYearPure(LocalDate.of(2027, 2, 1), false, true, setOf(2026)))

        // Empty JSON shells do not count as custom local data
        assertFalse(AppAnnouncementsHelper.hasNonEmptyJsonContent(null))
        assertFalse(AppAnnouncementsHelper.hasNonEmptyJsonContent("  "))
        assertFalse(AppAnnouncementsHelper.hasNonEmptyJsonContent("{}"))
        assertFalse(AppAnnouncementsHelper.hasNonEmptyJsonContent("[]"))
        assertTrue(AppAnnouncementsHelper.hasNonEmptyJsonContent("{\"Osasto A\": 12.5}"))

        // Backup tip triggers on day 30+ or day 7+ with >= 6 months / custom data, never after export
        assertFalse(AppAnnouncementsHelper.shouldShowBackupTip(false, 3L, alreadyExported = false, pastCachedMonths = 12, hasCustomData = true))
        assertFalse(AppAnnouncementsHelper.shouldShowBackupTip(false, 45L, alreadyExported = true, pastCachedMonths = 24, hasCustomData = true))
        assertTrue(AppAnnouncementsHelper.shouldShowBackupTip(false, 7L, alreadyExported = false, pastCachedMonths = 6, hasCustomData = false))
        assertTrue(AppAnnouncementsHelper.shouldShowBackupTip(false, 7L, alreadyExported = false, pastCachedMonths = 1, hasCustomData = true))
        assertTrue(AppAnnouncementsHelper.shouldShowBackupTip(false, 30L, alreadyExported = false, pastCachedMonths = 1, hasCustomData = false))

        // Career summary is only mentioned in tools tip when >= 12 months of history exist (or demo)
        assertFalse(AppAnnouncementsHelper.shouldMentionCareerSummaryInToolsTip(isDemo = false, totalCachedMonths = 0))
        assertFalse(AppAnnouncementsHelper.shouldMentionCareerSummaryInToolsTip(isDemo = false, totalCachedMonths = 11))
        assertTrue(AppAnnouncementsHelper.shouldMentionCareerSummaryInToolsTip(isDemo = false, totalCachedMonths = 12))
        assertTrue(AppAnnouncementsHelper.shouldMentionCareerSummaryInToolsTip(isDemo = true, totalCachedMonths = 0))
    }
}
