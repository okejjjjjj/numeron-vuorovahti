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
}
