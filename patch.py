#!/usr/bin/env python3
# Numeron Vuorovahti - Palvelimelta tulevien vakiotekstien lokalisointi (patch.py)
#
# Korjaa englanninkielisessä tilassa näkyvät Numeron-palvelimen suomenkieliset vakiotekstit:
# 1. NativeStampView.kt:
#    - Leimauspainike käyttää sovelluksen lokalisoitua "Clock In" / "Clock Out" ("Leimaa Sisään" / "Leimaa Ulos")
#      -tekstiä palvelimen raakatekstin ("Leimaa Sisään") sijaan
#    - "Normaali työaika" -> "Normal working time" syykoodivalitsimessa ja lisävalintapainikkeessa
# 2. NativeStampShiftLogic.kt:
#    - Viimeisimmät leimaukset -taulukon päivä ("Tänään" / "Eilen" -> "Today" / "Yesterday")
#      ja suuntapilleri ("Sisään" / "Ulos" -> "In" / "Out") lokalisoidaan sovelluksen kielelle
# 3. NativeStampFormSheet.kt:
#    - Syykoodivalitsimen "Normaali työaika" lokalisoidaan myös muokkaus- ja puuttuvan leimauksen lomakkeella
# 4. ShiftRequestsHelper.kt, NativeRequestsView.kt, NativeRequestsFormSheet.kt & ShiftReminderReceiver.kt:
#    - Toiveiden vakiotilat (10/40/50/80: "Odottaa käsittelyä", "Osittain hyväksytty", "Hyväksytty", "Hylätty")
#      näytetään aina sovelluksen kielellä ("Pending", "Partially approved", "Approved", "Rejected")
#      sekä listassa, lomakkeessa että ilmoituksissa
# 5. ShiftDomainUtils.kt:
#    - Lisää localizeStampDayText() ja localizeReasonCodeLabel() -apufunktiot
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


# 0. Varmista että tarvittavat strings.xml-avaimet löytyvät (idempotentti)
def ensure_required_strings(root: Path) -> int:
    req = [
        ("stamp_dir_in", "In", "Sisään"),
        ("stamp_dir_out", "Out", "Ulos"),
        ("stamp_btn_clock_in", "Clock In", "Leimaa Sisään"),
        ("stamp_btn_clock_out", "Clock Out", "Leimaa Ulos"),
        ("req_status_pending", "Pending", "Odottaa käsittelyä"),
        ("req_status_partial", "Partially approved", "Osittain hyväksytty"),
        ("req_status_approved", "Approved", "Hyväksytty"),
        ("req_status_rejected", "Rejected", "Hylätty"),
    ]
    changed = 0
    for rel, is_fi in [
        ("app/src/main/res/values/strings.xml", False),
        ("app/src/main/res/values-fi/strings.xml", True),
    ]:
        p = root / rel
        if not p.exists():
            continue
        text, nl = read_text_keep_nl(p)
        orig = text
        add_lines = []
        for k, en_v, fi_v in req:
            if f'name="{k}"' not in text:
                add_lines.append(f'    <string name="{k}">{fi_v if is_fi else en_v}</string>')
        if add_lines and "</resources>" in text:
            idx = text.rindex("</resources>")
            text = text[:idx] + "\n".join(add_lines) + "\n" + text[idx:]
        if text != orig:
            write_text_keep_nl(p, text, nl)
            print(f"  [PÄIVITETTY] {rel}: lisätty {len(add_lines)} puuttuvaa avainta")
            changed += 1
    return changed


# 1. ShiftDomainUtils.kt
def patch_shift_domain_utils(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    if "fun localizeStampDayText(" not in text:
        anchor = "    fun parseStampRowDateTime(row: StampHistoryRow): LocalDateTime? {"
        helpers = """    fun localizeStampDayText(context: Context, rawDayText: String): String {
        val trimmed = rawDayText.trim()
        return when (trimmed.lowercase()) {
            "tänään", "today", "idag" -> DemoModeHelper.str(context, R.string.ui_0f2d125f)
            "eilen", "yesterday", "igår" -> DemoModeHelper.str(context, R.string.ui_bf3bc037)
            "huomenna", "tomorrow", "imorgon" -> DemoModeHelper.str(context, R.string.ui_5e794dcb)
            else -> trimmed
        }
    }

    fun localizeReasonCodeLabel(context: Context, rawLabel: String): String {
        val trimmed = rawLabel.trim()
        return when (trimmed.lowercase()) {
            "normaali työaika", "normal working time", "normal arbetstid" ->
                DemoModeHelper.str(context, R.string.ui_079a731b)
            else -> trimmed
        }
    }

"""
        if anchor in text:
            text = text.replace(anchor, helpers + anchor, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] ShiftDomainUtils.kt: lisätty localizeStampDayText() & localizeReasonCodeLabel()")
        return True
    print("  [OK - jo sovellettu] ShiftDomainUtils.kt")
    return False


# 2. NativeStampView.kt
def patch_native_stamp_view(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    # 2a. Reason code label localization
    old_rc = "val rcLabel = activeRc?.label ?: (DemoModeHelper.str(context, R.string.ui_079a731b))"
    new_rc = "val rcLabel = activeRc?.label?.let { ShiftDomainUtils.localizeReasonCodeLabel(context, it) } ?: DemoModeHelper.str(context, R.string.ui_079a731b)"
    if "localizeReasonCodeLabel(" not in text and old_rc in text:
        text = text.replace(old_rc, new_rc, 1)

    # 2b. Punch button always localized when nextDirection is IN/OUT (handles both post-Phase-2 and pre-Phase-2)
    old_punch_p2 = """        btnPunch.text = state.punchButtonText.ifEmpty {
            DemoModeHelper.str(context, if (isOutNext) R.string.stamp_btn_clock_out else R.string.stamp_btn_clock_in)
        }"""
    old_punch_raw = """        btnPunch.text = state.punchButtonText.ifEmpty {
            if (en) {
                if (isOutNext) "Clock Out" else "Clock In"
            } else {
                if (isOutNext) "Leimaa Ulos" else "Leimaa Sisään"
            }
        }"""
    new_punch = """        btnPunch.text = if (state.nextDirection == "IN" || state.nextDirection == "OUT") {
            DemoModeHelper.str(context, if (isOutNext) R.string.stamp_btn_clock_out else R.string.stamp_btn_clock_in)
        } else {
            state.punchButtonText.ifEmpty {
                DemoModeHelper.str(context, if (isOutNext) R.string.stamp_btn_clock_out else R.string.stamp_btn_clock_in)
            }
        }"""

    if old_punch_p2 in text:
        text = text.replace(old_punch_p2, new_punch, 1)
    elif old_punch_raw in text:
        text = text.replace(old_punch_raw, new_punch, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] NativeStampView.kt: lokalisoitu leimauspainike & Normaali työaika")
        return True
    print("  [OK - jo sovellettu] NativeStampView.kt")
    return False


# 3. NativeStampShiftLogic.kt
def patch_native_stamp_shift_logic(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    old_day = """        val dayTv = TextView(context).apply {
            text = row.dayText"""
    new_day = """        val dayTv = TextView(context).apply {
            text = ShiftDomainUtils.localizeStampDayText(context, row.dayText)"""
    if old_day in text:
        text = text.replace(old_day, new_day, 1)

    old_dir = """        val dirBadge = TextView(context).apply {
            text = row.directionText"""
    new_dir = """        val dirBadge = TextView(context).apply {
            text = DemoModeHelper.str(context, if (row.isIn) R.string.stamp_dir_in else R.string.stamp_dir_out)"""
    if old_dir in text:
        text = text.replace(old_dir, new_dir, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] NativeStampShiftLogic.kt: lokalisoitu Tänään/Eilen & Sisään/Ulos -pillerit")
        return True
    print("  [OK - jo sovellettu] NativeStampShiftLogic.kt")
    return False


# 4. NativeStampFormSheet.kt
def patch_native_stamp_form_sheet(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    repls = [
        ("                text = code.label", "                text = ShiftDomainUtils.localizeReasonCodeLabel(context, code.label)"),
        ("                btnRc.text = cur.label", "                btnRc.text = ShiftDomainUtils.localizeReasonCodeLabel(context, cur.label)"),
        ("                    text = code.label", "                    text = ShiftDomainUtils.localizeReasonCodeLabel(context, code.label)"),
    ]
    for a, b in repls:
        if a in text:
            text = text.replace(a, b, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] NativeStampFormSheet.kt: lokalisoitu syykoodin Normaali työaika -nimi")
        return True
    print("  [OK - jo sovellettu] NativeStampFormSheet.kt")
    return False


# 5. ShiftRequestsHelper.kt
def patch_shift_requests_helper(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    old_p2 = """    fun resolveStatusLabel(context: Context, item: PersonRequestItem?): String {
        if (item == null) return ""
        val raw = item.statusDescription.toString().trim()
        if (raw.isNotEmpty() && raw != "null") return raw
        return when (item.statusCode) {
            50 -> DemoModeHelper.str(context, R.string.req_status_approved)
            40 -> DemoModeHelper.str(context, R.string.req_status_partial)
            80 -> DemoModeHelper.str(context, R.string.req_status_rejected)
            10 -> DemoModeHelper.str(context, R.string.req_status_pending)
            else -> ""
        }
    }"""

    old_raw = """    fun resolveStatusLabel(item: PersonRequestItem?, en: Boolean): String {
        if (item == null) return ""
        val raw = item.statusDescription.toString().trim()
        if (raw.isNotEmpty() && raw != "null") return raw
        return when (item.statusCode) {
            50 -> if (en) "Approved" else "Hyväksytty"
            40 -> if (en) "Partially approved" else "Osittain hyväksytty"
            80 -> if (en) "Rejected" else "Hylätty"
            10 -> if (en) "Pending" else "Odottaa käsittelyä"
            else -> ""
        }
    }"""

    new_fn = """    fun resolveStatusLabelByCode(context: Context, statusCode: Int, fallbackRaw: String = ""): String {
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
    }

    fun resolveStatusLabel(context: Context, item: PersonRequestItem?): String {
        if (item == null) return ""
        return resolveStatusLabelByCode(context, item.statusCode, item.statusDescription)
    }"""

    if "fun resolveStatusLabelByCode(" not in text:
        if old_p2 in text:
            text = text.replace(old_p2, new_fn, 1)
        elif old_raw in text:
            text = text.replace(old_raw, new_fn, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] ShiftRequestsHelper.kt: vakiotilakoodit (10/40/50/80) aina sovelluksen kielellä")
        return True
    print("  [OK - jo sovellettu] ShiftRequestsHelper.kt")
    return False


# 6. NativeRequestsView.kt, NativeRequestsFormSheet.kt & ShiftReminderReceiver.kt
def patch_request_status_callers(pkg: Path) -> int:
    changed = 0

    # NativeRequestsView.kt
    nrv = pkg / "NativeRequestsView.kt"
    text, nl = read_text_keep_nl(nrv)
    orig = text
    old_nrv = """            val statusTv = TextView(context).apply {
                text = item.statusDescription"""
    new_nrv = """            val statusTv = TextView(context).apply {
                text = ShiftRequestsHelper.resolveStatusLabel(context, item)"""
    if old_nrv in text:
        text = text.replace(old_nrv, new_nrv, 1)
    if text != orig:
        write_text_keep_nl(nrv, text, nl)
        print("  [PÄIVITETTY] NativeRequestsView.kt: toiveiden tilapillerit sovelluksen kielellä")
        changed += 1
    else:
        print("  [OK - jo sovellettu] NativeRequestsView.kt")

    # NativeRequestsFormSheet.kt
    nrfs = pkg / "NativeRequestsFormSheet.kt"
    text, nl = read_text_keep_nl(nrfs)
    orig = text
    old_nrfs = """                TextView(context).apply {
                    text = activeState.statusText"""
    new_nrfs = """                TextView(context).apply {
                    text = ShiftRequestsHelper.resolveStatusLabelByCode(context, activeState.statusCode, activeState.statusText)"""
    if old_nrfs in text:
        text = text.replace(old_nrfs, new_nrfs, 1)
    if text != orig:
        write_text_keep_nl(nrfs, text, nl)
        print("  [PÄIVITETTY] NativeRequestsFormSheet.kt: lomakkeen tilapalkki sovelluksen kielellä")
        changed += 1
    else:
        print("  [OK - jo sovellettu] NativeRequestsFormSheet.kt")

    # ShiftReminderReceiver.kt
    srr = pkg / "ShiftReminderReceiver.kt"
    text, nl = read_text_keep_nl(srr)
    orig = text
    old_srr_p2 = "DemoModeHelper.str(context, R.string.notif_req_processed_title, item.statusDescription),"
    new_srr_p2 = "DemoModeHelper.str(context, R.string.notif_req_processed_title, ShiftRequestsHelper.resolveStatusLabel(context, item)),"
    old_srr_raw = 'if (en) "Request processed: ${item.statusDescription}" else "Toive käsitelty: ${item.statusDescription}",'
    new_srr_raw = 'val locStatus = ShiftRequestsHelper.resolveStatusLabel(context, item)\n                                    if (en) "Request processed: $locStatus" else "Toive käsitelty: $locStatus",'
    if old_srr_p2 in text:
        text = text.replace(old_srr_p2, new_srr_p2, 1)
    elif old_srr_raw in text:
        text = text.replace(old_srr_raw, new_srr_raw, 1)
    if text != orig:
        write_text_keep_nl(srr, text, nl)
        print("  [PÄIVITETTY] ShiftReminderReceiver.kt: toiveilmoituksen tilateksti sovelluksen kielellä")
        changed += 1
    else:
        print("  [OK - jo sovellettu] ShiftReminderReceiver.kt")

    return changed


def main() -> int:
    root = find_repo_root()
    if root is None:
        print("[VIRHE] Projektin juurihakemistoa ei löytynyt.")
        return 1

    pkg = root / "app/src/main/java/fi/numeron/vuorovahti"
    changed = 0

    changed += ensure_required_strings(root)

    for fname, fn in [
        ("ShiftDomainUtils.kt", patch_shift_domain_utils),
        ("NativeStampView.kt", patch_native_stamp_view),
        ("NativeStampShiftLogic.kt", patch_native_stamp_shift_logic),
        ("NativeStampFormSheet.kt", patch_native_stamp_form_sheet),
        ("ShiftRequestsHelper.kt", patch_shift_requests_helper),
    ]:
        p = pkg / fname
        if not p.exists():
            print(f"  [VIRHE] Tiedostoa ei löytynyt: {fname}")
            return 1
        print(f"Käsitellään: {p.relative_to(root)}")
        if fn(p):
            changed += 1

    changed += patch_request_status_callers(pkg)

    print(f"\nValmis! Muokattuja tiedostoja: {changed}.")
    print("Huom: app/build.gradle.kts-versiota ei korotettu, koska build.yml hoitaa versionkorotuksen.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
