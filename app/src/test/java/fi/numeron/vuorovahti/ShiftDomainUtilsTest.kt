package fi.numeron.vuorovahti

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

class ShiftDomainUtilsTest {

    private val helsinkiZone = ZoneId.of("Europe/Helsinki")

    @Test
    fun shiftDurationMinutes_handlesSameDayAndOvernight() {
        assertEquals(480, ShiftDomainUtils.shiftDurationMinutes(7 * 60, 15 * 60))
        assertEquals(600, ShiftDomainUtils.shiftDurationMinutes(21 * 60, 7 * 60))
    }

    @Test
    fun shiftDurationMinutes_handlesHelsinkiDstTransitions() {
        val springEve = LocalDate.of(2026, 3, 28)
        assertEquals(540, ShiftDomainUtils.shiftDurationMinutes(springEve, 21 * 60, 7 * 60, helsinkiZone))

        val autumnEve = LocalDate.of(2026, 10, 24)
        assertEquals(660, ShiftDomainUtils.shiftDurationMinutes(autumnEve, 21 * 60, 7 * 60, helsinkiZone))
    }

    @Test
    fun classifyShift_distinguishesMorningEveningAndNight() {
        assertEquals(ShiftDomainUtils.ShiftCategory.MORNING, ShiftDomainUtils.classifyShift(7 * 60, 15 * 60))
        assertEquals(ShiftDomainUtils.ShiftCategory.EVENING, ShiftDomainUtils.classifyShift(13 * 60, 21 * 60))
        assertEquals(ShiftDomainUtils.ShiftCategory.NIGHT, ShiftDomainUtils.classifyShift(21 * 60, 7 * 60))
    }

    @Test
    fun bundleConsecutiveDisplayShifts_mergesTouchingParts() {
        val part1 = CalendarDisplayShift("7:00", "11:00", 7 * 60, 11 * 60, "Osasto A", "Aamu", "Hoitaja", "Osasto A")
        val part2 = CalendarDisplayShift("11:00", "15:00", 11 * 60, 15 * 60, "Osasto B", "Aamu", "Hoitaja", "Osasto B")
        val bundled = ShiftDomainUtils.bundleConsecutiveDisplayShifts(listOf(part2, part1))
        assertEquals(1, bundled.size)
        assertTrue(bundled.first().isBundled)
        assertEquals("7:00", bundled.first().primary.startText)
        assertEquals("15:00", bundled.first().primary.endText)
        assertEquals(2, bundled.first().parts.size)
    }

    @Test
    fun isOtherLocation_detectsDifferentUnitAndIgnoresSameUnit() {
        assertFalse(ShiftDomainUtils.isOtherLocation("Osasto B", "1234 Osasto B"))
        assertTrue(ShiftDomainUtils.isOtherLocation("Osasto B", "Osasto C"))
    }

    @Test
    fun formatHelpers_formatDecimalsAndClockMinutes() {
        assertEquals("1 234,5", ShiftDomainUtils.formatDecimal(1234.5, en = false, decimals = 1))
        assertEquals("1 234.5", ShiftDomainUtils.formatDecimal(1234.5, en = true, decimals = 1))
        assertEquals("7:05", ShiftDomainUtils.formatClockMinutes(7 * 60 + 5))
        assertEquals("0:00", ShiftDomainUtils.formatClockMinutes(24 * 60))
    }

    @Test
    fun resolvePeriodRange_spansExactly21Days() {
        val anchor = LocalDate.of(2026, 1, 5)
        val range = ShiftDomainUtils.resolvePeriodRange(LocalDate.of(2026, 1, 18), anchor)
        assertEquals(LocalDate.of(2026, 1, 5), range.start)
        assertEquals(LocalDate.of(2026, 1, 25), range.end)
    }

    @Test
    fun absenceHelpers_parseTimesStripZeroAndStyleSuddenOrPartial() {
        assertNull(ShiftDomainUtils.parseAbsenceTimeRange("0:00–0:00 Sairaus, yllättävä"))
        assertEquals("Sairaus, yllättävä", ShiftDomainUtils.stripZeroAbsenceTimePrefix("0:00–0:00 Sairaus, yllättävä"))
        assertEquals("Muu poissaolo, yllättävä", ShiftDomainUtils.stripZeroAbsenceTimePrefix("0:00-0:00 Muu poissaolo, yllättävä"))

        val pt = ShiftDomainUtils.parseAbsenceTimeRange("12:15–14:02 Osapoissaolo, yllättävä")!!
        assertEquals("12:15", pt.startText)
        assertEquals("14:02", pt.endText)
        assertEquals(12 * 60 + 15, pt.startMinutes)
        assertEquals("Osap.", ShiftDomainUtils.compactAbsenceCellLabel("12:15–14:02 Osapoissaolo, yllättävä", hasTimeRange = true))
        assertEquals("Sairaus", ShiftDomainUtils.compactAbsenceCellLabel("0:00–0:00 Sairaus, yllättävä"))
        assertEquals("Poissaolo", ShiftDomainUtils.compactAbsenceCellLabel("0:00–0:00 Muu poissaolo, yllättävä"))
        assertEquals("Loma", ShiftDomainUtils.compactAbsenceCellLabel("Loma, ennalta tiedetty"))
        assertEquals("Vuosiloma", ShiftDomainUtils.compactAbsenceCellLabel("Vuosiloma", isSpan = true))

        assertTrue(ShiftDomainUtils.isSickStyledAbsence("other", "Muu poissaolo, yllättävä"))
        assertTrue(ShiftDomainUtils.isSickStyledAbsence("other", "13:00–14:38 Osapoissaolo, yllättävä"))
        assertFalse(ShiftDomainUtils.isSickStyledAbsence("vacation", "Vuosiloma"))
        assertFalse(ShiftDomainUtils.isSickStyledAbsence("other", "Koulutus"))

        assertEquals("Part.", ShiftDomainUtils.compactAbsenceCellLabel("12:15–14:02 Osapoissaolo, yllättävä", hasTimeRange = true, en = true))
        assertEquals("Sick", ShiftDomainUtils.compactAbsenceCellLabel("0:00–0:00 Sairaus, yllättävä", en = true))
        assertEquals("Absence", ShiftDomainUtils.compactAbsenceCellLabel("0:00–0:00 Muu poissaolo, yllättävä", en = true))
        assertEquals("Leave", ShiftDomainUtils.compactAbsenceCellLabel("Loma, ennalta tiedetty", en = true))
        assertEquals("Annual leave", ShiftDomainUtils.compactAbsenceCellLabel("Vuosiloma", isSpan = true, en = true))
    }

    @Test
    fun isVacationLeave_acceptsVacationsAndExcludesSickOrCareLeave() {
        assertTrue(ShiftDomainUtils.isVacationLeave("Vuosiloma"))
        assertTrue(ShiftDomainUtils.isVacationLeave("Kesäloma"))
        assertTrue(ShiftDomainUtils.isVacationLeave("Säästövapaa"))
        assertTrue(ShiftDomainUtils.isVacationLeave("Lomarahavapaa"))
        assertTrue(ShiftDomainUtils.isVacationLeave("Annual leave"))
        assertTrue(ShiftDomainUtils.isVacationLeave("Vacation"))

        assertFalse(ShiftDomainUtils.isVacationLeave("Sairausloma"))
        assertFalse(ShiftDomainUtils.isVacationLeave("Sick leave"))
        assertFalse(ShiftDomainUtils.isVacationLeave("Hoitovapaa"))
        assertFalse(ShiftDomainUtils.isVacationLeave("Care leave"))
        assertFalse(ShiftDomainUtils.isVacationLeave("Osapoissaolo"))
        assertFalse(ShiftDomainUtils.isVacationLeave("Koulutus"))
        assertFalse(ShiftDomainUtils.isVacationLeave("Vuosiloma", isAllDayLeave = false))
    }

    @Test
    fun formatSignedHoursDecimal_formatsZeroPositiveAndNegative() {
        assertEquals("±0,0 h", ShiftDomainUtils.formatSignedHoursDecimal(0, en = false))
        assertEquals("±0.0 h", ShiftDomainUtils.formatSignedHoursDecimal(0, en = true))
        assertEquals("+1,5 h", ShiftDomainUtils.formatSignedHoursDecimal(90, en = false))
        assertEquals("−2.5 h", ShiftDomainUtils.formatSignedHoursDecimal(-150, en = true))
    }

    @Test
    fun classifyAbsenceKind_mapsSickVacationAndOtherConsistently() {
        assertEquals("sick", ShiftDomainUtils.classifyAbsenceKind("Sairausloma"))
        assertEquals("sick", ShiftDomainUtils.classifyAbsenceKind("Hoitovapaa"))
        assertEquals("sick", ShiftDomainUtils.classifyAbsenceKind("Sick leave"))
        assertEquals("sick", ShiftDomainUtils.classifyAbsenceKind("Care leave"))

        assertEquals("vacation", ShiftDomainUtils.classifyAbsenceKind("Vuosiloma"))
        assertEquals("vacation", ShiftDomainUtils.classifyAbsenceKind("Säästövapaa"))
        assertEquals("vacation", ShiftDomainUtils.classifyAbsenceKind("Annual leave"))

        assertEquals("other", ShiftDomainUtils.classifyAbsenceKind("Koulutus"))
        assertEquals("other", ShiftDomainUtils.classifyAbsenceKind("Muu poissaolo"))
    }

    @Test
    fun isGenericShiftPlaceholder_recognizesTyoaika() {
        assertTrue(ShiftDomainUtils.isGenericShiftPlaceholder("Työaika"))
        assertTrue(ShiftDomainUtils.isGenericShiftPlaceholder("työaikaa"))
        assertTrue(ShiftDomainUtils.isGenericShiftPlaceholder("2 työtä"))
        assertTrue(ShiftDomainUtils.isGenericShiftPlaceholder("Work time"))
        assertFalse(ShiftDomainUtils.isGenericShiftPlaceholder("Outokumpu Onni"))
        assertFalse(ShiftDomainUtils.isGenericShiftPlaceholder("Ympärivuorokautinen asumispalvelu, läntinen"))
    }
    @Test
    fun resolveMergedUnitName_andIsOtherLocation_respectUnitMergeMap() {
        val mergeMap = mapOf(
            "Onni" to "Outokumpu Onni",
            "Oku Onni" to "Outokumpu Onni",
            "Työaika" to "Outokumpu Onni",
            "Ympärivuorokautinen asumispalvelu, läntinen" to "Outokumpu Onni"
        )
        assertEquals(
            "Outokumpu Onni",
            ShiftDomainUtils.resolveMergedUnitName("2021 Ympärivuorokautinen asumispalvelu, läntinen", mergeMap)
        )
        assertEquals(
            "Outokumpu Onni",
            ShiftDomainUtils.resolveMergedUnitName("Työaika", mergeMap)
        )
        // Kotiin yhdistetyt vanhat nimet eivät ole "muu yksikkö"
        assertFalse(
            ShiftDomainUtils.isOtherLocation("Onni", mergeMap, "2021 Ympärivuorokautinen asumispalvelu, läntinen", "Työaika")
        )
        assertFalse(
            ShiftDomainUtils.isOtherLocation("Outokumpu Onni", mergeMap, "Työaika", "Työaika")
        )
        // Yhdistämätön "Työaika" on yleisnimike eikä aiheuta väärää muu yksikkö -merkintää
        assertFalse(
            ShiftDomainUtils.isOtherLocation("Onni", emptyMap(), "Työaika", "Työaika")
        )
        // Oikeasti toinen yksikkö tunnistetaan edelleen
        assertTrue(
            ShiftDomainUtils.isOtherLocation("Onni", mergeMap, "Outokumpu Heikinhelmi", "Outokumpu Heikinhelmi Iltavuoro")
        )
    }

    @Test
    fun parseNonNegativeDecimal_handlesZeroCommaAndBounds() {
        assertEquals(0.0, ShiftDomainUtils.parseNonNegativeDecimal("0", 100.0)!!, 0.001)
        assertEquals(8.25, ShiftDomainUtils.parseNonNegativeDecimal(" 8,25 ", 25.0)!!, 0.001)
        assertEquals(1250.5, ShiftDomainUtils.parseNonNegativeDecimal("1 250,5")!!, 0.001)
        assertNull(ShiftDomainUtils.parseNonNegativeDecimal("-1.0"))
        assertNull(ShiftDomainUtils.parseNonNegativeDecimal("30.0", maxValue = 25.0))
        assertNull(ShiftDomainUtils.parseNonNegativeDecimal(""))
        assertNull(ShiftDomainUtils.parseNonNegativeDecimal("abc"))
    }
}
