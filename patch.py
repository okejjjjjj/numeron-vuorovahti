#!/usr/bin/env python3
"""
Numeron Vuorovahti (V2) – Kalenteririvin korkeuskorjaus + Asetukset-napin teksti ja tasaus
(patch_fix_calendar_and_nav.py):
- NativeShiftsView.kt:
  * Korvaa viikkonumerosarakkeen erillisen View(MATCH_PARENT)-raidan LayerDrawable-taustalla
    suoraan wkTv-tekstinäkymässä (korjaa ensimmäisen viikkorivin venymisen)
  * Tiivistää Jaa-painikkeen ikonin ja tekstin keskitetysti yhteen
- res/drawable/ic_nav_settings.xml:
  * Muuttaa asetukset-ikonin koon 22dp -> 20dp samankokoiseksi muiden alapalkin ikonien kanssa
- res/layout/activity_main.xml:
  * Lisää btnNavSettings-painikkeelle "Asetukset"-tekstin ja täsmälleen saman korkeuden/paddingin
    kuin Leimaus-, Toiveet- ja Vuorot-painikkeilla sekä tasapainottaa leveydet
- MainActivity.kt:
  * Päivittää btnNavSettings-tekstin kielenvaihdossa ("Settings" / "Asetukset")
- app/build.gradle.kts:
  * Nostaa versionCode +1 ja versionName +1 (idempotentti)
"""

import re
import sys
from pathlib import Path

IC_NAV_SETTINGS_XML = '<?xml version="1.0" encoding="utf-8"?>\n<vector xmlns:android="http://schemas.android.com/apk/res/android"\n    android:width="20dp"\n    android:height="20dp"\n    android:viewportWidth="24"\n    android:viewportHeight="24">\n    <path\n        android:fillColor="#FFFFFF"\n        android:pathData="M19.14,12.94c0.04,-0.3 0.06,-0.61 0.06,-0.94 0,-0.32 -0.02,-0.64 -0.07,-0.94l2.03,-1.58c0.18,-0.14 0.23,-0.41 0.12,-0.61l-1.92,-3.32c-0.12,-0.22 -0.37,-0.29 -0.59,-0.22l-2.39,0.96c-0.5,-0.38 -1.03,-0.7 -1.62,-0.94L14.4,2.81c-0.04,-0.24 -0.24,-0.41 -0.48,-0.41h-3.84c-0.24,0 -0.43,0.17 -0.47,0.41L9.25,5.35C8.66,5.59 8.12,5.92 7.63,6.29L5.24,5.33c-0.22,-0.08 -0.47,0 -0.59,0.22L2.74,8.87C2.62,9.08 2.66,9.34 2.86,9.48l2.03,1.58C4.84,11.36 4.8,11.69 4.8,12s0.02,0.64 0.07,0.94l-2.03,1.58c-0.18,0.14 -0.23,0.41 -0.12,0.61l1.92,3.32c0.12,0.22 0.37,0.29 0.59,0.22l2.39,-0.96c0.5,0.38 1.03,0.7 1.62,0.94l0.36,2.54c0.05,0.24 0.24,0.41 0.48,0.41h3.84c0.24,0 0.44,-0.17 0.47,-0.41l0.36,-2.54c0.59,-0.24 1.13,-0.56 1.62,-0.94l2.39,0.96c0.22,0.08 0.47,0 0.59,-0.22l1.92,-3.32c0.12,-0.22 0.07,-0.47 -0.12,-0.61l-2.01,-1.58zM12,15.6c-1.98,0 -3.6,-1.62 -3.6,-3.6s1.62,-3.6 3.6,-3.6 3.6,1.62 3.6,3.6 -1.62,3.6 -3.6,3.6z" />\n</vector>\n'


def find_file(filename: str) -> Path | None:
    candidates = [
        Path("app/src/main/java/fi/numeron/vuorovahti") / filename,
        Path("src/main/java/fi/numeron/vuorovahti") / filename,
        Path("app/src/main/res/layout") / filename,
        Path("src/main/res/layout") / filename,
        Path("app/src/main/res/drawable") / filename,
        Path("src/main/res/drawable") / filename,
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


def write_file_exact(path: Path, content: str, label: str) -> bool:
    normalized = content.replace("\r\n", "\n").lstrip("\n")
    if not normalized.endswith("\n"):
        normalized += "\n"
    if path.exists():
        existing, nl = read_text_keep_nl(path)
        if existing == normalized:
            print(f"  [OK - jo ajantasalla] {label} ({path})")
            return False
        write_text_keep_nl(path, normalized, nl)
        print(f"  [PÄIVITETTY] {label} ({path})")
        return True
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_bytes(normalized.encode("utf-8"))
    print(f"  [LUOTU] {label} ({path})")
    return True


def replace_once(content: str, old: str, new: str, label: str) -> str:
    if new in content:
        print(f"  [OK - jo sovellettu] {label}")
        return content
    if old not in content:
        print(f"  [VAROITUS - kohdetta ei löytynyt] {label}")
        return content
    print(f"  [PÄIVITETTY] {label}")
    return content.replace(old, new, 1)


def patch_native_shifts_view(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    old_wk_block = """            // Viikkonumero + hento vasen jaksoraita
            val weekNum = weekStart.get(weekFields.weekOfWeekBasedYear())
            val wkCol = LinearLayout(context).apply {
                orientation = HORIZONTAL
                gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            }
            if (showShiftPeriods) {
                val stripe = View(context).apply {
                    background = UiStyleHelper.roundedBg(context, periodAccentHex, periodAccentHex, 99f, 0)
                    alpha = 0.75f
                }
                wkCol.addView(
                    stripe,
                    LayoutParams(dp(2), LayoutParams.MATCH_PARENT).apply {
                        topMargin = dp(3)
                        bottomMargin = dp(3)
                    }
                )
            }
            val wkTv = TextView(context).apply {
                text = weekNum.toString()
                gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
                setTextColor(Color.parseColor("#64748B"))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 9.5f)
                setPadding(dp(2), dp(5), dp(1), dp(4))
                UiStyleHelper.applyTabularNums(this)
            }
            wkCol.addView(wkTv, LayoutParams(0, LayoutParams.MATCH_PARENT, 1f))
            row.addView(wkCol, LayoutParams(dp(24), LayoutParams.MATCH_PARENT))"""

    new_wk_block = """            // Viikkonumero + hento vasen jaksoraita LayerDrawablena (ei View(MATCH_PARENT) -venymistä)
            val weekNum = weekStart.get(weekFields.weekOfWeekBasedYear())
            val wkTv = TextView(context).apply {
                text = weekNum.toString()
                gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
                setTextColor(Color.parseColor("#64748B"))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 9.5f)
                setPadding(dp(4), dp(5), dp(2), dp(4))
                UiStyleHelper.applyTabularNums(this)
                if (showShiftPeriods) {
                    val accent = GradientDrawable().apply {
                        shape = GradientDrawable.RECTANGLE
                        cornerRadius = UiStyleHelper.dpF(context, 99f)
                        setColor(Color.parseColor(periodAccentHex))
                        alpha = 190
                    }
                    background = android.graphics.drawable.LayerDrawable(arrayOf(accent)).apply {
                        setLayerWidth(0, dp(2))
                        setLayerGravity(0, Gravity.START or Gravity.FILL_VERTICAL)
                        setLayerInsetTop(0, dp(3))
                        setLayerInsetBottom(0, dp(3))
                    }
                }
            }
            row.addView(wkTv, LayoutParams(dp(24), LayoutParams.MATCH_PARENT))"""

    text = replace_once(
        text,
        old_wk_block,
        new_wk_block,
        "NativeShiftsView: wkTv LayerDrawable-jaksoraita (korjaa viikkorivin venymisen)"
    )

    old_share = """        btnShare = Button(context).apply {
            isAllCaps = false
            setTextColor(Color.parseColor("#E2E8F0"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setTypeface(null, Typeface.BOLD)
            setPadding(dp(10), dp(2), dp(12), dp(2))
            minHeight = 0
            minimumHeight = dp(32)"""

    new_share = """        btnShare = Button(context).apply {
            isAllCaps = false
            setTextColor(Color.parseColor("#E2E8F0"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setTypeface(null, Typeface.BOLD)
            setPadding(dp(10), dp(2), dp(12), dp(2))
            minWidth = 0
            minimumWidth = 0
            minHeight = 0
            minimumHeight = dp(32)"""

    text = replace_once(
        text,
        old_share,
        new_share,
        "NativeShiftsView: Jaa-painikkeen kompakti leveys"
    )

    if text != orig:
        write_text_keep_nl(path, text, nl)
        return True
    return False


def patch_activity_main(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    old_nav = """        <Button
            android:id="@+id/btnNavStamp"
            android:layout_width="0dp"
            android:layout_height="match_parent"
            android:layout_weight="1.3"
            android:background="@drawable/nav_btn_active"
            android:drawableTop="@drawable/ic_nav_stamp"
            android:drawableTint="#38BDF8"
            android:drawablePadding="5dp"
            android:paddingTop="9dp"
            android:paddingBottom="4dp"
            android:paddingStart="2dp"
            android:paddingEnd="2dp"
            android:gravity="center"
            android:text="Leimaus"
            android:textAllCaps="false"
            android:textColor="#FFFFFF"
            android:textStyle="bold"
            android:textSize="11sp"
            android:maxLines="1" />

        <Button
            android:id="@+id/btnNavRequests"
            android:layout_width="0dp"
            android:layout_height="match_parent"
            android:layout_weight="1.25"
            android:background="@drawable/nav_btn_inactive"
            android:drawableTop="@drawable/ic_nav_requests"
            android:drawableTint="#94A3B8"
            android:drawablePadding="5dp"
            android:paddingTop="9dp"
            android:paddingBottom="4dp"
            android:paddingStart="2dp"
            android:paddingEnd="2dp"
            android:gravity="center"
            android:text="Toiveet"
            android:textAllCaps="false"
            android:textColor="#94A3B8"
            android:textSize="11sp"
            android:maxLines="1" />

        <Button
            android:id="@+id/btnNavShifts"
            android:layout_width="0dp"
            android:layout_height="match_parent"
            android:layout_weight="1.25"
            android:background="@drawable/nav_btn_inactive"
            android:drawableTop="@drawable/ic_nav_shifts"
            android:drawableTint="#94A3B8"
            android:drawablePadding="5dp"
            android:paddingTop="9dp"
            android:paddingBottom="4dp"
            android:paddingStart="2dp"
            android:paddingEnd="2dp"
            android:gravity="center"
            android:text="Vuorot"
            android:textAllCaps="false"
            android:textColor="#94A3B8"
            android:textSize="11sp"
            android:maxLines="1" />

        <Button
            android:id="@+id/btnNavSettings"
            android:layout_width="0dp"
            android:layout_height="match_parent"
            android:layout_weight="0.82"
            android:background="@drawable/nav_btn_inactive"
            android:drawableTop="@drawable/ic_nav_settings"
            android:drawableTint="#94A3B8"
            android:paddingTop="17dp"
            android:paddingBottom="0dp"
            android:paddingStart="0dp"
            android:paddingEnd="0dp"
            android:gravity="center"
            android:text=""
            android:contentDescription="Asetukset" />"""

    new_nav = """        <Button
            android:id="@+id/btnNavStamp"
            android:layout_width="0dp"
            android:layout_height="match_parent"
            android:layout_weight="1.15"
            android:background="@drawable/nav_btn_active"
            android:drawableTop="@drawable/ic_nav_stamp"
            android:drawableTint="#38BDF8"
            android:drawablePadding="5dp"
            android:paddingTop="9dp"
            android:paddingBottom="4dp"
            android:paddingStart="1dp"
            android:paddingEnd="1dp"
            android:gravity="center"
            android:text="Leimaus"
            android:textAllCaps="false"
            android:textColor="#FFFFFF"
            android:textStyle="bold"
            android:textSize="11sp"
            android:maxLines="1" />

        <Button
            android:id="@+id/btnNavRequests"
            android:layout_width="0dp"
            android:layout_height="match_parent"
            android:layout_weight="1.15"
            android:background="@drawable/nav_btn_inactive"
            android:drawableTop="@drawable/ic_nav_requests"
            android:drawableTint="#94A3B8"
            android:drawablePadding="5dp"
            android:paddingTop="9dp"
            android:paddingBottom="4dp"
            android:paddingStart="1dp"
            android:paddingEnd="1dp"
            android:gravity="center"
            android:text="Toiveet"
            android:textAllCaps="false"
            android:textColor="#94A3B8"
            android:textSize="11sp"
            android:maxLines="1" />

        <Button
            android:id="@+id/btnNavShifts"
            android:layout_width="0dp"
            android:layout_height="match_parent"
            android:layout_weight="1.1"
            android:background="@drawable/nav_btn_inactive"
            android:drawableTop="@drawable/ic_nav_shifts"
            android:drawableTint="#94A3B8"
            android:drawablePadding="5dp"
            android:paddingTop="9dp"
            android:paddingBottom="4dp"
            android:paddingStart="1dp"
            android:paddingEnd="1dp"
            android:gravity="center"
            android:text="Vuorot"
            android:textAllCaps="false"
            android:textColor="#94A3B8"
            android:textSize="11sp"
            android:maxLines="1" />

        <Button
            android:id="@+id/btnNavSettings"
            android:layout_width="0dp"
            android:layout_height="match_parent"
            android:layout_weight="1.25"
            android:background="@drawable/nav_btn_inactive"
            android:drawableTop="@drawable/ic_nav_settings"
            android:drawableTint="#94A3B8"
            android:drawablePadding="5dp"
            android:paddingTop="9dp"
            android:paddingBottom="4dp"
            android:paddingStart="1dp"
            android:paddingEnd="1dp"
            android:gravity="center"
            android:text="Asetukset"
            android:textAllCaps="false"
            android:textColor="#94A3B8"
            android:textSize="11sp"
            android:maxLines="1"
            android:contentDescription="Asetukset" />"""

    text = replace_once(
        text,
        old_nav,
        new_nav,
        "activity_main.xml: Asetukset-teksti ja yhtenäinen ikonien korkeus alapalkkiin"
    )

    if text != orig:
        write_text_keep_nl(path, text, nl)
        return True
    return False


def patch_main_activity(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    old_labels = """        btnNavStamp.text = if (en) "Stamp" else "Leimaus"
        btnNavRequests.text = if (en) "Requests" else "Toiveet"
        btnNavShifts.text = if (en) "Shifts" else "Vuorot" """.rstrip()

    new_labels = """        btnNavStamp.text = if (en) "Stamp" else "Leimaus"
        btnNavRequests.text = if (en) "Requests" else "Toiveet"
        btnNavShifts.text = if (en) "Shifts" else "Vuorot"
        btnNavSettings.text = if (en) "Settings" else "Asetukset" """.rstrip()

    text = replace_once(
        text,
        old_labels,
        new_labels,
        "MainActivity.kt: btnNavSettings-tekstin kielenvaihto (Settings / Asetukset)"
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
    any_content_changed = False

    ns_path = find_file("NativeShiftsView.kt")
    if ns_path is not None:
        print(f"Käsitellään: {ns_path}")
        if patch_native_shifts_view(ns_path):
            changed += 1
            any_content_changed = True
    else:
        print("[EI LÖYTYNYT] NativeShiftsView.kt")

    am_path = find_file("activity_main.xml")
    if am_path is not None:
        print(f"Käsitellään: {am_path}")
        if patch_activity_main(am_path):
            changed += 1
            any_content_changed = True
        drawable_dir = am_path.parent.parent / "drawable"
        if write_file_exact(drawable_dir / "ic_nav_settings.xml", IC_NAV_SETTINGS_XML, "ic_nav_settings.xml (20dp)"):
            changed += 1
            any_content_changed = True
    else:
        print("[EI LÖYTYNYT] activity_main.xml")

    ma_path = find_file("MainActivity.kt")
    if ma_path is not None:
        print(f"Käsitellään: {ma_path}")
        if patch_main_activity(ma_path):
            changed += 1
            any_content_changed = True
    else:
        print("[EI LÖYTYNYT] MainActivity.kt")

    gr_path = find_file("build.gradle.kts")
    if gr_path is not None:
        print(f"Käsitellään: {gr_path}")
        if patch_build_gradle(gr_path, should_bump=any_content_changed):
            changed += 1
    else:
        print("[EI LÖYTYNYT] build.gradle.kts")

    print(f"\nValmis! Muokattuja tiedostoja: {changed}.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
