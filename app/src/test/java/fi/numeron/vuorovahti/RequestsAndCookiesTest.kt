package fi.numeron.vuorovahti

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class RequestsAndCookiesTest {

    private fun req(
        id: Int,
        from: LocalDate?,
        to: LocalDate? = from,
        type: String = "Vapaapäivä"
    ): PersonRequestItem = PersonRequestItem(
        id = id,
        type = type,
        dateFrom = from,
        dateTo = to,
        timeFromText = "",
        timeToText = "",
        info = "",
        statusCode = 10,
        statusDescription = "Odottaa",
        belongsToSeries = false,
        approvedBy = "",
        approvedDateMs = null
    )

    @Test
    fun partitionRequestsByDate_splitsUpcomingPastDedupsAndSorts() {
        val today = LocalDate.of(2026, 12, 25)
        val past1 = req(1, LocalDate.of(2026, 12, 10))
        val past2 = req(2, LocalDate.of(2026, 12, 20))
        val spanningToday = req(3, LocalDate.of(2026, 12, 24), LocalDate.of(2026, 12, 26))
        val todaySingle = req(4, today)
        val futureLater = req(5, LocalDate.of(2027, 1, 5))
        val dupFuture = req(5, LocalDate.of(2027, 1, 5))

        val pool = listOf(futureLater, past1, dupFuture, todaySingle, past2, spanningToday)

        val upcoming = ShiftRequestsHelper.partitionRequestsByDate(pool, "active", today)
        assertEquals(listOf(3, 4, 5), upcoming.map { it.id })

        val past = ShiftRequestsHelper.partitionRequestsByDate(pool, "old", today)
        assertEquals(listOf(2, 1), past.map { it.id })

        val removed = ShiftRequestsHelper.partitionRequestsByDate(pool, "removed", today)
        assertTrue(removed.isEmpty())
    }

    @Test
    fun applySetCookieHeadersToMap_addsUpdatesAndExpiresCookies() {
        val store = LinkedHashMap<String, String>()

        val added = SessionCookieStore.applySetCookieHeadersToMap(
            store,
            listOf(
                "ASP.NET_SessionId=abc123; Path=/; HttpOnly; Secure",
                "culture=fi-FI; Expires=Wed, 01 Jan 2099 00:00:00 GMT; Path=/"
            )
        )
        assertTrue(added)
        assertEquals("abc123", store["ASP.NET_SessionId"])
        assertEquals("fi-FI", store["culture"])

        // Identtinen arvo ei muuta tilaa
        val unchanged = SessionCookieStore.applySetCookieHeadersToMap(
            store,
            listOf("culture=fi-FI; Path=/")
        )
        assertFalse(unchanged)

        // Max-Age=0 ja mennyt Expires poistavat evästeet
        val expired = SessionCookieStore.applySetCookieHeadersToMap(
            store,
            listOf(
                "ASP.NET_SessionId=abc123; Max-Age=0; Path=/",
                "culture=fi-FI; Expires=Thu, 01-Jan-1970 00:00:00 UTC; Path=/"
            )
        )
        assertTrue(expired)
        assertNull(store["ASP.NET_SessionId"])
        assertNull(store["culture"])
    }
}
