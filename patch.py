#!/usr/bin/env python3
# Numeron Vuorovahti - Valmiiksi muuttunut vuoro demotilaan (patch.py)
#
# - Lisää DemoModeHelper.ensureDemoSessionInitialized()-kutsuun yhden valmiiksi muuttuneen
#   työvuoron (today + 2 pv: 07:00-15:00 -> 13:00-21:00) CalendarChangeTracker.mergeChanges()-listaan,
#   jotta vuoromuutoskorostus ja Hallitse muutoksia -näkymä näkyvät heti demotilassa.
# - Siivoaa demo_initial_change_seeded -avaimen clearDemoDataOnExit()-kutsussa.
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


def patch_demo_mode_helper(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    old_key = '    private const val KEY_DEMO_REQUESTS_REV = "demo_requests_rev"'
    new_key = (
        '    private const val KEY_DEMO_REQUESTS_REV = "demo_requests_rev"\n'
        '    private const val KEY_DEMO_INITIAL_CHANGE_SEEDED = "demo_initial_change_seeded"'
    )
    if "KEY_DEMO_INITIAL_CHANGE_SEEDED" not in text and old_key in text:
        text = text.replace(old_key, new_key, 1)

    old_reset = """            prefs.edit()
                .putLong(KEY_DEMO_SESSION_START_MS, startMs)
                .putBoolean(KEY_DEMO_INITIAL_NOTIF_POSTED, false)
                .apply()"""
    new_reset = """            prefs.edit()
                .putLong(KEY_DEMO_SESSION_START_MS, startMs)
                .putBoolean(KEY_DEMO_INITIAL_NOTIF_POSTED, false)
                .putBoolean(KEY_DEMO_INITIAL_CHANGE_SEEDED, false)
                .apply()"""
    if "putBoolean(KEY_DEMO_INITIAL_CHANGE_SEEDED, false)" not in text and old_reset in text:
        text = text.replace(old_reset, new_reset, 1)

    old_anchor = """                    ShiftReminderReceiver.scheduleDemoRequestDecisionAlarm(context, 2, decisionAtMs)
                }
            }
        }
        return startMs"""

    new_block = """                    ShiftReminderReceiver.scheduleDemoRequestDecisionAlarm(context, 2, decisionAtMs)
                }
            }
            if (!prefs.getBoolean(KEY_DEMO_INITIAL_CHANGE_SEEDED, false)) {
                val changeDate = today.plusDays(2)
                val shiftTitle = str(context, R.string.notif_default_shift_title)
                val unitName = str(context, R.string.ui_121a8b54)
                val morningDesc = str(context, R.string.ui_386c8914)
                val eveningDesc = str(context, R.string.ui_f50d4143)
                val prevStartMs = LocalDateTime.of(changeDate, LocalTime.of(7, 0)).atZone(zone).toInstant().toEpochMilli()
                val prevEndMs = LocalDateTime.of(changeDate, LocalTime.of(15, 0)).atZone(zone).toInstant().toEpochMilli()
                val newStartMs = LocalDateTime.of(changeDate, LocalTime.of(13, 0)).atZone(zone).toInstant().toEpochMilli()
                val newEndMs = LocalDateTime.of(changeDate, LocalTime.of(21, 0)).atZone(zone).toInstant().toEpochMilli()
                val initialChange = CalendarChangeItem(
                    id = "demo_initial_modified_shift",
                    type = ChangeType.MODIFIED,
                    calendarId = -1L,
                    eventId = null,
                    title = shiftTitle,
                    startMs = newStartMs,
                    endMs = newEndMs,
                    isAllDay = false,
                    location = unitName,
                    description = eveningDesc,
                    prevTitle = shiftTitle,
                    prevStartMs = prevStartMs,
                    prevEndMs = prevEndMs,
                    prevIsAllDay = false,
                    prevLocation = unitName,
                    prevDescription = morningDesc
                )
                CalendarChangeTracker.mergeChanges(context, listOf(initialChange))
                prefs.edit().putBoolean(KEY_DEMO_INITIAL_CHANGE_SEEDED, true).apply()
            }
        }
        return startMs"""

    if "demo_initial_modified_shift" not in text and old_anchor in text:
        text = text.replace(old_anchor, new_block, 1)

    old_clear = "            .remove(KEY_DEMO_REQUESTS_REV)\n            .apply()"
    new_clear = (
        "            .remove(KEY_DEMO_REQUESTS_REV)\n"
        "            .remove(KEY_DEMO_INITIAL_CHANGE_SEEDED)\n"
        "            .apply()"
    )
    if "remove(KEY_DEMO_INITIAL_CHANGE_SEEDED)" not in text and old_clear in text:
        text = text.replace(old_clear, new_clear, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] DemoModeHelper.kt: valmiiksi muuttunut demovuoro lisätty")
        return True
    print("  [OK - jo sovellettu] DemoModeHelper.kt")
    return False


def main() -> int:
    root = find_repo_root()
    if root is None:
        print("[VIRHE] Projektin juurihakemistoa ei löytynyt.")
        return 1

    dmh = root / "app/src/main/java/fi/numeron/vuorovahti/DemoModeHelper.kt"
    if not dmh.exists():
        print("[VIRHE] Tiedostoa ei löytynyt: DemoModeHelper.kt")
        return 1

    changed = 1 if patch_demo_mode_helper(dmh) else 0
    print(f"\nValmis! Muokattuja tiedostoja: {changed}.")
    print("Huom: app/build.gradle.kts-versiota ei korotettu, koska build.yml hoitaa versionkorotuksen.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
