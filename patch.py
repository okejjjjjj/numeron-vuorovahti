#!/usr/bin/env python3
# Numeron Vuorovahti - Tiedotteet-kortti, poistonappi, 4 viimeisintä leimausta & toiveiden takarajat (patch.py)
# - NumeronApiModels.kt: lisää BulletinItem- ja PeriodRequestDeadline-tietomallit
# - NativeBulletinsSheet.kt (uusi):
#   * Tiedotteen lukukortti ja "Kaikki tiedotteet" -listakortti
#   * Poistonappi piilottaa tiedotteen näkymästä (hidden_bulletin_fps) niin kauan kuin se on verkkosivulla
#   * pruneHiddenBulletins() siivoaa piilotukset automaattisesti, kun tiedote poistuu verkkosivulta
# - ShiftDomainUtils.kt:
#   * Parsii tiedotteista jaksojen toiveiden jättöaikojen takarajat (säilyy vaikka tiedote piilotettaisiin)
#   * Käyttää tarkkaa tiedotteen takarajaa getNewRequestBlockReason- ja isNewRequestBlockedForPeriod-tarkistuksissa
# - NumeronCacheStore.kt:
#   * Tiedotteiden tiedosto- ja muistivälimuisti (vv_bulletins.json)
#   * Tiedotteista luettujen toivetakarajojen pysyvä välimuisti (bulletin_request_deadlines_json) + requestDeadlinesVersion
# - NumeronApiClient.kt: dynaaminen WidgetId-haku (/InfraDashboardNew.aspx) + POST /Widget/GetBulletinsData
#   * Kutsuu pruneHiddenBulletins() jokaisen onnistuneen verkkohaun jälkeen
# - BackgroundAuthHelper.kt: tyhjentää tiedotewidget-, piilotus- ja takarajavälimuistit kirjautumisen vaihtuessa
# - DemoModeHelper.kt: esimerkkidata demotilan tiedotekortille ja demotilan piilotusten nollaus
# - MainActivity.kt: esilataa tiedotteet ja toivetakarajat onCreate-IO-lohkossa
# - NativeStampView.kt:
#   * Näyttää oletuksena 4 viimeisintä leimausta ja lisää pyydettäessä ("Näytä lisää")
#   * Lisää viimeisimpien leimausten alle Tiedotteet-kortin (uusimman otsikko, poistonappi + "Näytä kaikki")
# - NativeShiftsView.kt & NativeShiftsDialogs.kt:
#   * Näyttää tiedotteesta luetun toiveiden takarajan kalenterin jakso-otsikossa, jakson yhteenvedossa ja päiväkortissa
# - Huom: app/build.gradle.kts-versiota ei koroteta, koska .github/workflows/build.yml hoitaa sen.

import re
import sys
from pathlib import Path


NATIVE_BULLETINS_SHEET_KT = """package fi.numeron.vuorovahti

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

/**
 * Tiedotteiden lukukortti, kaikkien tiedotteiden listakortti ja tiedotekohtainen piilotus.
 */
internal object NativeBulletinsSheet {

    private const val PREFS_NAME = "NumeronPrefs"
    private const val PREF_LAST_SEEN_BULLETIN = "last_seen_bulletin_fp"
    private const val PREF_HIDDEN_BULLETINS = "hidden_bulletin_fps"
    private val WHITESPACE_REGEX = Regex("\\\\s+")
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

    fun bulletinFingerprint(item: BulletinItem): String {
        val d = item.dateText.trim()
        val t = item.title.trim()
        val b = item.htmlBody.trim()
        if (d.isEmpty() && t.isEmpty() && b.isEmpty()) return ""
        return "$d|$t|${b.hashCode()}"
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
        val activeFps = liveItems.mapTo(HashSet()) { bulletinFingerprint(it) }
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
        return seen != fp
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

        val actionRow = LinearLayout(context).apply {
            orientation = HORIZONTAL
        }
        val btnHide = Button(context).apply {
            text = if (en) "Hide" else "Poista"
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
                    if (en) "Bulletin hidden" else "Tiedote piilotettu",
                    Toast.LENGTH_SHORT
                ).show()
                dialog.dismiss()
            }
        }
        val btnClose = Button(context).apply {
            text = if (onDismissReturn != null) {
                if (en) "Back" else "Takaisin"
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
                        marginStart = dp(6)
                    }
                )
                row.addView(
                    ImageButton(context).apply {
                        setImageDrawable(UiStyleHelper.tintedIconDrawable(context, R.drawable.ic_nav_close, mutedHex, 15))
                        background = UiStyleHelper.rippleTransparentBg(context, 99f)
                        scaleType = ImageView.ScaleType.CENTER_INSIDE
                        contentDescription = if (en) "Hide bulletin" else "Piilota tiedote"
                        setOnClickListener {
                            UiStyleHelper.performTickHaptic(it)
                            hideBulletin(context, item)
                            onSeenChanged?.invoke()
                            Toast.makeText(
                                context,
                                if (en) "Bulletin hidden" else "Tiedote piilotettu",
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


# 1. NumeronApiModels.kt
def patch_api_models(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    if "data class BulletinItem(" not in text:
        text = text.rstrip() + """

data class BulletinItem(
    val title: String,
    val dateText: String,
    val htmlBody: String
)
"""

    if "data class PeriodRequestDeadline(" not in text:
        text = text.rstrip() + """

data class PeriodRequestDeadline(
    val periodStart: LocalDate,
    val periodEnd: LocalDate,
    val deadlineDate: LocalDate,
    val periodLabel: String = ""
)
"""

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] NumeronApiModels.kt: BulletinItem & PeriodRequestDeadline")
        return True
    print("  [OK - jo sovellettu] NumeronApiModels.kt")
    return False


# 2. ShiftDomainUtils.kt
def patch_shift_domain_utils(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    text = ensure_import_exact(text, "import java.time.format.DateTimeFormatter")

    old_regex = '    private val MULTI_SPACE_REGEX = Regex("\\\\s+")'
    new_regex = (
        '    private val MULTI_SPACE_REGEX = Regex("\\\\s+")\n'
        '    private val HTML_TAG_REGEX = Regex("<[^>]+>")\n'
        '    private val BULLETIN_RANGE_REGEX = Regex("(\\\\d{1,2})\\\\.(\\\\d{1,2})\\\\.(?:(\\\\d{4}))?\\\\s*[-–—]\\\\s*(\\\\d{1,2})\\\\.(\\\\d{1,2})\\\\.(\\\\d{4})")\n'
        '    private val BULLETIN_PERIOD_LABEL_REGEX = Regex("(?:jakso\\\\w*|lista\\\\w*|period)\\\\s+(\\\\d{1,2}/\\\\d{4})", RegexOption.IGNORE_CASE)\n'
        '    private val BULLETIN_DEADLINE_BEFORE_REGEX = Regex("(\\\\d{1,2})\\\\.(\\\\d{1,2})\\\\.(?:(\\\\d{4}))?(?:\\\\s*(?:klo\\\\s*\\\\d{1,2}[:.]\\\\d{2}))?\\\\s*mennessä", RegexOption.IGNORE_CASE)\n'
        '    private val BULLETIN_DEADLINE_AFTER_REGEX = Regex("(?:viimeistään|päättyy|sulkeutuu|by|deadline|until)\\\\s+(?:[a-zäöå]+\\\\s+)?(\\\\d{1,2})\\\\.(\\\\d{1,2})\\\\.(?:(\\\\d{4}))?", RegexOption.IGNORE_CASE)\n'
        '    private val FMT_DEADLINE_FULL: DateTimeFormatter = DateTimeFormatter.ofPattern("d.M.yyyy")'
    )
    if "BULLETIN_RANGE_REGEX" not in text and old_regex in text:
        text = text.replace(old_regex, new_regex, 1)

    old_block_fns = """    fun getNewRequestBlockReason(context: Context, targetDate: LocalDate, en: Boolean): String? {
        val anchorMonday = resolvePeriodAnchorMonday(context)
        val targetIdx = resolvePeriodRange(targetDate, anchorMonday).index
        val currentIdx = resolvePeriodRange(LocalDate.now(), anchorMonday).index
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
        val targetIdx = resolvePeriodRange(targetDate, anchorMonday).index
        val currentIdx = resolvePeriodRange(LocalDate.now(), anchorMonday).index
        return targetIdx < currentIdx + 2L
    }"""

    new_block_fns = """    fun parseRequestDeadlineFromBulletin(item: BulletinItem): PeriodRequestDeadline? {
        val plainBody = item.htmlBody
            .replace("&nbsp;", " ", ignoreCase = true)
            .replace("&ndash;", "-", ignoreCase = true)
            .replace("&mdash;", "-", ignoreCase = true)
            .replace(HTML_TAG_REGEX, " ")
            .replace(MULTI_SPACE_REGEX, " ")
            .trim()
        val combined = "${item.title} $plainBody".trim()
        val lower = combined.lowercase()
        if (!lower.contains("toive") && !lower.contains("request")) return null

        val rangeMatch = BULLETIN_RANGE_REGEX.find(combined) ?: return null
        val sDay = rangeMatch.groupValues[1].toIntOrNull() ?: return null
        val sMonth = rangeMatch.groupValues[2].toIntOrNull() ?: return null
        val sYearRaw = rangeMatch.groupValues[3].toIntOrNull()
        val eDay = rangeMatch.groupValues[4].toIntOrNull() ?: return null
        val eMonth = rangeMatch.groupValues[5].toIntOrNull() ?: return null
        val eYear = rangeMatch.groupValues[6].toIntOrNull() ?: return null
        val sYear = sYearRaw ?: if (sMonth > eMonth) eYear - 1 else eYear

        val periodStart = try { LocalDate.of(sYear, sMonth, sDay) } catch (_: Exception) { return null }
        val periodEnd = try { LocalDate.of(eYear, eMonth, eDay) } catch (_: Exception) { return null }
        val spanDays = ChronoUnit.DAYS.between(periodStart, periodEnd) + 1L
        if (spanDays !in 7L..60L) return null

        val withoutRange = combined.substring(0, rangeMatch.range.first) + " " +
            combined.substring(rangeMatch.range.last + 1)
        val dlMatch = BULLETIN_DEADLINE_BEFORE_REGEX.find(withoutRange)
            ?: BULLETIN_DEADLINE_AFTER_REGEX.find(withoutRange)
            ?: return null
        val dDay = dlMatch.groupValues[1].toIntOrNull() ?: return null
        val dMonth = dlMatch.groupValues[2].toIntOrNull() ?: return null
        val dYearRaw = dlMatch.groupValues[3].toIntOrNull()
        val deadlineDate = try {
            if (dYearRaw != null) {
                LocalDate.of(dYearRaw, dMonth, dDay)
            } else {
                val cand = LocalDate.of(periodStart.year, dMonth, dDay)
                if (!cand.isBefore(periodStart)) LocalDate.of(periodStart.year - 1, dMonth, dDay) else cand
            }
        } catch (_: Exception) {
            return null
        }

        val daysBeforeStart = ChronoUnit.DAYS.between(deadlineDate, periodStart)
        if (daysBeforeStart !in 1L..180L) return null

        val periodLabel = BULLETIN_PERIOD_LABEL_REGEX.find(combined)?.groupValues?.getOrNull(1).orEmpty()
        return PeriodRequestDeadline(
            periodStart = periodStart,
            periodEnd = periodEnd,
            deadlineDate = deadlineDate,
            periodLabel = periodLabel
        )
    }

    fun parseRequestDeadlinesFromBulletins(items: List<BulletinItem>): List<PeriodRequestDeadline> {
        if (items.isEmpty()) return emptyList()
        val byStart = LinkedHashMap<LocalDate, PeriodRequestDeadline>()
        for (item in items) {
            val parsed = parseRequestDeadlineFromBulletin(item) ?: continue
            // Uusin tiedote (listan alkupäässä) jää voimaan samalle jaksolle
            byStart.putIfAbsent(parsed.periodStart, parsed)
        }
        return byStart.values.sortedBy { it.periodStart }
    }

    fun findRequestDeadlineForDate(context: Context, targetDate: LocalDate): PeriodRequestDeadline? {
        val deadlines = if (DemoModeHelper.isDemoEnabled(context)) {
            parseRequestDeadlinesFromBulletins(DemoModeHelper.generateDemoBulletins(context))
        } else {
            NumeronCacheStore.loadKnownRequestDeadlines(context)
        }
        return deadlines.firstOrNull { d ->
            !targetDate.isBefore(d.periodStart) && !targetDate.isAfter(d.periodEnd)
        }
    }

    fun getNewRequestBlockReason(context: Context, targetDate: LocalDate, en: Boolean): String? {
        val today = LocalDate.now()
        val anchorMonday = resolvePeriodAnchorMonday(context)
        val targetIdx = resolvePeriodRange(targetDate, anchorMonday).index
        val currentIdx = resolvePeriodRange(today, anchorMonday).index
        if (targetIdx < currentIdx) {
            return if (en) {
                "You cannot submit requests for a past list"
            } else {
                "Et voi esittää toiveita menneelle listalle"
            }
        }
        if (targetIdx == currentIdx) {
            return if (en) {
                "You cannot submit requests for the current list"
            } else {
                "Et voi esittää toiveita meneillään olevalle listalle"
            }
        }

        val bulletinDeadline = findRequestDeadlineForDate(context, targetDate)
        if (bulletinDeadline != null) {
            return if (today.isAfter(bulletinDeadline.deadlineDate)) {
                val dlStr = bulletinDeadline.deadlineDate.format(FMT_DEADLINE_FULL)
                val lbl = bulletinDeadline.periodLabel
                if (en) {
                    if (lbl.isNotEmpty()) "Request deadline for period $lbl ended on $dlStr"
                    else "Request deadline for this period ended on $dlStr"
                } else {
                    if (lbl.isNotEmpty()) "Jakson $lbl toiveiden jättöaika päättyi $dlStr"
                    else "Toiveiden jättöaika tälle jaksolle päättyi $dlStr"
                }
            } else {
                null
            }
        }

        return if (targetIdx == currentIdx + 1L) {
            if (en) {
                "You cannot submit requests for the next list"
            } else {
                "Et voi esittää toiveita seuraavalle listalle"
            }
        } else {
            null
        }
    }

    fun isNewRequestBlockedForPeriod(context: Context, targetDate: LocalDate): Boolean =
        getNewRequestBlockReason(context, targetDate, en = false) != null"""

    if "fun parseRequestDeadlineFromBulletin(" not in text and old_block_fns in text:
        text = text.replace(old_block_fns, new_block_fns, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] ShiftDomainUtils.kt: tiedotteiden toivetakarajojen parsinta ja jättöajan tarkistus")
        return True
    print("  [OK - jo sovellettu] ShiftDomainUtils.kt")
    return False


# 3. NumeronCacheStore.kt
def patch_cache_store(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    old_stamp_field = "    private var cachedStampingState: StampingPageState? = null"
    new_stamp_field = (
        "    private var cachedStampingState: StampingPageState? = null\n"
        "    private const val PREFS_NAME = \"NumeronPrefs\"\n"
        "    private const val KEY_BULLETIN_DEADLINES = \"bulletin_request_deadlines_json\"\n"
        "    private val deadlinesLock = Any()\n"
        "    @Volatile\n"
        "    private var cachedBulletinsModMs: Long = -1L\n"
        "    @Volatile\n"
        "    private var cachedBulletinsFileLen: Long = -1L\n"
        "    @Volatile\n"
        "    private var cachedBulletinsList: List<BulletinItem>? = null\n"
        "    @Volatile\n"
        "    private var deadlinesLoaded: Boolean = false\n"
        "    @Volatile\n"
        "    private var cachedDeadlinesList: List<PeriodRequestDeadline> = emptyList()\n"
        "    @Volatile\n"
        "    var requestDeadlinesVersion: Long = 0L\n"
        "        private set"
    )
    if "cachedBulletinsList" not in text and old_stamp_field in text:
        text = text.replace(old_stamp_field, new_stamp_field, 1)

    old_clear_mem = """    fun clearMemoryCaches() {
        cachedStampingState = null
        cachedStampingModMs = -1L"""
    new_clear_mem = """    fun clearMemoryCaches() {
        cachedStampingState = null
        cachedStampingModMs = -1L
        cachedBulletinsList = null
        cachedBulletinsModMs = -1L
        cachedBulletinsFileLen = -1L
        synchronized(deadlinesLock) {
            deadlinesLoaded = false
            cachedDeadlinesList = emptyList()
            requestDeadlinesVersion++
        }"""
    if "fun clearMemoryCaches()" in text:
        if "cachedBulletinsList = null" not in text and old_clear_mem in text:
            text = text.replace(old_clear_mem, new_clear_mem, 1)
    else:
        add_clear_anchor = "        private set\n"
        fallback_clear = """        private set

    fun clearMemoryCaches() {
        cachedStampingState = null
        cachedStampingModMs = -1L
        cachedBulletinsList = null
        cachedBulletinsModMs = -1L
        cachedBulletinsFileLen = -1L
        synchronized(deadlinesLock) {
            deadlinesLoaded = false
            cachedDeadlinesList = emptyList()
            requestDeadlinesVersion++
        }
    }
"""
        if add_clear_anchor in text:
            text = text.replace(add_clear_anchor, fallback_clear, 1)

    old_anchor = "    fun getStampingCacheSavedAtMs(context: Context): Long {"
    bulletins_io = """    private fun bulletinsCacheFile(context: Context): File =
        File(context.cacheDir, "vv_bulletins.json")

    private fun parseDeadlinesPrefsJson(raw: String): List<PeriodRequestDeadline> {
        if (raw.isBlank()) return emptyList()
        return try {
            val arr = JSONArray(raw)
            val list = ArrayList<PeriodRequestDeadline>(arr.length())
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val start = try { LocalDate.parse(o.optString("start", "")) } catch (_: Exception) { continue }
                val end = try { LocalDate.parse(o.optString("end", "")) } catch (_: Exception) { continue }
                val dl = try { LocalDate.parse(o.optString("deadline", "")) } catch (_: Exception) { continue }
                val label = o.optString("label", "")
                list.add(PeriodRequestDeadline(start, end, dl, label))
            }
            list
        } catch (_: Exception) {
            emptyList()
        }
    }

    private fun serializeDeadlinesPrefsJson(list: List<PeriodRequestDeadline>): String {
        val arr = JSONArray()
        for (d in list) {
            arr.put(
                JSONObject().apply {
                    put("start", d.periodStart.toString())
                    put("end", d.periodEnd.toString())
                    put("deadline", d.deadlineDate.toString())
                    put("label", d.periodLabel)
                }
            )
        }
        return arr.toString()
    }

    private fun mergeAndSaveRequestDeadlines(context: Context, parsed: List<PeriodRequestDeadline>) {
        val appCtx = context.applicationContext
        val cutoff = LocalDate.now().minusDays(14)
        synchronized(deadlinesLock) {
            if (!deadlinesLoaded) {
                val raw = appCtx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                    .getString(KEY_BULLETIN_DEADLINES, "")
                    .orEmpty()
                cachedDeadlinesList = parseDeadlinesPrefsJson(raw)
                deadlinesLoaded = true
            }
            val map = LinkedHashMap<LocalDate, PeriodRequestDeadline>()
            for (existing in cachedDeadlinesList) {
                if (!existing.periodEnd.isBefore(cutoff)) {
                    map[existing.periodStart] = existing
                }
            }
            for (fresh in parsed) {
                if (!fresh.periodEnd.isBefore(cutoff)) {
                    map[fresh.periodStart] = fresh
                }
            }
            val merged = map.values.sortedBy { it.periodStart }
            if (merged != cachedDeadlinesList) {
                cachedDeadlinesList = merged
                requestDeadlinesVersion++
                appCtx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                    .edit()
                    .putString(KEY_BULLETIN_DEADLINES, serializeDeadlinesPrefsJson(merged))
                    .apply()
            }
        }
    }

    fun loadKnownRequestDeadlines(context: Context): List<PeriodRequestDeadline> {
        if (deadlinesLoaded) return cachedDeadlinesList
        val appCtx = context.applicationContext
        synchronized(deadlinesLock) {
            if (deadlinesLoaded) return cachedDeadlinesList
            val raw = appCtx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .getString(KEY_BULLETIN_DEADLINES, "")
                .orEmpty()
            val cutoff = LocalDate.now().minusDays(14)
            var list = parseDeadlinesPrefsJson(raw).filter { !it.periodEnd.isBefore(cutoff) }
            if (list.isEmpty()) {
                val cachedBuls = loadCachedBulletins(appCtx).orEmpty()
                val fromBuls = ShiftDomainUtils.parseRequestDeadlinesFromBulletins(cachedBuls)
                    .filter { !it.periodEnd.isBefore(cutoff) }
                if (fromBuls.isNotEmpty()) {
                    list = fromBuls
                    appCtx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                        .edit()
                        .putString(KEY_BULLETIN_DEADLINES, serializeDeadlinesPrefsJson(list))
                        .apply()
                }
            }
            cachedDeadlinesList = list
            deadlinesLoaded = true
            return list
        }
    }

    fun saveCachedBulletins(context: Context, items: List<BulletinItem>) {
        try {
            val arr = JSONArray()
            for (item in items) {
                arr.put(
                    JSONObject().apply {
                        put("title", item.title)
                        put("dateText", item.dateText)
                        put("htmlBody", item.htmlBody)
                    }
                )
            }
            val file = bulletinsCacheFile(context)
            writeFileAtomically(file, arr.toString())
            cachedBulletinsList = items.toList()
            cachedBulletinsModMs = file.lastModified()
            cachedBulletinsFileLen = file.length()
            mergeAndSaveRequestDeadlines(
                context,
                ShiftDomainUtils.parseRequestDeadlinesFromBulletins(items)
            )
        } catch (_: Exception) {
        }
    }

    fun loadCachedBulletins(context: Context): List<BulletinItem>? {
        return try {
            val file = bulletinsCacheFile(context)
            if (!file.exists()) {
                cachedBulletinsList = null
                cachedBulletinsModMs = -1L
                cachedBulletinsFileLen = -1L
                return null
            }
            val modMs = file.lastModified()
            val fileLen = file.length()
            val mem = cachedBulletinsList
            if (mem != null && modMs > 0L && modMs == cachedBulletinsModMs && fileLen == cachedBulletinsFileLen) {
                return mem
            }
            val arr = JSONArray(file.readText(Charsets.UTF_8))
            val list = ArrayList<BulletinItem>(arr.length())
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val title = o.optString("title", "").trim()
                val dateText = o.optString("dateText", "").trim()
                val htmlBody = o.optString("htmlBody", "").trim()
                if (title.isNotEmpty() || htmlBody.isNotEmpty()) {
                    list.add(BulletinItem(title, dateText, htmlBody))
                }
            }
            cachedBulletinsList = list
            cachedBulletinsModMs = modMs
            cachedBulletinsFileLen = fileLen
            list
        } catch (_: Exception) {
            null
        }
    }

"""
    if "fun saveCachedBulletins(" not in text and old_anchor in text:
        text = text.replace(old_anchor, bulletins_io + old_anchor, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] NumeronCacheStore.kt: tiedotteiden ja toivetakarajojen välimuistit")
        return True
    print("  [OK - jo sovellettu] NumeronCacheStore.kt")
    return False


# 4. NumeronApiClient.kt
def patch_api_client(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    text = ensure_import_exact(text, "import org.json.JSONArray")

    old_regex_anchor = '    private val WORD_IN_REGEX = Regex("\\\\bin\\\\b")'
    new_regex_block = (
        '    private val WORD_IN_REGEX = Regex("\\\\bin\\\\b")\n'
        '    private val BULLETINS_WIDGET_BLOCK_REGEX = Regex(\n'
        '        "\\\\{\\\\s*\\"Model\\"\\\\s*:\\\\s*\\\\{[^}]*\\"WidgetName\\"\\\\s*:\\\\s*\\"Bulletins\\"[^}]*\\\\}[^}]*\\\\}",\n'
        '        RegexOption.IGNORE_CASE\n'
        '    )\n'
        '    private val WIDGET_ID_IN_BLOCK_REGEX = Regex("\\"WidgetId\\"\\\\s*:\\\\s*(\\\\d+)", RegexOption.IGNORE_CASE)\n'
        '    private val WIDGET_URL_IN_BLOCK_REGEX = Regex("\\"url\\"\\\\s*:\\\\s*\\"([^\\"]+)\\"", RegexOption.IGNORE_CASE)'
    )
    if "BULLETINS_WIDGET_BLOCK_REGEX" not in text and old_regex_anchor in text:
        text = text.replace(old_regex_anchor, new_regex_block, 1)

    old_cache_anchor = "    fun saveCachedStampingState(context: Context, state: StampingPageState) ="
    bulletins_api = """    // =========================================================================
    // ETUSIVUN TIEDOTTEET (/Widget/GetBulletinsData)
    // =========================================================================

    fun parseBulletinsJson(jsonStr: String): List<BulletinItem>? {
        val trimmed = jsonStr.trim()
        if (trimmed.isEmpty()) return null
        return try {
            val arr: JSONArray = when {
                trimmed.startsWith("[") -> JSONArray(trimmed)
                trimmed.startsWith("{") -> {
                    val root = JSONObject(trimmed)
                    root.optJSONArray("Data")
                        ?: root.optJSONArray("data")
                        ?: root.optJSONArray("Bulletins")
                        ?: root.optJSONArray("bulletins")
                        ?: root.optJSONArray("items")
                        ?: return null
                }
                else -> return null
            }
            val result = ArrayList<BulletinItem>(arr.length())
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val title = optCleanString(obj, "Name")
                    .ifEmpty { optCleanString(obj, "Title") }
                    .ifEmpty { optCleanString(obj, "name") }
                    .ifEmpty { optCleanString(obj, "title") }
                val dateText = optCleanString(obj, "Date")
                    .ifEmpty { optCleanString(obj, "date") }
                val htmlBody = optCleanString(obj, "Comment")
                    .ifEmpty { optCleanString(obj, "Description") }
                    .ifEmpty { optCleanString(obj, "Body") }
                    .ifEmpty { optCleanString(obj, "comment") }
                if (title.isNotEmpty() || htmlBody.isNotEmpty()) {
                    result.add(
                        BulletinItem(
                            title = title,
                            dateText = dateText,
                            htmlBody = htmlBody
                        )
                    )
                }
            }
            result
        } catch (_: Exception) {
            null
        }
    }

    private suspend fun discoverBulletinsWidget(context: Context, baseUrl: String): Pair<Int, String>? {
        val dashUrl = "$baseUrl/InfraDashboardNew.aspx"
        val dashHtml = BackgroundAuthHelper.fetchAuthenticatedPages(context, listOf(dashUrl))?.firstOrNull()
            ?: return null
        extractAndSaveMaxSessionTime(context, dashHtml)

        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val block = BULLETINS_WIDGET_BLOCK_REGEX.find(dashHtml)?.value
        if (block != null) {
            val widgetId = WIDGET_ID_IN_BLOCK_REGEX.find(block)?.groupValues?.getOrNull(1)?.toIntOrNull()
            val widgetUrl = WIDGET_URL_IN_BLOCK_REGEX.find(block)?.groupValues?.getOrNull(1)
                ?.ifBlank { "/Widget/GetBulletinsData" }
                ?: "/Widget/GetBulletinsData"
            if (widgetId != null && widgetId > 0) {
                prefs.edit()
                    .putString("bulletins_widget_base_url", baseUrl)
                    .putInt("bulletins_widget_id", widgetId)
                    .putString("bulletins_widget_url", widgetUrl)
                    .putLong("bulletins_widget_checked_ms", System.currentTimeMillis())
                    .apply()
                return widgetId to widgetUrl
            }
        }

        val validDashboard = dashHtml.contains("InfraDashboardNew", ignoreCase = true) ||
            dashHtml.contains("ReactDOM.render", ignoreCase = true) ||
            dashHtml.contains("navbar-brand", ignoreCase = true)
        if (validDashboard) {
            prefs.edit()
                .putString("bulletins_widget_base_url", baseUrl)
                .putInt("bulletins_widget_id", -1)
                .putLong("bulletins_widget_checked_ms", System.currentTimeMillis())
                .apply()
            return -1 to "/Widget/GetBulletinsData"
        }
        return null
    }

    suspend fun fetchBulletins(context: Context): List<BulletinItem>? = withContext(Dispatchers.IO) {
        if (DemoModeHelper.isDemoEnabled(context)) return@withContext null
        val baseUrl = UrlNormalizer.getSavedBaseUrl(context)
        if (baseUrl.isBlank() || BackgroundAuthHelper.isCredentialBlocked(context)) return@withContext null

        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val cachedBase = prefs.getString("bulletins_widget_base_url", "").orEmpty()
        var widgetId = if (cachedBase == baseUrl) prefs.getInt("bulletins_widget_id", 0) else 0
        var widgetUrl = if (cachedBase == baseUrl) {
            prefs.getString("bulletins_widget_url", "/Widget/GetBulletinsData").orEmpty()
                .ifBlank { "/Widget/GetBulletinsData" }
        } else {
            "/Widget/GetBulletinsData"
        }
        val checkedMs = if (cachedBase == baseUrl) prefs.getLong("bulletins_widget_checked_ms", 0L) else 0L
        val nowMs = System.currentTimeMillis()

        if (widgetId == -1 && (nowMs - checkedMs) < 24L * 60L * 60L * 1000L) {
            return@withContext emptyList()
        }

        var rediscovered = false
        if (widgetId <= 0) {
            val found = discoverBulletinsWidget(context, baseUrl) ?: return@withContext null
            widgetId = found.first
            widgetUrl = found.second
            rediscovered = true
            if (widgetId == -1) {
                NumeronCacheStore.saveCachedBulletins(context, emptyList())
                NativeBulletinsSheet.pruneHiddenBulletins(context, emptyList())
                return@withContext emptyList()
            }
        }

        if (!isSessionLikelyValid(context, baseUrl, isAutoStamping = false)) {
            BackgroundAuthHelper.ensureAuthenticatedSession(context)
        }

        fun postBulletins(id: Int, path: String): SimpleHttpResponse? {
            return executeAjaxPost(
                context = context,
                baseUrl = baseUrl,
                urlString = resolveAbsoluteUrl(baseUrl, path),
                body = "widgetId=$id",
                accept = "application/json, text/javascript, */*; q=0.01",
                refererPath = "/InfraDashboardNew.aspx"
            )
        }

        var resp = postBulletins(widgetId, widgetUrl)
        if (isSessionExpiredResponse(resp)) {
            if (BackgroundAuthHelper.ensureAuthenticatedSession(context, forceRefresh = true)) {
                resp = postBulletins(widgetId, widgetUrl)
            }
        }

        var parsed = if (resp != null && resp.statusCode == 200) parseBulletinsJson(resp.body) else null
        if (parsed == null && !rediscovered) {
            val found = discoverBulletinsWidget(context, baseUrl)
            if (found != null) {
                if (found.first == -1) {
                    NumeronCacheStore.saveCachedBulletins(context, emptyList())
                    NativeBulletinsSheet.pruneHiddenBulletins(context, emptyList())
                    return@withContext emptyList()
                }
                if (found.first > 0) {
                    val retryResp = postBulletins(found.first, found.second)
                    if (retryResp != null && retryResp.statusCode == 200) {
                        parsed = parseBulletinsJson(retryResp.body)
                    }
                }
            }
        }

        if (parsed != null) {
            NumeronCacheStore.saveCachedBulletins(context, parsed)
            NativeBulletinsSheet.pruneHiddenBulletins(context, parsed)
        }
        parsed
    }

    fun loadCachedBulletins(context: Context): List<BulletinItem>? =
        NumeronCacheStore.loadCachedBulletins(context)

    fun loadKnownRequestDeadlines(context: Context): List<PeriodRequestDeadline> =
        NumeronCacheStore.loadKnownRequestDeadlines(context)

"""
    if "suspend fun fetchBulletins(" not in text and old_cache_anchor in text:
        text = text.replace(old_cache_anchor, bulletins_api + old_cache_anchor, 1)
    elif "NativeBulletinsSheet.pruneHiddenBulletins(" not in text:
        text = text.replace(
            "            if (widgetId == -1) {\n"
            "                NumeronCacheStore.saveCachedBulletins(context, emptyList())\n"
            "                return@withContext emptyList()\n"
            "            }",
            "            if (widgetId == -1) {\n"
            "                NumeronCacheStore.saveCachedBulletins(context, emptyList())\n"
            "                NativeBulletinsSheet.pruneHiddenBulletins(context, emptyList())\n"
            "                return@withContext emptyList()\n"
            "            }",
            1,
        )
        text = text.replace(
            "                if (found.first == -1) {\n"
            "                    NumeronCacheStore.saveCachedBulletins(context, emptyList())\n"
            "                    return@withContext emptyList()\n"
            "                }",
            "                if (found.first == -1) {\n"
            "                    NumeronCacheStore.saveCachedBulletins(context, emptyList())\n"
            "                    NativeBulletinsSheet.pruneHiddenBulletins(context, emptyList())\n"
            "                    return@withContext emptyList()\n"
            "                }",
            1,
        )
        text = text.replace(
            "        if (parsed != null) {\n"
            "            NumeronCacheStore.saveCachedBulletins(context, parsed)\n"
            "        }",
            "        if (parsed != null) {\n"
            "            NumeronCacheStore.saveCachedBulletins(context, parsed)\n"
            "            NativeBulletinsSheet.pruneHiddenBulletins(context, parsed)\n"
            "        }",
            1,
        )

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] NumeronApiClient.kt: fetchBulletins() + dynaaminen WidgetId + piilotusten siivous")
        return True
    print("  [OK - jo sovellettu] NumeronApiClient.kt")
    return False


# 5. BackgroundAuthHelper.kt
def patch_background_auth(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    old_clear_orig = """                .remove("failed_auth_fingerprint")
                .remove("failed_auth_message")
                .apply()
            SessionCookieStore.clear(context)"""
    new_clear_full = """                .remove("failed_auth_fingerprint")
                .remove("failed_auth_message")
                .remove("bulletins_widget_base_url")
                .remove("bulletins_widget_id")
                .remove("bulletins_widget_url")
                .remove("bulletins_widget_checked_ms")
                .remove("bulletin_request_deadlines_json")
                .remove("hidden_bulletin_fps")
                .remove("last_seen_bulletin_fp")
                .apply()
            SessionCookieStore.clear(context)
            NumeronCacheStore.clearMemoryCaches()
            NativeBulletinsSheet.clearDemoState()"""

    old_clear_v1 = """                .remove("bulletin_request_deadlines_json")
                .apply()
            SessionCookieStore.clear(context)
            NumeronCacheStore.clearMemoryCaches()"""
    new_clear_v1 = """                .remove("bulletin_request_deadlines_json")
                .remove("hidden_bulletin_fps")
                .remove("last_seen_bulletin_fp")
                .apply()
            SessionCookieStore.clear(context)
            NumeronCacheStore.clearMemoryCaches()
            NativeBulletinsSheet.clearDemoState()"""

    if '"hidden_bulletin_fps"' not in text:
        if old_clear_orig in text:
            text = text.replace(old_clear_orig, new_clear_full, 1)
        elif old_clear_v1 in text:
            text = text.replace(old_clear_v1, new_clear_v1, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] BackgroundAuthHelper.kt: nollaa tiedotewidget-, piilotus- ja takarajavälimuistit")
        return True
    print("  [OK - jo sovellettu] BackgroundAuthHelper.kt")
    return False


# 6. DemoModeHelper.kt
def patch_demo_mode(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    anchor = "    fun clearDemoDataOnExit("
    demo_bulletins = """    fun generateDemoBulletins(context: Context): List<BulletinItem> {
        val en = isEnglish(context)
        val today = LocalDate.now()
        val futureRange = ShiftDomainUtils.resolvePeriodRange(context, today.plusDays(42))
        val deadlineDate = today.plusDays(5)
        val rangeStr = "${futureRange.start.dayOfMonth}.${futureRange.start.monthValue}.-${futureRange.end.dayOfMonth}.${futureRange.end.monthValue}.${futureRange.end.year}"
        val dlStr = "${deadlineDate.dayOfMonth}.${deadlineDate.monthValue}.${deadlineDate.year}"
        return listOf(
            BulletinItem(
                title = if (en) "Shift requests for upcoming period" else "Työvuorotoiveet tulevalle jaksolle",
                dateText = today.minusDays(1).format(FMT_FULL_DATE),
                htmlBody = if (en) {
                    "<p>Shift requests for period ($rangeStr) must be submitted by <b>$dlStr</b>.</p>" +
                        "<p>Remember to add notes for any training or partial-day requests.</p>"
                } else {
                    "<p>Jakson ($rangeStr) työvuorotoiveet tulee jättää <b>$dlStr</b> mennessä.</p>" +
                        "<p>Lisääthän selitteen koulutuspäiviin ja osapäivätoiveisiin.</p>"
                }
            ),
            BulletinItem(
                title = if (en) "Updated time stamping instructions" else "Päivitetty ohje työaikaleimauksiin",
                dateText = today.minusDays(6).format(FMT_FULL_DATE),
                htmlBody = if (en) {
                    "<p>If you forget to clock in or out, you can add a missing stamp directly from the Stamping tab.</p>"
                } else {
                    "<p>Unohtuneen leimauksen voi lisätä suoraan Leimaus-näkymän <b>Lisää puuttuva leimaus</b> -toiminnolla.</p>"
                }
            ),
            BulletinItem(
                title = if (en) "Planned maintenance window" else "Suunniteltu huoltokatko viikonloppuna",
                dateText = today.minusDays(14).format(FMT_FULL_DATE),
                htmlBody = if (en) {
                    "<p>Short maintenance break on Sunday between 02:00 and 03:00.</p>"
                } else {
                    "<p>Järjestelmässä on lyhyt huoltokatko sunnuntain vastaisena yönä klo 02.00–03.00.</p>"
                }
            )
        )
    }

"""
    if "fun generateDemoBulletins(" not in text and anchor in text:
        text = text.replace(anchor, demo_bulletins + anchor, 1)

    old_demo_remove = """            .remove("demo_language")
            .remove("demo_shift_variant")"""
    new_demo_remove = """            .remove("demo_language")
            .remove("demo_shift_variant")
            .remove("bulletin_request_deadlines_json")"""
    if '"bulletin_request_deadlines_json"' not in text and old_demo_remove in text:
        text = text.replace(old_demo_remove, new_demo_remove, 1)

    old_demo_exit_cal = "        CalendarSyncHelper.clearCachedShifts(appCtx)"
    new_demo_exit_cal = (
        "        CalendarSyncHelper.clearCachedShifts(appCtx)\n"
        "        NativeBulletinsSheet.clearDemoState()"
    )
    if "NativeBulletinsSheet.clearDemoState()" not in text and old_demo_exit_cal in text:
        text = text.replace(old_demo_exit_cal, new_demo_exit_cal, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] DemoModeHelper.kt: generateDemoBulletins() ja demosiivous")
        return True
    print("  [OK - jo sovellettu] DemoModeHelper.kt")
    return False


# 7. MainActivity.kt: esilataa tiedotteet ja toivetakarajat käynnistyksessä
def patch_main_activity(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    if "NumeronApiClient.loadKnownRequestDeadlines(this@MainActivity)" not in text:
        if "            ShiftRequestsHelper.preload(this@MainActivity)" in text:
            text = text.replace(
                "            ShiftRequestsHelper.preload(this@MainActivity)",
                "            ShiftRequestsHelper.preload(this@MainActivity)\n"
                "            NumeronApiClient.loadCachedBulletins(this@MainActivity)\n"
                "            NumeronApiClient.loadKnownRequestDeadlines(this@MainActivity)",
                1,
            )
        elif "            PeriodBalanceManager.preload(this@MainActivity)" in text:
            text = text.replace(
                "            PeriodBalanceManager.preload(this@MainActivity)",
                "            PeriodBalanceManager.preload(this@MainActivity)\n"
                "            NumeronApiClient.loadCachedBulletins(this@MainActivity)\n"
                "            NumeronApiClient.loadKnownRequestDeadlines(this@MainActivity)",
                1,
            )

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] MainActivity.kt: tiedotteiden ja takarajojen esilataus IO-säikeessä")
        return True
    print("  [OK - jo sovellettu] MainActivity.kt")
    return False


# 8. NativeStampView.kt: 4 viimeisintä leimausta + Tiedotteet-kortti + poistonappi
def patch_native_stamp_view(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    text = ensure_import_exact(text, "import android.text.TextUtils")

    old_comp = '        private const val PREFS_NAME = "NumeronPrefs"'
    new_comp = (
        '        private const val PREFS_NAME = "NumeronPrefs"\n'
        '        private const val INITIAL_VISIBLE_STAMPS = 4\n'
        '        private const val STAMPS_PAGE_STEP = 6\n'
        '        private const val BULLETINS_REFRESH_INTERVAL_MS = 5L * 60_000L'
    )
    if "INITIAL_VISIBLE_STAMPS" not in text and old_comp in text:
        text = text.replace(old_comp, new_comp, 1)

    old_jobs = """    private var loadJob: Job? = null
    private var moreStampsJob: Job? = null"""
    new_jobs = """    private var visibleStampsLimit: Int = INITIAL_VISIBLE_STAMPS
    private var lastRenderedVisibleLimit: Int = INITIAL_VISIBLE_STAMPS
    private var currentBulletins: List<BulletinItem> = emptyList()
    private var lastBulletinsFetchMs: Long = 0L
    private var loadJob: Job? = null
    private var moreStampsJob: Job? = null
    private var bulletinsJob: Job? = null"""
    if "private var bulletinsJob: Job? = null" not in text and old_jobs in text:
        text = text.replace(old_jobs, new_jobs, 1)

    old_cards = "    private val historyCard: LinearLayout"
    new_cards = """    private val historyCard: LinearLayout
    private val bulletinsCard: LinearLayout
    private val txtBulletinsCaption: TextView
    private val bulletinUnreadDot: View
    private val btnAllBulletins: Button
    private val bulletinLatestRow: LinearLayout
    private val txtBulletinLatestTitle: TextView
    private val txtBulletinLatestMeta: TextView
    private val imgBulletinChevron: ImageView
    private val btnDismissLatestBulletin: ImageButton"""
    if "private val bulletinsCard: LinearLayout" not in text and old_cards in text:
        text = text.replace(old_cards, new_cards, 1)
    elif "private val btnDismissLatestBulletin: ImageButton" not in text:
        text = text.replace(
            "    private val imgBulletinChevron: ImageView",
            "    private val imgBulletinChevron: ImageView\n    private val btnDismissLatestBulletin: ImageButton",
            1,
        )

    old_add_history = """        content.addView(historyCard, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        scroll.addView(content, FrameLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))"""

    new_add_history = """        content.addView(
            historyCard,
            LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(12)
            }
        )

        // === KORTTI 4: TIEDOTTEET ===
        bulletinsCard = LinearLayout(context).apply {
            orientation = VERTICAL
            setPadding(dp(16), dp(14), dp(16), dp(12))
            visibility = View.GONE
        }

        val bulletinsHeader = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, dp(6))
        }
        txtBulletinsCaption = TextView(context).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            setTypeface(null, Typeface.BOLD)
            letterSpacing = 0.08f
        }
        bulletinsHeader.addView(txtBulletinsCaption, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT))

        bulletinUnreadDot = View(context).apply {
            visibility = View.GONE
        }
        bulletinsHeader.addView(
            bulletinUnreadDot,
            LayoutParams(dp(7), dp(7)).apply {
                marginStart = dp(7)
            }
        )

        bulletinsHeader.addView(View(context), LayoutParams(0, 1, 1f))

        btnAllBulletins = Button(context).apply {
            isAllCaps = false
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            setTypeface(null, Typeface.BOLD)
            background = UiStyleHelper.rippleTransparentBg(context, 10f)
            setPadding(dp(8), dp(4), dp(4), dp(4))
            minHeight = 0
            minimumHeight = dp(32)
            minWidth = 0
            minimumWidth = 0
            setOnClickListener {
                val visible = NativeBulletinsSheet.filterVisibleBulletins(context, currentBulletins)
                if (visible.isEmpty()) return@setOnClickListener
                UiStyleHelper.performTickHaptic(it)
                NativeBulletinsSheet.showAllBulletinsSheet(context, currentBulletins) {
                    renderBulletinsCard()
                }
            }
        }
        bulletinsHeader.addView(btnAllBulletins, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT))
        bulletinsCard.addView(bulletinsHeader, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

        bulletinLatestRow = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = UiStyleHelper.rippleTransparentBg(context, 10f)
            setPadding(dp(4), dp(8), dp(0), dp(6))
            setOnClickListener {
                val latest = NativeBulletinsSheet.filterVisibleBulletins(context, currentBulletins).firstOrNull()
                    ?: return@setOnClickListener
                UiStyleHelper.performTickHaptic(it)
                NativeBulletinsSheet.showBulletinDetailSheet(
                    context = context,
                    item = latest,
                    onSeenChanged = { renderBulletinsCard() }
                )
            }
        }

        val bulletinTextCol = LinearLayout(context).apply {
            orientation = VERTICAL
        }
        txtBulletinLatestTitle = TextView(context).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f)
            setTypeface(null, Typeface.BOLD)
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
        }
        bulletinTextCol.addView(txtBulletinLatestTitle, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

        txtBulletinLatestMeta = TextView(context).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setPadding(0, dp(3), 0, 0)
            UiStyleHelper.applyTabularNums(this)
        }
        bulletinTextCol.addView(txtBulletinLatestMeta, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

        bulletinLatestRow.addView(bulletinTextCol, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))

        imgBulletinChevron = ImageView(context).apply {
            scaleType = ImageView.ScaleType.CENTER_INSIDE
        }
        bulletinLatestRow.addView(
            imgBulletinChevron,
            LayoutParams(dp(18), dp(18)).apply {
                marginStart = dp(6)
            }
        )

        btnDismissLatestBulletin = ImageButton(context).apply {
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            setOnClickListener {
                val latest = NativeBulletinsSheet.filterVisibleBulletins(context, currentBulletins).firstOrNull()
                    ?: return@setOnClickListener
                val en = DemoModeHelper.isEnglish(context)
                UiStyleHelper.performTickHaptic(it)
                NativeBulletinsSheet.hideBulletin(context, latest)
                renderBulletinsCard()
                Toast.makeText(
                    context,
                    if (en) "Bulletin hidden" else "Tiedote piilotettu",
                    Toast.LENGTH_SHORT
                ).show()
            }
        }
        bulletinLatestRow.addView(
            btnDismissLatestBulletin,
            LayoutParams(dp(34), dp(34)).apply {
                marginStart = dp(4)
            }
        )
        bulletinsCard.addView(bulletinLatestRow, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

        content.addView(bulletinsCard, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        scroll.addView(content, FrameLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))"""

    if "// === KORTTI 4: TIEDOTTEET ===" not in text and old_add_history in text:
        text = text.replace(old_add_history, new_add_history, 1)
    elif "btnDismissLatestBulletin = ImageButton(context)" not in text:
        text = text.replace(
            """            setOnClickListener {
                if (currentBulletins.isEmpty()) return@setOnClickListener
                UiStyleHelper.performTickHaptic(it)
                NativeBulletinsSheet.showAllBulletinsSheet(context, currentBulletins) {
                    renderBulletinsCard()
                }
            }""",
            """            setOnClickListener {
                val visible = NativeBulletinsSheet.filterVisibleBulletins(context, currentBulletins)
                if (visible.isEmpty()) return@setOnClickListener
                UiStyleHelper.performTickHaptic(it)
                NativeBulletinsSheet.showAllBulletinsSheet(context, currentBulletins) {
                    renderBulletinsCard()
                }
            }""",
            1,
        )
        text = text.replace(
            """            setOnClickListener {
                val latest = currentBulletins.firstOrNull() ?: return@setOnClickListener
                UiStyleHelper.performTickHaptic(it)
                NativeBulletinsSheet.showBulletinDetailSheet(
                    context = context,
                    item = latest,
                    onSeenChanged = { renderBulletinsCard() }
                )
            }""",
            """            setOnClickListener {
                val latest = NativeBulletinsSheet.filterVisibleBulletins(context, currentBulletins).firstOrNull()
                    ?: return@setOnClickListener
                UiStyleHelper.performTickHaptic(it)
                NativeBulletinsSheet.showBulletinDetailSheet(
                    context = context,
                    item = latest,
                    onSeenChanged = { renderBulletinsCard() }
                )
            }""",
            1,
        )
        text = text.replace(
            """        bulletinLatestRow.addView(
            imgBulletinChevron,
            LayoutParams(dp(18), dp(18)).apply {
                marginStart = dp(8)
            }
        )
        bulletinsCard.addView(bulletinLatestRow, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))""",
            """        bulletinLatestRow.addView(
            imgBulletinChevron,
            LayoutParams(dp(18), dp(18)).apply {
                marginStart = dp(6)
            }
        )

        btnDismissLatestBulletin = ImageButton(context).apply {
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            setOnClickListener {
                val latest = NativeBulletinsSheet.filterVisibleBulletins(context, currentBulletins).firstOrNull()
                    ?: return@setOnClickListener
                val en = DemoModeHelper.isEnglish(context)
                UiStyleHelper.performTickHaptic(it)
                NativeBulletinsSheet.hideBulletin(context, latest)
                renderBulletinsCard()
                Toast.makeText(
                    context,
                    if (en) "Bulletin hidden" else "Tiedote piilotettu",
                    Toast.LENGTH_SHORT
                ).show()
            }
        }
        bulletinLatestRow.addView(
            btnDismissLatestBulletin,
            LayoutParams(dp(34), dp(34)).apply {
                marginStart = dp(4)
            }
        )
        bulletinsCard.addView(bulletinLatestRow, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))""",
            1,
        )

    old_theme_history = """        historyCard.background = UiStyleHelper.cardCornerAccentBg(
            context = context,
            fillHex = card,
            radiusDp = 16f,
            accentHex = accent,
            strong = false
        )"""
    new_theme_history = """        historyCard.background = UiStyleHelper.cardCornerAccentBg(
            context = context,
            fillHex = card,
            radiusDp = 16f,
            accentHex = accent,
            strong = false
        )
        bulletinsCard.background = UiStyleHelper.cardCornerAccentBg(
            context = context,
            fillHex = card,
            radiusDp = 16f,
            accentHex = accent,
            strong = false
        )"""
    if "bulletinsCard.background =" not in text and old_theme_history in text:
        text = text.replace(old_theme_history, new_theme_history, 1)

    old_theme_latest = """        txtLatestCaption.setTextColor(mutedColor)
        btnShowMore.setTextColor(accentColor)"""
    new_theme_latest = """        txtLatestCaption.setTextColor(mutedColor)
        btnShowMore.setTextColor(accentColor)
        txtBulletinsCaption.setTextColor(mutedColor)
        btnAllBulletins.setTextColor(accentColor)
        txtBulletinLatestTitle.setTextColor(strongColor)
        txtBulletinLatestMeta.setTextColor(mutedColor)
        bulletinUnreadDot.background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(accentColor)
        }
        imgBulletinChevron.setImageDrawable(
            UiStyleHelper.tintedIconDrawable(context, R.drawable.ic_chevron_small, UiStyleHelper.textMutedHex(context))
        )
        btnDismissLatestBulletin.setImageDrawable(
            UiStyleHelper.tintedIconDrawable(context, R.drawable.ic_nav_close, UiStyleHelper.textMutedHex(context), 15)
        )
        btnDismissLatestBulletin.background = UiStyleHelper.rippleTransparentBg(context, 99f)"""
    if "txtBulletinsCaption.setTextColor(mutedColor)" not in text and old_theme_latest in text:
        text = text.replace(old_theme_latest, new_theme_latest, 1)
    elif "btnDismissLatestBulletin.setImageDrawable(" not in text:
        text = text.replace(
            """        imgBulletinChevron.setImageDrawable(
            UiStyleHelper.tintedIconDrawable(context, R.drawable.ic_chevron_small, UiStyleHelper.textMutedHex(context))
        )""",
            """        imgBulletinChevron.setImageDrawable(
            UiStyleHelper.tintedIconDrawable(context, R.drawable.ic_chevron_small, UiStyleHelper.textMutedHex(context))
        )
        btnDismissLatestBulletin.setImageDrawable(
            UiStyleHelper.tintedIconDrawable(context, R.drawable.ic_nav_close, UiStyleHelper.textMutedHex(context), 15)
        )
        btnDismissLatestBulletin.background = UiStyleHelper.rippleTransparentBg(context, 99f)""",
            1,
        )

    old_detach = """        loadJob?.cancel()
        moreStampsJob?.cancel()
        super.onDetachedFromWindow()"""
    new_detach = """        loadJob?.cancel()
        moreStampsJob?.cancel()
        bulletinsJob?.cancel()
        super.onDetachedFromWindow()"""
    if "moreStampsJob?.cancel()\n        bulletinsJob?.cancel()\n        super.onDetachedFromWindow()" not in text and old_detach in text:
        text = text.replace(old_detach, new_detach, 1)

    old_auto = """    fun performAutoStamp(wantIn: Boolean, onFinished: () -> Unit) {
        loadJob?.cancel()
        moreStampsJob?.cancel()"""
    new_auto = """    fun performAutoStamp(wantIn: Boolean, onFinished: () -> Unit) {
        loadJob?.cancel()
        moreStampsJob?.cancel()
        bulletinsJob?.cancel()"""
    if "fun performAutoStamp(wantIn: Boolean, onFinished: () -> Unit) {\n        loadJob?.cancel()\n        moreStampsJob?.cancel()\n        bulletinsJob?.cancel()" not in text and old_auto in text:
        text = text.replace(old_auto, new_auto, 1)

    old_loc = """        txtLatestCaption.text = if (en) "LATEST STAMPS" else "VIIMEISIMMÄT LEIMAUKSET"
        btnShowMore.text = if (en) "Show more" else "Näytä lisää"
        updateOptionsToggleText()"""
    new_loc = """        txtLatestCaption.text = if (en) "LATEST STAMPS" else "VIIMEISIMMÄT LEIMAUKSET"
        btnShowMore.text = if (en) "Show more" else "Näytä lisää"
        txtBulletinsCaption.text = if (en) "BULLETINS" else "TIEDOTTEET"
        btnDismissLatestBulletin.contentDescription = if (en) "Hide bulletin" else "Piilota tiedote"
        renderBulletinsCard()
        updateOptionsToggleText()"""
    if "txtBulletinsCaption.text =" not in text and old_loc in text:
        text = text.replace(old_loc, new_loc, 1)
    elif "btnDismissLatestBulletin.contentDescription =" not in text:
        text = text.replace(
            '        txtBulletinsCaption.text = if (en) "BULLETINS" else "TIEDOTTEET"\n        renderBulletinsCard()',
            '        txtBulletinsCaption.text = if (en) "BULLETINS" else "TIEDOTTEET"\n        btnDismissLatestBulletin.contentDescription = if (en) "Hide bulletin" else "Piilota tiedote"\n        renderBulletinsCard()',
            1,
        )

    old_render_check = """            lastRenderedCompletedKey == compKey &&
            lastRenderedClockInReady == clockInReady
        ) {"""
    new_render_check = """            lastRenderedCompletedKey == compKey &&
            lastRenderedClockInReady == clockInReady &&
            lastRenderedVisibleLimit == visibleStampsLimit
        ) {"""
    if "lastRenderedVisibleLimit == visibleStampsLimit" not in text and old_render_check in text:
        text = text.replace(old_render_check, new_render_check, 1)

    old_render_save = """        lastRenderedCompletedKey = compKey
        lastRenderedClockInReady = clockInReady
        renderState(state, comp)"""
    new_render_save = """        lastRenderedCompletedKey = compKey
        lastRenderedClockInReady = clockInReady
        lastRenderedVisibleLimit = visibleStampsLimit
        renderState(state, comp)"""
    if "lastRenderedVisibleLimit = visibleStampsLimit" not in text and old_render_save in text:
        text = text.replace(old_render_save, new_render_save, 1)

    old_epoch_reset = """            lastRenderedCompletedKey = null
            lastRenderedClockInReady = null
        }"""
    new_epoch_reset = """            lastRenderedCompletedKey = null
            lastRenderedClockInReady = null
            visibleStampsLimit = INITIAL_VISIBLE_STAMPS
            currentBulletins = emptyList()
            lastBulletinsFetchMs = 0L
        }"""
    if "lastBulletinsFetchMs = 0L" not in text and old_epoch_reset in text:
        text = text.replace(old_epoch_reset, new_epoch_reset, 1)

    old_demo_branch = """            val demoState = buildDemoState()
            currentState = demoState
            selectedReasonCodeId = demoState.defaultReasonCode
            renderStateIfChanged(demoState, forceRender = true)
            return"""
    new_demo_branch = """            currentBulletins = DemoModeHelper.generateDemoBulletins(context)
            renderBulletinsCard()
            val demoState = buildDemoState()
            currentState = demoState
            selectedReasonCodeId = demoState.defaultReasonCode
            renderStateIfChanged(demoState, forceRender = true)
            return"""
    if "DemoModeHelper.generateDemoBulletins(context)" not in text and old_demo_branch in text:
        text = text.replace(old_demo_branch, new_demo_branch, 1)

    old_blank_url = """            lastRenderedState = null
            btnPunch.isEnabled = true"""
    new_blank_url = """            lastRenderedState = null
            currentBulletins = emptyList()
            bulletinsCard.visibility = View.GONE
            btnPunch.isEnabled = true"""
    if "bulletinsCard.visibility = View.GONE" not in text and old_blank_url in text:
        text = text.replace(old_blank_url, new_blank_url, 1)

    old_fast_return = """            loadJob = scope.launch {
                val bal = withContext(Dispatchers.IO) { PeriodBalanceManager.computeCurrentPeriodBalance(context) }
                if (SessionCookieStore.sessionEpoch != epoch) return@launch
                cachedPeriodBalance = bal
                renderStateIfChanged(existing)
            }
            return"""
    new_fast_return = """            loadBulletinsAsync(forceNetwork = false, epoch = epoch)
            loadJob = scope.launch {
                val bal = withContext(Dispatchers.IO) { PeriodBalanceManager.computeCurrentPeriodBalance(context) }
                if (SessionCookieStore.sessionEpoch != epoch) return@launch
                cachedPeriodBalance = bal
                renderStateIfChanged(existing)
            }
            return"""
    if "loadBulletinsAsync(forceNetwork = false, epoch = epoch)" not in text and old_fast_return in text:
        text = text.replace(old_fast_return, new_fast_return, 1)

    old_disk_load = """                val bal = PeriodBalanceManager.computeCurrentPeriodBalance(context)
                arrayOf<Any?>(diskState, diskMs, nextShift, bal, shifts)
            }
            if (SessionCookieStore.sessionEpoch != epoch) return@launch

            cached = diskResult[0] as? StampingPageState
            cachedAtMs = (diskResult[1] as? Long) ?: 0L
            cachedNextShiftText = diskResult[2] as? String
            cachedPeriodBalance = diskResult[3] as? PeriodBalanceResult
            @Suppress("UNCHECKED_CAST")
            cachedWorkShifts = diskResult[4] as? List<WorkShift>"""

    new_disk_load = """                val bal = PeriodBalanceManager.computeCurrentPeriodBalance(context)
                val cachedBuls = if (currentBulletins.isEmpty()) {
                    NumeronApiClient.loadCachedBulletins(context)
                } else {
                    currentBulletins
                }
                arrayOf<Any?>(diskState, diskMs, nextShift, bal, shifts, cachedBuls)
            }
            if (SessionCookieStore.sessionEpoch != epoch) return@launch

            cached = diskResult[0] as? StampingPageState
            cachedAtMs = (diskResult[1] as? Long) ?: 0L
            cachedNextShiftText = diskResult[2] as? String
            cachedPeriodBalance = diskResult[3] as? PeriodBalanceResult
            @Suppress("UNCHECKED_CAST")
            cachedWorkShifts = diskResult[4] as? List<WorkShift>
            @Suppress("UNCHECKED_CAST")
            val diskBulletins = diskResult[5] as? List<BulletinItem>
            if (diskBulletins != null && currentBulletins.isEmpty()) {
                currentBulletins = diskBulletins
            }
            renderBulletinsCard()"""

    if "val diskBulletins = diskResult[5]" not in text and old_disk_load in text:
        text = text.replace(old_disk_load, new_disk_load, 1)

    old_fetch_fresh = "            val fresh = NumeronApiClient.fetchStampingState(context, forceRefreshSession = false)"
    new_fetch_fresh = (
        "            loadBulletinsAsync(forceNetwork = forceNetwork, epoch = epoch)\n"
        "            val fresh = NumeronApiClient.fetchStampingState(context, forceRefreshSession = false)"
    )
    if "loadBulletinsAsync(forceNetwork = forceNetwork, epoch = epoch)" not in text and old_fetch_fresh in text:
        text = text.replace(old_fetch_fresh, new_fetch_fresh, 1)

    old_render_stamps = """        renderStampsTable(state.latestStamps)
        btnShowMore.visibility = if (state.hasMoreStamps) View.VISIBLE else View.GONE"""
    new_render_stamps = """        renderStampsTable(state.latestStamps.take(visibleStampsLimit))
        val hasMoreToReveal = state.latestStamps.size > visibleStampsLimit || state.hasMoreStamps
        btnShowMore.visibility = if (hasMoreToReveal) View.VISIBLE else View.GONE"""
    if "state.latestStamps.take(visibleStampsLimit)" not in text and old_render_stamps in text:
        text = text.replace(old_render_stamps, new_render_stamps, 1)

    old_load_more = """    private fun loadMoreStamps() {
        val state = currentState ?: return
        val epoch = SessionCookieStore.sessionEpoch
        val en = DemoModeHelper.isEnglish(context)
        val nextTake = state.currentTake + 6"""

    new_load_more = """    private fun renderBulletinsCard() {
        val items = NativeBulletinsSheet.filterVisibleBulletins(context, currentBulletins)
        if (items.isEmpty()) {
            bulletinsCard.visibility = View.GONE
            return
        }
        val en = DemoModeHelper.isEnglish(context)
        val latest = items.first()
        txtBulletinsCaption.text = if (en) "BULLETINS" else "TIEDOTTEET"
        val unread = NativeBulletinsSheet.isLatestBulletinUnread(context, latest)
        bulletinUnreadDot.visibility = if (unread) View.VISIBLE else View.GONE
        btnAllBulletins.text = if (items.size > 1) {
            if (en) "Show all (${items.size})" else "Näytä kaikki (${items.size})"
        } else {
            if (en) "Show all" else "Näytä kaikki"
        }
        txtBulletinLatestTitle.text = latest.title.ifBlank { if (en) "Bulletin" else "Tiedote" }
        val tapHint = if (en) "Tap to read" else "Napauta lukeaksesi"
        txtBulletinLatestMeta.text = if (latest.dateText.isNotBlank()) {
            "${latest.dateText}  •  $tapHint"
        } else {
            tapHint
        }
        bulletinsCard.visibility = View.VISIBLE
    }

    private fun loadBulletinsAsync(forceNetwork: Boolean, epoch: Long) {
        if (DemoModeHelper.isDemoEnabled(context)) return
        val nowMs = System.currentTimeMillis()
        if (!forceNetwork && lastBulletinsFetchMs > 0L && (nowMs - lastBulletinsFetchMs) < BULLETINS_REFRESH_INTERVAL_MS) {
            return
        }
        bulletinsJob?.cancel()
        bulletinsJob = scope.launch {
            val fetched = NumeronApiClient.fetchBulletins(context)
            if (SessionCookieStore.sessionEpoch != epoch || DemoModeHelper.isDemoEnabled(context)) {
                return@launch
            }
            if (fetched != null) {
                lastBulletinsFetchMs = System.currentTimeMillis()
                currentBulletins = fetched
                renderBulletinsCard()
            }
        }
    }

    private fun loadMoreStamps() {
        val state = currentState ?: return
        visibleStampsLimit += STAMPS_PAGE_STEP
        if (DemoModeHelper.isDemoEnabled(context) ||
            !state.hasMoreStamps ||
            state.latestStamps.size >= visibleStampsLimit
        ) {
            renderStateIfChanged(state, forceRender = true)
            return
        }
        val epoch = SessionCookieStore.sessionEpoch
        val en = DemoModeHelper.isEnglish(context)
        val nextTake = maxOf(state.currentTake + STAMPS_PAGE_STEP, visibleStampsLimit)"""

    if "private fun renderBulletinsCard()" not in text and old_load_more in text:
        text = text.replace(old_load_more, new_load_more, 1)
    elif "val items = NativeBulletinsSheet.filterVisibleBulletins(context, currentBulletins)" not in text:
        text = text.replace(
            "    private fun renderBulletinsCard() {\n        val items = currentBulletins",
            "    private fun renderBulletinsCard() {\n        val items = NativeBulletinsSheet.filterVisibleBulletins(context, currentBulletins)",
            1,
        )

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] NativeStampView.kt: 4 viimeisintä leimausta + Tiedotteet-kortti + poistonappi")
        return True
    print("  [OK - jo sovellettu] NativeStampView.kt")
    return False


# 9. NativeShiftsView.kt
def patch_native_shifts_view(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    old_render_key = '        val reqCacheTs = ShiftRequestsHelper.getRequestsCacheTimestamp(context)\n        return "$displayedMonth|$en|$isDemo|$themeKey|$tinted|$morningRgb|$highlightOther|$homeUnit|$eveningRgb|$nightRgb|$showPeriods|$showHolidays|$showShortRest|$balanceEnabled|$balVer|$currentMonthLoaded|${adjacentLoadedMonths.size}|$anchor|$openChangesKey|$reqCacheTs|${LocalDate.now()}"'
    new_render_key = '        val reqCacheTs = ShiftRequestsHelper.getRequestsCacheTimestamp(context)\n        val dlVer = NumeronCacheStore.requestDeadlinesVersion\n        return "$displayedMonth|$en|$isDemo|$themeKey|$tinted|$morningRgb|$highlightOther|$homeUnit|$eveningRgb|$nightRgb|$showPeriods|$showHolidays|$showShortRest|$balanceEnabled|$balVer|$currentMonthLoaded|${adjacentLoadedMonths.size}|$anchor|$openChangesKey|$reqCacheTs|$dlVer|${LocalDate.now()}"'
    if "NumeronCacheStore.requestDeadlinesVersion" not in text and old_render_key in text:
        text = text.replace(old_render_key, new_render_key, 1)

    old_period_right = """                    topLine.addView(
                        hTv,
                        LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f).apply {
                            marginStart = dp(6)
                        }
                    )
                }
                periodContent.addView(topLine, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))"""

    new_period_right = """                    topLine.addView(
                        hTv,
                        LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f).apply {
                            marginStart = dp(6)
                        }
                    )
                } else {
                    val periodDeadline = ShiftDomainUtils.findRequestDeadlineForDate(context, periodStart)
                    if (periodDeadline != null) {
                        val dlShort = periodDeadline.deadlineDate.format(FMT_SHORT_DATE)
                        val isClosed = today.isAfter(periodDeadline.deadlineDate)
                        val daysLeft = ChronoUnit.DAYS.between(today, periodDeadline.deadlineDate)
                        val dlLabel = if (isClosed) {
                            if (en) "Requests closed $dlShort" else "Toiveet suljettu $dlShort"
                        } else {
                            if (en) "Requests by $dlShort" else "Toiveet $dlShort asti"
                        }
                        val dlColor = when {
                            isClosed -> textMutedColor
                            daysLeft <= 3L -> Color.parseColor(UiStyleHelper.warningIconHex(context))
                            else -> periodAccentColor
                        }
                        val dlTv = TextView(context).apply {
                            text = dlLabel
                            gravity = Gravity.END
                            setTextColor(dlColor)
                            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f)
                            setTypeface(null, if (isClosed) Typeface.NORMAL else Typeface.BOLD)
                            maxLines = 1
                            ellipsize = TextUtils.TruncateAt.END
                            UiStyleHelper.applyTabularNums(this)
                        }
                        topLine.addView(
                            dlTv,
                            LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f).apply {
                                marginStart = dp(6)
                            }
                        )
                    }
                }
                periodContent.addView(topLine, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))"""

    if "val periodDeadline = ShiftDomainUtils.findRequestDeadlineForDate(context, periodStart)" not in text and old_period_right in text:
        text = text.replace(old_period_right, new_period_right, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] NativeShiftsView.kt: toiveiden takaraja jakso-otsikossa ja render-avain")
        return True
    print("  [OK - jo sovellettu] NativeShiftsView.kt")
    return False


# 10. NativeShiftsDialogs.kt
def patch_native_shifts_dialogs(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    text = ensure_import_exact(text, "import java.time.temporal.ChronoUnit")

    old_summary_end = """    } else {
        summaryBox.addView(
            TextView(context).apply {
                text = if (en) "No shifts loaded for this period yet" else "Ei ladattuja vuoroja tälle jaksolle"
                setTextColor(Color.parseColor(UiStyleHelper.textMutedHex(context)))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            }
        )
    }
    root.addView(
        summaryBox,"""

    new_summary_end = """    } else {
        summaryBox.addView(
            TextView(context).apply {
                text = if (en) "No shifts loaded for this period yet" else "Ei ladattuja vuoroja tälle jaksolle"
                setTextColor(Color.parseColor(UiStyleHelper.textMutedHex(context)))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            }
        )
    }
    val periodDeadline = ShiftDomainUtils.findRequestDeadlineForDate(context, periodStart)
    if (periodDeadline != null) {
        val today = LocalDate.now()
        val dlDateStr = periodDeadline.deadlineDate.format(FMT_DATE_SINGLE)
        val isClosed = today.isAfter(periodDeadline.deadlineDate)
        val daysLeft = ChronoUnit.DAYS.between(today, periodDeadline.deadlineDate)
        val dlText = when {
            isClosed -> if (en) {
                "Request deadline ended on $dlDateStr"
            } else {
                "Toiveiden jättöaika päättyi $dlDateStr"
            }
            daysLeft == 0L -> if (en) {
                "Request deadline: today ($dlDateStr)"
            } else {
                "Toiveiden jättöaika: tänään ($dlDateStr)"
            }
            else -> if (en) {
                "Request deadline: $dlDateStr ($daysLeft d left)"
            } else {
                "Toiveiden jättöaika: $dlDateStr mennessä ($daysLeft pv jäljellä)"
            }
        }
        val dlColorHex = when {
            isClosed -> UiStyleHelper.textMutedHex(context)
            daysLeft <= 3L -> UiStyleHelper.warningIconHex(context)
            else -> UiStyleHelper.accentHex(context)
        }
        summaryBox.addView(
            TextView(context).apply {
                text = dlText
                setTextColor(Color.parseColor(dlColorHex))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                setTypeface(null, if (isClosed) Typeface.NORMAL else Typeface.BOLD)
                setPadding(0, dp(6), 0, 0)
                UiStyleHelper.applyTabularNums(this)
            }
        )
    }
    root.addView(
        summaryBox,"""

    if "val periodDeadline = ShiftDomainUtils.findRequestDeadlineForDate(context, periodStart)" not in text and old_summary_end in text:
        text = text.replace(old_summary_end, new_summary_end, 1)

    old_day_action_row = """    val dayActionRow = LinearLayout(context).apply {
        orientation = HORIZONTAL
    }
    dayActionRow.addView(btnAddReq, LayoutParams(0, dp(44), 1f).apply { marginEnd = dp(8) })
    dayActionRow.addView(btnShowDay, LayoutParams(0, dp(44), 1f))
    root.addView(dayActionRow, LayoutParams(LayoutParams.MATCH_PARENT, dp(44)))"""

    new_day_action_row = """    val dayDeadline = ShiftDomainUtils.findRequestDeadlineForDate(context, date)
    if (dayDeadline != null && isRequestDayAllowed) {
        val today = LocalDate.now()
        val dlDateStr = dayDeadline.deadlineDate.format(FMT_DATE_SINGLE)
        val daysLeft = ChronoUnit.DAYS.between(today, dayDeadline.deadlineDate)
        val dlHint = if (daysLeft == 0L) {
            if (en) "Request deadline: today ($dlDateStr)" else "Toiveiden jättöaika: tänään ($dlDateStr)"
        } else {
            if (en) "Requests open until $dlDateStr" else "Toiveet $dlDateStr mennessä"
        }
        val dlHintColor = if (daysLeft <= 3L) {
            UiStyleHelper.warningIconHex(context)
        } else {
            UiStyleHelper.textMutedHex(context)
        }
        root.addView(
            TextView(context).apply {
                text = dlHint
                setTextColor(Color.parseColor(dlHintColor))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                setTypeface(null, if (daysLeft <= 3L) Typeface.BOLD else Typeface.NORMAL)
                setPadding(dp(2), 0, dp(2), dp(6))
                UiStyleHelper.applyTabularNums(this)
            },
            LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT)
        )
    }
    val dayActionRow = LinearLayout(context).apply {
        orientation = HORIZONTAL
    }
    dayActionRow.addView(btnAddReq, LayoutParams(0, dp(44), 1f).apply { marginEnd = dp(8) })
    dayActionRow.addView(btnShowDay, LayoutParams(0, dp(44), 1f))
    root.addView(dayActionRow, LayoutParams(LayoutParams.MATCH_PARENT, dp(44)))"""

    if "val dayDeadline = ShiftDomainUtils.findRequestDeadlineForDate(context, date)" not in text and old_day_action_row in text:
        text = text.replace(old_day_action_row, new_day_action_row, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] NativeShiftsDialogs.kt: toiveiden takaraja jakson yhteenvedossa ja päiväkortissa")
        return True
    print("  [OK - jo sovellettu] NativeShiftsDialogs.kt")
    return False


def main() -> int:
    pkg = find_pkg_dir()
    if pkg is None:
        print("[VIRHE] Paketinhakemistoa fi/numeron/vuorovahti ei löytynyt.")
        return 1

    changed = 0
    sheet_path = pkg / "NativeBulletinsSheet.kt"
    if write_if_changed(sheet_path, NATIVE_BULLETINS_SHEET_KT):
        print(f"  [LUOTU/PÄIVITETTY] {sheet_path}")
        changed += 1
    else:
        print(f"  [OK - jo ajantasalla] {sheet_path}")

    tasks = [
        ("NumeronApiModels.kt", patch_api_models),
        ("ShiftDomainUtils.kt", patch_shift_domain_utils),
        ("NumeronCacheStore.kt", patch_cache_store),
        ("NumeronApiClient.kt", patch_api_client),
        ("BackgroundAuthHelper.kt", patch_background_auth),
        ("DemoModeHelper.kt", patch_demo_mode),
        ("MainActivity.kt", patch_main_activity),
        ("NativeStampView.kt", patch_native_stamp_view),
        ("NativeShiftsView.kt", patch_native_shifts_view),
        ("NativeShiftsDialogs.kt", patch_native_shifts_dialogs),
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
