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
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.LinearLayout.HORIZONTAL
import android.widget.LinearLayout.LayoutParams
import android.widget.LinearLayout.VERTICAL
import android.widget.TextView
import androidx.core.text.HtmlCompat
import org.jsoup.Jsoup

/**
 * Tiedotteiden lukukortti ja kaikkien tiedotteiden listakortti leimausnäkymälle.
 */
internal object NativeBulletinsSheet {

    private const val PREFS_NAME = "NumeronPrefs"
    private const val PREF_LAST_SEEN_BULLETIN = "last_seen_bulletin_fp"
    private val WHITESPACE_REGEX = Regex("\\s+")

    @Volatile
    private var demoSeenFingerprint: String = ""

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

    fun bulletinFingerprint(item: BulletinItem): String =
        "${item.dateText.trim()}|${item.title.trim()}"

    fun isLatestBulletinUnread(context: Context, item: BulletinItem): Boolean {
        val fp = bulletinFingerprint(item)
        if (fp == "|") return false
        val seen = if (DemoModeHelper.isDemoEnabled(context)) {
            demoSeenFingerprint
        } else {
            context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .getString(PREF_LAST_SEEN_BULLETIN, "")
                .orEmpty()
        }
        return seen != fp
    }

    fun markBulletinSeen(context: Context, item: BulletinItem) {
        val fp = bulletinFingerprint(item)
        if (fp == "|") return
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
                text = if (en) "BULLETIN" else "TIEDOTE"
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
                text = item.title.ifBlank { if (en) "Bulletin" else "Tiedote" }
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
                    if (en) "No additional details." else "Ei lisätekstiä."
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

        val btnClose = Button(context).apply {
            text = if (onDismissReturn != null) {
                if (en) "Back to bulletins" else "Takaisin tiedotteisiin"
            } else {
                if (en) "Close" else "Sulje"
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
        root.addView(btnClose, LayoutParams(LayoutParams.MATCH_PARENT, dp(44)))

        dialog.show()
    }

    fun showAllBulletinsSheet(
        context: Context,
        items: List<BulletinItem>,
        onSeenChanged: (() -> Unit)? = null
    ) {
        if (items.isEmpty()) return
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

        root.addView(
            TextView(context).apply {
                text = if (en) "BULLETINS (${items.size})" else "TIEDOTTEET (${items.size})"
                setTextColor(accentColor)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                setTypeface(null, Typeface.BOLD)
                letterSpacing = 0.08f
                setPadding(0, 0, 0, dp(10))
            },
            LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT)
        )

        val dialog = UiStyleHelper.createBottomSheetDialog(context, root, accentHex = accentHex)

        for (i in items.indices) {
            val item = items[i]
            val preview = formatBulletinPreview(item.htmlBody)
            val row = LinearLayout(context).apply {
                orientation = HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = UiStyleHelper.rippleHairlineBg(context, cardAltHex, 12f)
                setPadding(dp(14), dp(11), dp(10), dp(11))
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
                    text = item.title.ifBlank { if (en) "Bulletin" else "Tiedote" }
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
                    marginStart = dp(8)
                }
            )

            root.addView(
                row,
                LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                    bottomMargin = if (i < items.lastIndex) dp(8) else dp(12)
                }
            )
        }

        val btnClose = Button(context).apply {
            text = if (en) "Close" else "Sulje"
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
