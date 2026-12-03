#!/usr/bin/env python3
# Numeron Vuorovahti – Idempotentti patch.py:
# - Lisää vahvistusdialogin ja selvennyksen sekä vertailutuntien päivittämiseen että seurannan poistoon
# - Korottaa versionCode +1 ja versionName +1 tiedostossa app/build.gradle.kts vain, jos muutoksia syntyi

import re
import sys
from pathlib import Path

TARGET_BALANCE_BUTTONS = """                val btnResetBase = Button(context).apply {
                    text = if (en) "Update comparison hours" else "Päivitä vertailutunnit"
                    isAllCaps = false
                    setTextColor(Color.parseColor(UiStyleHelper.accentHex(context)))
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                    setTypeface(null, Typeface.BOLD)
                    background = UiStyleHelper.rippleHairlineBg(context, btnBg, 10f)
                    setPadding(dp(8), dp(4), dp(8), dp(4))
                    minHeight = 0
                    minimumHeight = dp(36)
                    setOnClickListener {
                        if (PeriodBalanceManager.saveManualBaseline(context, periodStart, periodEnd, combinedMap)) {
                            dialog.dismiss()
                            renderCalendarGridIfChanged(forceRender = true)
                            Toast.makeText(
                                context,
                                if (en) "Comparison hours updated" else "Vertailutunnit päivitetty",
                                Toast.LENGTH_SHORT
                            ).show()
                        }
                    }
                }
                val btnClearBase = Button(context).apply {
                    val (negBg, negBd, negFg) = UiStyleHelper.negativeColors(context)
                    text = if (en) "Remove tracking" else "Poista seuranta"
                    isAllCaps = false
                    setTextColor(Color.parseColor(negFg))
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                    setTypeface(null, Typeface.BOLD)
                    background = UiStyleHelper.rippleHairlineBg(context, negBg, 10f, "#33F87171", negBd)
                    setPadding(dp(8), dp(4), dp(8), dp(4))
                    minHeight = 0
                    minimumHeight = dp(36)
                    setOnClickListener {
                        PeriodBalanceManager.removeBaseline(context, periodStart)
                        dialog.dismiss()
                        renderCalendarGridIfChanged(forceRender = true)
                        Toast.makeText(
                            context,
                            if (en) "Period balance cleared" else "Jakson saldoseuranta poistettu",
                            Toast.LENGTH_SHORT
                        ).show()
                    }
                }
"""

NEW_BALANCE_BUTTONS = """                fun showBalanceConfirmDialog(isRemove: Boolean) {
                    val cRoot = LinearLayout(context).apply {
                        orientation = VERTICAL
                        setPadding(dp(20), dp(4), dp(20), dp(6))
                    }
                    cRoot.addView(
                        TextView(context).apply {
                            text = if (isRemove) {
                                if (en) "REMOVE BALANCE TRACKING" else "POISTA SALDOSEURANTA"
                            } else {
                                if (en) "UPDATE COMPARISON HOURS" else "PÄIVITÄ VERTAILUTUNNIT"
                            }
                            setTextColor(
                                Color.parseColor(
                                    if (isRemove) UiStyleHelper.negativeTextHex(context) else UiStyleHelper.accentHex(context)
                                )
                            )
                            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                            setTypeface(null, Typeface.BOLD)
                            letterSpacing = 0.06f
                        }
                    )
                    cRoot.addView(
                        TextView(context).apply {
                            text = if (isRemove) {
                                if (en) {
                                    "Removes saved comparison hours and balance tracking for this list only. Shifts and hours in the calendar remain unchanged."
                                } else {
                                    "Poistaa tallennetut vertailutunnit ja saldoseurannan vain tästä listasta. Kalenterin vuorot ja tunnit säilyvät ennallaan."
                                }
                            } else {
                                if (en) {
                                    "Overwrites saved comparison hours for this list with the currently loaded hours and resets the balance difference to ±0."
                                } else {
                                    "Korvaa tämän listan tallennetut vertailutunnit nyt näkyvillä tunneilla ja nollaa saldon erotuksen (±0)."
                                }
                            }
                            setTextColor(Color.parseColor(UiStyleHelper.textSecondaryHex(context)))
                            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
                            setPadding(0, dp(8), 0, dp(14))
                            UiStyleHelper.applyTabularNums(this)
                        }
                    )
                    val cDialog = UiStyleHelper.createBottomSheetDialog(context, cRoot)
                    val cRow = LinearLayout(context).apply {
                        orientation = HORIZONTAL
                    }
                    val btnConfirm = Button(context).apply {
                        text = if (isRemove) {
                            if (en) "Remove" else "Poista"
                        } else {
                            if (en) "Update" else "Päivitä"
                        }
                        isAllCaps = false
                        setTextColor(Color.WHITE)
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
                        setTypeface(null, Typeface.BOLD)
                        background = if (isRemove) {
                            UiStyleHelper.rippleGradientRoundedBg(context, "#DC2626", "#991B1B", 12f)
                        } else {
                            UiStyleHelper.rippleGradientRoundedBg(context, "#2090D8", "#1675B5", 12f)
                        }
                        setOnClickListener {
                            cDialog.dismiss()
                            if (isRemove) {
                                PeriodBalanceManager.removeBaseline(context, periodStart)
                                dialog.dismiss()
                                renderCalendarGridIfChanged(forceRender = true)
                                Toast.makeText(
                                    context,
                                    if (en) "Period balance cleared" else "Jakson saldoseuranta poistettu",
                                    Toast.LENGTH_SHORT
                                ).show()
                            } else if (PeriodBalanceManager.saveManualBaseline(context, periodStart, periodEnd, combinedMap)) {
                                dialog.dismiss()
                                renderCalendarGridIfChanged(forceRender = true)
                                Toast.makeText(
                                    context,
                                    if (en) "Comparison hours updated" else "Vertailutunnit päivitetty",
                                    Toast.LENGTH_SHORT
                                ).show()
                            }
                        }
                    }
                    val btnCancel = Button(context).apply {
                        text = if (en) "Cancel" else "Peruuta"
                        isAllCaps = false
                        setTextColor(Color.parseColor(UiStyleHelper.textMutedHex(context)))
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
                        background = UiStyleHelper.rippleHairlineBg(context, btnBg, 12f)
                        setOnClickListener { cDialog.dismiss() }
                    }
                    cRow.addView(btnConfirm, LayoutParams(0, dp(42), 1f).apply { marginEnd = dp(8) })
                    cRow.addView(btnCancel, LayoutParams(0, dp(42), 1f))
                    cRoot.addView(cRow)
                    cDialog.show()
                }

                val btnResetBase = Button(context).apply {
                    text = if (en) "Update comparison hours" else "Päivitä vertailutunnit"
                    isAllCaps = false
                    setTextColor(Color.parseColor(UiStyleHelper.accentHex(context)))
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                    setTypeface(null, Typeface.BOLD)
                    background = UiStyleHelper.rippleHairlineBg(context, btnBg, 10f)
                    setPadding(dp(8), dp(4), dp(8), dp(4))
                    minHeight = 0
                    minimumHeight = dp(36)
                    setOnClickListener { showBalanceConfirmDialog(isRemove = false) }
                }
                val btnClearBase = Button(context).apply {
                    val (negBg, negBd, negFg) = UiStyleHelper.negativeColors(context)
                    text = if (en) "Remove tracking" else "Poista seuranta"
                    isAllCaps = false
                    setTextColor(Color.parseColor(negFg))
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                    setTypeface(null, Typeface.BOLD)
                    background = UiStyleHelper.rippleHairlineBg(context, negBg, 10f, "#33F87171", negBd)
                    setPadding(dp(8), dp(4), dp(8), dp(4))
                    minHeight = 0
                    minimumHeight = dp(36)
                    setOnClickListener { showBalanceConfirmDialog(isRemove = true) }
                }
"""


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

    if "fun showBalanceConfirmDialog(" in text:
        print("  [OK - jo sovellettu] NativeShiftsView: vertailutuntien ja seurannan varmistusdialogit")
    elif TARGET_BALANCE_BUTTONS in text:
        text = text.replace(TARGET_BALANCE_BUTTONS, NEW_BALANCE_BUTTONS, 1)
        print("  [PÄIVITETTY] NativeShiftsView: lisätty varmistusdialogit vertailutunneille ja seurannan poistolle")
    else:
        print("  [VAROITUS - kohdetta ei löytynyt] NativeShiftsView")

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
        next_v = old_v + 1
        text = text[:m_code.start()] + f"versionCode = {next_v}" + text[m_code.end():]
        print(f"  [PÄIVITETTY] versionCode {old_v} -> {next_v}")
    m_name = re.search(r'versionName\s*=\s*"(\d+)\.(\d+)\.(\d+)"', text)
    if m_name:
        maj, minor, patch_n = int(m_name.group(1)), int(m_name.group(2)), int(m_name.group(3))
        next_p = patch_n + 1
        text = text[:m_name.start()] + f'versionName = "{maj}.{minor}.{next_p}"' + text[m_name.end():]
        print(f'  [PÄIVITETTY] versionName "{maj}.{minor}.{patch_n}" -> "{maj}.{minor}.{next_p}"')
    if text != orig:
        write_text_keep_nl(path, text, nl)
        return True
    return False


def main() -> int:
    changed = 0
    nsv_p = find_file("NativeShiftsView.kt")
    if nsv_p is None:
        print("[VIRHE] NativeShiftsView.kt ei löytynyt")
        return 1
    print(f"Käsitellään: {nsv_p}")
    if patch_native_shifts_view(nsv_p):
        changed += 1

    gr_p = find_file("build.gradle.kts")
    if gr_p is not None:
        print(f"Käsitellään: {gr_p}")
        if patch_build_gradle(gr_p, should_bump=(changed > 0)):
            changed += 1

    print(f"\nValmis! Muokattuja tiedostoja: {changed}.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
