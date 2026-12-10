#!/usr/bin/env python3
# Numeron Vuorovahti - Erottaa omat muistiinpanot ja Numeronin kommentit Kalenterihaun tuloksissa (patch.py)
#
# 1. values/strings.xml & values-fi/strings.xml:
#    - Lisää selkeät etuliitteet hakutuloksiin:
#      * `search_prefix_own_note`: "✎ Oma: %1$s" / "✎ Note: %1$s"
#      * `search_prefix_numeron_comment`: "Numeron: %1$s" / "Numeron: %1$s"
# 2. NativeShiftsSearchSheet.kt:
#    - Erottaa vapaatekstihaussa ja "Kommentit"-suodattimessa selkeästi:
#      * omat muistiinpanot (`✎ Oma: …`, merkkipallukka `#F59E0B`)
#      * Numeronin vuorokommentit (`Numeron: …`, merkkipallukka `#38BDF8`, jos päivällä ei ole omaa muistiinpanoa)
#    - Toimii idempotentisti riippumatta siitä, onko edellinen `day.comments`-patchi jo ajettu.
#
# Huom: app/build.gradle.kts-versiota ei koroteta, koska .github/workflows/build.yml hoitaa versionkorotuksen.

import re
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


EN_STRINGS = [
    ("search_prefix_own_note", "✎ Note: %1$s"),
    ("search_prefix_numeron_comment", "Numeron: %1$s"),
]

FI_STRINGS = [
    ("search_prefix_own_note", "✎ Oma: %1$s"),
    ("search_prefix_numeron_comment", "Numeron: %1$s"),
]


def patch_strings_xml(path: Path, entries: list[tuple[str, str]]) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text
    to_append = []
    for k, v in entries:
        line = f'    <string name="{k}">{v}</string>'
        pat = re.compile(rf'^[ \t]*<string name="{re.escape(k)}"[^>]*>.*?</string>[ \t]*$', re.MULTILINE | re.DOTALL)
        if pat.search(text):
            text = pat.sub(lambda _m, rep=line: rep, text, count=1)
        else:
            to_append.append(line + "\n")
    if to_append:
        if "</resources>" not in text:
            print(f"  [VIRHE] </resources> ei löytynyt: {path}")
            return False
        text = text.replace("</resources>", "".join(to_append) + "</resources>", 1)
    if text != orig:
        write_text_keep_nl(path, text, nl)
        print(f"  [PÄIVITETTY] {path.relative_to(path.parents[3])}")
        return True
    print(f"  [OK - jo sovellettu] {path.relative_to(path.parents[3])}")
    return False


def patch_search_sheet(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    if "R.string.search_prefix_own_note" in text and "R.string.search_prefix_numeron_comment" in text:
        print("  [OK - jo sovellettu] NativeShiftsSearchSheet.kt")
        return False

    # 1. Text search: Numeron comments block (supports both pre- and post-day.comments states)
    old_text_comment_v1 = """                    if (day.hasCommentCircle && (qLower.contains("komm") || qLower.contains("comm"))) {
                        if (matchedParts.isEmpty()) badgeHex = "#F59E0B"
                        matchedParts.add(DemoModeHelper.str(context, R.string.search_numeron_comment_tag))
                    }"""

    old_text_comment_v2 = """                    var matchedDayComment = false
                    for (c in day.comments) {
                        val cTrim = c.trim()
                        if (cTrim.isEmpty()) continue
                        if (dateHit || cTrim.lowercase().contains(qLower) || qLower.contains("komm") || qLower.contains("comm")) {
                            if (matchedParts.isEmpty()) badgeHex = "#F59E0B"
                            matchedParts.add(cTrim.take(70))
                            matchedDayComment = true
                        }
                    }
                    if (!matchedDayComment && day.hasCommentCircle && (qLower.contains("komm") || qLower.contains("comm"))) {
                        if (matchedParts.isEmpty()) badgeHex = "#F59E0B"
                        matchedParts.add(DemoModeHelper.str(context, R.string.search_numeron_comment_tag))
                    }"""

    new_text_comment = """                    var matchedDayComment = false
                    for (c in day.comments) {
                        val cTrim = c.trim()
                        if (cTrim.isEmpty()) continue
                        if (dateHit || cTrim.lowercase().contains(qLower) || qLower.contains("komm") || qLower.contains("comm") || qLower.contains("numeron")) {
                            if (matchedParts.isEmpty()) badgeHex = "#38BDF8"
                            matchedParts.add(DemoModeHelper.str(context, R.string.search_prefix_numeron_comment, cTrim.take(64)))
                            matchedDayComment = true
                        }
                    }
                    if (!matchedDayComment && day.hasCommentCircle && (qLower.contains("komm") || qLower.contains("comm") || qLower.contains("numeron"))) {
                        if (matchedParts.isEmpty()) badgeHex = "#38BDF8"
                        matchedParts.add(
                            DemoModeHelper.str(
                                context,
                                R.string.search_prefix_numeron_comment,
                                DemoModeHelper.str(context, R.string.search_numeron_comment_tag)
                            )
                        )
                    }"""

    if old_text_comment_v2 in text:
        text = text.replace(old_text_comment_v2, new_text_comment, 1)
    elif old_text_comment_v1 in text:
        text = text.replace(old_text_comment_v1, new_text_comment, 1)
    else:
        print("  [VIRHE] Numeron-kommenttien hakulohkoa ei löytynyt: NativeShiftsSearchSheet.kt")
        return False

    # 2. Text search: Own note prefix
    old_own_note = """                if (note.isNotEmpty() && (dateHit || note.lowercase().contains(qLower) || qLower.contains("muist") || qLower.contains("note") || qLower.contains("komm"))) {
                    if (matchedParts.isEmpty()) badgeHex = "#F59E0B"
                    matchedParts.add("✎ ${note.take(64)}")
                }"""

    new_own_note = """                if (note.isNotEmpty() && (dateHit || note.lowercase().contains(qLower) || qLower.contains("muist") || qLower.contains("note") || qLower.contains("komm") || qLower.contains("oma"))) {
                    if (matchedParts.isEmpty()) badgeHex = "#F59E0B"
                    matchedParts.add(DemoModeHelper.str(context, R.string.search_prefix_own_note, note.take(64)))
                }"""

    if old_own_note in text:
        text = text.replace(old_own_note, new_own_note, 1)
    else:
        print("  [VIRHE] Oman muistiinpanon hakulohkoa ei löytynyt: NativeShiftsSearchSheet.kt")
        return False

    # 3. NOTES filter: Distinguish own notes vs Numeron comments
    old_notes_v1 = """        } else if (selectedFilter == "NOTES") {
            val noteDates = LinkedHashSet<LocalDate>().apply {
                addAll(loadedNotesMap.keys)
                loadedDaysMap.forEach { (d, day) ->
                    if (day.hasCommentCircle) add(d)
                }
            }.sortedDescending()
            for (d in noteDates) {
                if (rows.size >= 24) break
                val dow = weekdaysShort[d.dayOfWeek.value - 1]
                val note = loadedNotesMap[d].orEmpty()
                val day = loadedDaysMap[d]
                val shiftPart = day?.shifts?.firstOrNull()?.let { "${it.startText}–${it.endText}" }.orEmpty()
                val textPart = when {
                    note.isNotEmpty() -> "✎ ${note.take(70)}"
                    day?.hasCommentCircle == true -> DemoModeHelper.str(context, R.string.search_numeron_comment_tag)
                    else -> ""
                }
                val sub = listOf(shiftPart, textPart).filter { it.isNotBlank() }.joinToString(" • ")
                rows.add(SearchRow(d, "$dow ${d.format(FMT_DATE_SINGLE)}", sub, "#F59E0B"))
            }"""

    old_notes_v2 = """        } else if (selectedFilter == "NOTES") {
            val noteDates = LinkedHashSet<LocalDate>().apply {
                addAll(loadedNotesMap.keys)
                loadedDaysMap.forEach { (d, day) ->
                    if (day.hasCommentCircle || day.comments.isNotEmpty()) add(d)
                }
            }.sortedDescending()
            for (d in noteDates) {
                if (rows.size >= 24) break
                val dow = weekdaysShort[d.dayOfWeek.value - 1]
                val note = loadedNotesMap[d].orEmpty()
                val day = loadedDaysMap[d]
                val shiftPart = day?.shifts?.firstOrNull()?.let { "${it.startText}–${it.endText}" }.orEmpty()
                val numeronComments = day?.comments.orEmpty().map { it.trim() }.filter { it.isNotEmpty() }
                val textParts = mutableListOf<String>()
                if (note.isNotEmpty()) textParts.add("✎ ${note.take(70)}")
                if (numeronComments.isNotEmpty()) {
                    textParts.add(numeronComments.joinToString(" • ").take(70))
                } else if (note.isEmpty() && day?.hasCommentCircle == true) {
                    textParts.add(DemoModeHelper.str(context, R.string.search_numeron_comment_tag))
                }
                val sub = (listOf(shiftPart) + textParts).filter { it.isNotBlank() }.joinToString(" • ")
                rows.add(SearchRow(d, "$dow ${d.format(FMT_DATE_SINGLE)}", sub, "#F59E0B"))
            }"""

    new_notes = """        } else if (selectedFilter == "NOTES") {
            val noteDates = LinkedHashSet<LocalDate>().apply {
                addAll(loadedNotesMap.keys)
                loadedDaysMap.forEach { (d, day) ->
                    if (day.hasCommentCircle || day.comments.isNotEmpty()) add(d)
                }
            }.sortedDescending()
            for (d in noteDates) {
                if (rows.size >= 24) break
                val dow = weekdaysShort[d.dayOfWeek.value - 1]
                val note = loadedNotesMap[d].orEmpty()
                val day = loadedDaysMap[d]
                val shiftPart = day?.shifts?.firstOrNull()?.let { "${it.startText}–${it.endText}" }.orEmpty()
                val numeronComments = day?.comments.orEmpty().map { it.trim() }.filter { it.isNotEmpty() }
                val textParts = mutableListOf<String>()
                if (note.isNotEmpty()) {
                    textParts.add(DemoModeHelper.str(context, R.string.search_prefix_own_note, note.take(64)))
                }
                if (numeronComments.isNotEmpty()) {
                    textParts.add(
                        DemoModeHelper.str(
                            context,
                            R.string.search_prefix_numeron_comment,
                            numeronComments.joinToString(" • ").take(64)
                        )
                    )
                } else if (day?.hasCommentCircle == true) {
                    textParts.add(
                        DemoModeHelper.str(
                            context,
                            R.string.search_prefix_numeron_comment,
                            DemoModeHelper.str(context, R.string.search_numeron_comment_tag)
                        )
                    )
                }
                val badge = if (note.isNotEmpty()) "#F59E0B" else "#38BDF8"
                val sub = (listOf(shiftPart) + textParts).filter { it.isNotBlank() }.joinToString(" • ")
                rows.add(SearchRow(d, "$dow ${d.format(FMT_DATE_SINGLE)}", sub, badge))
            }"""

    if old_notes_v2 in text:
        text = text.replace(old_notes_v2, new_notes, 1)
    elif old_notes_v1 in text:
        text = text.replace(old_notes_v1, new_notes, 1)
    else:
        print("  [VIRHE] NOTES-suodatinlohkoa ei löytynyt: NativeShiftsSearchSheet.kt")
        return False

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] NativeShiftsSearchSheet.kt")
        return True
    return False


def main() -> int:
    root = find_repo_root()
    if root is None:
        print("[VIRHE] Projektin juurihakemistoa ei löytynyt.")
        return 1

    changed = 0
    for rel, entries in [
        ("app/src/main/res/values/strings.xml", EN_STRINGS),
        ("app/src/main/res/values-fi/strings.xml", FI_STRINGS),
    ]:
        p = root / rel
        if not p.exists():
            print(f"[VIRHE] Tiedostoa ei löytynyt: {rel}")
            return 1
        if patch_strings_xml(p, entries):
            changed += 1

    target = root / "app/src/main/java/fi/numeron/vuorovahti/NativeShiftsSearchSheet.kt"
    if not target.exists():
        print("[VIRHE] Tiedostoa ei löytynyt: NativeShiftsSearchSheet.kt")
        return 1
    if patch_search_sheet(target):
        changed += 1

    print(f"\nValmis! Muokattuja tiedostoja: {changed}.")
    print("Huom: app/build.gradle.kts-versiota ei korotettu, koska build.yml hoitaa versionkorotuksen.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
