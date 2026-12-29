package fi.numeron.vuorovahti

import android.content.Context
import android.graphics.Typeface
import android.text.TextUtils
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

/**
 * Leimaussivun Kortti 5: Vuorovahdin omat tiedotteet ja aloitusvinkit.
 * Erotettu NativeStampView.kt-tiedostosta luettavuuden parantamiseksi.
 */
internal class NativeStampAnnouncementsCard(private val context: Context) {

    val rootView: LinearLayout
    private val txtCaption: TextView
    private val unreadDot: View
    private val btnShowAll: Button
    private val latestRow: LinearLayout
    private val txtTitle: TextView
    private val txtMeta: TextView
    private val imgIcon: ImageView
    private val imgChevron: ImageView
    private val btnDismiss: ImageButton

    init {
        rootView = LinearLayout(context).apply {
            orientation = VERTICAL
            setPadding(context.dp(16), context.dp(14), context.dp(16), context.dp(12))
            visibility = View.GONE
        }

        val header = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, context.dp(6))
        }
        txtCaption = TextView(context).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            setTypeface(typeface, Typeface.BOLD)
            letterSpacing = 0.08f
        }
        header.addView(txtCaption, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT))

        unreadDot = View(context).apply { visibility = View.GONE }
        header.addView(
            unreadDot,
            LayoutParams(context.dp(7), context.dp(7)).apply { marginStart = context.dp(7) }
        )

        header.addView(View(context), LayoutParams(0, 1, 1f))

        btnShowAll = Button(context).apply {
            visibility = View.GONE
            isAllCaps = false
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            setTypeface(typeface, Typeface.BOLD)
            background = UiStyleHelper.rippleTransparentBg(context, 10f)
            setPadding(context.dp(8), context.dp(4), context.dp(4), context.dp(4))
            minHeight = 0
            minimumHeight = context.dp(32)
            minWidth = 0
            minimumWidth = 0
            setOnClickListener {
                if (AppAnnouncementsHelper.getVisibleAnnouncements(context).isEmpty()) return@setOnClickListener
                UiStyleHelper.performTickHaptic(it)
                AppAnnouncementsHelper.showAllAnnouncementsSheet(
                    context = context,
                    onStateChanged = { render() }
                )
            }
        }
        header.addView(btnShowAll, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT))
        rootView.addView(header, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

        latestRow = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = UiStyleHelper.rippleTransparentBg(context, 10f)
            setPadding(context.dp(4), context.dp(8), context.dp(2), context.dp(6))
            setOnClickListener {
                val latest = AppAnnouncementsHelper.getVisibleAnnouncements(context).firstOrNull()
                    ?: return@setOnClickListener
                UiStyleHelper.performTickHaptic(it)
                AppAnnouncementsHelper.showAnnouncementDetailSheet(
                    context = context,
                    item = latest,
                    onStateChanged = { render() }
                )
            }
        }

        imgIcon = ImageView(context).apply {
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            setPadding(context.dp(8), context.dp(8), context.dp(8), context.dp(8))
        }
        latestRow.addView(
            imgIcon,
            LayoutParams(context.dp(38), context.dp(38)).apply { marginEnd = context.dp(12) }
        )

        val textCol = LinearLayout(context).apply { orientation = VERTICAL }
        txtTitle = TextView(context).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f)
            setTypeface(typeface, Typeface.BOLD)
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
        }
        textCol.addView(txtTitle, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

        txtMeta = TextView(context).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setPadding(0, context.dp(3), 0, 0)
            UiStyleHelper.applyTabularNums(this)
        }
        textCol.addView(txtMeta, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        latestRow.addView(textCol, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))

        btnDismiss = ImageButton(context).apply {
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            setOnClickListener {
                val latest = AppAnnouncementsHelper.getVisibleAnnouncements(context).firstOrNull()
                    ?: return@setOnClickListener
                UiStyleHelper.performTickHaptic(it)
                AppAnnouncementsHelper.hideAnnouncement(context, latest)
                render()
                Toast.makeText(
                    context,
                    DemoModeHelper.str(context, R.string.ui_4ecdda68),
                    Toast.LENGTH_SHORT
                ).show()
            }
        }
        latestRow.addView(
            btnDismiss,
            LayoutParams(context.dp(34), context.dp(34)).apply { marginStart = context.dp(6) }
        )

        imgChevron = ImageView(context).apply {
            scaleType = ImageView.ScaleType.CENTER_INSIDE
        }
        latestRow.addView(
            imgChevron,
            LayoutParams(context.dp(18), context.dp(18)).apply { marginStart = context.dp(2) }
        )
        rootView.addView(latestRow, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
    }

    fun applyTheme() {
        val card = UiStyleHelper.cardHex(context)
        val mutedHex = UiStyleHelper.textMutedHex(context)
        val mutedColor = UiStyleHelper.parseColorCached(mutedHex)
        val accentColor = UiStyleHelper.parseColorCached(UiStyleHelper.accentHex(context))
        val strongColor = UiStyleHelper.parseColorCached(UiStyleHelper.textStrongHex(context))
        val (posBgHex, posBdHex, posFgHex) = UiStyleHelper.positiveColors(context)

        rootView.background = UiStyleHelper.hairlineBg(context, card, 16f)
        txtCaption.setTextColor(mutedColor)
        btnShowAll.setTextColor(accentColor)
        txtTitle.setTextColor(strongColor)
        txtMeta.setTextColor(mutedColor)
        unreadDot.background = UiStyleHelper.ovalBg(posFgHex)
        imgIcon.setImageDrawable(
            UiStyleHelper.tintedIconDrawable(context, R.drawable.ic_bulletin_megaphone, posFgHex, 20)
        )
        imgIcon.background = UiStyleHelper.hairlineBg(context, posBgHex, 10f, posBdHex)
        imgChevron.setImageDrawable(
            UiStyleHelper.tintedIconDrawable(context, R.drawable.ic_chevron_small, mutedHex)
        )
        btnDismiss.setImageDrawable(
            UiStyleHelper.tintedIconDrawable(context, R.drawable.ic_nav_close, mutedHex, 15)
        )
        btnDismiss.background = UiStyleHelper.rippleTransparentBg(context, 99f)
    }

    fun updateLocalizedLabels() {
        txtCaption.text = DemoModeHelper.str(context, R.string.app_ann_card_caption)
        btnDismiss.contentDescription = DemoModeHelper.str(context, R.string.ui_d6f3ec95)
    }

    fun hide() {
        rootView.visibility = View.GONE
        MainActivity.refreshStampUnreadBadge(context)
    }

    fun render() {
        val items = AppAnnouncementsHelper.getVisibleAnnouncements(context)
        if (items.isEmpty()) {
            rootView.visibility = View.GONE
            MainActivity.refreshStampUnreadBadge(context)
            return
        }
        val latest = items.first()
        txtCaption.text = DemoModeHelper.str(context, R.string.app_ann_card_caption)
        unreadDot.visibility = if (AppAnnouncementsHelper.isUnread(context, latest)) View.VISIBLE else View.GONE
        if (items.size > 1) {
            btnShowAll.text = DemoModeHelper.str(context, R.string.bulletins_show_all_count, items.size)
            btnShowAll.visibility = View.VISIBLE
        } else {
            btnShowAll.visibility = View.GONE
        }
        txtTitle.text = latest.title
        val tapHint = DemoModeHelper.str(context, R.string.ui_62d564a9)
        txtMeta.text = if (latest.dateBadge.isNotBlank()) {
            "${latest.dateBadge}  •  $tapHint"
        } else {
            tapHint
        }
        rootView.visibility = View.VISIBLE
        MainActivity.refreshStampUnreadBadge(context)
    }
}
