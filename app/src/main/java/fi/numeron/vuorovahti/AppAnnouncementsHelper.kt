package fi.numeron.vuorovahti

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
