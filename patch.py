#!/usr/bin/env python3
# Numeron Vuorovahti - Idempotentti jatko-optimointi- ja keskityspatch (patch.py)
# Tarkoitettu ajettavaksi edellisen korjauspatchin jäljiltä (toimii idempotentisti).
# - Luo AppCoroutines.kt:
#   * Keskitetty SupervisorJob + Dispatchers.IO -scope tausta-ajoille
#   * Korvaa irtonaiset CoroutineScope(Dispatchers.IO).launch -kutsut sekä CalendarChangeTrackerin
#     oman pysyvän SingleThreadExecutorin
# - Luo ShiftDomainUtils.kt:
#   * Keskittää yhtenäisen MOBILE_UA-otsikon (BackgroundAuthHelper, NumeronApiClient, NumeronParser)
#   * Keskittää normalizeRequestFilter, shiftDurationMinutes, normalizeUnitToken, isOtherLocation,
#     resolvePeriodAnchorMonday, getNewRequestBlockReason ja isNewRequestBlockedForPeriod
# - QuickStampTileService.kt:
#   * Siirtää onStartListening()-tilanluvun taustasäikeeseen (ei kylmäkäynnistyksen I/O:ta pääsäikeessä)
# - CalendarSyncHelper.kt + DemoModeHelper.kt + CalendarChangeTracker.kt + SettingsSystemHelper.kt:
#   * Siirtää cached_work_shifts_json:n NumeronPrefs.xml:stä omaan filesDir/vv_cached_work_shifts.json
#     -tiedostoon (automaattinen migraatio vanhasta pref-avaimesta + atomiset kirjoitukset + clearCachedShifts)
# - Huom: app/build.gradle.kts-versiota ei koroteta, koska .github/workflows/build.yml hoitaa sen.

import re
import sys
from pathlib import Path


APP_COROUTINES_KT = """package fi.numeron.vuorovahti

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * Sovelluksen yhteinen taustasäikeiden korutiiniscope.
 * Korvaa irtonaiset taustascopet ja erilliset Executor-poolit.
 */
internal object AppCoroutines {
    val ioScope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    fun launchIo(block: suspend CoroutineScope.() -> Unit): Job = ioScope.launch(block = block)
}
"""


SHIFT_DOMAIN_UTILS_KT = """package fi.numeron.vuorovahti

import android.content.Context
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.temporal.ChronoUnit

/**
 * Keskitetty domain-logiikka vuorojen kestoille, kotiosastotarkistukselle,
 * 3 viikon toiverajoille, suodattimille ja yhtenäiselle HTTP User-Agentille.
 */
internal object ShiftDomainUtils {

    const val PREFS_NAME = "NumeronPrefs"
    const val PERIOD_DAYS = 21L
    const val MOBILE_UA =
        "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Mobile Safari/537.36"

    private val LEADING_NUMS_REGEX = Regex("^\\\\d+\\\\s*")
    private val NON_ALNUM_REGEX = Regex("[^a-zåäö0-9]+")
    private val MULTI_SPACE_REGEX = Regex("\\\\s+")

    fun normalizeRequestFilter(filter: String): String = when (filter) {
        "old", "removed" -> filter
        else -> "active"
    }

    fun shiftDurationMinutes(startMinutes: Int, endMinutes: Int): Int =
        if (endMinutes >= startMinutes) {
            endMinutes - startMinutes
        } else {
            (24 * 60 - startMinutes) + endMinutes
        }

    fun shiftDurationMinutes(shift: CalendarDisplayShift): Int =
        shiftDurationMinutes(shift.startMinutes, shift.endMinutes)

    fun normalizeUnitToken(raw: String): String {
        val noLeadingNums = raw.replace(LEADING_NUMS_REGEX, " ")
        return noLeadingNums.lowercase()
            .replace(NON_ALNUM_REGEX, " ")
            .trim()
            .replace(MULTI_SPACE_REGEX, " ")
    }

    fun isOtherLocation(homeUnitRaw: String, vararg candidatesRaw: String): Boolean {
        val homeTokens = homeUnitRaw
            .split(",", ";", "|")
            .map { normalizeUnitToken(it) }
            .filter { it.length >= 2 }
        if (homeTokens.isEmpty()) return false

        val candidates = candidatesRaw
            .map { normalizeUnitToken(it) }
            .filter { it.isNotEmpty() }
        if (candidates.isEmpty()) return false

        val matchesHome = candidates.any { cand ->
            homeTokens.any { h ->
                cand.contains(h) || (cand.length >= 3 && h.contains(cand))
            }
        }
        return !matchesHome
    }

    fun isOtherLocation(context: Context, vararg candidatesRaw: String): Boolean {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        if (!prefs.getBoolean("highlight_other_location_shifts", true)) return false
        val homeUnitRaw = prefs.getString("home_unit_name", "").orEmpty()
        return isOtherLocation(homeUnitRaw, *candidatesRaw)
    }

    fun resolvePeriodAnchorMonday(context: Context): LocalDate {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val rawAnchor = prefs.getString("shift_period_anchor_iso", "2026-12-28").orEmpty().trim()
        val parsedAnchor = try {
            LocalDate.parse(rawAnchor)
        } catch (_: Exception) {
            LocalDate.of(2026, 12, 28)
        }
        return parsedAnchor.with(DayOfWeek.MONDAY)
    }

    fun getNewRequestBlockReason(context: Context, targetDate: LocalDate, en: Boolean): String? {
        val anchorMonday = resolvePeriodAnchorMonday(context)
        val targetMonday = targetDate.with(DayOfWeek.MONDAY)
        val todayMonday = LocalDate.now().with(DayOfWeek.MONDAY)
        val targetIdx = Math.floorDiv(ChronoUnit.DAYS.between(anchorMonday, targetMonday), PERIOD_DAYS)
        val currentIdx = Math.floorDiv(ChronoUnit.DAYS.between(anchorMonday, todayMonday), PERIOD_DAYS)
        return when {
            targetIdx < currentIdx -> if (en) {
                "You cannot submit requests for a past list"
            } else {
                "Et voi esittää toiveita menneelle listalle"
            }
            targetIdx == currentIdx -> if (en) {
                "You cannot submit requests for the current list"
            } else {
                "Et voi esittää toiveita meneillään olevalle listalle"
            }
            targetIdx == currentIdx + 1L -> if (en) {
                "You cannot submit requests for the next list"
            } else {
                "Et voi esittää toiveita seuraavalle listalle"
            }
            else -> null
        }
    }

    fun isNewRequestBlockedForPeriod(context: Context, targetDate: LocalDate): Boolean {
        val anchorMonday = resolvePeriodAnchorMonday(context)
        val targetMonday = targetDate.with(DayOfWeek.MONDAY)
        val todayMonday = LocalDate.now().with(DayOfWeek.MONDAY)
        val targetIdx = Math.floorDiv(ChronoUnit.DAYS.between(anchorMonday, targetMonday), PERIOD_DAYS)
        val currentIdx = Math.floorDiv(ChronoUnit.DAYS.between(anchorMonday, todayMonday), PERIOD_DAYS)
        return targetIdx < currentIdx + 2L
    }
}
"""


QUICK_STAMP_TILE_SERVICE_KT = """package fi.numeron.vuorovahti

import android.app.PendingIntent
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.withContext

class QuickStampTileService : TileService() {

    private var listenJob: Job? = null
    @Volatile
    private var lastKnownDirection: String? = null

    override fun onStartListening() {
        super.onStartListening()
        listenJob?.cancel()
        val appCtx = applicationContext
        listenJob = AppCoroutines.launchIo {
            val en = DemoModeHelper.isEnglish(appCtx)
            val direction = resolveStampDirection(appCtx)
            lastKnownDirection = direction
            withContext(Dispatchers.Main) {
                applyTileAppearance(direction, en)
            }
        }
    }

    override fun onStopListening() {
        listenJob?.cancel()
        listenJob = null
        super.onStopListening()
    }

    override fun onClick() {
        super.onClick()
        val knownDir = lastKnownDirection
        val isEnding = if (knownDir != null) {
            knownDir == "OUT"
        } else {
            qsTile?.state == Tile.STATE_ACTIVE
        }
        val intent = Intent(this, QuickStampActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra("AUTO_STAMP", true)
            putExtra("IS_ENDING", isEnding)
            putExtra("IS_TEST", false)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            val pi = PendingIntent.getActivity(
                this,
                7701,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            startActivityAndCollapse(pi)
        } else {
            @Suppress("DEPRECATION")
            startActivityAndCollapse(intent)
        }
    }

    private fun applyTileAppearance(direction: String?, en: Boolean) {
        val tile = qsTile ?: return
        val hasKnownState = direction != null
        val isOutNext = direction == "OUT"

        tile.label = when {
            !hasKnownState -> if (en) "Quick stamp" else "Pikaleimaus"
            isOutNext -> if (en) "Clock out" else "Leimaa ulos"
            else -> if (en) "Clock in" else "Leimaa sisään"
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            tile.subtitle = when {
                !hasKnownState -> "Vuorovahti"
                isOutNext -> if (en) "Clocked in" else "Töissä"
                else -> if (en) "Clocked out" else "Ulkona"
            }
        }
        tile.state = if (hasKnownState && isOutNext) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        tile.updateTile()
    }

    companion object {
        private const val PREFS_NAME = "NumeronPrefs"

        private fun resolveStampDirection(context: Context): String? {
            if (DemoModeHelper.isDemoEnabled(context)) {
                val isIn = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                    .getBoolean("demo_stamped_in", false)
                return if (isIn) "OUT" else "IN"
            }
            val dir = NumeronApiClient.loadCachedStampingState(context)?.nextDirection
            return when {
                dir.equals("OUT", ignoreCase = true) -> "OUT"
                dir.equals("IN", ignoreCase = true) -> "IN"
                else -> null
            }
        }

        fun requestTileUpdate(context: Context) {
            try {
                requestListeningState(
                    context.applicationContext,
                    ComponentName(context.applicationContext, QuickStampTileService::class.java)
                )
            } catch (_: Exception) {
            }
        }
    }
}
"""


def find_pkg_dir() -> Path | None:
    for c in [
        Path("app/src/main/java/fi/numeron/vuorovahti"),
        Path("src/main/java/fi/numeron/vuorovahti"),
    ]:
        if c.exists() and c.is_dir():
            return c
    for p in Path(".").rglob("MainActivity.kt"):
        if ".git" not in p.parts and "build" not in p.parts:
            return p.parent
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


def write_if_changed(path: Path, content: str, nl: str = "\n") -> bool:
    if path.exists():
        cur, _ = read_text_keep_nl(path)
        if cur == content.replace("\r\n", "\n"):
            return False
    write_text_keep_nl(path, content, nl)
    return True


def ensure_import_exact(text: str, import_line: str) -> str:
    if re.search(r"^" + re.escape(import_line) + r"\s*$", text, flags=re.MULTILINE):
        return text
    matches = list(re.finditer(r"^import [^\n]+$", text, flags=re.MULTILINE))
    if matches:
        last = matches[-1]
        return text[: last.end()] + "\n" + import_line + text[last.end() :]
    return import_line + "\n" + text


def prune_unused_imports(text: str) -> str:
    lines = text.splitlines()
    body = "\n".join(
        l for l in lines if not l.strip().startswith("import ") and not l.strip().startswith("package ")
    )
    kept = []
    for line in lines:
        m = re.match(r"^import\s+([A-Za-z0-9_.]+)(?:\s+as\s+([A-Za-z0-9_]+))?\s*$", line.strip())
        if m and not m.group(1).endswith(".*"):
            sym = m.group(2) or m.group(1).split(".")[-1]
            if not re.search(r"\b" + re.escape(sym) + r"\b", body):
                continue
        kept.append(line)
    res = "\n".join(kept)
    if text.endswith("\n") and not res.endswith("\n"):
        res += "\n"
    return res


def patch_calendar_sync_helper(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    text = ensure_import_exact(text, "import java.io.File")

    old_prefs_consts = """    const val EVENT_DESCRIPTION_TAG = "Synkronoitu Numeron Vuorovahti -sovelluksesta"
    private const val PREFS_NAME = "NumeronPrefs" """.rstrip()
    new_prefs_consts = """    const val EVENT_DESCRIPTION_TAG = "Synkronoitu Numeron Vuorovahti -sovelluksesta"
    private const val PREFS_NAME = "NumeronPrefs"
    private const val SHIFTS_CACHE_FILE = "vv_cached_work_shifts.json" """.rstrip()
    if "SHIFTS_CACHE_FILE" not in text and old_prefs_consts in text:
        text = text.replace(old_prefs_consts, new_prefs_consts, 1)

    text = text.replace('    private val LEADING_NUMS_REGEX = Regex("^\\\\d+\\\\s*")\n', "")
    text = text.replace('    private val NON_ALNUM_REGEX = Regex("[^a-zåäö0-9]+")\n', "")
    text = text.replace('    private val MULTI_SPACE_REGEX = Regex("\\\\s+")\n', "")

    old_cache_io_re = re.compile(
        r"    fun saveCachedShifts\(context: Context, shifts: List<WorkShift>, updateWidgets: Boolean = true\) \{[\s\S]*?"
        r"        return parsed\n    \}"
    )

    new_cache_io = """    private fun shiftsCacheFile(context: Context): File =
        File(context.applicationContext.filesDir, SHIFTS_CACHE_FILE)

    private fun writeShiftsFileAtomicallyLocked(file: File, content: String) {
        val tmp = File(file.parentFile, "${file.name}.tmp")
        try {
            tmp.writeText(content, Charsets.UTF_8)
            if (!tmp.renameTo(file)) {
                file.writeText(content, Charsets.UTF_8)
                tmp.delete()
            }
        } catch (_: Exception) {
            tmp.delete()
            try {
                file.writeText(content, Charsets.UTF_8)
            } catch (_: Exception) {
            }
        }
    }

    fun clearCachedShifts(context: Context) {
        val appCtx = context.applicationContext
        synchronized(cacheLock) {
            cachedShiftsRawJson = null
            cachedShiftsList = null
            try {
                shiftsCacheFile(appCtx).delete()
            } catch (_: Exception) {
            }
        }
        try {
            appCtx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .remove("cached_work_shifts_json")
                .apply()
        } catch (_: Exception) {
        }
    }

    fun saveCachedShifts(context: Context, shifts: List<WorkShift>, updateWidgets: Boolean = true) {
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
                    put("startMs", shift.start.atZone(zone).toInstant().toEpochMilli())
                    put("endMs", shift.end.atZone(zone).toInstant().toEpochMilli())
                }
                put("isAllDayLeave", shift.isAllDayLeave)
                put("location", shift.location)
                put("description", shift.description)
            }
            arr.put(obj)
        }
        val raw = arr.toString()
        val snapshot = shifts.toList()
        synchronized(cacheLock) {
            cachedShiftsRawJson = raw
            cachedShiftsList = snapshot
            writeShiftsFileAtomicallyLocked(shiftsCacheFile(appCtx), raw)
        }
        val prefs = appCtx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        if (prefs.contains("cached_work_shifts_json")) {
            prefs.edit().remove("cached_work_shifts_json").apply()
        }
        if (updateWidgets) {
            ShiftWidgetProvider.updateAllWidgets(appCtx)
        }
    }

    fun hasCachedShifts(context: Context): Boolean {
        val appCtx = context.applicationContext
        synchronized(cacheLock) {
            if (!cachedShiftsRawJson.isNullOrBlank()) return true
        }
        val file = shiftsCacheFile(appCtx)
        if (file.exists() && file.length() > 2L) return true
        val legacyRaw = appCtx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString("cached_work_shifts_json", null)
        return !legacyRaw.isNullOrBlank()
    }

    fun loadCachedShifts(context: Context): List<WorkShift>? {
        val appCtx = context.applicationContext
        val raw: String? = synchronized(cacheLock) {
            val file = shiftsCacheFile(appCtx)
            if (file.exists()) {
                val diskRaw = try {
                    file.readText(Charsets.UTF_8)
                } catch (_: Exception) {
                    null
                }
                if (diskRaw != null) {
                    if (diskRaw == cachedShiftsRawJson && cachedShiftsList != null) {
                        return cachedShiftsList
                    }
                    diskRaw
                } else {
                    null
                }
            } else {
                // Kertaluontoinen migraatio vanhasta NumeronPrefs-avaimesta omaan JSON-tiedostoon
                val prefs = appCtx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                val legacyRaw = prefs.getString("cached_work_shifts_json", null)
                if (legacyRaw != null) {
                    writeShiftsFileAtomicallyLocked(file, legacyRaw)
                    prefs.edit().remove("cached_work_shifts_json").apply()
                    if (legacyRaw == cachedShiftsRawJson && cachedShiftsList != null) {
                        return cachedShiftsList
                    }
                    legacyRaw
                } else {
                    cachedShiftsRawJson = null
                    cachedShiftsList = null
                    null
                }
            }
        }
        if (raw == null) return null

        val parsed = try {
            val zone = ZoneId.systemDefault()
            val arr = JSONArray(raw)
            val list = ArrayList<WorkShift>(arr.length())
            for (i in 0 until arr.length()) {
                val obj = arr.getJSONObject(i)
                val isAllDay = obj.optBoolean("isAllDayLeave", false)
                val startDateStr = obj.optString("startDate", "")
                val endDateStr = obj.optString("endDate", "")
                val startDt = if (isAllDay && startDateStr.isNotEmpty()) {
                    LocalDate.parse(startDateStr).atStartOfDay()
                } else {
                    Instant.ofEpochMilli(obj.getLong("startMs")).atZone(zone).toLocalDateTime()
                }
                val endDt = if (isAllDay && endDateStr.isNotEmpty()) {
                    LocalDate.parse(endDateStr).atStartOfDay()
                } else {
                    Instant.ofEpochMilli(obj.getLong("endMs")).atZone(zone).toLocalDateTime()
                }
                list.add(
                    WorkShift(
                        title = obj.optString("title", "Työvuoro"),
                        start = startDt,
                        end = endDt,
                        isAllDayLeave = isAllDay,
                        location = obj.optString("location", ""),
                        description = obj.optString("description", "")
                    )
                )
            }
            list
        } catch (_: Exception) {
            null
        }
        if (parsed != null) {
            synchronized(cacheLock) {
                cachedShiftsRawJson = raw
                cachedShiftsList = parsed
            }
        }
        return parsed
    }"""

    if "fun clearCachedShifts(" not in text and old_cache_io_re.search(text):
        text = old_cache_io_re.sub(new_cache_io, text, count=1)

    old_other_loc_re = re.compile(
        r"    private fun normalizeCalendarUnitToken\(raw: String\): String \{[\s\S]*?\n    \}\n\}"
    )
    new_other_loc = """    private fun isOtherLocationWorkShift(
        context: Context,
        title: String,
        location: String
    ): Boolean = ShiftDomainUtils.isOtherLocation(context, title, location)
}"""
    if "ShiftDomainUtils.isOtherLocation(context, title, location)" not in text and old_other_loc_re.search(text):
        text = old_other_loc_re.sub(new_other_loc, text, count=1)

    text = prune_unused_imports(text)
    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] CalendarSyncHelper.kt: tiedostopohjainen vuorovälimuisti + ShiftDomainUtils")
        return True
    print("  [OK - jo sovellettu] CalendarSyncHelper.kt")
    return False


def patch_calendar_change_tracker(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    text = ensure_import_exact(text, "import kotlinx.coroutines.Dispatchers")
    text = ensure_import_exact(text, "import kotlinx.coroutines.withContext")

    old_exec = """    private val trackerLock = Any()
    private val ioExecutor = Executors.newSingleThreadExecutor()
    private val mainHandler = Handler(Looper.getMainLooper())

    private fun <T> runAsyncThenUi(
        context: Context,
        work: (Context) -> T,
        onResult: (T) -> Unit
    ) {
        val appCtx = context.applicationContext
        ioExecutor.execute {
            val result = work(appCtx)
            mainHandler.post {
                val act = context as? Activity
                if (act != null && (act.isFinishing || act.isDestroyed)) return@post
                onResult(result)
            }
        }
    }"""

    new_exec = """    private val trackerLock = Any()

    private fun <T> runAsyncThenUi(
        context: Context,
        work: (Context) -> T,
        onResult: (T) -> Unit
    ) {
        val appCtx = context.applicationContext
        AppCoroutines.launchIo {
            val result = work(appCtx)
            withContext(Dispatchers.Main) {
                val act = context as? Activity
                if (act != null && (act.isFinishing || act.isDestroyed)) return@withContext
                onResult(result)
            }
        }
    }"""

    if "AppCoroutines.launchIo {" not in text and old_exec in text:
        text = text.replace(old_exec, new_exec, 1)

    old_inv = """    private fun invalidateShiftCacheAndReschedule(context: Context) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .remove("cached_work_shifts_json")
            .apply()"""
    new_inv = """    private fun invalidateShiftCacheAndReschedule(context: Context) {
        CalendarSyncHelper.clearCachedShifts(context)"""
    if old_inv in text:
        text = text.replace(old_inv, new_inv, 1)

    text = prune_unused_imports(text)
    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] CalendarChangeTracker.kt: AppCoroutines.launchIo ja CalendarSyncHelper.clearCachedShifts")
        return True
    print("  [OK - jo sovellettu] CalendarChangeTracker.kt")
    return False


def patch_demo_mode_helper(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    old_clear_head = """        val prefs = appCtx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit()
            .remove("cached_work_shifts_json")"""
    new_clear_head = """        CalendarSyncHelper.clearCachedShifts(appCtx)
        val prefs = appCtx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit()"""
    if "CalendarSyncHelper.clearCachedShifts(appCtx)" not in text and old_clear_head in text:
        text = text.replace(old_clear_head, new_clear_head, 1)

    text = text.replace("CoroutineScope(Dispatchers.IO).launch {", "AppCoroutines.launchIo {")
    text = prune_unused_imports(text)
    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] DemoModeHelper.kt: AppCoroutines.launchIo ja clearCachedShifts")
        return True
    print("  [OK - jo sovellettu] DemoModeHelper.kt")
    return False


def patch_settings_system_helper(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    old_wipe = "        CalendarChangeTracker.clearChanges(appCtx)"
    new_wipe = "        CalendarSyncHelper.clearCachedShifts(appCtx)\n        CalendarChangeTracker.clearChanges(appCtx)"
    if "CalendarSyncHelper.clearCachedShifts(appCtx)" not in text and old_wipe in text:
        text = text.replace(old_wipe, new_wipe, 1)

    text = text.replace("return CoroutineScope(Dispatchers.IO).launch {", "return AppCoroutines.launchIo {")
    text = prune_unused_imports(text)
    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] SettingsSystemHelper.kt: AppCoroutines.launchIo ja clearCachedShifts")
        return True
    print("  [OK - jo sovellettu] SettingsSystemHelper.kt")
    return False


def patch_settings_dialog_helper(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text
    text = text.replace("CoroutineScope(Dispatchers.IO).launch {", "AppCoroutines.launchIo {")
    text = prune_unused_imports(text)
    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] SettingsDialogHelper.kt: irtonaiset IO-scopet -> AppCoroutines.launchIo")
        return True
    print("  [OK - jo sovellettu] SettingsDialogHelper.kt")
    return False


def patch_shift_reminder_receiver(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text
    text = text.replace("CoroutineScope(Dispatchers.IO).launch {", "AppCoroutines.launchIo {")
    text = prune_unused_imports(text)
    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] ShiftReminderReceiver.kt: irtonaiset IO-scopet -> AppCoroutines.launchIo")
        return True
    print("  [OK - jo sovellettu] ShiftReminderReceiver.kt")
    return False


def patch_shift_widget_provider(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    text = text.replace("CoroutineScope(Dispatchers.IO).launch {", "AppCoroutines.launchIo {")
    text = text.replace('        private val LEADING_NUMS_REGEX = Regex("^\\\\d+\\\\s*")\n', "")
    text = text.replace('        private val NON_ALNUM_REGEX = Regex("[^a-zåäö0-9]+")\n', "")
    text = text.replace('        private val MULTI_SPACE_REGEX = Regex("\\\\s+")\n', "")

    old_widget_loc_re = re.compile(
        r"        private fun normalizeWidgetUnitToken\(raw: String\): String \{[\s\S]*?        private fun formatDurationShort\("
    )
    new_widget_loc = """        private fun isOtherLocationWidgetShift(context: Context, shift: WorkShift): Boolean {
            if (shift.isAllDayLeave || shift.location.isBlank()) return false
            return ShiftDomainUtils.isOtherLocation(context, shift.location, shift.title)
        }

        private fun formatDurationShort("""
    if "ShiftDomainUtils.isOtherLocation(context, shift.location, shift.title)" not in text and old_widget_loc_re.search(text):
        text = old_widget_loc_re.sub(new_widget_loc, text, count=1)

    text = prune_unused_imports(text)
    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] ShiftWidgetProvider.kt: AppCoroutines.launchIo ja ShiftDomainUtils.isOtherLocation")
        return True
    print("  [OK - jo sovellettu] ShiftWidgetProvider.kt")
    return False


def patch_native_shifts_view(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    text = text.replace('        private val NON_ALNUM_REGEX = Regex("[^a-zåäö0-9]+")\n', "")

    old_dur = """    private fun shiftDurationMinutes(shift: CalendarDisplayShift): Int =
        if (shift.endMinutes >= shift.startMinutes) {
            shift.endMinutes - shift.startMinutes
        } else {
            (24 * 60 - shift.startMinutes) + shift.endMinutes
        }"""
    new_dur = "    private fun shiftDurationMinutes(shift: CalendarDisplayShift): Int = ShiftDomainUtils.shiftDurationMinutes(shift)"
    if old_dur in text:
        text = text.replace(old_dur, new_dur, 1)

    old_other_re = re.compile(
        r"    private fun normalizeLocationToken\(raw: String\): String \{[\s\S]*?    internal fun wrapOtherLocationDrawable\("
    )
    new_other = """    internal fun isOtherLocationShift(shift: CalendarDisplayShift, homeUnitRaw: String): Boolean {
        if (shift.location.isBlank()) return false
        return ShiftDomainUtils.isOtherLocation(homeUnitRaw, shift.location, shift.rawTitle)
    }

    internal fun wrapOtherLocationDrawable("""
    if "ShiftDomainUtils.isOtherLocation(homeUnitRaw" not in text and old_other_re.search(text):
        text = old_other_re.sub(new_other, text, count=1)

    text = prune_unused_imports(text)
    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] NativeShiftsView.kt: käyttää ShiftDomainUtils-apumetodeja")
        return True
    print("  [OK - jo sovellettu] NativeShiftsView.kt")
    return False


def patch_native_shifts_dialogs(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    old_blk_re = re.compile(
        r"internal fun NativeShiftsView\.getNewRequestBlockReason\(targetDate: LocalDate, en: Boolean\): String\? \{[\s\S]*?\n\}"
    )
    new_blk = (
        "internal fun NativeShiftsView.getNewRequestBlockReason(targetDate: LocalDate, en: Boolean): String? =\n"
        "    ShiftDomainUtils.getNewRequestBlockReason(context, targetDate, en)"
    )
    if "ShiftDomainUtils.getNewRequestBlockReason(" not in text and old_blk_re.search(text):
        text = old_blk_re.sub(new_blk, text, count=1)

    text = prune_unused_imports(text)
    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] NativeShiftsDialogs.kt: delegoi getNewRequestBlockReason -> ShiftDomainUtils")
        return True
    print("  [OK - jo sovellettu] NativeShiftsDialogs.kt")
    return False


def patch_native_shifts_week_list(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    old_blk_re = re.compile(
        r"internal fun NativeShiftsView\.isNewRequestBlockedForPeriod\(targetDate: LocalDate\): Boolean \{[\s\S]*?\n\}"
    )
    new_blk = (
        "internal fun NativeShiftsView.isNewRequestBlockedForPeriod(targetDate: LocalDate): Boolean =\n"
        "    ShiftDomainUtils.isNewRequestBlockedForPeriod(context, targetDate)"
    )
    if "ShiftDomainUtils.isNewRequestBlockedForPeriod(" not in text and old_blk_re.search(text):
        text = old_blk_re.sub(new_blk, text, count=1)

    text = prune_unused_imports(text)
    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] NativeShiftsWeekListSheet.kt: delegoi isNewRequestBlockedForPeriod -> ShiftDomainUtils")
        return True
    print("  [OK - jo sovellettu] NativeShiftsWeekListSheet.kt")
    return False


def patch_native_requests_view(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    old_blk_re = re.compile(
        r"    private fun getNewRequestBlockReason\(targetDate: LocalDate, en: Boolean\): String\? \{[\s\S]*?\n    \}"
    )
    new_blk = (
        "    private fun getNewRequestBlockReason(targetDate: LocalDate, en: Boolean): String? =\n"
        "        ShiftDomainUtils.getNewRequestBlockReason(context, targetDate, en)"
    )
    if "ShiftDomainUtils.getNewRequestBlockReason(" not in text and old_blk_re.search(text):
        text = old_blk_re.sub(new_blk, text, count=1)

    text = prune_unused_imports(text)
    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] NativeRequestsView.kt: delegoi getNewRequestBlockReason -> ShiftDomainUtils")
        return True
    print("  [OK - jo sovellettu] NativeRequestsView.kt")
    return False


def patch_period_balance_manager(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    old_dur = """    private fun shiftDurationMinutes(shift: CalendarDisplayShift): Int {
        return if (shift.endMinutes >= shift.startMinutes) {
            shift.endMinutes - shift.startMinutes
        } else {
            (24 * 60 - shift.startMinutes) + shift.endMinutes
        }
    }"""
    new_dur = "    private fun shiftDurationMinutes(shift: CalendarDisplayShift): Int = ShiftDomainUtils.shiftDurationMinutes(shift)"
    if old_dur in text:
        text = text.replace(old_dur, new_dur, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] PeriodBalanceManager.kt: delegoi shiftDurationMinutes -> ShiftDomainUtils")
        return True
    print("  [OK - jo sovellettu] PeriodBalanceManager.kt")
    return False


def patch_schedule_share_helper(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    old_dur = """    private fun shiftDurationMinutes(shift: CalendarDisplayShift): Int =
        if (shift.endMinutes >= shift.startMinutes) {
            shift.endMinutes - shift.startMinutes
        } else {
            (24 * 60 - shift.startMinutes) + shift.endMinutes
        }"""
    new_dur = "    private fun shiftDurationMinutes(shift: CalendarDisplayShift): Int = ShiftDomainUtils.shiftDurationMinutes(shift)"
    if old_dur in text:
        text = text.replace(old_dur, new_dur, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] ScheduleShareHelper.kt: delegoi shiftDurationMinutes -> ShiftDomainUtils")
        return True
    print("  [OK - jo sovellettu] ScheduleShareHelper.kt")
    return False


def patch_background_auth_helper(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    text = text.replace('    private const val USER_AGENT = "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36"\n', "")
    text = text.replace('setRequestProperty("User-Agent", USER_AGENT)', 'setRequestProperty("User-Agent", ShiftDomainUtils.MOBILE_UA)')
    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] BackgroundAuthHelper.kt: yhtenäinen ShiftDomainUtils.MOBILE_UA")
        return True
    print("  [OK - jo sovellettu] BackgroundAuthHelper.kt")
    return False


def patch_numeron_api_client(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    text = text.replace(
        '    private const val MOBILE_UA =\n        "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Mobile Safari/537.36"\n',
        "",
    )
    text = text.replace('setRequestProperty("User-Agent", MOBILE_UA)', 'setRequestProperty("User-Agent", ShiftDomainUtils.MOBILE_UA)')

    old_norm = """    private fun normalizeRequestFilter(filter: String): String = when (filter) {
        "old", "removed" -> filter
        else -> "active"
    }

"""
    if old_norm in text:
        text = text.replace(old_norm, "", 1)
    text = text.replace("val safeFilter = normalizeRequestFilter(filter)", "val safeFilter = ShiftDomainUtils.normalizeRequestFilter(filter)")

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] NumeronApiClient.kt: yhtenäinen MOBILE_UA ja ShiftDomainUtils.normalizeRequestFilter")
        return True
    print("  [OK - jo sovellettu] NumeronApiClient.kt")
    return False


def patch_numeron_cache_store(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    old_norm = """    private fun normalizeRequestFilter(filter: String): String = when (filter) {
        "old", "removed" -> filter
        else -> "active"
    }

"""
    if old_norm in text:
        text = text.replace(old_norm, "", 1)
    text = text.replace("val safe = normalizeRequestFilter(filter)", "val safe = ShiftDomainUtils.normalizeRequestFilter(filter)")

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] NumeronCacheStore.kt: käyttää ShiftDomainUtils.normalizeRequestFilter")
        return True
    print("  [OK - jo sovellettu] NumeronCacheStore.kt")
    return False


def patch_numeron_parser(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    text = text.replace(
        '    private const val MOBILE_UA =\n        "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Mobile Safari/537.36"\n\n',
        "",
    )
    text = text.replace('setRequestProperty("User-Agent", MOBILE_UA)', 'setRequestProperty("User-Agent", ShiftDomainUtils.MOBILE_UA)')

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] NumeronParser.kt: yhtenäinen ShiftDomainUtils.MOBILE_UA")
        return True
    print("  [OK - jo sovellettu] NumeronParser.kt")
    return False


def main() -> int:
    pkg = find_pkg_dir()
    if pkg is None:
        print("[VIRHE] Paketinhakemistoa fi/numeron/vuorovahti ei löytynyt.")
        return 1

    changed = 0
    for name, content in [
        ("AppCoroutines.kt", APP_COROUTINES_KT),
        ("ShiftDomainUtils.kt", SHIFT_DOMAIN_UTILS_KT),
        ("QuickStampTileService.kt", QUICK_STAMP_TILE_SERVICE_KT),
    ]:
        p = pkg / name
        if write_if_changed(p, content):
            print(f"  [PÄIVITETTY/LUOTU] {p}")
            changed += 1
        else:
            print(f"  [OK - jo ajantasalla] {p}")

    tasks = [
        ("CalendarSyncHelper.kt", patch_calendar_sync_helper),
        ("CalendarChangeTracker.kt", patch_calendar_change_tracker),
        ("DemoModeHelper.kt", patch_demo_mode_helper),
        ("SettingsSystemHelper.kt", patch_settings_system_helper),
        ("SettingsDialogHelper.kt", patch_settings_dialog_helper),
        ("ShiftReminderReceiver.kt", patch_shift_reminder_receiver),
        ("ShiftWidgetProvider.kt", patch_shift_widget_provider),
        ("NativeShiftsView.kt", patch_native_shifts_view),
        ("NativeShiftsDialogs.kt", patch_native_shifts_dialogs),
        ("NativeShiftsWeekListSheet.kt", patch_native_shifts_week_list),
        ("NativeRequestsView.kt", patch_native_requests_view),
        ("PeriodBalanceManager.kt", patch_period_balance_manager),
        ("ScheduleShareHelper.kt", patch_schedule_share_helper),
        ("BackgroundAuthHelper.kt", patch_background_auth_helper),
        ("NumeronApiClient.kt", patch_numeron_api_client),
        ("NumeronCacheStore.kt", patch_numeron_cache_store),
        ("NumeronParser.kt", patch_numeron_parser),
    ]

    for fname, fn in tasks:
        p = pkg / fname
        if p.exists():
            print(f"Käsitellään: {p}")
            if fn(p):
                changed += 1
        else:
            print(f"  [VIRHE] Tiedostoa ei löytynyt: {fname}")
            return 1

    print(f"\nValmis! Muokattuja tai luotuja tiedostoja: {changed}.")
    print("Huom: app/build.gradle.kts-versiota ei korotettu, koska build.yml hoitaa versionkorotuksen.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
