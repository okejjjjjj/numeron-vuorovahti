#!/usr/bin/env python3
# Numeron Vuorovahti - Vuorovahdin omien tiedotteiden kortti leimaussivulle (patch.py)
#
# 1. AppAnnouncementsHelper.kt (uusi):
#    - Kevyt, verkkoyhteydetön ja helposti laajennettava tiedotejärjestelmä sovelluksen omille
#      ajastetuille tiedotteille (kuten Numeronin tiedotteet, mutta oma selkeä tila).
#    - Ensimmäisenä tiedotteena vuosikoostemuistutus 15.12.–15.1., joka kertoo ohjeet mistä
#      vuosikooste löytyy (Vuorot → ⋯ → Vuosi- ja työmatkakooste) ja tarjoaa suoran
#      "Avaa vuoden YYYY vuosikooste" -painikkeen.
#    - Käyttäjä voi piilottaa tiedotteen joko kortin ×-napista tai lukukortin "Piilota"-napista;
#      piilotus tallentuu kausikohtaisesti tunnisteella `yearly_report_YYYY` (demotilassa
#      muistissa ja nollautuu demosta poistuttaessa).
# 2. NativeStampView.kt:
#    - Lisää leimaussivulle kortin 5 (`appBulletinsCard`) Numeronin tiedotteiden tyyliin
#      (lukemattoman piste, ×-piilotus, lukukortti, teeman ja kielen päivitys).
#    - Kaikki värit tulevat 100 % UiStyleHelperistä (vaalea / tumma / AMOLED).
# 3. DemoModeHelper.kt & SettingsSystemHelper.kt:
#    - Nollaa demotilan piilotustilan demosta poistuttaessa ja tietojen täysnollauksessa.
# 4. values/strings.xml & values-fi/strings.xml:
#    - Lisää lokalisoidut tekstit suomeksi ja englanniksi.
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


APP_ANNOUNCEMENTS_HELPER_KT = r'''package fi.numeron.vuorovahti

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.widget.Button
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.LinearLayout.HORIZONTAL
import android.widget.LinearLayout.LayoutParams
import android.widget.LinearLayout.VERTICAL
import android.widget.TextView
import android.widget.Toast
import java.time.LocalDate

/**
 * Kevyt ja helposti laajennettava apuluokka Numeron Vuorovahdin omille tiedotteille leimaussivulla.
 * Ei tee verkkopyyntöjä; ajastetut tiedotteet määritellään paikallisesti `getActiveAnnouncements`-metodissa.
 */
internal object AppAnnouncementsHelper {

    private const val PREF_HIDDEN_IDS = "hidden_app_announcement_ids"
    private const val PREF_SEEN_IDS = "seen_app_announcement_ids"

    private val stateLock = Any()
    private val demoHiddenIds = HashSet<String>()
    private val demoSeenIds = HashSet<String>()

    data class AppAnnouncement(
        val id: String,
        val title: String,
        val dateBadge: String,
        val bodyText: String,
        val actionLabel: String? = null,
        val onAction: ((Context) -> Unit)? = null
    )

    /**
     * Palauttaa tällä hetkellä ajankohtaiset Vuorovahdin omat tiedotteet.
     * Uusia tiedotteita voi lisätä tähän listaan kevyesti päivämäärä- tai versioehdoilla.
     */
    fun getActiveAnnouncements(
        context: Context,
        today: LocalDate = LocalDate.now()
    ): List<AppAnnouncement> {
        val list = ArrayList<AppAnnouncement>(2)

        // Vuosikoostetiedote: aktiivinen 15.12. – 15.1.
        val isYearlyWindow = (today.monthValue == 12 && today.dayOfMonth >= 15) ||
            (today.monthValue == 1 && today.dayOfMonth <= 15)
        if (isYearlyWindow) {
            val reportYear = if (today.monthValue == 12) today.year else today.year - 1
            list.add(
                AppAnnouncement(
                    id = "yearly_report_$reportYear",
                    title = DemoModeHelper.str(context, R.string.app_ann_yearly_title, reportYear),
                    dateBadge = DemoModeHelper.str(context, R.string.app_ann_yearly_badge),
                    bodyText = DemoModeHelper.str(context, R.string.app_ann_yearly_body, reportYear),
                    actionLabel = DemoModeHelper.str(context, R.string.app_ann_yearly_open_btn, reportYear),
                    onAction = { ctx -> YearlyReportHelper.showDialog(ctx, reportYear) }
                )
            )
        }

        return list
    }

    private fun getHiddenIds(context: Context): Set<String> {
        if (DemoModeHelper.isDemoEnabled(context)) {
            return synchronized(stateLock) { demoHiddenIds.toSet() }
        }
        return synchronized(stateLock) {
            context.applicationContext
                .numeronPrefs()
                .getStringSet(PREF_HIDDEN_IDS, null)
                ?.toSet()
                .orEmpty()
        }
    }

    private fun getSeenIds(context: Context): Set<String> {
        if (DemoModeHelper.isDemoEnabled(context)) {
            return synchronized(stateLock) { demoSeenIds.toSet() }
        }
        return synchronized(stateLock) {
            context.applicationContext
                .numeronPrefs()
                .getStringSet(PREF_SEEN_IDS, null)
                ?.toSet()
                .orEmpty()
        }
    }

    fun getVisibleAnnouncements(
        context: Context,
        today: LocalDate = LocalDate.now()
    ): List<AppAnnouncement> {
        val active = getActiveAnnouncements(context, today)
        if (active.isEmpty()) return emptyList()
        val hidden = getHiddenIds(context)
        if (hidden.isEmpty()) return active
        return active.filterNot { it.id in hidden }
    }

    fun isUnread(context: Context, item: AppAnnouncement): Boolean {
        return item.id !in getSeenIds(context)
    }

    fun markSeen(context: Context, item: AppAnnouncement) {
        if (DemoModeHelper.isDemoEnabled(context)) {
            synchronized(stateLock) { demoSeenIds.add(item.id) }
            return
        }
        synchronized(stateLock) {
            val prefs = context.applicationContext.numeronPrefs()
            val updated = HashSet(prefs.getStringSet(PREF_SEEN_IDS, null).orEmpty())
            if (updated.add(item.id)) {
                prefs.edit().putStringSet(PREF_SEEN_IDS, updated).apply()
            }
        }
    }

    fun hideAnnouncement(context: Context, item: AppAnnouncement) {
        if (DemoModeHelper.isDemoEnabled(context)) {
            synchronized(stateLock) {
                demoHiddenIds.add(item.id)
                demoSeenIds.add(item.id)
            }
            return
        }
        synchronized(stateLock) {
            val prefs = context.applicationContext.numeronPrefs()
            val updatedHidden = HashSet(prefs.getStringSet(PREF_HIDDEN_IDS, null).orEmpty())
            val updatedSeen = HashSet(prefs.getStringSet(PREF_SEEN_IDS, null).orEmpty())
            updatedHidden.add(item.id)
            updatedSeen.add(item.id)
            prefs.edit()
                .putStringSet(PREF_HIDDEN_IDS, updatedHidden)
                .putStringSet(PREF_SEEN_IDS, updatedSeen)
                .apply()
        }
    }

    fun clearDemoState() {
        synchronized(stateLock) {
            demoHiddenIds.clear()
            demoSeenIds.clear()
        }
    }

    fun showAnnouncementDetailSheet(
        context: Context,
        item: AppAnnouncement,
        onDismissReturn: (() -> Unit)? = null,
        onStateChanged: (() -> Unit)? = null
    ) {
        val dp = { v: Int -> UiStyleHelper.dp(context, v) }
        val accentHex = UiStyleHelper.accentHex(context)
        val accentColor = UiStyleHelper.parseColorCached(accentHex)
        val strongColor = UiStyleHelper.parseColorCached(UiStyleHelper.textStrongHex(context))
        val primaryColor = UiStyleHelper.parseColorCached(UiStyleHelper.textPrimaryHex(context))
        val secondaryColor = UiStyleHelper.parseColorCached(UiStyleHelper.textSecondaryHex(context))
        val mutedColor = UiStyleHelper.parseColorCached(UiStyleHelper.textMutedHex(context))
        val cardAltHex = UiStyleHelper.cardAltHex(context)
        val btnBgHex = UiStyleHelper.headerCellHex(context)
        val (negBg, negBd, negFg) = UiStyleHelper.negativeColors(context)

        markSeen(context, item)
        onStateChanged?.invoke()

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
                text = DemoModeHelper.str(context, R.string.app_ann_sheet_kicker)
                setTextColor(accentColor)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                setTypeface(typeface, Typeface.BOLD)
                letterSpacing = 0.08f
            },
            LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f)
        )
        if (item.dateBadge.isNotBlank()) {
            topRow.addView(
                TextView(context).apply {
                    text = item.dateBadge
                    setTextColor(mutedColor)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                    UiStyleHelper.applyTabularNums(this)
                }
            )
        }
        root.addView(topRow, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

        root.addView(
            TextView(context).apply {
                text = item.title
                setTextColor(strongColor)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 18f)
                setTypeface(typeface, Typeface.BOLD)
                setPadding(0, dp(6), 0, dp(14))
            },
            LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT)
        )

        val bodyCard = LinearLayout(context).apply {
            orientation = VERTICAL
            background = UiStyleHelper.hairlineBg(context, cardAltHex, 14f)
            setPadding(dp(14), dp(12), dp(14), dp(12))
        }
        bodyCard.addView(
            TextView(context).apply {
                text = item.bodyText
                setTextColor(primaryColor)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                setLineSpacing(0f, 1.3f)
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
        var navigatingAway = false
        val returnOnDismiss = (onDismissReturn != null)
        dialog.setOnDismissListener {
            if (returnOnDismiss && !navigatingAway) {
                onDismissReturn?.invoke()
            }
        }

        val actionLabel = item.actionLabel
        val onAction = item.onAction
        if (!actionLabel.isNullOrBlank() && onAction != null) {
            val btnAction = Button(context).apply {
                text = actionLabel
                isAllCaps = false
                setTextColor(Color.WHITE)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                setTypeface(typeface, Typeface.BOLD)
                background = UiStyleHelper.rippleHairlineBg(context, accentHex, 12f, strokeHex = null)
                UiStyleHelper.attachPressScale(this)
                setOnClickListener {
                    UiStyleHelper.performTickHaptic(it)
                    navigatingAway = true
                    dialog.dismiss()
                    onAction.invoke(context)
                }
            }
            root.addView(
                btnAction,
                LayoutParams(LayoutParams.MATCH_PARENT, dp(44)).apply {
                    bottomMargin = dp(10)
                }
            )
        }

        val actionRow = LinearLayout(context).apply {
            orientation = HORIZONTAL
        }
        val btnHide = Button(context).apply {
            text = DemoModeHelper.str(context, R.string.ui_44ffe2dc)
            isAllCaps = false
            setTextColor(UiStyleHelper.parseColorCached(negFg))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            setTypeface(typeface, Typeface.BOLD)
            background = UiStyleHelper.rippleHairlineBg(context, negBg, 12f, strokeHex = negBd)
            setOnClickListener {
                UiStyleHelper.performTickHaptic(it)
                hideAnnouncement(context, item)
                onStateChanged?.invoke()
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

    fun showAllAnnouncementsSheet(
        context: Context,
        onStateChanged: (() -> Unit)? = null
    ) {
        val initialVisible = getVisibleAnnouncements(context)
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

        val listHost = LinearLayout(context).apply { orientation = VERTICAL }
        root.addView(listHost, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

        val dialog = UiStyleHelper.createBottomSheetDialog(context, root, accentHex = accentHex)

        fun renderList() {
            val visible = getVisibleAnnouncements(context)
            if (visible.isEmpty()) {
                dialog.dismiss()
                return
            }
            headerTv.text = DemoModeHelper.str(context, R.string.app_ann_all_kicker, visible.size)
            listHost.removeAllViews()

            for ((i, item) in visible.withIndex()) {
                val preview = item.bodyText.replace("\n", " ").trim()
                val row = LinearLayout(context).apply {
                    orientation = HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    background = UiStyleHelper.rippleHairlineBg(context, cardAltHex, 14f)
                    setPadding(dp(14), dp(12), dp(8), dp(12))
                    setOnClickListener {
                        UiStyleHelper.performTickHaptic(it)
                        dialog.dismiss()
                        showAnnouncementDetailSheet(
                            context = context,
                            item = item,
                            onDismissReturn = { showAllAnnouncementsSheet(context, onStateChanged) },
                            onStateChanged = onStateChanged
                        )
                    }
                }

                val textCol = LinearLayout(context).apply { orientation = VERTICAL }
                textCol.addView(
                    TextView(context).apply {
                        text = item.title
                        setTextColor(strongColor)
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f)
                        setTypeface(typeface, Typeface.BOLD)
                        maxLines = 2
                        ellipsize = TextUtils.TruncateAt.END
                    },
                    LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT)
                )
                if (item.dateBadge.isNotBlank()) {
                    textCol.addView(
                        TextView(context).apply {
                            text = item.dateBadge
                            setTextColor(mutedColor)
                            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                            setPadding(0, dp(2), 0, 0)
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
                    LayoutParams(dp(18), dp(18)).apply { marginStart = dp(6) }
                )
                row.addView(
                    ImageButton(context).apply {
                        setImageDrawable(UiStyleHelper.tintedIconDrawable(context, R.drawable.ic_nav_close, mutedHex, 15))
                        background = UiStyleHelper.rippleTransparentBg(context, 99f)
                        scaleType = ImageView.ScaleType.CENTER_INSIDE
                        contentDescription = DemoModeHelper.str(context, R.string.ui_d6f3ec95)
                        setOnClickListener {
                            UiStyleHelper.performTickHaptic(it)
                            hideAnnouncement(context, item)
                            onStateChanged?.invoke()
                            Toast.makeText(
                                context,
                                DemoModeHelper.str(context, R.string.ui_4ecdda68),
                                Toast.LENGTH_SHORT
                            ).show()
                            renderList()
                        }
                    },
                    LayoutParams(dp(34), dp(34)).apply { marginStart = dp(4) }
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
}
'''

EN_STRINGS = [
    ("app_ann_card_caption", "VUOROVAHTI NOTICE"),
    ("app_ann_sheet_kicker", "VUOROVAHTI NOTICE"),
    ("app_ann_all_kicker", "VUOROVAHTI NOTICES (%1$d)"),
    ("app_ann_yearly_badge", "Vuorovahti"),
    ("app_ann_yearly_title", "Your %1$d Yearly Report is ready"),
    (
        "app_ann_yearly_body",
        "Your %1$d work hours, shift split, traveled commutes, and year fun facts are ready to review.\\n\\n"
        "You can find the report anytime via:\\n"
        "Shifts tab → top-right menu (⋯) → Yearly &amp; commute report.\\n\\n"
        "You can also open it directly using the button below, or hide this notice.",
    ),
    ("app_ann_yearly_open_btn", "Open %1$d Yearly Report"),
]

FI_STRINGS = [
    ("app_ann_card_caption", "VUOROVAHDIN TIEDOTE"),
    ("app_ann_sheet_kicker", "VUOROVAHDIN TIEDOTE"),
    ("app_ann_all_kicker", "VUOROVAHDIN TIEDOTTEET (%1$d)"),
    ("app_ann_yearly_badge", "Vuorovahti"),
    ("app_ann_yearly_title", "Vuoden %1$d vuosikooste on valmiina"),
    (
        "app_ann_yearly_body",
        "Vuoden %1$d työtunnit, vuorojakauma, kuljetut työmatkat ja vuoden nippelit ovat nyt tarkasteltavissa.\\n\\n"
        "Löydät vuosikoosteen milloin tahansa näin:\\n"
        "Vuorot-välilehti → oikean yläkulman valikko (⋯) → Vuosi- ja työmatkakooste.\\n\\n"
        "Voit myös avata koosteen suoraan alla olevasta painikkeesta tai piilottaa tämän tiedotteen.",
    ),
    ("app_ann_yearly_open_btn", "Avaa vuoden %1$d vuosikooste"),
]


def patch_strings_xml(path: Path, entries: list[tuple[str, str]], label: str) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text
    to_append = []
    for k, v in entries:
        line = f'    <string name="{k}">{v}</string>'
        pat = re.compile(rf'^[ \t]*<string name="{re.escape(k)}"[^>]*>.*?</string>[ \t]*$', re.MULTILINE | re.DOTALL)
        if pat.search(text):
            text = pat.sub(lambda _m, rep=line: rep, text, count=1)
        else:
            to_append.append(line + "\n")
    if to_append:
        if "</resources>" not in text:
            print(f"  [VIRHE] </resources> ei löytynyt: {label}")
            return False
        text = text.replace("</resources>", "".join(to_append) + "</resources>", 1)
    if text != orig:
        write_text_keep_nl(path, text, nl)
        print(f"  [PÄIVITETTY] {label}")
        return True
    print(f"  [OK - jo sovellettu] {label}")
    return False


def write_announcements_helper(path: Path) -> bool:
    norm_new = APP_ANNOUNCEMENTS_HELPER_KT.replace("\r\n", "\n")
    if path.exists():
        cur, nl = read_text_keep_nl(path)
        if cur == norm_new:
            print("  [OK - jo sovellettu] AppAnnouncementsHelper.kt")
            return False
        write_text_keep_nl(path, norm_new, nl)
        print("  [PÄIVITETTY] AppAnnouncementsHelper.kt")
        return True
    path.write_text(norm_new, encoding="utf-8", newline="\n")
    print("  [LUOTU] AppAnnouncementsHelper.kt")
    return True


def patch_native_stamp_view(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    if "private val appBulletinsCard: LinearLayout" in text and "private fun renderAppBulletinsCard()" in text:
        print("  [OK - jo sovellettu] NativeStampView.kt")
        return False

    # 1. Kentät
    anchor_fields = "    private val btnDismissLatestBulletin: ImageButton\n"
    new_fields = anchor_fields + """    private val appBulletinsCard: LinearLayout
    private val txtAppBulletinsCaption: TextView
    private val appBulletinUnreadDot: View
    private val btnAllAppBulletins: Button
    private val appBulletinLatestRow: LinearLayout
    private val txtAppBulletinTitle: TextView
    private val txtAppBulletinMeta: TextView
    private val imgAppBulletinIcon: ImageView
    private val imgAppBulletinChevron: ImageView
    private val btnDismissAppBulletin: ImageButton
"""
    if anchor_fields not in text:
        print("  [VIRHE] btnDismissLatestBulletin-kenttäankkuria ei löytynyt: NativeStampView.kt")
        return False
    text = text.replace(anchor_fields, new_fields, 1)

    # 2. Kortin 5 rakentaminen heti bulletinsCardin jälkeen (lisätään bulletinsCardille bottomMargin = dp(12))
    anchor_card = "        content.addView(bulletinsCard, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))\n"
    new_card = """        content.addView(
            bulletinsCard,
            LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(12)
            }
        )

        // === KORTTI 5: VUOROVAHDIN OMAT TIEDOTTEET ===
        appBulletinsCard = LinearLayout(context).apply {
            orientation = VERTICAL
            setPadding(dp(16), dp(14), dp(16), dp(12))
            visibility = View.GONE
        }

        val appBulletinsHeader = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, dp(6))
        }
        txtAppBulletinsCaption = TextView(context).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            setTypeface(typeface, Typeface.BOLD)
            letterSpacing = 0.08f
        }
        appBulletinsHeader.addView(txtAppBulletinsCaption, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT))

        appBulletinUnreadDot = View(context).apply {
            visibility = View.GONE
        }
        appBulletinsHeader.addView(
            appBulletinUnreadDot,
            LayoutParams(dp(7), dp(7)).apply {
                marginStart = dp(7)
            }
        )

        appBulletinsHeader.addView(View(context), LayoutParams(0, 1, 1f))

        btnAllAppBulletins = Button(context).apply {
            visibility = View.GONE
            isAllCaps = false
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            setTypeface(typeface, Typeface.BOLD)
            background = UiStyleHelper.rippleTransparentBg(context, 10f)
            setPadding(dp(8), dp(4), dp(4), dp(4))
            minHeight = 0
            minimumHeight = dp(32)
            minWidth = 0
            minimumWidth = 0
            setOnClickListener {
                if (AppAnnouncementsHelper.getVisibleAnnouncements(context).isEmpty()) return@setOnClickListener
                UiStyleHelper.performTickHaptic(it)
                AppAnnouncementsHelper.showAllAnnouncementsSheet(
                    context = context,
                    onStateChanged = { renderAppBulletinsCard() }
                )
            }
        }
        appBulletinsHeader.addView(btnAllAppBulletins, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT))
        appBulletinsCard.addView(appBulletinsHeader, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

        appBulletinLatestRow = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = UiStyleHelper.rippleTransparentBg(context, 10f)
            setPadding(dp(4), dp(8), dp(2), dp(6))
            setOnClickListener {
                val latest = AppAnnouncementsHelper.getVisibleAnnouncements(context).firstOrNull()
                    ?: return@setOnClickListener
                UiStyleHelper.performTickHaptic(it)
                AppAnnouncementsHelper.showAnnouncementDetailSheet(
                    context = context,
                    item = latest,
                    onStateChanged = { renderAppBulletinsCard() }
                )
            }
        }

        imgAppBulletinIcon = ImageView(context).apply {
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            setPadding(dp(8), dp(8), dp(8), dp(8))
        }
        appBulletinLatestRow.addView(
            imgAppBulletinIcon,
            LayoutParams(dp(38), dp(38)).apply {
                marginEnd = dp(12)
            }
        )

        val appBulletinTextCol = LinearLayout(context).apply {
            orientation = VERTICAL
        }
        txtAppBulletinTitle = TextView(context).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f)
            setTypeface(typeface, Typeface.BOLD)
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
        }
        appBulletinTextCol.addView(txtAppBulletinTitle, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

        txtAppBulletinMeta = TextView(context).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setPadding(0, dp(3), 0, 0)
            UiStyleHelper.applyTabularNums(this)
        }
        appBulletinTextCol.addView(txtAppBulletinMeta, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

        appBulletinLatestRow.addView(appBulletinTextCol, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))

        btnDismissAppBulletin = ImageButton(context).apply {
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            setOnClickListener {
                val latest = AppAnnouncementsHelper.getVisibleAnnouncements(context).firstOrNull()
                    ?: return@setOnClickListener
                UiStyleHelper.performTickHaptic(it)
                AppAnnouncementsHelper.hideAnnouncement(context, latest)
                renderAppBulletinsCard()
                Toast.makeText(
                    context,
                    DemoModeHelper.str(context, R.string.ui_4ecdda68),
                    Toast.LENGTH_SHORT
                ).show()
            }
        }
        appBulletinLatestRow.addView(
            btnDismissAppBulletin,
            LayoutParams(dp(34), dp(34)).apply {
                marginStart = dp(6)
            }
        )

        imgAppBulletinChevron = ImageView(context).apply {
            scaleType = ImageView.ScaleType.CENTER_INSIDE
        }
        appBulletinLatestRow.addView(
            imgAppBulletinChevron,
            LayoutParams(dp(18), dp(18)).apply {
                marginStart = dp(2)
            }
        )
        appBulletinsCard.addView(appBulletinLatestRow, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        content.addView(appBulletinsCard, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
"""
    if anchor_card not in text:
        print("  [VIRHE] bulletinsCard addView-ankkuria ei löytynyt: NativeStampView.kt")
        return False
    text = text.replace(anchor_card, new_card, 1)

    # 3. Teemavärit applyThemeColors()-metodissa
    anchor_card_bg = """        bulletinsCard.background = UiStyleHelper.cardCornerAccentBg(
            context = context,
            fillHex = card,
            radiusDp = 16f,
            accentHex = accent,
            strong = false
        )"""
    new_card_bg = anchor_card_bg + """
        appBulletinsCard.background = UiStyleHelper.cardCornerAccentBg(
            context = context,
            fillHex = card,
            radiusDp = 16f,
            accentHex = UiStyleHelper.positiveTextHex(context),
            strong = false
        )"""
    if anchor_card_bg not in text:
        print("  [VIRHE] bulletinsCard.background-ankkuria ei löytynyt: NativeStampView.kt")
        return False
    text = text.replace(anchor_card_bg, new_card_bg, 1)

    anchor_theme_items = """        btnDismissLatestBulletin.background = UiStyleHelper.rippleTransparentBg(context, 99f)"""
    new_theme_items = anchor_theme_items + """

        val (posBgHex, posBdHex, posFgHex) = UiStyleHelper.positiveColors(context)
        txtAppBulletinsCaption.setTextColor(mutedColor)
        btnAllAppBulletins.setTextColor(accentColor)
        txtAppBulletinTitle.setTextColor(strongColor)
        txtAppBulletinMeta.setTextColor(mutedColor)
        appBulletinUnreadDot.background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(UiStyleHelper.parseColorCached(posFgHex))
        }
        imgAppBulletinIcon.setImageDrawable(
            UiStyleHelper.tintedIconDrawable(context, R.drawable.ic_bulletin_megaphone, posFgHex, 20)
        )
        imgAppBulletinIcon.background = UiStyleHelper.hairlineBg(context, posBgHex, 10f, posBdHex)
        imgAppBulletinChevron.setImageDrawable(
            UiStyleHelper.tintedIconDrawable(context, R.drawable.ic_chevron_small, mutedHex)
        )
        btnDismissAppBulletin.setImageDrawable(
            UiStyleHelper.tintedIconDrawable(context, R.drawable.ic_nav_close, mutedHex, 15)
        )
        btnDismissAppBulletin.background = UiStyleHelper.rippleTransparentBg(context, 99f)"""
    if anchor_theme_items not in text:
        print("  [VIRHE] btnDismissLatestBulletin.background-ankkuria ei löytynyt: NativeStampView.kt")
        return False
    text = text.replace(anchor_theme_items, new_theme_items, 1)

    # 4. Lokalisoidut labelit
    anchor_loc = "        btnDismissLatestBulletin.contentDescription = DemoModeHelper.str(context, R.string.ui_d6f3ec95)\n"
    new_loc = (
        anchor_loc
        + "        txtAppBulletinsCaption.text = DemoModeHelper.str(context, R.string.app_ann_card_caption)\n"
        + "        btnDismissAppBulletin.contentDescription = DemoModeHelper.str(context, R.string.ui_d6f3ec95)\n"
    )
    if anchor_loc not in text:
        print("  [VIRHE] updateLocalizedLabels-ankkuria ei löytynyt: NativeStampView.kt")
        return False
    text = text.replace(anchor_loc, new_loc, 1)

    # 5. Piilota kun baseUrl puuttuu
    anchor_blank = "            bulletinsCard.visibility = View.GONE\n"
    new_blank = anchor_blank + "            appBulletinsCard.visibility = View.GONE\n"
    if anchor_blank not in text:
        print("  [VIRHE] bulletinsCard.visibility = View.GONE -ankkuria ei löytynyt: NativeStampView.kt")
        return False
    text = text.replace(anchor_blank, new_blank, 1)

    # 6. Päivitä kortti aina renderBulletinsCard()-kutsussa (ennen aikaisinta returnia) + renderAppBulletinsCard()
    anchor_render = """    private fun renderBulletinsCard() {
        val items = NativeBulletinsSheet.filterVisibleBulletins(context, currentBulletins)"""
    new_render = """    private fun renderAppBulletinsCard() {
        val items = AppAnnouncementsHelper.getVisibleAnnouncements(context)
        if (items.isEmpty()) {
            appBulletinsCard.visibility = View.GONE
            return
        }
        val latest = items.first()
        txtAppBulletinsCaption.text = DemoModeHelper.str(context, R.string.app_ann_card_caption)
        appBulletinUnreadDot.visibility = if (AppAnnouncementsHelper.isUnread(context, latest)) View.VISIBLE else View.GONE
        if (items.size > 1) {
            btnAllAppBulletins.text = DemoModeHelper.str(context, R.string.bulletins_show_all_count, items.size)
            btnAllAppBulletins.visibility = View.VISIBLE
        } else {
            btnAllAppBulletins.visibility = View.GONE
        }
        txtAppBulletinTitle.text = latest.title
        val tapHint = DemoModeHelper.str(context, R.string.ui_62d564a9)
        txtAppBulletinMeta.text = if (latest.dateBadge.isNotBlank()) {
            "${latest.dateBadge}  •  $tapHint"
        } else {
            tapHint
        }
        appBulletinsCard.visibility = View.VISIBLE
    }

    private fun renderBulletinsCard() {
        renderAppBulletinsCard()
        val items = NativeBulletinsSheet.filterVisibleBulletins(context, currentBulletins)"""
    if anchor_render not in text:
        print("  [VIRHE] renderBulletinsCard-ankkuria ei löytynyt: NativeStampView.kt")
        return False
    text = text.replace(anchor_render, new_render, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] NativeStampView.kt")
        return True
    return False


def patch_clear_demo_state(path: Path, label: str) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text
    if "AppAnnouncementsHelper.clearDemoState()" in text:
        print(f"  [OK - jo sovellettu] {label}")
        return False
    anchor = "        NativeBulletinsSheet.clearDemoState()"
    if anchor not in text:
        print(f"  [VIRHE] NativeBulletinsSheet.clearDemoState()-ankkuria ei löytynyt: {label}")
        return False
    text = text.replace(anchor, anchor + "\n        AppAnnouncementsHelper.clearDemoState()", 1)
    if text != orig:
        write_text_keep_nl(path, text, nl)
        print(f"  [PÄIVITETTY] {label}")
        return True
    return False


def main() -> int:
    root = find_repo_root()
    if root is None:
        print("[VIRHE] Projektin juurihakemistoa ei löytynyt.")
        return 1

    pkg = root / "app/src/main/java/fi/numeron/vuorovahti"
    res = root / "app/src/main/res"
    changed = 0

    for rel, entries in [
        ("values/strings.xml", EN_STRINGS),
        ("values-fi/strings.xml", FI_STRINGS),
    ]:
        p = res / rel
        if not p.exists():
            print(f"[VIRHE] Tiedostoa ei löytynyt: {rel}")
            return 1
        if patch_strings_xml(p, entries, rel):
            changed += 1

    if write_announcements_helper(pkg / "AppAnnouncementsHelper.kt"):
        changed += 1

    for fname, fn in [
        ("NativeStampView.kt", patch_native_stamp_view),
        ("DemoModeHelper.kt", lambda p: patch_clear_demo_state(p, "DemoModeHelper.kt")),
        ("SettingsSystemHelper.kt", lambda p: patch_clear_demo_state(p, "SettingsSystemHelper.kt")),
    ]:
        p = pkg / fname
        if not p.exists():
            print(f"[VIRHE] Tiedostoa ei löytynyt: {fname}")
            return 1
        if fn(p):
            changed += 1

    print(f"\nValmis! Muokattuja/luotuja tiedostoja: {changed}.")
    print("Huom: app/build.gradle.kts-versiota ei korotettu, koska build.yml hoitaa versionkorotuksen.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
