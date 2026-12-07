#!/usr/bin/env python3
# Numeron Vuorovahti - Viimeistelysiivous: startMs/endMs-varahaarojen poisto,
# statuskoodipäättelyn yhdistäminen ja minuuttivalitsimen uudelleennimeäminen (patch.py)
#
# 1. CalendarSyncHelper.kt:
#    - Poistaa vanhat startMs/endMs-JSON-kentät saveCachedShifts()-metodista ja
#      niiden varahaarat loadCachedShifts()-metodista (käytetään pelkkiä startDate/endDate-
#      ja startLocal/endLocal-kenttiä)
# 2. ShiftRequestsHelper.kt & NumeronRequestsApi.kt:
#    - Eriyttää statuskoodin päättelyn ShiftRequestsHelper.resolveStatusCode()-metodiksi
#    - Poistaa päällekkäiset resolveStatusCode()- ja fallbackStatusLabel()-metodit
#      NumeronRequestsApi.kt:stä ja käyttää ShiftRequestsHelper-objektia
# 3. SettingsDialogComponents.kt, SettingsNotifTabBuilder.kt & SettingsDialogHelper.kt:
#    - Nimeää createMinutesSliderControl -> createMinutesPickerControl sekä
#      reminderSlider/guardSlider -> reminderPicker/guardPicker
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


# 1. CalendarSyncHelper.kt
def patch_calendar_sync_helper(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    old_save = """    fun saveCachedShifts(context: Context, shifts: List<WorkShift>, updateWidgets: Boolean = true) {
        val appCtx = context.applicationContext
        val zone = ZoneId.systemDefault()
        val arr = JSONArray()
        for (shift in shifts) {
            val obj = JSONObject().apply {
                put("title", shift.title)
                if (shift.isAllDayLeave) {
                    put("startDate", shift.start.toLocalDate().toString())
                    put("endDate", shift.end.toLocalDate().toString())
                    put("startMs", shift.start.toInstant(ZoneOffset.UTC).toEpochMilli())
                    put("endMs", shift.end.toInstant(ZoneOffset.UTC).toEpochMilli())
                } else {
                    put("startLocal", shift.start.toString())
                    put("endLocal", shift.end.toString())
                    put("startMs", shift.start.atZone(zone).toInstant().toEpochMilli())
                    put("endMs", shift.end.atZone(zone).toInstant().toEpochMilli())
                }"""

    new_save = """    fun saveCachedShifts(context: Context, shifts: List<WorkShift>, updateWidgets: Boolean = true) {
        val appCtx = context.applicationContext
        val arr = JSONArray()
        for (shift in shifts) {
            val obj = JSONObject().apply {
                put("title", shift.title)
                if (shift.isAllDayLeave) {
                    put("startDate", shift.start.toLocalDate().toString())
                    put("endDate", shift.end.toLocalDate().toString())
                } else {
                    put("startLocal", shift.start.toString())
                    put("endLocal", shift.end.toString())
                }"""

    if old_save in text:
        text = text.replace(old_save, new_save, 1)

    old_load = """        val parsed = try {
            val zone = ZoneId.systemDefault()
            val arr = JSONArray(raw)
            val list = ArrayList<WorkShift>(arr.length())
            for (i in 0 until arr.length()) {
                val obj = arr.getJSONObject(i)
                val isAllDay = obj.optBoolean("isAllDayLeave", false)
                val startDateStr = obj.optString("startDate", "")
                val endDateStr = obj.optString("endDate", "")
                val startLocalStr = obj.optString("startLocal", "")
                val endLocalStr = obj.optString("endLocal", "")
                val startDt = when {
                    isAllDay && startDateStr.isNotEmpty() -> LocalDate.parse(startDateStr).atStartOfDay()
                    !isAllDay && startLocalStr.isNotEmpty() -> LocalDateTime.parse(startLocalStr)
                    else -> Instant.ofEpochMilli(obj.getLong("startMs")).atZone(zone).toLocalDateTime()
                }
                val endDt = when {
                    isAllDay && endDateStr.isNotEmpty() -> LocalDate.parse(endDateStr).atStartOfDay()
                    !isAllDay && endLocalStr.isNotEmpty() -> LocalDateTime.parse(endLocalStr)
                    else -> Instant.ofEpochMilli(obj.getLong("endMs")).atZone(zone).toLocalDateTime()
                }"""

    new_load = """        val parsed = try {
            val arr = JSONArray(raw)
            val list = ArrayList<WorkShift>(arr.length())
            for (i in 0 until arr.length()) {
                val obj = arr.getJSONObject(i)
                val isAllDay = obj.optBoolean("isAllDayLeave", false)
                val startDt = if (isAllDay) {
                    LocalDate.parse(obj.getString("startDate")).atStartOfDay()
                } else {
                    LocalDateTime.parse(obj.getString("startLocal"))
                }
                val endDt = if (isAllDay) {
                    LocalDate.parse(obj.getString("endDate")).atStartOfDay()
                } else {
                    LocalDateTime.parse(obj.getString("endLocal"))
                }"""

    if old_load in text:
        text = text.replace(old_load, new_load, 1)

    text = remove_unused_imports_in_text(text)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] CalendarSyncHelper.kt: poistettu startMs/endMs-kentät & varahaarat")
        return True
    print("  [OK - jo sovellettu] CalendarSyncHelper.kt")
    return False


# 2. ShiftRequestsHelper.kt
def patch_shift_requests_helper(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    old_fn = """    fun resolveStatusLabelByCode(context: Context, statusCode: Int, fallbackRaw: String = ""): String {
        val clean = fallbackRaw.trim().let { if (it.equals("null", ignoreCase = true)) "" else it }
        val resolvedCode = when {
            statusCode == 10 || statusCode == 40 || statusCode == 50 || statusCode == 80 -> statusCode
            clean.isEmpty() -> statusCode
            else -> {
                val lower = clean.lowercase()
                when {
                    lower.contains("odottaa") || lower.contains("pending") || lower.contains("waiting") || lower.contains("väntar") -> 10
                    lower.contains("osittain") || lower.contains("partial") || lower.contains("delvis") -> 40
                    lower.contains("hylätty") || lower.contains("reject") || lower.contains("denied") || lower.contains("avslag") -> 80
                    lower.contains("hyväksytty") || lower.contains("approved") || lower.contains("godkänd") -> 50
                    else -> statusCode
                }
            }
        }
        return when (resolvedCode) {
            50 -> DemoModeHelper.str(context, R.string.req_status_approved)
            40 -> DemoModeHelper.str(context, R.string.req_status_partial)
            80 -> DemoModeHelper.str(context, R.string.req_status_rejected)
            10 -> DemoModeHelper.str(context, R.string.req_status_pending)
            else -> clean
        }
    }"""

    new_fn = """    fun resolveStatusCode(rawStatus: Int, statusDesc: String = ""): Int {
        if (rawStatus == 10 || rawStatus == 40 || rawStatus == 50 || rawStatus == 80) return rawStatus
        val clean = statusDesc.trim().let { if (it.equals("null", ignoreCase = true)) "" else it }
        if (clean.isEmpty()) return rawStatus
        val lower = clean.lowercase()
        return when {
            lower.contains("odottaa") || lower.contains("pending") || lower.contains("waiting") || lower.contains("väntar") -> 10
            lower.contains("osittain") || lower.contains("partial") || lower.contains("delvis") -> 40
            lower.contains("hylätty") || lower.contains("reject") || lower.contains("denied") || lower.contains("avslag") -> 80
            lower.contains("hyväksytty") || lower.contains("approved") || lower.contains("godkänd") -> 50
            else -> rawStatus
        }
    }

    fun resolveStatusLabelByCode(context: Context, statusCode: Int, fallbackRaw: String = ""): String {
        val clean = fallbackRaw.trim().let { if (it.equals("null", ignoreCase = true)) "" else it }
        return when (resolveStatusCode(statusCode, clean)) {
            50 -> DemoModeHelper.str(context, R.string.req_status_approved)
            40 -> DemoModeHelper.str(context, R.string.req_status_partial)
            80 -> DemoModeHelper.str(context, R.string.req_status_rejected)
            10 -> DemoModeHelper.str(context, R.string.req_status_pending)
            else -> clean
        }
    }"""

    if "fun resolveStatusCode(" not in text and old_fn in text:
        text = text.replace(old_fn, new_fn, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] ShiftRequestsHelper.kt: eriytetty resolveStatusCode()")
        return True
    print("  [OK - jo sovellettu] ShiftRequestsHelper.kt")
    return False


# 3. NumeronRequestsApi.kt
def patch_numeron_requests_api(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    old_call = """                val statusCode = resolveStatusCode(rawStatus, rawDesc)
                val statusDesc = rawDesc.ifEmpty { fallbackStatusLabel(context, statusCode) }"""
    new_call = """                val statusCode = ShiftRequestsHelper.resolveStatusCode(rawStatus, rawDesc)
                val statusDesc = rawDesc.ifEmpty { ShiftRequestsHelper.resolveStatusLabelByCode(context, statusCode) }"""
    if old_call in text:
        text = text.replace(old_call, new_call, 1)

    old_dups = """    private fun resolveStatusCode(rawStatus: Int, statusDesc: String): Int {
        if (rawStatus == 10 || rawStatus == 40 || rawStatus == 50 || rawStatus == 80) return rawStatus
        val lower = statusDesc.trim().lowercase()
        if (lower.isEmpty()) return rawStatus
        return when {
            lower.contains("odottaa") || lower.contains("pending") || lower.contains("waiting") || lower.contains("väntar") -> 10
            lower.contains("osittain") || lower.contains("partial") || lower.contains("delvis") -> 40
            lower.contains("hylätty") || lower.contains("reject") || lower.contains("denied") || lower.contains("avslag") -> 80
            lower.contains("hyväksytty") || lower.contains("approved") || lower.contains("godkänd") -> 50
            else -> rawStatus
        }
    }

    private fun fallbackStatusLabel(context: Context, statusId: Int): String = when (statusId) {
        10 -> DemoModeHelper.str(context, R.string.req_status_pending)
        40 -> DemoModeHelper.str(context, R.string.req_status_partial)
        50 -> DemoModeHelper.str(context, R.string.req_status_approved)
        80 -> DemoModeHelper.str(context, R.string.req_status_rejected)
        else -> ""
    }

"""
    if old_dups in text:
        text = text.replace(old_dups, "", 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] NumeronRequestsApi.kt: poistettu päällekkäiset statusmetodit")
        return True
    print("  [OK - jo sovellettu] NumeronRequestsApi.kt")
    return False


# 4. Slider-nimeämisen siivous (SettingsDialogComponents, SettingsNotifTabBuilder, SettingsDialogHelper)
SLIDER_RENAMES = [
    ("createMinutesSliderControl", "createMinutesPickerControl"),
    ("reminderSlider", "reminderPicker"),
    ("guardSlider", "guardPicker"),
]


def patch_slider_names(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text
    for old_s, new_s in SLIDER_RENAMES:
        text = text.replace(old_s, new_s)
    if text != orig:
        write_text_keep_nl(path, text, nl)
        print(f"  [PÄIVITETTY] {path.name}: slider-nimeäminen -> picker")
        return True
    print(f"  [OK - jo sovellettu] {path.name}")
    return False


def main() -> int:
    root = find_repo_root()
    if root is None:
        print("[VIRHE] Projektin juurihakemistoa ei löytynyt.")
        return 1

    pkg = root / "app/src/main/java/fi/numeron/vuorovahti"
    changed = 0

    for fname, fn in [
        ("CalendarSyncHelper.kt", patch_calendar_sync_helper),
        ("ShiftRequestsHelper.kt", patch_shift_requests_helper),
        ("NumeronRequestsApi.kt", patch_numeron_requests_api),
        ("SettingsDialogComponents.kt", patch_slider_names),
        ("SettingsNotifTabBuilder.kt", patch_slider_names),
        ("SettingsDialogHelper.kt", patch_slider_names),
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
