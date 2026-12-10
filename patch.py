#!/usr/bin/env python3
# Numeron Vuorovahti - Demotilan leimausten kieliriippumattomuus, päivämäärien yhtenäistäminen & toivetyyppien englanninkieliset käännökset (patch.py)
#
# 1. DemoModeHelper.kt:
#    - Korvaa demotilan leimaushistorian kovakoodatut "Sisään"/"Ulos"-tekstit
#      kieliriippumattomilla "IN"/"OUT"-tunnisteilla (lukee silti myös vanhat
#      "Sisään"/"In"-rivit yhteensopivuuden säilyttämiseksi).
#    - Yhtenäistää demotilan leimausrivien päivämäärän muotoon d.M.yyyy (FMT_DATE_SINGLE).
# 2. NativeStampShiftLogic.kt:
#    - Yhtenäistää viimeisimpien leimausten päivämäärät muotoon d.M.yyyy (esim. 6.12.2026),
#      jolloin 06.12.2026 ja 6.12.2026 eivät enää vaihtele keskenään.
# 3. ShiftRequestsHelper.kt, NativeRequestsFormSheet.kt & NativeRequestsView.kt:
#    - Lisää ShiftRequestsHelper.translateRequestTypeLabel(context, rawLabel) -funktion,
#      joka kääntää kaikki yleiset toivetyypit englanniksi (Aamu tai vapaa, Aamuvuoro,
#      Ei aamuvuoroa, Ei iltavuoroa, Ei pitkää päivää, Ei vapaapäivää, Ei yövuoroa,
#      Ilta tai vapaa, Iltavuoro, Koulutus, Lyhennys (päivätyö), Pitkä päivä, U-Vuoro,
#      Vapaapäivä, Viikonloppuvapaa (la&su), Yö tai vapaa, Yövuoro) koskematta
#      taustalla oleviin ID-arvoihin.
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


def patch_demo_mode_helper(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    replacements = [
        (
            '"$dStr | $eStr | Ulos\\n$dStr | $sStr | Sisään"',
            '"$dStr | $eStr | OUT\\n$dStr | $sStr | IN"',
        ),
        (
            '"$prev | 15:00 | Ulos\\n$prev | 07:00 | Sisään"',
            '"$prev | 15:00 | OUT\\n$prev | 07:00 | IN"',
        ),
        (
            '        val dirFi = if (wantIn) "Sisään" else "Ulos"\n        val newHistory = ("$nowDate | $nowTime | $dirFi\\n$oldHistory")',
            '        val dirToken = if (wantIn) "IN" else "OUT"\n        val newHistory = ("$nowDate | $nowTime | $dirToken\\n$oldHistory")',
        ),
        (
            'val isIn = parts[2].equals("Sisään", true) || parts[2].equals("In", true)',
            'val isIn = parts[2].equals("IN", true) || parts[2].equals("Sisään", true)',
        ),
        (
            '"${d.format(FMT_FULL_DATE)} | ${t.format(FMT_TIME)} | ${if (isIn) "Sisään" else "Ulos"}"',
            '"${d.format(FMT_FULL_DATE)} | ${t.format(FMT_TIME)} | ${if (isIn) "IN" else "OUT"}"',
        ),
        (
            'val dayDisplay = if (d == today) str(context, R.string.ui_0f2d125f) else d.format(FMT_FULL_DATE)',
            'val dayDisplay = if (d == today) str(context, R.string.ui_0f2d125f) else d.format(ShiftDomainUtils.FMT_DATE_SINGLE)',
        ),
    ]
    for old, new in replacements:
        if old in text:
            text = text.replace(old, new, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] DemoModeHelper.kt")
        return True
    print("  [OK - jo sovellettu] DemoModeHelper.kt")
    return False


def patch_stamp_shift_logic(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    old_day_tv = """        val dayTv = TextView(context).apply {
            text = row.dayText.trim()"""
    new_day_tv = """        val rawDayText = row.dayText.trim()
        val parsedDayDate = ShiftDomainUtils.parseStampHistoryDate(rawDayText)
        val normalizedDayText = if (parsedDayDate != null && rawDayText.contains('.')) {
            parsedDayDate.format(ShiftDomainUtils.FMT_DATE_SINGLE)
        } else {
            rawDayText
        }
        val dayTv = TextView(context).apply {
            text = normalizedDayText"""

    if "val normalizedDayText =" not in text and old_day_tv in text:
        text = text.replace(old_day_tv, new_day_tv, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] NativeStampShiftLogic.kt")
        return True
    print("  [OK - jo sovellettu] NativeStampShiftLogic.kt")
    return False


def patch_shift_requests_helper(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    if "fun translateRequestTypeLabel(" not in text:
        anchor = "    fun preload(context: Context) {"
        helper = """    private val FI_TO_EN_REQUEST_TYPES: Map<String, String> = mapOf(
        "aamu tai vapaa" to "Morning or day off",
        "aamuvuoro" to "Morning shift",
        "ei aamuvuoroa" to "No morning shift",
        "ei iltavuoroa" to "No evening shift",
        "ei pitkää päivää" to "No long day",
        "ei vapaapäivää" to "No day off",
        "ei yövuoroa" to "No night shift",
        "ilta tai vapaa" to "Evening or day off",
        "iltavuoro" to "Evening shift",
        "koulutus" to "Training",
        "lyhennys (päivätyö)" to "Shortened day (day work)",
        "pitkä päivä" to "Long day",
        "u-vuoro" to "U-shift",
        "vapaapäivä" to "Day off",
        "viikonloppuvapaa (la&su)" to "Weekend off (Sat & Sun)",
        "yö tai vapaa" to "Night or day off",
        "yövuoro" to "Night shift"
    )

    fun translateRequestTypeLabel(context: Context, rawLabel: String): String {
        val trimmed = rawLabel.trim()
        if (trimmed.isEmpty() || !DemoModeHelper.isEnglish(context)) return trimmed
        return FI_TO_EN_REQUEST_TYPES[trimmed.lowercase()] ?: trimmed
    }

    fun preload(context: Context) {"""
        if anchor in text:
            text = text.replace(anchor, helper, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] ShiftRequestsHelper.kt")
        return True
    print("  [OK - jo sovellettu] ShiftRequestsHelper.kt")
    return False


def patch_requests_form_sheet(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    replacements = [
        (
            "            btnType.text = currentOpt.label",
            "            btnType.text = ShiftRequestsHelper.translateRequestTypeLabel(context, currentOpt.label)",
        ),
        (
            "                    text = opt.label",
            "                    text = ShiftRequestsHelper.translateRequestTypeLabel(context, opt.label)",
        ),
        (
            "                                btnType.text = opt.label",
            "                                btnType.text = ShiftRequestsHelper.translateRequestTypeLabel(context, opt.label)",
        ),
        (
            "                                        btnType.text = opt.label",
            "                                        btnType.text = ShiftRequestsHelper.translateRequestTypeLabel(context, opt.label)",
        ),
    ]
    for old, new in replacements:
        if old in text:
            text = text.replace(old, new, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] NativeRequestsFormSheet.kt")
        return True
    print("  [OK - jo sovellettu] NativeRequestsFormSheet.kt")
    return False


def patch_requests_view(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    old_type = "                text = item.type"
    new_type = "                text = ShiftRequestsHelper.translateRequestTypeLabel(context, item.type)"
    if old_type in text:
        text = text.replace(old_type, new_type, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] NativeRequestsView.kt")
        return True
    print("  [OK - jo sovellettu] NativeRequestsView.kt")
    return False


def main() -> int:
    root = find_repo_root()
    if root is None:
        print("[VIRHE] Projektin juurihakemistoa ei löytynyt.")
        return 1

    pkg = root / "app/src/main/java/fi/numeron/vuorovahti"
    changed = 0
    for fname, fn in [
        ("DemoModeHelper.kt", patch_demo_mode_helper),
        ("NativeStampShiftLogic.kt", patch_stamp_shift_logic),
        ("ShiftRequestsHelper.kt", patch_shift_requests_helper),
        ("NativeRequestsFormSheet.kt", patch_requests_form_sheet),
        ("NativeRequestsView.kt", patch_requests_view),
    ]:
        p = pkg / fname
        if not p.exists():
            print(f"[VIRHE] Tiedostoa ei löytynyt: {fname}")
            return 1
        if fn(p):
            changed += 1

    print(f"\nValmis! Muokattuja tiedostoja: {changed}.")
    print("Huom: app/build.gradle.kts-versiota ei korotettu, koska build.yml hoitaa versionkorotuksen.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
