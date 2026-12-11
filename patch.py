#!/usr/bin/env python3
# Numeron Vuorovahti - Ilmoita tiedotteen lukittautuvan jakson Google-kalenterimerkinnöistä ja avaa suora toivelomake (patch.py)
#
# 1. CalendarSyncHelper.kt:
#    - Lisää `findConflictsInRange(context, rangeStart, rangeEnd)`, joka hakee kohdekalenterista
#      kyseiselle aikavälille osuvat merkinnät (`!belongsToCurrentUser`) päiväkohtaisina.
# 2. NativeBulletinsSheet.kt:
#    - Siivoaa mahdolliset aiemmat duplikaatti- tai väärään kohtaan osuneet `syncCalEnabled`/`periodConflicts`-lohkot.
#    - Lisää varoituskortin `dialog`- ja `navigatingToCalendar`-muuttujien määrittelyn jälkeen ja avaa
#      merkintää napauttamalla uuden toiveen lomakkeen esivalitulla päivällä (`preselectedDate = ev.date`).
# 3. MainActivity.kt:
#    - Lisää apumetodin `ensureNativeRequestsViewForRequest()`, jotta `NativeRequestsView.openRequestFormSheet`
#      voidaan kutsua oikealla vastaanottajatyypillä.
# 4. values/strings.xml & values-fi/strings.xml:
#    - Lisää lokalisoidut tekstit (FI/EN).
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


HELPER_METHODS_KT = r'''    data class CalendarConflictEvent(
        val eventId: Long,
        val title: String,
        val date: LocalDate,
        val isAllDay: Boolean,
        val startMs: Long,
        val endMs: Long
    )

    fun findConflictsInRange(
        context: Context,
        rangeStart: LocalDate,
        rangeEnd: LocalDate,
        calendarIdOverride: Long? = null
    ): List<CalendarConflictEvent> {
        if (rangeEnd.isBefore(rangeStart)) return emptyList()
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.READ_CALENDAR) != PackageManager.PERMISSION_GRANTED) {
            return emptyList()
        }
        val calId = calendarIdOverride ?: getTargetCalendarId(context) ?: return emptyList()
        val zone = ZoneId.systemDefault()
        val userTag = getUserTag(context)

        val rangeStartLocalMs = rangeStart.atStartOfDay(zone).toInstant().toEpochMilli()
        val rangeEndLocalMs = rangeEnd.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
        val rangeStartUtcMs = rangeStart.atStartOfDay().toInstant(ZoneOffset.UTC).toEpochMilli()
        val rangeEndUtcMs = rangeEnd.plusDays(1).atStartOfDay().toInstant(ZoneOffset.UTC).toEpochMilli()
        val queryMinStartMs = minOf(rangeStartLocalMs, rangeStartUtcMs)
        val queryMaxEndMs = maxOf(rangeEndLocalMs, rangeEndUtcMs)

        val projection = arrayOf(
            CalendarContract.Events._ID,
            CalendarContract.Events.TITLE,
            CalendarContract.Events.DESCRIPTION,
            CalendarContract.Events.DTSTART,
            CalendarContract.Events.DTEND,
            CalendarContract.Events.ALL_DAY
        )
        val selection = "${CalendarContract.Events.CALENDAR_ID} = ? AND " +
            "${CalendarContract.Events.DTEND} > ? AND " +
            "${CalendarContract.Events.DTSTART} < ? AND " +
            "${CalendarContract.Events.DELETED} = 0"
        val selectionArgs = arrayOf(calId.toString(), queryMinStartMs.toString(), queryMaxEndMs.toString())

        val results = mutableListOf<CalendarConflictEvent>()
        try {
            context.contentResolver.query(CalendarContract.Events.CONTENT_URI, projection, selection, selectionArgs, null)?.use { c ->
                while (c.moveToNext()) {
                    val id = c.getLong(0)
                    val title = c.getString(1)?.trim().orEmpty()
                    val desc = c.getString(2).orEmpty()
                    val sMs = c.getLong(3)
                    val eMs = c.getLong(4)
                    val allDay = c.getInt(5) == 1

                    if (belongsToCurrentUser(desc, title, userTag)) continue

                    if (allDay) {
                        val evStart = Instant.ofEpochMilli(sMs).atZone(ZoneOffset.UTC).toLocalDate()
                        val evEndIncl = Instant.ofEpochMilli(eMs).atZone(ZoneOffset.UTC).toLocalDate().minusDays(1)
                        val effEnd = if (evEndIncl.isBefore(evStart)) evStart else evEndIncl
                        var d = maxOf(evStart, rangeStart)
                        val lastD = minOf(effEnd, rangeEnd)
                        while (!d.isAfter(lastD)) {
                            results.add(CalendarConflictEvent(id, title, d, true, sMs, eMs))
                            d = d.plusDays(1)
                        }
                    } else {
                        val evStart = Instant.ofEpochMilli(sMs).atZone(zone).toLocalDate()
                        val evEnd = Instant.ofEpochMilli(
                            if (eMs > sMs) eMs - 1L else sMs
                        ).atZone(zone).toLocalDate()
                        var d = maxOf(evStart, rangeStart)
                        val lastD = minOf(evEnd, rangeEnd)
                        while (!d.isAfter(lastD)) {
                            results.add(CalendarConflictEvent(id, title, d, false, sMs, eMs))
                            d = d.plusDays(1)
                        }
                    }
                }
            }
        } catch (_: Exception) {
        }
        return results.sortedWith(compareBy<CalendarConflictEvent> { it.date }.thenBy { it.startMs })
    }
'''
BULLETIN_CONFLICT_BLOCK = r'''        val syncCalEnabled = !DemoModeHelper.isDemoEnabled(context) &&
            context.numeronPrefs().getBoolean("sync_calendar_enabled", false)
        val periodConflicts = if (syncCalEnabled && parsedDeadline != null) {
            CalendarSyncHelper.findConflictsInRange(context, parsedDeadline.periodStart, parsedDeadline.periodEnd)
        } else {
            emptyList()
        }
        if (periodConflicts.isNotEmpty()) {
            val (warnBgHex, warnBdHex, warnFgHex) = UiStyleHelper.warningColors(context)
            val warnColor = UiStyleHelper.parseColorCached(warnFgHex)
            val conflictCard = LinearLayout(context).apply {
                orientation = VERTICAL
                background = UiStyleHelper.hairlineBg(context, warnBgHex, 12f, warnBdHex)
                setPadding(dp(12), dp(10), dp(12), dp(10))
            }
            conflictCard.addView(
                TextView(context).apply {
                    text = DemoModeHelper.str(context, R.string.bulletin_cal_conflicts_title, periodConflicts.size)
                    setTextColor(warnColor)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                    setTypeface(typeface, Typeface.BOLD)
                    UiStyleHelper.applyTabularNums(this)
                }
            )
            val weekdays = ShiftDomainUtils.getWeekdaysShort(context)
            for (ev in periodConflicts.take(8)) {
                val dow = weekdays[ev.date.dayOfWeek.value - 1]
                val dateLabel = "$dow ${ev.date.format(ShiftDomainUtils.FMT_DATE_SINGLE)}"
                val evTitleSafe = ev.title.ifBlank { DemoModeHelper.str(context, R.string.bulletin_cal_conflict_untitled) }
                val row = LinearLayout(context).apply {
                    orientation = HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    background = UiStyleHelper.rippleHairlineBg(context, cardAltHex, 10f, strokeHex = null)
                    setPadding(dp(10), dp(7), dp(10), dp(7))
                    setOnClickListener {
                        UiStyleHelper.performTickHaptic(it)
                        navigatingToCalendar = true
                        dialog.dismiss()
                        val reqView = (context as? MainActivity)?.ensureNativeRequestsViewForRequest()
                        if (reqView != null) {
                            reqView.openRequestFormSheet(
                                requestId = null,
                                preselectedDate = ev.date,
                                preselectedTypeId = null
                            )
                        } else {
                            onOpenCalendarDate?.invoke(ev.date)
                        }
                    }
                }
                val infoCol = LinearLayout(context).apply { orientation = VERTICAL }
                infoCol.addView(
                    TextView(context).apply {
                        text = "$dateLabel  •  $evTitleSafe"
                        setTextColor(primaryColor)
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                        setTypeface(typeface, Typeface.BOLD)
                        UiStyleHelper.applyTabularNums(this)
                    }
                )
                infoCol.addView(
                    TextView(context).apply {
                        text = DemoModeHelper.str(context, R.string.bulletin_cal_conflict_add_req)
                        setTextColor(warnColor)
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                        setTypeface(typeface, Typeface.BOLD)
                    }
                )
                row.addView(infoCol, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
                val chev = ImageView(context).apply {
                    setImageDrawable(UiStyleHelper.tintedIconDrawable(context, R.drawable.ic_chevron_small, UiStyleHelper.textMutedHex(context)))
                }
                row.addView(chev, LayoutParams(dp(16), dp(16)))
                conflictCard.addView(
                    row,
                    LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                        topMargin = dp(6)
                    }
                )
            }
            if (periodConflicts.size > 8) {
                conflictCard.addView(
                    TextView(context).apply {
                        text = DemoModeHelper.str(context, R.string.bulletin_cal_conflicts_more, periodConflicts.size - 8)
                        setTextColor(mutedColor)
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                        setPadding(0, dp(4), 0, 0)
                        UiStyleHelper.applyTabularNums(this)
                    }
                )
            }
            root.addView(
                conflictCard,
                LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                    bottomMargin = dp(12)
                }
            )
        }
'''

EN_STRINGS = [
    ("bulletin_cal_conflicts_title", "Calendar events during locking period (%1$d)"),
    ("bulletin_cal_conflict_untitled", "Calendar event"),
    ("bulletin_cal_conflict_add_req", "Tap to add request for this date →"),
    ("bulletin_cal_conflicts_more", "+ %1$d more events in period"),
]

FI_STRINGS = [
    ("bulletin_cal_conflicts_title", "Kalenterimerkinnät lukittautuvalla jaksolla (%1$d)"),
    ("bulletin_cal_conflict_untitled", "Kalenterimerkintä"),
    ("bulletin_cal_conflict_add_req", "Napauta lisätäksesi toiveen tälle päivälle →"),
    ("bulletin_cal_conflicts_more", "+ %1$d muuta merkintää jaksolla"),
]


def patch_strings_xml(path: Path, entries: list[tuple[str, str]]) -> bool:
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
            print(f"  [VIRHE] </resources> ei löytynyt: {path}")
            return False
        text = text.replace("</resources>", "".join(to_append) + "</resources>", 1)
    if text != orig:
        write_text_keep_nl(path, text, nl)
        print(f"  [PÄIVITETTY] {path.relative_to(path.parents[3])}")
        return True
    print(f"  [OK - jo sovellettu] {path.relative_to(path.parents[3])}")
    return False


def patch_calendar_sync_helper(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text
    if "fun findConflictsInRange(" in text:
        print("  [OK - jo sovellettu] CalendarSyncHelper.kt")
        return False

    anchor = "    private fun queryFutureOwnedEventIds("
    if anchor not in text:
        print("  [VIRHE] queryFutureOwnedEventIds-ankkuria ei löytynyt: CalendarSyncHelper.kt")
        return False

    text = text.replace(anchor, HELPER_METHODS_KT + "\n" + anchor, 1)
    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] CalendarSyncHelper.kt")
        return True
    return False


def _remove_existing_conflict_blocks(text: str) -> str:
    marker = "val syncCalEnabled ="
    while marker in text:
        idx = text.index(marker)
        line_start = text.rfind("\n", 0, idx)
        start_pos = 0 if line_start == -1 else line_start + 1
        if_idx = text.find("if (periodConflicts.isNotEmpty()) {", idx)
        if if_idx == -1:
            break
        brace_start = text.index("{", if_idx)
        depth = 0
        pos = brace_start
        in_str = False
        escaped = False
        while pos < len(text):
            ch = text[pos]
            if in_str:
                if escaped:
                    escaped = False
                elif ch == "\\":
                    escaped = True
                elif ch == '"':
                    in_str = False
            else:
                if ch == '"':
                    in_str = True
                elif ch == "{":
                    depth += 1
                elif ch == "}":
                    depth -= 1
                    if depth == 0:
                        end_pos = pos + 1
                        if end_pos < len(text) and text[end_pos] == "\n":
                            end_pos += 1
                        text = text[:start_pos] + text[end_pos:]
                        break
            pos += 1
        else:
            break
    return text


def patch_bulletins_sheet(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    cleaned = _remove_existing_conflict_blocks(text)
    anchor = "        val returnOnDismiss = (onDismissReturn != null)"
    if anchor not in cleaned:
        print("  [VIRHE] returnOnDismiss-ankkuria ei löytynyt: NativeBulletinsSheet.kt")
        return False

    desired = cleaned.replace(anchor, anchor + "\n" + BULLETIN_CONFLICT_BLOCK.rstrip("\n"), 1)
    if desired != orig:
        write_text_keep_nl(path, desired, nl)
        print("  [PÄIVITETTY] NativeBulletinsSheet.kt")
        return True
    print("  [OK - jo sovellettu] NativeBulletinsSheet.kt")
    return False


def patch_main_activity(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text
    if "fun ensureNativeRequestsViewForRequest(" in text:
        print("  [OK - jo sovellettu] MainActivity.kt")
        return False

    anchor = "    private fun ensureNativeRequestsView(): NativeRequestsView {"
    if anchor not in text:
        print("  [VIRHE] ensureNativeRequestsView-ankkuria ei löytynyt: MainActivity.kt")
        return False

    fn_def = "    internal fun ensureNativeRequestsViewForRequest(): NativeRequestsView = ensureNativeRequestsView()\n\n" + anchor
    text = text.replace(anchor, fn_def, 1)
    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] MainActivity.kt")
        return True
    return False


def main() -> int:
    root = find_repo_root()
    if root is None:
        print("[VIRHE] Projektin juurihakemistoa ei löytynyt.")
        return 1

    changed = 0
    for rel, entries in [
        ("app/src/main/res/values/strings.xml", EN_STRINGS),
        ("app/src/main/res/values-fi/strings.xml", FI_STRINGS),
    ]:
        p = root / rel
        if not p.exists():
            print(f"[VIRHE] Tiedostoa ei löytynyt: {rel}")
            return 1
        if patch_strings_xml(p, entries):
            changed += 1

    pkg = root / "app/src/main/java/fi/numeron/vuorovahti"
    for fname, fn in [
        ("CalendarSyncHelper.kt", patch_calendar_sync_helper),
        ("NativeBulletinsSheet.kt", patch_bulletins_sheet),
        ("MainActivity.kt", patch_main_activity),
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
