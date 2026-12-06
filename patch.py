#!/usr/bin/env python3
# Numeron Vuorovahti - Viikkolistan vuorotietojen siistiminen (patch.py)
#
# 1. NumeronParser.kt (parseDayListRangeHtml):
#    - Lopettaa ylätason kustannuspaikan (.schedule-item-description-subheading, esim. "2531 Asumispalvelut 2")
#      liittämisen vuoron role-kenttään
#    - Käyttää subHeading-tekstiä (ilman alun numeroita) vain varapolkuna location-kentälle, jos
#      otsikosta ei muuten löytynyt yksikköä
# 2. NativeShiftsWeekListSheet.kt:
#    - Näyttää viikkolistan vuoropalkissa tiiviisti kellonajan ja yksikön (esim. "7:00–14:45 • Outokumpu Onni"),
#      karsien toistuvat vuorotyypit (Aamu/Ilta/Yö, jotka näkyvät jo ajasta ja väristä), ammattinimikkeen
#      (Hoitaja) ja kustannuspaikkatunnisteen
#    - Säilyttää erikoistunnisteet (esim. "K-vuoro" tai koulutusotsikko) sekä muun yksikön ↗-korostuksen
#
# Huom: app/build.gradle.kts-versiota ei koroteta, koska .github/workflows/build.yml hoitaa versionkorotuksen.

import sys
from pathlib import Path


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


# 1. NumeronParser.kt
def patch_numeron_parser(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    old_block = """                val parsedText = parseShiftText(rawHeading)
                val combinedRole = listOf(parsedText.role, subHeading)
                    .filter { it.isNotBlank() }
                    .distinctBy { it.lowercase() }
                    .joinToString(" • ")

                val (sText, eText, sMin, eMin) = if (parsedTimes != null) {
                    val (st, et) = parsedTimes
                    listOf(
                        String.format(Locale.US, "%d:%02d", st.hour, st.minute),
                        String.format(Locale.US, "%d:%02d", et.hour, et.minute),
                        st.hour * 60 + st.minute,
                        et.hour * 60 + et.minute
                    )
                } else {
                    listOf(timesText, "", 0, 0)
                }
                shifts.add(
                    CalendarDisplayShift(
                        startText = sText as String,
                        endText = eText as String,
                        startMinutes = sMin as Int,
                        endMinutes = eMin as Int,
                        location = parsedText.location,
                        shiftName = parsedText.shiftName,
                        role = combinedRole,
                        rawTitle = rawHeading
                    )
                )"""

    new_block = """                val parsedText = parseShiftText(rawHeading)
                val resolvedLocation = parsedText.location.ifBlank {
                    subHeading.replace(LEADING_DIGITS_REGEX, "").trim()
                }

                val (sText, eText, sMin, eMin) = if (parsedTimes != null) {
                    val (st, et) = parsedTimes
                    listOf(
                        String.format(Locale.US, "%d:%02d", st.hour, st.minute),
                        String.format(Locale.US, "%d:%02d", et.hour, et.minute),
                        st.hour * 60 + st.minute,
                        et.hour * 60 + et.minute
                    )
                } else {
                    listOf(timesText, "", 0, 0)
                }
                shifts.add(
                    CalendarDisplayShift(
                        startText = sText as String,
                        endText = eText as String,
                        startMinutes = sMin as Int,
                        endMinutes = eMin as Int,
                        location = resolvedLocation,
                        shiftName = parsedText.shiftName,
                        role = parsedText.role,
                        rawTitle = rawHeading
                    )
                )"""

    if old_block in text:
        text = text.replace(old_block, new_block, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] NumeronParser.kt: subHeading-kustannuspaikka poistettu vuoron role-kentästä")
        return True
    print("  [OK - jo sovellettu] NumeronParser.kt")
    return False


# 2. NativeShiftsWeekListSheet.kt
def patch_week_list_sheet(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    old_detail = """                val detailLine = listOf(
                    (if (isOtherLocList) "↗ " else "") + "${sh.startText}–${sh.endText}",
                    locWithTag,
                    listOf(sh.shiftName, sh.role).filter { it.isNotBlank() }.joinToString(" • ")
                ).filter { it.isNotBlank() }.joinToString(" • ")"""

    new_detail = """                val genericShiftNames = setOf(
                    "aamu", "aamuvuoro", "ilta", "iltavuoro", "yö", "yövuoro",
                    "päivä", "päivävuoro", "väli", "välivuoro",
                    "morning", "evening", "night", "day", "work shift", "työvuoro"
                )
                val cleanShiftName = sh.shiftName.trim()
                val cleanRole = sh.role.trim()
                val specialTag = when {
                    cleanRole.equals("k-vuoro", ignoreCase = true) -> cleanRole
                    cleanShiftName.isNotEmpty() && cleanShiftName.lowercase() !in genericShiftNames -> cleanShiftName
                    locWithTag.isBlank() -> cleanShiftName.ifBlank { cleanRole }
                    else -> ""
                }
                val detailLine = listOf(
                    (if (isOtherLocList) "↗ " else "") + "${sh.startText}–${sh.endText}",
                    locWithTag,
                    specialTag
                ).filter { it.isNotBlank() }.joinToString(" • ")"""

    if old_detail in text:
        text = text.replace(old_detail, new_detail, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] NativeShiftsWeekListSheet.kt: tiivistetty viikkolistan vuororivi")
        return True
    print("  [OK - jo sovellettu] NativeShiftsWeekListSheet.kt")
    return False


def main() -> int:
    root = find_repo_root()
    if root is None:
        print("[VIRHE] Projektin juurihakemistoa ei löytynyt.")
        return 1

    pkg = root / "app/src/main/java/fi/numeron/vuorovahti"
    changed = 0

    for fname, fn in [
        ("NumeronParser.kt", patch_numeron_parser),
        ("NativeShiftsWeekListSheet.kt", patch_week_list_sheet),
    ]:
        p = pkg / fname
        if not p.exists():
            print(f"  [VIRHE] Tiedostoa ei löytynyt: {fname}")
            return 1
        print(f"Käsitellään: {p.relative_to(root)}")
        if fn(p):
            changed += 1

    print(f"\nValmis! Muokattuja tiedostoja: {changed}.")
    print("Huom: app/build.gradle.kts-versiota ei korotettu, koska build.yml hoitaa versionkorotuksen.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
