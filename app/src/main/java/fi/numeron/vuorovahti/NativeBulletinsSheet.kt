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

/**
 * Tiedotteiden lukukortti, kaikkien tiedotteiden listakortti ja tiedotekohtainen piilotus.
 */
internal object NativeBulletinsSheet {

    private const val PREFS_NAME = "NumeronPrefs"
    private const val PREF_LAST_SEEN_BULLETIN = "last_seen_bulletin_fp"
    private const val PREF_HIDDEN_BULLETINS = "hidden_bulletin_fps"
    private val WHITESPACE_REGEX = Regex("\\s+")
    private val hiddenLock = Any()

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

    private fun legacyBulletinFingerprint(item: BulletinItem): String {
        val d = item.dateText.trim()
        val t = item.title.trim()
        val b = item.htmlBody.trim()
        if (d.isEmpty() && t.isEmpty() && b.isEmpty()) return ""
        return "$d|$t|${b.hashCode()}"
    }

    fun bulletinFingerprint(item: BulletinItem): String {
        val d = item.dateText.trim()
        val t = item.title.trim()
        val b = formatBulletinPreview(item.htmlBody)
        if (d.isEmpty() && t.isEmpty() && b.isEmpty()) return ""
        return try {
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
            legacyBulletinFingerprint(item)
        }
    }

    private fun getHiddenFingerprints(context: Context): Set<String> {
        if (DemoModeHelper.isDemoEnabled(context)) {
            return synchronized(hiddenLock) { demoHiddenFingerprints.toSet() }
        }
        return synchronized(hiddenLock) {
            context.applicationContext
                .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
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
            val legacy = legacyBulletinFingerprint(item)
            (fp.isNotEmpty() && fp in hidden) || (legacy.isNotEmpty() && legacy in hidden)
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
            val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            val updated = HashSet<String>(prefs.getStringSet(PREF_HIDDEN_BULLETINS, null).orEmpty())
            if (updated.add(fp)) {
                prefs.edit().putStringSet(PREF_HIDDEN_BULLETINS, updated).apply()
            }
        }
    }

    /**
     * Poistaa piilotuslistalta ne tiedotteet, joita ei enää ole verkkosivulla.
     * Kutsutaan vain onnistuneen verkkohaun jälkeen.
     */
    fun pruneHiddenBulletins(context: Context, liveItems: List<BulletinItem>) {
        if (DemoModeHelper.isDemoEnabled(context)) return
        val activeFps = HashSet<String>(liveItems.size * 2)
        for (item in liveItems) {
            val fp = bulletinFingerprint(item)
            if (fp.isNotEmpty()) activeFps.add(fp)
            val legacy = legacyBulletinFingerprint(item)
            if (legacy.isNotEmpty()) activeFps.add(legacy)
        }
        synchronized(hiddenLock) {
            val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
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
            context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .getString(PREF_LAST_SEEN_BULLETIN, "")
                .orEmpty()
        }
        val legacy = legacyBulletinFingerprint(item)
        return seen != fp && (legacy.isEmpty() || seen != legacy)
    }

    fun markBulletinSeen(context: Context, item: BulletinItem) {
        val fp = bulletinFingerprint(item)
        if (fp.isEmpty()) return
        if (DemoModeHelper.isDemoEnabled(context)) {
            demoSeenFingerprint = fp
        } else {
            context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .putString(PREF_LAST_SEEN_BULLETIN, fp)
                .apply()
        }
    }

    fun formatBulletinPreview(rawHtml: String): String {
        if (rawHtml.isBlank()) return ""
        return try {
            Jsoup.parseBodyFragment(rawHtml)
                .text()
                .replace(WHITESPACE_REGEX, " ")
                .trim()
        } catch (_: Exception) {
            rawHtml.replace(WHITESPACE_REGEX, " ").trim()
        }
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
        onSeenChanged: (() -> Unit)? = null
    ) {
        val en = DemoModeHelper.isEnglish(context)
        val dp = { v: Int -> UiStyleHelper.dp(context, v) }
        val accentHex = UiStyleHelper.accentHex(context)
        val accentColor = Color.parseColor(accentHex)
        val strongColor = Color.parseColor(UiStyleHelper.textStrongHex(context))
        val primaryColor = Color.parseColor(UiStyleHelper.textPrimaryHex(context))
        val secondaryColor = Color.parseColor(UiStyleHelper.textSecondaryHex(context))
        val mutedColor = Color.parseColor(UiStyleHelper.textMutedHex(context))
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
                setTextColor(accentColor)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                setTypeface(null, Typeface.BOLD)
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
                setTypeface(null, Typeface.BOLD)
                setPadding(0, dp(6), 0, dp(14))
            },
            LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT)
        )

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

        val dialog = UiStyleHelper.createBottomSheetDialog(context, root, accentHex = accentHex)
        val returnOnDismiss = (onDismissReturn != null)
        dialog.setOnDismissListener {
            if (returnOnDismiss) {
                onDismissReturn?.invoke()
            }
        }

        val actionRow = LinearLayout(context).apply {
            orientation = HORIZONTAL
        }
        val btnHide = Button(context).apply {
            text = DemoModeHelper.str(context, R.string.ui_44ffe2dc)
            isAllCaps = false
            setTextColor(Color.parseColor(negFg))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            setTypeface(null, Typeface.BOLD)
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
        val btnClose = Button(context).apply {
            text = if (onDismissReturn != null) {
                DemoModeHelper.str(context, R.string.ui_c4eb4e56)
            } else {
                DemoModeHelper.str(context, R.string.ui_a4b30410)
            }
            isAllCaps = false
            setTextColor(secondaryColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            setTypeface(null, Typeface.BOLD)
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
        onSeenChanged: (() -> Unit)? = null
    ) {
        val initialVisible = filterVisibleBulletins(context, items)
        if (initialVisible.isEmpty()) return

        val en = DemoModeHelper.isEnglish(context)
        val dp = { v: Int -> UiStyleHelper.dp(context, v) }
        val accentHex = UiStyleHelper.accentHex(context)
        val accentColor = Color.parseColor(accentHex)
        val strongColor = Color.parseColor(UiStyleHelper.textStrongHex(context))
        val secondaryColor = Color.parseColor(UiStyleHelper.textSecondaryHex(context))
        val mutedHex = UiStyleHelper.textMutedHex(context)
        val mutedColor = Color.parseColor(mutedHex)
        val cardAltHex = UiStyleHelper.cardAltHex(context)
        val btnBgHex = UiStyleHelper.headerCellHex(context)

        val root = LinearLayout(context).apply {
            orientation = VERTICAL
            setPadding(dp(20), dp(4), dp(20), dp(8))
        }

        val headerTv = TextView(context).apply {
            setTextColor(accentColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            setTypeface(null, Typeface.BOLD)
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
            headerTv.text = if (en) "BULLETINS (${visible.size})" else "TIEDOTTEET (${visible.size})"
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
                            onDismissReturn = { showAllBulletinsSheet(context, items, onSeenChanged) },
                            onSeenChanged = onSeenChanged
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
                        setTypeface(null, Typeface.BOLD)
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
            setTypeface(null, Typeface.BOLD)
            background = UiStyleHelper.rippleHairlineBg(context, btnBgHex, 12f)
            setOnClickListener {
                UiStyleHelper.performTickHaptic(it)
                dialog.dismiss()
            }
        }
        root.addView(btnClose, LayoutParams(LayoutParams.MATCH_PARENT, dp(44)))

        dialog.show()
    }
}
