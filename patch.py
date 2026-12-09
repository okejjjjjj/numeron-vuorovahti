#!/usr/bin/env python3
# Numeron Vuorovahti - Bugikorjaukset ja teemayhtenäistäminen (patch.py)
#
# 1. NativeStampView.kt:
#    - Korjaa leimausnapin kuvakkeen värin UNSCHEDULED_IN-tilassa, jotta kuvake ei
#      katoa vaaleassa teemassa valkoisena harmaalle pohjalle.
# 2. NativeShiftsSearchSheet.kt:
#    - Lisää onAnimationCancel-suojauksen korkeusanimaatioon, jotta nopea välilehden
#      vaihto kesken siirtymän ei nollaa korkeutta ennenaikaisesti.
# 3. NativeShiftsGridRenderer.kt:
#    - Korvaa hyvitetyn sairausloman kovakoodatun tumman laatikon (#853232) vaaleassa
#      teemassa UiStyleHelper.negativeColors()-paletilla.
# 4. NativeStampShiftLogic.kt:
#    - Käyttää Sisään- ja Ulos-pillereissä keskitettyjä UiStyleHelper.positiveColors()
#      ja negativeColors() -värejä kovakoodattujen värien sijaan.
# 5. NativeRequestsView.kt:
#    - Päivittää FAB-painikkeen taustareunuksen ja varjon teemakohtaisesti
#      applyThemeColors()-metodissa (AMOLED-teemassa selkeämpi reunaviiva).
# 6. app/src/main/res/values/themes.xml:
#    - Muuttaa Theme.Vuorovahti.Splash -teeman periytymään Theme.AppCompat.Light.NoActionBar
#      -teemasta.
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

    old_icon = """        val punchIconRes = if (isOutNext) R.drawable.ic_notif_stamp_out else R.drawable.ic_notif_stamp_in
        val punchIconHex = if (isOutNext || completed == null) "#FFFFFF" else UiStyleHelper.textSecondaryHex(context)"""

    new_icon = """        val isUnscheduledIn = !isOutNext && completed == null &&
            !DemoModeHelper.isDemoEnabled(context) &&
            state.nextDirection.equals("IN", ignoreCase = true) &&
            !isClockInReadyWindow(state)
        val isNeutralPunchBtn = !isOutNext && (completed != null || isUnscheduledIn)
        val punchIconRes = if (isOutNext) R.drawable.ic_notif_stamp_out else R.drawable.ic_notif_stamp_in
        val punchIconHex = if (isNeutralPunchBtn) UiStyleHelper.textSecondaryHex(context) else "#FFFFFF\""""

    if "val isUnscheduledIn =" not in text and old_icon in text:
        text = text.replace(old_icon, new_icon, 1)

    old_branch = '} else if (!DemoModeHelper.isDemoEnabled(context) && state.nextDirection.equals("IN", ignoreCase = true) && !isClockInReadyWindow(state)) {'
    new_branch = '} else if (isUnscheduledIn) {'
    if old_branch in text:
        text = text.replace(old_branch, new_branch, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] NativeStampView.kt")
        return True
    print("  [OK - jo sovellettu] NativeStampView.kt")
    return False


def patch_search_sheet(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    old_listener = """                        addListener(object : android.animation.AnimatorListenerAdapter() {
                            override fun onAnimationEnd(animation: android.animation.Animator) {
                                resultsScroll.layoutParams = resultsScroll.layoutParams.apply {
                                    height = LayoutParams.WRAP_CONTENT
                                }
                                resultsScroll.requestLayout()
                            }
                        })"""

    new_listener = """                        var animCancelled = false
                        addListener(object : android.animation.AnimatorListenerAdapter() {
                            override fun onAnimationCancel(animation: android.animation.Animator) {
                                animCancelled = true
                            }
                            override fun onAnimationEnd(animation: android.animation.Animator) {
                                if (!animCancelled) {
                                    resultsScroll.layoutParams = resultsScroll.layoutParams.apply {
                                        height = LayoutParams.WRAP_CONTENT
                                    }
                                    resultsScroll.requestLayout()
                                }
                            }
                        })"""

    if "var animCancelled = false" not in text and old_listener in text:
        text = text.replace(old_listener, new_listener, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] NativeShiftsSearchSheet.kt")
        return True
    print("  [OK - jo sovellettu] NativeShiftsSearchSheet.kt")
    return False


def patch_grid_renderer(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    old_sick = """                    val sickBox = LinearLayout(context).apply {
                        orientation = VERTICAL
                        gravity = Gravity.CENTER
                        background = UiStyleHelper.hairlineBg(context, "#853232", 6f, "#66F87171")
                        setPadding(dp(2), dp(3), dp(2), dp(3))
                        alpha = contentAlpha
                    }
                    sickBox.addView(
                        TextView(context).apply {
                            text = "${dayBalance.plannedStartText}\\n${dayBalance.plannedEndText}"
                            setTextColor(Color.WHITE)
                            UiStyleHelper.applyCappedTextSize(this, 9.5f)
                            setTypeface(typeface, Typeface.BOLD)
                            gravity = Gravity.CENTER
                            maxLines = 2
                            includeFontPadding = false
                            UiStyleHelper.applyTabularNums(this)
                        },
                        LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT)
                    )
                    sickBox.addView(
                        TextView(context).apply {
                            text = DemoModeHelper.str(context, R.string.ui_12b7fd53)
                            setTextColor(sickSubTextColor)"""

    new_sick = """                    val isLightSick = UiStyleHelper.isLight(context)
                    val (negBg, negBd, negFg) = UiStyleHelper.negativeColors(context)
                    val sickMainColor = if (isLightSick) UiStyleHelper.parseColorCached(negFg) else Color.WHITE
                    val sickLabelColor = if (isLightSick) sickMainColor else sickSubTextColor
                    val sickBox = LinearLayout(context).apply {
                        orientation = VERTICAL
                        gravity = Gravity.CENTER
                        background = if (isLightSick) {
                            UiStyleHelper.hairlineBg(context, negBg, 6f, negBd)
                        } else {
                            UiStyleHelper.hairlineBg(context, "#853232", 6f, "#66F87171")
                        }
                        setPadding(dp(2), dp(3), dp(2), dp(3))
                        alpha = contentAlpha
                    }
                    sickBox.addView(
                        TextView(context).apply {
                            text = "${dayBalance.plannedStartText}\\n${dayBalance.plannedEndText}"
                            setTextColor(sickMainColor)
                            UiStyleHelper.applyCappedTextSize(this, 9.5f)
                            setTypeface(typeface, Typeface.BOLD)
                            gravity = Gravity.CENTER
                            maxLines = 2
                            includeFontPadding = false
                            UiStyleHelper.applyTabularNums(this)
                        },
                        LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT)
                    )
                    sickBox.addView(
                        TextView(context).apply {
                            text = DemoModeHelper.str(context, R.string.ui_12b7fd53)
                            setTextColor(sickLabelColor)"""

    if "val isLightSick = UiStyleHelper.isLight(context)" not in text and old_sick in text:
        text = text.replace(old_sick, new_sick, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] NativeShiftsGridRenderer.kt")
        return True
    print("  [OK - jo sovellettu] NativeShiftsGridRenderer.kt")
    return False


def patch_stamp_shift_logic(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    old_badge_colors = """        val isLight = UiStyleHelper.isLight(context)
        val badgeBg = if (row.isIn) {
            if (isLight) "#DCFCE7" else "#15382B"
        } else {
            if (isLight) "#FEE2E2" else "#3B1B22"
        }
        val badgeBorder = if (row.isIn) {
            if (isLight) "#4ADE80" else "#34D399"
        } else {
            if (isLight) "#F87171" else "#F87171"
        }
        val badgeFgHex = if (row.isIn) posColors.third else negColors.third
        val badgeFgColor = if (row.isIn) posFgColor else negFgColor"""

    new_badge_colors = """        val (badgeBg, badgeBorder, badgeFgHex) = if (row.isIn) posColors else negColors
        val badgeFgColor = if (row.isIn) posFgColor else negFgColor"""

    if old_badge_colors in text:
        text = text.replace(old_badge_colors, new_badge_colors, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] NativeStampShiftLogic.kt")
        return True
    print("  [OK - jo sovellettu] NativeStampShiftLogic.kt")
    return False


def patch_requests_view(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    old_theme_anchor = """        btnRefresh.background = UiStyleHelper.rippleHairlineBg(context, headerBtn, 99f, strokeHex = null)
        updateSearchButtonStyle()"""

    new_theme_block = """        btnRefresh.background = UiStyleHelper.rippleHairlineBg(context, headerBtn, 99f, strokeHex = null)
        val isAmoled = UiStyleHelper.isAmoled(context)
        val isLight = UiStyleHelper.isLight(context)
        val fabStrokeHex = if (isAmoled) "#55FFFFFF" else "#26FFFFFF"
        btnAdd.background = UiStyleHelper.rippleGradientRoundedBg(
            context = context,
            startHex = "#259CE8",
            endHex = "#1368A3",
            radiusDp = 99f,
            strokeHex = fabStrokeHex
        )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            btnAdd.outlineSpotShadowColor = UiStyleHelper.parseColorCached(
                if (isLight) "#990284C7" else "#CC0284C7"
            )
            btnAdd.outlineAmbientShadowColor = UiStyleHelper.parseColorCached(
                if (isLight) "#550284C7" else "#660284C7"
            )
        }
        updateSearchButtonStyle()"""

    if "val fabStrokeHex = if (isAmoled)" not in text and old_theme_anchor in text:
        text = text.replace(old_theme_anchor, new_theme_block, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] NativeRequestsView.kt")
        return True
    print("  [OK - jo sovellettu] NativeRequestsView.kt")
    return False


def patch_themes_xml(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    old_splash = '<style name="Theme.Vuorovahti.Splash" parent="Theme.AppCompat.NoActionBar">'
    new_splash = '<style name="Theme.Vuorovahti.Splash" parent="Theme.AppCompat.Light.NoActionBar">'
    if old_splash in text:
        text = text.replace(old_splash, new_splash, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] values/themes.xml")
        return True
    print("  [OK - jo sovellettu] values/themes.xml")
    return False


def main() -> int:
    root = find_repo_root()
    if root is None:
        print("[VIRHE] Projektin juurihakemistoa ei löytynyt.")
        return 1

    pkg = root / "app/src/main/java/fi/numeron/vuorovahti"
    themes_xml = root / "app/src/main/res/values/themes.xml"

    changed = 0
    for fname, fn in [
        ("NativeStampView.kt", patch_native_stamp_view),
        ("NativeShiftsSearchSheet.kt", patch_search_sheet),
        ("NativeShiftsGridRenderer.kt", patch_grid_renderer),
        ("NativeStampShiftLogic.kt", patch_stamp_shift_logic),
        ("NativeRequestsView.kt", patch_requests_view),
    ]:
        p = pkg / fname
        if not p.exists():
            print(f"[VIRHE] Tiedostoa ei löytynyt: {fname}")
            return 1
        if fn(p):
            changed += 1

    if not themes_xml.exists():
        print("[VIRHE] Tiedostoa ei löytynyt: values/themes.xml")
        return 1
    if patch_themes_xml(themes_xml):
        changed += 1

    print(f"\nValmis! Muokattuja tiedostoja: {changed}.")
    print("Huom: app/build.gradle.kts-versiota ei korotettu, koska build.yml hoitaa versionkorotuksen.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
