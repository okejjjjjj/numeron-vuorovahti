#!/usr/bin/env python3
# Numeron Vuorovahti - Lokalisoinnin viimeistely: vientitiedostonimet, toivetyypit ja hakuavainsanat (patch.py)
#
# 1. values/strings.xml & values-fi/strings.xml:
#    - Lisää `yearly_export_file_prefix` ("yearly-report" / "vuosikooste") ja
#      `share_png_file_prefix` ("shifts" / "vuorolista").
# 2. YearlyReportHelper.kt:
#    - Käyttää lokalisoitua tiedostonimeä sekä PDF- että CSV-viennissä
#      (esim. `yearly-report-2026.pdf` / `vuosikooste-2026.pdf`).
#    - Käyttää `shift_word_one`/`shift_word_many`-resurssia donitsikaavion keskitekstissä.
# 3. ScheduleShareHelper.kt:
#    - Käyttää lokalisoitua PNG-tiedostonimeä (`shifts_...png` / `vuorolista_...png`).
# 4. NativeRequestsView.kt, NativeShiftsSearchSheet.kt, NativeShiftsWeekListSheet.kt,
#    ShiftSummaryCardsHelper.kt, ShiftReminderReceiver.kt:
#    - Kääntää toivetyypit `ShiftRequestsHelper.translateRequestTypeLabel`-metodilla kaikissa
#      näkymissä, suodattimissa, hauissa ja ilmoituksissa.
#    - Lisää englanninkieliset avainsanat (`comp`, `bonus`, `call`, `comm`) kalenterihakuun.
#
# Huom: app/build.gradle.kts-versiota ei koroteta, koska .github/workflows/build.yml hoitaa versionkorotuksen.

import re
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


def patch_strings_xml(path: Path, entries: list[tuple[str, str]], label: str) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text
    to_append = []
    for k, v in entries:
        line = f'    <string name="{k}">{v}</string>'
        pat = re.compile(rf'^[ \t]*<string name="{re.escape(k)}"[^>]*>.*?</string>[ \t]*$', re.MULTILINE | re.DOTALL)
        if pat.search(text):
            text = pat.sub(lambda _m, rep=line: rep, text, count=1)
        else:
            to_append.append(line + "\n")
    if to_append:
        if "</resources>" not in text:
            print(f"  [VIRHE] </resources> ei löytynyt: {label}")
            return False
        text = text.replace("</resources>", "".join(to_append) + "</resources>", 1)
    if text != orig:
        write_text_keep_nl(path, text, nl)
        print(f"  [PÄIVITETTY] {label}")
        return True
    print(f"  [OK - jo sovellettu] {label}")
    return False


def apply_replacements(path: Path, replacements: list[tuple[str, str]], label: str) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text
    for old, new in replacements:
        if old in text:
            text = text.replace(old, new, 1)
    if text != orig:
        write_text_keep_nl(path, text, nl)
        print(f"  [PÄIVITETTY] {label}")
        return True
    print(f"  [OK - jo sovellettu] {label}")
    return False


EN_STRINGS = [
    ("yearly_export_file_prefix", "yearly-report"),
    ("share_png_file_prefix", "shifts"),
]

FI_STRINGS = [
    ("yearly_export_file_prefix", "vuosikooste"),
    ("share_png_file_prefix", "vuorolista"),
]


def main() -> int:
    root = find_repo_root()
    if root is None:
        print("[VIRHE] Projektin juurihakemistoa ei löytynyt.")
        return 1

    res = root / "app/src/main/res"
    pkg = root / "app/src/main/java/fi/numeron/vuorovahti"
    changed = 0

    for rel, entries in [
        ("values/strings.xml", EN_STRINGS),
        ("values-fi/strings.xml", FI_STRINGS),
    ]:
        p = res / rel
        if not p.exists():
            print(f"[VIRHE] Tiedostoa ei löytynyt: {rel}")
            return 1
        if patch_strings_xml(p, entries, rel):
            changed += 1

    specs: list[tuple[str, list[tuple[str, str]]]] = [
        ("YearlyReportHelper.kt", [
            (
                'centerSub = if (en) "shifts" else "vuoroa",',
                'centerSub = DemoModeHelper.str(context, if (report.totalShifts == 1) R.string.shift_word_one else R.string.shift_word_many),',
            ),
            (
                'File(outDir, "vuosikooste-${report.year}.csv").apply {',
                'val csvPrefix = DemoModeHelper.str(appCtx, R.string.yearly_export_file_prefix)\n                File(outDir, "$csvPrefix-${report.year}.csv").apply {',
            ),
            (
                'val file = File(outDir, "vuosikooste-${report.year}.pdf")',
                'val pdfPrefix = DemoModeHelper.str(appCtx, R.string.yearly_export_file_prefix)\n                    val file = File(outDir, "$pdfPrefix-${report.year}.pdf")',
            ),
        ]),
        ("ScheduleShareHelper.kt", [
            (
                'val outFile = File(outDir, "vuorolista_${startDate}_${endDate}.png")',
                'val pngPrefix = DemoModeHelper.str(appCtx, R.string.share_png_file_prefix)\n                val outFile = File(outDir, "${pngPrefix}_${startDate}_${endDate}.png")',
            ),
        ]),
        ("NativeRequestsView.kt", [
            (
                '            val okQuery = q.isEmpty() ||\n                item.type.lowercase().contains(q) ||',
                '            val okQuery = q.isEmpty() ||\n                item.type.lowercase().contains(q) ||\n                ShiftRequestsHelper.translateRequestTypeLabel(context, item.type).lowercase().contains(q) ||',
            ),
            (
                'types.forEach { t -> typeOptions.add(t to t) }',
                'types.forEach { t -> typeOptions.add(t to ShiftRequestsHelper.translateRequestTypeLabel(context, t)) }',
            ),
        ]),
        ("NativeShiftsSearchSheet.kt", [
            (
                'if (note.isNotEmpty() && (dateHit || note.lowercase().contains(qLower) || qLower.contains("muist") || qLower.contains("note") || qLower.contains("komm") || qLower.contains("oma"))) {',
                'if (note.isNotEmpty() && (dateHit || note.lowercase().contains(qLower) || qLower.contains("muist") || qLower.contains("note") || qLower.contains("komm") || qLower.contains("comm") || qLower.contains("oma"))) {',
            ),
            (
                'if (dateHit || compHay.contains(qLower) || qLower.contains("korv") || qLower.contains("häly")) {',
                'if (dateHit || compHay.contains(qLower) || qLower.contains("korv") || qLower.contains("häly") || qLower.contains("comp") || qLower.contains("bonus") || qLower.contains("call")) {',
            ),
            (
                '                    val reqHay = "${item.type} ${item.info} $statusStr".lowercase()',
                '                    val translatedType = ShiftRequestsHelper.translateRequestTypeLabel(context, item.type)\n                    val reqHay = "${item.type} $translatedType ${item.info} $statusStr".lowercase()',
            ),
            (
                '                        val typeLabel = item.type.ifBlank { DemoModeHelper.str(context, R.string.ui_2b9745b6) }\n                        val sub = listOf(typeLabel, item.info, statusStr)',
                '                        val typeLabel = translatedType.ifBlank { DemoModeHelper.str(context, R.string.ui_2b9745b6) }\n                        val sub = listOf(typeLabel, item.info, statusStr)',
            ),
            (
                '                val typeLabel = item.type.ifBlank { DemoModeHelper.str(context, R.string.ui_2b9745b6) }\n                val timeStr = ShiftRequestsHelper.formatTimeRange(item)',
                '                val typeLabel = ShiftRequestsHelper.translateRequestTypeLabel(context, item.type).ifBlank { DemoModeHelper.str(context, R.string.ui_2b9745b6) }\n                val timeStr = ShiftRequestsHelper.formatTimeRange(item)',
            ),
        ]),
        ("NativeShiftsWeekListSheet.kt", [
            (
                '                val prefix = DemoModeHelper.str(context, R.string.ui_08f75b9d)\n                val displayText = if (statusText.isNotEmpty()) {\n                    "$prefix$reqTitle$timeRangeText • $statusText"\n                } else {\n                    "$prefix$reqTitle$timeRangeText"\n                }',
                '                val prefix = DemoModeHelper.str(context, R.string.ui_08f75b9d)\n                val shownReqTitle = ShiftRequestsHelper.translateRequestTypeLabel(context, reqTitle)\n                val displayText = if (statusText.isNotEmpty()) {\n                    "$prefix$shownReqTitle$timeRangeText • $statusText"\n                } else {\n                    "$prefix$shownReqTitle$timeRangeText"\n                }',
            ),
        ]),
        ("ShiftSummaryCardsHelper.kt", [
            (
                'label = "$dateRangeStr • ${item.type.ifBlank { DemoModeHelper.str(context, R.string.ui_2b9745b6) }}",',
                'label = "$dateRangeStr • ${ShiftRequestsHelper.translateRequestTypeLabel(context, item.type).ifBlank { DemoModeHelper.str(context, R.string.ui_2b9745b6) }}",',
            ),
            (
                'label = "${d.format(FMT_SHORT_DATE)} • ${req.title}",',
                'label = "${d.format(FMT_SHORT_DATE)} • ${ShiftRequestsHelper.translateRequestTypeLabel(context, req.title)}",',
            ),
        ]),
        ("ShiftReminderReceiver.kt", [
            (
                'val bodyText = if (dateStr.isNotEmpty()) "${item.type} ($dateStr)" else item.type',
                'val typeLabel = ShiftRequestsHelper.translateRequestTypeLabel(context, item.type)\n                                val bodyText = if (dateStr.isNotEmpty()) "$typeLabel ($dateStr)" else typeLabel',
            ),
        ]),
    ]

    for fname, reps in specs:
        p = pkg / fname
        if not p.exists():
            print(f"[VIRHE] Tiedostoa ei löytynyt: {fname}")
            return 1
        if apply_replacements(p, reps, fname):
            changed += 1

    print(f"\nValmis! Muokattuja tiedostoja: {changed}.")
    print("Huom: app/build.gradle.kts-versiota ei korotettu, koska build.yml hoitaa versionkorotuksen.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
