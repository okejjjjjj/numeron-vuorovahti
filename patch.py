#!/usr/bin/env python3
"""
Numeron Vuorovahti – Idempotentti patch.py:
- NativeShiftsView.kt:
  * Varmistaa normalizeLocationToken-, isOtherLocationShift- ja wrapOtherLocationDrawable-funktiot
- NativeRequestsView.kt:
  * Lisää oman attachRequestFilterSwipe-apufunktion törmäämättä olemassa olevaan
    attachHorizontalTabSwipe-metodiin ja kytkee vaakaswaippauksen välilehtien
    ("active", "old", "removed") välille värinäpalautteella
- app/build.gradle.kts:
  * Nostaa versionCode +1 ja versionName +1 vain tiedostojen muuttuessa
"""

import re
import sys
from pathlib import Path

NSV_HELPERS_KT = '    private fun normalizeLocationToken(raw: String): String {\n        val noLeadingNums = raw.replace(Regex("^\\\\d+\\\\s*"), " ")\n        return noLeadingNums.lowercase().replace(Regex("[^a-zåäö0-9]+"), " ").trim().replace(Regex("\\\\s+"), " ")\n    }\n\n    private fun isOtherLocationShift(shift: CalendarDisplayShift, homeUnitRaw: String): Boolean {\n        val homeTokens = homeUnitRaw\n            .split(",", ";", "|")\n            .map { normalizeLocationToken(it) }\n            .filter { it.length >= 2 }\n        if (homeTokens.isEmpty()) return false\n\n        val candidates = listOf(shift.location, shift.rawTitle)\n            .map { normalizeLocationToken(it) }\n            .filter { it.isNotEmpty() }\n        if (candidates.isEmpty()) return false\n\n        val matchesHome = candidates.any { cand ->\n            homeTokens.any { h ->\n                cand.contains(h) || (cand.length >= 3 && h.contains(cand))\n            }\n        }\n        return !matchesHome\n    }\n\n    private fun wrapOtherLocationDrawable(\n        context: Context,\n        baseDrawable: android.graphics.drawable.Drawable,\n        radiusDp: Float\n    ): android.graphics.drawable.Drawable {\n        val r = UiStyleHelper.dpF(context, radiusDp)\n        val stroke = android.graphics.drawable.GradientDrawable().apply {\n            shape = android.graphics.drawable.GradientDrawable.RECTANGLE\n            cornerRadius = r\n            setColor(android.graphics.Color.TRANSPARENT)\n            setStroke(UiStyleHelper.dp(context, 2), android.graphics.Color.parseColor("#F59E0B"))\n        }\n        return android.graphics.drawable.LayerDrawable(arrayOf(baseDrawable, stroke))\n    }'

NRV_SWIPE_HELPER_KT = '    private fun selectFilterBySwipe(targetFilter: String, sourceView: View) {\n        if (targetFilter != currentFilter) {\n            UiStyleHelper.performTickHaptic(sourceView)\n            currentFilter = targetFilter\n            updateFilterStyles(animate = true)\n            loadRequests(forceNetwork = false, fromSwipe = false)\n        }\n    }\n\n    private fun attachRequestFilterSwipe(targetView: View) {\n        val order = listOf("active", "old", "removed")\n        val thresholdPx = UiStyleHelper.dp(context, 64)\n        var downX = 0f\n        var downY = 0f\n        targetView.setOnTouchListener { v, ev ->\n            when (ev.actionMasked) {\n                android.view.MotionEvent.ACTION_DOWN -> {\n                    downX = ev.x\n                    downY = ev.y\n                }\n                android.view.MotionEvent.ACTION_UP -> {\n                    val dx = ev.x - downX\n                    val dy = ev.y - downY\n                    if (Math.abs(dx) > thresholdPx && Math.abs(dx) > Math.abs(dy) * 1.4f) {\n                        val idx = order.indexOf(currentFilter).coerceAtLeast(0)\n                        val nextFilter = if (dx < 0f) {\n                            order[(idx + 1).coerceAtMost(order.lastIndex)]\n                        } else {\n                            order[(idx - 1).coerceAtLeast(0)]\n                        }\n                        if (nextFilter != currentFilter) {\n                            selectFilterBySwipe(nextFilter, v)\n                            return@setOnTouchListener true\n                        }\n                    }\n                }\n            }\n            false\n        }\n    }'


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
    orig = text

    if "private fun isOtherLocationShift(" not in text and "private fun wrapOtherLocationDrawable(" not in text:
        pick_anchor = "    private fun pickShiftRgb("
        if pick_anchor in text:
            text = text.replace(pick_anchor, NSV_HELPERS_KT + "\n\n" + pick_anchor, 1)
            print("  [PÄIVITETTY] NativeShiftsView: lisätty isOtherLocationShift ja wrapOtherLocationDrawable")
        else:
            print("  [VAROITUS] NativeShiftsView: pickShiftRgb-kohtaa ei löytynyt")
    else:
        print("  [OK - jo sovellettu] NativeShiftsView: kotiosastoapufunktiot")

    if text != orig:
        write_text_keep_nl(path, text, nl)
        return True
    return False


def patch_native_requests_view(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    for bad_call in [
        "\n        attachHorizontalTabSwipe(swipeRefresh)",
        "\n        attachHorizontalTabSwipe(scroll)",
        "\n        attachHorizontalTabSwipe(listContainer)",
    ]:
        if bad_call in text:
            text = text.replace(bad_call, "")
            print(f"  [KORJATTU] Poistettu virheellinen kutsu{bad_call.strip()}")

    helper_anchor = "    private fun updateFilterStyles(animate: Boolean = false) {"
    if "private fun attachRequestFilterSwipe(" not in text and helper_anchor in text:
        text = text.replace(helper_anchor, NRV_SWIPE_HELPER_KT + "\n\n" + helper_anchor, 1)
        print("  [PÄIVITETTY] NativeRequestsView: lisätty attachRequestFilterSwipe-apufunktio")
    else:
        print("  [OK - jo sovellettu] NativeRequestsView: attachRequestFilterSwipe")

    wire_anchor = "        swipeRefresh.addView(scroll)\n        addView(swipeRefresh, LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f))"
    wire_repl = (
        "        swipeRefresh.addView(scroll)\n"
        "        addView(swipeRefresh, LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f))\n"
        "        attachRequestFilterSwipe(swipeRefresh)\n"
        "        attachRequestFilterSwipe(scroll)\n"
        "        attachRequestFilterSwipe(listContainer)"
    )
    if "attachRequestFilterSwipe(swipeRefresh)" not in text and wire_anchor in text:
        text = text.replace(wire_anchor, wire_repl, 1)
        print("  [PÄIVITETTY] NativeRequestsView: kytketty vaakaswaippaus välilehtien välille")
    else:
        print("  [OK - jo sovellettu] NativeRequestsView: swaippauskytkentä")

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
    missing = 0

    for filename, fn in [
        ("NativeShiftsView.kt", patch_native_shifts_view),
        ("NativeRequestsView.kt", patch_native_requests_view),
    ]:
        fpath = find_file(filename)
        if fpath is None:
            print(f"[VIRHE] {filename} ei löytynyt")
            missing += 1
            continue
        print(f"Käsitellään: {fpath}")
        if fn(fpath):
            changed += 1

    gr_path = find_file("build.gradle.kts")
    if gr_path is not None:
        print(f"Käsitellään: {gr_path}")
        if patch_build_gradle(gr_path, should_bump=(changed > 0)):
            changed += 1

    print(f"\nValmis! Muokattuja tiedostoja: {changed}.")
    return 1 if missing > 0 else 0


if __name__ == "__main__":
    sys.exit(main())
