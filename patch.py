#!/usr/bin/env python3
# Numeron Vuorovahti - Alavalikkojen otsikoiden yhtenäistäminen & leimauksen suuntaväri (patch.py)
#
# 1. NativeRequestsFormSheet.kt:
#    - Poistaa turhan "TOIVEET"-yläotsikon (R.string.ui_c8caa66d)
#    - Muuttaa otsikon ("UUSI TOIVE" / "MUOKKAA TOIVETTA") suuraakkosiksi ja korostusvärille (accentColor)
# 2. NativeStampFormSheet.kt:
#    - Poistaa turhan "TYÖAIKALEIMAUS"-yläotsikon (R.string.ui_bc606d4e)
#    - Muuttaa otsikon ("LISÄÄ LEIMAUS" / "MUOKKAA LEIMAUSTA") suuraakkosiksi
#    - Vaihtaa otsikon ja Tallenna-painikkeen korostusvärin dynaamisesti suunnan mukaan:
#      Sisään = vihreä, Ulos = punainen
# 3. NativeRequestsView.kt:
#    - Muuttaa suodatuskortin otsikon ("HAE JA SUODATA TOIVEITA") suuraakkosiksi ja korostusvärille (accentHex)
# 4. values-fi/strings.xml & values/strings.xml:
#    - Päivittää R.string.ui_0d25ae91: "Uusi leimaus" -> "Lisää leimaus" (EN: "New stamp" -> "Add stamp")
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


def replace_string_value(text: str, key: str, new_value: str) -> str:
    return re.sub(
        rf'(<string name="{re.escape(key)}">)[^<]*(</string>)',
        lambda m: f"{m.group(1)}{new_value}{m.group(2)}",
        text,
        count=1,
    )


# 1. NativeRequestsFormSheet.kt
def patch_requests_form_sheet(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    old_block = """    root.addView(
        TextView(context).apply {
            text = DemoModeHelper.str(context, R.string.ui_c8caa66d)
            setTextColor(accentColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            setTypeface(null, Typeface.BOLD)
            letterSpacing = 0.06f
        }
    )
    val titleTv = TextView(context).apply {
        text = if (isEdit) {
            DemoModeHelper.str(context, R.string.ui_7011208c)
        } else {
            DemoModeHelper.str(context, R.string.ui_f6333976)
        }
        setTextColor(primaryColor)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 19f)
        setTypeface(null, Typeface.BOLD)
        setPadding(0, dp(2), 0, dp(10))
    }
    root.addView(titleTv)"""

    new_block = """    val titleTv = TextView(context).apply {
        text = (if (isEdit) {
            DemoModeHelper.str(context, R.string.ui_7011208c)
        } else {
            DemoModeHelper.str(context, R.string.ui_f6333976)
        }).uppercase()
        setTextColor(accentColor)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
        setTypeface(null, Typeface.BOLD)
        letterSpacing = 0.06f
        setPadding(0, 0, 0, dp(10))
    }
    root.addView(titleTv)"""

    if old_block in text:
        text = text.replace(old_block, new_block, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] NativeRequestsFormSheet.kt: pelkkä UUSI TOIVE / MUOKKAA TOIVETTA (sininen, suuraakkoset)")
        return True
    print("  [OK - jo sovellettu] NativeRequestsFormSheet.kt")
    return False


# 2. NativeStampFormSheet.kt
def patch_stamp_form_sheet(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    old_header = """    root.addView(
        TextView(context).apply {
            text = DemoModeHelper.str(context, R.string.ui_bc606d4e)
            setTextColor(accentColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            setTypeface(null, Typeface.BOLD)
            letterSpacing = 0.06f
        }
    )
    root.addView(
        TextView(context).apply {
            text = if (isEdit) {
                DemoModeHelper.str(context, R.string.ui_81b5c69c)
            } else {
                DemoModeHelper.str(context, R.string.ui_0d25ae91)
            }
            setTextColor(primaryColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 19f)
            setTypeface(null, Typeface.BOLD)
            setPadding(0, dp(2), 0, dp(10))
        }
    )"""

    new_header = """    val greenAccentColor = UiStyleHelper.parseColorCached(if (isLight) "#16A34A" else "#22C55E")
    val redAccentColor = UiStyleHelper.parseColorCached(if (isLight) "#DC2626" else "#EF4444")
    val stampTitleTv = TextView(context).apply {
        text = (if (isEdit) {
            DemoModeHelper.str(context, R.string.ui_81b5c69c)
        } else {
            DemoModeHelper.str(context, R.string.ui_0d25ae91)
        }).uppercase()
        setTextColor(greenAccentColor)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
        setTypeface(null, Typeface.BOLD)
        letterSpacing = 0.06f
        setPadding(0, 0, 0, dp(10))
    }
    root.addView(stampTitleTv)"""

    if old_header in text:
        text = text.replace(old_header, new_header, 1)

    old_dir_clicks = """        btnDirIn.setOnClickListener {
            if (selectedDir != "IN") {
                UiStyleHelper.performTickHaptic(it)
                selectedDir = "IN"
                dirBar.selectIndex(0, animate = true)
                reloadReasonCodesForCurrentSelection()
            }
        }
        btnDirOut.setOnClickListener {
            if (selectedDir != "OUT") {
                UiStyleHelper.performTickHaptic(it)
                selectedDir = "OUT"
                dirBar.selectIndex(1, animate = true)
                reloadReasonCodesForCurrentSelection()
            }
        }"""

    new_dir_clicks = """        var updateDirAccent: (() -> Unit)? = null

        btnDirIn.setOnClickListener {
            if (selectedDir != "IN") {
                UiStyleHelper.performTickHaptic(it)
                selectedDir = "IN"
                dirBar.selectIndex(0, animate = true)
                updateDirAccent?.invoke()
                reloadReasonCodesForCurrentSelection()
            }
        }
        btnDirOut.setOnClickListener {
            if (selectedDir != "OUT") {
                UiStyleHelper.performTickHaptic(it)
                selectedDir = "OUT"
                dirBar.selectIndex(1, animate = true)
                updateDirAccent?.invoke()
                reloadReasonCodesForCurrentSelection()
            }
        }"""

    if "var updateDirAccent:" not in text and old_dir_clicks in text:
        text = text.replace(old_dir_clicks, new_dir_clicks, 1)

    old_save_btn = """        val btnSaveSheet = Button(context).apply {
            text = DemoModeHelper.str(context, R.string.ui_0cf2248b)
            isAllCaps = false
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            setTypeface(null, Typeface.BOLD)
            background = UiStyleHelper.rippleGradientRoundedBg(context, "#16A34A", "#15803D", 12f)
            UiStyleHelper.attachPressScale(this)
        }"""

    new_save_btn = """        val btnSaveSheet = Button(context).apply {
            text = DemoModeHelper.str(context, R.string.ui_0cf2248b)
            isAllCaps = false
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            setTypeface(null, Typeface.BOLD)
            background = UiStyleHelper.rippleGradientRoundedBg(context, "#16A34A", "#15803D", 12f)
            UiStyleHelper.attachPressScale(this)
        }
        updateDirAccent = {
            val isOut = selectedDir.equals("OUT", ignoreCase = true)
            stampTitleTv.setTextColor(if (isOut) redAccentColor else greenAccentColor)
            btnSaveSheet.background = if (isOut) {
                UiStyleHelper.rippleGradientRoundedBg(context, "#DC2626", "#B91C1C", 12f)
            } else {
                UiStyleHelper.rippleGradientRoundedBg(context, "#16A34A", "#15803D", 12f)
            }
        }
        updateDirAccent?.invoke()"""

    if "updateDirAccent = {" not in text and old_save_btn in text:
        text = text.replace(old_save_btn, new_save_btn, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] NativeStampFormSheet.kt: pelkkä LISÄÄ/MUOKKAA LEIMAUS + vihreä/punainen suuntaväri")
        return True
    print("  [OK - jo sovellettu] NativeStampFormSheet.kt")
    return False


# 3. NativeRequestsView.kt
def patch_requests_filter_header(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    old_hdr = """        headerRow.addView(
            TextView(context).apply {
                text = DemoModeHelper.str(context, R.string.req_filter_title)
                setTextColor(primaryColor)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 17f)
                setTypeface(null, Typeface.BOLD)
            },
            LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f)
        )"""

    new_hdr = """        headerRow.addView(
            TextView(context).apply {
                text = DemoModeHelper.str(context, R.string.req_filter_title).uppercase()
                setTextColor(UiStyleHelper.parseColorCached(accentHex))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                setTypeface(null, Typeface.BOLD)
                letterSpacing = 0.06f
            },
            LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f)
        )"""

    if old_hdr in text:
        text = text.replace(old_hdr, new_hdr, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] NativeRequestsView.kt: HAE JA SUODATA TOIVEITA (sininen, suuraakkoset)")
        return True
    print("  [OK - jo sovellettu] NativeRequestsView.kt")
    return False


# 4. strings.xml (FI & EN)
def patch_strings(path: Path, is_fi: bool) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    val = "Lisää leimaus" if is_fi else "Add stamp"
    text = replace_string_value(text, "ui_0d25ae91", val)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print(f"  [PÄIVITETTY] {path.parent.name}/{path.name}: ui_0d25ae91 -> {val}")
        return True
    print(f"  [OK - jo sovellettu] {path.parent.name}/{path.name}")
    return False


def main() -> int:
    root = find_repo_root()
    if root is None:
        print("[VIRHE] Projektin juurihakemistoa ei löytynyt.")
        return 1

    pkg = root / "app/src/main/java/fi/numeron/vuorovahti"
    changed = 0

    for fname, fn in [
        ("NativeRequestsFormSheet.kt", patch_requests_form_sheet),
        ("NativeStampFormSheet.kt", patch_stamp_form_sheet),
        ("NativeRequestsView.kt", patch_requests_filter_header),
    ]:
        p = pkg / fname
        if not p.exists():
            print(f"[VIRHE] Tiedostoa ei löytynyt: {fname}")
            return 1
        if fn(p):
            changed += 1

    for rel, is_fi in [
        ("app/src/main/res/values-fi/strings.xml", True),
        ("app/src/main/res/values/strings.xml", False),
    ]:
        sp = root / rel
        if not sp.exists():
            print(f"[VIRHE] Tiedostoa ei löytynyt: {rel}")
            return 1
        if patch_strings(sp, is_fi):
            changed += 1

    print(f"\nValmis! Muokattuja tiedostoja: {changed}.")
    print("Huom: app/build.gradle.kts-versiota ei korotettu, koska build.yml hoitaa versionkorotuksen.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
