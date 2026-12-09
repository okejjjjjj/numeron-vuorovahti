#!/usr/bin/env python3
# Numeron Vuorovahti - Demotilan laajennus (vuorolista, toiveet + 5 min ilmoitus, leimauslomake, FI/EN)
#
# 1. DemoModeHelper.kt:
#    - Pidempi demovuorolista (-7..+27 pv) ja kellonaikakohtainen tämän päivän vuoro
#    - Paikallinen tallennus, muokkaus ja poisto demotoiveille (5 min viiveellä hyväksyntä/hylkäys)
#    - Paikallinen tallennus, muokkaus ja poisto puuttuville/olemassa oleville demoleimauksille
#    - Siivoaa kaikki demotoiveet clearDemoDataOnExit()-kutsussa
# 2. ShiftReminderReceiver.kt:
#    - Ajastettu ACTION_DEMO_REQUEST_DECISION -hälytys ja normaali tilamuutosilmoitus 5 min kuluttua
# 3. NativeRequestsView.kt & NativeRequestsFormSheet.kt:
#    - Sallii uuden toiveen luonnin ja olemassa olevan toiveen muokkauksen/poiston demotilassa
#    - Näyttää lomakkeen yläosassa ja tallennus-toastissa huomautuksen 5 min demokäsittelystä
#      (ei vastaa oikeaa tilannetta)
# 4. NativeStampView.kt, NativeStampShiftLogic.kt & NativeStampFormSheet.kt:
#    - Sallii puuttuvan leimauksen lisäyksen ja yksittäisen demoleimauksen muokkauksen/poiston
# 5. NativeShiftsSearchSheet.kt:
#    - Näyttää demotoiveet myös kalenterihaun Toiveet-suodattimessa
# 6. values-fi/strings.xml & values/strings.xml:
#    - Lisää/päivittää demotilan merkkijonot suomeksi ja englanniksi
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
            "org.json.JSONArray",
            "org.json.JSONObject",
        ],
    )

    old_shifts = """        val pastMorning = demoShift(-2, 7, -2, 15, morningDesc)
        val todayShift = demoShift(0, 7, 0, 15, morningDesc)
        val partialShift = demoShift(
            1,
            8,
            1,
            12,
            str(context, R.string.ui_4274953f)
        )
        val sharedEvening = demoShift(2, 13, 2, 21, eveningDesc)
        val sharedLeave = WorkShift(
            leaveTitle,
            today.plusDays(5).atStartOfDay(),
            today.plusDays(7).atStartOfDay(),
            true,
            unitName,
            str(context, R.string.ui_db9d273d)
        )

        return if ((variant and 1) == 0) {
            listOf(
                pastSickLeave,
                pastMorning,
                todayShift,
                partialShift,
                sharedEvening,
                demoShift(3, 21, 4, 7, nightDesc),
                sharedLeave,
                demoShift(8, 12, 8, 20, eveningDesc),
                demoShift(10, 7, 10, 15, morningDesc)
            )
        } else {
            listOf(
                pastSickLeave,
                demoShift(-3, 13, -3, 21, eveningDesc),
                todayShift,
                demoShift(1, 13, 1, 21, eveningDesc),
                partialShift,
                sharedEvening,
                demoShift(4, 7, 4, 15, morningDesc),
                sharedLeave,
                demoShift(9, 21, 10, 7, nightDesc)
            )
        }"""

    new_shifts = """        val nowHour = LocalTime.now().hour
        val todayShift = when {
            nowHour < 13 -> demoShift(0, 7, 0, 15, morningDesc)
            nowHour < 21 -> demoShift(0, 13, 0, 21, eveningDesc)
            else -> demoShift(0, 21, 1, 7, nightDesc)
        }
        val pastMorning = demoShift(-2, 7, -2, 15, morningDesc)
        val partialShift = demoShift(
            1,
            8,
            1,
            12,
            str(context, R.string.ui_4274953f)
        )
        val sharedEvening = demoShift(2, 13, 2, 21, eveningDesc)
        val sharedLeave = WorkShift(
            leaveTitle,
            today.plusDays(6).atStartOfDay(),
            today.plusDays(9).atStartOfDay(),
            true,
            unitName,
            str(context, R.string.ui_db9d273d)
        )

        return if ((variant and 1) == 0) {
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

    if old_shifts in text:
        text = text.replace(old_shifts, new_shifts, 1)

    old_reqs_fn = """    fun generateDemoRequests(context: Context): List<PersonRequestItem> {
        val today = LocalDate.now()
        return listOf(
            PersonRequestItem(
                id = 1,
                type = str(context, R.string.ui_165e7136),
                dateFrom = today.plusDays(10),
                dateTo = today.plusDays(10),
                timeFromText = "",
                timeToText = "",
                info = str(context, R.string.ui_552d6a06),
                statusCode = 50,
                statusDescription = str(context, R.string.req_status_approved),
                belongsToSeries = false,
                approvedBy = "esimies@organisaatio.fi",
                approvedDateMs = System.currentTimeMillis() - 3600_000L * 5
            ),
            PersonRequestItem(
                id = 2,
                type = str(context, R.string.notif_default_subtitle),
                dateFrom = today.plusDays(14),
                dateTo = today.plusDays(14),
                timeFromText = "",
                timeToText = "",
                info = "",
                statusCode = 10,
                statusDescription = str(context, R.string.req_status_pending),
                belongsToSeries = false,
                approvedBy = "",
                approvedDateMs = null
            )
        )
    }"""

    new_reqs_fn = """    const val DEMO_REQUEST_DECISION_DELAY_MS = 5L * 60_000L
    private const val KEY_DEMO_CUSTOM_REQUESTS = "demo_custom_requests_json"
    private const val KEY_DEMO_DELETED_REQUESTS = "demo_deleted_request_ids"
    private const val KEY_DEMO_REQ_SEQ = "demo_request_submit_seq"

    fun getDemoRequestTypes(context: Context): List<RequestTypeOption> = listOf(
        RequestTypeOption(1, str(context, R.string.ui_165e7136)),
        RequestTypeOption(2, str(context, R.string.notif_default_subtitle)),
        RequestTypeOption(3, str(context, R.string.demo_req_type_evening)),
        RequestTypeOption(4, str(context, R.string.demo_req_type_night))
    )

    private fun resolveDemoRequestTypeLabel(context: Context, typeId: Int): String =
        getDemoRequestTypes(context).firstOrNull { it.id == typeId }?.label
            ?: str(context, R.string.ui_165e7136)

    private fun resolveDemoStatusDescription(context: Context, statusCode: Int): String = when (statusCode) {
        50 -> str(context, R.string.req_status_approved)
        80 -> str(context, R.string.req_status_rejected)
        else -> str(context, R.string.req_status_pending)
    }

    private fun demoRequestFromJson(context: Context, obj: JSONObject): PersonRequestItem? {
        val id = obj.optInt("id", 0)
        if (id <= 0) return null
        val typeId = obj.optInt("typeId", 1)
        val df = try { LocalDate.parse(obj.optString("dateFrom", "")) } catch (_: Exception) { null } ?: return null
        val dt = try { LocalDate.parse(obj.optString("dateTo", "")) } catch (_: Exception) { df }
        val statusCode = obj.optInt("statusCode", 10)
        val approvedMs = obj.optLong("approvedDateMs", 0L).takeIf { it > 0L }
        val approvedBy = if (statusCode == 50 || statusCode == 80) "esimies@organisaatio.fi" else ""
        return PersonRequestItem(
            id = id,
            type = resolveDemoRequestTypeLabel(context, typeId),
            dateFrom = df,
            dateTo = dt,
            timeFromText = obj.optString("timeFrom", ""),
            timeToText = obj.optString("timeTo", ""),
            info = obj.optString("info", ""),
            statusCode = statusCode,
            statusDescription = resolveDemoStatusDescription(context, statusCode),
            belongsToSeries = false,
            approvedBy = approvedBy,
            approvedDateMs = approvedMs
        )
    }

    fun generateDemoRequests(context: Context): List<PersonRequestItem> {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val today = LocalDate.now()
        val nowMs = System.currentTimeMillis()
        val deletedIds = prefs.getStringSet(KEY_DEMO_DELETED_REQUESTS, emptySet()).orEmpty()
            .mapNotNull { it.toIntOrNull() }
            .toSet()

        val customList = mutableListOf<PersonRequestItem>()
        val customIds = HashSet<Int>()
        val rawJson = prefs.getString(KEY_DEMO_CUSTOM_REQUESTS, null)
        if (!rawJson.isNullOrBlank()) {
            try {
                val arr = JSONArray(rawJson)
                var mutated = false
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    val status = obj.optInt("statusCode", 10)
                    val decisionAt = obj.optLong("decisionAtMs", 0L)
                    if (status == 10 && decisionAt in 1L..nowMs) {
                        val target = obj.optInt("targetStatusCode", 50)
                        obj.put("statusCode", target)
                        obj.put("approvedDateMs", nowMs)
                        mutated = true
                    }
                    demoRequestFromJson(context, obj)?.let { item ->
                        if (item.id !in deletedIds) {
                            customList.add(item)
                            customIds.add(item.id)
                        }
                    }
                }
                if (mutated) {
                    prefs.edit().putString(KEY_DEMO_CUSTOM_REQUESTS, arr.toString()).apply()
                }
            } catch (_: Exception) {
            }
        }

        val defaults = listOf(
            PersonRequestItem(
                id = 1,
                type = str(context, R.string.ui_165e7136),
                dateFrom = today.plusDays(10),
                dateTo = today.plusDays(10),
                timeFromText = "",
                timeToText = "",
                info = str(context, R.string.ui_552d6a06),
                statusCode = 50,
                statusDescription = str(context, R.string.req_status_approved),
                belongsToSeries = false,
                approvedBy = "esimies@organisaatio.fi",
                approvedDateMs = nowMs - 3600_000L * 5
            ),
            PersonRequestItem(
                id = 2,
                type = str(context, R.string.notif_default_subtitle),
                dateFrom = today.plusDays(14),
                dateTo = today.plusDays(14),
                timeFromText = "",
                timeToText = "",
                info = "",
                statusCode = 10,
                statusDescription = str(context, R.string.req_status_pending),
                belongsToSeries = false,
                approvedBy = "",
                approvedDateMs = null
            )
        ).filter { it.id !in deletedIds && it.id !in customIds }

        return (defaults + customList).sortedBy { it.dateFrom ?: LocalDate.MAX }
    }

    fun buildDemoRequestFormState(
        context: Context,
        requestId: Int?,
        preselectedDate: LocalDate?,
        preselectedTypeId: Int?
    ): RequestFormState {
        val types = getDemoRequestTypes(context)
        val existing = requestId?.takeIf { it > 0 }?.let { id ->
            generateDemoRequests(context).firstOrNull { it.id == id }
        }
        val isEdit = existing != null
        val selectedType = when {
            existing != null -> types.firstOrNull { it.label.equals(existing.type, ignoreCase = true) }?.id ?: 1
            preselectedTypeId != null && types.any { it.id == preselectedTypeId } -> preselectedTypeId
            else -> types.first().id
        }
        val df = existing?.dateFrom ?: preselectedDate ?: LocalDate.now().plusDays(1)
        val dt = existing?.dateTo ?: df
        val isFullDay = existing == null || (existing.timeFromText.isBlank() && existing.timeToText.isBlank())
        val statusCode = existing?.statusCode ?: 10
        return RequestFormState(
            actionUrl = "",
            hiddenFields = emptyMap(),
            rowId = existing?.id ?: 0,
            statusCode = statusCode,
            statusText = resolveDemoStatusDescription(context, statusCode),
            requestTypes = types,
            selectedTypeId = selectedType,
            isTypeReadOnly = false,
            isFullDay = isFullDay,
            showFullDaySwitch = true,
            isFullDayOnly = false,
            isOneDayOnly = false,
            isDateToReadOnly = false,
            isTimeFromReadOnly = false,
            isTimeToReadOnly = false,
            dateFromText = df.format(FMT_FULL_DATE),
            timeFromText = existing?.timeFromText?.ifBlank { "07:00" } ?: "07:00",
            dateToText = dt.format(FMT_FULL_DATE),
            timeToText = existing?.timeToText?.ifBlank { "15:00" } ?: "15:00",
            infoText = existing?.info.orEmpty(),
            setupMessage = str(context, R.string.demo_req_setup_note),
            paymentLockMessage = "",
            canSave = true,
            canDelete = isEdit
        )
    }

    fun saveDemoRequest(
        context: Context,
        existingId: Int,
        typeId: Int,
        isFullDay: Boolean,
        dateFrom: LocalDate,
        timeFrom: String,
        dateTo: LocalDate,
        timeTo: String,
        info: String
    ): PersonRequestItem {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val arr = try {
            JSONArray(prefs.getString(KEY_DEMO_CUSTOM_REQUESTS, "[]") ?: "[]")
        } catch (_: Exception) {
            JSONArray()
        }
        val nowMs = System.currentTimeMillis()
        val seq = prefs.getInt(KEY_DEMO_REQ_SEQ, 0) + 1
        val assignedId = if (existingId > 0) {
            existingId
        } else {
            var maxId = 1000
            for (i in 0 until arr.length()) {
                val oid = arr.optJSONObject(i)?.optInt("id", 0) ?: 0
                if (oid > maxId) maxId = oid
            }
            maxId + 1
        }
        val targetStatus = if (seq % 3 == 0) 80 else 50
        val decisionAtMs = nowMs + DEMO_REQUEST_DECISION_DELAY_MS
        val newObj = JSONObject().apply {
            put("id", assignedId)
            put("typeId", typeId)
            put("dateFrom", dateFrom.toString())
            put("dateTo", dateTo.toString())
            put("timeFrom", if (isFullDay) "" else timeFrom)
            put("timeTo", if (isFullDay) "" else timeTo)
            put("info", info)
            put("statusCode", 10)
            put("targetStatusCode", targetStatus)
            put("decisionAtMs", decisionAtMs)
            put("approvedDateMs", 0L)
            put("notified", false)
        }
        val updatedArr = JSONArray()
        for (i in 0 until arr.length()) {
            val obj = arr.optJSONObject(i) ?: continue
            if (obj.optInt("id", 0) != assignedId) {
                updatedArr.put(obj)
            }
        }
        updatedArr.put(newObj)

        val deletedSet = prefs.getStringSet(KEY_DEMO_DELETED_REQUESTS, emptySet())?.toMutableSet() ?: mutableSetOf()
        deletedSet.remove(assignedId.toString())

        prefs.edit()
            .putInt(KEY_DEMO_REQ_SEQ, seq)
            .putString(KEY_DEMO_CUSTOM_REQUESTS, updatedArr.toString())
            .putStringSet(KEY_DEMO_DELETED_REQUESTS, deletedSet)
            .apply()

        ShiftReminderReceiver.scheduleDemoRequestDecisionAlarm(context, assignedId, decisionAtMs)
        return demoRequestFromJson(context, newObj) ?: PersonRequestItem(
            id = assignedId,
            type = resolveDemoRequestTypeLabel(context, typeId),
            dateFrom = dateFrom,
            dateTo = dateTo,
            timeFromText = if (isFullDay) "" else timeFrom,
            timeToText = if (isFullDay) "" else timeTo,
            info = info,
            statusCode = 10,
            statusDescription = resolveDemoStatusDescription(context, 10),
            belongsToSeries = false,
            approvedBy = "",
            approvedDateMs = null
        )
    }

    fun deleteDemoRequest(context: Context, requestId: Int): Boolean {
        if (requestId <= 0) return false
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val arr = try {
            JSONArray(prefs.getString(KEY_DEMO_CUSTOM_REQUESTS, "[]") ?: "[]")
        } catch (_: Exception) {
            JSONArray()
        }
        val kept = JSONArray()
        for (i in 0 until arr.length()) {
            val obj = arr.optJSONObject(i) ?: continue
            if (obj.optInt("id", 0) != requestId) {
                kept.put(obj)
            }
        }
        val deletedSet = prefs.getStringSet(KEY_DEMO_DELETED_REQUESTS, emptySet())?.toMutableSet() ?: mutableSetOf()
        deletedSet.add(requestId.toString())
        prefs.edit()
            .putString(KEY_DEMO_CUSTOM_REQUESTS, kept.toString())
            .putStringSet(KEY_DEMO_DELETED_REQUESTS, deletedSet)
            .apply()
        ShiftReminderReceiver.cancelDemoRequestDecisionAlarm(context, requestId)
        return true
    }

    fun processPendingDemoRequestDecision(context: Context, requestId: Int): PersonRequestItem? {
        if (requestId <= 0 || !isDemoEnabled(context)) return null
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val raw = prefs.getString(KEY_DEMO_CUSTOM_REQUESTS, null) ?: return null
        val arr = try { JSONArray(raw) } catch (_: Exception) { return null }
        val nowMs = System.currentTimeMillis()
        for (i in 0 until arr.length()) {
            val obj = arr.optJSONObject(i) ?: continue
            if (obj.optInt("id", 0) != requestId) continue
            if (obj.optBoolean("notified", false)) return null
            val target = obj.optInt("targetStatusCode", 50)
            obj.put("statusCode", target)
            obj.put("approvedDateMs", nowMs)
            obj.put("notified", true)
            prefs.edit().putString(KEY_DEMO_CUSTOM_REQUESTS, arr.toString()).apply()
            return demoRequestFromJson(context, obj)
        }
        return null
    }

    private fun readDemoStampEntries(context: Context): MutableList<Triple<LocalDate, LocalTime, Boolean>> {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val defaultHist = defaultDemoStampHistory(context)
        val rawHist = prefs.getString("demo_stamp_history", defaultHist) ?: defaultHist
        val out = mutableListOf<Triple<LocalDate, LocalTime, Boolean>>()
        rawHist.lineSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .forEach { line ->
                val parts = line.split("|").map { it.trim() }
                if (parts.size < 3) return@forEach
                val d = try { LocalDate.parse(parts[0], FMT_FULL_DATE) } catch (_: Exception) { null } ?: return@forEach
                val t = try { LocalTime.parse(parts[1], FMT_TIME) } catch (_: Exception) { null } ?: return@forEach
                val isIn = parts[2].equals("Sisään", true) || parts[2].equals("In", true)
                out.add(Triple(d, t, isIn))
            }
        return out
    }

    private fun writeDemoStampEntries(context: Context, entries: List<Triple<LocalDate, LocalTime, Boolean>>) {
        val sorted = entries
            .sortedByDescending { LocalDateTime.of(it.first, it.second) }
            .take(MAX_DEMO_HISTORY_ROWS)
        val raw = sorted.joinToString("\n") { (d, t, isIn) ->
            "${d.format(FMT_FULL_DATE)} | ${t.format(FMT_TIME)} | ${if (isIn) "Sisään" else "Ulos"}"
        }
        val latestIn = sorted.firstOrNull()?.third ?: false
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString("demo_stamp_history", raw)
            .putBoolean("demo_stamped_in", latestIn)
            .apply()
    }

    fun getDemoStampHistoryRows(context: Context): List<StampHistoryRow> {
        val today = LocalDate.now()
        return readDemoStampEntries(context).mapIndexed { idx, (d, t, isIn) ->
            val dayDisplay = if (d == today) str(context, R.string.ui_0f2d125f) else d.format(FMT_FULL_DATE)
            val dirLabel = str(context, if (isIn) R.string.stamp_dir_in else R.string.stamp_dir_out)
            StampHistoryRow(
                rowId = (idx + 1).toString(),
                dayText = dayDisplay,
                timeText = t.format(FMT_TIME),
                directionText = dirLabel,
                isIn = isIn,
                typeText = ""
            )
        }
    }

    fun buildDemoStampEditPanelState(context: Context, stampId: Long): StampEditPanelState {
        val entries = readDemoStampEntries(context)
        val idx = (stampId - 1L).toInt()
        val existing = if (stampId > 0L && idx in entries.indices) entries[idx] else null
        val isInNext = !context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getBoolean("demo_stamped_in", false)
        val dir = existing?.let { if (it.third) "IN" else "OUT" } ?: if (isInNext) "IN" else "OUT"
        val date = existing?.first ?: LocalDate.now()
        val time = existing?.second ?: LocalTime.now().withSecond(0).withNano(0)
        val summary = existing?.let {
            val dirLabel = str(context, if (it.third) R.string.stamp_dir_in else R.string.stamp_dir_out)
            "${it.first.format(FMT_FULL_DATE)} ${it.second.format(FMT_TIME)} • $dirLabel"
        }.orEmpty()
        return StampEditPanelState(
            stampId = if (existing != null) stampId else 0L,
            currentSummary = summary,
            direction = dir,
            reasonCodes = listOf(
                StampReasonCode(0, str(context, R.string.ui_079a731b)),
                StampReasonCode(7, str(context, R.string.ui_3ad5a658))
            ),
            selectedReasonCodeId = 0,
            dateText = date.format(FMT_FULL_DATE),
            isDateLocked = false,
            timeText = time.format(FMT_TIME),
            commentText = "",
            timeWindowHint = str(context, R.string.demo_stamp_hint),
            canDelete = existing != null,
            verificationToken = ""
        )
    }

    fun saveDemoEditedOrMissingStamp(
        context: Context,
        stampId: Long,
        direction: String,
        date: LocalDate,
        time: LocalTime
    ) {
        val entries = readDemoStampEntries(context)
        val isIn = !direction.equals("OUT", ignoreCase = true)
        val idx = (stampId - 1L).toInt()
        if (stampId > 0L && idx in entries.indices) {
            entries[idx] = Triple(date, time, isIn)
        } else {
            entries.add(0, Triple(date, time, isIn))
        }
        writeDemoStampEntries(context, entries)
    }

    fun deleteDemoStamp(context: Context, stampId: Long) {
        val entries = readDemoStampEntries(context)
        val idx = (stampId - 1L).toInt()
        if (stampId > 0L && idx in entries.indices) {
            entries.removeAt(idx)
            writeDemoStampEntries(context, entries)
        }
    }"""

    if "KEY_DEMO_CUSTOM_REQUESTS" not in text and old_reqs_fn in text:
        text = text.replace(old_reqs_fn, new_reqs_fn, 1)

    old_clear = """            .remove("demo_stamped_in")
            .remove("demo_stamp_history")
            .remove("demo_shift_variant")
            .apply()"""

    new_clear = """            .remove("demo_stamped_in")
            .remove("demo_stamp_history")
            .remove("demo_shift_variant")
            .remove(KEY_DEMO_CUSTOM_REQUESTS)
            .remove(KEY_DEMO_DELETED_REQUESTS)
            .remove(KEY_DEMO_REQ_SEQ)
            .apply()"""

    if "remove(KEY_DEMO_CUSTOM_REQUESTS)" not in text and old_clear in text:
        text = text.replace(old_clear, new_clear, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] DemoModeHelper.kt")
        return True
    print("  [OK - jo sovellettu] DemoModeHelper.kt")
    return False


# 2. ShiftReminderReceiver.kt
def patch_shift_reminder_receiver(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    old_const = '        const val ACTION_LIVE_PILL_UPDATE = "fi.numeron.vuorovahti.ACTION_LIVE_PILL_UPDATE"'
    new_const = (
        '        const val ACTION_LIVE_PILL_UPDATE = "fi.numeron.vuorovahti.ACTION_LIVE_PILL_UPDATE"\n'
        '        const val ACTION_DEMO_REQUEST_DECISION = "fi.numeron.vuorovahti.ACTION_DEMO_REQUEST_DECISION"'
    )
    if "ACTION_DEMO_REQUEST_DECISION" not in text and old_const in text:
        text = text.replace(old_const, new_const, 1)

    old_onreceive_anchor = "            if (action == ACTION_REVERT_ALL_CALENDAR_CHANGES) {"
    new_onreceive_block = """            if (action == ACTION_DEMO_REQUEST_DECISION) {
                val appCtx = context.applicationContext
                val reqId = intent.getIntExtra("DEMO_REQ_ID", -1)
                if (reqId > 0 && DemoModeHelper.isDemoEnabled(appCtx)) {
                    val updated = DemoModeHelper.processPendingDemoRequestDecision(appCtx, reqId)
                    if (updated != null) {
                        val dateStr = updated.dateFrom?.format(FMT_DATE_DMY).orEmpty()
                        val bodyText = if (dateStr.isNotEmpty()) "${updated.type} ($dateStr)" else updated.type
                        showRequestDecisionNotification(
                            appCtx,
                            DemoModeHelper.str(
                                appCtx,
                                R.string.notif_req_processed_title,
                                ShiftRequestsHelper.resolveStatusLabel(appCtx, updated)
                            ),
                            bodyText,
                            updated.id
                        )
                    }
                }
                return
            }

            if (action == ACTION_REVERT_ALL_CALENDAR_CHANGES) {"""

    if "if (action == ACTION_DEMO_REQUEST_DECISION)" not in text and old_onreceive_anchor in text:
        text = text.replace(old_onreceive_anchor, new_onreceive_block, 1)

    old_notif_fn = "        fun showRequestDecisionNotification(context: Context, title: String, body: String, id: Int) {"
    new_notif_helpers = """        fun scheduleDemoRequestDecisionAlarm(context: Context, requestId: Int, triggerAtMs: Long) {
            try {
                val appCtx = context.applicationContext
                val alarmManager = appCtx.getSystemService(Context.ALARM_SERVICE) as AlarmManager
                val intent = Intent(appCtx, InternalReceiver::class.java).apply {
                    action = ACTION_DEMO_REQUEST_DECISION
                    putExtra("DEMO_REQ_ID", requestId)
                }
                val reqCode = 900_000 + (requestId and 0x7FFF)
                val pi = PendingIntent.getBroadcast(
                    appCtx,
                    reqCode,
                    intent,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )
                if (ShiftReminderScheduler.canScheduleExactAlarms(appCtx)) {
                    alarmManager.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAtMs, pi)
                } else {
                    alarmManager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAtMs, pi)
                }
            } catch (_: Exception) {
            }
        }

        fun cancelDemoRequestDecisionAlarm(context: Context, requestId: Int) {
            try {
                val appCtx = context.applicationContext
                val alarmManager = appCtx.getSystemService(Context.ALARM_SERVICE) as AlarmManager
                val intent = Intent(appCtx, InternalReceiver::class.java).apply {
                    action = ACTION_DEMO_REQUEST_DECISION
                }
                val reqCode = 900_000 + (requestId and 0x7FFF)
                val pi = PendingIntent.getBroadcast(
                    appCtx,
                    reqCode,
                    intent,
                    PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE
                )
                if (pi != null) {
                    alarmManager.cancel(pi)
                    pi.cancel()
                }
            } catch (_: Exception) {
            }
        }

        fun showRequestDecisionNotification(context: Context, title: String, body: String, id: Int) {"""

    if "fun scheduleDemoRequestDecisionAlarm(" not in text and old_notif_fn in text:
        text = text.replace(old_notif_fn, new_notif_helpers, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] ShiftReminderReceiver.kt")
        return True
    print("  [OK - jo sovellettu] ShiftReminderReceiver.kt")
    return False


# 3. NativeRequestsView.kt
def patch_native_requests_view(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    old_new_req = """    private fun openNewRequest() {
        if (DemoModeHelper.isDemoEnabled(context)) {
            Toast.makeText(
                context,
                DemoModeHelper.str(context, R.string.ui_68f7d08c),
                Toast.LENGTH_SHORT
            ).show()
            return
        }
        val baseUrl = UrlNormalizer.getSavedBaseUrl(context)
        if (baseUrl.isBlank()) {
            Toast.makeText(
                context,
                DemoModeHelper.str(context, R.string.ui_f1bb9f37),
                Toast.LENGTH_LONG
            ).show()
            return
        }
        openRequestFormSheet(requestId = null)
    }"""

    new_new_req = """    private fun openNewRequest() {
        if (!DemoModeHelper.isDemoEnabled(context)) {
            val baseUrl = UrlNormalizer.getSavedBaseUrl(context)
            if (baseUrl.isBlank()) {
                Toast.makeText(
                    context,
                    DemoModeHelper.str(context, R.string.ui_f1bb9f37),
                    Toast.LENGTH_LONG
                ).show()
                return
            }
        }
        openRequestFormSheet(requestId = null)
    }"""

    if old_new_req in text:
        text = text.replace(old_new_req, new_new_req, 1)

    old_card_click = """                setOnClickListener {
                    if (isDemo) {
                        Toast.makeText(
                            context,
                            DemoModeHelper.str(context, R.string.ui_f64895e6),
                            Toast.LENGTH_SHORT
                        ).show()
                    } else if (baseUrl.isNotBlank()) {
                        openRequestFormSheet(requestId = item.id)
                    }
                }"""

    new_card_click = """                setOnClickListener {
                    if (isDemo || baseUrl.isNotBlank()) {
                        openRequestFormSheet(requestId = item.id)
                    }
                }"""

    if old_card_click in text:
        text = text.replace(old_card_click, new_card_click, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] NativeRequestsView.kt")
        return True
    print("  [OK - jo sovellettu] NativeRequestsView.kt")
    return False


# 4. NativeRequestsFormSheet.kt
def patch_requests_form_sheet(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    old_guard = """    if (DemoModeHelper.isDemoEnabled(context)) {
        Toast.makeText(
            context,
            DemoModeHelper.str(context, R.string.ui_1d904340),
            Toast.LENGTH_SHORT
        ).show()
        return
    }
    val baseUrl = UrlNormalizer.getSavedBaseUrl(context)
    if (baseUrl.isBlank()) {
        Toast.makeText(
            context,
            DemoModeHelper.str(context, R.string.ui_f1bb9f37),
            Toast.LENGTH_LONG
        ).show()
        return
    }"""

    new_guard = """    val isDemo = DemoModeHelper.isDemoEnabled(context)
    if (!isDemo) {
        val baseUrl = UrlNormalizer.getSavedBaseUrl(context)
        if (baseUrl.isBlank()) {
            Toast.makeText(
                context,
                DemoModeHelper.str(context, R.string.ui_f1bb9f37),
                Toast.LENGTH_LONG
            ).show()
            return
        }
    }"""

    if old_guard in text:
        text = text.replace(old_guard, new_guard, 1)

    old_type_switch = """                        if (opt.id != selectedTypeId) {
                            val preservedInfo = editInfoRef?.text?.toString().orEmpty()"""

    new_type_switch = """                        if (opt.id != selectedTypeId) {
                            if (isDemo) {
                                selectedTypeId = opt.id
                                btnType.text = opt.label
                                return@setOnClickListener
                            }
                            val preservedInfo = editInfoRef?.text?.toString().orEmpty()"""

    if "if (isDemo) {\n                                selectedTypeId = opt.id" not in text and old_type_switch in text:
        text = text.replace(old_type_switch, new_type_switch, 1)

    old_save_block = """            if (!isEdit) {
                val anchorMonday = ShiftDomainUtils.resolvePeriodAnchorMonday(context)"""

    new_save_block = """            if (isDemo) {
                txtErr.visibility = View.GONE
                DemoModeHelper.saveDemoRequest(
                    context = context,
                    existingId = activeState.rowId,
                    typeId = selectedTypeId,
                    isFullDay = isFullDay,
                    dateFrom = dateFrom,
                    timeFrom = timeFrom.format(fmtHm),
                    dateTo = effectiveEnd,
                    timeTo = timeTo.format(fmtHm),
                    info = editInfo.text?.toString()?.trim().orEmpty()
                )
                UiStyleHelper.performStampSuccessHaptic(context)
                dialog.dismiss()
                refreshAfterWebEdit()
                onRequestSaved?.invoke()
                Toast.makeText(
                    context,
                    DemoModeHelper.str(context, R.string.demo_req_saved_toast),
                    Toast.LENGTH_LONG
                ).show()
                return@setOnClickListener
            }
            if (!isEdit) {
                val anchorMonday = ShiftDomainUtils.resolvePeriodAnchorMonday(context)"""

    if "DemoModeHelper.saveDemoRequest(" not in text and old_save_block in text:
        text = text.replace(old_save_block, new_save_block, 1)

    old_del_block = """                onPositive = {
                    txtErr.visibility = View.GONE
                    setBusy(true)
                    activeFormJob?.cancel()
                    activeFormJob = scope.launch {"""

    new_del_block = """                onPositive = {
                    if (isDemo) {
                        DemoModeHelper.deleteDemoRequest(context, activeState.rowId)
                        UiStyleHelper.performStampSuccessHaptic(context)
                        dialog.dismiss()
                        refreshAfterWebEdit()
                        onRequestSaved?.invoke()
                        Toast.makeText(
                            context,
                            DemoModeHelper.str(context, R.string.ui_7de7c34c),
                            Toast.LENGTH_SHORT
                        ).show()
                        return@showConfirmBottomSheet
                    }
                    txtErr.visibility = View.GONE
                    setBusy(true)
                    activeFormJob?.cancel()
                    activeFormJob = scope.launch {"""

    if "DemoModeHelper.deleteDemoRequest(" not in text and old_del_block in text:
        text = text.replace(old_del_block, new_del_block, 1)

    old_show = """    dialog.show()

    if (memCachedNewForm != null) {"""

    new_show = """    dialog.show()

    if (isDemo) {
        val demoForm = DemoModeHelper.buildDemoRequestFormState(
            context = context,
            requestId = requestId,
            preselectedDate = preselectedDate,
            preselectedTypeId = preselectedTypeId
        )
        populateForm(demoForm, null, preselectedDate)
        return
    }

    if (memCachedNewForm != null) {"""

    if "DemoModeHelper.buildDemoRequestFormState(" not in text and old_show in text:
        text = text.replace(old_show, new_show, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] NativeRequestsFormSheet.kt")
        return True
    print("  [OK - jo sovellettu] NativeRequestsFormSheet.kt")
    return False


# 5. NativeStampView.kt
def patch_native_stamp_view(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    old_forgotten = """            setOnClickListener {
                if (DemoModeHelper.isDemoEnabled(context)) {
                    Toast.makeText(
                        context,
                        DemoModeHelper.str(context, R.string.ui_53ac5bd8),
                        Toast.LENGTH_SHORT
                    ).show()
                } else {
                    showStampFormSheet(stampId = null)
                }
            }"""

    new_forgotten = """            setOnClickListener {
                showStampFormSheet(stampId = null)
            }"""

    if old_forgotten in text:
        text = text.replace(old_forgotten, new_forgotten, 1)

    old_demo_rows = """        val defaultHist = DemoModeHelper.defaultDemoStampHistory(context)
        val rawHist = prefs.getString("demo_stamp_history", defaultHist) ?: defaultHist
        val today = LocalDate.now()
        val todayStr = today.format(FMT_FULL_DATE)

        val rows = rawHist.lineSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .mapNotNull { line ->
                val parts = line.split("|").map { it.trim() }
                if (parts.size < 3) return@mapNotNull null
                val dayDisplay = if (parts[0] == todayStr) (DemoModeHelper.str(context, R.string.ui_0f2d125f)) else parts[0]
                val isRowIn = parts[2].equals("Sisään", true) || parts[2].equals("In", true)
                val dirLabel = DemoModeHelper.str(context, if (isRowIn) R.string.stamp_dir_in else R.string.stamp_dir_out)
                StampHistoryRow("", dayDisplay, parts[1], dirLabel, isRowIn, "")
            }
            .toList()"""

    new_demo_rows = """        val today = LocalDate.now()
        val rows = DemoModeHelper.getDemoStampHistoryRows(context)"""

    if "DemoModeHelper.getDemoStampHistoryRows(" not in text and old_demo_rows in text:
        text = text.replace(old_demo_rows, new_demo_rows, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] NativeStampView.kt")
        return True
    print("  [OK - jo sovellettu] NativeStampView.kt")
    return False


# 6. NativeStampShiftLogic.kt
def patch_stamp_shift_logic(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    text = text.replace(
        "            if (!isDemo && row.rowId.isNotEmpty()) {",
        "            if (row.rowId.isNotEmpty()) {",
    )
    text = text.replace(
        "        if (!isDemo && row.rowId.isNotEmpty()) {",
        "        if (row.rowId.isNotEmpty()) {",
    )

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] NativeStampShiftLogic.kt")
        return True
    print("  [OK - jo sovellettu] NativeStampShiftLogic.kt")
    return False


# 7. NativeStampFormSheet.kt
def patch_stamp_form_sheet(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    old_guard = """    if (DemoModeHelper.isDemoEnabled(context)) {
        Toast.makeText(
            context,
            DemoModeHelper.str(context, R.string.ui_62f690b8),
            Toast.LENGTH_SHORT
        ).show()
        return
    }
    val baseUrl = UrlNormalizer.getSavedBaseUrl(context)
    if (baseUrl.isBlank()) {
        Toast.makeText(
            context,
            DemoModeHelper.str(context, R.string.ui_f1bb9f37),
            Toast.LENGTH_LONG
        ).show()
        return
    }"""

    new_guard = """    val isDemo = DemoModeHelper.isDemoEnabled(context)
    if (!isDemo) {
        val baseUrl = UrlNormalizer.getSavedBaseUrl(context)
        if (baseUrl.isBlank()) {
            Toast.makeText(
                context,
                DemoModeHelper.str(context, R.string.ui_f1bb9f37),
                Toast.LENGTH_LONG
            ).show()
            return
        }
    }"""

    if old_guard in text:
        text = text.replace(old_guard, new_guard, 1)

    old_save = """            txtSheetError.visibility = View.GONE
            setSheetBusy(true)
            activeStampSheetJob?.cancel()
            activeStampSheetJob = scope.launch saveStampJob@{"""

    new_save = """            if (isDemo) {
                txtSheetError.visibility = View.GONE
                DemoModeHelper.saveDemoEditedOrMissingStamp(
                    context = context,
                    stampId = panelState.stampId,
                    direction = selectedDir,
                    date = selectedDate,
                    time = selectedTime
                )
                UiStyleHelper.performStampSuccessHaptic(context)
                dialog.dismiss()
                loadState(forceNetwork = false, fromSwipe = false)
                ShiftWidgetProvider.updateAllWidgets(context)
                QuickStampTileService.requestTileUpdate(context)
                Toast.makeText(
                    context,
                    DemoModeHelper.str(context, R.string.ui_2d93a757),
                    Toast.LENGTH_SHORT
                ).show()
                return@setOnClickListener
            }
            txtSheetError.visibility = View.GONE
            setSheetBusy(true)
            activeStampSheetJob?.cancel()
            activeStampSheetJob = scope.launch saveStampJob@{"""

    if "DemoModeHelper.saveDemoEditedOrMissingStamp(" not in text and old_save in text:
        text = text.replace(old_save, new_save, 1)

    old_del = """                onPositive = {
                    txtSheetError.visibility = View.GONE
                    setSheetBusy(true)
                    activeStampSheetJob?.cancel()
                    activeStampSheetJob = scope.launch deleteStampJob@{"""

    new_del = """                onPositive = {
                    if (isDemo) {
                        DemoModeHelper.deleteDemoStamp(context, panelState.stampId)
                        UiStyleHelper.performStampSuccessHaptic(context)
                        dialog.dismiss()
                        loadState(forceNetwork = false, fromSwipe = false)
                        ShiftWidgetProvider.updateAllWidgets(context)
                        QuickStampTileService.requestTileUpdate(context)
                        Toast.makeText(
                            context,
                            DemoModeHelper.str(context, R.string.ui_4d6f1f6b),
                            Toast.LENGTH_SHORT
                        ).show()
                        return@showConfirmBottomSheet
                    }
                    txtSheetError.visibility = View.GONE
                    setSheetBusy(true)
                    activeStampSheetJob?.cancel()
                    activeStampSheetJob = scope.launch deleteStampJob@{"""

    if "DemoModeHelper.deleteDemoStamp(" not in text and old_del in text:
        text = text.replace(old_del, new_del, 1)

    old_show = """    dialog.show()

    val memCachedPanel = NumeronApiClient.getMemoryCachedStampPanel(context, targetId)"""

    new_show = """    dialog.show()

    if (isDemo) {
        renderStampForm(
            panelState = DemoModeHelper.buildDemoStampEditPanelState(context, targetId),
            refreshForgottenInBg = false
        )
        return
    }

    val memCachedPanel = NumeronApiClient.getMemoryCachedStampPanel(context, targetId)"""

    if "DemoModeHelper.buildDemoStampEditPanelState(" not in text and old_show in text:
        text = text.replace(old_show, new_show, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] NativeStampFormSheet.kt")
        return True
    print("  [OK - jo sovellettu] NativeStampFormSheet.kt")
    return False


# 8. NativeShiftsSearchSheet.kt (demotoiveet mukaan hakuun)
def patch_search_sheet(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    old_block = """        } else if (selectedFilter == "REQUESTS") {
            if (!DemoModeHelper.isDemoEnabled(context)) {
                val cachedReqs = ShiftRequestsHelper.loadDistinctUserRequests(context)"""

    new_block = """        } else if (selectedFilter == "REQUESTS") {
            run {
                val cachedReqs = ShiftRequestsHelper.loadDistinctUserRequests(context)"""

    if old_block in text:
        text = text.replace(old_block, new_block, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] NativeShiftsSearchSheet.kt: demotoiveet mukaan kalenterihakuun")
        return True
    print("  [OK - jo sovellettu] NativeShiftsSearchSheet.kt")
    return False


# 9. strings.xml (FI & EN)
STRINGS_FI = [
    ("demo_req_type_evening", "Iltavuoro"),
    ("demo_req_type_night", "Yövuoro"),
    ("demo_req_saved_toast", "Demotoive tallennettu — käsitellään demotilassa 5 min sisällä (ei vastaa oikeaa tilannetta)"),
    ("demo_req_setup_note", "Demotila: toive käsitellään 5 minuutin sisällä ja siitä lähetetään ilmoitus. Tämä ei vastaa oikeaa tilannetta."),
    ("demo_stamp_hint", "Demotila: muutokset tallennetaan paikallisesti laitteelle."),
]

STRINGS_EN = [
    ("demo_req_type_evening", "Evening shift"),
    ("demo_req_type_night", "Night shift"),
    ("demo_req_saved_toast", "Demo request saved — processed within 5 min in demo mode (does not reflect real-life processing)"),
    ("demo_req_setup_note", "Demo mode: this request will be processed within 5 minutes with a notification. This does not reflect real-life processing."),
    ("demo_stamp_hint", "Demo mode: changes are saved locally on this device."),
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
        ("ShiftReminderReceiver.kt", patch_shift_reminder_receiver),
        ("NativeRequestsView.kt", patch_native_requests_view),
        ("NativeRequestsFormSheet.kt", patch_requests_form_sheet),
        ("NativeStampView.kt", patch_native_stamp_view),
        ("NativeStampShiftLogic.kt", patch_stamp_shift_logic),
        ("NativeStampFormSheet.kt", patch_stamp_form_sheet),
        ("NativeShiftsSearchSheet.kt", patch_search_sheet),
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
