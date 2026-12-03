#!/usr/bin/env python3
# Numeron Vuorovahti - Idempotentti patch.py
# - Korjaa virheellisesti PreparedShift(...)-argumenttien sekaan sijoitetun effectiveBaseTitle-rivin
# - Vientiin 'Vuosiloma, ennalta tiedetty' otsikolla 'Loma' ja säilyttää muiden poissaolojen otsikot
# - Asettaa lomille vihreän/basilika-väriavaimen ja kartoittaa 10 vuoroväriä Google-kalenterin palettiin
# - Korottaa versionCode +1 ja versionName +1 tiedostossa app/build.gradle.kts vain, jos muutoksia syntyi

import re
import sys
from pathlib import Path

NP_TARGET = """                val spanDays = parseAbsenceSpanDays(item.attr("style"))

                if (isTrainingAbsence(nameText)) {"""

NP_REPLACEMENT = """                val normalizedTitle = if (
                    nameText.trim().equals("vuosiloma, ennalta tiedetty", ignoreCase = true) ||
                        nameText.trim().startsWith("vuosiloma, ennalta tiedetty", ignoreCase = true)
                ) {
                    "Loma"
                } else {
                    nameText
                }
                val spanDays = parseAbsenceSpanDays(item.attr("style"))

                if (isTrainingAbsence(normalizedTitle)) {"""

NP_TITLE_TARGET = """                    shifts.add(
                        WorkShift(
                            title = nameText,
                            start = leaveStart,
                            end = leaveEnd,"""

NP_TITLE_REPLACEMENT = """                    shifts.add(
                        WorkShift(
                            title = normalizedTitle,
                            start = leaveStart,
                            end = leaveEnd,"""

CSH_HELPER_INSERT_BEFORE = "    private fun resolveGoogleShiftColorKeys(context: Context, calendarId: Long): ShiftColorKeys {"
CSH_HELPER_BLOCK = """    private fun isVacationLeaveShift(shift: WorkShift): Boolean {
        if (!shift.isAllDayLeave) return false
        val lower = shift.title.trim().lowercase()
        return lower == "loma" ||
            lower.contains("vuosiloma") ||
            lower.contains("talviloma") ||
            lower.contains("kesäloma") ||
            lower.contains("säästövapaa") ||
            lower.contains("lomarahavapaa") ||
            lower.contains("loma")
    }

    private fun normalizeLeaveTitle(rawTitle: String): String {
        val trimmed = rawTitle.trim()
        return if (
            trimmed.equals("vuosiloma, ennalta tiedetty", ignoreCase = true) ||
                trimmed.startsWith("vuosiloma, ennalta tiedetty", ignoreCase = true)
        ) {
            "Loma"
        } else {
            trimmed
        }
    }

    private fun mapAppRgbToGoogleTargetRgb(appRgb: Int): Int = when (appRgb) {
        Color.rgb(22, 101, 74) -> Color.rgb(11, 128, 67)
        Color.rgb(62, 138, 110) -> Color.rgb(51, 182, 121)
        Color.rgb(32, 98, 148) -> Color.rgb(3, 155, 229)
        Color.rgb(58, 92, 138) -> Color.rgb(63, 81, 181)
        Color.rgb(106, 58, 128) -> Color.rgb(142, 36, 170)
        Color.rgb(138, 78, 124) -> Color.rgb(121, 134, 203)
        Color.rgb(166, 86, 46) -> Color.rgb(244, 81, 30)
        Color.rgb(168, 124, 38) -> Color.rgb(246, 191, 38)
        Color.rgb(156, 58, 58) -> Color.rgb(213, 0, 0)
        Color.rgb(82, 92, 108) -> Color.rgb(97, 97, 97)
        else -> appRgb
    }

    private fun resolveGoogleShiftColorKeys(context: Context, calendarId: Long): ShiftColorKeys {"""

CSH_PICK_OLD = """    private fun pickColorKeyForShift(shift: WorkShift, keys: ShiftColorKeys): String? {
        if (shift.isAllDayLeave) return null
        val startMinutes = shift.start.hour * 60 + shift.start.minute
        val endMinutes = shift.end.hour * 60 + shift.end.minute
        val crossesMidnight = shift.end.toLocalDate().isAfter(shift.start.toLocalDate()) || endMinutes < startMinutes

        return when {
            crossesMidnight || startMinutes >= 20 * 60 || startMinutes < 4 * 60 -> keys.purpleKey
            startMinutes >= 11 * 60 + 30 -> keys.orangeKey
            else -> keys.greenKey
        }
    }"""

CSH_PICK_NEW = """    private fun pickColorKeyForShift(shift: WorkShift, keys: ShiftColorKeys): String? {
        if (shift.isAllDayLeave) {
            return if (isVacationLeaveShift(shift)) keys.greenKey else null
        }
        val startMinutes = shift.start.hour * 60 + shift.start.minute
        val endMinutes = shift.end.hour * 60 + shift.end.minute
        val crossesMidnight = shift.end.toLocalDate().isAfter(shift.start.toLocalDate()) || endMinutes < startMinutes

        return when {
            crossesMidnight || startMinutes >= 20 * 60 || startMinutes < 4 * 60 -> keys.purpleKey
            startMinutes >= 11 * 60 + 30 -> keys.orangeKey
            else -> keys.greenKey
        }
    }"""

CSH_RGB_OLD = """        val morningRgb = prefs.getInt("color_morning_rgb", SettingsDialogHelper.DEFAULT_MORNING_RGB)
        val eveningRgb = prefs.getInt("color_evening_rgb", SettingsDialogHelper.DEFAULT_EVENING_RGB)
        val nightRgb = prefs.getInt("color_night_rgb", SettingsDialogHelper.DEFAULT_NIGHT_RGB)"""

CSH_RGB_NEW = """        val morningRgb = mapAppRgbToGoogleTargetRgb(prefs.getInt("color_morning_rgb", SettingsDialogHelper.DEFAULT_MORNING_RGB))
        val eveningRgb = mapAppRgbToGoogleTargetRgb(prefs.getInt("color_evening_rgb", SettingsDialogHelper.DEFAULT_EVENING_RGB))
        val nightRgb = mapAppRgbToGoogleTargetRgb(prefs.getInt("color_night_rgb", SettingsDialogHelper.DEFAULT_NIGHT_RGB))"""

CSH_PREP_OLD = """            PreparedShift(
                shift = shift,
                newStartMs = newStartMs,
                newEndMs = newEndMs,
                desiredTitle = formatShiftTitle(
                    if (!shift.isAllDayLeave &&
                        shift.location.isNotBlank() &&
                        !shift.title.endsWith("↗") &&
                        isOtherLocationWorkShift(context, shift.title, shift.location)
                    ) {
                        "${shift.title} ↗"
                    } else {
                        shift.title
                    },
                    userTag
                ),
                fullDescription = buildFullDescription(shift.description, userTag),
                desiredColorKey = pickColorKeyForShift(shift, colorKeys)
            )"""

CSH_PREP_NEW = """            val effectiveBaseTitle = if (shift.isAllDayLeave) normalizeLeaveTitle(shift.title) else shift.title
            PreparedShift(
                shift = shift,
                newStartMs = newStartMs,
                newEndMs = newEndMs,
                desiredTitle = formatShiftTitle(
                    if (!shift.isAllDayLeave &&
                        shift.location.isNotBlank() &&
                        !shift.title.endsWith("↗") &&
                        isOtherLocationWorkShift(context, shift.title, shift.location)
                    ) {
                        "${shift.title} ↗"
                    } else {
                        effectiveBaseTitle
                    },
                    userTag
                ),
                fullDescription = buildFullDescription(shift.description, userTag),
                desiredColorKey = pickColorKeyForShift(shift.copy(title = effectiveBaseTitle), colorKeys)
            )"""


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

    misplaced = re.search(
        r"(            PreparedShift\(\n(?:                [^\n]+\n)*?)                val effectiveBaseTitle = if \(shift\.isAllDayLeave\) normalizeLeaveTitle\(shift\.title\) else shift\.title\n",
        text,
    )
    if misplaced:
        text = (
            text[: misplaced.start()]
            + "            val effectiveBaseTitle = if (shift.isAllDayLeave) normalizeLeaveTitle(shift.title) else shift.title\n"
            + misplaced.group(1)
            + text[misplaced.end() :]
        )
        print("  [KORJATTU] CalendarSyncHelper: siirretty effectiveBaseTitle PreparedShift(...)-kutsun ulkopuolelle")

    if "private fun mapAppRgbToGoogleTargetRgb(" not in text and CSH_HELPER_INSERT_BEFORE in text:
        text = text.replace(CSH_HELPER_INSERT_BEFORE, CSH_HELPER_BLOCK, 1)
    if CSH_PICK_OLD in text:
        text = text.replace(CSH_PICK_OLD, CSH_PICK_NEW, 1)
    if CSH_RGB_OLD in text:
        text = text.replace(CSH_RGB_OLD, CSH_RGB_NEW, 1)
    if CSH_PREP_OLD in text:
        text = text.replace(CSH_PREP_OLD, CSH_PREP_NEW, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] CalendarSyncHelper: lomaotsikko, vihreä väriavain ja 10-värin kartoitus")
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
