#!/usr/bin/env python3
"""
Numeron Vuorovahti – Idempotentti patch.py:
- NativeShiftsView.kt:
  * Varmistaa normalizeLocationToken-, isOtherLocationShift- ja wrapOtherLocationDrawable-funktiot
  * Säilyttää päiväluettelon viikkosuodatuksen, swaippauksen, back-paluun alkuviikkoon ja värinät
- NativeRequestsView.kt:
  * Lisää vaakaswaippauksen välilehtien ("active", "old", "removed") välillä värinäpalautteella
- app/build.gradle.kts:
  * Nostaa versionCode +1 ja versionName +1 vain tiedostojen muuttuessa
"""

import re
import sys
from pathlib import Path

NSV_HELPERS_KT = """    private fun normalizeLocationToken(raw: String): String {
        val noLeadingNums = raw.replace(Regex("^\\\\d+\\\\s*"), " ")
        return noLeadingNums.lowercase().replace(Regex("[^a-zåäö0-9]+"), " ").trim().replace(Regex("\\\\s+"), " ")
    }

    private fun isOtherLocationShift(shift: CalendarDisplayShift, homeUnitRaw: String): Boolean {
        val homeTokens = homeUnitRaw
            .split(",", ";", "|")
            .map { normalizeLocationToken(it) }
            .filter { it.length >= 2 }
        if (homeTokens.isEmpty()) return false

        val candidates = listOf(shift.location, shift.rawTitle)
            .map { normalizeLocationToken(it) }
            .filter { it.isNotEmpty() }
        if (candidates.isEmpty()) return false

        val matchesHome = candidates.any { cand ->
            homeTokens.any { h ->
                cand.contains(h) || (cand.length >= 3 && h.contains(cand))
            }
        }
        return !matchesHome
    }

    private fun wrapOtherLocationDrawable(
        context: Context,
        baseDrawable: android.graphics.drawable.Drawable,
        radiusDp: Float
    ): android.graphics.drawable.Drawable {
        val r = UiStyleHelper.dpF(context, radiusDp)
        val stroke = android.graphics.drawable.GradientDrawable().apply {
            shape = android.graphics.drawable.GradientDrawable.RECTANGLE
            cornerRadius = r
            setColor(android.graphics.Color.TRANSPARENT)
            setStroke(UiStyleHelper.dp(context, 2), android.graphics.Color.parseColor("#F59E0B"))
        }
        return android.graphics.drawable.LayerDrawable(arrayOf(baseDrawable, stroke))
    }"""

NRV_SWIPE_HELPER_KT = """    private fun selectFilterBySwipe(targetFilter: String, sourceView: View) {
        if (targetFilter != currentFilter) {
            UiStyleHelper.performTickHaptic(sourceView)
            currentFilter = targetFilter
            updateFilterStyles(animate = true)
            loadRequests(forceNetwork = false, fromSwipe = false)
        }
    }

    private fun attachHorizontalTabSwipe(targetView: View) {
        val order = listOf("active", "old", "removed")
        val thresholdPx = UiStyleHelper.dp(context, 64)
        var downX = 0f
        var downY = 0f
        targetView.setOnTouchListener { v, ev ->
            when (ev.actionMasked) {
                android.view.MotionEvent.ACTION_DOWN -> {
                    downX = ev.x
                    downY = ev.y
                }
                android.view.MotionEvent.ACTION_UP -> {
                    val dx = ev.x - downX
                    val dy = ev.y - downY
                    if (Math.abs(dx) > thresholdPx && Math.abs(dx) > Math.abs(dy) * 1.4f) {
                        val idx = order.indexOf(currentFilter).coerceAtLeast(0)
                        val nextFilter = if (dx < 0f) {
                            order[(idx + 1).coerceAtMost(order.lastIndex)]
                        } else {
                            order[(idx - 1).coerceAtLeast(0)]
                        }
                        if (nextFilter != currentFilter) {
                            selectFilterBySwipe(nextFilter, v)
                            return@setOnTouchListener true
                        }
                    }
                }
            }
            false
        }
    }"""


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

    helper_anchor = "    private fun updateFilterStyles(animate: Boolean = false) {"
    if "private fun attachHorizontalTabSwipe(" not in text and helper_anchor in text:
        text = text.replace(helper_anchor, NRV_SWIPE_HELPER_KT + "\n\n" + helper_anchor, 1)
        print("  [PÄIVITETTY] NativeRequestsView: lisätty vaakaswaippauksen apufunktiot")
    else:
        print("  [OK - jo sovellettu] NativeRequestsView: swaippausapufunktiot")

    wire_anchor = "        swipeRefresh.addView(scroll)\n        addView(swipeRefresh, LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f))"
    wire_repl = (
        "        swipeRefresh.addView(scroll)\n"
        "        addView(swipeRefresh, LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f))\n"
        "        attachHorizontalTabSwipe(swipeRefresh)\n"
        "        attachHorizontalTabSwipe(scroll)\n"
        "        attachHorizontalTabSwipe(listContainer)"
    )
    if "attachHorizontalTabSwipe(swipeRefresh)" not in text and wire_anchor in text:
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
