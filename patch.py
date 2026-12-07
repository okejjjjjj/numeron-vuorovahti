#!/usr/bin/env python3
# Numeron Vuorovahti - Minuuttislidereiden poisto & yhtenäiset pikavalintanapit (patch.py)
#
# 1. SettingsDialogComponents.kt:
#    - Poistaa turhan SeekBar-liukusäätimen createMinutesSliderControl()-komponentista
#      (aika valitaan suoraan pikavalintanapeista ja tarvittaessa Muu…-painikkeesta)
#    - Poistaa käyttämättömäksi jäävän import android.widget.SeekBar -rivin
# 2. SettingsNotifTabBuilder.kt:
#    - Yhtenäistää leimausmuistutuksen pikavalintaportaat samoiksi kuin tarkistusviiveessä:
#      listOf(5, 10, 15, 20, 30, 45, 60)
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


# 1. SettingsDialogComponents.kt
def patch_settings_dialog_components(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    text = text.replace("import android.widget.SeekBar\n", "")

    old_head = """        var currentMinutes = initialMinutes.coerceIn(minVal, maxVal)
        var suppressSeek = false"""
    new_head = """        var currentMinutes = initialMinutes.coerceIn(minVal, maxVal)"""
    if old_head in text:
        text = text.replace(old_head, new_head, 1)

    old_seek = """        val topRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        topRow.addView(
            TextView(context).apply {
                text = title
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                setTextColor(secondaryTextColor)
            },
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(8) }
        )
        val valueTv = TextView(context).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            setTypeface(null, Typeface.BOLD)
            setTextColor(accentColor)
            UiStyleHelper.applyTabularNums(this)
        }
        topRow.addView(valueTv)
        card.addView(topRow)

        val seekBar = SeekBar(context).apply {
            max = 11 // 5..60 min, 5 min portain
            progressTintList = ColorStateList.valueOf(accentColor)
            thumbTintList = ColorStateList.valueOf(accentColor)
            progressBackgroundTintList = ColorStateList.valueOf(borderColor)
            setPadding(dp(4), dp(8), dp(4), dp(6))
        }
        card.addView(
            seekBar,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        )"""

    new_seek = """        val topRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, dp(6))
        }
        topRow.addView(
            TextView(context).apply {
                text = title
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                setTextColor(secondaryTextColor)
            },
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(8) }
        )
        val valueTv = TextView(context).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            setTypeface(null, Typeface.BOLD)
            setTextColor(accentColor)
            UiStyleHelper.applyTabularNums(this)
        }
        topRow.addView(valueTv)
        card.addView(topRow)"""

    if old_seek in text:
        text = text.replace(old_seek, new_seek, 1)

    old_refresh = """        fun refreshUi(syncSeekBar: Boolean) {
            valueTv.text = "$currentMinutes min"
            if (syncSeekBar) {
                suppressSeek = true
                seekBar.progress = ((currentMinutes.coerceIn(5, 60) - 5) / 5).coerceIn(0, 11)
                suppressSeek = false
            }"""
    new_refresh = """        fun refreshUi() {
            valueTv.text = "$currentMinutes min" """.rstrip()
    if old_refresh in text:
        text = text.replace(old_refresh, new_refresh, 1)

    old_apply_and_listener = """        fun applyValue(newVal: Int, syncSeekBar: Boolean) {
            val clamped = newVal.coerceIn(minVal, maxVal)
            if (clamped != currentMinutes || syncSeekBar) {
                currentMinutes = clamped
                refreshUi(syncSeekBar = syncSeekBar)
                onChanged?.invoke(currentMinutes)
            }
        }

        seekBar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: SeekBar?, progress: Int, fromUser: Boolean) {
                if (!fromUser || suppressSeek) return
                val snapped = (progress + 1) * 5
                if (snapped != currentMinutes) {
                    sb?.let { UiStyleHelper.performTickHaptic(it) }
                    applyValue(snapped, syncSeekBar = false)
                }
            }
            override fun onStartTrackingTouch(sb: SeekBar?) {}
            override fun onStopTrackingTouch(sb: SeekBar?) {}
        })"""

    new_apply_and_listener = """        fun applyValue(newVal: Int) {
            val clamped = newVal.coerceIn(minVal, maxVal)
            if (clamped != currentMinutes) {
                currentMinutes = clamped
                refreshUi()
                onChanged?.invoke(currentMinutes)
            } else {
                refreshUi()
            }
        }"""

    if old_apply_and_listener in text:
        text = text.replace(old_apply_and_listener, new_apply_and_listener, 1)

    text = text.replace("applyValue(p, syncSeekBar = true)", "applyValue(p)")
    text = text.replace("applyValue(parsed, syncSeekBar = true)", "applyValue(parsed)")
    text = text.replace("refreshUi(syncSeekBar = true)", "refreshUi()")
    text = text.replace("setValue = { v -> applyValue(v, syncSeekBar = true) }", "setValue = { v -> applyValue(v) }")

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] SettingsDialogComponents.kt: poistettu SeekBar minuuttivalitsimesta")
        return True
    print("  [OK - jo sovellettu] SettingsDialogComponents.kt")
    return False


# 2. SettingsNotifTabBuilder.kt
def patch_settings_notif_tab_builder(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    old_presets = "            presets = listOf(5, 10, 15, 30, 45, 60),"
    new_presets = "            presets = listOf(5, 10, 15, 20, 30, 45, 60),"
    if old_presets in text:
        text = text.replace(old_presets, new_presets, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] SettingsNotifTabBuilder.kt: leimausmuistutuksen stepit -> 5, 10, 15, 20, 30, 45, 60 min")
        return True
    print("  [OK - jo sovellettu] SettingsNotifTabBuilder.kt")
    return False


def main() -> int:
    root = find_repo_root()
    if root is None:
        print("[VIRHE] Projektin juurihakemistoa ei löytynyt.")
        return 1

    pkg = root / "app/src/main/java/fi/numeron/vuorovahti"
    changed = 0

    for fname, fn in [
        ("SettingsDialogComponents.kt", patch_settings_dialog_components),
        ("SettingsNotifTabBuilder.kt", patch_settings_notif_tab_builder),
    ]:
        p = pkg / fname
        if not p.exists():
            print(f"[VIRHE] Tiedostoa ei löytynyt: {fname}")
            return 1
        print(f"Käsitellään: {p.relative_to(root)}")
        if fn(p):
            changed += 1

    print(f"\nValmis! Muokattuja tiedostoja: {changed}.")
    print("Huom: app/build.gradle.kts-versiota ei korotettu, koska build.yml hoitaa versionkorotuksen.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
