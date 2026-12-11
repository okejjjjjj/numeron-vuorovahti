package fi.numeron.vuorovahti

import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.net.Uri
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.TextUtils
import android.text.method.LinkMovementMethod
import android.text.style.URLSpan
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.LinearLayout.HORIZONTAL
import android.widget.LinearLayout.LayoutParams
import android.widget.LinearLayout.VERTICAL
import android.widget.TextView
import android.widget.Toast
import androidx.core.text.HtmlCompat
import org.jsoup.Jsoup
import java.security.MessageDigest
import android.content.res.ColorStateList
import android.widget.ProgressBar
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap
import java.time.LocalDate
import java.time.temporal.ChronoUnit

/**
 * Tiedotteiden lukukortti, kaikkien tiedotteiden listakortti ja tiedotekohtainen piilotus.
 */
internal object NativeBulletinsSheet {

    private const val PREF_LAST_SEEN_BULLETIN = "last_seen_bulletin_fp"
    private const val PREF_HIDDEN_BULLETINS = "hidden_bulletin_fps"
    private val WHITESPACE_REGEX = ShiftDomainUtils.MULTI_SPACE_REGEX
    private val hiddenLock = Any()

    private const val MAX_BULLETIN_CACHE_SIZE = 64
    private val previewCache = ConcurrentHashMap<String, String>()
    private val fingerprintCache = ConcurrentHashMap<String, String>()

    @Volatile
    private var demoSeenFingerprint: String = ""
    private val demoHiddenFingerprints = HashSet<String>()

    private class SafeUrlSpan(private val resolvedUrl: String) : URLSpan(resolvedUrl) {
        override fun onClick(widget: View) {
            val lower = resolvedUrl.lowercase()
            if (!lower.startsWith("http://") &&
                !lower.startsWith("https://") &&
                !lower.startsWith("mailto:")
            ) {
                return
            }
            try {
                val intent = Intent(Intent.ACTION_VIEW, Uri.parse(resolvedUrl)).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                widget.context.startActivity(intent)
            } catch (_: Exception) {
            }
        }
    }

    fun bulletinFingerprint(item: BulletinItem): String {
        val cacheKey = "${item.dateText}\u0000${item.title}\u0000${item.htmlBody}"
        fingerprintCache[cacheKey]?.let { return it }
        val d = item.dateText.trim()
        val t = item.title.trim()
        val b = formatBulletinPreview(item.htmlBody)
        if (d.isEmpty() && t.isEmpty() && b.isEmpty()) return ""
        val computed = try {
            val digest = MessageDigest.getInstance("SHA-256")
                .digest("$d\n$t\n$b".toByteArray(Charsets.UTF_8))
            val sb = StringBuilder(19).append("v2:")
            for (i in 0 until 8) {
                val v = digest[i].toInt() and 0xFF
                sb.append("0123456789abcdef"[v ushr 4])
                sb.append("0123456789abcdef"[v and 0x0F])
            }
            sb.toString()
        } catch (_: Exception) {
            "$d|$t|${b.hashCode()}"
        }
        if (fingerprintCache.size >= MAX_BULLETIN_CACHE_SIZE) {
            fingerprintCache.clear()
        }
        fingerprintCache[cacheKey] = computed
        return computed
    }

    private fun getHiddenFingerprints(context: Context): Set<String> {
        if (DemoModeHelper.isDemoEnabled(context)) {
            return synchronized(hiddenLock) { demoHiddenFingerprints.toSet() }
        }
        return synchronized(hiddenLock) {
            context.applicationContext
                .numeronPrefs()
                .getStringSet(PREF_HIDDEN_BULLETINS, null)
                ?.toSet()
                .orEmpty()
        }
    }

    fun filterVisibleBulletins(context: Context, items: List<BulletinItem>): List<BulletinItem> {
        if (items.isEmpty()) return emptyList()
        val hidden = getHiddenFingerprints(context)
        if (hidden.isEmpty()) return items
        return items.filterNot { item ->
            val fp = bulletinFingerprint(item)
            fp.isNotEmpty() && fp in hidden
        }
    }

    fun hideBulletin(context: Context, item: BulletinItem) {
        val fp = bulletinFingerprint(item)
        if (fp.isEmpty()) return
        if (DemoModeHelper.isDemoEnabled(context)) {
            synchronized(hiddenLock) {
                demoHiddenFingerprints.add(fp)
            }
            return
        }
        synchronized(hiddenLock) {
            val prefs = context.applicationContext.numeronPrefs()
            val updated = HashSet<String>(prefs.getStringSet(PREF_HIDDEN_BULLETINS, null).orEmpty())
            if (updated.add(fp)) {
                prefs.edit().putStringSet(PREF_HIDDEN_BULLETINS, updated).apply()
            }
        }
    }

    fun isBulletinHidden(context: Context, item: BulletinItem): Boolean {
        val hidden = getHiddenFingerprints(context)
        if (hidden.isEmpty()) return false
        val fp = bulletinFingerprint(item)
        return fp.isNotEmpty() && fp in hidden
    }

    fun countHiddenBulletins(context: Context, items: List<BulletinItem>): Int {
        if (items.isEmpty()) return 0
        val hidden = getHiddenFingerprints(context)
        if (hidden.isEmpty()) return 0
        var count = 0
        for (item in items) {
            val fp = bulletinFingerprint(item)
            if (fp.isNotEmpty() && fp in hidden) {
                count++
            }
        }
        return count
    }

    fun unhideBulletin(context: Context, item: BulletinItem): Boolean {
        val fp = bulletinFingerprint(item)
        if (fp.isEmpty()) return false
        if (DemoModeHelper.isDemoEnabled(context)) {
            return synchronized(hiddenLock) {
                demoHiddenFingerprints.remove(fp)
            }
        }
        return synchronized(hiddenLock) {
            val prefs = context.applicationContext.numeronPrefs()
            val current = prefs.getStringSet(PREF_HIDDEN_BULLETINS, null) ?: return@synchronized false
            val updated = HashSet<String>(current)
            val removed = updated.remove(fp)
            if (removed) {
                val editor = prefs.edit()
                if (updated.isEmpty()) {
                    editor.remove(PREF_HIDDEN_BULLETINS)
                } else {
                    editor.putStringSet(PREF_HIDDEN_BULLETINS, updated)
                }
                editor.apply()
            }
            removed
        }
    }

    fun unhideAllBulletins(context: Context): Boolean {
        if (DemoModeHelper.isDemoEnabled(context)) {
            return synchronized(hiddenLock) {
                val hadAny = demoHiddenFingerprints.isNotEmpty()
                demoHiddenFingerprints.clear()
                hadAny
            }
        }
        return synchronized(hiddenLock) {
            val prefs = context.applicationContext.numeronPrefs()
            val current = prefs.getStringSet(PREF_HIDDEN_BULLETINS, null)
            val hadAny = !current.isNullOrEmpty()
            if (hadAny) {
                prefs.edit().remove(PREF_HIDDEN_BULLETINS).apply()
            }
            hadAny
        }
    }

    /**
     * Poistaa piilotuslistalta ne tiedotteet, joita ei enää ole verkkosivulla.
     * Kutsutaan vain onnistuneen verkkohaun jälkeen.
     */
    fun pruneHiddenBulletins(context: Context, liveItems: List<BulletinItem>) {
        if (DemoModeHelper.isDemoEnabled(context)) return
        val activeFps = HashSet<String>(liveItems.size)
        for (item in liveItems) {
            val fp = bulletinFingerprint(item)
            if (fp.isNotEmpty()) activeFps.add(fp)
        }
        synchronized(hiddenLock) {
            val prefs = context.applicationContext.numeronPrefs()
            val current = prefs.getStringSet(PREF_HIDDEN_BULLETINS, null) ?: return
            if (current.isEmpty()) return
            val retained = HashSet<String>()
            for (fp in current) {
                if (fp in activeFps) {
                    retained.add(fp)
                }
            }
            if (retained.size != current.size) {
                val editor = prefs.edit()
                if (retained.isEmpty()) {
                    editor.remove(PREF_HIDDEN_BULLETINS)
                } else {
                    editor.putStringSet(PREF_HIDDEN_BULLETINS, retained)
                }
                editor.apply()
            }
        }
    }

    fun clearDemoState() {
        demoSeenFingerprint = ""
        synchronized(hiddenLock) {
            demoHiddenFingerprints.clear()
        }
    }

    fun isLatestBulletinUnread(context: Context, item: BulletinItem): Boolean {
        val fp = bulletinFingerprint(item)
        if (fp.isEmpty()) return false
        val seen = if (DemoModeHelper.isDemoEnabled(context)) {
            demoSeenFingerprint
        } else {
            context.numeronPrefs()
                .getString(PREF_LAST_SEEN_BULLETIN, "")
                .orEmpty()
        }
        return seen != fp
    }

    fun markBulletinSeen(context: Context, item: BulletinItem) {
        val fp = bulletinFingerprint(item)
        if (fp.isEmpty()) return
        if (DemoModeHelper.isDemoEnabled(context)) {
            demoSeenFingerprint = fp
        } else {
            context.numeronPrefs()
                .edit()
                .putString(PREF_LAST_SEEN_BULLETIN, fp)
                .apply()
        }
    }

    fun formatBulletinPreview(rawHtml: String): String {
        if (rawHtml.isBlank()) return ""
        previewCache[rawHtml]?.let { return it }
        val formatted = try {
            Jsoup.parseBodyFragment(rawHtml)
                .text()
                .replace(WHITESPACE_REGEX, " ")
                .trim()
        } catch (_: Exception) {
            rawHtml.replace(WHITESPACE_REGEX, " ").trim()
        }
        if (previewCache.size >= MAX_BULLETIN_CACHE_SIZE) {
            previewCache.clear()
        }
        previewCache[rawHtml] = formatted
        return formatted
    }

    private fun sanitizeBulletinHtml(rawHtml: String): String {
        if (rawHtml.isBlank()) return ""
        return try {
            val doc = Jsoup.parseBodyFragment(rawHtml)
            doc.select("script, style, iframe, object, embed, form, input").remove()
            doc.body().html()
        } catch (_: Exception) {
            rawHtml
        }
    }

    private fun resolveBulletinLink(baseUrl: String, rawHref: String): String {
        val href = rawHref.trim()
        if (href.isEmpty() || href == "#" || href.startsWith("javascript:", ignoreCase = true)) {
            return ""
        }
        if (href.startsWith("http://", ignoreCase = true) ||
            href.startsWith("https://", ignoreCase = true) ||
            href.startsWith("mailto:", ignoreCase = true)
        ) {
            return href
        }
        if (baseUrl.isBlank()) return ""
        val cleanBase = baseUrl.trimEnd('/')
        return if (href.startsWith("/")) "$cleanBase$href" else "$cleanBase/$href"
    }

    private fun formatBulletinSpanned(context: Context, rawHtml: String): CharSequence {
        val cleanHtml = sanitizeBulletinHtml(rawHtml)
        if (cleanHtml.isBlank()) return ""
        val rawSpanned = HtmlCompat.fromHtml(cleanHtml, HtmlCompat.FROM_HTML_MODE_LEGACY)
        val builder = SpannableStringBuilder(rawSpanned)

        var start = 0
        while (start < builder.length && Character.isWhitespace(builder[start])) {
            start++
        }
        var end = builder.length
        while (end > start && Character.isWhitespace(builder[end - 1])) {
            end--
        }
        val trimmed = SpannableStringBuilder(builder.subSequence(start, end))

        val baseUrl = UrlNormalizer.getSavedBaseUrl(context)
        val urlSpans = trimmed.getSpans(0, trimmed.length, URLSpan::class.java)
        for (span in urlSpans) {
            val s = trimmed.getSpanStart(span)
            val e = trimmed.getSpanEnd(span)
            val flags = trimmed.getSpanFlags(span)
            trimmed.removeSpan(span)
            val resolved = resolveBulletinLink(baseUrl, span.url.orEmpty())
            if (resolved.isNotEmpty() && s >= 0 && e > s) {
                trimmed.setSpan(SafeUrlSpan(resolved), s, e, flags or Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            }
        }
        return trimmed
    }

    fun showBulletinDetailSheet(
        context: Context,
        item: BulletinItem,
        onDismissReturn: (() -> Unit)? = null,
        onSeenChanged: (() -> Unit)? = null,
        onOpenCalendarDate: ((LocalDate) -> Unit)? = null
    ) {
        val dp = { v: Int -> UiStyleHelper.dp(context, v) }
        val accentHex = UiStyleHelper.accentHex(context)
        val accentColor = UiStyleHelper.parseColorCached(accentHex)
        val parsedDeadline = ShiftDomainUtils.parseRequestDeadlineFromBulletin(item)
        val today = LocalDate.now()
        val activeDeadline = parsedDeadline?.takeIf { !today.isAfter(it.deadlineDate) }
        val deadlineDaysLeft = activeDeadline?.let { ChronoUnit.DAYS.between(today, it.deadlineDate) }
        val isUrgentDeadline = deadlineDaysLeft != null && deadlineDaysLeft <= 3L
        val sheetAccentHex = if (isUrgentDeadline) UiStyleHelper.warningIconHex(context) else accentHex
        val sheetAccentColor = UiStyleHelper.parseColorCached(sheetAccentHex)
        val strongColor = UiStyleHelper.parseColorCached(UiStyleHelper.textStrongHex(context))
        val primaryColor = UiStyleHelper.parseColorCached(UiStyleHelper.textPrimaryHex(context))
        val secondaryColor = UiStyleHelper.parseColorCached(UiStyleHelper.textSecondaryHex(context))
        val mutedColor = UiStyleHelper.parseColorCached(UiStyleHelper.textMutedHex(context))
        val cardAltHex = UiStyleHelper.cardAltHex(context)
        val btnBgHex = UiStyleHelper.headerCellHex(context)
        val (negBg, negBd, negFg) = UiStyleHelper.negativeColors(context)

        markBulletinSeen(context, item)
        onSeenChanged?.invoke()

        val root = LinearLayout(context).apply {
            orientation = VERTICAL
            setPadding(dp(20), dp(4), dp(20), dp(8))
        }

        val topRow = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        topRow.addView(
            TextView(context).apply {
                text = DemoModeHelper.str(context, R.string.ui_7853113a)
                setTextColor(sheetAccentColor)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                setTypeface(typeface, Typeface.BOLD)
                letterSpacing = 0.08f
            },
            LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f)
        )
        if (item.dateText.isNotBlank()) {
            topRow.addView(
                TextView(context).apply {
                    text = item.dateText
                    setTextColor(mutedColor)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                    UiStyleHelper.applyTabularNums(this)
                }
            )
        }
        root.addView(topRow, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

        root.addView(
            TextView(context).apply {
                text = item.title.ifBlank { DemoModeHelper.str(context, R.string.ui_37bb6ee3) }
                setTextColor(strongColor)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 18f)
                setTypeface(typeface, Typeface.BOLD)
                setPadding(0, dp(6), 0, dp(14))
            },
            LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT)
        )

        if (activeDeadline != null && deadlineDaysLeft != null) {
            val dlDateStr = activeDeadline.deadlineDate.format(ShiftDomainUtils.FMT_DATE_SINGLE)
            val dlText = if (deadlineDaysLeft == 0L) {
                DemoModeHelper.str(context, R.string.req_deadline_today, dlDateStr)
            } else {
                DemoModeHelper.str(context, R.string.req_deadline_days_left, dlDateStr, deadlineDaysLeft)
            }
            val (dlBgHex, dlBdHex, dlFgHex) = if (isUrgentDeadline) {
                UiStyleHelper.warningColors(context)
            } else {
                UiStyleHelper.infoColors(context)
            }
            val dlPill = TextView(context).apply {
                text = dlText
                setTextColor(UiStyleHelper.parseColorCached(dlFgHex))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                setTypeface(typeface, Typeface.BOLD)
                background = UiStyleHelper.hairlineBg(context, dlBgHex, 10f, dlBdHex)
                setPadding(dp(12), dp(7), dp(12), dp(7))
                UiStyleHelper.applyTabularNums(this)
            }
            root.addView(
                dlPill,
                LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply {
                    bottomMargin = dp(12)
                }
            )
        }

        val syncCalEnabled = !DemoModeHelper.isDemoEnabled(context) &&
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
                        val stampView = (context as? MainActivity)?.ensureNativeStampViewForRequest()
                        if (stampView != null) {
                            stampView.openRequestFormSheetInternal(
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
        val bodySpanned = formatBulletinSpanned(context, item.htmlBody)
        val bodyCard = LinearLayout(context).apply {
            orientation = VERTICAL
            background = UiStyleHelper.hairlineBg(context, cardAltHex, 14f)
            setPadding(dp(14), dp(12), dp(14), dp(12))
        }
        bodyCard.addView(
            TextView(context).apply {
                text = if (bodySpanned.isNotEmpty()) {
                    bodySpanned
                } else {
                    DemoModeHelper.str(context, R.string.ui_69895af6)
                }
                setTextColor(if (bodySpanned.isNotEmpty()) primaryColor else mutedColor)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                setLineSpacing(0f, 1.28f)
                setLinkTextColor(accentColor)
                movementMethod = LinkMovementMethod.getInstance()
                setTextIsSelectable(true)
            },
            LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT)
        )
        root.addView(
            bodyCard,
            LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(14)
            }
        )

        val dialog = UiStyleHelper.createBottomSheetDialog(context, root, accentHex = sheetAccentHex)
        var navigatingToCalendar = false
        val returnOnDismiss = (onDismissReturn != null)
        val syncCalEnabled = !DemoModeHelper.isDemoEnabled(context) &&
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

        dialog.setOnDismissListener {
            if (returnOnDismiss && !navigatingToCalendar) {
                onDismissReturn?.invoke()
            }
        }

        if (parsedDeadline != null && onOpenCalendarDate != null) {
            val btnOpenCal = Button(context).apply {
                text = DemoModeHelper.str(context, R.string.bulletin_open_period_in_calendar)
                isAllCaps = false
                setTextColor(Color.WHITE)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                setTypeface(typeface, Typeface.BOLD)
                background = UiStyleHelper.rippleGradientRoundedBg(context, "#2090D8", "#1675B5", 12f)
                setOnClickListener {
                    UiStyleHelper.performTickHaptic(it)
                    navigatingToCalendar = true
                    dialog.dismiss()
                    onOpenCalendarDate.invoke(parsedDeadline.periodStart)
                }
            }
            root.addView(
                btnOpenCal,
                LayoutParams(LayoutParams.MATCH_PARENT, dp(44)).apply {
                    bottomMargin = dp(10)
                }
            )
        }

        val actionRow = LinearLayout(context).apply {
            orientation = HORIZONTAL
        }
        val isHiddenNow = isBulletinHidden(context, item)
        val (posBg, posBd, posFg) = UiStyleHelper.positiveColors(context)
        val btnHide = Button(context).apply {
            isAllCaps = false
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            setTypeface(typeface, Typeface.BOLD)
            if (isHiddenNow) {
                text = DemoModeHelper.str(context, R.string.bulletins_restore_to_home)
                setTextColor(UiStyleHelper.parseColorCached(posFg))
                background = UiStyleHelper.rippleHairlineBg(context, posBg, 12f, strokeHex = posBd)
                setOnClickListener {
                    UiStyleHelper.performTickHaptic(it)
                    unhideBulletin(context, item)
                    onSeenChanged?.invoke()
                    Toast.makeText(
                        context,
                        DemoModeHelper.str(context, R.string.bulletins_restored_toast),
                        Toast.LENGTH_SHORT
                    ).show()
                    dialog.dismiss()
                }
            } else {
                text = DemoModeHelper.str(context, R.string.ui_44ffe2dc)
                setTextColor(UiStyleHelper.parseColorCached(negFg))
                background = UiStyleHelper.rippleHairlineBg(context, negBg, 12f, "#33F87171", negBd)
                setOnClickListener {
                    UiStyleHelper.performTickHaptic(it)
                    hideBulletin(context, item)
                    onSeenChanged?.invoke()
                    Toast.makeText(
                        context,
                        DemoModeHelper.str(context, R.string.ui_4ecdda68),
                        Toast.LENGTH_SHORT
                    ).show()
                    dialog.dismiss()
                }
            }
        }
        val btnClose = Button(context).apply {
            text = if (onDismissReturn != null) {
                DemoModeHelper.str(context, R.string.ui_c4eb4e56)
            } else {
                DemoModeHelper.str(context, R.string.ui_a4b30410)
            }
            isAllCaps = false
            setTextColor(secondaryColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            setTypeface(typeface, Typeface.BOLD)
            background = UiStyleHelper.rippleHairlineBg(context, btnBgHex, 12f)
            setOnClickListener {
                UiStyleHelper.performTickHaptic(it)
                dialog.dismiss()
            }
        }
        actionRow.addView(btnHide, LayoutParams(0, dp(44), 1f).apply { marginEnd = dp(8) })
        actionRow.addView(btnClose, LayoutParams(0, dp(44), 1.35f))
        root.addView(actionRow, LayoutParams(LayoutParams.MATCH_PARENT, dp(44)))

        dialog.show()
    }

    fun showAllBulletinsSheet(
        context: Context,
        items: List<BulletinItem>,
        onSeenChanged: (() -> Unit)? = null,
        onOpenCalendarDate: ((LocalDate) -> Unit)? = null
    ) {
        val initialVisible = filterVisibleBulletins(context, items)
        if (initialVisible.isEmpty()) return

        val dp = { v: Int -> UiStyleHelper.dp(context, v) }
        val accentHex = UiStyleHelper.accentHex(context)
        val accentColor = UiStyleHelper.parseColorCached(accentHex)
        val strongColor = UiStyleHelper.parseColorCached(UiStyleHelper.textStrongHex(context))
        val secondaryColor = UiStyleHelper.parseColorCached(UiStyleHelper.textSecondaryHex(context))
        val mutedHex = UiStyleHelper.textMutedHex(context)
        val mutedColor = UiStyleHelper.parseColorCached(mutedHex)
        val cardAltHex = UiStyleHelper.cardAltHex(context)
        val btnBgHex = UiStyleHelper.headerCellHex(context)

        val root = LinearLayout(context).apply {
            orientation = VERTICAL
            setPadding(dp(20), dp(4), dp(20), dp(8))
        }

        val headerTv = TextView(context).apply {
            setTextColor(accentColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            setTypeface(typeface, Typeface.BOLD)
            letterSpacing = 0.08f
            setPadding(0, 0, 0, dp(10))
        }
        root.addView(headerTv, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

        val listHost = LinearLayout(context).apply {
            orientation = VERTICAL
        }
        root.addView(listHost, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

        val dialog = UiStyleHelper.createBottomSheetDialog(context, root, accentHex = accentHex)

        fun renderList() {
            val visible = filterVisibleBulletins(context, items)
            if (visible.isEmpty()) {
                if (dialog.isShowing) dialog.dismiss()
                return
            }
            headerTv.text = DemoModeHelper.str(context, R.string.bulletins_header_count, visible.size)
            listHost.removeAllViews()

            for (i in visible.indices) {
                val item = visible[i]
                val preview = formatBulletinPreview(item.htmlBody)
                val row = LinearLayout(context).apply {
                    orientation = HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    background = UiStyleHelper.rippleHairlineBg(context, cardAltHex, 12f)
                    setPadding(dp(14), dp(11), dp(6), dp(11))
                    setOnClickListener {
                        UiStyleHelper.performTickHaptic(it)
                        dialog.dismiss()
                        showBulletinDetailSheet(
                            context = context,
                            item = item,
                            onDismissReturn = { showAllBulletinsSheet(context, items, onSeenChanged, onOpenCalendarDate) },
                            onSeenChanged = onSeenChanged,
                            onOpenCalendarDate = onOpenCalendarDate
                        )
                    }
                }

                val textCol = LinearLayout(context).apply {
                    orientation = VERTICAL
                }
                textCol.addView(
                    TextView(context).apply {
                        text = item.title.ifBlank { DemoModeHelper.str(context, R.string.ui_37bb6ee3) }
                        setTextColor(strongColor)
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f)
                        setTypeface(typeface, Typeface.BOLD)
                        maxLines = 2
                        ellipsize = TextUtils.TruncateAt.END
                    },
                    LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT)
                )
                if (item.dateText.isNotBlank()) {
                    textCol.addView(
                        TextView(context).apply {
                            text = item.dateText
                            setTextColor(mutedColor)
                            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                            setPadding(0, dp(2), 0, 0)
                            UiStyleHelper.applyTabularNums(this)
                        },
                        LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT)
                    )
                }
                if (preview.isNotEmpty()) {
                    textCol.addView(
                        TextView(context).apply {
                            text = preview
                            setTextColor(secondaryColor)
                            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                            maxLines = 2
                            ellipsize = TextUtils.TruncateAt.END
                            setPadding(0, dp(4), 0, 0)
                        },
                        LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT)
                    )
                }

                row.addView(textCol, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
                row.addView(
                    ImageView(context).apply {
                        setImageDrawable(UiStyleHelper.tintedIconDrawable(context, R.drawable.ic_chevron_small, mutedHex))
                        scaleType = ImageView.ScaleType.CENTER_INSIDE
                    },
                    LayoutParams(dp(18), dp(18)).apply {
                        marginStart = dp(6)
                    }
                )
                row.addView(
                    ImageButton(context).apply {
                        setImageDrawable(UiStyleHelper.tintedIconDrawable(context, R.drawable.ic_nav_close, mutedHex, 15))
                        background = UiStyleHelper.rippleTransparentBg(context, 99f)
                        scaleType = ImageView.ScaleType.CENTER_INSIDE
                        contentDescription = DemoModeHelper.str(context, R.string.ui_d6f3ec95)
                        setOnClickListener {
                            UiStyleHelper.performTickHaptic(it)
                            hideBulletin(context, item)
                            onSeenChanged?.invoke()
                            Toast.makeText(
                                context,
                                DemoModeHelper.str(context, R.string.ui_4ecdda68),
                                Toast.LENGTH_SHORT
                            ).show()
                            renderList()
                        }
                    },
                    LayoutParams(dp(34), dp(34)).apply {
                        marginStart = dp(4)
                    }
                )

                listHost.addView(
                    row,
                    LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                        bottomMargin = if (i < visible.lastIndex) dp(8) else dp(12)
                    }
                )
            }
        }

        renderList()

        val btnClose = Button(context).apply {
            text = DemoModeHelper.str(context, R.string.ui_a4b30410)
            isAllCaps = false
            setTextColor(secondaryColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            setTypeface(typeface, Typeface.BOLD)
            background = UiStyleHelper.rippleHairlineBg(context, btnBgHex, 12f)
            setOnClickListener {
                UiStyleHelper.performTickHaptic(it)
                dialog.dismiss()
            }
        }
        root.addView(btnClose, LayoutParams(LayoutParams.MATCH_PARENT, dp(44)))

        dialog.show()
    }

    fun showManageBulletinsSheet(
        context: Context,
        onBulletinsChanged: (() -> Unit)? = null
    ) {
        val dp = { v: Int -> UiStyleHelper.dp(context, v) }
        val accentHex = UiStyleHelper.accentHex(context)
        val accentColor = UiStyleHelper.parseColorCached(accentHex)
        val strongColor = UiStyleHelper.parseColorCached(UiStyleHelper.textStrongHex(context))
        val secondaryColor = UiStyleHelper.parseColorCached(UiStyleHelper.textSecondaryHex(context))
        val mutedHex = UiStyleHelper.textMutedHex(context)
        val mutedColor = UiStyleHelper.parseColorCached(mutedHex)
        val cardAltHex = UiStyleHelper.cardAltHex(context)
        val btnBgHex = UiStyleHelper.headerCellHex(context)
        val (posBg, posBd, posFg) = UiStyleHelper.positiveColors(context)
        val (warnBg, warnBd, warnFg) = UiStyleHelper.warningColors(context)
        val (infoBg, infoBd, infoFg) = UiStyleHelper.infoColors(context)
        val (negBg, negBd, negFg) = UiStyleHelper.negativeColors(context)
        val posFgColor = UiStyleHelper.parseColorCached(posFg)
        val warnFgColor = UiStyleHelper.parseColorCached(warnFg)
        val infoFgColor = UiStyleHelper.parseColorCached(infoFg)
        val negFgColor = UiStyleHelper.parseColorCached(negFg)

        val root = LinearLayout(context).apply {
            orientation = VERTICAL
            setPadding(dp(20), dp(4), dp(20), dp(8))
        }

        val headerRow = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        headerRow.addView(
            TextView(context).apply {
                text = DemoModeHelper.str(context, R.string.bulletins_section_title)
                setTextColor(strongColor)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 18.5f)
                setTypeface(typeface, Typeface.BOLD)
            },
            LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f)
        )

        val btnRefresh = ImageButton(context).apply {
            setImageDrawable(UiStyleHelper.tintedIconDrawable(context, R.drawable.ic_refresh, accentHex, 18))
            background = UiStyleHelper.rippleHairlineBg(context, btnBgHex, 99f)
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            contentDescription = DemoModeHelper.str(context, R.string.bulletins_refresh_desc)
        }
        headerRow.addView(btnRefresh, LayoutParams(dp(38), dp(38)).apply { marginStart = dp(8) })
        root.addView(headerRow, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

        val statusRow = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(6), 0, dp(10))
        }
        val statusSpinner = ProgressBar(context).apply {
            isIndeterminate = true
            indeterminateTintList = ColorStateList.valueOf(accentColor)
            visibility = View.GONE
        }
        statusRow.addView(statusSpinner, LayoutParams(dp(15), dp(15)).apply { marginEnd = dp(8) })
        val statusTv = TextView(context).apply {
            setTextColor(mutedColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            UiStyleHelper.applyTabularNums(this)
        }
        statusRow.addView(statusTv, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
        root.addView(statusRow, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

        val listHost = LinearLayout(context).apply {
            orientation = VERTICAL
        }
        root.addView(listHost, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

        val btnRestoreAll = Button(context).apply {
            isAllCaps = false
            setTextColor(infoFgColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            setTypeface(typeface, Typeface.BOLD)
            background = UiStyleHelper.rippleHairlineBg(context, infoBg, 12f, strokeHex = infoBd)
            visibility = View.GONE
        }
        root.addView(
            btnRestoreAll,
            LayoutParams(LayoutParams.MATCH_PARENT, dp(44)).apply { bottomMargin = dp(8) }
        )

        val btnClose = Button(context).apply {
            text = DemoModeHelper.str(context, R.string.ui_a4b30410)
            isAllCaps = false
            setTextColor(secondaryColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            setTypeface(typeface, Typeface.BOLD)
            background = UiStyleHelper.rippleHairlineBg(context, btnBgHex, 12f)
        }
        root.addView(btnClose, LayoutParams(LayoutParams.MATCH_PARENT, dp(44)))

        val dialog = UiStyleHelper.createBottomSheetDialog(context, root, accentHex = accentHex)
        val sheetScope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
        var fetchJob: Job? = null
        dialog.setOnDismissListener {
            fetchJob?.cancel()
            fetchJob = null
            sheetScope.cancel()
        }
        btnClose.setOnClickListener {
            UiStyleHelper.performTickHaptic(it)
            dialog.dismiss()
        }

        var currentItems: List<BulletinItem> = emptyList()
        var isFetching = false
        var fetchErrorText: String? = null

        fun renderList() {
            if (!dialog.isShowing) return
            listHost.removeAllViews()
            statusSpinner.visibility = if (isFetching) View.VISIBLE else View.GONE
            btnRefresh.isEnabled = !isFetching
            btnRefresh.alpha = if (isFetching) 0.45f else 1f

            val hiddenCount = countHiddenBulletins(context, currentItems)
            val visibleCount = (currentItems.size - hiddenCount).coerceAtLeast(0)

            val showStatusRow = isFetching || currentItems.isNotEmpty()
            statusRow.visibility = if (showStatusRow) View.VISIBLE else View.GONE
            if (showStatusRow) {
                statusTv.text = when {
                    isFetching && currentItems.isEmpty() -> DemoModeHelper.str(context, R.string.bulletins_loading)
                    isFetching -> DemoModeHelper.str(context, R.string.bulletins_updating)
                    fetchErrorText != null -> fetchErrorText
                    hiddenCount > 0 -> DemoModeHelper.str(context, R.string.bulletins_summary_counts, visibleCount, hiddenCount)
                    else -> DemoModeHelper.str(context, R.string.bulletins_summary_all_home, visibleCount)
                }
                statusTv.setTextColor(mutedColor)
            }

            if (hiddenCount > 0) {
                btnRestoreAll.text = DemoModeHelper.str(context, R.string.bulletins_restore_all, hiddenCount)
                btnRestoreAll.visibility = View.VISIBLE
            } else {
                btnRestoreAll.visibility = View.GONE
            }

            if (currentItems.isEmpty()) {
                if (isFetching) {
                    return
                } else if (fetchErrorText != null) {
                    listHost.addView(
                        TextView(context).apply {
                            text = fetchErrorText
                            setTextColor(negFgColor)
                            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
                            setTypeface(typeface, Typeface.BOLD)
                            background = UiStyleHelper.hairlineBg(context, negBg, 12f, negBd)
                            setPadding(dp(14), dp(12), dp(14), dp(12))
                        },
                        LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                            topMargin = dp(10)
                            bottomMargin = dp(12)
                        }
                    )
                } else {
                    listHost.addView(
                        TextView(context).apply {
                            text = DemoModeHelper.str(context, R.string.bulletins_empty)
                            setTextColor(mutedColor)
                            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
                            background = UiStyleHelper.hairlineBg(context, cardAltHex, 12f)
                            setPadding(dp(14), dp(12), dp(14), dp(12))
                        },
                        LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                            topMargin = dp(10)
                            bottomMargin = dp(12)
                        }
                    )
                }
                return
            }

            for (i in currentItems.indices) {
                val item = currentItems[i]
                val isHidden = isBulletinHidden(context, item)
                val preview = formatBulletinPreview(item.htmlBody)

                val row = LinearLayout(context).apply {
                    orientation = HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    background = UiStyleHelper.rippleHairlineBg(context, cardAltHex, 12f)
                    setPadding(dp(13), dp(11), dp(8), dp(11))
                    setOnClickListener {
                        UiStyleHelper.performTickHaptic(it)
                        showBulletinDetailSheet(
                            context = context,
                            item = item,
                            onDismissReturn = null,
                            onSeenChanged = {
                                onBulletinsChanged?.invoke()
                                renderList()
                            }
                        )
                    }
                }

                val textCol = LinearLayout(context).apply {
                    orientation = VERTICAL
                }
                textCol.addView(
                    TextView(context).apply {
                        text = item.title.ifBlank { DemoModeHelper.str(context, R.string.ui_37bb6ee3) }
                        setTextColor(if (isHidden) secondaryColor else strongColor)
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f)
                        setTypeface(typeface, Typeface.BOLD)
                        maxLines = 2
                        ellipsize = TextUtils.TruncateAt.END
                    },
                    LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT)
                )

                val metaRow = LinearLayout(context).apply {
                    orientation = HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(0, dp(4), 0, 0)
                }
                val badgeTv = TextView(context).apply {
                    text = if (isHidden) {
                        DemoModeHelper.str(context, R.string.bulletins_status_hidden)
                    } else {
                        DemoModeHelper.str(context, R.string.bulletins_status_home)
                    }
                    setTextColor(if (isHidden) warnFgColor else posFgColor)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
                    setTypeface(typeface, Typeface.BOLD)
                    background = UiStyleHelper.hairlineBg(
                        context,
                        if (isHidden) warnBg else posBg,
                        99f,
                        if (isHidden) warnBd else posBd
                    )
                    setPadding(dp(7), dp(2), dp(7), dp(2))
                }
                metaRow.addView(badgeTv, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT))
                if (item.dateText.isNotBlank()) {
                    metaRow.addView(
                        TextView(context).apply {
                            text = item.dateText
                            setTextColor(mutedColor)
                            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                            setPadding(dp(8), 0, 0, 0)
                            UiStyleHelper.applyTabularNums(this)
                        },
                        LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT)
                    )
                }
                textCol.addView(metaRow, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

                if (preview.isNotEmpty()) {
                    textCol.addView(
                        TextView(context).apply {
                            text = preview
                            setTextColor(if (isHidden) mutedColor else secondaryColor)
                            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                            maxLines = 2
                            ellipsize = TextUtils.TruncateAt.END
                            setPadding(0, dp(4), 0, 0)
                        },
                        LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT)
                    )
                }

                row.addView(textCol, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))

                if (isHidden) {
                    val btnRestore = Button(context).apply {
                        text = DemoModeHelper.str(context, R.string.bulletins_restore_short)
                        isAllCaps = false
                        setTextColor(posFgColor)
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                        setTypeface(typeface, Typeface.BOLD)
                        background = UiStyleHelper.rippleHairlineBg(context, posBg, 10f, strokeHex = posBd)
                        setPadding(dp(10), dp(4), dp(10), dp(4))
                        minWidth = 0
                        minimumWidth = 0
                        minHeight = 0
                        minimumHeight = dp(32)
                        setOnClickListener {
                            UiStyleHelper.performTickHaptic(it)
                            unhideBulletin(context, item)
                            onBulletinsChanged?.invoke()
                            Toast.makeText(
                                context,
                                DemoModeHelper.str(context, R.string.bulletins_restored_toast),
                                Toast.LENGTH_SHORT
                            ).show()
                            renderList()
                        }
                    }
                    row.addView(
                        btnRestore,
                        LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply {
                            marginStart = dp(8)
                        }
                    )
                } else {
                    row.addView(
                        ImageView(context).apply {
                            setImageDrawable(UiStyleHelper.tintedIconDrawable(context, R.drawable.ic_chevron_small, mutedHex))
                            scaleType = ImageView.ScaleType.CENTER_INSIDE
                        },
                        LayoutParams(dp(16), dp(16)).apply { marginStart = dp(6) }
                    )
                    row.addView(
                        ImageButton(context).apply {
                            setImageDrawable(UiStyleHelper.tintedIconDrawable(context, R.drawable.ic_nav_close, mutedHex, 15))
                            background = UiStyleHelper.rippleTransparentBg(context, 99f)
                            scaleType = ImageView.ScaleType.CENTER_INSIDE
                            contentDescription = DemoModeHelper.str(context, R.string.ui_d6f3ec95)
                            setOnClickListener {
                                UiStyleHelper.performTickHaptic(it)
                                hideBulletin(context, item)
                                onBulletinsChanged?.invoke()
                                Toast.makeText(
                                    context,
                                    DemoModeHelper.str(context, R.string.ui_4ecdda68),
                                    Toast.LENGTH_SHORT
                                ).show()
                                renderList()
                            }
                        },
                        LayoutParams(dp(34), dp(34)).apply { marginStart = dp(2) }
                    )
                }

                listHost.addView(
                    row,
                    LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                        bottomMargin = if (i < currentItems.lastIndex) dp(8) else dp(12)
                    }
                )
            }
        }

        fun loadBulletins(forceNetwork: Boolean) {
            fetchJob?.cancel()
            fetchErrorText = null
            if (DemoModeHelper.isDemoEnabled(context)) {
                currentItems = DemoModeHelper.generateDemoBulletins(context)
                isFetching = false
                renderList()
                return
            }
            if (UrlNormalizer.getSavedBaseUrl(context).isBlank()) {
                currentItems = emptyList()
                isFetching = false
                fetchErrorText = DemoModeHelper.str(context, R.string.ui_59bcb5b4)
                renderList()
                return
            }
            isFetching = true
            renderList()
            fetchJob = sheetScope.launch {
                if (!forceNetwork && currentItems.isEmpty()) {
                    val cached = withContext(Dispatchers.IO) {
                        NumeronCacheStore.loadCachedBulletins(context)
                    }
                    if (!dialog.isShowing) return@launch
                    if (!cached.isNullOrEmpty()) {
                        currentItems = cached
                        renderList()
                    }
                }
                val fetched = try {
                    NumeronBulletinsApi.fetchBulletins(context)
                } catch (_: Exception) {
                    null
                }
                if (!dialog.isShowing) return@launch
                isFetching = false
                if (fetched != null) {
                    currentItems = fetched
                    fetchErrorText = null
                    onBulletinsChanged?.invoke()
                } else {
                    fetchErrorText = if (currentItems.isNotEmpty()) {
                        DemoModeHelper.str(context, R.string.bulletins_cached_refresh_failed)
                    } else {
                        DemoModeHelper.str(context, R.string.bulletins_fetch_failed)
                    }
                }
                renderList()
            }
        }

        btnRestoreAll.setOnClickListener {
            UiStyleHelper.performTickHaptic(it)
            unhideAllBulletins(context)
            onBulletinsChanged?.invoke()
            Toast.makeText(
                context,
                DemoModeHelper.str(context, R.string.bulletins_restored_all_toast),
                Toast.LENGTH_SHORT
            ).show()
            renderList()
        }
        btnRefresh.setOnClickListener {
            UiStyleHelper.performTickHaptic(it)
            loadBulletins(forceNetwork = true)
        }

        dialog.show()
        loadBulletins(forceNetwork = false)
    }
}
