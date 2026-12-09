#!/usr/bin/env python3
# Numeron Vuorovahti - Kalenterihaun kortin korkeuden lukitus ja pehmeä siirtymä (patch.py)
#
# - NativeShiftsSearchSheet.kt:
#   1. Lukitsee tulosalueen (resultsScroll) korkeuden kiinteäksi (resultsMaxH), jotta
#      kalenterihaun kortti, alaosan suodatinpillerit ja Sulje-painike pysyvät täysin
#      paikallaan välilehteä vaihtaessa.
#   2. Lisää pehmeän häivytysanimaation (150 ms) tuloslistan (resultsHost) vaihtumiseen
#      suodatinta klikatessa ja peruu animaation dialogin sulkeutuessa.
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


def patch_search_sheet(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    # 1. Fixed height for resultsScroll so the bottom sheet never jumps
    old_scroll = """    val resultsScroll = object : ScrollView(context) {
        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            val capped = View.MeasureSpec.makeMeasureSpec(resultsMaxH, View.MeasureSpec.AT_MOST)
            super.onMeasure(widthMeasureSpec, capped)
        }
    }.apply {
        overScrollMode = View.OVER_SCROLL_IF_CONTENT_SCROLLS
        addView(resultsHost, FrameLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
    }
    root.addView(resultsScroll, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))"""

    new_scroll = """    val resultsScroll = ScrollView(context).apply {
        overScrollMode = View.OVER_SCROLL_IF_CONTENT_SCROLLS
        isFillViewport = true
        addView(resultsHost, FrameLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
    }
    root.addView(resultsScroll, LayoutParams(LayoutParams.MATCH_PARENT, resultsMaxH))"""

    if "root.addView(resultsScroll, LayoutParams(LayoutParams.MATCH_PARENT, resultsMaxH))" not in text and old_scroll in text:
        text = text.replace(old_scroll, new_scroll, 1)

    # 2. Cancel resultsHost animation on dismiss
    old_dismiss = """    dialog.setOnDismissListener {
        searchLoadJob?.cancel()
        searchLoadJob = null
    }"""

    new_dismiss = """    dialog.setOnDismissListener {
        resultsHost.animate().cancel()
        searchLoadJob?.cancel()
        searchLoadJob = null
    }"""

    if "resultsHost.animate().cancel()" not in text and old_dismiss in text:
        text = text.replace(old_dismiss, new_dismiss, 1)

    # 3. Smooth fade-in on tab switch
    old_render_sig = "    fun renderFilterResults() {"
    new_render_sig = "    fun renderFilterResults(animate: Boolean = false) {"
    if old_render_sig in text:
        text = text.replace(old_render_sig, new_render_sig, 1)

    old_clear = """        resultsHost.removeAllViews()
        resultsScroll.scrollTo(0, 0)"""

    new_clear = """        resultsHost.animate().cancel()
        if (animate) {
            resultsHost.alpha = 0f
        } else {
            resultsHost.alpha = 1f
        }
        resultsHost.removeAllViews()
        resultsScroll.scrollTo(0, 0)"""

    if "if (animate) {\n            resultsHost.alpha = 0f" not in text and old_clear in text:
        text = text.replace(old_clear, new_clear, 1)

    old_empty_ret = """                    setPadding(dp(4), dp(12), dp(4), dp(12))
                }
            )
            return
        }"""

    new_empty_ret = """                    setPadding(dp(4), dp(12), dp(4), dp(12))
                }
            )
            if (animate) {
                resultsHost.animate().alpha(1f).setDuration(150L).start()
            }
            return
        }"""

    if "if (animate) {\n                resultsHost.animate().alpha(1f)" not in text and old_empty_ret in text:
        text = text.replace(old_empty_ret, new_empty_ret, 1)

    old_end_loop = """            resultsHost.addView(
                itemView,
                LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                    bottomMargin = dp(6)
                }
            )
        }
    }"""

    new_end_loop = """            resultsHost.addView(
                itemView,
                LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                    bottomMargin = dp(6)
                }
            )
        }
        if (animate) {
            resultsHost.animate().alpha(1f).setDuration(150L).start()
        }
    }"""

    if "        if (animate) {\n            resultsHost.animate().alpha(1f).setDuration(150L).start()\n        }\n    }" not in text and old_end_loop in text:
        text = text.replace(old_end_loop, new_end_loop, 1)

    old_click = """            setOnClickListener {
                selectedFilter = key
                renderFilterResults()
            }"""

    new_click = """            setOnClickListener {
                if (selectedFilter != key) {
                    selectedFilter = key
                    renderFilterResults(animate = true)
                }
            }"""

    if "renderFilterResults(animate = true)" not in text and old_click in text:
        text = text.replace(old_click, new_click, 1)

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
