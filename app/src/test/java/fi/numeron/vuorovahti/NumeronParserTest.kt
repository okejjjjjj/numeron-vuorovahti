package fi.numeron.vuorovahti

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class NumeronParserTest {

    @Test
    fun parseDayListRangeHtml_parsesShiftsCommentsAndColleagueRequests() {
        val sampleHtml = """
            <div class="schedule-day-container" date="12-19-2026">
              <div class="schedule-item-container schedule-item-work">
                <span class="schedule-item-times">7:00 - 15:00</span>
                <div class="schedule-item-description-heading">102 Osasto B / Aamu / Hoitaja</div>
                <div class="schedule-item-comment">Muista iltapäiväpalaveri</div>
              </div>
              <div class="schedule-requests-summary">
                <span class="requests-summary-title-text">Toiveet osastolla 102 Osasto B</span>
                <div class="request-summary-reqtype-container">
                  <span class="request-summary-reqtype">Vapaapäivä</span>
                  <span class="request-summary-reqcount">3</span>
                  <a onclick="openReq('requestTypeId=12')"></a>
                </div>
                <div class="request-summary-reqtype-container">
                  <span class="request-summary-reqtype">Aamuvuoro</span>
                  <span class="request-summary-reqcount">2</span>
                </div>
              </div>
            </div>
        """.trimIndent()

        val parsed = NumeronParser.parseDayListRangeHtml(sampleHtml)
        assertEquals(1, parsed.size)
        val entry = parsed.first()
        assertEquals(LocalDate.of(2026, 12, 19), entry.date)
        assertEquals(1, entry.shifts.size)
        assertEquals("7:00", entry.shifts.first().startText)
        assertEquals("15:00", entry.shifts.first().endText)
        assertEquals(listOf("Muista iltapäiväpalaveri"), entry.comments)
        assertEquals(2, entry.otherRequests.size)
        assertEquals(5, entry.otherRequests.sumOf { it.count })
        assertEquals(12, entry.otherRequests.first().requestTypeId)
        assertTrue(entry.otherDepartmentTitle.contains("Osasto B"))
    }

    @Test
    fun parseMonthForDisplay_parsesShiftsAbsencesRequestsAndComments() {
        val monthHtml = """
            <div id="monthText">Joulukuu 2026</div>
            <table class="month-table">
              <tr>
                <td class="month-day day-different-month"><span class="dayNum">30</span></td>
                <td class="month-day">
                  <span class="dayNum">12</span>
                  <span class="circle"></span>
                  <div class="month-item work">
                    <span class="itemTimes">7:00 - 15:00</span>
                    <span class="itemName">102 Osasto B / Aamu / Hoitaja</span>
                  </div>
                  <div class="month-item request">
                    <span class="itemName">Ei iltavuoroa</span>
                  </div>
                </td>
                <td class="month-day">
                  <span class="dayNum">13</span>
                  <div class="month-item absence" style="width: 200%">
                    <span class="itemName">Vuosiloma, ennalta tiedetty</span>
                  </div>
                </td>
              </tr>
            </table>
        """.trimIndent()

        val display = NumeronParser.parseMonthForDisplay(monthHtml)
        assertTrue(display != null)
        assertEquals(2026, display!!.year)
        assertEquals(12, display.month)

        val dec12 = display.days[LocalDate.of(2026, 12, 12)]!!
        assertTrue(dec12.hasCommentCircle)
        assertEquals(1, dec12.shifts.size)
        assertEquals("7:00", dec12.shifts.first().startText)
        assertEquals("15:00", dec12.shifts.first().endText)
        assertEquals(1, dec12.requests.size)
        assertEquals("Ei iltavuoroa", dec12.requests.first().title)

        val dec13 = display.days[LocalDate.of(2026, 12, 13)]!!
        val dec14 = display.days[LocalDate.of(2026, 12, 14)]!!
        assertEquals("Vuosiloma", dec13.absences.first().title)
        assertEquals("vacation", dec13.absences.first().kind)
        assertEquals(2, dec13.absences.first().spanDays)
        assertEquals("Vuosiloma", dec14.absences.first().title)
    }

    @Test
    fun parseDayListRangeHtml_stripsZeroTimePrefixAndKeepsPartialTimes() {
        val sampleHtml = """
            <div class="schedule-day-container" date="10-06-2025">
              <div class="schedule-item-container schedule-item-absence">
                <span class="schedule-item-times">12:15 - 14:02</span>
                <div class="schedule-item-description-heading">Osapoissaolo, yllättävä</div>
              </div>
            </div>
            <div class="schedule-day-container" date="10-26-2024">
              <div class="schedule-item-container schedule-item-absence">
                <span class="schedule-item-times">0:00 - 0:00</span>
                <div class="schedule-item-description-heading">Muu poissaolo, yllättävä</div>
              </div>
            </div>
        """.trimIndent()

        val parsed = NumeronParser.parseDayListRangeHtml(sampleHtml)
        assertEquals(2, parsed.size)
        assertEquals(LocalDate.of(2024, 10, 26), parsed[0].date)
        assertEquals("Muu poissaolo, yllättävä", parsed[0].absences.first().title)
        assertEquals(LocalDate.of(2025, 10, 6), parsed[1].date)
        assertEquals("12:15–14:02 Osapoissaolo, yllättävä", parsed[1].absences.first().title)
    }
}
