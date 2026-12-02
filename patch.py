#!/usr/bin/env python3
"""
Numeron Vuorovahti – Idempotentti patch.py (NativeShiftsView.kt):
- Varmistaa jatkuvien poissaolopalkkien (lomat ja muut poissaolot) luotettavan mittauksen,
  asettelun ja näkyvyyden kuun- ja viikkovaihteissa (clipChildren/clipToPadding pois
  ja varmistettu measure+layout+VISIBLE myös uusiutuvissa layout-kierroksissa)
- Nostaa versionCode +1 ja versionName +1 app/build.gradle.kts-tiedostossa vain muutosten yhteydessä
"""

import re
import sys
from pathlib import Path

OLD_WEEK_FRAME = '                val weekFrame = FrameLayout(context)'
NEW_WEEK_FRAME = '                val weekFrame = FrameLayout(context).apply {\n                    clipChildren = false\n                    clipToPadding = false\n                }'

OLD_SPAN_LAYOUT = '                        if (targetW > 0 && targetH > 0) {\n                            val lp = spanTv.layoutParams as FrameLayout.LayoutParams\n                            val changed = lp.width != targetW || lp.height != targetH || lp.leftMargin != leftPx || lp.topMargin != topPx\n                            if (changed) {\n                                lp.width = targetW\n                                lp.height = targetH\n                                lp.leftMargin = leftPx\n                                lp.topMargin = topPx\n                                spanTv.layoutParams = lp\n                                spanTv.measure(\n                                    MeasureSpec.makeMeasureSpec(targetW, MeasureSpec.EXACTLY),\n                                    MeasureSpec.makeMeasureSpec(targetH, MeasureSpec.EXACTLY)\n                                )\n                                spanTv.layout(leftPx, topPx, leftPx + targetW, topPx + targetH)\n                            }\n                            if (spanTv.visibility != View.VISIBLE) {\n                                spanTv.visibility = View.VISIBLE\n                            }\n                        }'
NEW_SPAN_LAYOUT = '                        if (targetW > 0 && targetH > 0) {\n                            val lp = spanTv.layoutParams as FrameLayout.LayoutParams\n                            val changed = lp.width != targetW || lp.height != targetH || lp.leftMargin != leftPx || lp.topMargin != topPx\n                            if (changed) {\n                                lp.width = targetW\n                                lp.height = targetH\n                                lp.leftMargin = leftPx\n                                lp.topMargin = topPx\n                                spanTv.layoutParams = lp\n                            }\n                            spanTv.measure(\n                                MeasureSpec.makeMeasureSpec(targetW, MeasureSpec.EXACTLY),\n                                MeasureSpec.makeMeasureSpec(targetH, MeasureSpec.EXACTLY)\n                            )\n                            spanTv.layout(leftPx, topPx, leftPx + targetW, topPx + targetH)\n                            if (spanTv.visibility != View.VISIBLE) {\n                                spanTv.visibility = View.VISIBLE\n                            }\n                        }'


def find_file(filename: str) -> Path | None:
    candidates = [
        Path("app/src/main/java/fi/numeron/vuorovahti") / filename,
        Path("src/main/java/fi/numeron/vuorovahti") / filename,
        Path("app") / filename,
        Path(filename),
    ]
    for c in candidates:
        if c.exists():
            return c
    for p in Path(".").rglob(filename):
        if ".git" not in p.parts and "build" not in p.parts:
            return p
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


def replace_once(text: str, old: str, new: str, label: str) -> str:
    if old and new and old in new:
        if new in text:
            print(f"  [OK - jo sovellettu] {label}")
            return text
        if old in text:
            print(f"  [PÄIVITETTY] {label}")
            return text.replace(old, new, 1)
    else:
        if old in text:
            print(f"  [PÄIVITETTY] {label}")
            return text.replace(old, new, 1)
        if new and new in text:
            print(f"  [OK - jo sovellettu] {label}")
            return text
    print(f"  [VAROITUS - kohdetta ei löytynyt] {label}")
    return text


def patch_native_shifts_view(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    text = replace_once(text, OLD_WEEK_FRAME, NEW_WEEK_FRAME, "NativeShiftsView: weekFrame clipChildren/clipToPadding pois")
    text = replace_once(text, OLD_SPAN_LAYOUT, NEW_SPAN_LAYOUT, "NativeShiftsView: varmistettu poissaolopalkin measure/layout/visibility")

    if text != orig:
        write_text_keep_nl(path, text, nl)
        return True
    return False


def patch_build_gradle(path: Path, should_bump: bool) -> bool:
    if not should_bump:
        print("  [OK] Ei muutoksia, versiota ei koroteta")
        return False
    text, nl = read_text_keep_nl(path)
    orig = text

    m_code = re.search(r"versionCode\s*=\s*(\d+)", text)
    if m_code:
        old_v = int(m_code.group(1))
        text = text[:m_code.start()] + f"versionCode = {old_v + 1}" + text[m_code.end():]
        print(f"  [PÄIVITETTY] versionCode {old_v} -> {old_v + 1}")

    m_name = re.search(r'versionName\s*=\s*"(\d+)\.(\d+)\.(\d+)"', text)
    if m_name:
        maj, minor, patch_n = int(m_name.group(1)), int(m_name.group(2)), int(m_name.group(3))
        text = text[:m_name.start()] + f'versionName = "{maj}.{minor}.{patch_n + 1}"' + text[m_name.end():]
        print(f'  [PÄIVITETTY] versionName "{maj}.{minor}.{patch_n}" -> "{maj}.{minor}.{patch_n + 1}"')

    if text != orig:
        write_text_keep_nl(path, text, nl)
        return True
    return False


def main() -> int:
    changed = 0
    nsv_path = find_file("NativeShiftsView.kt")
    if nsv_path is None:
        print("[VIRHE] NativeShiftsView.kt ei löytynyt")
        return 1
    print(f"Käsitellään: {nsv_path}")
    if patch_native_shifts_view(nsv_path):
        changed += 1

    gr_path = find_file("build.gradle.kts")
    if gr_path is not None:
        print(f"Käsitellään: {gr_path}")
        if patch_build_gradle(gr_path, should_bump=(changed > 0)):
            changed += 1

    print(f"\nValmis! Muokattuja tiedostoja: {changed}.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
