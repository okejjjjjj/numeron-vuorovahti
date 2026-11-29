#!/usr/bin/env python3
"""
Numeron Vuorovahti (V2) – Asetusten välilehtien pyyhkäisyvaihto (patch_settings_swipe.py):
- SettingsDialogHelper.kt:
  * Lisää vaakapyyhkäisyn tunnistuksen (swipe vasemmalle/oikealle) asetusten sisältöalueelle
    neljän välilehden (Yhteys / Kalenteri / Ilmoitukset / Tietoja) välillä liikkumiseen
  * Ohittaa kosketukset, jotka alkavat väripallojen HorizontalScrollView-riveiltä,
    Switch-kytkimiltä tai aktiiviselta EditText-syöttökentältä
  * Lisää kevyen suunnanmukaisen liukuanimaation pyyhkäisyvaihtoon
- app/build.gradle.kts:
  * Nostaa versionCode +1 ja versionName +1 (idempotentti)
"""

import re
import sys
from pathlib import Path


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
    newline = "\r\n" if "\r\n" in raw else "\n"
    return raw.replace("\r\n", "\n"), newline


def write_text_keep_nl(path: Path, content: str, newline: str) -> None:
    normalized = content.replace("\r\n", "\n")
    if newline == "\r\n":
        normalized = normalized.replace("\n", "\r\n")
    path.write_bytes(normalized.encode("utf-8"))


def replace_once(content: str, old: str, new: str, label: str) -> str:
    if old in content:
        print(f"  [PÄIVITETTY] {label}")
        return content.replace(old, new, 1)
    if new in content:
        print(f"  [OK - jo sovellettu] {label}")
        return content
    print(f"  [VAROITUS - kohdetta ei löytynyt] {label}")
    return content


def patch_settings_dialog_helper(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    # 1. MotionEvent-tuonti
    if "import android.view.MotionEvent" not in text:
        text = replace_once(
            text,
            "import android.view.Gravity\nimport android.view.View",
            "import android.view.Gravity\nimport android.view.MotionEvent\nimport android.view.View",
            "SettingsDialogHelper: MotionEvent-import"
        )
    else:
        print("  [OK - jo sovellettu] SettingsDialogHelper: MotionEvent-import")

    # 2. Pyyhkäisyä tukeva ScrollView + selectSettingsTab-liukuanimaatio
    old_scroll_and_tabs = """        // === SISÄLTÖALUE (4 OSION SÄILIÖT) ===
        val scrollView = ScrollView(context).apply {
            isFillViewport = true
        }
        val contentRoot = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(12), dp(14), dp(16))
        }
        scrollView.addView(contentRoot)
        rootContainer.addView(scrollView, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))

        val secConn = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        val secCal = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL; visibility = View.GONE }
        val secNotif = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL; visibility = View.GONE }
        val secAbout = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL; visibility = View.GONE }

        val tabSections = listOf(
            Triple(if (en) "Login" else "Yhteys", secConn, 0),
            Triple(if (en) "Calendar" else "Kalenteri", secCal, 1),
            Triple(if (en) "Alerts" else "Ilmoitukset", secNotif, 2),
            Triple(if (en) "About" else "Tietoja", secAbout, 3)
        )
        val tabButtons = mutableListOf<Button>()
        var activeTabIdx = 0

        fun selectSettingsTab(idx: Int) {
            activeTabIdx = idx
            try {
                TransitionManager.beginDelayedTransition(contentRoot, Fade().apply { duration = 110L })
            } catch (_: Exception) {
            }
            tabSections.forEachIndexed { i, (_, sec, _) ->
                sec.visibility = if (i == idx) View.VISIBLE else View.GONE
            }
            tabButtons.forEachIndexed { i, btn ->
                val active = (i == idx)
                btn.background = if (active) {
                    UiStyleHelper.rippleHairlineBg(context, "#1982C4", 9f, "#44FFFFFF", strokeHex = null)
                } else {
                    UiStyleHelper.rippleTransparentBg(context, 9f)
                }
                btn.setTextColor(if (active) Color.WHITE else Color.parseColor("#94A3B8"))
                btn.setTypeface(null, if (active) Typeface.BOLD else Typeface.NORMAL)
            }
            scrollView.scrollTo(0, 0)
        }"""

    new_scroll_and_tabs = """        // === SISÄLTÖALUE (4 OSION SÄILIÖT + VAAKAPYYHKÄISY) ===
        val contentRoot = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(12), dp(14), dp(16))
        }

        val hitLoc = IntArray(2)
        fun isInsideHorizontalControl(v: View, rawX: Float, rawY: Float): Boolean {
            if (v.visibility != View.VISIBLE) return false
            v.getLocationOnScreen(hitLoc)
            val left = hitLoc[0].toFloat()
            val top = hitLoc[1].toFloat()
            if (rawX < left || rawX > left + v.width || rawY < top || rawY > top + v.height) {
                return false
            }
            if (v is HorizontalScrollView || v is Switch || (v is EditText && v.hasFocus())) {
                return true
            }
            if (v is ViewGroup) {
                for (i in 0 until v.childCount) {
                    if (isInsideHorizontalControl(v.getChildAt(i), rawX, rawY)) return true
                }
            }
            return false
        }

        var onTabSwipe: ((Int) -> Boolean)? = null
        val swipeThresholdPx = dp(64)
        val scrollView = object : ScrollView(context) {
            private var swipeDownX = 0f
            private var swipeDownY = 0f
            private var ignoreSwipe = false

            override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
                when (ev.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        swipeDownX = ev.x
                        swipeDownY = ev.y
                        ignoreSwipe = isInsideHorizontalControl(contentRoot, ev.rawX, ev.rawY)
                    }
                    MotionEvent.ACTION_UP -> {
                        val shouldCheck = !ignoreSwipe
                        ignoreSwipe = false
                        if (shouldCheck) {
                            val dx = ev.x - swipeDownX
                            val dy = ev.y - swipeDownY
                            if (kotlin.math.abs(dx) > swipeThresholdPx && kotlin.math.abs(dx) > kotlin.math.abs(dy) * 1.8f) {
                                val dir = if (dx < 0f) 1 else -1
                                if (onTabSwipe?.invoke(dir) == true) {
                                    val cancelEv = MotionEvent.obtain(ev)
                                    cancelEv.action = MotionEvent.ACTION_CANCEL
                                    super.dispatchTouchEvent(cancelEv)
                                    cancelEv.recycle()
                                    return true
                                }
                            }
                        }
                    }
                    MotionEvent.ACTION_CANCEL -> {
                        ignoreSwipe = false
                    }
                }
                return super.dispatchTouchEvent(ev)
            }
        }.apply {
            isFillViewport = true
        }
        scrollView.addView(contentRoot)
        rootContainer.addView(scrollView, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))

        val secConn = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        val secCal = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL; visibility = View.GONE }
        val secNotif = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL; visibility = View.GONE }
        val secAbout = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL; visibility = View.GONE }

        val tabSections = listOf(
            Triple(if (en) "Login" else "Yhteys", secConn, 0),
            Triple(if (en) "Calendar" else "Kalenteri", secCal, 1),
            Triple(if (en) "Alerts" else "Ilmoitukset", secNotif, 2),
            Triple(if (en) "About" else "Tietoja", secAbout, 3)
        )
        val tabButtons = mutableListOf<Button>()
        var activeTabIdx = 0

        fun selectSettingsTab(idx: Int, slideDirection: Int = 0) {
            activeTabIdx = idx
            if (slideDirection == 0) {
                try {
                    TransitionManager.beginDelayedTransition(contentRoot, Fade().apply { duration = 110L })
                } catch (_: Exception) {
                }
            }
            tabSections.forEachIndexed { i, (_, sec, _) ->
                sec.animate().cancel()
                if (i == idx) {
                    sec.visibility = View.VISIBLE
                    if (slideDirection != 0) {
                        sec.translationX = dp(28).toFloat() * slideDirection
                        sec.alpha = 0.35f
                        sec.animate()
                            .translationX(0f)
                            .alpha(1f)
                            .setDuration(150L)
                            .start()
                    } else {
                        sec.translationX = 0f
                        sec.alpha = 1f
                    }
                } else {
                    sec.visibility = View.GONE
                    sec.translationX = 0f
                    sec.alpha = 1f
                }
            }
            tabButtons.forEachIndexed { i, btn ->
                val active = (i == idx)
                btn.background = if (active) {
                    UiStyleHelper.rippleHairlineBg(context, "#1982C4", 9f, "#44FFFFFF", strokeHex = null)
                } else {
                    UiStyleHelper.rippleTransparentBg(context, 9f)
                }
                btn.setTextColor(if (active) Color.WHITE else Color.parseColor("#94A3B8"))
                btn.setTypeface(null, if (active) Typeface.BOLD else Typeface.NORMAL)
            }
            scrollView.scrollTo(0, 0)
        }

        onTabSwipe = { dir ->
            val nextIdx = (activeTabIdx + dir).coerceIn(0, tabSections.lastIndex)
            if (nextIdx != activeTabIdx) {
                selectSettingsTab(nextIdx, slideDirection = dir)
                true
            } else {
                false
            }
        }"""

    text = replace_once(
        text,
        old_scroll_and_tabs,
        new_scroll_and_tabs,
        "SettingsDialogHelper: välilehtien pyyhkäisyvaihto + HorizontalScrollView/Switch-suojaus"
    )

    if text != orig:
        write_text_keep_nl(path, text, nl)
        return True
    return False


def patch_build_gradle(path: Path, should_bump: bool) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    if should_bump:
        m_code = re.search(r"versionCode\s*=\s*(\d+)", text)
        if m_code:
            old_code = int(m_code.group(1))
            new_code = old_code + 1
            text = text[:m_code.start()] + f"versionCode = {new_code}" + text[m_code.end():]
            print(f"  [PÄIVITETTY] versionCode {old_code} -> {new_code}")

        m_name = re.search(r'versionName\s*=\s*"(\d+)\.(\d+)\.(\d+)"', text)
        if m_name:
            maj, minor, patch_num = int(m_name.group(1)), int(m_name.group(2)), int(m_name.group(3))
            old_name = f"{maj}.{minor}.{patch_num}"
            new_name = f"{maj}.{minor}.{patch_num + 1}"
            text = text[:m_name.start()] + f'versionName = "{new_name}"' + text[m_name.end():]
            print(f'  [PÄIVITETTY] versionName "{old_name}" -> "{new_name}"')
    else:
        print("  [OK - jo sovellettu] versiota ei koroteta toistuvassa ajossa")

    if text != orig:
        write_text_keep_nl(path, text, nl)
        return True
    return False


def main() -> int:
    changed = 0

    sdh_path = find_file("SettingsDialogHelper.kt")
    if sdh_path is None:
        print("[VIRHE] SettingsDialogHelper.kt ei löytynyt!")
        return 1

    print(f"Käsitellään: {sdh_path}")
    sdh_changed = patch_settings_dialog_helper(sdh_path)
    if sdh_changed:
        changed += 1

    gr_path = find_file("build.gradle.kts")
    if gr_path is not None:
        print(f"Käsitellään: {gr_path}")
        if patch_build_gradle(gr_path, should_bump=sdh_changed):
            changed += 1
    else:
        print("[EI LÖYTYNYT] build.gradle.kts")

    print(f"\nValmis! Muokattuja tiedostoja: {changed}.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
