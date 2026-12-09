#!/usr/bin/env python3
# Numeron Vuorovahti - Kalenterihaun dynaaminen korkeus + pehmeä korkeusanimaatio (patch.py)
#
# - NativeShiftsSearchSheet.kt:
#   1. Poistaa kiinteän korkeuden lukituksen (resultsMaxH), jotta 1 tuloksella ei jää
#      turhaa tyhjää tilaa.
#   2. Animoi tulosalueen (resultsScroll) korkeuden muutoksen pehmeästi (180 ms ValueAnimator),
#      jolloin alaosan suodatinpillerit ja Sulje-nappi pysyvät vakaasti paikallaan ilman
#      hyppimistä ja vain kortin yläreuna liukuu sulavasti sisällön mukaan.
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


def ensure_import(text: str, imp: str) -> str:
    if f"import {imp}" in text:
        return text
    lines = text.splitlines()
    last_imp_idx = -1
    for idx, line in enumerate(lines):
        if line.startswith("import "):
            last_imp_idx = idx
    if last_imp_idx >= 0:
        lines = lines[: last_imp_idx + 1] + [f"import {imp}"] + lines[last_imp_idx + 1 :]
        return "\n".join(lines) + ("\n" if text.endswith("\n") else "")
    return text


def patch_search_sheet(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    text = ensure_import(text, "android.animation.ValueAnimator")
    text = ensure_import(text, "android.view.animation.DecelerateInterpolator")

    # 1. Restore dynamic height with AT_MOST resultsMaxH
    old_fixed_scroll = """    val resultsScroll = ScrollView(context).apply {
        overScrollMode = View.OVER_SCROLL_IF_CONTENT_SCROLLS
        isFillViewport = true
        addView(resultsHost, FrameLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
    }
    root.addView(resultsScroll, LayoutParams(LayoutParams.MATCH_PARENT, resultsMaxH))"""

    new_dynamic_scroll = """    val resultsScroll = object : ScrollView(context) {
        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            val capped = View.MeasureSpec.makeMeasureSpec(resultsMaxH, View.MeasureSpec.AT_MOST)
            super.onMeasure(widthMeasureSpec, capped)
        }
    }.apply {
        overScrollMode = View.OVER_SCROLL_IF_CONTENT_SCROLLS
        addView(resultsHost, FrameLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
    }
    root.addView(resultsScroll, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))"""

    if old_fixed_scroll in text:
        text = text.replace(old_fixed_scroll, new_dynamic_scroll, 1)

    # 2. Add resultsHeightAnimator and cancel on dismiss
    old_dismiss = """    var searchLoadJob: Job? = null
    dialog.setOnDismissListener {
        resultsHost.animate().cancel()
        searchLoadJob?.cancel()
        searchLoadJob = null
    }"""

    new_dismiss = """    var searchLoadJob: Job? = null
    var resultsHeightAnimator: ValueAnimator? = null
    dialog.setOnDismissListener {
        resultsHeightAnimator?.cancel()
        resultsHeightAnimator = null
        resultsHost.animate().cancel()
        searchLoadJob?.cancel()
        searchLoadJob = null
    }"""

    if "var resultsHeightAnimator: ValueAnimator? = null" not in text and old_dismiss in text:
        text = text.replace(old_dismiss, new_dismiss, 1)

    # 3. Animate height smoothly when switching filter tabs
    old_clear = """        resultsHost.animate().cancel()
        if (animate) {
            resultsHost.alpha = 0f
        } else {
            resultsHost.alpha = 1f
        }
        resultsHost.removeAllViews()
        resultsScroll.scrollTo(0, 0)"""

    new_clear = """        val prevScrollH = resultsScroll.height
        resultsHeightAnimator?.cancel()
        resultsHost.animate().cancel()
        if (animate) {
            resultsHost.alpha = 0f
        } else {
            resultsHost.alpha = 1f
            resultsScroll.layoutParams = resultsScroll.layoutParams.apply { height = LayoutParams.WRAP_CONTENT }
        }
        resultsHost.removeAllViews()
        resultsScroll.scrollTo(0, 0)

        fun finishResultsTransition() {
            if (!animate) return
            val w = resultsScroll.width
            if (w > 0 && prevScrollH > 0) {
                val wSpec = View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY)
                val hSpec = View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
                resultsHost.measure(wSpec, hSpec)
                val targetH = resultsHost.measuredHeight.coerceAtMost(resultsMaxH)
                if (targetH > 0 && targetH != prevScrollH) {
                    resultsHeightAnimator = ValueAnimator.ofInt(prevScrollH, targetH).apply {
                        duration = 180L
                        interpolator = DecelerateInterpolator()
                        addUpdateListener { anim ->
                            resultsScroll.layoutParams = resultsScroll.layoutParams.apply {
                                height = anim.animatedValue as Int
                            }
                            resultsScroll.requestLayout()
                        }
                        addListener(object : android.animation.AnimatorListenerAdapter() {
                            override fun onAnimationEnd(animation: android.animation.Animator) {
                                resultsScroll.layoutParams = resultsScroll.layoutParams.apply {
                                    height = LayoutParams.WRAP_CONTENT
                                }
                                resultsScroll.requestLayout()
                            }
                        })
                        start()
                    }
                }
            }
            resultsHost.animate().alpha(1f).setDuration(150L).start()
        }"""

    if "fun finishResultsTransition()" not in text and old_clear in text:
        text = text.replace(old_clear, new_clear, 1)

    old_empty_fade = """            if (animate) {
                resultsHost.animate().alpha(1f).setDuration(150L).start()
            }
            return"""
    new_empty_fade = """            finishResultsTransition()
            return"""
    if old_empty_fade in text:
        text = text.replace(old_empty_fade, new_empty_fade, 1)

    old_end_fade = """        if (animate) {
            resultsHost.animate().alpha(1f).setDuration(150L).start()
        }
    }"""
    new_end_fade = """        finishResultsTransition()
    }"""
    if old_end_fade in text:
        text = text.replace(old_end_fade, new_end_fade, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] NativeShiftsSearchSheet.kt")
        return True
    print("  [OK - jo sovellettu] NativeShiftsSearchSheet.kt")
    return False


def main() -> int:
    root = find_repo_root()
    if root is None:
        print("[VIRHE] Projektin juurihakemistoa ei löytynyt.")
        return 1

    target = root / "app/src/main/java/fi/numeron/vuorovahti/NativeShiftsSearchSheet.kt"
    if not target.exists():
        print("[VIRHE] Tiedostoa ei löytynyt: NativeShiftsSearchSheet.kt")
        return 1

    changed = 1 if patch_search_sheet(target) else 0
    print(f"\nValmis! Muokattuja tiedostoja: {changed}.")
    print("Huom: app/build.gradle.kts-versiota ei korotettu, koska build.yml hoitaa versionkorotuksen.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
