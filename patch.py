#!/usr/bin/env python3
# Numeron Vuorovahti - Etusivun napin alkutila, värihäivytykset, splash-häivytys & varoitusten siivous (patch.py)
#
# 1. NativeStampView.kt:
#    - Alustaa leimausnapin (btnPunch) neutraalilla harmaalla/passiivisella taustalla vihreän sijaan,
#      jolloin käynnistyksessä ei enää vilahda vihreä nappi vapaapäivänä
#    - Tallentaa alkutilan lastPunchVisualMode/lastPunchColors-kenttiin ja animoi sekä taustan että
#      tekstin värimuutoksen (260 ms) pehmeästi harmaasta vihreäksi/punaiseksi (ohittaa turhan
#      animaation jos alkutila ja lopputila ovat samanväriset)
# 2. NativeStampFormSheet.kt:
#    - Animoi leimauslomakkeen otsikon ja Tallenna-napin värimuutoksen (vihreä <-> punainen, 200 ms)
#      suuntaa vaihtaessa (Sisään / Ulos)
#    - Siivoaa käyttämättömän btnBg-muuttujan ja tarpeettoman safe call -varoituksen
# 3. NativeRequestsFormSheet.kt:
#    - Siivoaa käyttämättömän btnBg-muuttujan (kääntäjän varoitus pois)
# 4. MainActivity.kt:
#    - Lisää nopean splash screen -häivytyksen käynnistykseen:
#      Android 12+ (API 31+): splashScreen.setOnExitAnimationListener (180 ms fade-out)
#      Android 8–11: juurinäkymän pehmeä fade-in (160 ms) ensikäynnistyksessä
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


def ensure_imports(text: str, imports: list[str]) -> str:
    missing = [imp for imp in imports if f"import {imp}" not in text]
    if not missing:
        return text
    lines = text.splitlines()
    last_imp_idx = -1
    for idx, line in enumerate(lines):
        if line.startswith("import "):
            last_imp_idx = idx
    if last_imp_idx >= 0:
        ins = [f"import {imp}" for imp in missing]
        lines = lines[: last_imp_idx + 1] + ins + lines[last_imp_idx + 1 :]
        return "\n".join(lines) + ("\n" if text.endswith("\n") else "")
    return text


# 1. NativeStampView.kt
def patch_native_stamp_view(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    old_init_btn = """        btnPunch = Button(context).apply {
            isAllCaps = false
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 17f)
            setTypeface(null, Typeface.BOLD)
            background = UiStyleHelper.rippleGradientRoundedBg(context, "#16A34A", "#15803D", 12f)
            setPadding(dp(14), dp(15), dp(14), dp(15))
            minHeight = dp(56)
            minimumHeight = dp(56)
            UiStyleHelper.attachPressScale(this)
            setOnClickListener { handlePunchClick() }
        }"""

    new_init_btn = """        val initNeutralHex = UiStyleHelper.headerCellHex(context)
        val initBorderHex = UiStyleHelper.borderHex(context)
        val initNeutralColor = UiStyleHelper.parseColorCached(initNeutralHex)
        btnPunch = Button(context).apply {
            isAllCaps = false
            isEnabled = false
            setTextColor(UiStyleHelper.parseColorCached(UiStyleHelper.textSecondaryHex(context)))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 17f)
            setTypeface(null, Typeface.BOLD)
            background = UiStyleHelper.hairlineBg(context, initNeutralHex, 12f, initBorderHex)
            setPadding(dp(14), dp(15), dp(14), dp(15))
            minHeight = dp(56)
            minimumHeight = dp(56)
            UiStyleHelper.attachPressScale(this)
            setOnClickListener { handlePunchClick() }
        }
        lastPunchVisualMode = "INIT"
        lastPunchColors = initNeutralColor to initNeutralColor"""

    if old_init_btn in text:
        text = text.replace(old_init_btn, new_init_btn, 1)

    old_apply_style = """        btnPunch.setTextColor(textColor)
        val prevMode = lastPunchVisualMode
        val prevColors = lastPunchColors
        lastPunchVisualMode = mode
        lastPunchColors = startColor to endColor
        punchColorAnimator?.cancel()
        punchColorAnimator = null

        if (prevMode != null && prevMode != mode && prevColors != null && isAttachedToWindow) {
            val radiusPx = UiStyleHelper.dpF(context, 12f)
            val strokeCol = strokeHex?.takeIf { it.isNotEmpty() }?.let { UiStyleHelper.parseColorCached(it) }
            val animGrad = GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(prevColors.first, prevColors.second)
            ).apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = radiusPx
                if (strokeCol != null) setStroke(1, strokeCol)
            }
            val mask = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = radiusPx
                setColor(Color.WHITE)
            }
            btnPunch.background = RippleDrawable(ColorStateList.valueOf(UiStyleHelper.parseColorCached(rippleHex)), animGrad, mask)

            var cancelled = false
            punchColorAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
                duration = 260L
                interpolator = DecelerateInterpolator()
                addUpdateListener { va ->
                    val f = va.animatedFraction
                    animGrad.colors = intArrayOf(
                        ColorUtils.blendARGB(prevColors.first, startColor, f),
                        ColorUtils.blendARGB(prevColors.second, endColor, f)
                    )
                }
                addListener(object : AnimatorListenerAdapter() {
                    override fun onAnimationCancel(animation: Animator) {
                        cancelled = true
                    }
                    override fun onAnimationEnd(animation: Animator) {
                        punchColorAnimator = null
                        if (!cancelled) {
                            btnPunch.background = finalDrawable
                        }
                    }
                })
                start()
            }
        } else {
            btnPunch.background = finalDrawable
        }"""

    new_apply_style = """        val prevTextColor = btnPunch.currentTextColor
        val prevMode = lastPunchVisualMode
        val prevColors = lastPunchColors
        lastPunchVisualMode = mode
        lastPunchColors = startColor to endColor
        punchColorAnimator?.cancel()
        punchColorAnimator = null

        val colorsDiffer = prevColors != null && (prevColors.first != startColor || prevColors.second != endColor)
        if (prevMode != null && prevMode != mode && colorsDiffer && isAttachedToWindow) {
            val radiusPx = UiStyleHelper.dpF(context, 12f)
            val strokeCol = strokeHex?.takeIf { it.isNotEmpty() }?.let { UiStyleHelper.parseColorCached(it) }
            val animGrad = GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(prevColors.first, prevColors.second)
            ).apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = radiusPx
                if (strokeCol != null) setStroke(1, strokeCol)
            }
            val mask = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = radiusPx
                setColor(Color.WHITE)
            }
            btnPunch.background = RippleDrawable(ColorStateList.valueOf(UiStyleHelper.parseColorCached(rippleHex)), animGrad, mask)

            var cancelled = false
            punchColorAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
                duration = 260L
                interpolator = DecelerateInterpolator()
                addUpdateListener { va ->
                    val f = va.animatedFraction
                    animGrad.colors = intArrayOf(
                        ColorUtils.blendARGB(prevColors.first, startColor, f),
                        ColorUtils.blendARGB(prevColors.second, endColor, f)
                    )
                    if (prevTextColor != textColor) {
                        btnPunch.setTextColor(ColorUtils.blendARGB(prevTextColor, textColor, f))
                    }
                }
                addListener(object : AnimatorListenerAdapter() {
                    override fun onAnimationCancel(animation: Animator) {
                        cancelled = true
                    }
                    override fun onAnimationEnd(animation: Animator) {
                        punchColorAnimator = null
                        if (!cancelled) {
                            btnPunch.setTextColor(textColor)
                            btnPunch.background = finalDrawable
                        }
                    }
                })
                start()
            }
        } else {
            btnPunch.setTextColor(textColor)
            btnPunch.background = finalDrawable
        }"""

    if old_apply_style in text:
        text = text.replace(old_apply_style, new_apply_style, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] NativeStampView.kt: neutraali alkutila & animoitu tausta+tekstiväri")
        return True
    print("  [OK - jo sovellettu] NativeStampView.kt")
    return False


# 2. NativeStampFormSheet.kt
def patch_stamp_form_sheet(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    text = ensure_imports(
        text,
        [
            "android.animation.Animator",
            "android.animation.AnimatorListenerAdapter",
            "android.animation.ValueAnimator",
            "android.graphics.drawable.RippleDrawable",
            "android.view.animation.DecelerateInterpolator",
            "androidx.core.graphics.ColorUtils",
        ],
    )

    unused_btn_bg = "    val btnBg = UiStyleHelper.headerCellHex(context)\n"
    if unused_btn_bg in text and text.count("btnBg") == 1:
        text = text.replace(unused_btn_bg, "", 1)

    old_dismiss = """    var activeStampSheetJob: Job? = null
    var silentRefreshJob: Job? = null
    var reasonCodesJob: Job? = null
    dialog.setOnDismissListener {
        activeStampSheetJob?.cancel()
        activeStampSheetJob = null
        silentRefreshJob?.cancel()
        silentRefreshJob = null
        reasonCodesJob?.cancel()
        reasonCodesJob = null
    }"""

    new_dismiss = """    var activeStampSheetJob: Job? = null
    var silentRefreshJob: Job? = null
    var reasonCodesJob: Job? = null
    var dirAccentAnimator: ValueAnimator? = null
    dialog.setOnDismissListener {
        dirAccentAnimator?.cancel()
        dirAccentAnimator = null
        activeStampSheetJob?.cancel()
        activeStampSheetJob = null
        silentRefreshJob?.cancel()
        silentRefreshJob = null
        reasonCodesJob?.cancel()
        reasonCodesJob = null
    }"""

    if "var dirAccentAnimator:" not in text and old_dismiss in text:
        text = text.replace(old_dismiss, new_dismiss, 1)

    old_dir_clicks = """        var updateDirAccent: (() -> Unit)? = null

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

    new_dir_clicks = """        var updateDirAccent: ((Boolean) -> Unit)? = null

        btnDirIn.setOnClickListener {
            if (selectedDir != "IN") {
                UiStyleHelper.performTickHaptic(it)
                selectedDir = "IN"
                dirBar.selectIndex(0, animate = true)
                updateDirAccent?.invoke(true)
                reloadReasonCodesForCurrentSelection()
            }
        }
        btnDirOut.setOnClickListener {
            if (selectedDir != "OUT") {
                UiStyleHelper.performTickHaptic(it)
                selectedDir = "OUT"
                dirBar.selectIndex(1, animate = true)
                updateDirAccent?.invoke(true)
                reloadReasonCodesForCurrentSelection()
            }
        }"""

    if old_dir_clicks in text:
        text = text.replace(old_dir_clicks, new_dir_clicks, 1)

    old_accent_impl = """        updateDirAccent = {
            val isOut = selectedDir.equals("OUT", ignoreCase = true)
            stampTitleTv.setTextColor(if (isOut) redAccentColor else greenAccentColor)
            btnSaveSheet.background = if (isOut) {
                UiStyleHelper.rippleGradientRoundedBg(context, "#DC2626", "#B91C1C", 12f)
            } else {
                UiStyleHelper.rippleGradientRoundedBg(context, "#16A34A", "#15803D", 12f)
            }
        }
        updateDirAccent?.invoke()"""

    new_accent_impl = """        var lastDirOut: Boolean? = null
        val applyDirAccent: (Boolean) -> Unit = { animate ->
            val isOut = selectedDir.equals("OUT", ignoreCase = true)
            val prevOut = lastDirOut
            lastDirOut = isOut

            val targetTitleCol = if (isOut) redAccentColor else greenAccentColor
            val targetStartCol = UiStyleHelper.parseColorCached(if (isOut) "#DC2626" else "#16A34A")
            val targetEndCol = UiStyleHelper.parseColorCached(if (isOut) "#B91C1C" else "#15803D")
            val finalSaveBg = if (isOut) {
                UiStyleHelper.rippleGradientRoundedBg(context, "#DC2626", "#B91C1C", 12f)
            } else {
                UiStyleHelper.rippleGradientRoundedBg(context, "#16A34A", "#15803D", 12f)
            }

            dirAccentAnimator?.cancel()
            dirAccentAnimator = null

            if (animate && prevOut != null && prevOut != isOut) {
                val fromTitleCol = stampTitleTv.currentTextColor
                val fromStartCol = UiStyleHelper.parseColorCached(if (prevOut) "#DC2626" else "#16A34A")
                val fromEndCol = UiStyleHelper.parseColorCached(if (prevOut) "#B91C1C" else "#15803D")
                val radiusPx = UiStyleHelper.dpF(context, 12f)
                val animGrad = GradientDrawable(
                    GradientDrawable.Orientation.TOP_BOTTOM,
                    intArrayOf(fromStartCol, fromEndCol)
                ).apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = radiusPx
                }
                val mask = GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = radiusPx
                    setColor(Color.WHITE)
                }
                btnSaveSheet.background = RippleDrawable(
                    ColorStateList.valueOf(UiStyleHelper.parseColorCached("#44FFFFFF")),
                    animGrad,
                    mask
                )
                var cancelled = false
                dirAccentAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
                    duration = 200L
                    interpolator = DecelerateInterpolator()
                    addUpdateListener { va ->
                        val f = va.animatedFraction
                        stampTitleTv.setTextColor(ColorUtils.blendARGB(fromTitleCol, targetTitleCol, f))
                        animGrad.colors = intArrayOf(
                            ColorUtils.blendARGB(fromStartCol, targetStartCol, f),
                            ColorUtils.blendARGB(fromEndCol, targetEndCol, f)
                        )
                    }
                    addListener(object : AnimatorListenerAdapter() {
                        override fun onAnimationCancel(animation: Animator) {
                            cancelled = true
                        }
                        override fun onAnimationEnd(animation: Animator) {
                            dirAccentAnimator = null
                            if (!cancelled) {
                                stampTitleTv.setTextColor(targetTitleCol)
                                btnSaveSheet.background = finalSaveBg
                            }
                        }
                    })
                    start()
                }
            } else {
                stampTitleTv.setTextColor(targetTitleCol)
                btnSaveSheet.background = finalSaveBg
            }
        }
        updateDirAccent = applyDirAccent
        applyDirAccent(false)"""

    if old_accent_impl in text:
        text = text.replace(old_accent_impl, new_accent_impl, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] NativeStampFormSheet.kt: animoitu suuntaväri (200 ms) & varoitusten siivous")
        return True
    print("  [OK - jo sovellettu] NativeStampFormSheet.kt")
    return False


# 3. NativeRequestsFormSheet.kt
def patch_requests_form_sheet(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    unused_btn_bg = "    val btnBg = UiStyleHelper.headerCellHex(context)\n"
    if unused_btn_bg in text and text.count("btnBg") == 1:
        text = text.replace(unused_btn_bg, "", 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] NativeRequestsFormSheet.kt: poistettu käyttämätön btnBg")
        return True
    print("  [OK - jo sovellettu] NativeRequestsFormSheet.kt")
    return False


# 4. MainActivity.kt
def patch_main_activity(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    text = ensure_imports(text, ["android.view.animation.DecelerateInterpolator"])

    old_oncreate = """        super.onCreate(savedInstanceState)
        savedInstanceState?.getString("current_tab")?.let { savedName ->"""

    new_oncreate = """        super.onCreate(savedInstanceState)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            splashScreen.setOnExitAnimationListener { splashScreenView ->
                splashScreenView.animate()
                    .alpha(0f)
                    .setDuration(180L)
                    .setInterpolator(DecelerateInterpolator())
                    .withEndAction { splashScreenView.remove() }
                    .start()
            }
        }
        savedInstanceState?.getString("current_tab")?.let { savedName ->"""

    if "setOnExitAnimationListener" not in text and old_oncreate in text:
        text = text.replace(old_oncreate, new_oncreate, 1)

    old_root_end = """        handleIncomingIntent(intent)
        handleNavigationExtras(intent, isInitialLaunch = true)"""

    new_root_end = """        handleIncomingIntent(intent)
        handleNavigationExtras(intent, isInitialLaunch = true)
        if (savedInstanceState == null && Build.VERSION.SDK_INT < Build.VERSION_CODES.S) {
            activityRootView?.let { root ->
                root.alpha = 0f
                root.animate()
                    .alpha(1f)
                    .setDuration(160L)
                    .setInterpolator(DecelerateInterpolator())
                    .start()
            }
        }"""

    if "root.alpha = 0f" not in text and old_root_end in text:
        text = text.replace(old_root_end, new_root_end, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] MainActivity.kt: splash screenin nopea häivytys (180 ms / 160 ms)")
        return True
    print("  [OK - jo sovellettu] MainActivity.kt")
    return False


def main() -> int:
    root = find_repo_root()
    if root is None:
        print("[VIRHE] Projektin juurihakemistoa ei löytynyt.")
        return 1

    pkg = root / "app/src/main/java/fi/numeron/vuorovahti"
    changed = 0

    for fname, fn in [
        ("NativeStampView.kt", patch_native_stamp_view),
        ("NativeStampFormSheet.kt", patch_stamp_form_sheet),
        ("NativeRequestsFormSheet.kt", patch_requests_form_sheet),
        ("MainActivity.kt", patch_main_activity),
    ]:
        p = pkg / fname
        if not p.exists():
            print(f"[VIRHE] Tiedostoa ei löytynyt: {fname}")
            return 1
        if fn(p):
            changed += 1

    print(f"\nValmis! Muokattuja tiedostoja: {changed}.")
    print("Huom: app/build.gradle.kts-versiota ei korotettu, koska build.yml hoitaa versionkorotuksen.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
