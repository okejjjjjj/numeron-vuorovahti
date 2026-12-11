#!/usr/bin/env python3
# Numeron Vuorovahti - Hillitty jakson saldo työpisteen riville oikeaan reunaan (patch.py)
#
# 1. NativeStampView.kt:
#    - Siirtää `txtPeriodBalance`-näkymän pois erillisestä korostetusta laatikosta edistymispalkin
#      alta samalle vaakariville `txtShiftWorkplace`-työpisteen kanssa oikeaan reunaan.
#    - Näyttää saldon tiiviinä, hillittynä tekstinä muodossa "Saldo +5 min" / "Saldo −10 min"
#      (`R.string.grid_balance_short`) ilman taustapilleriä tai kehystä, hyödyntäen
#      `UiStyleHelper.positiveTextHex` / `negativeTextHex` -värejä.
#    - Päivittää `hasRightMeta`-ehdon sekä `applyThemeColors()`-teemapäivityksen.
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

    if "val workplaceRow = LinearLayout(context).apply {" in text and "R.string.grid_balance_short" in text:
        print("  [OK - jo sovellettu] NativeStampView.kt")
        return False

    # 1. Siirrä txtPeriodBalance työpisteen kanssa samalle riville oikeaan reunaan
    old_meta = """        txtShiftWorkplace = TextView(context).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
            setTypeface(typeface, Typeface.BOLD)
            maxLines = 2
        }
        shiftMetaCol.addView(txtShiftWorkplace, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))"""

    new_meta = """        val workplaceRow = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL or Gravity.END
        }
        txtShiftWorkplace = TextView(context).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
            setTypeface(typeface, Typeface.BOLD)
            maxLines = 2
        }
        workplaceRow.addView(txtShiftWorkplace, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))

        txtPeriodBalance = TextView(context).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setTypeface(typeface, Typeface.BOLD)
            maxLines = 1
            gravity = Gravity.END
            visibility = View.GONE
            UiStyleHelper.applyTabularNums(this)
        }
        workplaceRow.addView(
            txtPeriodBalance,
            LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply {
                marginStart = dp(8)
            }
        )
        shiftMetaCol.addView(workplaceRow, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))"""

    if old_meta not in text:
        print("  [VIRHE] txtShiftWorkplace-ankkuria ei löytynyt: NativeStampView.kt")
        return False
    text = text.replace(old_meta, new_meta, 1)

    # 2. Poista vanha erillinen txtPeriodBalance-laatikko edistymispalkin alta
    old_bottom_bal = """
        txtPeriodBalance = TextView(context).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            setTypeface(typeface, Typeface.BOLD)
            setPadding(dp(12), dp(8), dp(12), dp(8))
            visibility = View.GONE
            UiStyleHelper.applyTabularNums(this)
        }
        todayCard.addView(
            txtPeriodBalance,
            LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(10)
            }
        )
"""
    if old_bottom_bal not in text:
        print("  [VIRHE] Vanhaa txtPeriodBalance-laatikkoa ei löytynyt: NativeStampView.kt")
        return False
    text = text.replace(old_bottom_bal, "", 1)

    # 3. Päivitä applyThemeColors päivittämään myös saldotekstin väri
    old_theme_line = "        txtShiftWorkplace.setTextColor(accentColor)\n"
    new_theme_line = "        txtShiftWorkplace.setTextColor(accentColor)\n        updatePeriodBalanceBanner()\n"
    if old_theme_line in text and new_theme_line not in text:
        text = text.replace(old_theme_line, new_theme_line, 1)

    # 4. Päivitä updatePeriodBalanceBanner hillityksi "Saldo +X min" -tekstiksi ilman laatikkoa
    old_banner_fn = """    private fun updatePeriodBalanceBanner() {
        val en = DemoModeHelper.isEnglish(context)
        val bal = cachedPeriodBalance
        if (!PeriodBalanceManager.isEnabled(context) ||
            DemoModeHelper.isDemoEnabled(context) ||
            bal == null ||
            bal.diffMinutes == 0
        ) {
            txtPeriodBalance.visibility = View.GONE
            return
        }
        val rangeStr = "${bal.periodStart.format(FMT_SHORT_DATE)}–${bal.periodEnd.format(FMT_SHORT_DATE)}"
        val diffStr = PeriodBalanceManager.formatSignedExact(context, bal.diffMinutes)
        val planH = PeriodBalanceManager.formatHoursDecimal(bal.plannedMinutes, en)
        val effH = PeriodBalanceManager.formatHoursDecimal(bal.effectiveMinutes, en)
        val prefix = DemoModeHelper.str(context, R.string.ui_83c99d11)
        txtPeriodBalance.text = "$prefix ($rangeStr): $diffStr  ($planH → $effH h)"

        val (bgH, bdH, fgH) = if (bal.diffMinutes > 0) {
            UiStyleHelper.positiveColors(context)
        } else {
            UiStyleHelper.negativeColors(context)
        }
        txtPeriodBalance.setTextColor(UiStyleHelper.parseColorCached(fgH))
        txtPeriodBalance.background = UiStyleHelper.hairlineBg(context, bgH, 12f, bdH)
        txtPeriodBalance.visibility = View.VISIBLE
    }"""

    new_banner_fn = """    private fun updatePeriodBalanceBanner() {
        val bal = cachedPeriodBalance
        if (!PeriodBalanceManager.isEnabled(context) ||
            DemoModeHelper.isDemoEnabled(context) ||
            bal == null ||
            bal.diffMinutes == 0
        ) {
            txtPeriodBalance.visibility = View.GONE
            return
        }
        val diffStr = PeriodBalanceManager.formatSignedExact(context, bal.diffMinutes)
        txtPeriodBalance.text = DemoModeHelper.str(context, R.string.grid_balance_short, diffStr)
        val fgHex = if (bal.diffMinutes > 0) {
            UiStyleHelper.positiveTextHex(context)
        } else {
            UiStyleHelper.negativeTextHex(context)
        }
        txtPeriodBalance.setTextColor(UiStyleHelper.parseColorCached(fgHex))
        txtPeriodBalance.alpha = 0.88f
        txtPeriodBalance.visibility = View.VISIBLE
    }"""

    if old_banner_fn not in text:
        print("  [VIRHE] updatePeriodBalanceBanner-metodia ei löytynyt: NativeStampView.kt")
        return False
    text = text.replace(old_banner_fn, new_banner_fn, 1)

    # 5. Huomioi txtPeriodBalance oikean puolen metassa
    old_meta_vis = "        val hasRightMeta = txtShiftWorkplace.visibility == View.VISIBLE || txtShiftDetails.visibility == View.VISIBLE"
    new_meta_vis = "        val hasRightMeta = txtShiftWorkplace.visibility == View.VISIBLE || txtShiftDetails.visibility == View.VISIBLE || txtPeriodBalance.visibility == View.VISIBLE"
    if old_meta_vis in text:
        text = text.replace(old_meta_vis, new_meta_vis, 1)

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
