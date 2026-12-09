#!/usr/bin/env python3
# Numeron Vuorovahti - Demotilan 30 s toivekäsittely, vieras osasto oletuksena & kalenterin vuoromuutokset (patch.py)
#
# 1. DemoModeHelper.kt:
#    - Lyhentää demotoiveen käsittelyviiveen 5 min -> 30 s (DEMO_REQUEST_DECISION_DELAY_MS = 30_000L)
#    - Lisää vieraan osaston korostuksen oletuksena päälle demotilassa (kotiosasto = demoyksikkö)
#      erillisillä demo-avaimilla, jottei käyttäjän oikeita asetuksia muuteta
#    - Lisää toisen keksityn osaston (Hoivakoti Mäntylä / Care Home Mäntylä) yhteen menneeseen (-6 pv)
#      ja yhteen tulevaan (+11 / +13 pv) demovuoroon
#    - Hyväksytyn demotoiveen kohdalla muokkaa demokalenterin vuoroja tuntitasapainon säilyttäen
#      (vuoron vaihto samalla kestolla tai vuoron siirto vapaalle päivälle samassa 3 viikon jaksossa)
#      ja kirjaa muutokset CalendarChangeTracker.mergeChanges()-kutsulla
#    - Siivoaa demo_shift_overrides_json sekä demo-osastoasetukset clearDemoDataOnExit()-kutsussa
# 2. NativeShiftsGridRenderer.kt:
#    - Näyttää CalendarChangeTracker.getLastChanges() -muutoskorostukset myös demotilassa
#    - Käyttää DemoModeHelper.isHighlightOtherLocationEnabled / resolveHomeUnitName -apufunktioita
# 3. NativeShiftsWeekListSheet.kt, NativeShiftsView.kt, NativeShiftsSearchSheet.kt,
#    ShiftDomainUtils.kt, ScheduleShareHelper.kt, SettingsCalendarTabBuilder.kt, SettingsDialogHelper.kt:
#    - Käyttää DemoModeHelper.isHighlightOtherLocationEnabled / resolveHomeUnitName / saveHighlightOtherLocationSetting
# 4. values-fi/strings.xml & values/strings.xml:
#    - Lisää demo_other_unit_name (FI/EN)
#    - Päivittää demo_req_saved_toast ja demo_req_setup_note -> 30 s / 30 seconds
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


def ensure_imports(text: str, imports: list[str]) -> str:
    missing = [imp for imp in imports if f"import {imp}" not in text]
    if not missing:
        return text
    lines = text.splitlines()
    last_imp_idx = -1
    for idx, line in enumerate(lines):
        if line.startswith("import "):
            last_imp_idx = idx
    if last_imp_idx >= 0:
        ins = [f"import {imp}" for imp in missing]
        lines = lines[: last_imp_idx + 1] + ins + lines[last_imp_idx + 1 :]
        return "\n".join(lines) + ("\n" if text.endswith("\n") else "")
    return text


def upsert_string(text: str, key: str, value: str) -> str:
    pattern = rf'(<string name="{re.escape(key)}">)[^<]*(</string>)'
    if re.search(pattern, text):
        return re.sub(pattern, lambda m: f"{m.group(1)}{value}{m.group(2)}", text, count=1)
    if "</resources>" in text:
        return text.replace("</resources>", f'    <string name="{key}">{value}</string>\n</resources>', 1)
    return text


# 1. DemoModeHelper.kt
def patch_demo_mode_helper(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    text = ensure_imports(
        text,
        [
            "java.time.Duration",
            "java.time.ZoneId",
            "java.util.UUID",
        ],
    )

    # 1a. 5 min -> 30 s
    text = text.replace(
        "    const val DEMO_REQUEST_DECISION_DELAY_MS = 5L * 60_000L",
        "    const val DEMO_REQUEST_DECISION_DELAY_MS = 30_000L",
    )

    # 1b. Other unit + loc param in demoShift + apply overrides in generateDemoWorkShifts
    old_unit_block = """        val unitName = str(context, R.string.ui_121a8b54)
        val morningDesc = str(context, R.string.ui_386c8914)
        val eveningDesc = str(context, R.string.ui_f50d4143)
        val nightDesc = str(context, R.string.ui_86486bfe)
        val leaveTitle = str(context, R.string.ui_7682b2ff)

        fun demoShift(startDayOffset: Long, startHour: Int, endDayOffset: Long, endHour: Int, desc: String): WorkShift =
            WorkShift(
                title = shiftTitle,
                start = LocalDateTime.of(today.plusDays(startDayOffset), LocalTime.of(startHour, 0)),
                end = LocalDateTime.of(today.plusDays(endDayOffset), LocalTime.of(endHour, 0)),
                isAllDayLeave = false,
                location = unitName,
                description = desc
            )"""

    new_unit_block = """        val unitName = str(context, R.string.ui_121a8b54)
        val otherUnitName = str(context, R.string.demo_other_unit_name)
        val morningDesc = str(context, R.string.ui_386c8914)
        val eveningDesc = str(context, R.string.ui_f50d4143)
        val nightDesc = str(context, R.string.ui_86486bfe)
        val leaveTitle = str(context, R.string.ui_7682b2ff)

        fun demoShift(
            startDayOffset: Long,
            startHour: Int,
            endDayOffset: Long,
            endHour: Int,
            desc: String,
            loc: String = unitName
        ): WorkShift =
            WorkShift(
                title = shiftTitle,
                start = LocalDateTime.of(today.plusDays(startDayOffset), LocalTime.of(startHour, 0)),
                end = LocalDateTime.of(today.plusDays(endDayOffset), LocalTime.of(endHour, 0)),
                isAllDayLeave = false,
                location = loc,
                description = desc
            )"""

    if "val otherUnitName =" not in text and old_unit_block in text:
        text = text.replace(old_unit_block, new_unit_block, 1)

    old_return_list = """        return if ((variant and 1) == 0) {
            listOf(
                demoShift(-7, 7, -7, 15, morningDesc),
                demoShift(-6, 13, -6, 21, eveningDesc),
                pastSickLeave,
                pastMorning,
                todayShift,
                partialShift,
                sharedEvening,
                demoShift(3, 21, 4, 7, nightDesc),
                sharedLeave,
                demoShift(10, 7, 10, 15, morningDesc),
                demoShift(11, 13, 11, 21, eveningDesc),
                demoShift(12, 7, 12, 15, morningDesc),
                demoShift(15, 13, 15, 21, eveningDesc),
                demoShift(16, 7, 16, 15, morningDesc),
                demoShift(18, 21, 19, 7, nightDesc),
                demoShift(22, 7, 22, 15, morningDesc),
                demoShift(23, 13, 23, 21, eveningDesc),
                demoShift(24, 7, 24, 15, morningDesc),
                demoShift(26, 13, 26, 21, eveningDesc),
                demoShift(27, 7, 27, 15, morningDesc)
            )
        } else {
            listOf(
                demoShift(-7, 13, -7, 21, eveningDesc),
                demoShift(-6, 7, -6, 15, morningDesc),
                pastSickLeave,
                demoShift(-3, 13, -3, 21, eveningDesc),
                todayShift,
                partialShift,
                sharedEvening,
                demoShift(4, 7, 4, 15, morningDesc),
                sharedLeave,
                demoShift(10, 21, 11, 7, nightDesc),
                demoShift(13, 7, 13, 15, morningDesc),
                demoShift(14, 13, 14, 21, eveningDesc),
                demoShift(17, 7, 17, 15, morningDesc),
                demoShift(18, 13, 18, 21, eveningDesc),
                demoShift(21, 7, 21, 15, morningDesc),
                demoShift(22, 21, 23, 7, nightDesc),
                demoShift(25, 7, 25, 15, morningDesc),
                demoShift(26, 13, 26, 21, eveningDesc)
            )
        }"""

    new_return_list = """        val baseList = if ((variant and 1) == 0) {
            listOf(
                demoShift(-7, 7, -7, 15, morningDesc),
                demoShift(-6, 13, -6, 21, eveningDesc, otherUnitName),
                pastSickLeave,
                pastMorning,
                todayShift,
                partialShift,
                sharedEvening,
                demoShift(3, 21, 4, 7, nightDesc),
                sharedLeave,
                demoShift(10, 7, 10, 15, morningDesc),
                demoShift(11, 13, 11, 21, eveningDesc, otherUnitName),
                demoShift(12, 7, 12, 15, morningDesc),
                demoShift(15, 13, 15, 21, eveningDesc),
                demoShift(16, 7, 16, 15, morningDesc),
                demoShift(18, 21, 19, 7, nightDesc),
                demoShift(22, 7, 22, 15, morningDesc),
                demoShift(23, 13, 23, 21, eveningDesc),
                demoShift(24, 7, 24, 15, morningDesc),
                demoShift(26, 13, 26, 21, eveningDesc),
                demoShift(27, 7, 27, 15, morningDesc)
            )
        } else {
            listOf(
                demoShift(-7, 13, -7, 21, eveningDesc),
                demoShift(-6, 7, -6, 15, morningDesc, otherUnitName),
                pastSickLeave,
                demoShift(-3, 13, -3, 21, eveningDesc),
                todayShift,
                partialShift,
                sharedEvening,
                demoShift(4, 7, 4, 15, morningDesc),
                sharedLeave,
                demoShift(10, 21, 11, 7, nightDesc),
                demoShift(13, 7, 13, 15, morningDesc, otherUnitName),
                demoShift(14, 13, 14, 21, eveningDesc),
                demoShift(17, 7, 17, 15, morningDesc),
                demoShift(18, 13, 18, 21, eveningDesc),
                demoShift(21, 7, 21, 15, morningDesc),
                demoShift(22, 21, 23, 7, nightDesc),
                demoShift(25, 7, 25, 15, morningDesc),
                demoShift(26, 13, 26, 21, eveningDesc)
            )
        }
        return applyDemoShiftOverrides(context, baseList, shiftTitle, unitName)"""

    if "applyDemoShiftOverrides(" not in text and old_return_list in text:
        text = text.replace(old_return_list, new_return_list, 1)

    # 1c. Add keys & helper methods for other-location defaults + shift overrides + calendar sync on approval
    old_keys = """    private const val KEY_DEMO_CUSTOM_REQUESTS = "demo_custom_requests_json"
    private const val KEY_DEMO_DELETED_REQUESTS = "demo_deleted_request_ids"
    private const val KEY_DEMO_REQ_SEQ = "demo_request_submit_seq\""""

    new_keys = """    private const val KEY_DEMO_CUSTOM_REQUESTS = "demo_custom_requests_json"
    private const val KEY_DEMO_DELETED_REQUESTS = "demo_deleted_request_ids"
    private const val KEY_DEMO_REQ_SEQ = "demo_request_submit_seq"
    private const val KEY_DEMO_SHIFT_OVERRIDES = "demo_shift_overrides_json"
    private const val KEY_DEMO_HIGHLIGHT_OTHER = "demo_highlight_other_location_shifts"
    private const val KEY_DEMO_HOME_UNIT = "demo_home_unit_name"

    fun isHighlightOtherLocationEnabled(context: Context): Boolean {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return if (isDemoEnabled(context)) {
            prefs.getBoolean(KEY_DEMO_HIGHLIGHT_OTHER, true)
        } else {
            prefs.getBoolean("highlight_other_location_shifts", false)
        }
    }

    fun resolveHomeUnitName(context: Context): String {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return if (isDemoEnabled(context)) {
            prefs.getString(KEY_DEMO_HOME_UNIT, null)?.takeIf { it.isNotBlank() }
                ?: str(context, R.string.ui_121a8b54)
        } else {
            prefs.getString("home_unit_name", "").orEmpty()
        }
    }

    fun saveHighlightOtherLocationSetting(context: Context, enabled: Boolean, homeUnit: String) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        if (isDemoEnabled(context)) {
            prefs.edit()
                .putBoolean(KEY_DEMO_HIGHLIGHT_OTHER, enabled)
                .putString(KEY_DEMO_HOME_UNIT, homeUnit)
                .apply()
        } else {
            prefs.edit()
                .putBoolean("highlight_other_location_shifts", enabled)
                .putString("home_unit_name", homeUnit)
                .apply()
        }
    }

    private fun applyDemoShiftOverrides(
        context: Context,
        baseList: List<WorkShift>,
        shiftTitle: String,
        defaultUnit: String
    ): List<WorkShift> {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val raw = prefs.getString(KEY_DEMO_SHIFT_OVERRIDES, null) ?: return baseList
        val rootObj = try { JSONObject(raw) } catch (_: Exception) { return baseList }
        if (rootObj.length() == 0) return baseList

        val result = mutableListOf<WorkShift>()
        val handledDates = HashSet<String>()
        for (ws in baseList) {
            if (ws.isAllDayLeave) {
                result.add(ws)
                continue
            }
            val dateKey = ws.start.toLocalDate().toString()
            val ov = rootObj.optJSONObject(dateKey)
            if (ov == null) {
                result.add(ws)
            } else {
                handledDates.add(dateKey)
                if (!ov.optBoolean("removed", false)) {
                    val d = ws.start.toLocalDate()
                    val sh = ov.optInt("startHour", ws.start.hour).coerceIn(0, 23)
                    val eh = ov.optInt("endHour", ws.end.hour).coerceIn(0, 23)
                    val endOff = ov.optInt("endDayOffset", 0).coerceIn(0, 1)
                    val desc = ov.optString("desc", ws.description)
                    val loc = ov.optString("loc", ws.location).ifBlank { defaultUnit }
                    result.add(
                        WorkShift(
                            title = shiftTitle,
                            start = LocalDateTime.of(d, LocalTime.of(sh, 0)),
                            end = LocalDateTime.of(d.plusDays(endOff.toLong()), LocalTime.of(eh, 0)),
                            isAllDayLeave = false,
                            location = loc,
                            description = desc
                        )
                    )
                }
            }
        }
        val keysIter = rootObj.keys()
        while (keysIter.hasNext()) {
            val dateKey = keysIter.next()
            if (dateKey in handledDates) continue
            val ov = rootObj.optJSONObject(dateKey) ?: continue
            if (ov.optBoolean("removed", false)) continue
            val d = try { LocalDate.parse(dateKey) } catch (_: Exception) { null } ?: continue
            val sh = ov.optInt("startHour", 7).coerceIn(0, 23)
            val eh = ov.optInt("endHour", 15).coerceIn(0, 23)
            val endOff = ov.optInt("endDayOffset", 0).coerceIn(0, 1)
            val desc = ov.optString("desc", str(context, R.string.ui_386c8914))
            val loc = ov.optString("loc", defaultUnit).ifBlank { defaultUnit }
            result.add(
                WorkShift(
                    title = shiftTitle,
                    start = LocalDateTime.of(d, LocalTime.of(sh, 0)),
                    end = LocalDateTime.of(d.plusDays(endOff.toLong()), LocalTime.of(eh, 0)),
                    isAllDayLeave = false,
                    location = loc,
                    description = desc
                )
            )
        }
        return result.sortedBy { it.start }
    }

    private fun applyApprovedDemoRequestToCalendar(context: Context, item: PersonRequestItem, typeId: Int) {
        if (item.statusCode != 50) return
        val startDate = item.dateFrom ?: return
        val endDate = item.dateTo ?: startDate
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val overrides = try {
            JSONObject(prefs.getString(KEY_DEMO_SHIFT_OVERRIDES, "{}") ?: "{}")
        } catch (_: Exception) {
            JSONObject()
        }
        val currentShifts = generateDemoWorkShifts(context).toMutableList()
        val zone = ZoneId.systemDefault()
        val anchorMonday = ShiftDomainUtils.resolvePeriodAnchorMonday(context)
        val today = LocalDate.now()
        val shiftTitle = str(context, R.string.notif_default_shift_title)
        val unitName = str(context, R.string.ui_121a8b54)
        val morningDesc = str(context, R.string.ui_386c8914)
        val eveningDesc = str(context, R.string.ui_f50d4143)
        val nightDesc = str(context, R.string.ui_86486bfe)
        val changes = mutableListOf<CalendarChangeItem>()

        fun toMs(ldt: LocalDateTime): Long = ldt.atZone(zone).toInstant().toEpochMilli()

        fun isDayOccupied(d: LocalDate): Boolean = currentShifts.any { ws ->
            if (ws.isAllDayLeave) {
                val s = ws.start.toLocalDate()
                val e = ws.end.toLocalDate().minusDays(1).coerceAtLeast(s)
                !d.isBefore(s) && !d.isAfter(e)
            } else {
                ws.start.toLocalDate() == d
            }
        }

        fun findNearestFreeDayInPeriod(refDate: LocalDate): LocalDate? {
            val period = ShiftDomainUtils.resolvePeriodRange(refDate, anchorMonday)
            val candidates = mutableListOf<LocalDate>()
            var cur = period.start
            while (!cur.isAfter(period.end)) {
                if (cur != refDate && !cur.isBefore(today) && !isDayOccupied(cur)) {
                    candidates.add(cur)
                }
                cur = cur.plusDays(1)
            }
            return candidates.minByOrNull { kotlin.math.abs(java.time.temporal.ChronoUnit.DAYS.between(refDate, it)) }
        }

        fun findNearestDonorShiftInPeriod(refDate: LocalDate): WorkShift? {
            val period = ShiftDomainUtils.resolvePeriodRange(refDate, anchorMonday)
            return currentShifts
                .filter { ws ->
                    !ws.isAllDayLeave &&
                        ws.start.toLocalDate() != refDate &&
                        !ws.start.toLocalDate().isBefore(today) &&
                        !ws.start.toLocalDate().isBefore(period.start) &&
                        !ws.start.toLocalDate().isAfter(period.end)
                }
                .minByOrNull { kotlin.math.abs(java.time.temporal.ChronoUnit.DAYS.between(refDate, it.start.toLocalDate())) }
        }

        var cursor = startDate
        var guard = 0
        while (!cursor.isAfter(endDate) && guard < 14) {
            guard++
            val d = cursor
            cursor = cursor.plusDays(1)
            val existingShift = currentShifts.firstOrNull { !it.isAllDayLeave && it.start.toLocalDate() == d }

            if (typeId == 1) {
                // Vapaapäivätoive työvuoron päälle -> siirretään vuoro lähimmälle vapaalle päivälle samassa jaksossa
                if (existingShift != null) {
                    val targetFree = findNearestFreeDayInPeriod(d)
                    overrides.put(d.toString(), JSONObject().put("removed", true))
                    currentShifts.remove(existingShift)
                    changes.add(
                        CalendarChangeItem(
                            id = "demo_${UUID.randomUUID()}",
                            type = ChangeType.REMOVED,
                            calendarId = -1L,
                            eventId = null,
                            title = existingShift.title,
                            startMs = toMs(existingShift.start),
                            endMs = toMs(existingShift.end),
                            isAllDay = false,
                            location = existingShift.location,
                            description = existingShift.description,
                            prevTitle = existingShift.title,
                            prevStartMs = toMs(existingShift.start),
                            prevEndMs = toMs(existingShift.end),
                            prevLocation = existingShift.location,
                            prevDescription = existingShift.description
                        )
                    )
                    if (targetFree != null) {
                        val sh = existingShift.start.hour
                        val eh = existingShift.end.hour
                        val endOff = if (existingShift.end.toLocalDate().isAfter(existingShift.start.toLocalDate())) 1 else 0
                        val moved = WorkShift(
                            title = shiftTitle,
                            start = LocalDateTime.of(targetFree, LocalTime.of(sh, 0)),
                            end = LocalDateTime.of(targetFree.plusDays(endOff.toLong()), LocalTime.of(eh, 0)),
                            isAllDayLeave = false,
                            location = existingShift.location,
                            description = existingShift.description
                        )
                        overrides.put(
                            targetFree.toString(),
                            JSONObject()
                                .put("startHour", sh)
                                .put("endHour", eh)
                                .put("endDayOffset", endOff)
                                .put("desc", existingShift.description)
                                .put("loc", existingShift.location)
                        )
                        currentShifts.add(moved)
                        changes.add(
                            CalendarChangeItem(
                                id = "demo_${UUID.randomUUID()}",
                                type = ChangeType.ADDED,
                                calendarId = -1L,
                                eventId = null,
                                title = moved.title,
                                startMs = toMs(moved.start),
                                endMs = toMs(moved.end),
                                isAllDay = false,
                                location = moved.location,
                                description = moved.description
                            )
                        )
                    }
                }
            } else {
                // Vuorotoive (2=Aamu, 3=Ilta, 4=Yö)
                val (wantStartH, defaultDurH, wantDesc) = when (typeId) {
                    2 -> Triple(7, 8, morningDesc)
                    3 -> Triple(13, 8, eveningDesc)
                    else -> Triple(21, 10, nightDesc)
                }
                if (existingShift != null) {
                    if (existingShift.start.hour != wantStartH) {
                        val durH = Duration.between(existingShift.start, existingShift.end).toHours().toInt().coerceIn(4, 12)
                        val endTotal = wantStartH + durH
                        val eh = endTotal % 24
                        val endOff = if (endTotal >= 24) 1 else 0
                        val modified = WorkShift(
                            title = shiftTitle,
                            start = LocalDateTime.of(d, LocalTime.of(wantStartH, 0)),
                            end = LocalDateTime.of(d.plusDays(endOff.toLong()), LocalTime.of(eh, 0)),
                            isAllDayLeave = false,
                            location = existingShift.location,
                            description = wantDesc
                        )
                        overrides.put(
                            d.toString(),
                            JSONObject()
                                .put("startHour", wantStartH)
                                .put("endHour", eh)
                                .put("endDayOffset", endOff)
                                .put("desc", wantDesc)
                                .put("loc", existingShift.location)
                        )
                        currentShifts.remove(existingShift)
                        currentShifts.add(modified)
                        changes.add(
                            CalendarChangeItem(
                                id = "demo_${UUID.randomUUID()}",
                                type = ChangeType.MODIFIED,
                                calendarId = -1L,
                                eventId = null,
                                title = modified.title,
                                startMs = toMs(modified.start),
                                endMs = toMs(modified.end),
                                isAllDay = false,
                                location = modified.location,
                                description = modified.description,
                                prevTitle = existingShift.title,
                                prevStartMs = toMs(existingShift.start),
                                prevEndMs = toMs(existingShift.end),
                                prevLocation = existingShift.location,
                                prevDescription = existingShift.description
                            )
                        )
                    }
                } else if (!isDayOccupied(d)) {
                    // Vapaapäivälle toivottu vuoro -> lisätään vuoro ja siirretään toinen vuoro pois samasta jaksosta
                    val donor = findNearestDonorShiftInPeriod(d)
                    val durH = if (donor != null) {
                        Duration.between(donor.start, donor.end).toHours().toInt().coerceIn(4, 12)
                    } else {
                        defaultDurH
                    }
                    val endTotal = wantStartH + durH
                    val eh = endTotal % 24
                    val endOff = if (endTotal >= 24) 1 else 0
                    val added = WorkShift(
                        title = shiftTitle,
                        start = LocalDateTime.of(d, LocalTime.of(wantStartH, 0)),
                        end = LocalDateTime.of(d.plusDays(endOff.toLong()), LocalTime.of(eh, 0)),
                        isAllDayLeave = false,
                        location = unitName,
                        description = wantDesc
                    )
                    overrides.put(
                        d.toString(),
                        JSONObject()
                            .put("startHour", wantStartH)
                            .put("endHour", eh)
                            .put("endDayOffset", endOff)
                            .put("desc", wantDesc)
                            .put("loc", unitName)
                    )
                    currentShifts.add(added)
                    changes.add(
                        CalendarChangeItem(
                            id = "demo_${UUID.randomUUID()}",
                            type = ChangeType.ADDED,
                            calendarId = -1L,
                            eventId = null,
                            title = added.title,
                            startMs = toMs(added.start),
                            endMs = toMs(added.end),
                            isAllDay = false,
                            location = added.location,
                            description = added.description
                        )
                    )
                    if (donor != null) {
                        val donorDate = donor.start.toLocalDate()
                        overrides.put(donorDate.toString(), JSONObject().put("removed", true))
                        currentShifts.remove(donor)
                        changes.add(
                            CalendarChangeItem(
                                id = "demo_${UUID.randomUUID()}",
                                type = ChangeType.REMOVED,
                                calendarId = -1L,
                                eventId = null,
                                title = donor.title,
                                startMs = toMs(donor.start),
                                endMs = toMs(donor.end),
                                isAllDay = false,
                                location = donor.location,
                                description = donor.description,
                                prevTitle = donor.title,
                                prevStartMs = toMs(donor.start),
                                prevEndMs = toMs(donor.end),
                                prevLocation = donor.location,
                                prevDescription = donor.description
                            )
                        )
                    }
                }
            }
        }

        if (changes.isNotEmpty()) {
            prefs.edit().putString(KEY_DEMO_SHIFT_OVERRIDES, overrides.toString()).apply()
            CalendarChangeTracker.mergeChanges(context, changes)
        }
    }"""

    if "KEY_DEMO_SHIFT_OVERRIDES" not in text and old_keys in text:
        text = text.replace(old_keys, new_keys, 1)

    # 1d. Hook applyApprovedDemoRequestToCalendar in generateDemoRequests & processPendingDemoRequestDecision
    old_gen_mutate = """                    if (status == 10 && decisionAt in 1L..nowMs) {
                        val target = obj.optInt("targetStatusCode", 50)
                        obj.put("statusCode", target)
                        obj.put("approvedDateMs", nowMs)
                        mutated = true
                    }"""

    new_gen_mutate = """                    if (status == 10 && decisionAt in 1L..nowMs) {
                        val target = obj.optInt("targetStatusCode", 50)
                        obj.put("statusCode", target)
                        obj.put("approvedDateMs", nowMs)
                        if (target == 50 && !obj.optBoolean("calendarApplied", false)) {
                            obj.put("calendarApplied", true)
                            demoRequestFromJson(context, obj)?.let { approvedItem ->
                                applyApprovedDemoRequestToCalendar(context, approvedItem, obj.optInt("typeId", 1))
                            }
                        }
                        mutated = true
                    }"""

    if 'obj.optBoolean("calendarApplied"' not in text and old_gen_mutate in text:
        text = text.replace(old_gen_mutate, new_gen_mutate, 1)

    old_proc_decision = """            val target = obj.optInt("targetStatusCode", 50)
            obj.put("statusCode", target)
            obj.put("approvedDateMs", nowMs)
            obj.put("notified", true)
            prefs.edit().putString(KEY_DEMO_CUSTOM_REQUESTS, arr.toString()).apply()
            return demoRequestFromJson(context, obj)"""

    new_proc_decision = """            val target = obj.optInt("targetStatusCode", 50)
            obj.put("statusCode", target)
            obj.put("approvedDateMs", nowMs)
            obj.put("notified", true)
            val shouldApplyCal = target == 50 && !obj.optBoolean("calendarApplied", false)
            if (shouldApplyCal) {
                obj.put("calendarApplied", true)
            }
            prefs.edit().putString(KEY_DEMO_CUSTOM_REQUESTS, arr.toString()).apply()
            val item = demoRequestFromJson(context, obj)
            if (shouldApplyCal && item != null) {
                applyApprovedDemoRequestToCalendar(context, item, obj.optInt("typeId", 1))
            }
            return item"""

    if "val shouldApplyCal =" not in text and old_proc_decision in text:
        text = text.replace(old_proc_decision, new_proc_decision, 1)

    # 1e. Clear new demo keys in clearDemoDataOnExit
    old_clear = """            .remove(KEY_DEMO_CUSTOM_REQUESTS)
            .remove(KEY_DEMO_DELETED_REQUESTS)
            .remove(KEY_DEMO_REQ_SEQ)
            .apply()"""

    new_clear = """            .remove(KEY_DEMO_CUSTOM_REQUESTS)
            .remove(KEY_DEMO_DELETED_REQUESTS)
            .remove(KEY_DEMO_REQ_SEQ)
            .remove(KEY_DEMO_SHIFT_OVERRIDES)
            .remove(KEY_DEMO_HIGHLIGHT_OTHER)
            .remove(KEY_DEMO_HOME_UNIT)
            .apply()"""

    if "remove(KEY_DEMO_SHIFT_OVERRIDES)" not in text and old_clear in text:
        text = text.replace(old_clear, new_clear, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] DemoModeHelper.kt")
        return True
    print("  [OK - jo sovellettu] DemoModeHelper.kt")
    return False


# 2. NativeShiftsGridRenderer.kt
def patch_grid_renderer(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    text = text.replace(
        '    val highlightOther = prefs.getBoolean("highlight_other_location_shifts", false)\n'
        '    val homeUnit = prefs.getString("home_unit_name", "").orEmpty()',
        '    val highlightOther = DemoModeHelper.isHighlightOtherLocationEnabled(context)\n'
        '    val homeUnit = DemoModeHelper.resolveHomeUnitName(context)',
    )

    old_changes = """    val openCalendarChanges = if (!DemoModeHelper.isDemoEnabled(context)) {
        CalendarChangeTracker.getLastChanges(context)
    } else {
        emptyList()
    }"""
    new_changes = "    val openCalendarChanges = CalendarChangeTracker.getLastChanges(context)"
    if old_changes in text:
        text = text.replace(old_changes, new_changes, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] NativeShiftsGridRenderer.kt")
        return True
    print("  [OK - jo sovellettu] NativeShiftsGridRenderer.kt")
    return False


# 3. Other-location readers across views/helpers
def patch_other_loc_readers(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    text = text.replace(
        '    val highlightOther = prefs.getBoolean("highlight_other_location_shifts", false)\n'
        '    val homeUnit = prefs.getString("home_unit_name", "").orEmpty()',
        '    val highlightOther = DemoModeHelper.isHighlightOtherLocationEnabled(context)\n'
        '    val homeUnit = DemoModeHelper.resolveHomeUnitName(context)',
    )
    text = text.replace(
        '        val highlightOther = prefs.getBoolean("highlight_other_location_shifts", false)\n'
        '        val homeUnit = prefs.getString("home_unit_name", "").orEmpty()',
        '        val highlightOther = DemoModeHelper.isHighlightOtherLocationEnabled(context)\n'
        '        val homeUnit = DemoModeHelper.resolveHomeUnitName(context)',
    )
    text = text.replace(
        '            val highlightOther = prefs.getBoolean("highlight_other_location_shifts", false)\n'
        '            val homeUnit = prefs.getString("home_unit_name", "").orEmpty()',
        '            val highlightOther = DemoModeHelper.isHighlightOtherLocationEnabled(context)\n'
        '            val homeUnit = DemoModeHelper.resolveHomeUnitName(context)',
    )
    text = text.replace(
        '        if (!prefs.getBoolean("highlight_other_location_shifts", false)) return false\n'
        '        val homeUnitRaw = prefs.getString("home_unit_name", "").orEmpty()',
        '        if (!DemoModeHelper.isHighlightOtherLocationEnabled(context)) return false\n'
        '        val homeUnitRaw = DemoModeHelper.resolveHomeUnitName(context)',
    )

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print(f"  [PÄIVITETTY] {path.name}")
        return True
    print(f"  [OK - jo sovellettu] {path.name}")
    return False


# 4. SettingsCalendarTabBuilder.kt & SettingsDialogHelper.kt
def patch_settings_calendar_tab(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    text = text.replace(
        '        val initialHighlightOther = prefs.getBoolean("highlight_other_location_shifts", false)',
        '        val initialHighlightOther = DemoModeHelper.isHighlightOtherLocationEnabled(context)',
    )
    text = text.replace(
        '            setText(prefs.getString("home_unit_name", ""))',
        '            setText(DemoModeHelper.resolveHomeUnitName(context))',
    )

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] SettingsCalendarTabBuilder.kt")
        return True
    print("  [OK - jo sovellettu] SettingsCalendarTabBuilder.kt")
    return False


def patch_settings_dialog_helper(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    text = text.replace(
        '        val initialHomeUnit = prefs.getString("home_unit_name", "").orEmpty().trim()',
        '        val initialHomeUnit = DemoModeHelper.resolveHomeUnitName(context).trim()',
    )
    old_save = """                    .putBoolean("highlight_other_location_shifts", newHighlightOther)
                    .putString("home_unit_name", newHomeUnit)"""
    if old_save in text:
        text = text.replace(old_save, "", 1)
        anchor = '                    .putBoolean(UiStyleHelper.PREF_TINTED_SHIFTS, newTintedShifts)'
        if "DemoModeHelper.saveHighlightOtherLocationSetting(" not in text and anchor in text:
            # Find the .apply() after anchor and add saveHighlightOtherLocationSetting right after it
            idx = text.find(anchor)
            apply_idx = text.find(".apply()", idx)
            if apply_idx != -1:
                ins_pos = apply_idx + len(".apply()")
                text = (
                    text[:ins_pos]
                    + "\n                DemoModeHelper.saveHighlightOtherLocationSetting(context, newHighlightOther, newHomeUnit)"
                    + text[ins_pos:]
                )

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] SettingsDialogHelper.kt")
        return True
    print("  [OK - jo sovellettu] SettingsDialogHelper.kt")
    return False


# 5. strings.xml (FI & EN)
STRINGS_FI = [
    ("demo_other_unit_name", "Hoivakoti Mäntylä"),
    ("demo_req_saved_toast", "Demotoive tallennettu — käsitellään demotilassa 30 s sisällä (ei vastaa oikeaa tilannetta)"),
    ("demo_req_setup_note", "Demotila: toive käsitellään 30 sekunnin sisällä ja siitä lähetetään ilmoitus. Tämä ei vastaa oikeaa tilannetta."),
]

STRINGS_EN = [
    ("demo_other_unit_name", "Care Home Mäntylä"),
    ("demo_req_saved_toast", "Demo request saved — processed within 30 s in demo mode (does not reflect real-life processing)"),
    ("demo_req_setup_note", "Demo mode: this request will be processed within 30 seconds with a notification. This does not reflect real-life processing."),
]


def patch_strings(path: Path, is_fi: bool) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    pairs = STRINGS_FI if is_fi else STRINGS_EN
    for key, val in pairs:
        text = upsert_string(text, key, val)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print(f"  [PÄIVITETTY] {path.parent.name}/{path.name}")
        return True
    print(f"  [OK - jo sovellettu] {path.parent.name}/{path.name}")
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
        ("NativeShiftsGridRenderer.kt", patch_grid_renderer),
        ("NativeShiftsWeekListSheet.kt", patch_other_loc_readers),
        ("NativeShiftsView.kt", patch_other_loc_readers),
        ("NativeShiftsSearchSheet.kt", patch_other_loc_readers),
        ("ShiftDomainUtils.kt", patch_other_loc_readers),
        ("ScheduleShareHelper.kt", patch_other_loc_readers),
        ("SettingsCalendarTabBuilder.kt", patch_settings_calendar_tab),
        ("SettingsDialogHelper.kt", patch_settings_dialog_helper),
    ]:
        p = pkg / fname
        if not p.exists():
            print(f"[VIRHE] Tiedostoa ei löytynyt: {fname}")
            return 1
        if fn(p):
            changed += 1

    for rel, is_fi in [
        ("app/src/main/res/values-fi/strings.xml", True),
        ("app/src/main/res/values/strings.xml", False),
    ]:
        sp = root / rel
        if not sp.exists():
            print(f"[VIRHE] Tiedostoa ei löytynyt: {rel}")
            return 1
        if patch_strings(sp, is_fi):
            changed += 1

    print(f"\nValmis! Muokattuja tiedostoja: {changed}.")
    print("Huom: app/build.gradle.kts-versiota ei korotettu, koska build.yml hoitaa versionkorotuksen.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
