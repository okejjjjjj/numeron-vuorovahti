#!/usr/bin/env python3
"""
Numeron Vuorovahti – Idempotentti patch.py (NativeShiftsView.kt):
- Varmistaa poissaolopalkkien (spanTv) leveyden, korkeuden ja sijainnin säilymisen
  FrameLayout-asettelukierrosten yli (requestLayout + row.post-varmistus)
  myös viikonloppujen ja kuunvaihteiden kohdalla
- Nostaa versionCode +1 ja versionName +1 app/build.gradle.kts-tiedostossa vain muutosten yhteydessä
"""

import re
import sys
from pathlib import Path

OLD_LISTENER = '                row.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->\n                    val insetPx = dp(2)\n                    for ((span, spanTv, placeholder) in spanBindings) {\n                        val startCell = dayCells[span.startOffset] ?: continue\n                        val endCell = dayCells[span.endOffset] ?: continue\n                        val leftPx = if (span.continuesLeft) 0 else startCell.left + insetPx\n                        val rightPx = if (span.continuesRight) row.width else endCell.right - insetPx\n                        val targetW = (rightPx - leftPx).coerceAtLeast(0)\n                        val targetH = placeholder.height\n                        val topPx = row.top + startCell.top + placeholder.top\n                        if (targetW > 0 && targetH > 0) {\n                            val lp = spanTv.layoutParams as FrameLayout.LayoutParams\n                            val changed = lp.width != targetW || lp.height != targetH || lp.leftMargin != leftPx || lp.topMargin != topPx\n                            if (changed) {\n                                lp.width = targetW\n                                lp.height = targetH\n                                lp.leftMargin = leftPx\n                                lp.topMargin = topPx\n                                spanTv.layoutParams = lp\n                                spanTv.measure(\n                                    MeasureSpec.makeMeasureSpec(targetW, MeasureSpec.EXACTLY),\n                                    MeasureSpec.makeMeasureSpec(targetH, MeasureSpec.EXACTLY)\n                                )\n                                spanTv.layout(leftPx, topPx, leftPx + targetW, topPx + targetH)\n                            }\n                            if (spanTv.visibility != View.VISIBLE) {\n                                spanTv.visibility = View.VISIBLE\n                            }\n                        }\n                    }\n                }\n'
NEW_LISTENER = '                val applySpanBounds: () -> Unit = {\n                    val insetPx = dp(2)\n                    for ((span, spanTv, placeholder) in spanBindings) {\n                        val startCell = dayCells[span.startOffset] ?: continue\n                        val endCell = dayCells[span.endOffset] ?: continue\n                        val leftPx = if (span.continuesLeft) 0 else startCell.left + insetPx\n                        val rightPx = if (span.continuesRight) row.width else endCell.right - insetPx\n                        val targetW = (rightPx - leftPx).coerceAtLeast(0)\n                        val targetH = placeholder.height\n                        val topPx = row.top + startCell.top + placeholder.top\n                        if (targetW > 0 && targetH > 0) {\n                            val lp = spanTv.layoutParams as FrameLayout.LayoutParams\n                            val changed = lp.width != targetW || lp.height != targetH || lp.leftMargin != leftPx || lp.topMargin != topPx\n                            if (changed) {\n                                lp.width = targetW\n                                lp.height = targetH\n                                lp.leftMargin = leftPx\n                                lp.topMargin = topPx\n                                spanTv.layoutParams = lp\n                                spanTv.requestLayout()\n                            }\n                            spanTv.measure(\n                                MeasureSpec.makeMeasureSpec(targetW, MeasureSpec.EXACTLY),\n                                MeasureSpec.makeMeasureSpec(targetH, MeasureSpec.EXACTLY)\n                            )\n                            spanTv.layout(leftPx, topPx, leftPx + targetW, topPx + targetH)\n                            if (spanTv.visibility != View.VISIBLE) {\n                                spanTv.visibility = View.VISIBLE\n                            }\n                        }\n                    }\n                }\n                row.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->\n                    applySpanBounds()\n                    row.post { applySpanBounds() }\n                }'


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


def patch_native_shifts_view(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    if NEW_LISTENER in text:
        print("  [OK - jo sovellettu] NativeShiftsView: poissaolopalkin layout-varmistus")
        return False
    if OLD_LISTENER not in text:
        print("  [VAROITUS - kohdetta ei löytynyt] NativeShiftsView: poissaolopalkin layout-varmistus")
        return False
    updated = text.replace(OLD_LISTENER, NEW_LISTENER, 1)
    write_text_keep_nl(path, updated, nl)
    print("  [PÄIVITETTY] NativeShiftsView: poissaolopalkin layout-varmistus")
    return True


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
