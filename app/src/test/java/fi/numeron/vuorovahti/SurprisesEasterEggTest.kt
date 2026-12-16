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
}
