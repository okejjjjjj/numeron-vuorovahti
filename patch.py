#!/usr/bin/env python3
# Numeron Vuorovahti - Leimauslomakkeen kortin reunan ja Sisään/Ulos-valitsimen dynaaminen suuntaväri (patch.py)
#
# 1. UiStyleHelper.kt:
#    - CornerAccentDrawable: lisää updateAccentRgb(accentRgb: Int) -metodin reunan värin
#      dynaamiseen päivittämiseen ja animoimiseen
#    - Lisää updateBottomSheetAccentColor(dialog: Dialog, accentRgb: Int) -apumetodin
#    - SlidingSegmentBar: lisää setIndicatorColors(startColor: Int, endColor: Int) -metodin
#      valitsinpillerin liukuvärin päivittämiseen
# 2. NativeStampFormSheet.kt:
#    - Kytkee kortin yläreunan (updateBottomSheetAccentColor) ja Sisään/Ulos-valitsimen
#      (dirBar.setIndicatorColors) samaan 200 ms vihreä <-> punainen -häivytykseen otsikon
#      ja Tallenna-painikkeen kanssa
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


# 1. UiStyleHelper.kt
def patch_ui_style_helper(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    old_corner = """        private val solidColor = Color.argb(
            alphaInt.coerceIn(0, 255),
            Color.red(accentRgb),
            Color.green(accentRgb),
            Color.blue(accentRgb)
        )
        private val transparentColor = Color.argb(
            0,
            Color.red(accentRgb),
            Color.green(accentRgb),
            Color.blue(accentRgb)
        )"""

    new_corner = """        private val alphaClamped = alphaInt.coerceIn(0, 255)
        private var solidColor = Color.argb(
            alphaClamped,
            Color.red(accentRgb),
            Color.green(accentRgb),
            Color.blue(accentRgb)
        )
        private var transparentColor = Color.argb(
            0,
            Color.red(accentRgb),
            Color.green(accentRgb),
            Color.blue(accentRgb)
        )

        fun updateAccentRgb(newAccentRgb: Int) {
            solidColor = Color.argb(
                alphaClamped,
                Color.red(newAccentRgb),
                Color.green(newAccentRgb),
                Color.blue(newAccentRgb)
            )
            transparentColor = Color.argb(
                0,
                Color.red(newAccentRgb),
                Color.green(newAccentRgb),
                Color.blue(newAccentRgb)
            )
            if (!bounds.isEmpty) {
                onBoundsChange(bounds)
            }
            invalidateSelf()
        }"""

    if "fun updateAccentRgb(" not in text and old_corner in text:
        text = text.replace(old_corner, new_corner, 1)

    old_seg = """        fun applyTheme(fillHex: String) {
            background = hairlineBg(context, fillHex, 12f)
            updateButtonTextStyles()
        }"""

    new_seg = """        fun applyTheme(fillHex: String) {
            background = hairlineBg(context, fillHex, 12f)
            updateButtonTextStyles()
        }

        fun setIndicatorColors(startColor: Int, endColor: Int) {
            val bg = indicatorView.background
            if (bg is GradientDrawable) {
                bg.mutate()
                bg.colors = intArrayOf(startColor, endColor)
            } else {
                indicatorView.background = GradientDrawable(
                    GradientDrawable.Orientation.TOP_BOTTOM,
                    intArrayOf(startColor, endColor)
                ).apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = dpF(context, 9f)
                }
            }
        }"""

    if "fun setIndicatorColors(" not in text and old_seg in text:
        text = text.replace(old_seg, new_seg, 1)

    old_sheet_fn = """    fun createBottomSheetDialog("""
    new_sheet_fn = """    fun updateBottomSheetAccentColor(dialog: Dialog, accentRgb: Int) {
        val contentRoot = dialog.window?.findViewById<ViewGroup>(android.R.id.content)?.getChildAt(0) ?: return
        val bg = contentRoot.background
        if (bg is LayerDrawable) {
            for (i in 0 until bg.numberOfLayers) {
                val layer = bg.getDrawable(i)
                if (layer is CornerAccentDrawable) {
                    layer.updateAccentRgb(accentRgb)
                }
            }
        }
    }

    fun createBottomSheetDialog("""

    if "fun updateBottomSheetAccentColor(" not in text and old_sheet_fn in text:
        text = text.replace(old_sheet_fn, new_sheet_fn, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] UiStyleHelper.kt: updateAccentRgb, updateBottomSheetAccentColor & setIndicatorColors")
        return True
    print("  [OK - jo sovellettu] UiStyleHelper.kt")
    return False


# 2. NativeStampFormSheet.kt
def patch_stamp_form_sheet(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    old_anim_update = """                    addUpdateListener { va ->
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
            }"""

    new_anim_update = """                    addUpdateListener { va ->
                        val f = va.animatedFraction
                        val blendedTitle = ColorUtils.blendARGB(fromTitleCol, targetTitleCol, f)
                        val blendedStart = ColorUtils.blendARGB(fromStartCol, targetStartCol, f)
                        val blendedEnd = ColorUtils.blendARGB(fromEndCol, targetEndCol, f)
                        stampTitleTv.setTextColor(blendedTitle)
                        UiStyleHelper.updateBottomSheetAccentColor(dialog, blendedTitle)
                        dirBar.setIndicatorColors(blendedStart, blendedEnd)
                        animGrad.colors = intArrayOf(blendedStart, blendedEnd)
                    }
                    addListener(object : AnimatorListenerAdapter() {
                        override fun onAnimationCancel(animation: Animator) {
                            cancelled = true
                        }
                        override fun onAnimationEnd(animation: Animator) {
                            dirAccentAnimator = null
                            if (!cancelled) {
                                stampTitleTv.setTextColor(targetTitleCol)
                                UiStyleHelper.updateBottomSheetAccentColor(dialog, targetTitleCol)
                                dirBar.setIndicatorColors(targetStartCol, targetEndCol)
                                btnSaveSheet.background = finalSaveBg
                            }
                        }
                    })
                    start()
                }
            } else {
                stampTitleTv.setTextColor(targetTitleCol)
                UiStyleHelper.updateBottomSheetAccentColor(dialog, targetTitleCol)
                dirBar.setIndicatorColors(targetStartCol, targetEndCol)
                btnSaveSheet.background = finalSaveBg
            }"""

    if "UiStyleHelper.updateBottomSheetAccentColor(" not in text and old_anim_update in text:
        text = text.replace(old_anim_update, new_anim_update, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] NativeStampFormSheet.kt: kortin reuna & Sisään/Ulos-valitsin dynaamiseen suuntaväriin")
        return True
    print("  [OK - jo sovellettu] NativeStampFormSheet.kt")
    return False


def main() -> int:
    root = find_repo_root()
    if root is None:
        print("[VIRHE] Projektin juurihakemistoa ei löytynyt.")
        return 1

    pkg = root / "app/src/main/java/fi/numeron/vuorovahti"
    changed = 0

    for fname, fn in [
        ("UiStyleHelper.kt", patch_ui_style_helper),
        ("NativeStampFormSheet.kt", patch_stamp_form_sheet),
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
