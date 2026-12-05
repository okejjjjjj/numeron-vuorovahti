#!/usr/bin/env python3
# Numeron Vuorovahti - Korjaus toistuvaan ulosleimausmuistutukseen etuajassa ulosleimatessa (patch.py)
# - ShiftReminderReceiver.kt:
#   * Lisää recordLocalStampCompleted(context, stampedIn): tallentaa leimausajan (last_clock_in_ms / last_clock_out_ms),
#     sulkee aktiiviset leimausilmoitukset ja päivittää AlarmManager-hälytykset taustalla
#   * Lisää isShiftAlreadyClockedOut() & isShiftAlreadyClockedIn() sekä vakaamman markShiftReminderNotified() /
#     isShiftReminderAlreadyNotified() -tarkistuksen (tunnistaa saman vuoron myös jos Numeron päivittää toteutuneen loppuajan)
#   * InternalReceiver (ACTION_SHIFT_REMINDER): ohittaa ilmoituksen heti jos leimaus on jo tehty paikallisesti,
#     ja varmistaa tilan palvelimelta (5 s timeout) jotta myös päätteellä/selaimella etuajassa tehty ulosleimaus ei hälytä
#   * ACTION_DISMISS_STAMP_NOTIF ("Ohita"): merkitsee kyseisen vuoron muistutuksen kuitatuksi
# - ShiftReminderScheduler.kt (tai CalendarSyncHelper.kt, jos eriyttämistä ei ole ajettu):
#   * Ei ajasta eikä lähetä ulosleimausmuistutusta tai vahtihälytystä vuorolle, josta käyttäjä on jo leimannut ulos
#   * Välittää sekä shiftStartMs että shiftEndMs hälytys-Intentiin
#   * Vertaa "jo ilmoitettu" -tarkistuksessa myös vuoron alkuaikaan (toteutunut loppuaika ei enää laukaise uutta ilmoitusta)
# - NativeStampView.kt & QuickStampActivity.kt:
#   * Kutsuu recordLocalStampCompleted() onnistuneen sisään- tai ulosleimauksen jälkeen (myös demo- ja WebView-poluissa)
# - Huom: app/build.gradle.kts-versiota ei koroteta, koska .github/workflows/build.yml hoitaa versionkorotuksen.

import re
import sys
from pathlib import Path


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


def ensure_import_exact(text: str, import_line: str) -> str:
    if re.search(r"^" + re.escape(import_line) + r"\s*$", text, flags=re.MULTILINE):
        return text
    matches = list(re.finditer(r"^import [^\n]+$", text, flags=re.MULTILINE))
    if matches:
        last = matches[-1]
        return text[: last.end()] + "\n" + import_line + text[last.end() :]
    return import_line + "\n" + text


# 1. ShiftReminderReceiver.kt
def patch_shift_reminder_receiver(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    text = ensure_import_exact(text, "import kotlin.math.abs")

    # 1a. ACTION_DISMISS_STAMP_NOTIF: merkitse muistutus myös kuitatuksi
    old_dismiss = """            if (action == ACTION_DISMISS_STAMP_NOTIF) {
                val nid = intent.getIntExtra("NOTIF_ID", -1)
                if (nid > 0) {
                    val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
                    nm.cancel(nid)
                }
                return
            }"""

    new_dismiss = """            if (action == ACTION_DISMISS_STAMP_NOTIF) {
                val nid = intent.getIntExtra("NOTIF_ID", -1)
                if (nid > 0) {
                    val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
                    nm.cancel(nid)
                }
                val dismissEnding = intent.getBooleanExtra("IS_ENDING", nid == NOTIF_ID_REMINDER_OUT)
                val dismissStartMs = intent.getLongExtra("SHIFT_START_MS", 0L)
                val dismissEndMs = intent.getLongExtra("SHIFT_END_MS", 0L)
                if (dismissStartMs > 0L || dismissEndMs > 0L) {
                    markShiftReminderNotified(context.applicationContext, dismissEnding, dismissStartMs, dismissEndMs)
                }
                return
            }"""

    if "markShiftReminderNotified(context.applicationContext, dismissEnding" not in text and old_dismiss in text:
        text = text.replace(old_dismiss, new_dismiss, 1)

    # 1b. ACTION_SHIFT_REMINDER: tarkista paikallinen & palvelimen leimaustila ennen ilmoitusta
    old_reminder_handler = """            if (action != ACTION_SHIFT_REMINDER) return

            val title = intent.getStringExtra("SHIFT_TITLE") ?: if (DemoModeHelper.isEnglish(context)) "Work Shift" else "Työvuoro"
            val timeStr = intent.getStringExtra("SHIFT_TIME") ?: ""
            val isEnding = intent.getBooleanExtra("IS_ENDING", false)
            val shiftStartMs = intent.getLongExtra("SHIFT_START_MS", 0L)
            val shiftEndMs = intent.getLongExtra("SHIFT_END_MS", 0L)

            if (!isEnding && shiftStartMs > 0L) {
                context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                    .edit()
                    .putLong("notified_ongoing_start_ms", shiftStartMs)
                    .apply()
            } else if (isEnding && shiftEndMs > 0L) {
                context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                    .edit()
                    .putLong("notified_ongoing_end_ms", shiftEndMs)
                    .apply()
            }

            val targetTimeMs = if (isEnding) shiftEndMs else shiftStartMs
            showReminderNotificationInternal(
                context = context,
                shiftTitle = title,
                timeStr = timeStr,
                isEnding = isEnding,
                rescheduleNext = false,
                targetTimeMs = targetTimeMs
            )

            val appCtx = context.applicationContext
            val pendingResult = goAsync()
            AppCoroutines.launchIo {
                try {
                    try {
                        CalendarSyncHelper.scheduleShiftReminders(appCtx)
                    } catch (_: Exception) {
                    }
                    if (!DemoModeHelper.isDemoEnabled(appCtx)) {
                        withTimeoutOrNull(7_000L) {
                            BackgroundAuthHelper.ensureAuthenticatedSession(appCtx)
                        }
                    }
                } finally {
                    pendingResult.finish()
                }
            }"""

    new_reminder_handler = """            if (action != ACTION_SHIFT_REMINDER) return

            val appCtx = context.applicationContext
            val title = intent.getStringExtra("SHIFT_TITLE") ?: if (DemoModeHelper.isEnglish(appCtx)) "Work Shift" else "Työvuoro"
            val timeStr = intent.getStringExtra("SHIFT_TIME") ?: ""
            val isEnding = intent.getBooleanExtra("IS_ENDING", false)
            val shiftStartMs = intent.getLongExtra("SHIFT_START_MS", 0L)
            val shiftEndMs = intent.getLongExtra("SHIFT_END_MS", 0L)

            markShiftReminderNotified(appCtx, isEnding, shiftStartMs, shiftEndMs)

            val alreadyDoneLocally = if (isEnding) {
                isShiftAlreadyClockedOut(appCtx, shiftStartMs, shiftEndMs)
            } else {
                isShiftAlreadyClockedIn(appCtx, shiftStartMs, shiftEndMs)
            }
            if (alreadyDoneLocally) {
                val pendingResult = goAsync()
                AppCoroutines.launchIo {
                    try {
                        try {
                            CalendarSyncHelper.scheduleShiftReminders(appCtx)
                        } catch (_: Exception) {
                        }
                    } finally {
                        pendingResult.finish()
                    }
                }
                return
            }

            val targetTimeMs = if (isEnding) shiftEndMs else shiftStartMs
            val pendingResult = goAsync()
            AppCoroutines.launchIo {
                try {
                    var shouldNotify = true
                    if (!DemoModeHelper.isDemoEnabled(appCtx) && !BackgroundAuthHelper.isCredentialBlocked(appCtx)) {
                        val freshState = withTimeoutOrNull(5_000L) {
                            NumeronApiClient.fetchStampingState(appCtx, forceRefreshSession = false)
                        }
                        if (freshState != null) {
                            ShiftWidgetProvider.updateAllWidgets(appCtx)
                            QuickStampTileService.requestTileUpdate(appCtx)
                            if (isEnding && freshState.nextDirection.equals("IN", ignoreCase = true)) {
                                recordLocalStampCompleted(appCtx, stampedIn = false, reschedule = false)
                                shouldNotify = false
                            } else if (!isEnding && freshState.nextDirection.equals("OUT", ignoreCase = true)) {
                                recordLocalStampCompleted(appCtx, stampedIn = true, reschedule = false)
                                shouldNotify = false
                            }
                        } else {
                            withTimeoutOrNull(5_000L) {
                                BackgroundAuthHelper.ensureAuthenticatedSession(appCtx)
                            }
                        }
                    }
                    if (shouldNotify) {
                        showReminderNotificationInternal(
                            context = appCtx,
                            shiftTitle = title,
                            timeStr = timeStr,
                            isEnding = isEnding,
                            rescheduleNext = false,
                            targetTimeMs = targetTimeMs
                        )
                    }
                    try {
                        CalendarSyncHelper.scheduleShiftReminders(appCtx)
                    } catch (_: Exception) {
                    }
                } finally {
                    pendingResult.finish()
                }
            }"""

    if "val alreadyDoneLocally = if (isEnding)" not in text and old_reminder_handler in text:
        text = text.replace(old_reminder_handler, new_reminder_handler, 1)

    # 1c. Companion-apufunktiot: leimaustilan kirjaus ja tarkistus
    old_cancel_fn = """        fun cancelActiveStampNotifications(context: Context) {
            try {
                val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
                nm.cancel(NOTIF_ID_REMINDER_IN)
                nm.cancel(NOTIF_ID_REMINDER_OUT)
                nm.cancel(NOTIF_ID_FORGOTTEN_GUARD_IN)
                nm.cancel(NOTIF_ID_FORGOTTEN_GUARD_OUT)
            } catch (_: Exception) {
            }
        }"""

    new_cancel_and_helpers = """        private val STAMP_TIME_REGEX = Regex("(\\\\d{1,2}):(\\\\d{2})")
        private val STAMP_DATE_DMY_REGEX = Regex("(\\\\d{1,2})\\\\.(\\\\d{1,2})\\\\.(\\\\d{4})")
        private const val PREF_LAST_CLOCK_IN_MS = "last_clock_in_ms"
        private const val PREF_LAST_CLOCK_OUT_MS = "last_clock_out_ms"
        private const val PREF_NOTIFIED_START_MS = "notified_ongoing_start_ms"
        private const val PREF_NOTIFIED_END_MS = "notified_ongoing_end_ms"
        private const val PREF_NOTIFIED_END_SHIFT_START_MS = "notified_ongoing_end_shift_start_ms"

        fun cancelActiveStampNotifications(context: Context) {
            try {
                val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
                nm.cancel(NOTIF_ID_REMINDER_IN)
                nm.cancel(NOTIF_ID_REMINDER_OUT)
                nm.cancel(NOTIF_ID_FORGOTTEN_GUARD_IN)
                nm.cancel(NOTIF_ID_FORGOTTEN_GUARD_OUT)
            } catch (_: Exception) {
            }
        }

        fun recordLocalStampCompleted(
            context: Context,
            stampedIn: Boolean,
            stampTimeMs: Long = System.currentTimeMillis(),
            reschedule: Boolean = true
        ) {
            val appCtx = context.applicationContext
            cancelActiveStampNotifications(appCtx)
            try {
                val key = if (stampedIn) PREF_LAST_CLOCK_IN_MS else PREF_LAST_CLOCK_OUT_MS
                appCtx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                    .edit()
                    .putLong(key, stampTimeMs)
                    .apply()
            } catch (_: Exception) {
            }
            if (reschedule) {
                rescheduleRemindersAsyncSafe(appCtx)
            }
        }

        fun markShiftReminderNotified(
            context: Context,
            isEnding: Boolean,
            shiftStartMs: Long,
            shiftEndMs: Long
        ) {
            try {
                val editor = context.applicationContext
                    .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                    .edit()
                if (!isEnding) {
                    if (shiftStartMs > 0L) editor.putLong(PREF_NOTIFIED_START_MS, shiftStartMs)
                } else {
                    if (shiftEndMs > 0L) editor.putLong(PREF_NOTIFIED_END_MS, shiftEndMs)
                    if (shiftStartMs > 0L) editor.putLong(PREF_NOTIFIED_END_SHIFT_START_MS, shiftStartMs)
                }
                editor.apply()
            } catch (_: Exception) {
            }
        }

        fun isShiftReminderAlreadyNotified(
            context: Context,
            isEnding: Boolean,
            shiftStartMs: Long,
            shiftEndMs: Long
        ): Boolean {
            val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            return if (!isEnding) {
                val prevStart = prefs.getLong(PREF_NOTIFIED_START_MS, 0L)
                shiftStartMs > 0L && (prevStart == shiftStartMs || (prevStart > 0L && abs(prevStart - shiftStartMs) <= 2L * 60L * 60_000L))
            } else {
                val prevEnd = prefs.getLong(PREF_NOTIFIED_END_MS, 0L)
                val prevEndShiftStart = prefs.getLong(PREF_NOTIFIED_END_SHIFT_START_MS, 0L)
                val sameByShiftStart = shiftStartMs > 0L && prevEndShiftStart > 0L &&
                    abs(prevEndShiftStart - shiftStartMs) <= 2L * 60L * 60_000L
                val sameByEndWindow = shiftEndMs > 0L && prevEnd > 0L &&
                    (prevEnd == shiftEndMs || abs(prevEnd - shiftEndMs) <= 6L * 60L * 60_000L)
                sameByShiftStart || sameByEndWindow
            }
        }

        private fun parseStampRowEpochMs(row: StampHistoryRow): Long? {
            val timeMatch = STAMP_TIME_REGEX.find(row.timeText.trim()) ?: return null
            val hh = timeMatch.groupValues[1].toIntOrNull() ?: return null
            val mm = timeMatch.groupValues[2].toIntOrNull() ?: return null
            val time = try { LocalTime.of(hh, mm) } catch (_: Exception) { return null }
            val dayClean = row.dayText.trim().lowercase()
            val today = LocalDate.now()
            val date = when {
                dayClean == "tänään" || dayClean == "today" || dayClean == "idag" -> today
                dayClean == "eilen" || dayClean == "yesterday" || dayClean == "igår" -> today.minusDays(1)
                else -> {
                    val m = STAMP_DATE_DMY_REGEX.find(dayClean)
                    if (m != null) {
                        try {
                            LocalDate.of(m.groupValues[3].toInt(), m.groupValues[2].toInt(), m.groupValues[1].toInt())
                        } catch (_: Exception) {
                            null
                        }
                    } else {
                        null
                    }
                }
            } ?: return null
            return LocalDateTime.of(date, time).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
        }

        fun isShiftAlreadyClockedOut(context: Context, shiftStartMs: Long, shiftEndMs: Long): Boolean {
            val appCtx = context.applicationContext
            val prefs = appCtx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            val windowStart = when {
                shiftStartMs > 0L -> shiftStartMs - 2L * 60L * 60_000L
                shiftEndMs > 0L -> shiftEndMs - 16L * 60L * 60_000L
                else -> return false
            }
            val windowEnd = if (shiftEndMs > 0L) shiftEndMs + 2L * 60L * 60_000L else System.currentTimeMillis() + 2L * 60L * 60_000L

            val lastInMs = prefs.getLong(PREF_LAST_CLOCK_IN_MS, 0L)
            val lastOutMs = prefs.getLong(PREF_LAST_CLOCK_OUT_MS, 0L)
            if (lastOutMs in windowStart..windowEnd && lastOutMs >= lastInMs) {
                return true
            }

            if (DemoModeHelper.isDemoEnabled(appCtx)) {
                return false
            }

            val cached = NumeronApiClient.loadCachedStampingState(appCtx) ?: return false
            if (!cached.nextDirection.equals("IN", ignoreCase = true)) {
                return false
            }
            val latestRow = cached.latestStamps.firstOrNull() ?: return false
            if (latestRow.isIn) return false
            val rowMs = parseStampRowEpochMs(latestRow) ?: return false
            return rowMs in windowStart..windowEnd && rowMs >= lastInMs - 60_000L
        }

        fun isShiftAlreadyClockedIn(context: Context, shiftStartMs: Long, shiftEndMs: Long): Boolean {
            val appCtx = context.applicationContext
            val prefs = appCtx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            val windowStart = if (shiftStartMs > 0L) shiftStartMs - 3L * 60L * 60_000L else return false
            val windowEnd = if (shiftEndMs > 0L) shiftEndMs else shiftStartMs + 16L * 60L * 60_000L

            val lastInMs = prefs.getLong(PREF_LAST_CLOCK_IN_MS, 0L)
            val lastOutMs = prefs.getLong(PREF_LAST_CLOCK_OUT_MS, 0L)
            if (lastInMs in windowStart..windowEnd && lastInMs >= lastOutMs) {
                return true
            }

            if (DemoModeHelper.isDemoEnabled(appCtx)) {
                return prefs.getBoolean("demo_stamped_in", false)
            }

            val cached = NumeronApiClient.loadCachedStampingState(appCtx) ?: return false
            if (!cached.nextDirection.equals("OUT", ignoreCase = true)) {
                return false
            }
            val latestRow = cached.latestStamps.firstOrNull()
            if (latestRow != null && latestRow.isIn) {
                val rowMs = parseStampRowEpochMs(latestRow)
                if (rowMs != null && rowMs in windowStart..windowEnd) {
                    return true
                }
            }
            return false
        }"""

    if "fun recordLocalStampCompleted(" not in text and old_cancel_fn in text:
        text = text.replace(old_cancel_fn, new_cancel_and_helpers, 1)

    # 1d. Live-pillerin dismissIntent: välitä myös IS_ENDING ja SHIFT_END_MS / SHIFT_START_MS
    old_dismiss_intent = """            val dismissIntent = Intent(context, InternalReceiver::class.java).apply {
                action = ACTION_DISMISS_STAMP_NOTIF
                putExtra("NOTIF_ID", notifId)
            }"""
    new_dismiss_intent = """            val dismissIntent = Intent(context, InternalReceiver::class.java).apply {
                action = ACTION_DISMISS_STAMP_NOTIF
                putExtra("NOTIF_ID", notifId)
                putExtra("IS_ENDING", isEnding)
                if (isEnding && targetTimeMs > 0L) {
                    putExtra("SHIFT_END_MS", targetTimeMs)
                } else if (!isEnding && targetTimeMs > 0L) {
                    putExtra("SHIFT_START_MS", targetTimeMs)
                }
            }"""
    if 'putExtra("IS_ENDING", isEnding)\n                if (isEnding && targetTimeMs > 0L)' not in text and old_dismiss_intent in text:
        text = text.replace(old_dismiss_intent, new_dismiss_intent, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] ShiftReminderReceiver.kt: etuajassa ulosleimauksen tarkistus, kirjaus ja palvelinvarmistus")
        return True
    print("  [OK - jo sovellettu] ShiftReminderReceiver.kt")
    return False


# 2. ShiftReminderScheduler.kt (tai CalendarSyncHelper.kt)
def patch_reminder_scheduler(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    old_start_block = """            if (!continuesFromPrev) {
                val startStr = Instant.ofEpochMilli(current.startMs).atZone(zone).toLocalTime().format(FMT_TIME)
                if (remindersEnabled) {
                    val startTrigger = current.startMs - (minutesBefore * 60_000L)
                    if (startTrigger > now) {
                        val code = setExactAlarmSafe(
                            context,
                            alarmManager,
                            startTrigger,
                            current.displayTitle,
                            startStr,
                            isEnding = false,
                            shiftStartMs = current.startMs
                        )
                        newReqCodes.add(code.toString())
                        if (startTrigger < earliestNextTriggerMs) {
                            earliestNextTriggerMs = startTrigger
                            earliestNextLabel = "Sisään (${current.displayTitle}, vuoro klo $startStr)"
                        }
                    } else if (now <= current.startMs + 10L * 60_000L && current.endMs - now > 30L * 60_000L) {
                        // Vuoro on alkamassa hetken kuluttua tai juuri alkanut eikä sisäänleimausmuistutusta ole vielä lähetetty
                        val alreadyNotifiedStart = prefs.getLong("notified_ongoing_start_ms", 0L)
                        if (alreadyNotifiedStart != current.startMs) {
                            prefs.edit().putLong("notified_ongoing_start_ms", current.startMs).apply()
                            ShiftReminderReceiver().showReminderNotification(
                                context = context,
                                shiftTitle = current.displayTitle,
                                timeStr = startStr,
                                isEnding = false,
                                rescheduleNext = false,
                                targetTimeMs = current.startMs
                            )
                        }
                    }
                }
                if (guardEnabled) {
                    val guardStartTrigger = current.startMs + (guardDelayMins * 60_000L)
                    if (guardStartTrigger > now) {
                        val gCode = setForgottenGuardAlarmSafe(
                            context,
                            alarmManager,
                            guardStartTrigger,
                            current.displayTitle,
                            startStr,
                            isEnding = false
                        )
                        newGuardCodes.add(gCode.toString())
                    }
                }
            }

            if (!continuesToNext) {
                val endStr = Instant.ofEpochMilli(current.endMs).atZone(zone).toLocalTime().format(FMT_TIME)
                if (remindersEnabled) {
                    val endTrigger = current.endMs - (minutesBefore * 60_000L)
                    if (endTrigger > now) {
                        val code = setExactAlarmSafe(
                            context,
                            alarmManager,
                            endTrigger,
                            current.displayTitle,
                            endStr,
                            isEnding = true,
                            shiftEndMs = current.endMs
                        )
                        newReqCodes.add(code.toString())
                        if (endTrigger < earliestNextTriggerMs) {
                            earliestNextTriggerMs = endTrigger
                            earliestNextLabel = "Ulos (${current.displayTitle}, päättyy klo $endStr)"
                        }
                    } else if (now <= current.endMs + 10L * 60_000L && now >= current.startMs) {
                        // Vuoro on päättymässä tai juuri päättynyt eikä ulosleimausmuistutusta ole vielä lähetetty
                        val alreadyNotifiedEnd = prefs.getLong("notified_ongoing_end_ms", 0L)
                        if (alreadyNotifiedEnd != current.endMs) {
                            prefs.edit().putLong("notified_ongoing_end_ms", current.endMs).apply()
                            ShiftReminderReceiver().showReminderNotification(
                                context = context,
                                shiftTitle = current.displayTitle,
                                timeStr = endStr,
                                isEnding = true,
                                rescheduleNext = false,
                                targetTimeMs = current.endMs
                            )
                        }
                    }
                }
                if (guardEnabled) {
                    val guardEndTrigger = current.endMs + (guardDelayMins * 60_000L)
                    if (guardEndTrigger > now) {
                        val gCode = setForgottenGuardAlarmSafe(
                            context,
                            alarmManager,
                            guardEndTrigger,
                            current.displayTitle,
                            endStr,
                            isEnding = true
                        )
                        newGuardCodes.add(gCode.toString())
                    }
                }
            }"""

    new_start_block = """            val alreadyClockedIn = ShiftReminderReceiver.isShiftAlreadyClockedIn(context, current.startMs, current.endMs)
            val alreadyClockedOut = ShiftReminderReceiver.isShiftAlreadyClockedOut(context, current.startMs, current.endMs)

            if (!continuesFromPrev) {
                val startStr = Instant.ofEpochMilli(current.startMs).atZone(zone).toLocalTime().format(FMT_TIME)
                if (remindersEnabled && !alreadyClockedIn && !alreadyClockedOut) {
                    val startTrigger = current.startMs - (minutesBefore * 60_000L)
                    if (startTrigger > now) {
                        val code = setExactAlarmSafe(
                            context,
                            alarmManager,
                            startTrigger,
                            current.displayTitle,
                            startStr,
                            isEnding = false,
                            shiftStartMs = current.startMs,
                            shiftEndMs = current.endMs
                        )
                        newReqCodes.add(code.toString())
                        if (startTrigger < earliestNextTriggerMs) {
                            earliestNextTriggerMs = startTrigger
                            earliestNextLabel = "Sisään (${current.displayTitle}, vuoro klo $startStr)"
                        }
                    } else if (now <= current.startMs + 10L * 60_000L && current.endMs - now > 30L * 60_000L) {
                        if (!ShiftReminderReceiver.isShiftReminderAlreadyNotified(context, isEnding = false, shiftStartMs = current.startMs, shiftEndMs = current.endMs)) {
                            ShiftReminderReceiver.markShiftReminderNotified(context, isEnding = false, shiftStartMs = current.startMs, shiftEndMs = current.endMs)
                            ShiftReminderReceiver().showReminderNotification(
                                context = context,
                                shiftTitle = current.displayTitle,
                                timeStr = startStr,
                                isEnding = false,
                                rescheduleNext = false,
                                targetTimeMs = current.startMs
                            )
                        }
                    }
                }
                if (guardEnabled && !alreadyClockedIn && !alreadyClockedOut) {
                    val guardStartTrigger = current.startMs + (guardDelayMins * 60_000L)
                    if (guardStartTrigger > now) {
                        val gCode = setForgottenGuardAlarmSafe(
                            context,
                            alarmManager,
                            guardStartTrigger,
                            current.displayTitle,
                            startStr,
                            isEnding = false
                        )
                        newGuardCodes.add(gCode.toString())
                    }
                }
            }

            if (!continuesToNext) {
                val endStr = Instant.ofEpochMilli(current.endMs).atZone(zone).toLocalTime().format(FMT_TIME)
                if (remindersEnabled && !alreadyClockedOut) {
                    val endTrigger = current.endMs - (minutesBefore * 60_000L)
                    if (endTrigger > now) {
                        val code = setExactAlarmSafe(
                            context,
                            alarmManager,
                            endTrigger,
                            current.displayTitle,
                            endStr,
                            isEnding = true,
                            shiftStartMs = current.startMs,
                            shiftEndMs = current.endMs
                        )
                        newReqCodes.add(code.toString())
                        if (endTrigger < earliestNextTriggerMs) {
                            earliestNextTriggerMs = endTrigger
                            earliestNextLabel = "Ulos (${current.displayTitle}, päättyy klo $endStr)"
                        }
                    } else if (now <= current.endMs + 10L * 60_000L && now >= current.startMs) {
                        if (!ShiftReminderReceiver.isShiftReminderAlreadyNotified(context, isEnding = true, shiftStartMs = current.startMs, shiftEndMs = current.endMs)) {
                            ShiftReminderReceiver.markShiftReminderNotified(context, isEnding = true, shiftStartMs = current.startMs, shiftEndMs = current.endMs)
                            ShiftReminderReceiver().showReminderNotification(
                                context = context,
                                shiftTitle = current.displayTitle,
                                timeStr = endStr,
                                isEnding = true,
                                rescheduleNext = false,
                                targetTimeMs = current.endMs
                            )
                        }
                    }
                }
                if (guardEnabled && !alreadyClockedOut) {
                    val guardEndTrigger = current.endMs + (guardDelayMins * 60_000L)
                    if (guardEndTrigger > now) {
                        val gCode = setForgottenGuardAlarmSafe(
                            context,
                            alarmManager,
                            guardEndTrigger,
                            current.displayTitle,
                            endStr,
                            isEnding = true
                        )
                        newGuardCodes.add(gCode.toString())
                    }
                }
            }"""

    if "val alreadyClockedOut = ShiftReminderReceiver.isShiftAlreadyClockedOut(" not in text and old_start_block in text:
        text = text.replace(old_start_block, new_start_block, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print(f"  [PÄIVITETTY] {path.name}: ohittaa jo ulosleimatun vuoron hälytykset ja välittää shiftStartMs+shiftEndMs")
        return True
    print(f"  [OK - jo sovellettu] {path.name}")
    return False


# 3. NativeStampView.kt
def patch_native_stamp_view(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    replacements = [
        (
            """                recordDemoStamp(wantIn)
                UiStyleHelper.performStampSuccessHaptic(context)
                ShiftReminderReceiver.cancelActiveStampNotifications(context)""",
            """                recordDemoStamp(wantIn)
                UiStyleHelper.performStampSuccessHaptic(context)
                ShiftReminderReceiver.recordLocalStampCompleted(context, stampedIn = wantIn)""",
        ),
        (
            """                    res.updatedState?.let {
                        currentState = it
                        selectedReasonCodeId = it.defaultReasonCode
                        renderStateIfChanged(it, forceRender = true)
                    }
                    ShiftReminderReceiver.cancelActiveStampNotifications(context)""",
            """                    res.updatedState?.let {
                        currentState = it
                        selectedReasonCodeId = it.defaultReasonCode
                        renderStateIfChanged(it, forceRender = true)
                    }
                    ShiftReminderReceiver.recordLocalStampCompleted(context, stampedIn = wantIn)""",
        ),
        (
            """                is StampSubmitResult.AlreadyInDirection -> {
                    UiStyleHelper.performStampInfoHaptic(context)
                    ShiftReminderReceiver.cancelActiveStampNotifications(context)""",
            """                is StampSubmitResult.AlreadyInDirection -> {
                    UiStyleHelper.performStampInfoHaptic(context)
                    ShiftReminderReceiver.recordLocalStampCompleted(context, stampedIn = wantIn)""",
        ),
        (
            """            recordDemoStamp(wantIn)
            UiStyleHelper.performStampSuccessHaptic(context)
            editComment.setText("")
            ShiftReminderReceiver.cancelActiveStampNotifications(context)""",
            """            recordDemoStamp(wantIn)
            UiStyleHelper.performStampSuccessHaptic(context)
            editComment.setText("")
            ShiftReminderReceiver.recordLocalStampCompleted(context, stampedIn = wantIn)""",
        ),
        (
            """                    result.updatedState?.let {
                        currentState = it
                        selectedReasonCodeId = it.defaultReasonCode
                        txtStatus.text = UiStyleHelper.formatUpdatedLabel(context, lastSuccessfulStampMs, isCache = false)
                        renderStateIfChanged(it, forceRender = true)
                    }
                    ShiftReminderReceiver.cancelActiveStampNotifications(context)""",
            """                    result.updatedState?.let {
                        currentState = it
                        selectedReasonCodeId = it.defaultReasonCode
                        txtStatus.text = UiStyleHelper.formatUpdatedLabel(context, lastSuccessfulStampMs, isCache = false)
                        renderStateIfChanged(it, forceRender = true)
                    }
                    ShiftReminderReceiver.recordLocalStampCompleted(
                        context,
                        stampedIn = result.directionUsed.equals("IN", ignoreCase = true)
                    )""",
        ),
        (
            """                is StampSubmitResult.AlreadyInDirection -> {
                    UiStyleHelper.performStampInfoHaptic(context)
                    ShiftReminderReceiver.cancelActiveStampNotifications(context)
                    loadState(forceNetwork = true, fromSwipe = false)""",
            """                is StampSubmitResult.AlreadyInDirection -> {
                    UiStyleHelper.performStampInfoHaptic(context)
                    ShiftReminderReceiver.recordLocalStampCompleted(
                        context,
                        stampedIn = result.nextDirection.equals("OUT", ignoreCase = true)
                    )
                    loadState(forceNetwork = true, fromSwipe = false)""",
        ),
    ]

    for old, new in replacements:
        if old in text:
            text = text.replace(old, new, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] NativeStampView.kt: kirjaa onnistuneen leimauksen ja peruu vuoron vanhat hälytykset")
        return True
    print("  [OK - jo sovellettu] NativeStampView.kt")
    return False


# 4. QuickStampActivity.kt
def patch_quick_stamp_activity(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    replacements = [
        (
            """                is StampSubmitResult.Success -> {
                    ShiftReminderReceiver.cancelActiveStampNotifications(this@QuickStampActivity)""",
            """                is StampSubmitResult.Success -> {
                    ShiftReminderReceiver.recordLocalStampCompleted(this@QuickStampActivity, stampedIn = wantIn)""",
        ),
        (
            """                is StampSubmitResult.AlreadyInDirection -> {
                    ShiftReminderReceiver.cancelActiveStampNotifications(this@QuickStampActivity)""",
            """                is StampSubmitResult.AlreadyInDirection -> {
                    ShiftReminderReceiver.recordLocalStampCompleted(this@QuickStampActivity, stampedIn = wantIn)""",
        ),
        (
            """                val nowTime = DemoModeHelper.recordDemoStamp(this@QuickStampActivity, wantIn)

                ShiftReminderReceiver.cancelActiveStampNotifications(this@QuickStampActivity)""",
            """                val nowTime = DemoModeHelper.recordDemoStamp(this@QuickStampActivity, wantIn)

                ShiftReminderReceiver.recordLocalStampCompleted(this@QuickStampActivity, stampedIn = wantIn)""",
        ),
        (
            """                    val appCtx = applicationContext
                    ShiftReminderReceiver.cancelActiveStampNotifications(appCtx)""",
            """                    val appCtx = applicationContext
                    ShiftReminderReceiver.recordLocalStampCompleted(appCtx, stampedIn = wantIn)""",
        ),
    ]

    for old, new in replacements:
        if old in text:
            text = text.replace(old, new, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] QuickStampActivity.kt: kirjaa pikaleimauksen ja peruu vuoron vanhat hälytykset")
        return True
    print("  [OK - jo sovellettu] QuickStampActivity.kt")
    return False


def main() -> int:
    pkg = find_pkg_dir()
    if pkg is None:
        print("[VIRHE] Paketinhakemistoa fi/numeron/vuorovahti ei löytynyt.")
        return 1

    scheduler_file = "ShiftReminderScheduler.kt" if (pkg / "ShiftReminderScheduler.kt").exists() else "CalendarSyncHelper.kt"

    changed = 0
    tasks = [
        ("ShiftReminderReceiver.kt", patch_shift_reminder_receiver),
        (scheduler_file, patch_reminder_scheduler),
        ("NativeStampView.kt", patch_native_stamp_view),
        ("QuickStampActivity.kt", patch_quick_stamp_activity),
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

    print(f"\nValmis! Muokattuja tiedostoja: {changed}.")
    print("Huom: app/build.gradle.kts-versiota ei korotettu, koska build.yml hoitaa versionkorotuksen.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
