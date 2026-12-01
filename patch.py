#!/usr/bin/env python3
"""
Numeron Vuorovahti – Kalenterisynkronoinnin (CalendarSyncHelper.kt) ↗-merkki
kotiosaston ulkopuolisille työvuoroille sekä build.gradle.kts-versionkorotus.
"""

import re
import sys
from pathlib import Path

HELPER_FN = """    private fun normalizeCalendarUnitToken(raw: String): String {
        val noLeadingNums = raw.replace(Regex("^\\d+\\s*"), " ")
        return noLeadingNums.lowercase().replace(Regex("[^a-zåäö0-9]+"), " ").trim().replace(Regex("\\s+"), " ")
    }

    private fun isOtherLocationWorkShift(
        context: Context,
        title: String,
        location: String
    ): Boolean {
        val prefs = context.getSharedPreferences("NumeronPrefs", Context.MODE_PRIVATE)
        if (!prefs.getBoolean("highlight_other_location_shifts", true)) return false
        val homeUnitRaw = prefs.getString("home_unit_name", "").orEmpty()
        val homeTokens = homeUnitRaw
            .split(",", ";", "|")
            .map { normalizeCalendarUnitToken(it) }
            .filter { it.length >= 2 }
        if (homeTokens.isEmpty()) return false

        val candidates = listOf(title, location)
            .map { normalizeCalendarUnitToken(it) }
            .filter { it.isNotEmpty() }
        if (candidates.isEmpty()) return false

        val matchesHome = candidates.any { cand ->
            homeTokens.any { h ->
                cand.contains(h) || (cand.length >= 3 && h.contains(cand))
            }
        }
        return !matchesHome
    }"""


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


def patch_calendar_sync_helper(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    # Remove any broken inline injection inside cursor loop if present
    broken_block = (
        '                val title = c.getString(1) ?: "".let { baseTitle ->\n'
        '                if (!baseTitle.endsWith("↗") && isOtherLocationWorkShift(context, baseTitle, description ?: ""))\n'
        '                    "$baseTitle ↗"\n'
        '                else\n'
        '                    baseTitle\n'
        '            }'
    )
    if broken_block in text:
        text = text.replace(broken_block, '                val title = c.getString(1) ?: ""', 1)
        print("  [KORJATTU] Poistettu virheellinen injektio cursor-silmukasta")

    old_desired = "                desiredTitle = formatShiftTitle(shift.title, userTag),"
    new_desired = (
        "                desiredTitle = formatShiftTitle(shift.title, userTag).let { baseTitle ->\n"
        "                    if (!baseTitle.endsWith(\"↗\") && isOtherLocationWorkShift(context, baseTitle, shift.location)) {\n"
        "                        \"$baseTitle ↗\"\n"
        "                    } else {\n"
        "                        baseTitle\n"
        "                    }\n"
        "                },"
    )
    if new_desired in text:
        print("  [OK - jo sovellettu] desiredTitle ↗-merkki")
    elif old_desired in text:
        text = text.replace(old_desired, new_desired, 1)
        print("  [PÄIVITETTY] desiredTitle saa ↗-merkin kotiosaston ulkopuolisissa vuoroissa")
    else:
        print("  [VAROITUS] desiredTitle-riviä ei löytynyt")

    if "private fun isOtherLocationWorkShift(" not in text:
        last_brace = text.rfind("}")
        if last_brace != -1:
            text = text[:last_brace] + "\n\n" + HELPER_FN + "\n}\n"
            print("  [PÄIVITETTY] Lisätty kotiosastovertailun apufunktiot")
    else:
        print("  [OK - jo sovellettu] kotiosastovertailun apufunktiot")

    if text != orig:
        write_text_keep_nl(path, text, nl)
        return True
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
        text = text[:m_code.start()] + f"versionCode = {old_v + 1}" + text[m_code.end():]
        print(f"  [PÄIVITETTY] versionCode {old_v} -> {old_v + 1}")

    m_name = re.search(r'versionName\s*=\s*"(\d+)\.(\d+)\.(\d+)"', text)
    if m_name:
        maj, minor, patch_n = int(m_name.group(1)), int(m_name.group(2)), int(m_name.group(3))
        text = text[:m_name.start()] + f'versionName = "{maj}.{minor}.{patch_n + 1}"' + text[m_name.end():]
        print(f'  [PÄIVITETTY] versionName "{maj}.{minor}.{patch_n}" -> "{maj}.{minor}.{patch_n + 1}"')

    if text != orig:
        write_text_keep_nl(path, text, nl)
        return True
    return False


def main() -> int:
    changed = 0
    cal_path = find_file("CalendarSyncHelper.kt")
    if cal_path is None:
        print("[VIRHE] CalendarSyncHelper.kt ei löytynyt")
        return 1
    print(f"Käsitellään: {cal_path}")
    if patch_calendar_sync_helper(cal_path):
        changed += 1

    gr_path = find_file("build.gradle.kts")
    if gr_path is not None:
        print(f"Käsitellään: {gr_path}")
        if patch_build_gradle(gr_path, should_bump=(changed > 0)):
            changed += 1

    print(f"\nValmis! Muokattuja tiedostoja: {changed}.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
