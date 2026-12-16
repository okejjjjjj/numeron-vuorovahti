package fi.numeron.vuorovahti

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneId

class StampTimelinePairingTest {

    private val helsinki = ZoneId.of("Europe/Helsinki")

    private fun row(id: String, day: String, time: String, isIn: Boolean) = StampHistoryRow(
        rowId = id,
        dayText = day,
        timeText = time,
        directionText = if (isIn) "Sisään" else "Ulos",
        isIn = isIn,
        typeText = ""
    )

    @Test
    fun pairStampHistoryRows_pairsOngoingCompletedOvernightAndCutOffTail() {
        val now = LocalDateTime.of(2026, 12, 13, 7, 32)
        val rows = listOf(
            row("10", "13.12.2026", "07:00", isIn = true),
            row("9", "12.12.2026", "15:06", isIn = false),
            row("8", "12.12.2026", "07:08", isIn = true),
            row("7", "11.12.2026", "07:02", isIn = false),
            row("6", "10.12.2026", "21:00", isIn = true),
            row("5", "09.12.2026", "20:00", isIn = false)
        )

        val res = StampTimelinePairing.pairStampHistoryRows(
            rows = rows,
            nextDirection = "OUT",
            hasMoreStamps = true,
            now = now,
            zone = helsinki
        )

        assertTrue(res.hasCutOffTail)
        assertEquals(3, res.pairs.size)

        assertEquals(StampPairKind.ONGOING, res.pairs[0].kind)
        assertEquals("07:00", res.pairs[0].inRow?.timeText)
        assertNull(res.pairs[0].outRow)

        assertEquals(StampPairKind.COMPLETE, res.pairs[1].kind)
        assertEquals(478L, res.pairs[1].actualMinutes)

        assertEquals(StampPairKind.COMPLETE, res.pairs[2].kind)
        assertEquals(602L, res.pairs[2].actualMinutes)
    }

    @Test
    fun pairStampHistoryRows_detectsMissingOutAndMissingIn() {
        val now = LocalDateTime.of(2026, 12, 13, 16, 0)
        val rows = listOf(
            row("10", "13.12.2026", "15:00", isIn = false),
            row("9", "13.12.2026", "07:00", isIn = true),
            row("8", "12.12.2026", "07:05", isIn = true),
            row("7", "11.12.2026", "20:00", isIn = false),
            row("6", "10.12.2026", "15:00", isIn = false),
            row("5", "10.12.2026", "07:00", isIn = true)
        )

        val res = StampTimelinePairing.pairStampHistoryRows(
            rows = rows,
            nextDirection = "IN",
            hasMoreStamps = false,
            now = now,
            zone = helsinki
        )

        assertFalse(res.hasCutOffTail)
        assertEquals(4, res.pairs.size)
        assertEquals(StampPairKind.COMPLETE, res.pairs[0].kind)
        assertEquals(StampPairKind.MISSING_OUT, res.pairs[1].kind)
        assertNotNull(res.pairs[1].inRow)
        assertNull(res.pairs[1].outRow)
        assertEquals(StampPairKind.MISSING_IN, res.pairs[2].kind)
        assertNull(res.pairs[2].inRow)
        assertNotNull(res.pairs[2].outRow)
        assertEquals(StampPairKind.COMPLETE, res.pairs[3].kind)
    }

    @Test
    fun computeVisiblePairCount_showsTwoCompletePairsPlusOngoing() {
        val ongoing = StampPairRow(StampPairKind.ONGOING, row("5", "13.12.2026", "07:00", true), null, null, null, null)
        val c1 = StampPairRow(StampPairKind.COMPLETE, row("4", "12.12.2026", "07:00", true), row("3", "12.12.2026", "15:00", false), null, null, 480L)
        val c2 = StampPairRow(StampPairKind.COMPLETE, row("2", "11.12.2026", "07:00", true), row("1", "11.12.2026", "15:00", false), null, null, 480L)
        val c3 = StampPairRow(StampPairKind.COMPLETE, row("0", "10.12.2026", "07:00", true), row("-1", "10.12.2026", "15:00", false), null, null, 480L)

        assertEquals(3, StampTimelinePairing.computeVisiblePairCount(listOf(ongoing, c1, c2, c3), initialCompletePairs = 2, extraPairsLoaded = 0))
        assertEquals(2, StampTimelinePairing.computeVisiblePairCount(listOf(c1, c2, c3), initialCompletePairs = 2, extraPairsLoaded = 0))
        assertEquals(6, StampTimelinePairing.computeVisiblePairCount(listOf(c1, c2, c3), initialCompletePairs = 2, extraPairsLoaded = 4))
    }
}
