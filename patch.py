#!/usr/bin/env python3
# Numeron Vuorovahti - Tänään-kortin kellonajat kahdelle riville & suorituspaikka viereen (patch.py)
#
# - NativeStampView.kt:
#   1. Sijoittaa Tänään-kortin vuoron kellonajat (txtShiftTimes) ja suorituspaikan/lisätiedot
#      (txtShiftWorkplace + txtShiftDetails) rinnakkain vaakasuuntaiseen riviin, jossa välissä
#      on hienovarainen pystysuora erotinviiva (shiftHeroDivider).
#   2. Muotoilee kellonaikavälin (esim. "07:00 - 15:00") kahdelle riville ("07:00\n15:00")
#      tiiviillä rivivälillä (0.95x) ja pitää erotinviivan näkyvissä vain, kun molemmin puolin
#      on sisältöä.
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


def patch_native_stamp_view(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    # 1. Add shiftHeroDivider field
    old_field = "    private val txtShiftDetails: TextView"
    new_field = "    private val txtShiftDetails: TextView\n    private val shiftHeroDivider: View"
    if "private val shiftHeroDivider: View" not in text and old_field in text:
        text = text.replace(old_field, new_field, 1)

    # 2. Replace stacked views with side-by-side hero row
    old_layout = """        txtShiftTimes = TextView(context).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 26f)
            setTypeface(typeface, Typeface.BOLD)
            setPadding(0, dp(6), 0, dp(2))
            UiStyleHelper.applyTabularNums(this)
        }
        todayCard.addView(txtShiftTimes, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

        txtShiftWorkplace = TextView(context).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15.5f)
            setTypeface(typeface, Typeface.BOLD)
            setPadding(0, dp(2), 0, 0)
        }
        todayCard.addView(txtShiftWorkplace, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

        txtShiftDetails = TextView(context).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            setPadding(0, dp(2), 0, 0)
        }
        todayCard.addView(txtShiftDetails, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))"""

    new_layout = """        val shiftHeroRow = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(10), 0, dp(2))
        }

        txtShiftTimes = TextView(context).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 24f)
            setTypeface(typeface, Typeface.BOLD)
            setLineSpacing(0f, 0.96f)
            includeFontPadding = false
            UiStyleHelper.applyTabularNums(this)
        }
        shiftHeroRow.addView(txtShiftTimes, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT))

        shiftHeroDivider = View(context).apply {
            visibility = View.GONE
        }
        shiftHeroRow.addView(
            shiftHeroDivider,
            LayoutParams(dp(2), dp(38)).apply {
                marginStart = dp(14)
                marginEnd = dp(14)
            }
        )

        val shiftMetaCol = LinearLayout(context).apply {
            orientation = VERTICAL
            gravity = Gravity.CENTER_VERTICAL
        }
        txtShiftWorkplace = TextView(context).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
            setTypeface(typeface, Typeface.BOLD)
            maxLines = 2
        }
        shiftMetaCol.addView(txtShiftWorkplace, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

        txtShiftDetails = TextView(context).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            setPadding(0, dp(3), 0, 0)
        }
        shiftMetaCol.addView(txtShiftDetails, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

        shiftHeroRow.addView(shiftMetaCol, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
        todayCard.addView(shiftHeroRow, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))"""

    if "val shiftHeroRow = LinearLayout(context).apply" not in text and old_layout in text:
        text = text.replace(old_layout, new_layout, 1)

    # 3. Theme color for divider
    old_theme = "        txtShiftDetails.setTextColor(secondaryColor)"
    new_theme = (
        "        txtShiftDetails.setTextColor(secondaryColor)\n"
        "        shiftHeroDivider.background = UiStyleHelper.roundedBg(context, borderHex, \"#00000000\", 99f, 0)"
    )
    if "shiftHeroDivider.background =" not in text and old_theme in text:
        text = text.replace(old_theme, new_theme, 1)

    # 4. Hide divider in logged-out placeholder
    old_logged_out = """            txtShiftDetails.visibility = View.GONE
            txtShiftDetails.alpha = 1f"""
    new_logged_out = """            txtShiftDetails.visibility = View.GONE
            txtShiftDetails.alpha = 1f
            shiftHeroDivider.visibility = View.GONE"""
    if "shiftHeroDivider.visibility = View.GONE" not in text and old_logged_out in text:
        text = text.replace(old_logged_out, new_logged_out, 1)

    # 5. Format shiftTimes onto two lines in renderState and toggle divider visibility
    old_times_set = "            txtShiftTimes.text = state.shiftTimes"
    new_times_set = """            val timeParts = state.shiftTimes.split(Regex("\\s*[–—-]\\s*"), limit = 2)
            txtShiftTimes.text = if (timeParts.size == 2 && timeParts[0].contains(':') && timeParts[1].contains(':')) {
                "${timeParts[0].trim()}\\n${timeParts[1].trim()}"
            } else {
                state.shiftTimes
            }"""
    if "val timeParts = state.shiftTimes.split(" not in text and old_times_set in text:
        text = text.replace(old_times_set, new_times_set, 1)

    old_after_details = """        val showNextShift = state.shiftTimes.isEmpty() || dimDisplayedShift"""
    new_after_details = """        val hasRightMeta = txtShiftWorkplace.visibility == View.VISIBLE || txtShiftDetails.visibility == View.VISIBLE
        shiftHeroDivider.visibility = if (txtShiftTimes.visibility == View.VISIBLE && hasRightMeta) View.VISIBLE else View.GONE
        shiftHeroDivider.alpha = if (dimDisplayedShift) 0.55f else 0.85f

        val showNextShift = state.shiftTimes.isEmpty() || dimDisplayedShift"""
    if "val hasRightMeta =" not in text and old_after_details in text:
        text = text.replace(old_after_details, new_after_details, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] NativeStampView.kt")
        return True
    print("  [OK - jo sovellettu] NativeStampView.kt")
    return False


def main() -> int:
    root = find_repo_root()
    if root is None:
        print("[VIRHE] Projektin juurihakemistoa ei löytynyt.")
        return 1

    target = root / "app/src/main/java/fi/numeron/vuorovahti/NativeStampView.kt"
    if not target.exists():
        print("[VIRHE] Tiedostoa ei löytynyt: NativeStampView.kt")
        return 1

    changed = 1 if patch_native_stamp_view(target) else 0
    print(f"\nValmis! Muokattuja tiedostoja: {changed}.")
    print("Huom: app/build.gradle.kts-versiota ei korotettu, koska build.yml hoitaa versionkorotuksen.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
