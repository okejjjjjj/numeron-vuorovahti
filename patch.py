#!/usr/bin/env python3
# Numeron Vuorovahti - Osa 1: Datan eheys, kalenteri, saldo, DST & evästeet (patch.py)
#
# 1. CalendarSyncHelper.kt:
#    - Poistaa käyttämättömän ExistingEvent.isOwnedByApp-kentän
#    - Rajaa coveringOwned-ohituksen ja effectiveStartMs-suojan koskemaan vain jo alkaneita lomia
#      (startMs <= todayStartUtcMs) tai osittaisen kuukausisynkan ulkopuolelta alkaneita lomia,
#      jolloin tulevan loman alkupäivän siirtäminen myöhemmäksi päivittyy kalenteriin
#    - Siirtää coveringExternal-osuman vaiheeseen 2 (sameDayExternal-ylitystuki), jotta ulkoinen
#      loma saa myös sovelluksen omistustagin, kuvauksen ja värin
# 2. CalendarChangeTracker.kt:
#    - Lisää CalendarContract.Events.DELETED = 0 -suodatuksen kaikkiin ContentResolver-varapolkuihin
#      sekä puuttuvan DTEND-ehdon MODIFIED-perumisen varapolkuun
# 3. PeriodBalanceManager.kt:
#    - Rajaa kuluvan päivän (d == today) kesken olevan vuoron hyvityksen vain tilanteeseen, jossa
#      vuoro on yhä olemassa (actualMin in 1 until plannedMin), poistaen ristiriidan REMOVED-tilan kanssa
#    - Poimii useiden vuorojen alku- ja loppuajan aina aikajärjestyksessä (earliest start / latest end)
#      sekä computePeriodBalance()- että isSignificantShiftChange()-metodeissa
# 4. NativeStampShiftLogic.kt:
#    - Muuttaa kesto-, jäännösaika- ja erotuslaskennat (updateShiftProgressBar, detectCompletedShiftToday,
#      updateWorkingStatusPill, detectEarlyClockOut) käyttämään ZonedDateTimea (ZoneId.systemDefault()),
#      jolloin kesä-/talviajan siirto ei aiheuta 60 min heittoa
# 5. SessionCookieStore.kt:
#    - Lisää Expires-attribuutin tarkistuksen (RFC 1123 & ASP.NET-viivamuoto) applySetCookieHeadersToMap()-
#      metodiin, jotta menneisyyteen vanhennetut istuntoevästeet poistuvat muistista
# 6. QuickStampActivity.kt:
#    - Suojaa WebView-evästesynkan callbackin tarkistamalla Activityn ja WebViewin elinkaaren ennen wv.post()-kutsua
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


def ensure_import_exact(text: str, import_line: str) -> str:
    if re.search(r"^" + re.escape(import_line) + r"\s*$", text, flags=re.MULTILINE):
        return text
    matches = list(re.finditer(r"^import [^\n]+$", text, flags=re.MULTILINE))
    if matches:
        last = matches[-1]
        return text[: last.end()] + "\n" + import_line + text[last.end() :]
    return import_line + "\n" + text


# 1. CalendarSyncHelper.kt
def patch_calendar_sync_helper(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    old_dc = """        val endMs: Long,
        val isAllDay: Boolean,
        val isOwnedByApp: Boolean
    )"""
    new_dc = """        val endMs: Long,
        val isAllDay: Boolean
    )"""
    if old_dc in text:
        text = text.replace(old_dc, new_dc, 1)

    old_ctor = "                val ev = ExistingEvent(id, title, loc, desc, cKey, sMs, eMs, allDay, owned)"
    new_ctor = "                val ev = ExistingEvent(id, title, loc, desc, cKey, sMs, eMs, allDay)"
    if old_ctor in text:
        text = text.replace(old_ctor, new_ctor, 1)

    old_phase1 = """        // Vaihe 1: Tarkat osumat ja kattavat koko päivän lomat pois ennen saman päivän täsmäytystä
        val pendingShifts = mutableListOf<PreparedShift>()
        for (prep in preparedShifts) {
            val shift = prep.shift
            val exactMatch = unmatchedOwned.firstOrNull {
                it.title == prep.desiredTitle &&
                    it.location == shift.location &&
                    it.description == prep.fullDescription &&
                    it.colorKey == prep.desiredColorKey &&
                    it.startMs == prep.newStartMs &&
                    it.endMs == prep.newEndMs &&
                    it.isAllDay == shift.isAllDayLeave
            }
            if (exactMatch != null) {
                unmatchedOwned.remove(exactMatch)
                continue
            }

            if (shift.isAllDayLeave) {
                val coveringOwned = unmatchedOwned.firstOrNull { ex ->
                    ex.isAllDay &&
                        ex.title.equals(prep.desiredTitle, ignoreCase = true) &&
                        ex.startMs < prep.newStartMs &&
                        ex.endMs == prep.newEndMs
                }
                if (coveringOwned != null) {
                    unmatchedOwned.remove(coveringOwned)
                    continue
                }
                val coveringExternal = unmatchedExternal.firstOrNull { ex ->
                    ex.isAllDay &&
                        ex.title.equals(prep.desiredTitle, ignoreCase = true) &&
                        ex.startMs < prep.newStartMs &&
                        ex.endMs == prep.newEndMs
                }
                if (coveringExternal != null) {
                    unmatchedExternal.remove(coveringExternal)
                    continue
                }
            }

            pendingShifts.add(prep)
        }"""

    new_phase1 = """        fun shouldPreserveEarlierLeaveStart(existingStartMs: Long): Boolean {
            if (existingStartMs <= todayStartUtcMs) return true
            if (syncedMonths != null) {
                val exStartYm = YearMonth.from(Instant.ofEpochMilli(existingStartMs).atZone(ZoneOffset.UTC).toLocalDate())
                if (exStartYm !in syncedMonths) return true
            }
            return false
        }

        // Vaihe 1: Tarkat osumat ja jo alkaneet / osittaisen synkan ulkopuolelta alkavat lomat pois
        val pendingShifts = mutableListOf<PreparedShift>()
        for (prep in preparedShifts) {
            val shift = prep.shift
            val exactMatch = unmatchedOwned.firstOrNull {
                it.title == prep.desiredTitle &&
                    it.location == shift.location &&
                    it.description == prep.fullDescription &&
                    it.colorKey == prep.desiredColorKey &&
                    it.startMs == prep.newStartMs &&
                    it.endMs == prep.newEndMs &&
                    it.isAllDay == shift.isAllDayLeave
            }
            if (exactMatch != null) {
                unmatchedOwned.remove(exactMatch)
                continue
            }

            if (shift.isAllDayLeave) {
                val coveringOwned = unmatchedOwned.firstOrNull { ex ->
                    ex.isAllDay &&
                        ex.title.equals(prep.desiredTitle, ignoreCase = true) &&
                        ex.startMs < prep.newStartMs &&
                        ex.endMs == prep.newEndMs &&
                        shouldPreserveEarlierLeaveStart(ex.startMs)
                }
                if (coveringOwned != null) {
                    unmatchedOwned.remove(coveringOwned)
                    continue
                }
            }

            pendingShifts.add(prep)
        }"""

    if "fun shouldPreserveEarlierLeaveStart(" not in text and old_phase1 in text:
        text = text.replace(old_phase1, new_phase1, 1)

    old_ext_match = """            val sameDayExternal = if (sameDayOwned == null) {
                unmatchedExternal
                    .filter { ex ->
                        ex.isAllDay == shift.isAllDayLeave &&
                            (shift.isAllDayLeave || ex.startMs > nowMs) &&
                            isSameCalendarDay(ex.startMs, newStartMs, shift.isAllDayLeave, systemZone) &&
                            looksLikeShiftOrLeave(ex.title, desiredTitle, userTag)
                    }
                    .minByOrNull { abs(it.startMs - newStartMs) }
            } else {
                null
            }"""

    new_ext_match = """            val sameDayExternal = if (sameDayOwned == null) {
                unmatchedExternal
                    .filter { ex ->
                        ex.isAllDay == shift.isAllDayLeave &&
                            (shift.isAllDayLeave || ex.startMs > nowMs) &&
                            isSameCalendarDay(ex.startMs, newStartMs, shift.isAllDayLeave, systemZone) &&
                            looksLikeShiftOrLeave(ex.title, desiredTitle, userTag)
                    }
                    .minByOrNull { abs(it.startMs - newStartMs) }
                    ?: unmatchedExternal.firstOrNull { ex ->
                        shift.isAllDayLeave &&
                            ex.isAllDay &&
                            ex.title.equals(desiredTitle, ignoreCase = true) &&
                            ex.startMs < newStartMs &&
                            ex.endMs > newStartMs
                    }
            } else {
                null
            }"""

    if old_ext_match in text:
        text = text.replace(old_ext_match, new_ext_match, 1)

    old_eff_start = """                val effectiveStartMs = if (shift.isAllDayLeave && targetMatch.startMs < newStartMs) {
                    targetMatch.startMs
                } else {
                    newStartMs
                }"""

    new_eff_start = """                val effectiveStartMs = if (shift.isAllDayLeave &&
                    targetMatch.startMs < newStartMs &&
                    shouldPreserveEarlierLeaveStart(targetMatch.startMs)
                ) {
                    targetMatch.startMs
                } else {
                    newStartMs
                }"""

    if old_eff_start in text:
        text = text.replace(old_eff_start, new_eff_start, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] CalendarSyncHelper.kt: tulevan loman alkupäivän lyhennys, ulkoinen loma & ExistingEvent")
        return True
    print("  [OK - jo sovellettu] CalendarSyncHelper.kt")
    return False


# 2. CalendarChangeTracker.kt
def patch_calendar_change_tracker(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    # 2a. ADDED revert fallback & updateSingleEvent fallback (molemmissa sama sel-muoto)
    old_sel_4 = 'val sel = "${CalendarContract.Events.CALENDAR_ID} = ? AND ${CalendarContract.Events.TITLE} = ? AND ${CalendarContract.Events.DTSTART} = ? AND ${CalendarContract.Events.DTEND} = ?"'
    new_sel_4 = 'val sel = "${CalendarContract.Events.CALENDAR_ID} = ? AND ${CalendarContract.Events.TITLE} = ? AND ${CalendarContract.Events.DTSTART} = ? AND ${CalendarContract.Events.DTEND} = ? AND ${CalendarContract.Events.DELETED} = 0"'
    if old_sel_4 in text:
        text = text.replace(old_sel_4, new_sel_4)

    # 2b. MODIFIED revert fallback (+ DTEND & DELETED = 0)
    old_mod_fb = """                        if (!restored) {
                            val sel = "${CalendarContract.Events.CALENDAR_ID} = ? AND ${CalendarContract.Events.TITLE} = ? AND ${CalendarContract.Events.DTSTART} = ?"
                            val args = arrayOf(
                                item.calendarId.toString(),
                                item.title,
                                item.startMs.toString()
                            )
                            restored = resolver.update(CalendarContract.Events.CONTENT_URI, values, sel, args) > 0
                        }"""

    new_mod_fb = """                        if (!restored) {
                            val sel = "${CalendarContract.Events.CALENDAR_ID} = ? AND ${CalendarContract.Events.TITLE} = ? AND ${CalendarContract.Events.DTSTART} = ? AND ${CalendarContract.Events.DTEND} = ? AND ${CalendarContract.Events.DELETED} = 0"
                            val args = arrayOf(
                                item.calendarId.toString(),
                                item.title,
                                item.startMs.toString(),
                                item.endMs.toString()
                            )
                            restored = resolver.update(CalendarContract.Events.CONTENT_URI, values, sel, args) > 0
                        }"""

    if old_mod_fb in text:
        text = text.replace(old_mod_fb, new_mod_fb, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] CalendarChangeTracker.kt: DELETED = 0 & DTEND varapolkuihin")
        return True
    print("  [OK - jo sovellettu] CalendarChangeTracker.kt")
    return False


# 3. PeriodBalanceManager.kt
def patch_period_balance_manager(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    old_today_credit = "} else if (d == today && plannedMin > 0 && actualMin < plannedMin) {"
    new_today_credit = "} else if (d == today && plannedMin > 0 && actualMin in 1 until plannedMin) {"
    if old_today_credit in text:
        text = text.replace(old_today_credit, new_today_credit, 1)

    old_actual_bounds = """            val actualStartText = shifts.firstOrNull()?.startText.orEmpty()
            val actualEndText = shifts.lastOrNull()?.endText.orEmpty()"""
    new_actual_bounds = """            val firstActual = shifts.minByOrNull { it.startMinutes }
            val lastActual = shifts.maxByOrNull { s ->
                if (s.endMinutes < s.startMinutes) s.endMinutes + 24 * 60 else s.endMinutes
            }
            val actualStartText = firstActual?.startText.orEmpty()
            val actualEndText = lastActual?.endText.orEmpty()"""
    if old_actual_bounds in text:
        text = text.replace(old_actual_bounds, new_actual_bounds, 1)

    old_sig_bounds = """        val aStart = shifts.first().startMinutes
        val aEnd = shifts.last().endMinutes"""
    new_sig_bounds = """        val firstActual = shifts.minByOrNull { it.startMinutes } ?: shifts.first()
        val lastActual = shifts.maxByOrNull { s ->
            if (s.endMinutes < s.startMinutes) s.endMinutes + 24 * 60 else s.endMinutes
        } ?: shifts.last()
        val aStart = firstActual.startMinutes
        val aEnd = lastActual.endMinutes"""
    if old_sig_bounds in text:
        text = text.replace(old_sig_bounds, new_sig_bounds, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] PeriodBalanceManager.kt: perutun vuoron saldo & vuorojen aikajärjestys")
        return True
    print("  [OK - jo sovellettu] PeriodBalanceManager.kt")
    return False


# 4. NativeStampShiftLogic.kt
def patch_native_stamp_shift_logic(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    old_progress = """    val (shiftStart, shiftEnd) = bounds
    val totalMins = Duration.between(shiftStart, shiftEnd).toMinutes()
    if (totalMins <= 0L) {
        shiftProgressContainer.visibility = View.GONE
        return
    }
    val now = LocalDateTime.now()
    val elapsedMins = Duration.between(shiftStart, now).toMinutes()
    val remainingMins = Duration.between(now, shiftEnd).toMinutes()"""

    new_progress = """    val (shiftStart, shiftEnd) = bounds
    val zone = ZoneId.systemDefault()
    val shiftStartZdt = shiftStart.atZone(zone)
    val shiftEndZdt = shiftEnd.atZone(zone)
    val totalMins = Duration.between(shiftStartZdt, shiftEndZdt).toMinutes()
    if (totalMins <= 0L) {
        shiftProgressContainer.visibility = View.GONE
        return
    }
    val nowZdt = Instant.now().atZone(zone)
    val elapsedMins = Duration.between(shiftStartZdt, nowZdt).toMinutes()
    val remainingMins = Duration.between(nowZdt, shiftEndZdt).toMinutes()"""

    if old_progress in text:
        text = text.replace(old_progress, new_progress, 1)

    old_completed = """    val outDt = parseStampRowDateTime(latest) ?: return null
    val inDt = parseStampRowDateTime(prev) ?: return null
    val now = LocalDateTime.now()

    if (outDt.toLocalDate() != now.toLocalDate() || outDt.isAfter(now.plusMinutes(5))) {
        return null
    }
    val actualMins = Duration.between(inDt, outDt).toMinutes()
    if (actualMins !in 15L..(20L * 60L)) return null"""

    new_completed = """    val outDt = parseStampRowDateTime(latest) ?: return null
    val inDt = parseStampRowDateTime(prev) ?: return null
    val zone = ZoneId.systemDefault()
    val now = LocalDateTime.now()
    val inZdt = inDt.atZone(zone)
    val outZdt = outDt.atZone(zone)

    if (outDt.toLocalDate() != now.toLocalDate() || outDt.isAfter(now.plusMinutes(5))) {
        return null
    }
    val actualMins = Duration.between(inZdt, outZdt).toMinutes()
    if (actualMins !in 15L..(20L * 60L)) return null"""

    if old_completed in text:
        text = text.replace(old_completed, new_completed, 1)

    old_planned = """    if (matchedCached != null) {
        val dur = Duration.between(matchedCached.start, matchedCached.end).toMinutes()
        if (dur > 0L) plannedMins = dur
    } else if (state.shiftTimes.isNotBlank() && !displayedIsUpcomingLater) {
        val fb = parseShiftBounds(state.shiftTimes, inDt)
        if (fb != null && abs(Duration.between(fb.first, inDt).toMinutes()) <= 4L * 60L) {
            val dur = Duration.between(fb.first, fb.second).toMinutes()
            if (dur > 0L) plannedMins = dur
        }
    }"""

    new_planned = """    if (matchedCached != null) {
        val dur = Duration.between(matchedCached.start.atZone(zone), matchedCached.end.atZone(zone)).toMinutes()
        if (dur > 0L) plannedMins = dur
    } else if (state.shiftTimes.isNotBlank() && !displayedIsUpcomingLater) {
        val fb = parseShiftBounds(state.shiftTimes, inDt)
        if (fb != null && abs(Duration.between(fb.first.atZone(zone), inZdt).toMinutes()) <= 4L * 60L) {
            val dur = Duration.between(fb.first.atZone(zone), fb.second.atZone(zone)).toMinutes()
            if (dur > 0L) plannedMins = dur
        }
    }"""

    if old_planned in text:
        text = text.replace(old_planned, new_planned, 1)

    old_pill_dur = """    if (inDt != null && !inDt.isAfter(now.plusMinutes(2))) {
        val mins = Duration.between(inDt, now).toMinutes().coerceAtLeast(0L)"""
    new_pill_dur = """    if (inDt != null && !inDt.isAfter(now.plusMinutes(2))) {
        val zone = ZoneId.systemDefault()
        val mins = Duration.between(inDt.atZone(zone), Instant.now().atZone(zone)).toMinutes().coerceAtLeast(0L)"""
    if old_pill_dur in text:
        text = text.replace(old_pill_dur, new_pill_dur, 1)

    old_early_out = """    val (_, shiftEnd) = bounds ?: return null
    val remainingMins = Duration.between(now, shiftEnd).toMinutes()"""
    new_early_out = """    val (_, shiftEnd) = bounds ?: return null
    val zone = ZoneId.systemDefault()
    val remainingMins = Duration.between(Instant.now().atZone(zone), shiftEnd.atZone(zone)).toMinutes()"""
    if old_early_out in text:
        text = text.replace(old_early_out, new_early_out, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] NativeStampShiftLogic.kt: DST-turvallinen ZonedDateTime-kestolaskenta")
        return True
    print("  [OK - jo sovellettu] NativeStampShiftLogic.kt")
    return False


# 5. SessionCookieStore.kt
def patch_session_cookie_store(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    text = ensure_import_exact(text, "import java.time.Instant")
    text = ensure_import_exact(text, "import java.time.ZonedDateTime")
    text = ensure_import_exact(text, "import java.time.format.DateTimeFormatter")

    old_apply = """    fun applySetCookieHeadersToMap(
        target: MutableMap<String, String>,
        rawHeaders: Collection<String>
    ): Boolean {
        var changed = false
        for (raw in rawHeaders) {
            val pair = raw.substringBefore(";").trim()
            val eqIdx = pair.indexOf('=')
            if (eqIdx <= 0) continue
            val name = pair.substring(0, eqIdx).trim()
            val value = pair.substring(eqIdx + 1).trim()
            val attrs = raw.substringAfter(";", "")
            val expiredByMaxAge = attrs.split(";").any { attr ->
                val trimmed = attr.trim()
                trimmed.equals("Max-Age=0", ignoreCase = true) ||
                    trimmed.startsWith("Max-Age=-", ignoreCase = true)
            }
            if (value.isEmpty() || expiredByMaxAge) {
                if (target.remove(name) != null) changed = true
            } else if (target[name] != value) {
                target[name] = value
                changed = true
            }
        }
        return changed
    }"""

    new_apply = """    private val COOKIE_EXPIRES_DASH_REGEX = Regex("(\\\\d{1,2})-([A-Za-z]{3})-(\\\\d{2,4})")

    private fun isCookieExpiredByExpires(rawExpiresValue: String, now: Instant): Boolean {
        val clean = rawExpiresValue.trim()
        if (clean.isEmpty()) return false
        val normalized = COOKIE_EXPIRES_DASH_REGEX.replace(clean) { m ->
            val yr = m.groupValues[3].let { if (it.length == 2) "20$it" else it }
            "${m.groupValues[1]} ${m.groupValues[2]} $yr"
        }.replace(Regex("\\\\bUTC$", RegexOption.IGNORE_CASE), "GMT")
        return try {
            val expiresInstant = ZonedDateTime.parse(normalized, DateTimeFormatter.RFC_1123_DATE_TIME).toInstant()
            !expiresInstant.isAfter(now)
        } catch (_: Exception) {
            false
        }
    }

    fun applySetCookieHeadersToMap(
        target: MutableMap<String, String>,
        rawHeaders: Collection<String>
    ): Boolean {
        var changed = false
        val now = Instant.now()
        for (raw in rawHeaders) {
            val pair = raw.substringBefore(";").trim()
            val eqIdx = pair.indexOf('=')
            if (eqIdx <= 0) continue
            val name = pair.substring(0, eqIdx).trim()
            val value = pair.substring(eqIdx + 1).trim()
            val attrs = raw.substringAfter(";", "")
            val isExpired = attrs.split(";").any { attr ->
                val trimmed = attr.trim()
                when {
                    trimmed.equals("Max-Age=0", ignoreCase = true) ||
                        trimmed.startsWith("Max-Age=-", ignoreCase = true) -> true
                    trimmed.startsWith("Expires=", ignoreCase = true) ->
                        isCookieExpiredByExpires(trimmed.substringAfter("="), now)
                    else -> false
                }
            }
            if (value.isEmpty() || isExpired) {
                if (target.remove(name) != null) changed = true
            } else if (target[name] != value) {
                target[name] = value
                changed = true
            }
        }
        return changed
    }"""

    if "fun isCookieExpiredByExpires(" not in text and old_apply in text:
        text = text.replace(old_apply, new_apply, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] SessionCookieStore.kt: Expires-vanhenemistarkistus (RFC 1123 & ASP.NET)")
        return True
    print("  [OK - jo sovellettu] SessionCookieStore.kt")
    return False


# 6. QuickStampActivity.kt
def patch_quick_stamp_activity(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    old_sync_cb = """        SessionCookieStore.syncToWebViewCookieManager(this, baseUrl) {
            wv.post {
                if (!isCompleted && hiddenWebView === wv) {
                    wv.loadUrl("$baseUrl/WorktimeStamping")
                }
            }
        }"""

    new_sync_cb = """        SessionCookieStore.syncToWebViewCookieManager(this, baseUrl) {
            if (isCompleted || isClosing || isFinishing || isDestroyed || hiddenWebView !== wv) {
                return@syncToWebViewCookieManager
            }
            wv.post {
                if (!isCompleted && !isClosing && !isFinishing && !isDestroyed && hiddenWebView === wv) {
                    wv.loadUrl("$baseUrl/WorktimeStamping")
                }
            }
        }"""

    if old_sync_cb in text:
        text = text.replace(old_sync_cb, new_sync_cb, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] QuickStampActivity.kt: elinkaarisuoja WebView-evästesynkan callbackiin")
        return True
    print("  [OK - jo sovellettu] QuickStampActivity.kt")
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
        ("CalendarChangeTracker.kt", patch_calendar_change_tracker),
        ("PeriodBalanceManager.kt", patch_period_balance_manager),
        ("NativeStampShiftLogic.kt", patch_native_stamp_shift_logic),
        ("SessionCookieStore.kt", patch_session_cookie_store),
        ("QuickStampActivity.kt", patch_quick_stamp_activity),
    ]:
        p = pkg / fname
        if not p.exists():
            print(f"[VIRHE] Tiedostoa ei löytynyt: {fname}")
            return 1
        print(f"Käsitellään: {p.relative_to(root)}")
        if fn(p):
            changed += 1

    print(f"\nValmis! Muokattuja tiedostoja: {changed}.")
    print("Huom: app/build.gradle.kts-versiota ei korotettu, koska build.yml hoitaa versionkorotuksen.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
