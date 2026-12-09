#!/usr/bin/env python3
# Numeron Vuorovahti - Vaaleampi tausta lomake-/syöttökenttiin & syykoodien ikonit (patch.py)
#
# 1. res/drawable/:
#    - Lisää vektorikuvakkeet syykoodeille:
#      * ic_reason_sick.xml (Sairaus / sairasloma / lääkäri)
#      * ic_reason_child_sick.xml (Lapsen sairaus / hoitovapaa)
#      * ic_reason_work_errand.xml (Työasia / työmatka / koulutus / kokous)
# 2. UiStyleHelper.kt:
#    - Lisää reasonCodeIconRes(label, id) -apurifunktion, joka palauttaa sopivan kuvakkeen
#      jokaiselle syykoodille (oletuksena ic_nav_stamp)
# 3. NativeStampView.kt:
#    - Vaihtaa editComment-kentän taustan vaaleammaksi (headerBtn + borderHex)
#    - Näyttää syykoodin ikonin btnOptionsToggle- ja btnReasonSelector-painikkeissa ennen tekstiä
# 4. NativeStampFormSheet.kt:
#    - Vaihtaa syykoodin valintalistan sekä puuttuvan/muokattavan leimauksen lomakekenttien
#      taustan vaaleammaksi (headerCellHex + borderHex)
#    - Näyttää syykoodin ikonin valintalistassa ja lomakkeen syykoodivalitsimessa ennen tekstiä
# 5. NativeRequestsFormSheet.kt:
#    - Vaihtaa toivelomakkeen kenttien (tyyppi, päivämäärät, kellonajat, lisätieto) taustan
#      vaaleammaksi (headerCellHex)
#
# Huom: app/build.gradle.kts-versiota ei koroteta, koska .github/workflows/build.yml hoitaa versionkorotuksen.

import re
import sys
from pathlib import Path

DRAWABLES = {
    "ic_reason_sick.xml": """<?xml version="1.0" encoding="utf-8"?>
<vector xmlns:android="http://schemas.android.com/apk/res/android"
    android:width="24dp"
    android:height="24dp"
    android:viewportWidth="24"
    android:viewportHeight="24">
    <path
        android:fillColor="#FFFFFFFF"
        android:pathData="M19,3H5C3.9,3 3,3.9 3,5v14c0,1.1 0.9,2 2,2h14c1.1,0 2,-0.9 2,-2V5C21,3.9 20.1,3 19,3zM18,14h-4v4h-4v-4H6v-4h4V6h4v4h4V14z" />
</vector>
""",
    "ic_reason_child_sick.xml": """<?xml version="1.0" encoding="utf-8"?>
<vector xmlns:android="http://schemas.android.com/apk/res/android"
    android:width="24dp"
    android:height="24dp"
    android:viewportWidth="24"
    android:viewportHeight="24">
    <path
        android:fillColor="#FFFFFFFF"
        android:pathData="M12,2C6.48,2 2,6.48 2,12s4.48,10 10,10 10,-4.48 10,-10S17.52,2 12,2zM12,20c-4.41,0 -8,-3.59 -8,-8 0,-0.29 0.02,-0.58 0.05,-0.86 2.36,-1.05 4.23,-2.98 5.21,-5.37C11.07,8.33 14.05,10 17.42,10c0.78,0 1.53,-0.09 2.25,-0.26 0.21,0.71 0.33,1.47 0.33,2.26 0,4.41 -3.59,8 -8,8zM9,13.5c-0.83,0 -1.5,0.67 -1.5,1.5s0.67,1.5 1.5,1.5 1.5,-0.67 1.5,-1.5 -0.67,-1.5 -1.5,-1.5zM15,13.5c-0.83,0 -1.5,0.67 -1.5,1.5s0.67,1.5 1.5,1.5 1.5,-0.67 1.5,-1.5 -0.67,-1.5 -1.5,-1.5z" />
</vector>
""",
    "ic_reason_work_errand.xml": """<?xml version="1.0" encoding="utf-8"?>
<vector xmlns:android="http://schemas.android.com/apk/res/android"
    android:width="24dp"
    android:height="24dp"
    android:viewportWidth="24"
    android:viewportHeight="24">
    <path
        android:fillColor="#FFFFFFFF"
        android:pathData="M20,6h-4V4c0,-1.11 -0.89,-2 -2,-2h-4c-1.11,0 -2,0.89 -2,2v2H4c-1.11,0 -1.99,0.89 -1.99,2L2,19c0,1.11 0.89,2 2,2h16c1.11,0 2,-0.89 2,-2V8c0,-1.11 -0.89,-2 -2,-2zM14,6h-4V4h4v2z" />
</vector>
""",
}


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


def patch_drawables(drawable_dir: Path) -> int:
    drawable_dir.mkdir(parents=True, exist_ok=True)
    changed = 0
    for name, content in DRAWABLES.items():
        p = drawable_dir / name
        if p.exists() and p.read_text(encoding="utf-8").strip() == content.strip():
            print(f"  [OK - jo sovellettu] {name}")
            continue
        p.write_text(content, encoding="utf-8", newline="\n")
        print(f"  [PÄIVITETTY] {name}")
        changed += 1
    return changed


def patch_ui_style_helper(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    if "fun reasonCodeIconRes(" not in text:
        anchor = "    fun tintedIconDrawable("
        helper = """    fun reasonCodeIconRes(label: String, id: Int = 0): Int {
        val norm = label.trim().lowercase()
        return when {
            norm.contains("laps") || norm.contains("child") || norm.contains("hoitovapaa") -> R.drawable.ic_reason_child_sick
            norm.contains("sair") || norm.contains("sick") || norm.contains("lääk") || norm.contains("medic") || norm.contains("tervey") -> R.drawable.ic_reason_sick
            norm.contains("työasia") || norm.contains("työmatka") || norm.contains("koulut") || norm.contains("kokous") || norm.contains("etä") || norm.contains("business") || norm.contains("errand") || norm.contains("train") -> R.drawable.ic_reason_work_errand
            id == 0 || norm.contains("normaal") || norm.contains("normal") || norm.contains("perus") -> R.drawable.ic_nav_stamp
            else -> R.drawable.ic_nav_stamp
        }
    }

    fun tintedIconDrawable("""
        if anchor in text:
            text = text.replace(anchor, helper, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] UiStyleHelper.kt")
        return True
    print("  [OK - jo sovellettu] UiStyleHelper.kt")
    return False


def patch_native_stamp_view(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    # 1. editComment lighter background + borderHex
    old_edit_bg = "        editComment.background = UiStyleHelper.hairlineBg(context, cardAlt, 12f)"
    new_edit_bg = "        editComment.background = UiStyleHelper.hairlineBg(context, headerBtn, 12f, strokeHex = UiStyleHelper.borderHex(context))"
    if old_edit_bg in text:
        text = text.replace(old_edit_bg, new_edit_bg, 1)

    # 2. Reason code icon before text in btnOptionsToggle and btnReasonSelector
    old_toggle_icons = """        val mutedHex = UiStyleHelper.textMutedHex(context)
        val chevronColor = if (isOptionsExpanded) UiStyleHelper.accentHex(context) else mutedHex
        btnOptionsToggle.setCompoundDrawables(
            null,
            null,
            UiStyleHelper.tintedIconDrawable(context, R.drawable.ic_chevron_down, chevronColor, 18),
            null
        )
        btnReasonSelector.text = rcLabel
        btnReasonSelector.setCompoundDrawables(
            null,
            null,
            UiStyleHelper.tintedIconDrawable(context, R.drawable.ic_chevron_down, mutedHex, 18),
            null
        )"""

    new_toggle_icons = """        val mutedHex = UiStyleHelper.textMutedHex(context)
        val secondaryHex = UiStyleHelper.textSecondaryHex(context)
        val chevronColor = if (isOptionsExpanded) UiStyleHelper.accentHex(context) else mutedHex
        val rcIconRes = UiStyleHelper.reasonCodeIconRes(rcLabel, activeRc?.id ?: 0)
        btnOptionsToggle.compoundDrawablePadding = dp(8)
        btnOptionsToggle.setCompoundDrawables(
            UiStyleHelper.tintedIconDrawable(context, rcIconRes, secondaryHex, 16),
            null,
            UiStyleHelper.tintedIconDrawable(context, R.drawable.ic_chevron_down, chevronColor, 18),
            null
        )
        btnReasonSelector.text = rcLabel
        btnReasonSelector.compoundDrawablePadding = dp(8)
        btnReasonSelector.setCompoundDrawables(
            UiStyleHelper.tintedIconDrawable(context, rcIconRes, secondaryHex, 16),
            null,
            UiStyleHelper.tintedIconDrawable(context, R.drawable.ic_chevron_down, mutedHex, 18),
            null
        )"""

    if "UiStyleHelper.reasonCodeIconRes(rcLabel" not in text and old_toggle_icons in text:
        text = text.replace(old_toggle_icons, new_toggle_icons, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] NativeStampView.kt")
        return True
    print("  [OK - jo sovellettu] NativeStampView.kt")
    return False


def patch_native_stamp_form_sheet(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    # 1. Lighter background for all input/selector fields & option rows
    text = text.replace(
        "val altBg = UiStyleHelper.cardAltHex(context)",
        "val altBg = UiStyleHelper.headerCellHex(context)",
    )

    # 2. showReasonCodeDialog: border on unselected rows + icon instead of plain dot
    old_row_bg = """            background = if (isSelected) {
                UiStyleHelper.rippleHairlineBg(context, infoBg, 12f, strokeHex = infoBd)
            } else {
                UiStyleHelper.rippleHairlineBg(context, altBg, 12f, strokeHex = null)
            }"""
    new_row_bg = """            background = if (isSelected) {
                UiStyleHelper.rippleHairlineBg(context, infoBg, 12f, strokeHex = infoBd)
            } else {
                UiStyleHelper.rippleHairlineBg(context, altBg, 12f, strokeHex = UiStyleHelper.borderHex(context))
            }"""
    if old_row_bg in text:
        text = text.replace(old_row_bg, new_row_bg, 1)

    old_dot = """        val dot = View(context).apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(if (isSelected) accentColor else borderColor)
            }
        }
        row.addView(dot, LayoutParams(dp(10), dp(10)).apply { marginEnd = dp(12) })"""

    new_icon = """        val rcIconHex = if (isSelected) UiStyleHelper.accentHex(context) else UiStyleHelper.textMutedHex(context)
        val rcIconView = ImageView(context).apply {
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            setImageDrawable(
                UiStyleHelper.tintedIconDrawable(
                    context,
                    UiStyleHelper.reasonCodeIconRes(code.label, code.id),
                    rcIconHex,
                    18
                )
            )
        }
        row.addView(rcIconView, LayoutParams(dp(20), dp(20)).apply { marginEnd = dp(12) })"""

    if "val rcIconView = ImageView(context).apply" not in text and old_dot in text:
        text = text.replace(old_dot, new_icon, 1)

    # 3. Forgotten/edit stamp sheet: icon in btnRc & rcDialog rows
    old_refresh_rc = """        fun refreshRcButton() {
            val cur = reasonList.firstOrNull { it.id == selectedRcId } ?: reasonList.firstOrNull()
            if (cur != null) {
                selectedRcId = cur.id
                btnRc.text = cur.label.trim()
            }
        }"""

    new_refresh_rc = """        fun refreshRcButton() {
            val cur = reasonList.firstOrNull { it.id == selectedRcId } ?: reasonList.firstOrNull()
            if (cur != null) {
                selectedRcId = cur.id
                btnRc.text = cur.label.trim()
                btnRc.compoundDrawablePadding = dp(8)
                btnRc.setCompoundDrawables(
                    UiStyleHelper.tintedIconDrawable(
                        context,
                        UiStyleHelper.reasonCodeIconRes(cur.label, cur.id),
                        UiStyleHelper.textSecondaryHex(context),
                        16
                    ),
                    null,
                    UiStyleHelper.tintedIconDrawable(context, R.drawable.ic_chevron_down, UiStyleHelper.textMutedHex(context), 18),
                    null
                )
            }
        }"""

    if "UiStyleHelper.reasonCodeIconRes(cur.label, cur.id)" not in text and old_refresh_rc in text:
        text = text.replace(old_refresh_rc, new_refresh_rc, 1)

    old_rc_row = re.compile(
        r"""                    background = if \(active\) \{
                        UiStyleHelper\.rippleHairlineBg\(context, infoBg, 12f, strokeHex = infoBd\)
                    \} else \{
                        UiStyleHelper\.rippleHairlineBg\(context, altBg, 12f, strokeHex = null\)
                    \}"""
    )
    new_rc_row = """                    compoundDrawablePadding = dp(10)
                    setCompoundDrawables(
                        UiStyleHelper.tintedIconDrawable(
                            context,
                            UiStyleHelper.reasonCodeIconRes(code.label, code.id),
                            if (active) UiStyleHelper.accentHex(context) else UiStyleHelper.textMutedHex(context),
                            17
                        ),
                        null,
                        null,
                        null
                    )
                    background = if (active) {
                        UiStyleHelper.rippleHairlineBg(context, infoBg, 12f, strokeHex = infoBd)
                    } else {
                        UiStyleHelper.rippleHairlineBg(context, altBg, 12f, strokeHex = UiStyleHelper.borderHex(context))
                    }"""
    if "compoundDrawablePadding = dp(10)\n                    setCompoundDrawables(" not in text:
        text, _ = old_rc_row.subn(lambda _: new_rc_row, text, count=1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] NativeStampFormSheet.kt")
        return True
    print("  [OK - jo sovellettu] NativeStampFormSheet.kt")
    return False


def patch_native_requests_form_sheet(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    text = text.replace(
        "val altBg = UiStyleHelper.cardAltHex(context)",
        "val altBg = UiStyleHelper.headerCellHex(context)",
    )

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] NativeRequestsFormSheet.kt")
        return True
    print("  [OK - jo sovellettu] NativeRequestsFormSheet.kt")
    return False


def main() -> int:
    root = find_repo_root()
    if root is None:
        print("[VIRHE] Projektin juurihakemistoa ei löytynyt.")
        return 1

    pkg = root / "app/src/main/java/fi/numeron/vuorovahti"
    drawable_dir = root / "app/src/main/res/drawable"
    changed = patch_drawables(drawable_dir)

    for fname, fn in [
        ("UiStyleHelper.kt", patch_ui_style_helper),
        ("NativeStampView.kt", patch_native_stamp_view),
        ("NativeStampFormSheet.kt", patch_native_stamp_form_sheet),
        ("NativeRequestsFormSheet.kt", patch_native_requests_form_sheet),
    ]:
        p = pkg / fname
        if not p.exists():
            print(f"[VIRHE] Tiedostoa ei löytynyt: {fname}")
            return 1
        if fn(p):
            changed += 1

    print(f"\nValmis! Muokattuja kohteita: {changed}.")
    print("Huom: app/build.gradle.kts-versiota ei korotettu, koska build.yml hoitaa versionkorotuksen.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
