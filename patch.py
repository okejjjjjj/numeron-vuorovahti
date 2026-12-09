#!/usr/bin/env python3
# Numeron Vuorovahti - Seuraava vuoro -tiivistys, leimausten tasaus & jakso-otsikon siistiminen (patch.py)
#
# 1. NativeStampShiftLogic.kt + values-fi/strings.xml + values/strings.xml:
#    - Lyhentää Seuraava vuoro -tekstin: jos seuraava vuoro on 0–6 päivän sisällä,
#      näytetään vain viikonpäivä (esim. "To") ilman päivämäärää ja ilman "klo"-sanaa.
#    - Viimeisimmät leimaukset: tasaa kellonajat tarkasti päällekkäin (kiinteä sarake,
#      oikealle tasattu) ja antaa Sisään-/Ulos-pillereille saman kiinteän leveyden (78 dp).
# 2. NativeShiftsGridRenderer.kt:
#    - Jakson otsikkopalkin oikeassa reunassa näytetään vain vuorojen määrä ja jakauma,
#      kun saldoseurannan alkutunnit (periodBalance != null) näkyvät jo vasemmalla.
#      Jos saldoseuranta ei ole käytössä, näytetään myös tunnit.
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


def ensure_import(text: str, imp: str) -> str:
    if f"import {imp}" in text:
        return text
    lines = text.splitlines()
    last_imp_idx = -1
    for idx, line in enumerate(lines):
        if line.startswith("import "):
            last_imp_idx = idx
    if last_imp_idx >= 0:
        lines = lines[: last_imp_idx + 1] + [f"import {imp}"] + lines[last_imp_idx + 1 :]
        return "\n".join(lines) + ("\n" if text.endswith("\n") else "")
    return text


def patch_stamp_shift_logic(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    text = ensure_import(text, "java.time.temporal.ChronoUnit")

    # 1. Shorter next shift text: weekday only if within 0..6 days, no "klo"
    old_next = """internal fun NativeStampView.formatNextUpcomingShiftText(model: NextShiftDisplayModel?): String? {
    if (model == null) return null
    val dow = ShiftDomainUtils.getWeekdaysShort(context)[model.startDate.dayOfWeek.value - 1]
    val datePart = model.startDate.format(NativeStampView.FMT_SHORT_DATE)
    val timePart = "${model.startTime.format(NativeStampView.FMT_TIME)}–${model.endTimeText}"
    val locPart = model.location.takeIf { it.isNotBlank() }?.let { " • $it" }.orEmpty()
    return DemoModeHelper.str(context, R.string.stamp_next_shift, dow, datePart, timePart, locPart)
}"""

    new_next = """internal fun NativeStampView.formatNextUpcomingShiftText(model: NextShiftDisplayModel?): String? {
    if (model == null) return null
    val daysAhead = ChronoUnit.DAYS.between(LocalDate.now(), model.startDate)
    val dow = ShiftDomainUtils.getWeekdaysShort(context)[model.startDate.dayOfWeek.value - 1]
    val whenPart = if (daysAhead in 0L..6L) {
        dow
    } else {
        "$dow ${model.startDate.format(NativeStampView.FMT_SHORT_DATE)}"
    }
    val timePart = "${model.startTime.format(NativeStampView.FMT_TIME)}–${model.endTimeText}"
    val locPart = model.location.takeIf { it.isNotBlank() }?.let { " • $it" }.orEmpty()
    return DemoModeHelper.str(context, R.string.stamp_next_shift, whenPart, timePart, locPart)
}"""

    if "val daysAhead = ChronoUnit.DAYS.between(" not in text and old_next in text:
        text = text.replace(old_next, new_next, 1)

    # 2. Latest stamps alignment: aligned times + equal width In/Out pills
    old_row_cols = """        val dayTv = TextView(context).apply {
            text = row.dayText.trim()
            setTextColor(secondaryColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            UiStyleHelper.applyTabularNums(this)
        }
        rowView.addView(dayTv, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1.2f))

        val timeTv = TextView(context).apply {
            text = row.timeText
            setTextColor(strongColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f)
            setTypeface(typeface, Typeface.BOLD)
            UiStyleHelper.applyTabularNums(this)
        }
        rowView.addView(timeTv, LayoutParams(0, LayoutParams.WRAP_CONTENT, 0.8f))"""

    new_row_cols = """        val dayTv = TextView(context).apply {
            text = row.dayText.trim()
            setTextColor(secondaryColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            UiStyleHelper.applyTabularNums(this)
        }
        rowView.addView(dayTv, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))

        val timeTv = TextView(context).apply {
            text = row.timeText
            gravity = Gravity.END
            setTextColor(strongColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f)
            setTypeface(typeface, Typeface.BOLD)
            UiStyleHelper.applyTabularNums(this)
        }
        rowView.addView(
            timeTv,
            LayoutParams(dp(56), LayoutParams.WRAP_CONTENT).apply {
                marginEnd = dp(14)
            }
        )"""

    if "LayoutParams(dp(56), LayoutParams.WRAP_CONTENT)" not in text and old_row_cols in text:
        text = text.replace(old_row_cols, new_row_cols, 1)

    old_badge_layout = """            gravity = Gravity.CENTER_VERTICAL
            compoundDrawablePadding = dp(5)
            setCompoundDrawables(
                UiStyleHelper.tintedIconDrawable(context, dirIconRes, badgeFgHex, 13),
                null,
                null,
                null
            )
            background = UiStyleHelper.hairlineBg(context, badgeBg, 9f, badgeBorder)
            setPadding(dp(9), dp(4), dp(10), dp(4))
        }
        rowView.addView(dirBadge, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT))"""

    new_badge_layout = """            gravity = Gravity.CENTER
            compoundDrawablePadding = dp(5)
            setCompoundDrawables(
                UiStyleHelper.tintedIconDrawable(context, dirIconRes, badgeFgHex, 13),
                null,
                null,
                null
            )
            background = UiStyleHelper.hairlineBg(context, badgeBg, 9f, badgeBorder)
            setPadding(dp(8), dp(4), dp(8), dp(4))
        }
        rowView.addView(dirBadge, LayoutParams(dp(78), LayoutParams.WRAP_CONTENT))"""

    if "LayoutParams(dp(78), LayoutParams.WRAP_CONTENT)" not in text and old_badge_layout in text:
        text = text.replace(old_badge_layout, new_badge_layout, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] NativeStampShiftLogic.kt")
        return True
    print("  [OK - jo sovellettu] NativeStampShiftLogic.kt")
    return False


def patch_strings_xml(path: Path, old_line: str, new_line: str, label: str) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text
    if old_line in text:
        text = text.replace(old_line, new_line, 1)
    if text != orig:
        write_text_keep_nl(path, text, nl)
        print(f"  [PÄIVITETTY] {label}")
        return True
    print(f"  [OK - jo sovellettu] {label}")
    return False


def patch_grid_renderer(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    old_htv = """                val hTv = TextView(context).apply {
                    text = "${pStats.shiftCount} $unitShort • $pHours h$pBreakdownSuffix\""""

    new_htv = """                val hTv = TextView(context).apply {
                    text = if (periodBalance != null) {
                        "${pStats.shiftCount} $unitShort$pBreakdownSuffix"
                    } else {
                        "${pStats.shiftCount} $unitShort • $pHours h$pBreakdownSuffix"
                    }"""

    if "text = if (periodBalance != null)" not in text and old_htv in text:
        text = text.replace(old_htv, new_htv, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] NativeShiftsGridRenderer.kt")
        return True
    print("  [OK - jo sovellettu] NativeShiftsGridRenderer.kt")
    return False


def main() -> int:
    root = find_repo_root()
    if root is None:
        print("[VIRHE] Projektin juurihakemistoa ei löytynyt.")
        return 1

    pkg = root / "app/src/main/java/fi/numeron/vuorovahti"
    res = root / "app/src/main/res"
    changed = 0

    if patch_stamp_shift_logic(pkg / "NativeStampShiftLogic.kt"):
        changed += 1
    if patch_strings_xml(
        res / "values-fi/strings.xml",
        '<string name="stamp_next_shift">Seuraava vuoro: %1$s %2$s klo %3$s%4$s</string>',
        '<string name="stamp_next_shift">Seuraava vuoro: %1$s %2$s%3$s</string>',
        "values-fi/strings.xml",
    ):
        changed += 1
    if patch_strings_xml(
        res / "values/strings.xml",
        '<string name="stamp_next_shift">Next shift: %1$s %2$s %3$s%4$s</string>',
        '<string name="stamp_next_shift">Next shift: %1$s %2$s%3$s</string>',
        "values/strings.xml",
    ):
        changed += 1
    if patch_grid_renderer(pkg / "NativeShiftsGridRenderer.kt"):
        changed += 1

    print(f"\nValmis! Muokattuja tiedostoja: {changed}.")
    print("Huom: app/build.gradle.kts-versiota ei korotettu, koska build.yml hoitaa versionkorotuksen.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
