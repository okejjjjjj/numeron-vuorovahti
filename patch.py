#!/usr/bin/env python3
"""
Numeron Vuorovahti – Idempotentti korjaus-patch.py (NativeShiftsView.kt):
1) Poistaa päällekkäiset systemZone / openCalendarChanges -määritykset ja siistii päivänäkymän muutokset
2) Lisää puuttuvan FMT_TIME-muotoilijan ja korjaa isModifiedShift-viittauksen movedOrModifiedDates-joukkoon
3) Nostaa versionCode +1 ja versionName +1 vain tiedostojen muuttuessa
"""

import re
import sys
from pathlib import Path

DUP_ZONE_BLOCK = '        val systemZone = ZoneId.systemDefault()\n        val openCalendarChanges = if (!DemoModeHelper.isDemoEnabled(context)) {\n            CalendarChangeTracker.getLastChanges(context)\n        } else {\n            emptyList()\n        }\n        val movedOrModifiedDates = HashSet<LocalDate>()\n        for (ch in openCalendarChanges) {\n            val zone = if (ch.isAllDay) ZoneOffset.UTC else systemZone\n            if (ch.type == ChangeType.MODIFIED) {\n                val sDate = Instant.ofEpochMilli(ch.startMs).atZone(zone).toLocalDate()\n                val eDateRaw = Instant.ofEpochMilli(ch.endMs).atZone(zone).toLocalDate()\n                val eDate = if (ch.isAllDay && eDateRaw.isAfter(sDate)) eDateRaw.minusDays(1) else eDateRaw\n                var cur = sDate\n                while (!cur.isAfter(eDate)) {\n                    movedOrModifiedDates.add(cur)\n                    cur = cur.plusDays(1)\n                }\n            } else if (!ch.isAllDay) {\n                val sDate = Instant.ofEpochMilli(ch.startMs).atZone(zone).toLocalDate()\n                movedOrModifiedDates.add(sDate)\n                ch.prevStartMs?.let { pStart ->\n                    movedOrModifiedDates.add(Instant.ofEpochMilli(pStart).atZone(zone).toLocalDate())\n                }\n            }\n        }\n\n        val systemZone = ZoneId.systemDefault()\n        val openCalendarChanges = if (!DemoModeHelper.isDemoEnabled(context)) {\n            CalendarChangeTracker.getLastChanges(context)\n        } else {\n            emptyList()\n        }\n        val modifiedDates = HashSet<LocalDate>()\n        for (ch in openCalendarChanges) {\n            if (ch.type == ChangeType.MODIFIED) {\n                val zone = if (ch.isAllDay) ZoneOffset.UTC else systemZone\n                val sDate = Instant.ofEpochMilli(ch.startMs).atZone(zone).toLocalDate()\n                val eDateRaw = Instant.ofEpochMilli(ch.endMs).atZone(zone).toLocalDate()\n                val eDate = if (ch.isAllDay && eDateRaw.isAfter(sDate)) eDateRaw.minusDays(1) else eDateRaw\n                var cur = sDate\n                while (!cur.isAfter(eDate)) {\n                    modifiedDates.add(cur)\n                    cur = cur.plusDays(1)\n                }\n            }\n        }'
CLEAN_ZONE_BLOCK = '        val systemZone = ZoneId.systemDefault()\n        val openCalendarChanges = if (!DemoModeHelper.isDemoEnabled(context)) {\n            CalendarChangeTracker.getLastChanges(context)\n        } else {\n            emptyList()\n        }\n        val movedOrModifiedDates = HashSet<LocalDate>()\n        for (ch in openCalendarChanges) {\n            val zone = if (ch.isAllDay) ZoneOffset.UTC else systemZone\n            if (ch.type == ChangeType.MODIFIED) {\n                val sDate = Instant.ofEpochMilli(ch.startMs).atZone(zone).toLocalDate()\n                val eDateRaw = Instant.ofEpochMilli(ch.endMs).atZone(zone).toLocalDate()\n                val eDate = if (ch.isAllDay && eDateRaw.isAfter(sDate)) eDateRaw.minusDays(1) else eDateRaw\n                var cur = sDate\n                while (!cur.isAfter(eDate)) {\n                    movedOrModifiedDates.add(cur)\n                    cur = cur.plusDays(1)\n                }\n            } else if (!ch.isAllDay) {\n                val sDate = Instant.ofEpochMilli(ch.startMs).atZone(zone).toLocalDate()\n                movedOrModifiedDates.add(sDate)\n                ch.prevStartMs?.let { pStart ->\n                    movedOrModifiedDates.add(Instant.ofEpochMilli(pStart).atZone(zone).toLocalDate())\n                }\n            }\n        }'

DUP_DAY_CHANGES_SECTION = '        val dayChanges = if (!DemoModeHelper.isDemoEnabled(context)) {\n            val sysZone = ZoneId.systemDefault()\n            CalendarChangeTracker.getLastChanges(context).filter { ch ->\n                val zone = if (ch.isAllDay) ZoneOffset.UTC else sysZone\n                val sDate = Instant.ofEpochMilli(ch.startMs).atZone(zone).toLocalDate()\n                val eDateRaw = Instant.ofEpochMilli(ch.endMs).atZone(zone).toLocalDate()\n                val eDate = if (ch.isAllDay && eDateRaw.isAfter(sDate)) eDateRaw.minusDays(1) else eDateRaw\n                !date.isBefore(sDate) && !date.isAfter(eDate)\n            }\n        } else {\n            emptyList()\n        }\n\n        if (dayChanges.isNotEmpty()) {\n            val (iBg, iBd, iFgHex) = UiStyleHelper.infoColors(context)\n            val chCard = LinearLayout(context).apply {\n                orientation = VERTICAL\n                background = UiStyleHelper.hairlineBg(context, iBg, 12f, iBd)\n                setPadding(dp(12), dp(10), dp(12), dp(10))\n            }\n            chCard.addView(\n                TextView(context).apply {\n                    text = if (en) "CALENDAR SYNC CHANGES" else "KALENTERISYNKRONOINNIN MUUTOKSET"\n                    setTextColor(Color.parseColor(iFgHex))\n                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)\n                    setTypeface(null, Typeface.BOLD)\n                    letterSpacing = 0.05f\n                }\n            )\n            for (ch in dayChanges) {\n                val line = CalendarChangeTracker.formatChangeDisplay(ch, en)\n                chCard.addView(\n                    TextView(context).apply {\n                        text = line\n                        setTextColor(Color.parseColor(UiStyleHelper.textPrimaryHex(context)))\n                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)\n                        setPadding(0, dp(4), 0, 0)\n                        UiStyleHelper.applyTabularNums(this)\n                    }\n                )\n            }\n            contentBox.addView(\n                chCard,\n                LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {\n                    bottomMargin = dp(8)\n                }\n            )\n        }\n\n        val dayChanges = if (!DemoModeHelper.isDemoEnabled(context)) {\n            val sysZone = ZoneId.systemDefault()\n            CalendarChangeTracker.getLastChanges(context).filter { ch ->\n                val zone = if (ch.isAllDay) ZoneOffset.UTC else sysZone\n                val sDate = Instant.ofEpochMilli(ch.startMs).atZone(zone).toLocalDate()\n                val eDateRaw = Instant.ofEpochMilli(ch.endMs).atZone(zone).toLocalDate()\n                val eDate = if (ch.isAllDay && eDateRaw.isAfter(sDate)) eDateRaw.minusDays(1) else eDateRaw\n                val onNewSpan = !date.isBefore(sDate) && !date.isAfter(eDate)\n                val onOldDate = ch.prevStartMs?.let { pStart ->\n                    date == Instant.ofEpochMilli(pStart).atZone(zone).toLocalDate()\n                } == true\n                onNewSpan || onOldDate\n            }\n        } else {\n            emptyList()\n        }\n\n        if (dayChanges.isNotEmpty()) {\n            val (iBg, iBd, iFgHex) = UiStyleHelper.infoColors(context)\n            val chCard = LinearLayout(context).apply {\n                orientation = VERTICAL\n                background = UiStyleHelper.hairlineBg(context, iBg, 12f, iBd)\n                setPadding(dp(12), dp(10), dp(12), dp(10))\n            }\n            chCard.addView(\n                TextView(context).apply {\n                    text = if (en) "CALENDAR SYNC CHANGES" else "KALENTERISYNKRONOINNIN MUUTOKSET"\n                    setTextColor(Color.parseColor(iFgHex))\n                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)\n                    setTypeface(null, Typeface.BOLD)\n                    letterSpacing = 0.05f\n                }\n            )\n            for (ch in dayChanges) {\n                val baseDisplay = CalendarChangeTracker.formatChangeDisplay(ch, en)\n                val extraMoveInfo = if (!ch.isAllDay && ch.prevStartMs != null && ch.prevEndMs != null) {\n                    val zone = ZoneId.systemDefault()\n                    val oldStart = Instant.ofEpochMilli(ch.prevStartMs).atZone(zone).toLocalDateTime()\n                    val oldEnd = Instant.ofEpochMilli(ch.prevEndMs).atZone(zone).toLocalDateTime()\n                    val newStart = Instant.ofEpochMilli(ch.startMs).atZone(zone).toLocalDateTime()\n                    val newEnd = Instant.ofEpochMilli(ch.endMs).atZone(zone).toLocalDateTime()\n                    if (oldStart.toLocalDate() != newStart.toLocalDate() || oldEnd.toLocalDate() != newEnd.toLocalDate()) {\n                        val oldStr = "${oldStart.format(FMT_DATE_PADDED)} ${oldStart.format(FMT_TIME)}–${oldEnd.format(FMT_TIME)}"\n                        val newStr = "${newStart.format(FMT_DATE_PADDED)} ${newStart.format(FMT_TIME)}–${newEnd.format(FMT_TIME)}"\n                        if (en) "Moved: $oldStr → $newStr" else "Siirtynyt: $oldStr → $newStr"\n                    } else {\n                        null\n                    }\n                } else {\n                    null\n                }\n                val fullDisplay = if (extraMoveInfo != null && extraMoveInfo !in baseDisplay) {\n                    "$baseDisplay\n$extraMoveInfo"\n                } else {\n                    baseDisplay\n                }\n                chCard.addView(\n                    TextView(context).apply {\n                        text = fullDisplay\n                        setTextColor(Color.parseColor(UiStyleHelper.textPrimaryHex(context)))\n                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)\n                        setPadding(0, dp(4), 0, 0)\n                        UiStyleHelper.applyTabularNums(this)\n                    }\n                )\n            }\n            contentBox.addView(\n                chCard,\n                LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {\n                    bottomMargin = dp(8)\n                }\n            )\n        }\n\n        root.addView(contentBox)\n\n        val dialog = UiStyleHelper.createBottomSheetDialog(context, root)\n\n        if (dayChanges.isNotEmpty()) {\n            val btnManageChanges = Button(context).apply {\n                text = if (en) "Manage changes" else "Hallitse muutoksia"\n                isAllCaps = false\n                setTextColor(Color.parseColor(UiStyleHelper.accentHex(context)))\n                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)\n                setTypeface(null, Typeface.BOLD)\n                background = UiStyleHelper.rippleHairlineBg(context, btnBg, 12f)\n                setOnClickListener {\n                    UiStyleHelper.performTickHaptic(it)\n                    dialog.dismiss()\n                    CalendarChangeTracker.showManageChangesDialog(context) {\n                        renderCalendarGridIfChanged(forceRender = true)\n                    }\n                }\n            }\n            root.addView(\n                btnManageChanges,\n                LayoutParams(LayoutParams.MATCH_PARENT, dp(42)).apply {\n                    bottomMargin = dp(6)\n                }\n            )\n        }\n\n        if (dayChanges.isNotEmpty()) {\n            val btnManageChanges = Button(context).apply {\n                text = if (en) "Manage changes" else "Hallitse muutoksia"\n                isAllCaps = false\n                setTextColor(Color.parseColor(UiStyleHelper.accentHex(context)))\n                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)\n                setTypeface(null, Typeface.BOLD)\n                background = UiStyleHelper.rippleHairlineBg(context, btnBg, 12f)\n                setOnClickListener {\n                    UiStyleHelper.performTickHaptic(it)\n                    dialog.dismiss()\n                    CalendarChangeTracker.showManageChangesDialog(context) {\n                        renderCalendarGridIfChanged(forceRender = true)\n                    }\n                }\n            }\n            root.addView(\n                btnManageChanges,\n                LayoutParams(LayoutParams.MATCH_PARENT, dp(42)).apply {\n                    bottomMargin = dp(6)\n                }\n            )\n        }\n\n'
CLEAN_DAY_CHANGES_SECTION = '        val dayChanges = if (!DemoModeHelper.isDemoEnabled(context)) {\n            val sysZone = ZoneId.systemDefault()\n            CalendarChangeTracker.getLastChanges(context).filter { ch ->\n                val zone = if (ch.isAllDay) ZoneOffset.UTC else sysZone\n                val sDate = Instant.ofEpochMilli(ch.startMs).atZone(zone).toLocalDate()\n                val eDateRaw = Instant.ofEpochMilli(ch.endMs).atZone(zone).toLocalDate()\n                val eDate = if (ch.isAllDay && eDateRaw.isAfter(sDate)) eDateRaw.minusDays(1) else eDateRaw\n                val onNewSpan = !date.isBefore(sDate) && !date.isAfter(eDate)\n                val onOldDate = ch.prevStartMs?.let { pStart ->\n                    date == Instant.ofEpochMilli(pStart).atZone(zone).toLocalDate()\n                } == true\n                onNewSpan || onOldDate\n            }\n        } else {\n            emptyList()\n        }\n\n        if (dayChanges.isNotEmpty()) {\n            val (iBg, iBd, iFgHex) = UiStyleHelper.infoColors(context)\n            val chCard = LinearLayout(context).apply {\n                orientation = VERTICAL\n                background = UiStyleHelper.hairlineBg(context, iBg, 12f, iBd)\n                setPadding(dp(12), dp(10), dp(12), dp(10))\n            }\n            chCard.addView(\n                TextView(context).apply {\n                    text = if (en) "CALENDAR SYNC CHANGES" else "KALENTERISYNKRONOINNIN MUUTOKSET"\n                    setTextColor(Color.parseColor(iFgHex))\n                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)\n                    setTypeface(null, Typeface.BOLD)\n                    letterSpacing = 0.05f\n                }\n            )\n            for (ch in dayChanges) {\n                val baseDisplay = CalendarChangeTracker.formatChangeDisplay(ch, en)\n                val extraMoveInfo = if (!ch.isAllDay && ch.prevStartMs != null && ch.prevEndMs != null) {\n                    val zone = ZoneId.systemDefault()\n                    val oldStart = Instant.ofEpochMilli(ch.prevStartMs).atZone(zone).toLocalDateTime()\n                    val oldEnd = Instant.ofEpochMilli(ch.prevEndMs).atZone(zone).toLocalDateTime()\n                    val newStart = Instant.ofEpochMilli(ch.startMs).atZone(zone).toLocalDateTime()\n                    val newEnd = Instant.ofEpochMilli(ch.endMs).atZone(zone).toLocalDateTime()\n                    if (oldStart.toLocalDate() != newStart.toLocalDate() || oldEnd.toLocalDate() != newEnd.toLocalDate()) {\n                        val oldStr = "${oldStart.format(FMT_DATE_PADDED)} ${oldStart.format(FMT_TIME)}–${oldEnd.format(FMT_TIME)}"\n                        val newStr = "${newStart.format(FMT_DATE_PADDED)} ${newStart.format(FMT_TIME)}–${newEnd.format(FMT_TIME)}"\n                        if (en) "Moved: $oldStr → $newStr" else "Siirtynyt: $oldStr → $newStr"\n                    } else {\n                        null\n                    }\n                } else {\n                    null\n                }\n                val fullDisplay = if (extraMoveInfo != null && extraMoveInfo !in baseDisplay) {\n                    "$baseDisplay\\n$extraMoveInfo"\n                } else {\n                    baseDisplay\n                }\n                chCard.addView(\n                    TextView(context).apply {\n                        text = fullDisplay\n                        setTextColor(Color.parseColor(UiStyleHelper.textPrimaryHex(context)))\n                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)\n                        setPadding(0, dp(4), 0, 0)\n                        UiStyleHelper.applyTabularNums(this)\n                    }\n                )\n            }\n            contentBox.addView(\n                chCard,\n                LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {\n                    bottomMargin = dp(8)\n                }\n            )\n        }\n\n        root.addView(contentBox)\n\n        val dialog = UiStyleHelper.createBottomSheetDialog(context, root)\n\n        if (dayChanges.isNotEmpty()) {\n            val btnManageChanges = Button(context).apply {\n                text = if (en) "Manage changes" else "Hallitse muutoksia"\n                isAllCaps = false\n                setTextColor(Color.parseColor(UiStyleHelper.accentHex(context)))\n                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)\n                setTypeface(null, Typeface.BOLD)\n                background = UiStyleHelper.rippleHairlineBg(context, btnBg, 12f)\n                setOnClickListener {\n                    UiStyleHelper.performTickHaptic(it)\n                    dialog.dismiss()\n                    CalendarChangeTracker.showManageChangesDialog(context) {\n                        renderCalendarGridIfChanged(forceRender = true)\n                    }\n                }\n            }\n            root.addView(\n                btnManageChanges,\n                LayoutParams(LayoutParams.MATCH_PARENT, dp(42)).apply {\n                    bottomMargin = dp(6)\n                }\n            )\n        }\n\n'

FMT_TIME_OLD = '        private val FMT_DATE_PADDED: DateTimeFormatter = DateTimeFormatter.ofPattern("dd.MM.yyyy")'
FMT_TIME_NEW = '        private val FMT_DATE_PADDED: DateTimeFormatter = DateTimeFormatter.ofPattern("dd.MM.yyyy")\n        private val FMT_TIME: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm")'

MOD_SHIFT_OLD = '                    val isModifiedShift = date in modifiedDates'
MOD_SHIFT_NEW = '                    val isModifiedShift = date in movedOrModifiedDates'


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


def replace_once(text: str, old: str, new: str, label: str) -> str:
    if old and new and old in new:
        if new in text:
            print(f"  [OK - jo sovellettu] {label}")
            return text
        if old in text:
            print(f"  [PÄIVITETTY] {label}")
            return text.replace(old, new, 1)
    else:
        if old in text:
            print(f"  [PÄIVITETTY] {label}")
            return text.replace(old, new, 1)
        if new and new in text:
            print(f"  [OK - jo sovellettu] {label}")
            return text
    print(f"  [VAROITUS - kohdetta ei löytynyt] {label}")
    return text


def patch_native_shifts_view(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    text = replace_once(text, DUP_ZONE_BLOCK, CLEAN_ZONE_BLOCK, "NativeShiftsView: poistettu päällekkäinen systemZone/openCalendarChanges-lohko")
    text = replace_once(text, DUP_DAY_CHANGES_SECTION, CLEAN_DAY_CHANGES_SECTION, "NativeShiftsView: siistitty päivänäkymän muutokset ja hallintapainike")
    text = replace_once(text, FMT_TIME_OLD, FMT_TIME_NEW, "NativeShiftsView: lisätty FMT_TIME")
    text = replace_once(text, MOD_SHIFT_OLD, MOD_SHIFT_NEW, "NativeShiftsView: korjattu viittaus movedOrModifiedDates-joukkoon")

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
        text = text[:m_code.start()] + f"versionCode = {old_v + 1}" + text[m_code.end():]
        print(f"  [PÄIVITETTY] versionCode {old_v} -> {old_v + 1}")

    m_name = re.search(r'versionName\s*=\s*"(\d+)\.(\d+)\.(\d+)"', text)
    if m_name:
        maj, minor, patch_n = int(m_name.group(1)), int(m_name.group(2)), int(m_name.group(3))
        text = text[:m_name.start()] + f'versionName = "{maj}.{minor}.{patch_n + 1}"' + text[m_name.end():]
        print(f'  [PÄIVITETTY] versionName "{maj}.{minor}.{patch_n}" -> "{maj}.{minor}.{patch_n + 1}"')

    if text != orig:
        write_text_keep_nl(path, text, nl)
        return True
    return False


def main() -> int:
    changed = 0
    nsv_path = find_file("NativeShiftsView.kt")
    if nsv_path is None:
        print("[VIRHE] NativeShiftsView.kt ei löytynyt")
        return 1
    print(f"Käsitellään: {nsv_path}")
    if patch_native_shifts_view(nsv_path):
        changed += 1

    gr_path = find_file("build.gradle.kts")
    if gr_path is not None:
        print(f"Käsitellään: {gr_path}")
        if patch_build_gradle(gr_path, should_bump=(changed > 0)):
            changed += 1

    print(f"\nValmis! Muokattuja tiedostoja: {changed}.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
