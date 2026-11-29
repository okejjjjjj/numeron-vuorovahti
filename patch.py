#!/usr/bin/env python3
"""
Numeron Vuorovahti (V2) – Kuukausisaldon poisto & nollalisärivien piilotus (patch_month_summary_and_allowances.py):
- NativeShiftsView.kt:
  * Poistaa kuukausitason saldopillerin (txtSummaryBalance, monthBalanceDiff, monthHasTrackedBalance)
    kuukausikoostekortista – saldoseuranta säilyy vain 3 viikon työvuorolistatasolla
  * Korvaa kuukausikoostekortin oikean reunan saldopillerin hillityllä "Lisät"-vihjeellä nuolen viereen
  * Piilottaa buildAllowanceCardView()-kortista kaikki haittatyölisärivit, joiden arvo on 0 min
    (koskee sekä kuukausi- että 3 viikon jaksoyhteenvetoa); jos lisiä ei ole lainkaan, näytetään
    yksi selkeä tekstirivi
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


def patch_native_shifts_view(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    # 1. Vaihda txtSummaryBalance -> txtSummaryHint (hillitty "Lisät"-teksti nuolen viereen)
    text = replace_once(
        text,
        "    private val txtSummarySub: TextView\n    private val txtSummaryBalance: TextView",
        "    private val txtSummarySub: TextView\n    private val txtSummaryHint: TextView",
        "NativeShiftsView: txtSummaryBalance -> txtSummaryHint kenttä"
    )

    old_sum_bal_view = """        txtSummaryBalance = TextView(context).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setTypeface(null, Typeface.BOLD)
            setPadding(dp(10), dp(5), dp(10), dp(5))
            visibility = View.GONE
            UiStyleHelper.applyTabularNums(this)
        }
        monthSummaryCard.addView(
            txtSummaryBalance,
            LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply {
                marginStart = dp(8)
            }
        )"""

    new_sum_hint_view = """        txtSummaryHint = TextView(context).apply {
            setTextColor(Color.parseColor("#94A3B8"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setTypeface(null, Typeface.BOLD)
        }
        monthSummaryCard.addView(
            txtSummaryHint,
            LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply {
                marginStart = dp(8)
            }
        )"""

    text = replace_once(
        text,
        old_sum_bal_view,
        new_sum_hint_view,
        "NativeShiftsView: kuukausikortin saldopilleri korvattu Lisät-vihjeellä"
    )

    # 2. Päivitä updateLocalizedLabels asettamaan txtSummaryHint ("Allowances" / "Lisät")
    old_loc = """        btnToday.text = if (en) "Today" else "Tänään"
        btnShare.text = if (en) "Share" else "Jaa"
    }"""

    new_loc = """        btnToday.text = if (en) "Today" else "Tänään"
        btnShare.text = if (en) "Share" else "Jaa"
        txtSummaryHint.text = if (en) "Allowances" else "Lisät"
    }"""

    text = replace_once(
        text,
        old_loc,
        new_loc,
        "NativeShiftsView: updateLocalizedLabels txtSummaryHint"
    )

    # 3. Poista kuukausitason saldolaskenta renderCalendarGrid()-funktiosta
    old_month_vars = """        var eveningCount = 0
        var nightCount = 0
        var monthBalanceDiff = 0
        var monthHasTrackedBalance = false

        var isFirstWeekRow = true"""

    new_month_vars = """        var eveningCount = 0
        var nightCount = 0

        var isFirstWeekRow = true"""

    text = replace_once(
        text,
        old_month_vars,
        new_month_vars,
        "NativeShiftsView: poista monthBalanceDiff/monthHasTrackedBalance muuttujat"
    )

    old_day_bal_accum = """                val dayBalance = periodBalance?.dayDetails?.get(date)
                if (isCurrentMonth && periodBalance != null) {
                    monthHasTrackedBalance = true
                    if (dayBalance != null) {
                        monthBalanceDiff += dayBalance.diffMinutes
                    }
                }
                val shortRestMins ="""

    new_day_bal_accum = """                val dayBalance = periodBalance?.dayDetails?.get(date)
                val shortRestMins ="""

    text = replace_once(
        text,
        old_day_bal_accum,
        new_day_bal_accum,
        "NativeShiftsView: poista kuukausitason saldokertymä"
    )

    old_month_bal_ui = """            if (balanceEnabled && monthHasTrackedBalance) {
                val signedStr = PeriodBalanceManager.formatSignedHours(monthBalanceDiff, en)
                val balWord = if (en) "Bal" else "Saldo"
                txtSummaryBalance.text = "$balWord $signedStr"
                when {
                    monthBalanceDiff > 0 -> {
                        txtSummaryBalance.setTextColor(Color.parseColor("#4ADE80"))
                        txtSummaryBalance.background = UiStyleHelper.hairlineBg(context, "#102C24", 99f, "#4422C55E")
                    }
                    monthBalanceDiff < 0 -> {
                        txtSummaryBalance.setTextColor(Color.parseColor("#F87171"))
                        txtSummaryBalance.background = UiStyleHelper.hairlineBg(context, "#321820", 99f, "#44F87171")
                    }
                    else -> {
                        txtSummaryBalance.setTextColor(Color.parseColor("#CBD5E1"))
                        txtSummaryBalance.background = UiStyleHelper.hairlineBg(context, UiStyleHelper.headerCellHex(context), 99f)
                    }
                }
                txtSummaryBalance.visibility = View.VISIBLE
            } else {
                txtSummaryBalance.visibility = View.GONE
            }
            monthSummaryCard.visibility = View.VISIBLE"""

    new_month_bal_ui = """            txtSummaryHint.text = if (en) "Allowances" else "Lisät"
            monthSummaryCard.visibility = View.VISIBLE"""

    text = replace_once(
        text,
        old_month_bal_ui,
        new_month_bal_ui,
        "NativeShiftsView: poista kuukausikoosteen saldopillerin piirto"
    )

    # 4. Piilota nollilla olevat haittatyölisärivit buildAllowanceCardView()-funktiossa
    old_allow_rows = """        fun addRow(label: String, mins: Int, accentHex: String) {
            val r = LinearLayout(context).apply {
                orientation = HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, dp(3), 0, dp(3))
            }
            val dot = View(context).apply {
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(Color.parseColor(accentHex))
                }
            }
            r.addView(dot, LayoutParams(dp(7), dp(7)).apply { marginEnd = dp(8) })
            r.addView(
                TextView(context).apply {
                    text = label
                    setTextColor(Color.parseColor("#CBD5E1"))
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                },
                LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f)
            )
            r.addView(
                TextView(context).apply {
                    text = if (mins > 0) ShiftAllowanceHelper.formatMinutesAsHoursAndMins(mins, en) else "0 h"
                    setTextColor(Color.parseColor(if (mins > 0) "#F1F5F9" else "#64748B"))
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                    setTypeface(null, if (mins > 0) Typeface.BOLD else Typeface.NORMAL)
                    UiStyleHelper.applyTabularNums(this)
                }
            )
            box.addView(r, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        }

        addRow(if (en) "Evening 18–22 (15%)" else "Iltatyö 18–22 (15 %)", summary.eveningMinutes, "#F59E0B")
        addRow(if (en) "Night 22–07 (40%)" else "Yötyö 22–07 (40 %)", summary.nightMinutes, "#A855F7")
        addRow(if (en) "Saturday 06–18 (20%)" else "Lauantaityö 06–18 (20 %)", summary.saturdayMinutes, "#38BDF8")
        addRow(if (en) "Sunday / Holiday (100%)" else "Su / pyhä & aatto 18–24 (100 %)", summary.sundayMinutes, "#F87171")"""

    new_allow_rows = """        var shownRows = 0
        fun addRow(label: String, mins: Int, accentHex: String) {
            if (mins <= 0) return
            shownRows++
            val r = LinearLayout(context).apply {
                orientation = HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, dp(3), 0, dp(3))
            }
            val dot = View(context).apply {
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(Color.parseColor(accentHex))
                }
            }
            r.addView(dot, LayoutParams(dp(7), dp(7)).apply { marginEnd = dp(8) })
            r.addView(
                TextView(context).apply {
                    text = label
                    setTextColor(Color.parseColor("#CBD5E1"))
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                },
                LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f)
            )
            r.addView(
                TextView(context).apply {
                    text = ShiftAllowanceHelper.formatMinutesAsHoursAndMins(mins, en)
                    setTextColor(Color.parseColor("#F1F5F9"))
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                    setTypeface(null, Typeface.BOLD)
                    UiStyleHelper.applyTabularNums(this)
                }
            )
            box.addView(r, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        }

        addRow(if (en) "Evening 18–22 (15%)" else "Iltatyö 18–22 (15 %)", summary.eveningMinutes, "#F59E0B")
        addRow(if (en) "Night 22–07 (40%)" else "Yötyö 22–07 (40 %)", summary.nightMinutes, "#A855F7")
        addRow(if (en) "Saturday 06–18 (20%)" else "Lauantaityö 06–18 (20 %)", summary.saturdayMinutes, "#38BDF8")
        addRow(if (en) "Sunday / Holiday (100%)" else "Su / pyhä & aatto 18–24 (100 %)", summary.sundayMinutes, "#F87171")

        if (shownRows == 0) {
            box.addView(
                TextView(context).apply {
                    text = if (en) "No evening, night or weekend allowances" else "Ei ilta-, yö- tai viikonloppulisiä"
                    setTextColor(Color.parseColor("#94A3B8"))
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                    setPadding(0, dp(2), 0, dp(2))
                }
            )
        }"""

    text = replace_once(
        text,
        old_allow_rows,
        new_allow_rows,
        "NativeShiftsView: piilota nollilla olevat haittatyölisärivit"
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

    nsh_path = find_file("NativeShiftsView.kt")
    if nsh_path is None:
        print("[VIRHE] NativeShiftsView.kt ei löytynyt!")
        return 1

    print(f"Käsitellään: {nsh_path}")
    nsh_changed = patch_native_shifts_view(nsh_path)
    if nsh_changed:
        changed += 1

    gr_path = find_file("build.gradle.kts")
    if gr_path is not None:
        print(f"Käsitellään: {gr_path}")
        if patch_build_gradle(gr_path, should_bump=nsh_changed):
            changed += 1
    else:
        print("[EI LÖYTYNYT] build.gradle.kts")

    print(f"\nValmis! Muokattuja tiedostoja: {changed}.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
