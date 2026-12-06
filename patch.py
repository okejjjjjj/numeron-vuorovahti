#!/usr/bin/env python3
# Numeron Vuorovahti - Vaihe B: Turhan ja ylimääräisen koodin poisto (patch.py)
#
# 1. Kuolleet funktiot & käyttämätön import:
#    - DemoModeHelper.kt: poistaa käyttämättömän setDemoLanguage()-funktion
#    - ShiftRequestsHelper.kt: poistaa käyttämättömän hasAnyEntryInWeek()-funktion & sen käyttämättömät importit
#    - NativeShiftsDialogs.kt: poistaa käyttämättömän FMT_SHORT_DATE-importin
# 2. Käyttämättömät `en: Boolean` -parametrit & `@Suppress("UNUSED_PARAMETER")`-jäänteet:
#    - Poistaa käyttämättömän `en`-parametrin ja päivittää kutsupaikat metodeissa:
#      ShiftDomainUtils.getNewRequestBlockReason, NativeRequestsView.formatStatusLine /
#      formatDateWithDow / getNewRequestBlockReason, NativeShiftsDialogs.getNewRequestBlockReason,
#      NativeShiftsView.formatShiftBreakdown / createDialogCloseButton,
#      NativeStampFormSheet.createSheetCloseButton, NativeStampShiftLogic.formatDurationCompact,
#      SettingsDialogComponents.showUnsavedChangesSheet / checkForAppUpdate
# 3. Käyttämättömät `val en = DemoModeHelper.isEnglish(...)` -muuttujat:
#    - Poistaa kaikki tarpeettomiksi jääneet paikalliset `val en`-rivit (säästää turhat SharedPreferences-haut)
# 4. 22 täsmälleen duplikaatin `strings.xml`-avainparin yhdistäminen:
#    - Ohjaa kaikki Kotlin- ja XML-viittaukset selkeään semanttiseen avaimeen ja poistaa
#      22 ylimääräistä duplikaattiavainta molemmista strings.xml-tiedostoista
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


def strip_comments_keep_tpl(code: str) -> str:
    out = []
    i = 0
    n = len(code)
    in_s = in_t = in_lc = in_bc = False
    while i < n:
        if in_lc:
            if code[i] == "\n":
                in_lc = False
                out.append("\n")
            i += 1
            continue
        if in_bc:
            if code[i : i + 2] == "*/":
                in_bc = False
                i += 2
                continue
            if code[i] == "\n":
                out.append("\n")
            i += 1
            continue
        if in_t:
            if code[i : i + 3] == '"""':
                in_t = False
                i += 3
                out.append(" ")
                continue
            if code[i] == "$":
                if i + 1 < n and code[i + 1] == "{":
                    depth = 1
                    j = i + 2
                    while j < n and depth > 0:
                        if code[j] == "{":
                            depth += 1
                        elif code[j] == "}":
                            depth -= 1
                        j += 1
                    out.append(" " + code[i + 2 : j - 1] + " ")
                    i = j
                    continue
                m = re.match(r"\$([A-Za-z_][A-Za-z0-9_]*)", code[i:])
                if m:
                    out.append(" " + m.group(1) + " ")
                    i += len(m.group(0))
                    continue
            if code[i] == "\n":
                out.append("\n")
            i += 1
            continue
        if in_s:
            if code[i] == "\\" and i + 1 < n:
                i += 2
                continue
            if code[i] == '"':
                in_s = False
                i += 1
                out.append(" ")
                continue
            if code[i] == "$":
                if i + 1 < n and code[i + 1] == "{":
                    depth = 1
                    j = i + 2
                    while j < n and depth > 0:
                        if code[j] == "{":
                            depth += 1
                        elif code[j] == "}":
                            depth -= 1
                        j += 1
                    out.append(" " + code[i + 2 : j - 1] + " ")
                    i = j
                    continue
                m = re.match(r"\$([A-Za-z_][A-Za-z0-9_]*)", code[i:])
                if m:
                    out.append(" " + m.group(1) + " ")
                    i += len(m.group(0))
                    continue
            i += 1
            continue
        if code[i : i + 2] == "//":
            in_lc = True
            i += 2
            continue
        if code[i : i + 2] == "/*":
            in_bc = True
            i += 2
            continue
        if code[i : i + 3] == '"""':
            in_t = True
            i += 3
            continue
        if code[i] == '"':
            in_s = True
            i += 1
            continue
        out.append(code[i])
        i += 1
    return "".join(out)


def remove_unused_imports_in_text(text: str) -> str:
    body = strip_comments_keep_tpl(
        "\n".join(
            l for l in text.splitlines()
            if not l.strip().startswith(("import ", "package "))
        )
    )
    out_lines = []
    for l in text.splitlines(keepends=True):
        ls = l.strip()
        if ls.startswith("import ") and not ls.endswith(".*"):
            sym = ls.split(".")[-1].strip()
            if " as " in sym:
                sym = sym.split(" as ")[-1].strip()
            if not re.search(r"\b" + re.escape(sym) + r"\b", body):
                continue
        out_lines.append(l)
    return "".join(out_lines)


def remove_unused_val_en_lines(text: str) -> tuple[str, int]:
    """Poistaa turhat `val en = DemoModeHelper.isEnglish(...)` -rivit sulkusyvyyden perusteella."""
    lines = text.splitlines(keepends=True)
    stripped_code = strip_comments_keep_tpl(text)
    stripped_lines = stripped_code.splitlines()
    assert len(stripped_lines) == len(lines)

    val_en_re = re.compile(r"^\s*val\s+en\s*=\s*DemoModeHelper\.isEnglish\([^)]*\)\s*$")
    to_remove: set[int] = set()

    for idx, raw_line in enumerate(lines):
        if not val_en_re.match(raw_line.rstrip("\n")):
            continue
        # Etsi ympäröivän lohkon loppu laskemalla aaltosulut rivin jälkeen
        depth = 0
        used = False
        for j in range(idx + 1, len(lines)):
            sl = stripped_lines[j]
            # Jos kohdataan uusi paikallinen `val en =`, älä katso sitä pidemmälle samalla syvyydellä
            if depth == 0 and re.match(r"^\s*val\s+en\s*=", sl):
                break
            # Käy merkit järjestyksessä: jos depth putoaa < 0, lohko loppui
            pos = 0
            line_end = len(sl)
            broke = False
            while pos < len(sl):
                ch = sl[pos]
                if ch == "{":
                    depth += 1
                elif ch == "}":
                    depth -= 1
                    if depth < 0:
                        line_end = pos
                        broke = True
                        break
                pos += 1
            segment = sl[:line_end]
            # Etsi `en`-tunnisteet, jotka eivät ole nimetyn parametrin nimi (`en =`) tai pisteen perässä (`.en`)
            for m in re.finditer(r"(?<!\.)\ben\b", segment):
                after = segment[m.end() :].lstrip()
                if after.startswith("=") and not after.startswith("=="):
                    continue
                used = True
                break
            if used or broke:
                break
        if not used:
            to_remove.add(idx)

    if not to_remove:
        return text, 0
    new_lines = [l for i, l in enumerate(lines) if i not in to_remove]
    return "".join(new_lines), len(to_remove)


# ==============================================================================
# 1. Kuolleet funktiot & käyttämättömät `en: Boolean` -parametrit
# ==============================================================================
CODE_REPLACEMENTS: list[tuple[str, list[tuple[str, str]]]] = [
    (
        "DemoModeHelper.kt",
        [
            ("\n    fun setDemoLanguage(context: Context, lang: String) = setAppLanguage(context, lang)\n", "\n"),
        ],
    ),
    (
        "ShiftRequestsHelper.kt",
        [
            (
                """
    fun hasAnyEntryInWeek(
        context: Context,
        date: LocalDate,
        combinedMap: Map<LocalDate, CalendarDisplayDay>
    ): Boolean {
        val monday = date.with(DayOfWeek.MONDAY)
        val sunday = monday.plusDays(6)
        for (off in 0..6) {
            val d = monday.plusDays(off.toLong())
            val day = combinedMap[d]
            if (day != null && (day.shifts.isNotEmpty() || day.absences.isNotEmpty() || day.requests.isNotEmpty())) {
                return true
            }
        }
        val cachedReqs = loadDistinctUserRequests(context)
        return cachedReqs.any { item ->
            val fromD = item.dateFrom ?: return@any false
            val toD = item.dateTo ?: fromD
            !toD.isBefore(monday) && !fromD.isAfter(sunday)
        }
    }
""",
                "",
            ),
        ],
    ),
    (
        "ShiftDomainUtils.kt",
        [
            (
                '    fun getNewRequestBlockReason(context: Context, targetDate: LocalDate, @Suppress("UNUSED_PARAMETER") en: Boolean = false): String? {',
                "    fun getNewRequestBlockReason(context: Context, targetDate: LocalDate): String? {",
            ),
            (
                "        getNewRequestBlockReason(context, targetDate, en = false) != null",
                "        getNewRequestBlockReason(context, targetDate) != null",
            ),
        ],
    ),
    (
        "NativeRequestsView.kt",
        [
            (
                "    private fun formatStatusLine(count: Int, timestampMs: Long, isCache: Boolean, en: Boolean): String {",
                "    private fun formatStatusLine(count: Int, timestampMs: Long, isCache: Boolean): String {",
            ),
            (
                "txtStatus.text = formatStatusLine(mem.first.size, mem.second, isCache = false, en = en)",
                "txtStatus.text = formatStatusLine(mem.first.size, mem.second, isCache = false)",
            ),
            (
                "txtStatus.text = formatStatusLine(result.items.size, tsMs, isCache = result.fromCache, en = en)",
                "txtStatus.text = formatStatusLine(result.items.size, tsMs, isCache = result.fromCache)",
            ),
            (
                "    private fun formatDateWithDow(date: LocalDate, en: Boolean, includeYear: Boolean = true): String {",
                "    private fun formatDateWithDow(date: LocalDate, includeYear: Boolean = true): String {",
            ),
            (
                "append(formatDateWithDow(item.dateFrom, en, includeYear = !sameYear))",
                "append(formatDateWithDow(item.dateFrom, includeYear = !sameYear))",
            ),
            (
                "append(formatDateWithDow(item.dateTo, en, includeYear = true))",
                "append(formatDateWithDow(item.dateTo, includeYear = true))",
            ),
            (
                "append(formatDateWithDow(item.dateFrom, en, includeYear = true))",
                "append(formatDateWithDow(item.dateFrom, includeYear = true))",
            ),
            (
                """    internal fun getNewRequestBlockReason(targetDate: LocalDate, en: Boolean): String? =
        ShiftDomainUtils.getNewRequestBlockReason(context, targetDate, en)""",
                """    internal fun getNewRequestBlockReason(targetDate: LocalDate): String? =
        ShiftDomainUtils.getNewRequestBlockReason(context, targetDate)""",
            ),
        ],
    ),
    (
        "NativeRequestsFormSheet.kt",
        [
            ("var blockMsg = getNewRequestBlockReason(dateFrom, en)", "var blockMsg = getNewRequestBlockReason(dateFrom)"),
            ("blockMsg = getNewRequestBlockReason(cursor, en)", "blockMsg = getNewRequestBlockReason(cursor)"),
            ("blockMsg = getNewRequestBlockReason(effectiveEnd, en)", "blockMsg = getNewRequestBlockReason(effectiveEnd)"),
        ],
    ),
    (
        "NativeShiftsView.kt",
        [
            (
                '    internal fun formatShiftBreakdown(morning: Int, evening: Int, night: Int, @Suppress("UNUSED_PARAMETER") en: Boolean = false): String {',
                "    internal fun formatShiftBreakdown(morning: Int, evening: Int, night: Int): String {",
            ),
            (
                "    internal fun createDialogCloseButton(en: Boolean, onClick: () -> Unit): Button =",
                "    internal fun createDialogCloseButton(onClick: () -> Unit): Button =",
            ),
        ],
    ),
    (
        "NativeShiftsDialogs.kt",
        [
            ("createDialogCloseButton(en) { dialog.dismiss() },", "createDialogCloseButton { dialog.dismiss() },"),
            (
                "val breakdown = formatShiftBreakdown(stats.morningCount, stats.eveningCount, stats.nightCount, en)",
                "val breakdown = formatShiftBreakdown(stats.morningCount, stats.eveningCount, stats.nightCount)",
            ),
            ("createDialogCloseButton(en) {", "createDialogCloseButton {"),
            (
                """internal fun NativeShiftsView.getNewRequestBlockReason(targetDate: LocalDate, en: Boolean): String? =
    ShiftDomainUtils.getNewRequestBlockReason(context, targetDate, en)""",
                """internal fun NativeShiftsView.getNewRequestBlockReason(targetDate: LocalDate): String? =
    ShiftDomainUtils.getNewRequestBlockReason(context, targetDate)""",
            ),
        ],
    ),
    (
        "NativeShiftsGridRenderer.kt",
        [
            (
                "val pBreakdown = formatShiftBreakdown(pStats.morningCount, pStats.eveningCount, pStats.nightCount, en)",
                "val pBreakdown = formatShiftBreakdown(pStats.morningCount, pStats.eveningCount, pStats.nightCount)",
            ),
            (
                "val breakdown = formatShiftBreakdown(morningCount, eveningCount, nightCount, en)",
                "val breakdown = formatShiftBreakdown(morningCount, eveningCount, nightCount)",
            ),
        ],
    ),
    (
        "NativeShiftsSearchSheet.kt",
        [
            ("createDialogCloseButton(en) { dialog.dismiss() },", "createDialogCloseButton { dialog.dismiss() },"),
        ],
    ),
    (
        "NativeShiftsWeekListSheet.kt",
        [
            ("createDialogCloseButton(en) {", "createDialogCloseButton {"),
            ("val blockReason = getNewRequestBlockReason(entry.date, en)", "val blockReason = getNewRequestBlockReason(entry.date)"),
        ],
    ),
    (
        "NativeStampFormSheet.kt",
        [
            ("createSheetCloseButton(en) { dialog.dismiss() },", "createSheetCloseButton { dialog.dismiss() },"),
            (
                "internal fun NativeStampView.createSheetCloseButton(en: Boolean, onClick: () -> Unit): Button =",
                "internal fun NativeStampView.createSheetCloseButton(onClick: () -> Unit): Button =",
            ),
        ],
    ),
    (
        "NativeStampShiftLogic.kt",
        [
            ("val dur = formatDurationCompact(remainingMins, en)", "val dur = formatDurationCompact(remainingMins)"),
            ("val over = formatDurationCompact(-remainingMins, en)", "val over = formatDurationCompact(-remainingMins)"),
            (
                'internal fun NativeStampView.formatDurationCompact(mins: Long, @Suppress("UNUSED_PARAMETER") en: Boolean = false): String {',
                "internal fun NativeStampView.formatDurationCompact(mins: Long): String {",
            ),
            ("val durStr = formatDurationCompact(completed.actualMinutes, en)", "val durStr = formatDurationCompact(completed.actualMinutes)"),
            ("val dStr = formatDurationCompact(abs(d), en)", "val dStr = formatDurationCompact(abs(d))"),
            ("val durStr = formatDurationCompact(mins, en)", "val durStr = formatDurationCompact(mins)"),
        ],
    ),
    (
        "NativeStampView.kt",
        [
            ("val remStr = formatDurationCompact(remMins, en)", "val remStr = formatDurationCompact(remMins)"),
        ],
    ),
    (
        "SettingsDialogComponents.kt",
        [
            (
                """    fun showUnsavedChangesSheet(
        en: Boolean,
        onDiscard: () -> Unit,""",
                """    fun showUnsavedChangesSheet(
        onDiscard: () -> Unit,""",
            ),
            (
                """    fun checkForAppUpdate(
        @Suppress("UNUSED_PARAMETER") en: Boolean,
        isDialogDismissedProvider: () -> Boolean,""",
                """    fun checkForAppUpdate(
        isDialogDismissedProvider: () -> Boolean,""",
            ),
        ],
    ),
    (
        "SettingsDialogHelper.kt",
        [
            (
                """            ui.showUnsavedChangesSheet(
                en = en,
                onDiscard = {""",
                """            ui.showUnsavedChangesSheet(
                onDiscard = {""",
            ),
            (
                """        ui.checkForAppUpdate(
            en = en,
            isDialogDismissedProvider = { isDialogDismissed },""",
                """        ui.checkForAppUpdate(
            isDialogDismissedProvider = { isDialogDismissed },""",
            ),
        ],
    ),
]


# ==============================================================================
# 2. 22 duplikaatin strings.xml-avaimen yhdistäminen (drop_key -> keep_key)
# ==============================================================================
DUPLICATE_STRING_REDIRECTS: list[tuple[str, str]] = [
    ("ui_08228954", "app_name"),
    ("ui_b60ddba9", "cd_more_actions"),
    ("ui_032082a9", "cd_week_list"),
    ("ui_8ea76a21", "notif_default_shift_title"),
    ("notif_stamp_in_full", "stamp_btn_in_caps"),
    ("qs_tile_clock_in", "stamp_btn_clock_in"),
    ("qs_tile_clock_out", "stamp_btn_clock_out"),
    ("ui_85b128a8", "qs_title_preview"),
    ("ui_89ca911b", "req_err_session_expired"),
    ("ui_01bf96af", "req_status_approved"),
    ("ui_7c52c084", "req_status_pending"),
    ("ui_c3f4907d", "settings_lang_auto"),
    ("ui_e5b88172", "settings_org_preview_demo"),
    ("ui_67e0a561", "stamp_dir_in"),
    ("ui_f026cd11", "stamp_dir_out"),
    ("ui_01dc99f0", "stamp_err_save_failed"),
    ("ui_59700ac3", "stamp_err_token_missing"),
    ("ui_ead027e5", "stamp_err_validate_failed"),
    ("widget_stamp_in_short", "stamp_short_in_caps"),
    ("ui_f29239cb", "stamp_short_out_caps"),
    ("ui_d30daf95", "stamp_status_refreshing_session"),
    ("ui_963e71f9", "ui_07970f68"),
]


def main() -> int:
    root = find_repo_root()
    if root is None:
        print("[VIRHE] Projektin juurihakemistoa ei löytynyt.")
        return 1

    pkg = root / "app/src/main/java/fi/numeron/vuorovahti"
    res = root / "app/src/main/res"
    changed_files: set[Path] = set()

    # Vaihe 1: Kuolleet funktiot & käyttämättömät `en`-parametrit
    for fname, pairs in CODE_REPLACEMENTS:
        p = pkg / fname
        if not p.exists():
            print(f"[VIRHE] Tiedostoa ei löytynyt: {fname}")
            return 1
        text, nl = read_text_keep_nl(p)
        orig = text
        for old_s, new_s in pairs:
            if old_s in text:
                text = text.replace(old_s, new_s)
        if text != orig:
            write_text_keep_nl(p, text, nl)
            changed_files.add(p)

    # Vaihe 2: Duplikaattien strings.xml-viittausten uudelleenohjaus (.kt ja layout/manifest .xml)
    for kt_file in sorted(pkg.glob("*.kt")):
        text, nl = read_text_keep_nl(kt_file)
        orig = text
        for drop_k, keep_k in DUPLICATE_STRING_REDIRECTS:
            text = re.sub(rf"\bR\.string\.{re.escape(drop_k)}\b", f"R.string.{keep_k}", text)
        if text != orig:
            write_text_keep_nl(kt_file, text, nl)
            changed_files.add(kt_file)

    for xml_file in sorted((root / "app/src/main").rglob("*.xml")):
        if xml_file.name == "strings.xml":
            continue
        text, nl = read_text_keep_nl(xml_file)
        orig = text
        for drop_k, keep_k in DUPLICATE_STRING_REDIRECTS:
            text = text.replace(f"@string/{drop_k}", f"@string/{keep_k}")
        if text != orig:
            write_text_keep_nl(xml_file, text, nl)
            changed_files.add(xml_file)

    # Poista 22 duplikaattiavainta molemmista strings.xml-tiedostoista
    removed_str_keys = 0
    for rel in ["values/strings.xml", "values-fi/strings.xml"]:
        sp = res / rel
        if not sp.exists():
            continue
        text, nl = read_text_keep_nl(sp)
        orig = text
        for drop_k, _ in DUPLICATE_STRING_REDIRECTS:
            new_t = re.sub(
                rf'^\s*<string\s+name="{re.escape(drop_k)}"[^>]*>.*?</string>\s*\n',
                "",
                text,
                flags=re.MULTILINE,
            )
            if new_t != text:
                if rel == "values/strings.xml":
                    removed_str_keys += 1
                text = new_t
        if text != orig:
            write_text_keep_nl(sp, text, nl)
            changed_files.add(sp)

    # Vaihe 3: Poista kaikki käyttämättömät `val en = DemoModeHelper.isEnglish(...)` -rivit & käyttämättömät importit
    total_en_removed = 0
    for kt_file in sorted(pkg.glob("*.kt")):
        text, nl = read_text_keep_nl(kt_file)
        orig = text
        text, n_en = remove_unused_val_en_lines(text)
        total_en_removed += n_en
        text = remove_unused_imports_in_text(text)
        if text != orig:
            write_text_keep_nl(kt_file, text, nl)
            changed_files.add(kt_file)

    for p in sorted(changed_files):
        print(f"  [PÄIVITETTY] {p.relative_to(root)}")

    print(f"\nValmis! Muokattuja tiedostoja: {len(changed_files)}.")
    print(f"Poistettuja käyttämättömiä `val en` -rivejä: {total_en_removed}, yhdistettyjä duplikaattiavaimia: {removed_str_keys}.")
    print("Huom: app/build.gradle.kts-versiota ei korotettu, koska build.yml hoitaa versionkorotuksen.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
