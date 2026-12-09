#!/usr/bin/env python3
# Numeron Vuorovahti - Alakorttien (BottomSheet) alareunan täydellinen lukitus (patch.py)
#
# Syy alareunan nappien liikkumiseen välilehteä vaihtaessa:
# - Dialog-ikkunan korkeus oli WRAP_CONTENT, jolloin jokainen korkeusanimaation ruutu
#   pakotti Androidin WindowManagerin muuttamaan koko ikkunan kokoa asynkronisesti.
#   Tämä sai alareunan painikkeet tärisemään ja hyppimään.
#
# Korjaus:
# 1. UiStyleHelper.kt (createBottomSheetDialog):
#    - Asettaa Dialog-ikkunan korkeudeksi MATCH_PARENT ja sijoittaa sheetRoot-kortin
#      läpinäkyvän FrameLayout-säiliön alareunaan (Gravity.BOTTOM).
#    - Ikkuna ei enää koskaan muuta kokoaan, joten kortti kasvaa ja kutistuu puhtaasti
#      ylöspäin ja alareunan napit pysyvät pikselintarkasti paikallaan.
#    - Tyhjän yläalueen napautus sulkee kortin normaalisti.
# 2. NativeShiftsSearchSheet.kt:
#    - Lisää onAnimationCancel-suojauksen korkeusanimaatioon, jotta nopea välilehden
#      vaihto kesken animaation ei nollaa korkeutta kesken siirtymän.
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


def patch_ui_style_helper(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    old_dialog_setup = """        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
        dialog.setContentView(sheetRoot)
        dialog.setCancelable(true)
        dialog.setCanceledOnTouchOutside(true)

        val dimAmount = when (resolveSurfaceStyle(context)) {
            SurfaceStyle.LIGHT -> 0.42f
            SurfaceStyle.AMOLED -> 0.72f
            SurfaceStyle.DARK -> 0.62f
        }
        dialog.window?.apply {
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            setGravity(Gravity.BOTTOM)
            setLayout(WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.WRAP_CONTENT)"""

    new_dialog_setup = """        sheetRoot.isClickable = true
        val backdrop = FrameLayout(context).apply {
            setOnClickListener {
                if (dialog.isShowing) dialog.dismiss()
            }
            addView(
                sheetRoot,
                FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    FrameLayout.LayoutParams.WRAP_CONTENT,
                    Gravity.BOTTOM
                )
            )
        }

        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
        dialog.setContentView(backdrop)
        dialog.setCancelable(true)
        dialog.setCanceledOnTouchOutside(true)

        val dimAmount = when (resolveSurfaceStyle(context)) {
            SurfaceStyle.LIGHT -> 0.42f
            SurfaceStyle.AMOLED -> 0.72f
            SurfaceStyle.DARK -> 0.62f
        }
        dialog.window?.apply {
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            setGravity(Gravity.BOTTOM)
            setLayout(WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT)"""

    if "val backdrop = FrameLayout(context).apply" not in text and old_dialog_setup in text:
        text = text.replace(old_dialog_setup, new_dialog_setup, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] UiStyleHelper.kt")
        return True
    print("  [OK - jo sovellettu] UiStyleHelper.kt")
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


def main() -> int:
    root = find_repo_root()
    if root is None:
        print("[VIRHE] Projektin juurihakemistoa ei löytynyt.")
        return 1

    pkg = root / "app/src/main/java/fi/numeron/vuorovahti"
    changed = 0
    for fname, fn in [
        ("UiStyleHelper.kt", patch_ui_style_helper),
        ("NativeShiftsSearchSheet.kt", patch_search_sheet),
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
