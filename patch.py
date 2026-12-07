#!/usr/bin/env python3
# Numeron Vuorovahti - Kuukausikoostekortin otsikon yhtenäistäminen (patch.py)
#
# - ShiftSummaryCardsHelper.kt (showAllowanceBottomSheet):
#   Poistaa ylemmän pienen yläotsikon ("KUUKAUDEN TUNNIT JA LISÄT" / "ESITETYT TOIVEET JA TILA")
#   ja vaihtaa jäljelle jäävän pääotsikon ("Joulukuu 2026 • 16 vuoroa (122,3 h)" /
#   "Toukokuu 2027 • 1 toive") korostusvärille (accentHex).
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


def patch_shift_summary_cards_helper(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    # Case A: repo where nullable summary patch (patch_8) is already applied
    old_block_a = """        root.addView(
            TextView(context).apply {
                text = DemoModeHelper.str(
                    context,
                    if (summary != null) R.string.ui_99b60cf4 else R.string.ui_b12fdc7f
                )
                setTextColor(UiStyleHelper.parseColorCached(UiStyleHelper.accentHex(context)))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                setTypeface(null, Typeface.BOLD)
                letterSpacing = 0.06f
            }
        )
        val subtitleText = if (summary != null) {
            val hoursStr = ScheduleShareHelper.formatHours(summary.totalMinutes, en)
            val word = DemoModeHelper.str(context, if (summary.shiftCount == 1) R.string.shift_word_one else R.string.shift_word_many)
            "$periodTitle  •  ${summary.shiftCount} $word ($hoursStr h)"
        } else {
            val reqCount = collectRangeRequests(context, rangeStart, rangeEnd, combinedMap).size
            val reqLabel = if (reqCount == 1) {
                DemoModeHelper.str(context, R.string.req_count_one)
            } else {
                DemoModeHelper.str(context, R.string.req_count_many, reqCount)
            }
            "$periodTitle  •  $reqLabel"
        }
        root.addView(
            TextView(context).apply {
                text = subtitleText
                setTextColor(UiStyleHelper.parseColorCached(UiStyleHelper.textPrimaryHex(context)))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 16.5f)
                setTypeface(null, Typeface.BOLD)
                setPadding(0, UiStyleHelper.dp(context, 4), 0, UiStyleHelper.dp(context, 12))
                UiStyleHelper.applyTabularNums(this)
            }
        )"""

    new_block_a = """        val subtitleText = if (summary != null) {
            val hoursStr = ScheduleShareHelper.formatHours(summary.totalMinutes, en)
            val word = DemoModeHelper.str(context, if (summary.shiftCount == 1) R.string.shift_word_one else R.string.shift_word_many)
            "$periodTitle  •  ${summary.shiftCount} $word ($hoursStr h)"
        } else {
            val reqCount = collectRangeRequests(context, rangeStart, rangeEnd, combinedMap).size
            val reqLabel = if (reqCount == 1) {
                DemoModeHelper.str(context, R.string.req_count_one)
            } else {
                DemoModeHelper.str(context, R.string.req_count_many, reqCount)
            }
            "$periodTitle  •  $reqLabel"
        }
        root.addView(
            TextView(context).apply {
                text = subtitleText
                setTextColor(UiStyleHelper.parseColorCached(UiStyleHelper.accentHex(context)))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 16.5f)
                setTypeface(null, Typeface.BOLD)
                setPadding(0, UiStyleHelper.dp(context, 2), 0, UiStyleHelper.dp(context, 12))
                UiStyleHelper.applyTabularNums(this)
            }
        )"""

    # Case B: fallback if original ShiftSummaryCardsHelper.kt without nullable summary
    old_block_b = """        root.addView(
            TextView(context).apply {
                text = DemoModeHelper.str(context, R.string.ui_99b60cf4)
                setTextColor(UiStyleHelper.parseColorCached(UiStyleHelper.accentHex(context)))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                setTypeface(null, Typeface.BOLD)
                letterSpacing = 0.06f
            }
        )
        val hoursStr = ScheduleShareHelper.formatHours(summary.totalMinutes, en)
        val word = DemoModeHelper.str(context, if (summary.shiftCount == 1) R.string.shift_word_one else R.string.shift_word_many)
        root.addView(
            TextView(context).apply {
                text = "$periodTitle  •  ${summary.shiftCount} $word ($hoursStr h)"
                setTextColor(UiStyleHelper.parseColorCached(UiStyleHelper.textPrimaryHex(context)))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 16.5f)
                setTypeface(null, Typeface.BOLD)
                setPadding(0, UiStyleHelper.dp(context, 4), 0, UiStyleHelper.dp(context, 12))
                UiStyleHelper.applyTabularNums(this)
            }
        )"""

    new_block_b = """        val hoursStr = ScheduleShareHelper.formatHours(summary.totalMinutes, en)
        val word = DemoModeHelper.str(context, if (summary.shiftCount == 1) R.string.shift_word_one else R.string.shift_word_many)
        root.addView(
            TextView(context).apply {
                text = "$periodTitle  •  ${summary.shiftCount} $word ($hoursStr h)"
                setTextColor(UiStyleHelper.parseColorCached(UiStyleHelper.accentHex(context)))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 16.5f)
                setTypeface(null, Typeface.BOLD)
                setPadding(0, UiStyleHelper.dp(context, 2), 0, UiStyleHelper.dp(context, 12))
                UiStyleHelper.applyTabularNums(this)
            }
        )"""

    if old_block_a in text:
        text = text.replace(old_block_a, new_block_a, 1)
    elif old_block_b in text:
        text = text.replace(old_block_b, new_block_b, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] ShiftSummaryCardsHelper.kt: yläotsikko poistettu & pääotsikko korostusvärillä")
        return True
    print("  [OK - jo sovellettu] ShiftSummaryCardsHelper.kt")
    return False


def main() -> int:
    root = find_repo_root()
    if root is None:
        print("[VIRHE] Projektin juurihakemistoa ei löytynyt.")
        return 1

    p = root / "app/src/main/java/fi/numeron/vuorovahti/ShiftSummaryCardsHelper.kt"
    if not p.exists():
        print("[VIRHE] Tiedostoa ei löytynyt: ShiftSummaryCardsHelper.kt")
        return 1

    changed = 1 if patch_shift_summary_cards_helper(p) else 0
    print(f"\nValmis! Muokattuja tiedostoja: {changed}.")
    print("Huom: app/build.gradle.kts-versiota ei korotettu, koska build.yml hoitaa versionkorotuksen.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
