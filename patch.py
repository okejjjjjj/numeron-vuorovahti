#!/usr/bin/env python3
"""
Numeron Vuorovahti (V2-with-light-theme) – Työvuorolistapalkin nuolikuvake (patch_period_bar_chevron.py):
- NativeShiftsView.kt:
  * Muuttaa 3 viikon työvuorolistapalkin (periodBar) vaakasuuntaiseksi (HORIZONTAL, CENTER_VERTICAL)
    ja sijoittaa tekstirivit sisempään pystysarakkeeseen (weight = 1f)
  * Lisää oikeaan reunaan ic_chevron_small -nuolikuvakkeen (14x14 dp, textMutedHex), jotta
    palkin painettavuus (jaksoyhteenveto, saldopohja ja SOTE-TES-lisät) näkyy selkeästi
  * Kaventaa oikean reunan pehmusteen (10 dp -> 6 dp) ja lisää yksirivisen katkaisun (maxLines = 1,
    ellipsize = END) tuntikoosteelle ja alkup.-riville kapeiden näyttöjen varmistamiseksi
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
    if new in content:
        print(f"  [OK - jo sovellettu] {label}")
        return content
    if old in content:
        print(f"  [PÄIVITETTY] {label}")
        return content.replace(old, new, 1)
    print(f"  [VAROITUS - kohdetta ei löytynyt] {label}")
    return content


def patch_native_shifts_view(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    old_period_bar = """                val periodBar = LinearLayout(context).apply {
                    orientation = VERTICAL
                    background = UiStyleHelper.softPeriodBarBg(
                        context = context,
                        fillHex = if (isPeriodStartRow) UiStyleHelper.periodBarStartHex(context) else UiStyleHelper.periodBarMidHex(context),
                        leftAccentHex = periodAccentHex
                    )
                    setPadding(dp(10), dp(5), dp(10), dp(5))
                    setOnClickListener {
                        showPeriodSummaryDialog(periodStart, periodEnd, pStats, periodBalance, combinedMap)
                    }
                }

                val topLine = LinearLayout(context).apply {
                    orientation = HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                }
                val labelPrefix = if (en) "Period" else "Työvuorolista"
                val rangeText = "${periodStart.format(shortDateFmt)}–${periodEnd.format(shortDateFmt)}"
                val pTv = TextView(context).apply {
                    text = "$labelPrefix $rangeText"
                    setTextColor(Color.parseColor(if (isPeriodStartRow) periodAccentHex else UiStyleHelper.textMutedHex(context)))
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
                    setTypeface(null, if (isPeriodStartRow) Typeface.BOLD else Typeface.NORMAL)
                    UiStyleHelper.applyTabularNums(this)
                }
                topLine.addView(pTv, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT))

                if (pStats.shiftCount > 0) {
                    val pHours = ScheduleShareHelper.formatHours(pStats.totalMinutes, en)
                    val unitShort = if (en) "sh" else "v"
                    val pBreakdownParts = mutableListOf<String>()
                    if (pStats.morningCount > 0) pBreakdownParts.add(if (en) "${pStats.morningCount} morn" else "${pStats.morningCount} aamu")
                    if (pStats.eveningCount > 0) pBreakdownParts.add(if (en) "${pStats.eveningCount} eve" else "${pStats.eveningCount} ilta")
                    if (pStats.nightCount > 0) pBreakdownParts.add(if (en) "${pStats.nightCount} night" else "${pStats.nightCount} yö")
                    val pBreakdownSuffix = if (pBreakdownParts.isNotEmpty()) " • ${pBreakdownParts.joinToString(" / ")}" else ""

                    val hTv = TextView(context).apply {
                        text = "${pStats.shiftCount} $unitShort • $pHours h$pBreakdownSuffix"
                        gravity = Gravity.END
                        setTextColor(Color.parseColor(if (isPeriodStartRow) UiStyleHelper.textSoftHex(context) else UiStyleHelper.textMutedHex(context)))
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f)
                        setTypeface(null, Typeface.BOLD)
                        UiStyleHelper.applyTabularNums(this)
                    }
                    topLine.addView(
                        hTv,
                        LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f).apply {
                            marginStart = dp(6)
                        }
                    )
                }
                periodBar.addView(topLine, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

                if (periodBalance != null) {
                    val balRow = LinearLayout(context).apply {
                        orientation = HORIZONTAL
                        gravity = Gravity.CENTER_VERTICAL
                        setPadding(0, dp(2), 0, 0)
                    }
                    val planH = PeriodBalanceManager.formatHoursDecimal(periodBalance.plannedMinutes, en)
                    val sickTag = if (periodBalance.creditedSickDays > 0) {
                        if (en) " • ${periodBalance.creditedSickDays} SL credited" else " • ${periodBalance.creditedSickDays} SL hyvitetty"
                    } else {
                        ""
                    }
                    val origTv = TextView(context).apply {
                        text = (if (en) "Plan $planH h" else "Alkup. $planH h") + sickTag
                        setTextColor(Color.parseColor(UiStyleHelper.textMutedHex(context)))
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 9.5f)
                        UiStyleHelper.applyTabularNums(this)
                    }
                    balRow.addView(origTv, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))

                    val signedStr = PeriodBalanceManager.formatSignedHours(periodBalance.diffMinutes, en)
                    val balColorHex = when {
                        periodBalance.diffMinutes > 0 -> UiStyleHelper.positiveTextHex(context)
                        periodBalance.diffMinutes < 0 -> UiStyleHelper.negativeTextHex(context)
                        else -> UiStyleHelper.textMutedHex(context)
                    }
                    val balTv = TextView(context).apply {
                        text = if (en) "Bal $signedStr" else "Saldo $signedStr"
                        setTextColor(Color.parseColor(balColorHex))
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f)
                        setTypeface(null, Typeface.BOLD)
                        UiStyleHelper.applyTabularNums(this)
                    }
                    balRow.addView(balTv, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT))
                    periodBar.addView(balRow, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
                }"""

    new_period_bar = """                val periodBar = LinearLayout(context).apply {
                    orientation = HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    background = UiStyleHelper.softPeriodBarBg(
                        context = context,
                        fillHex = if (isPeriodStartRow) UiStyleHelper.periodBarStartHex(context) else UiStyleHelper.periodBarMidHex(context),
                        leftAccentHex = periodAccentHex
                    )
                    setPadding(dp(10), dp(5), dp(6), dp(5))
                    setOnClickListener {
                        showPeriodSummaryDialog(periodStart, periodEnd, pStats, periodBalance, combinedMap)
                    }
                }

                val periodContent = LinearLayout(context).apply {
                    orientation = VERTICAL
                }

                val topLine = LinearLayout(context).apply {
                    orientation = HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                }
                val labelPrefix = if (en) "Period" else "Työvuorolista"
                val rangeText = "${periodStart.format(shortDateFmt)}–${periodEnd.format(shortDateFmt)}"
                val pTv = TextView(context).apply {
                    text = "$labelPrefix $rangeText"
                    setTextColor(Color.parseColor(if (isPeriodStartRow) periodAccentHex else UiStyleHelper.textMutedHex(context)))
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
                    setTypeface(null, if (isPeriodStartRow) Typeface.BOLD else Typeface.NORMAL)
                    maxLines = 1
                    UiStyleHelper.applyTabularNums(this)
                }
                topLine.addView(pTv, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT))

                if (pStats.shiftCount > 0) {
                    val pHours = ScheduleShareHelper.formatHours(pStats.totalMinutes, en)
                    val unitShort = if (en) "sh" else "v"
                    val pBreakdownParts = mutableListOf<String>()
                    if (pStats.morningCount > 0) pBreakdownParts.add(if (en) "${pStats.morningCount} morn" else "${pStats.morningCount} aamu")
                    if (pStats.eveningCount > 0) pBreakdownParts.add(if (en) "${pStats.eveningCount} eve" else "${pStats.eveningCount} ilta")
                    if (pStats.nightCount > 0) pBreakdownParts.add(if (en) "${pStats.nightCount} night" else "${pStats.nightCount} yö")
                    val pBreakdownSuffix = if (pBreakdownParts.isNotEmpty()) " • ${pBreakdownParts.joinToString(" / ")}" else ""

                    val hTv = TextView(context).apply {
                        text = "${pStats.shiftCount} $unitShort • $pHours h$pBreakdownSuffix"
                        gravity = Gravity.END
                        setTextColor(Color.parseColor(if (isPeriodStartRow) UiStyleHelper.textSoftHex(context) else UiStyleHelper.textMutedHex(context)))
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f)
                        setTypeface(null, Typeface.BOLD)
                        maxLines = 1
                        ellipsize = TextUtils.TruncateAt.END
                        UiStyleHelper.applyTabularNums(this)
                    }
                    topLine.addView(
                        hTv,
                        LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f).apply {
                            marginStart = dp(6)
                        }
                    )
                }
                periodContent.addView(topLine, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

                if (periodBalance != null) {
                    val balRow = LinearLayout(context).apply {
                        orientation = HORIZONTAL
                        gravity = Gravity.CENTER_VERTICAL
                        setPadding(0, dp(2), 0, 0)
                    }
                    val planH = PeriodBalanceManager.formatHoursDecimal(periodBalance.plannedMinutes, en)
                    val sickTag = if (periodBalance.creditedSickDays > 0) {
                        if (en) " • ${periodBalance.creditedSickDays} SL credited" else " • ${periodBalance.creditedSickDays} SL hyvitetty"
                    } else {
                        ""
                    }
                    val origTv = TextView(context).apply {
                        text = (if (en) "Plan $planH h" else "Alkup. $planH h") + sickTag
                        setTextColor(Color.parseColor(UiStyleHelper.textMutedHex(context)))
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 9.5f)
                        maxLines = 1
                        ellipsize = TextUtils.TruncateAt.END
                        UiStyleHelper.applyTabularNums(this)
                    }
                    balRow.addView(origTv, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f).apply {
                        marginEnd = dp(6)
                    })

                    val signedStr = PeriodBalanceManager.formatSignedHours(periodBalance.diffMinutes, en)
                    val balColorHex = when {
                        periodBalance.diffMinutes > 0 -> UiStyleHelper.positiveTextHex(context)
                        periodBalance.diffMinutes < 0 -> UiStyleHelper.negativeTextHex(context)
                        else -> UiStyleHelper.textMutedHex(context)
                    }
                    val balTv = TextView(context).apply {
                        text = if (en) "Bal $signedStr" else "Saldo $signedStr"
                        setTextColor(Color.parseColor(balColorHex))
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f)
                        setTypeface(null, Typeface.BOLD)
                        maxLines = 1
                        UiStyleHelper.applyTabularNums(this)
                    }
                    balRow.addView(balTv, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT))
                    periodContent.addView(balRow, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
                }

                periodBar.addView(periodContent, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
                val periodArrow = ImageView(context).apply {
                    setImageDrawable(
                        UiStyleHelper.tintedIconDrawable(
                            context,
                            R.drawable.ic_chevron_small,
                            UiStyleHelper.textMutedHex(context)
                        )
                    )
                    scaleType = ImageView.ScaleType.CENTER_INSIDE
                }
                periodBar.addView(
                    periodArrow,
                    LayoutParams(dp(14), dp(14)).apply {
                        marginStart = dp(4)
                    }
                )"""

    text = replace_once(
        text,
        old_period_bar,
        new_period_bar,
        "NativeShiftsView: 3 viikon työvuorolistapalkin oikean reunan nuolikuvake (>)"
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
