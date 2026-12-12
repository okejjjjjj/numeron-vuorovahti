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
}
