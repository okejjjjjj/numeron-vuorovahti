package fi.numeron.vuorovahti

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId

class SyncAndSchedulerTest {

    @Test
    fun urlNormalizer_handlesDemoSlugsAndCustomDomains() {
        assertTrue(UrlNormalizer.isDemoInput("demo"))
        assertTrue(UrlNormalizer.isDemoInput("DEMO.numeronwfm.com/"))
        assertTrue(UrlNormalizer.isDemoInput("https://demo.numeronwfm.com"))
        assertFalse(UrlNormalizer.isDemoInput("siunsote"))

        assertEquals("demo", UrlNormalizer.normalizeOrgUrl("  Demo "))
        assertEquals(
            "https://hyvinvointialuedemo.numeronwfm.com",
            UrlNormalizer.normalizeOrgUrl("Hyvinvointialue Demo")
        )
        assertEquals(
            "https://siunsote.numeronwfm.com",
            UrlNormalizer.normalizeOrgUrl("siunsote.numeronwfm.com/Login")
        )
        assertEquals(
            "https://oma.yritys.fi/wfm",
            UrlNormalizer.normalizeOrgUrl("http://oma.yritys.fi/wfm/?x=1")
        )
        assertEquals(
            "https://wfm.yritys.fi",
            UrlNormalizer.normalizeOrgUrl("wfm.yritys.fi/")
        )
        assertEquals("", UrlNormalizer.normalizeOrgUrl("   "))
    }

    @Test
    fun calendarSyncHelper_formatsTitlesAndMatchesUserOwnership() {
        assertEquals("Aamuvuoro", CalendarSyncHelper.formatShiftTitle("Aamuvuoro", ""))
        assertEquals("Aamuvuoro (Jukka)", CalendarSyncHelper.formatShiftTitle("Aamuvuoro", "Jukka"))

        val tag = CalendarSyncHelper.EVENT_DESCRIPTION_TAG
        assertTrue(CalendarSyncHelper.belongsToCurrentUser(tag, "Aamuvuoro", ""))
        assertFalse(CalendarSyncHelper.belongsToCurrentUser("$tag [Matti]", "Aamuvuoro (Matti)", ""))
        assertTrue(CalendarSyncHelper.belongsToCurrentUser("$tag [Jukka]", "Aamuvuoro (Jukka)", "Jukka"))
        assertTrue(CalendarSyncHelper.belongsToCurrentUser(tag, "Aamuvuoro (jukka)", "Jukka"))
        assertFalse(CalendarSyncHelper.belongsToCurrentUser("$tag [Matti]", "Aamuvuoro (Matti)", "Jukka"))
        assertFalse(CalendarSyncHelper.belongsToCurrentUser("Muu tapahtuma", "Aamuvuoro (Jukka)", "Jukka"))
    }

    @Test
    fun partitionNewPeriodAutoAcceptedChanges_splitsNewFuturePeriodFromReviewable() {
        val zone = ZoneId.of("Europe/Helsinki")
        val anchorMonday = LocalDate.of(2026, 1, 5)
        val today = LocalDate.of(2026, 1, 10) // Jakso 1: 5.1.–25.1.2026
        // Jakso 2: 26.1.–15.2.2026 (uusi tuleva jakso)

        fun change(id: String, type: ChangeType, date: LocalDate, isAllDay: Boolean = false): CalendarChangeItem {
            val startMs = LocalDateTime.of(date, LocalTime.of(7, 0)).atZone(zone).toInstant().toEpochMilli()
            val endMs = LocalDateTime.of(date, LocalTime.of(15, 0)).atZone(zone).toInstant().toEpochMilli()
            return CalendarChangeItem(
                id = id,
                type = type,
                calendarId = 1L,
                eventId = 100L,
                title = "Aamu",
                startMs = startMs,
                endMs = endMs,
                isAllDay = isAllDay
            )
        }

        val existingDates = setOf(LocalDate.of(2026, 1, 12)) // vain jakso 1 olemassa
        val items = listOf(
            change("new_future_work", ChangeType.ADDED, LocalDate.of(2026, 1, 27), isAllDay = false),
            change("new_future_leave", ChangeType.ADDED, LocalDate.of(2026, 1, 28), isAllDay = true),
            change("new_future_mod", ChangeType.MODIFIED, LocalDate.of(2026, 1, 29), isAllDay = false),
            change("cur_period_add", ChangeType.ADDED, LocalDate.of(2026, 1, 15), isAllDay = false)
        )

        val part = CalendarSyncHelper.partitionNewPeriodAutoAcceptedChanges(
            changes = items,
            existingWorkDates = existingDates,
            anchorMonday = anchorMonday,
            today = today,
            zone = zone
        )

        assertEquals(listOf("new_future_work"), part.autoAcceptedNewSchedule.map { it.id })
        assertEquals(
            listOf("new_future_leave", "new_future_mod", "cur_period_add"),
            part.reviewableChanges.map { it.id }
        )
    }

    @Test
    fun computeNextOfficeHourSyncMs_schedulesWithinWeekdayOfficeWindows() {
        val zone = ZoneId.of("Europe/Helsinki")

        // Keskiviikko klo 08:00 -> saman päivän klo 10:15–11:00 ikkuna
        val wedMorningMs = LocalDateTime.of(2026, 12, 23, 8, 0).atZone(zone).toInstant().toEpochMilli()
        val next1 = Instant.ofEpochMilli(ShiftReminderReceiver.computeNextOfficeHourSyncMs(wedMorningMs, zone))
            .atZone(zone)
            .toLocalDateTime()
        assertEquals(LocalDate.of(2026, 12, 23), next1.toLocalDate())
        assertFalse(next1.toLocalTime().isBefore(LocalTime.of(10, 15)))
        assertFalse(next1.toLocalTime().isAfter(LocalTime.of(11, 0)))

        // Keskiviikko klo 12:00 -> saman päivän klo 14:30–15:00 ikkuna
        val wedNoonMs = LocalDateTime.of(2026, 12, 23, 12, 0).atZone(zone).toInstant().toEpochMilli()
        val next2 = Instant.ofEpochMilli(ShiftReminderReceiver.computeNextOfficeHourSyncMs(wedNoonMs, zone))
            .atZone(zone)
            .toLocalDateTime()
        assertEquals(LocalDate.of(2026, 12, 23), next2.toLocalDate())
        assertFalse(next2.toLocalTime().isBefore(LocalTime.of(14, 30)))
        assertFalse(next2.toLocalTime().isAfter(LocalTime.of(15, 0)))

        // Perjantai klo 18:00 -> hyppää viikonlopun yli maanantaille klo 10:15–11:00
        val friEveMs = LocalDateTime.of(2026, 12, 25, 18, 0).atZone(zone).toInstant().toEpochMilli()
        val next3 = Instant.ofEpochMilli(ShiftReminderReceiver.computeNextOfficeHourSyncMs(friEveMs, zone))
            .atZone(zone)
            .toLocalDateTime()
        assertEquals(DayOfWeek.MONDAY, next3.dayOfWeek)
        assertEquals(LocalDate.of(2026, 12, 28), next3.toLocalDate())
        assertFalse(next3.toLocalTime().isBefore(LocalTime.of(10, 15)))
        assertFalse(next3.toLocalTime().isAfter(LocalTime.of(11, 0)))
    }

    @Test
    fun stampConfirmHelper_rejectsStaleYesterdayCacheAndAllowsOvernightOut() {
        val zone = ZoneId.of("Europe/Helsinki")
        val yesterdayMs = LocalDateTime.of(2026, 12, 26, 14, 0).atZone(zone).toInstant().toEpochMilli()
        val todayMorning = LocalDateTime.of(2026, 12, 27, 10, 0)

        assertFalse(
            StampConfirmHelper.isStampingCacheShiftTimesFresh(
                cacheSavedAtMs = yesterdayMs,
                wantIn = true,
                referenceInDt = null,
                now = todayMorning,
                zone = zone
            )
        )

        val todayMs = LocalDateTime.of(2026, 12, 27, 7, 10).atZone(zone).toInstant().toEpochMilli()
        assertTrue(
            StampConfirmHelper.isStampingCacheShiftTimesFresh(
                cacheSavedAtMs = todayMs,
                wantIn = true,
                referenceInDt = null,
                now = todayMorning,
                zone = zone
            )
        )

        val nightStart = LocalDateTime.of(2026, 12, 26, 21, 0)
        val nightSavedMs = LocalDateTime.of(2026, 12, 26, 21, 5).atZone(zone).toInstant().toEpochMilli()
        val nightEndCheck = LocalDateTime.of(2026, 12, 27, 7, 0)
        assertTrue(
            StampConfirmHelper.isStampingCacheShiftTimesFresh(
                cacheSavedAtMs = nightSavedMs,
                wantIn = false,
                referenceInDt = nightStart,
                now = nightEndCheck,
                zone = zone
            )
        )

        val shiftEnd = LocalDateTime.of(2026, 12, 27, 15, 0)
        val earlyOut = StampConfirmHelper.detectEarlyClockOut(
            shiftEnd = shiftEnd,
            now = LocalDateTime.of(2026, 12, 27, 13, 30),
            zone = zone
        )
        assertNotNull(earlyOut)
        assertEquals(90L, earlyOut?.first)

        assertNull(
            StampConfirmHelper.detectEarlyClockOut(
                shiftEnd = shiftEnd,
                now = LocalDateTime.of(2026, 12, 27, 14, 50),
                zone = zone
            )
        )
    }

    @Test
    fun computeNextMidnightRefreshMs_targetsFiveSecondsAfterNextLocalMidnight() {
        val zone = ZoneId.of("Europe/Helsinki")
        val eveningMs = LocalDateTime.of(2026, 12, 28, 22, 30).atZone(zone).toInstant().toEpochMilli()
        val nextDt = Instant.ofEpochMilli(ShiftReminderScheduler.computeNextMidnightRefreshMs(eveningMs, zone))
            .atZone(zone)
            .toLocalDateTime()
        assertEquals(LocalDate.of(2026, 12, 29), nextDt.toLocalDate())
        assertEquals(LocalTime.of(0, 0, 5), nextDt.toLocalTime())

        // Kesäaikaan siirtymisen ilta -> seuraavan päivän 00:00:05 paikallista aikaa
        val dstEveMs = LocalDateTime.of(2026, 3, 28, 23, 55).atZone(zone).toInstant().toEpochMilli()
        val dstNextDt = Instant.ofEpochMilli(ShiftReminderScheduler.computeNextMidnightRefreshMs(dstEveMs, zone))
            .atZone(zone)
            .toLocalDateTime()
        assertEquals(LocalDate.of(2026, 3, 29), dstNextDt.toLocalDate())
        assertEquals(LocalTime.of(0, 0, 5), dstNextDt.toLocalTime())
    }

    @Test
    fun defaultPastHistoryFromDate_coversCurrentAndTwoPreviousYears() {
        assertEquals(
            LocalDate.of(2024, 1, 1),
            ShiftSyncCoordinator.defaultPastHistoryFromDate(LocalDate.of(2026, 12, 29))
        )
        assertEquals(
            LocalDate.of(2025, 1, 1),
            ShiftSyncCoordinator.defaultPastHistoryFromDate(LocalDate.of(2027, 1, 15))
        )
    }

    @Test
    fun demoFutureShiftsPure_isPrefixInvariantAcrossAdvancingHorizons() {
        val start = LocalDate.of(2027, 1, 29)
        val shortHorizon = DemoModeHelper.generateDemoFutureShiftsPure(
            seed = 0x12345678L,
            futureStart = start,
            futureEnd = start.plusDays(30),
            shiftTitle = "Vuoro",
            unitName = "Keskusyksikkö Helmi",
            otherUnitName = "Hoivakoti Mäntylä",
            morningDesc = "Aamuvuoro",
            eveningDesc = "Iltavuoro",
            nightDesc = "Yövuoro"
        )
        val longHorizon = DemoModeHelper.generateDemoFutureShiftsPure(
            seed = 0x12345678L,
            futureStart = start,
            futureEnd = start.plusDays(90),
            shiftTitle = "Vuoro",
            unitName = "Keskusyksikkö Helmi",
            otherUnitName = "Hoivakoti Mäntylä",
            morningDesc = "Aamuvuoro",
            eveningDesc = "Iltavuoro",
            nightDesc = "Yövuoro"
        )
        assertTrue(shortHorizon.isNotEmpty())
        assertTrue(longHorizon.size > shortHorizon.size)
        assertEquals(shortHorizon, longHorizon.take(shortHorizon.size))
    }

    @Test
    fun demoStampEntriesPure_doesNotStretchIncompleteDayShiftAcrossMidnight() {
        val d1 = LocalDate.of(2027, 1, 5)
        val d2 = LocalDate.of(2027, 1, 6)
        val dayShift = WorkShift(
            title = "Vuoro",
            start = LocalDateTime.of(d1, LocalTime.of(13, 0)),
            end = LocalDateTime.of(d1, LocalTime.of(21, 0)),
            isAllDayLeave = false,
            location = "Keskusyksikkö Helmi",
            description = "Iltavuoro"
        )
        val nightShift = WorkShift(
            title = "Vuoro",
            start = LocalDateTime.of(d1, LocalTime.of(21, 0)),
            end = LocalDateTime.of(d2, LocalTime.of(7, 0)),
            isAllDayLeave = false,
            location = "Keskusyksikkö Helmi",
            description = "Yövuoro"
        )

        // Keskeneräinen päivävuoro (vain IN klo 13:02 + aiempi aamun OUT klo 07:05 + seuraavan päivän OUT klo 10:00)
        // ei saa venyä yövuoroksi tai seuraavaan päivään.
        val incompleteEntries = listOf(
            Triple(d1, LocalTime.of(7, 5), false),
            Triple(d1, LocalTime.of(13, 2), true),
            Triple(d2, LocalTime.of(10, 0), false)
        )
        val resIncomplete = DemoModeHelper.applyDemoStampEntriesPure(listOf(dayShift), incompleteEntries)
        assertEquals(dayShift.start, resIncomplete.first().start)
        assertEquals(dayShift.end, resIncomplete.first().end)

        // Yövuoro parittaa edelleen seuraavan aamun ulosleimauksen oikein.
        val nightEntries = listOf(
            Triple(d1, LocalTime.of(20, 58), true),
            Triple(d2, LocalTime.of(7, 12), false)
        )
        val resNight = DemoModeHelper.applyDemoStampEntriesPure(listOf(nightShift), nightEntries)
        assertEquals(LocalDateTime.of(d1, LocalTime.of(20, 58)), resNight.first().start)
        assertEquals(LocalDateTime.of(d2, LocalTime.of(7, 12)), resNight.first().end)
    }
}
