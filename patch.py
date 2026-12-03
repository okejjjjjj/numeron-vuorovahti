#!/usr/bin/env python3
# Numeron Vuorovahti – Idempotentti patch.py:
# - Vientiin 'Vuosiloma, ennalta tiedetty' otsikolla 'Loma' ja säilyttää muiden poissaolojen otsikot
# - Asettaa eri tyyppisten lomien Google-kalenterimerkinnöille vihreän/basilikan väriavaimen (keys.greenKey)
# - Korottaa versionCode +1 ja versionName +1 tiedostossa app/build.gradle.kts vain, jos muutoksia syntyi

import re
import sys
from pathlib import Path

NP_TARGET = '                val spanDays = parseAbsenceSpanDays(item.attr("style"))\n\n                if (isTrainingAbsence(nameText)) {'
NP_REPLACEMENT = '                val normalizedTitle = if (\n                    nameText.trim().equals("vuosiloma, ennalta tiedetty", ignoreCase = true) ||\n                        nameText.trim().startsWith("vuosiloma, ennalta tiedetty", ignoreCase = true)\n                ) {\n                    "Loma"\n                } else {\n                    nameText\n                }\n                val spanDays = parseAbsenceSpanDays(item.attr("style"))\n\n                if (isTrainingAbsence(normalizedTitle)) {'
NP_TITLE_TARGET = '                    shifts.add(\n                        WorkShift(\n                            title = nameText,\n                            start = leaveStart,\n                            end = leaveEnd,'
NP_TITLE_REPLACEMENT = '                    shifts.add(\n                        WorkShift(\n                            title = normalizedTitle,\n                            start = leaveStart,\n                            end = leaveEnd,'
CSH_COLOR_TARGET = '    private fun pickColorKeyForShift(shift: WorkShift, keys: ShiftColorKeys): String? {\n        if (shift.isAllDayLeave) return null\n        val startMinutes = shift.start.hour * 60 + shift.start.minute\n        val endMinutes = shift.end.hour * 60 + shift.end.minute\n        val crossesMidnight = shift.end.toLocalDate().isAfter(shift.start.toLocalDate()) || endMinutes < startMinutes\n\n        return when {\n            crossesMidnight || startMinutes >= 20 * 60 || startMinutes < 4 * 60 -> keys.purpleKey\n            startMinutes >= 11 * 60 + 30 -> keys.orangeKey\n            else -> keys.greenKey\n        }\n    }'
CSH_COLOR_REPLACEMENT = '    private fun isVacationLeaveShift(shift: WorkShift): Boolean {\n        if (!shift.isAllDayLeave) return false\n        val lower = shift.title.trim().lowercase()\n        return lower == "loma" ||\n            lower.contains("vuosiloma") ||\n            lower.contains("talviloma") ||\n            lower.contains("kesäloma") ||\n            lower.contains("säästövapaa") ||\n            lower.contains("lomarahavapaa") ||\n            lower.contains("loma")\n    }\n\n    private fun normalizeLeaveTitle(rawTitle: String): String {\n        val trimmed = rawTitle.trim()\n        return if (\n            trimmed.equals("vuosiloma, ennalta tiedetty", ignoreCase = true) ||\n                trimmed.startsWith("vuosiloma, ennalta tiedetty", ignoreCase = true)\n        ) {\n            "Loma"\n        } else {\n            trimmed\n        }\n    }\n\n    private fun pickColorKeyForShift(shift: WorkShift, keys: ShiftColorKeys): String? {\n        if (shift.isAllDayLeave) {\n            return if (isVacationLeaveShift(shift)) keys.greenKey else null\n        }\n        val startMinutes = shift.start.hour * 60 + shift.start.minute\n        val endMinutes = shift.end.hour * 60 + shift.end.minute\n        val crossesMidnight = shift.end.toLocalDate().isAfter(shift.start.toLocalDate()) || endMinutes < startMinutes\n\n        return when {\n            crossesMidnight || startMinutes >= 20 * 60 || startMinutes < 4 * 60 -> keys.purpleKey\n            startMinutes >= 11 * 60 + 30 -> keys.orangeKey\n            else -> keys.greenKey\n        }\n    }'
CSH_PREP_TARGET = '                desiredTitle = formatShiftTitle(\n                    if (!shift.isAllDayLeave &&'
CSH_PREP_REPLACEMENT = '                val effectiveBaseTitle = if (shift.isAllDayLeave) normalizeLeaveTitle(shift.title) else shift.title\n                desiredTitle = formatShiftTitle(\n                    if (!shift.isAllDayLeave &&'
CSH_PREP_SHIFT_TITLE_TARGET = '                    } else {\n                        shift.title\n                    },\n                    userTag\n                ),\n                fullDescription = buildFullDescription(shift.description, userTag),\n                desiredColorKey = pickColorKeyForShift(shift, colorKeys)'
CSH_PREP_SHIFT_TITLE_REPLACEMENT = '                    } else {\n                        effectiveBaseTitle\n                    },\n                    userTag\n                ),\n                fullDescription = buildFullDescription(shift.description, userTag),\n                desiredColorKey = pickColorKeyForShift(shift.copy(title = effectiveBaseTitle), colorKeys)'


def find_file(filename: str) -> Path | None:
    candidates = [
        Path("app/src/main/java/fi/numeron/vuorovahti") / filename,
        Path("src/main/java/fi/numeron/vuorovahti") / filename,
        Path("app") / filename,
        Path(filename),
    ]
    for c in candidates:
        if c.exists():
            return c
    for p in Path(".").rglob(filename):
        if ".git" not in p.parts and "build" not in p.parts:
            return p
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


def patch_numeron_parser(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    if "val normalizedTitle = if (" not in text and NP_TARGET in text:
        text = text.replace(NP_TARGET, NP_REPLACEMENT, 1)
    if "title = normalizedTitle," in text and NP_TITLE_TARGET in text:
        text = text.replace(NP_TITLE_TARGET, NP_TITLE_REPLACEMENT, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] NumeronParser: 'Vuosiloma, ennalta tiedetty' -> 'Loma'")
        return True
    print("  [OK - jo sovellettu] NumeronParser")
    return False


def patch_calendar_sync_helper(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    if "private fun isVacationLeaveShift(" not in text and CSH_COLOR_TARGET in text:
        text = text.replace(CSH_COLOR_TARGET, CSH_COLOR_REPLACEMENT, 1)
    if "val effectiveBaseTitle = if (shift.isAllDayLeave)" not in text and CSH_PREP_TARGET in text:
        text = text.replace(CSH_PREP_TARGET, CSH_PREP_REPLACEMENT, 1)
    if "desiredColorKey = pickColorKeyForShift(shift.copy(title = effectiveBaseTitle), colorKeys)" not in text and CSH_PREP_SHIFT_TITLE_TARGET in text:
        text = text.replace(CSH_PREP_SHIFT_TITLE_TARGET, CSH_PREP_SHIFT_TITLE_REPLACEMENT, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] CalendarSyncHelper: lomaotsikko ja vihreä/basilika-väriavain")
        return True
    print("  [OK - jo sovellettu] CalendarSyncHelper")
    return False


def patch_build_gradle(path: Path, should_bump: bool) -> bool:
    if not should_bump:
        print("  [OK] Ei muutoksia, versiota ei koroteta")
        return False
    text, nl = read_text_keep_nl(path)
    orig = text
    m_code = re.search(r"versionCode\s*=\s*(\d+)", text)
    if m_code:
        old_v = int(m_code.group(1))
        next_v = old_v + 1
        text = text[:m_code.start()] + f"versionCode = {next_v}" + text[m_code.end():]
        print(f"  [PÄIVITETTY] versionCode {old_v} -> {next_v}")
    m_name = re.search(r'versionName\s*=\s*"(\d+)\.(\d+)\.(\d+)"', text)
    if m_name:
        maj, minor, patch_n = int(m_name.group(1)), int(m_name.group(2)), int(m_name.group(3))
        next_p = patch_n + 1
        text = text[:m_name.start()] + f'versionName = "{maj}.{minor}.{next_p}"' + text[m_name.end():]
        print(f'  [PÄIVITETTY] versionName "{maj}.{minor}.{patch_n}" -> "{maj}.{minor}.{next_p}"')
    if text != orig:
        write_text_keep_nl(path, text, nl)
        return True
    return False


def main() -> int:
    changed = 0

    np_p = find_file("NumeronParser.kt")
    if np_p is not None:
        print(f"Käsitellään: {np_p}")
        if patch_numeron_parser(np_p):
            changed += 1

    csh_p = find_file("CalendarSyncHelper.kt")
    if csh_p is not None:
        print(f"Käsitellään: {csh_p}")
        if patch_calendar_sync_helper(csh_p):
            changed += 1

    gr_p = find_file("build.gradle.kts")
    if gr_p is not None:
        print(f"Käsitellään: {gr_p}")
        if patch_build_gradle(gr_p, should_bump=(changed > 0)):
            changed += 1

    print(f"\nValmis! Muokattuja tiedostoja: {changed}.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
