package fi.numeron.vuorovahti

import android.Manifest
import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.provider.CalendarContract
import androidx.core.content.ContextCompat
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * Työvuoromuistutusten ja unohtuneen leimauksen vahtihälytysten AlarmManager-ajastus.
 * Erotettu CalendarSyncHelper.kt-tiedostosta.
 */
internal object ShiftReminderScheduler {

    private const val MIDNIGHT_WIDGET_REQ_CODE = 910_001
    private val FMT_TIME: DateTimeFormatter = ShiftDomainUtils.FMT_TIME
    private val scheduleLock = Any()

    private data class ReminderEventItem(
        val displayTitle: String,
        val startMs: Long,
        val endMs: Long
    )

    fun canScheduleExactAlarms(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return true
        val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        return alarmManager.canScheduleExactAlarms()
    }

    private fun cancelAlarmCodes(
        context: Context,
        alarmManager: AlarmManager,
        actionName: String,
        codes: Set<String>,
        keepCodes: Set<String> = emptySet()
    ) {
        for (codeStr in codes) {
            if (codeStr in keepCodes) continue
            val reqCode = codeStr.toIntOrNull() ?: continue
            val cancelIntent = Intent(context, ShiftReminderReceiver.InternalReceiver::class.java).apply {
                action = actionName
            }
            val existingPi = PendingIntent.getBroadcast(
                context,
                reqCode,
                cancelIntent,
                PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE
            )
            if (existingPi != null) {
                alarmManager.cancel(existingPi)
                existingPi.cancel()
            }
        }
    }

    fun cancelAllShiftReminders(context: Context) = synchronized(scheduleLock) {
        val prefs = context.numeronPrefs()
        val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        cancelAlarmCodes(
            context,
            alarmManager,
            ShiftReminderReceiver.ACTION_SHIFT_REMINDER,
            prefs.getStringSet(PrefKeys.SCHEDULED_ALARM_REQ_CODES, emptySet()).orEmpty()
        )
        cancelAlarmCodes(
            context,
            alarmManager,
            ShiftReminderReceiver.ACTION_FORGOTTEN_STAMP_CHECK,
            prefs.getStringSet(PrefKeys.SCHEDULED_GUARD_REQ_CODES, emptySet()).orEmpty()
        )
        cancelMidnightWidgetRefresh(context, alarmManager)
        prefs.edit()
            .remove(PrefKeys.SCHEDULED_ALARM_REQ_CODES)
            .remove(PrefKeys.SCHEDULED_GUARD_REQ_CODES)
            .remove("next_reminder_ms")
            .remove("next_reminder_label")
            .apply()
    }

    internal fun computeNextMidnightRefreshMs(
        nowMs: Long = System.currentTimeMillis(),
        zone: ZoneId = ZoneId.systemDefault()
    ): Long {
        val nextDay = Instant.ofEpochMilli(nowMs).atZone(zone).toLocalDate().plusDays(1)
        return nextDay.atStartOfDay(zone).toInstant().toEpochMilli() + 5_000L
    }

    private fun cancelMidnightWidgetRefresh(context: Context, alarmManager: AlarmManager) {
        try {
            val intent = Intent(context, ShiftReminderReceiver.InternalReceiver::class.java).apply {
                action = ShiftReminderReceiver.ACTION_MIDNIGHT_WIDGET_REFRESH
            }
            val pi = PendingIntent.getBroadcast(
                context,
                MIDNIGHT_WIDGET_REQ_CODE,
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

    fun scheduleMidnightWidgetRefresh(context: Context) {
        try {
            val appCtx = context.applicationContext
            val alarmManager = appCtx.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
            if (!ShiftWidgetHelper.hasAnyActiveWidget(appCtx)) {
                cancelMidnightWidgetRefresh(appCtx, alarmManager)
                return
            }
            val triggerMs = computeNextMidnightRefreshMs()
            val intent = Intent(appCtx, ShiftReminderReceiver.InternalReceiver::class.java).apply {
                action = ShiftReminderReceiver.ACTION_MIDNIGHT_WIDGET_REFRESH
            }
            val pi = PendingIntent.getBroadcast(
                appCtx,
                MIDNIGHT_WIDGET_REQ_CODE,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            // RTC (ei RTC_WAKEUP): ei herätä puhelinta lepotilasta, mutta päivittää widgetit heti vuorokauden vaihduttua
            alarmManager.setAndAllowWhileIdle(AlarmManager.RTC, triggerMs, pi)
        } catch (_: Exception) {
        }
    }

    fun scheduleShiftReminders(context: Context, calendarId: Long? = CalendarSyncHelper.getTargetCalendarId(context)) = synchronized(scheduleLock) {
        val prefs = context.numeronPrefs()
        val remindersEnabled = DemoModeHelper.isShiftRemindersEnabled(context)
        val guardEnabled = prefs.getBoolean(PrefKeys.FORGOTTEN_STAMP_GUARD_ENABLED, true)
        if (!remindersEnabled && !guardEnabled) {
            cancelAllShiftReminders(context)
            return@synchronized
        }

        val minutesBefore = prefs.getInt(PrefKeys.REMINDER_MINUTES, 15)
        val guardDelayMins = prefs.getInt(PrefKeys.FORGOTTEN_STAMP_GUARD_MINUTES, 15).coerceIn(5, 60)
        val userTag = CalendarSyncHelper.getUserTag(context)
        val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val now = System.currentTimeMillis()
        val guardWindowMs = (guardDelayMins + 15L) * 60_000L
        val minEndMs = now - guardWindowMs
        val twoWeeksAhead = now + 14L * 24 * 60 * 60 * 1000L
        val zone = ZoneId.systemDefault()

        val userShifts = mutableListOf<ReminderEventItem>()
        val cachedShifts = if (DemoModeHelper.isDemoEnabled(context)) {
            DemoModeHelper.generateDemoWorkShifts(context)
        } else {
            CalendarSyncHelper.loadCachedShifts(context)
        }

        if (cachedShifts != null) {
            for (shift in cachedShifts) {
                if (shift.isAllDayLeave) continue
                val startMs = shift.start.atZone(zone).toInstant().toEpochMilli()
                val endMs = shift.end.atZone(zone).toInstant().toEpochMilli()
                if (endMs <= minEndMs || startMs >= twoWeeksAhead) continue

                val baseTitle = CalendarSyncHelper.formatShiftTitle(shift.title, userTag)
                val shiftRoleInfo = shift.description.substringBefore(CalendarSyncHelper.EVENT_DESCRIPTION_TAG).lineSequence().firstOrNull()?.trim().orEmpty()
                val displayTitle = if (shiftRoleInfo.isNotEmpty()) "$baseTitle ($shiftRoleInfo)" else baseTitle
                userShifts.add(ReminderEventItem(displayTitle, startMs, endMs))
            }
        } else if (prefs.getBoolean(PrefKeys.SYNC_CALENDAR_ENABLED, false) &&
            calendarId != null &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.READ_CALENDAR) == PackageManager.PERMISSION_GRANTED
        ) {
            val projection = arrayOf(
                CalendarContract.Events.TITLE,
                CalendarContract.Events.DESCRIPTION,
                CalendarContract.Events.DTSTART,
                CalendarContract.Events.DTEND,
                CalendarContract.Events.ALL_DAY
            )
            val selection = "${CalendarContract.Events.CALENDAR_ID} = ? AND " +
                "${CalendarContract.Events.DESCRIPTION} LIKE ? AND " +
                "${CalendarContract.Events.DTEND} > ? AND " +
                "${CalendarContract.Events.DTSTART} < ? AND " +
                "${CalendarContract.Events.DELETED} = 0"
            val selectionArgs = arrayOf(calendarId.toString(), "%${CalendarSyncHelper.EVENT_DESCRIPTION_TAG}%", minEndMs.toString(), twoWeeksAhead.toString())

            context.contentResolver.query(
                CalendarContract.Events.CONTENT_URI,
                projection,
                selection,
                selectionArgs,
                "${CalendarContract.Events.DTSTART} ASC"
            )?.use { cursor ->
                while (cursor.moveToNext()) {
                    val baseTitle = cursor.getString(0) ?: continue
                    val desc = cursor.getString(1) ?: ""
                    val startMs = cursor.getLong(2)
                    val endMs = cursor.getLong(3)
                    val isAllDay = cursor.getInt(4) == 1

                    if (isAllDay) continue
                    if (!CalendarSyncHelper.belongsToCurrentUser(desc, baseTitle, userTag)) continue

                    val shiftRoleInfo = desc.substringBefore(CalendarSyncHelper.EVENT_DESCRIPTION_TAG).lineSequence().firstOrNull()?.trim().orEmpty()
                    val displayTitle = if (shiftRoleInfo.isNotEmpty()) "$baseTitle ($shiftRoleInfo)" else baseTitle
                    userShifts.add(ReminderEventItem(displayTitle, startMs, endMs))
                }
            }
        }

        val sortedShifts = userShifts.sortedBy { it.startMs }
        val maxGapMs = 15L * 60_000L
        var earliestNextTriggerMs = Long.MAX_VALUE
        var earliestNextLabel = ""
        val newReqCodes = HashSet<String>()
        val newGuardCodes = HashSet<String>()
        val cachedStampingState = if (DemoModeHelper.isDemoEnabled(context)) {
            null
        } else {
            NumeronCacheStore.loadCachedStampingState(context)
        }

        for (i in sortedShifts.indices) {
            val current = sortedShifts[i]
            val prev = if (i > 0) sortedShifts[i - 1] else null
            val next = if (i < sortedShifts.lastIndex) sortedShifts[i + 1] else null

            val continuesFromPrev = prev != null && (current.startMs - prev.endMs) in (-maxGapMs)..maxGapMs
            val continuesToNext = next != null && (next.startMs - current.endMs) in (-maxGapMs)..maxGapMs

            // Selvitetään ketjutetun vuoron todellinen alku- ja loppuaika tarkkaa leimaustarkistusta varten
            var chainStartMs = current.startMs
            var backIdx = i
            while (backIdx > 0) {
                val p = sortedShifts[backIdx - 1]
                val c = sortedShifts[backIdx]
                if ((c.startMs - p.endMs) in (-maxGapMs)..maxGapMs) {
                    chainStartMs = p.startMs
                    backIdx--
                } else {
                    break
                }
            }
            var chainEndMs = current.endMs
            var fwdIdx = i
            while (fwdIdx < sortedShifts.lastIndex) {
                val c = sortedShifts[fwdIdx]
                val n = sortedShifts[fwdIdx + 1]
                if ((n.startMs - c.endMs) in (-maxGapMs)..maxGapMs) {
                    if (n.endMs > chainEndMs) chainEndMs = n.endMs
                    fwdIdx++
                } else {
                    break
                }
            }

            val alreadyClockedIn = ShiftReminderReceiver.isShiftAlreadyClockedIn(
                context,
                chainStartMs,
                chainEndMs,
                preloadedCache = cachedStampingState,
                cachePreloaded = true
            )
            val alreadyClockedOut = ShiftReminderReceiver.isShiftAlreadyClockedOut(
                context,
                chainStartMs,
                chainEndMs,
                preloadedCache = cachedStampingState,
                cachePreloaded = true
            )

            if (!continuesFromPrev) {
                val startStr = Instant.ofEpochMilli(chainStartMs).atZone(zone).toLocalTime().format(FMT_TIME)
                if (remindersEnabled && !alreadyClockedIn && !alreadyClockedOut) {
                    val startTrigger = chainStartMs - (minutesBefore * 60_000L)
                    if (startTrigger > now) {
                        val code = setExactAlarmSafe(
                            context,
                            alarmManager,
                            startTrigger,
                            current.displayTitle,
                            startStr,
                            isEnding = false,
                            shiftStartMs = chainStartMs,
                            shiftEndMs = chainEndMs
                        )
                        newReqCodes.add(code.toString())
                        if (startTrigger < earliestNextTriggerMs) {
                            earliestNextTriggerMs = startTrigger
                            earliestNextLabel = DemoModeHelper.str(context, R.string.next_reminder_in_label, current.displayTitle, startStr)
                        }
                    } else if (now <= chainStartMs + 10L * 60_000L && chainEndMs - now > 30L * 60_000L) {
                        if (!ShiftReminderReceiver.isShiftReminderAlreadyNotified(context, isEnding = false, shiftStartMs = chainStartMs, shiftEndMs = chainEndMs)) {
                            ShiftReminderReceiver.markShiftReminderNotified(context, isEnding = false, shiftStartMs = chainStartMs, shiftEndMs = chainEndMs)
                            ShiftReminderReceiver.showVerifiedReminderNotificationAsync(
                                context = context,
                                shiftTitle = current.displayTitle,
                                timeStr = startStr,
                                isEnding = false,
                                shiftStartMs = chainStartMs,
                                shiftEndMs = chainEndMs
                            )
                        }
                    }
                }
                if (guardEnabled && !alreadyClockedIn && !alreadyClockedOut) {
                    val guardStartTrigger = chainStartMs + (guardDelayMins * 60_000L)
                    if (guardStartTrigger > now) {
                        val gCode = setForgottenGuardAlarmSafe(
                            context,
                            alarmManager,
                            guardStartTrigger,
                            current.displayTitle,
                            startStr,
                            isEnding = false,
                            shiftStartMs = chainStartMs,
                            shiftEndMs = chainEndMs
                        )
                        newGuardCodes.add(gCode.toString())
                    }
                }
            }

            if (!continuesToNext) {
                val endStr = Instant.ofEpochMilli(chainEndMs).atZone(zone).toLocalTime().format(FMT_TIME)
                if (remindersEnabled && !alreadyClockedOut) {
                    val endTrigger = chainEndMs - (minutesBefore * 60_000L)
                    if (endTrigger > now) {
                        val code = setExactAlarmSafe(
                            context,
                            alarmManager,
                            endTrigger,
                            current.displayTitle,
                            endStr,
                            isEnding = true,
                            shiftStartMs = chainStartMs,
                            shiftEndMs = chainEndMs
                        )
                        newReqCodes.add(code.toString())
                        if (endTrigger < earliestNextTriggerMs) {
                            earliestNextTriggerMs = endTrigger
                            earliestNextLabel = DemoModeHelper.str(context, R.string.next_reminder_out_label, current.displayTitle, endStr)
                        }
                    } else if (now <= chainEndMs + 10L * 60_000L && now >= chainStartMs) {
                        if (!ShiftReminderReceiver.isShiftReminderAlreadyNotified(context, isEnding = true, shiftStartMs = chainStartMs, shiftEndMs = chainEndMs)) {
                            ShiftReminderReceiver.markShiftReminderNotified(context, isEnding = true, shiftStartMs = chainStartMs, shiftEndMs = chainEndMs)
                            ShiftReminderReceiver.showVerifiedReminderNotificationAsync(
                                context = context,
                                shiftTitle = current.displayTitle,
                                timeStr = endStr,
                                isEnding = true,
                                shiftStartMs = chainStartMs,
                                shiftEndMs = chainEndMs
                            )
                        }
                    }
                }
                if (guardEnabled && !alreadyClockedOut) {
                    val guardEndTrigger = chainEndMs + (guardDelayMins * 60_000L)
                    if (guardEndTrigger > now) {
                        val gCode = setForgottenGuardAlarmSafe(
                            context,
                            alarmManager,
                            guardEndTrigger,
                            current.displayTitle,
                            endStr,
                            isEnding = true,
                            shiftStartMs = chainStartMs,
                            shiftEndMs = chainEndMs
                        )
                        newGuardCodes.add(gCode.toString())
                    }
                }
            }
        }

        cancelAlarmCodes(
            context,
            alarmManager,
            ShiftReminderReceiver.ACTION_SHIFT_REMINDER,
            prefs.getStringSet(PrefKeys.SCHEDULED_ALARM_REQ_CODES, emptySet()).orEmpty(),
            keepCodes = newReqCodes
        )
        cancelAlarmCodes(
            context,
            alarmManager,
            ShiftReminderReceiver.ACTION_FORGOTTEN_STAMP_CHECK,
            prefs.getStringSet(PrefKeys.SCHEDULED_GUARD_REQ_CODES, emptySet()).orEmpty(),
            keepCodes = newGuardCodes
        )

        prefs.edit().apply {
            putStringSet(PrefKeys.SCHEDULED_ALARM_REQ_CODES, newReqCodes)
            putStringSet(PrefKeys.SCHEDULED_GUARD_REQ_CODES, newGuardCodes)
            if (earliestNextTriggerMs < Long.MAX_VALUE) {
                putLong("next_reminder_ms", earliestNextTriggerMs)
                putString("next_reminder_label", earliestNextLabel)
            } else {
                remove("next_reminder_ms")
                remove("next_reminder_label")
            }
        }.apply()
    }

    private fun scheduleAlarmBroadcast(
        context: Context,
        alarmManager: AlarmManager,
        reqCode: Int,
        intent: Intent,
        triggerMs: Long
    ) {
        val pi = PendingIntent.getBroadcast(
            context,
            reqCode,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        try {
            if (canScheduleExactAlarms(context)) {
                alarmManager.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerMs, pi)
            } else {
                alarmManager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerMs, pi)
            }
        } catch (_: SecurityException) {
            alarmManager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerMs, pi)
        }
    }

    private fun setExactAlarmSafe(
        context: Context,
        alarmManager: AlarmManager,
        triggerMs: Long,
        title: String,
        timeStr: String,
        isEnding: Boolean,
        shiftStartMs: Long = 0L,
        shiftEndMs: Long = 0L
    ): Int {
        val reqCode = (((triggerMs / 60_000L).toInt() and 0x1FFFF) * 2) + (if (isEnding) 1 else 0)
        val intent = Intent(context, ShiftReminderReceiver.InternalReceiver::class.java).apply {
            action = ShiftReminderReceiver.ACTION_SHIFT_REMINDER
            putExtra("SHIFT_TITLE", title)
            putExtra("SHIFT_TIME", timeStr)
            putExtra("IS_ENDING", isEnding)
            if (shiftStartMs > 0L) {
                putExtra("SHIFT_START_MS", shiftStartMs)
            }
            if (shiftEndMs > 0L) {
                putExtra("SHIFT_END_MS", shiftEndMs)
            }
        }
        scheduleAlarmBroadcast(context, alarmManager, reqCode, intent, triggerMs)
        return reqCode
    }

    private fun setForgottenGuardAlarmSafe(
        context: Context,
        alarmManager: AlarmManager,
        triggerMs: Long,
        title: String,
        timeStr: String,
        isEnding: Boolean,
        shiftStartMs: Long = 0L,
        shiftEndMs: Long = 0L
    ): Int {
        val reqCode = 500_000 + (((triggerMs / 60_000L).toInt() and 0x3FFFF) * 2) + (if (isEnding) 1 else 0)
        val intent = Intent(context, ShiftReminderReceiver.InternalReceiver::class.java).apply {
            action = ShiftReminderReceiver.ACTION_FORGOTTEN_STAMP_CHECK
            putExtra("SHIFT_TITLE", title)
            putExtra("SHIFT_TIME", timeStr)
            putExtra("IS_ENDING", isEnding)
            if (shiftStartMs > 0L) {
                putExtra("SHIFT_START_MS", shiftStartMs)
            }
            if (shiftEndMs > 0L) {
                putExtra("SHIFT_END_MS", shiftEndMs)
            }
        }
        scheduleAlarmBroadcast(context, alarmManager, reqCode, intent, triggerMs)
        return reqCode
    }
}
