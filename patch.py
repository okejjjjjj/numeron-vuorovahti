#!/usr/bin/env python3
# Numeron Vuorovahti - Suomen paikkakunnat & kotiosaston paikkakunnan suodatus vuoronäkymistä (patch.py)
#
# 1. FinnishMunicipalities.kt:
#    - Lisää kattavan listan Suomen kunnista/paikkakunnista (308 kuntaa) sekä apufunktiot
#      paikkakunnan tunnistamiseen ja poistamiseen yksikkönimestä.
# 2. ShiftDomainUtils.kt:
#    - Lisää formatDisplayLocation(context, locationRaw, homeUnitRaw) -funktion:
#      * Jos kotiosastoa ei ole määritetty -> palauttaa sijainnin sellaisenaan.
#      * Jos sijainnin paikkakunta on sama kuin kotiosaston paikkakunta -> poistaa
#        paikkakunnan näytettävästä tekstistä (esim. "Outokumpu Onni" -> "Onni").
#      * Jos paikkakunta eroaa kotiosastosta (tai poistaminen jättäisi tekstin tyhjäksi)
#        -> palauttaa sijainnin sellaisenaan.
# 3. Vuoronäkymät (NativeStampView.kt, NativeStampShiftLogic.kt, NativeShiftsWeekListSheet.kt,
#    NativeShiftsSearchSheet.kt, ScheduleShareHelper.kt, ShiftWidgetProvider.kt):
#    - Käyttää formatDisplayLocation()-funktiota kaikissa vuoronäkymissä.
#
# Huom: app/build.gradle.kts-versiota ei koroteta, koska .github/workflows/build.yml hoitaa versionkorotuksen.

import sys
from pathlib import Path

FINNISH_MUNICIPALITIES_KT = r"""package fi.numeron.vuorovahti

object FinnishMunicipalities {
    // Suomen kunnat (308 kuntaa) aakkosjärjestyksessä
    val ALL: Set<String> = setOf(
        "Akaa", "Alajärvi", "Alavieska", "Alavus", "Asikkala", "Askola", "Aura",
        "Brändö",
        "Eckerö", "Enonkoski", "Enontekiö", "Espoo", "Eura", "Eurajoki", "Evijärvi",
        "Finström", "Forssa", "Föglö",
        "Geta",
        "Haapajärvi", "Haapavesi", "Hailuoto", "Halsua", "Hamina", "Hammarland", "Hankasalmi",
        "Hanko", "Harjavalta", "Hartola", "Hattula", "Hausjärvi", "Heinola", "Heinävesi",
        "Helsinki", "Hirvensalmi", "Hollola", "Huittinen", "Humppila", "Hyrynsalmi", "Hyvinkää",
        "Hämeenkyrö", "Hämeenlinna",
        "Ii", "Iisalmi", "Iitti", "Ikaalinen", "Ilmajoki", "Ilomantsi", "Imatra", "Inari",
        "Inkoo", "Isojoki", "Isokyrö",
        "Janakkala", "Joensuu", "Jokioinen", "Jomala", "Joroinen", "Joutsa", "Juuka",
        "Juupajoki", "Juva", "Jyväskylä", "Jämijärvi", "Jämsä", "Järvenpää",
        "Kaarina", "Kaavi", "Kajaani", "Kalajoki", "Kangasala", "Kangasniemi", "Kankaanpää",
        "Kannonkoski", "Kannus", "Karijoki", "Karkkila", "Karstula", "Karvia", "Kaskinen",
        "Kauhajoki", "Kauhava", "Kauniainen", "Kaustinen", "Keitele", "Kemi", "Kemijärvi",
        "Keminmaa", "Kemiönsaari", "Kempele", "Kerava", "Keuruu", "Kihniö", "Kinnula",
        "Kirkkonummi", "Kitee", "Kittilä", "Kiuruvesi", "Kivijärvi", "Kokemäki", "Kokkola",
        "Kolari", "Konnevesi", "Kontiolahti", "Korsnäs", "Koski Tl", "Kotka", "Kouvola",
        "Kristiinankaupunki", "Kruunupyy", "Kuhmo", "Kuhmoinen", "Kumlinge", "Kuopio",
        "Kuortane", "Kurikka", "Kustavi", "Kuusamo", "Kyyjärvi", "Kärkölä", "Kärsämäki",
        "Kökar",
        "Lahti", "Laihia", "Laitila", "Lapinjärvi", "Lapinlahti", "Lappajärvi", "Lappeenranta",
        "Lapua", "Laukaa", "Lemi", "Lemland", "Lempäälä", "Leppävirta", "Lestijärvi",
        "Lieksa", "Lieto", "Liminka", "Liperi", "Lohja", "Loimaa", "Loppi", "Loviisa",
        "Luhanka", "Lumijoki", "Lumparland", "Luoto", "Luumäki",
        "Maalahti", "Maarianhamina", "Marttila", "Masku", "Merijärvi", "Merikarvia",
        "Miehikkälä", "Mikkeli", "Muhos", "Multia", "Muonio", "Mustasaari", "Muurame",
        "Mynämäki", "Myrskylä", "Mäntsälä", "Mänttä-Vilppula", "Mäntyharju",
        "Naantali", "Nakkila", "Nivala", "Nokia", "Nousiainen", "Nurmes", "Nurmijärvi",
        "Närpiö",
        "Orimattila", "Oripää", "Orivesi", "Oulainen", "Oulu", "Outokumpu",
        "Padasjoki", "Paimio", "Paltamo", "Parainen", "Parikkala", "Parkano", "Pedersören kunta",
        "Pelkosenniemi", "Pello", "Perho", "Petäjävesi", "Pieksämäki", "Pielavesi",
        "Pietarsaari", "Pihtipudas", "Pirkkala", "Polvijärvi", "Pomarkku", "Pori", "Pornainen",
        "Porvoo", "Posio", "Pudasjärvi", "Pukkila", "Punkalaidun", "Puolanka", "Puumala",
        "Pyhtää", "Pyhäjoki", "Pyhäjärvi", "Pyhäntä", "Pyhäranta", "Pälkäne", "Pöytyä",
        "Raahe", "Raasepori", "Raisio", "Rantasalmi", "Ranua", "Rauma", "Rautalampi",
        "Rautavaara", "Rautjärvi", "Reisjärvi", "Riihimäki", "Ristijärvi", "Rovaniemi",
        "Ruokolahti", "Ruovesi", "Rusko", "Rääkkylä",
        "Saarijärvi", "Salla", "Salo", "Saltvik", "Sastamala", "Sauvo", "Savitaipale",
        "Savonlinna", "Savukoski", "Seinäjoki", "Sievi", "Siikainen", "Siikajoki",
        "Siikalatva", "Siilinjärvi", "Simo", "Sipoo", "Siuntio", "Sodankylä", "Soini",
        "Somero", "Sonkajärvi", "Sotkamo", "Sottunga", "Sulkava", "Sund", "Suomussalmi",
        "Suonenjoki", "Sysmä", "Säkylä",
        "Taipalsaari", "Taivalkoski", "Taivassalo", "Tammela", "Tampere", "Tervo", "Tervola",
        "Teuva", "Tohmajärvi", "Toholampi", "Toivakka", "Tornio", "Turku", "Tuusniemi",
        "Tuusula", "Tyrnävä",
        "Ulvila", "Urjala", "Utajärvi", "Utsjoki", "Uurainen", "Uusikaarlepyy", "Uusikaupunki",
        "Vaala", "Vaasa", "Valkeakoski", "Vantaa", "Varkaus", "Vehmaa", "Vesanto", "Vesilahti",
        "Veteli", "Vieremä", "Vihti", "Viitasaari", "Vimpeli", "Virolahti", "Virrat", "Vårdö",
        "Vöyri",
        "Ylitornio", "Ylivieska", "Ylöjärvi", "Ypäjä",
        "Ähtäri", "Äänekoski"
    )

    private val LOWER_SET: Set<String> = ALL.map { it.lowercase() }.toSet()
    private val MULTI_WORD_LOWER: List<String> = LOWER_SET
        .filter { it.contains(" ") }
        .sortedByDescending { it.length }
    private val WORD_SPLIT_REGEX = Regex("[^\\p{L}\\p{N}-]+")
    private val LEADING_SEP_REGEX = Regex("^[\\s,;:|/–—-]+")
    private val TRAILING_SEP_REGEX = Regex("[\\s,;:|/–—-]+$")
    private val MULTI_SPACE_REGEX = Regex("\\s{2,}")

    fun extractMunicipalities(text: String): Set<String> {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return emptySet()
        val lower = trimmed.lowercase()
        val found = LinkedHashSet<String>()

        for (mw in MULTI_WORD_LOWER) {
            if (Regex("(?<![\\p{L}\\p{N}])${Regex.escape(mw)}(?![\\p{L}\\p{N}])").containsMatchIn(lower)) {
                found.add(mw)
            }
        }
        for (token in lower.split(WORD_SPLIT_REGEX)) {
            if (token.length >= 2 && token in LOWER_SET) {
                found.add(token)
            }
        }
        return found
    }

    fun stripMunicipalities(locationRaw: String, municipalitiesToStrip: Set<String>): String {
        val trimmed = locationRaw.trim()
        if (trimmed.isEmpty() || municipalitiesToStrip.isEmpty()) return trimmed

        var result = trimmed
        for (m in municipalitiesToStrip.sortedByDescending { it.length }) {
            val re = Regex(
                "(?i)(?<![\\p{L}\\p{N}])${Regex.escape(m)}(?![\\p{L}\\p{N}])"
            )
            result = re.replace(result, " ")
        }
        result = result
            .replace(MULTI_SPACE_REGEX, " ")
            .replace(LEADING_SEP_REGEX, "")
            .replace(TRAILING_SEP_REGEX, "")
            .trim()

        return result.ifEmpty { trimmed }
    }
}
"""


def find_repo_root() -> Path | None:
    for c in [Path("."), Path("numeron-vuorovahti-2-with-light-theme")]:
        if (c / "app/src/main/java/fi/numeron/vuorovahti").is_dir():
            return c
    for p in Path(".").rglob("MainActivity.kt"):
        if ".git" not in p.parts and "build" not in p.parts:
            for parent in p.parents:
                if (parent / "app/src/main/AndroidManifest.xml").exists():
                    return parent
    return None


def read_text_keep_nl(path: Path) -> tuple[str, str]:
    raw = path.read_bytes().decode("utf-8")
    nl = "\r\n" if "\r\n" in raw else "\n"
    return raw.replace("\r\n", "\n"), nl


def write_text_keep_nl(path: Path, content: str, nl: str) -> None:
    out = content.replace("\r\n", "\n")
    if nl == "\r\n":
        out = out.replace("\n", "\r\n")
    path.write_bytes(out.encode("utf-8"))


def patch_municipalities_file(path: Path) -> bool:
    if path.exists() and path.read_text(encoding="utf-8").strip() == FINNISH_MUNICIPALITIES_KT.strip():
        print("  [OK - jo sovellettu] FinnishMunicipalities.kt")
        return False
    path.write_text(FINNISH_MUNICIPALITIES_KT, encoding="utf-8", newline="\n")
    print("  [PÄIVITETTY] FinnishMunicipalities.kt")
    return True


def patch_shift_domain_utils(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    if "fun formatDisplayLocation(" not in text:
        anchor = "    fun isOtherLocation(homeUnitRaw: String, vararg candidatesRaw: String): Boolean {"
        helper = """    fun formatDisplayLocation(
        context: Context,
        locationRaw: String,
        homeUnitRaw: String = DemoModeHelper.resolveHomeUnitName(context)
    ): String {
        val trimmed = locationRaw.trim()
        if (trimmed.isEmpty()) return ""
        val homeTrimmed = homeUnitRaw.trim()
        if (homeTrimmed.isEmpty()) return trimmed

        val homeMunicipalities = FinnishMunicipalities.extractMunicipalities(homeTrimmed)
        if (homeMunicipalities.isEmpty()) return trimmed

        val locMunicipalities = FinnishMunicipalities.extractMunicipalities(trimmed)
        val matching = locMunicipalities.intersect(homeMunicipalities)
        if (matching.isEmpty()) return trimmed

        return FinnishMunicipalities.stripMunicipalities(trimmed, matching)
    }

    fun isOtherLocation(homeUnitRaw: String, vararg candidatesRaw: String): Boolean {"""
        if anchor in text:
            text = text.replace(anchor, helper, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] ShiftDomainUtils.kt")
        return True
    print("  [OK - jo sovellettu] ShiftDomainUtils.kt")
    return False


def patch_simple_replace(path: Path, old: str, new: str, label: str) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text
    if new not in text and old in text:
        text = text.replace(old, new, 1)
    if text != orig:
        write_text_keep_nl(path, text, nl)
        print(f"  [PÄIVITETTY] {label}")
        return True
    print(f"  [OK - jo sovellettu] {label}")
    return False


def main() -> int:
    root = find_repo_root()
    if root is None:
        print("[VIRHE] Projektin juurihakemistoa ei löytynyt.")
        return 1

    pkg = root / "app/src/main/java/fi/numeron/vuorovahti"
    changed = 0

    if patch_municipalities_file(pkg / "FinnishMunicipalities.kt"):
        changed += 1
    if patch_shift_domain_utils(pkg / "ShiftDomainUtils.kt"):
        changed += 1

    patches = [
        (
            "NativeStampView.kt",
            "            txtShiftWorkplace.text = state.shiftWorkplace",
            "            txtShiftWorkplace.text = ShiftDomainUtils.formatDisplayLocation(context, state.shiftWorkplace)",
        ),
        (
            "NativeStampShiftLogic.kt",
            '    val locPart = model.location.takeIf { it.isNotBlank() }?.let { " • $it" }.orEmpty()',
            '    val displayLoc = ShiftDomainUtils.formatDisplayLocation(context, model.location)\n    val locPart = displayLoc.takeIf { it.isNotBlank() }?.let { " • $it" }.orEmpty()',
        ),
        (
            "NativeShiftsWeekListSheet.kt",
            '                val locClean = sh.location.replace(NativeShiftsView.LEADING_NUMS_REGEX, "").trim()',
            '                val locRawClean = sh.location.replace(NativeShiftsView.LEADING_NUMS_REGEX, "").trim()\n                val locClean = ShiftDomainUtils.formatDisplayLocation(context, locRawClean, homeUnit)',
        ),
        (
            "NativeShiftsSearchSheet.kt",
            '                        val loc = s.location.takeIf { it.isNotBlank() }?.let { " • $it" }.orEmpty()',
            '                        val displayLoc = ShiftDomainUtils.formatDisplayLocation(context, s.location, homeUnit)\n                        val loc = displayLoc.takeIf { it.isNotBlank() }?.let { " • $it" }.orEmpty()',
        ),
        (
            "ScheduleShareHelper.kt",
            '                    val loc = s.location.takeIf { it.isNotBlank() }?.let { " ($it)" }.orEmpty()',
            '                    val displayLoc = ShiftDomainUtils.formatDisplayLocation(context, s.location, homeUnit)\n                    val loc = displayLoc.takeIf { it.isNotBlank() }?.let { " ($it)" }.orEmpty()',
        ),
        (
            "ShiftWidgetProvider.kt",
            "                    displayShift.location.trim(),",
            "                    ShiftDomainUtils.formatDisplayLocation(context, displayShift.location.trim()),",
        ),
    ]

    for fname, old, new in patches:
        p = pkg / fname
        if not p.exists():
            print(f"[VIRHE] Tiedostoa ei löytynyt: {fname}")
            return 1
        if patch_simple_replace(p, old, new, fname):
            changed += 1

    print(f"\nValmis! Muokattuja tiedostoja: {changed}.")
    print("Huom: app/build.gradle.kts-versiota ei korotettu, koska build.yml hoitaa versionkorotuksen.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
