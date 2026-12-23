package fi.numeron.vuorovahti

import android.content.Context
import android.graphics.Typeface
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.LinearLayout.HORIZONTAL
import android.widget.LinearLayout.LayoutParams
import android.widget.LinearLayout.VERTICAL
import android.widget.TextView

/**
 * Yhteinen yläoikean valikkonapin (☰) bottom sheet kaikille välilehdille:
 * kokoaa asetukset, kontekstikohtaiset kalenteritoiminnot, koosteet ja synkronoinnin.
 */
object AppMenuSheetHelper {

    fun show(
        context: Context,
        isShiftsTab: Boolean,
        shiftsStatusText: String = "",
        isOnCurrentMonth: Boolean = true,
        reportYear: Int,
        onOpenSettings: () -> Unit,
        onJumpToCurrentMonth: (() -> Unit)? = null,
        onRefreshMonth: (() -> Unit)? = null,
        onShareShifts: (() -> Unit)? = null,
        onOpenYearlyReport: (Int) -> Unit,
        onOpenHallOfFame: () -> Unit,
        onOpenAbsurdStats: () -> Unit,
        onManualSync: () -> Unit,
        onManageChanges: () -> Unit
    ) {
        fun dp(v: Int): Int = context.dp(v)

        val altBg = UiStyleHelper.cardAltHex(context)
        val accentHex = UiStyleHelper.accentHex(context)
        val accentColor = UiStyleHelper.parseColorCached(accentHex)
        val primaryColor = UiStyleHelper.parseColorCached(UiStyleHelper.textPrimaryHex(context))
        val secondaryColor = UiStyleHelper.parseColorCached(UiStyleHelper.textSecondaryHex(context))
        val mutedHex = UiStyleHelper.textMutedHex(context)
        val mutedColor = UiStyleHelper.parseColorCached(mutedHex)
        val prefs = context.numeronPrefs()
        val syncCalEnabled = prefs.getBoolean("sync_calendar_enabled", false)
        val changesCount = CalendarChangeTracker.getLastChanges(context).size

        val root = LinearLayout(context).apply {
            orientation = VERTICAL
            setPadding(dp(20), dp(4), dp(20), dp(8))
        }

        root.addView(
            TextView(context).apply {
                text = DemoModeHelper.str(context, R.string.menu_kicker)
                setTextColor(accentColor)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                setTypeface(typeface, Typeface.BOLD)
                isAllCaps = true
                letterSpacing = 0.06f
            }
        )

        if (isShiftsTab && shiftsStatusText.isNotBlank()) {
            root.addView(
                TextView(context).apply {
                    text = shiftsStatusText
                    setTextColor(mutedColor)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                    setPadding(0, dp(3), 0, dp(10))
                    UiStyleHelper.applyTabularNums(this)
                }
            )
        } else {
            root.addView(View(context), LayoutParams(1, dp(10)))
        }

        val dialog = UiStyleHelper.createBottomSheetDialog(context, root)

        fun addSectionHeader(labelRes: Int, topPadDp: Int = 6) {
            root.addView(
                TextView(context).apply {
                    text = DemoModeHelper.str(context, labelRes)
                    setTextColor(mutedColor)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
                    setTypeface(typeface, Typeface.BOLD)
                    isAllCaps = true
                    letterSpacing = 0.06f
                    setPadding(dp(2), dp(topPadDp), 0, dp(6))
                }
            )
        }

        fun addActionRow(
            label: String,
            iconRes: Int,
            iconTintHex: String,
            subtitle: String? = null,
            badgeCount: Int = 0,
            featured: Boolean = false,
            onClick: () -> Unit
        ) {
            val row = LinearLayout(context).apply {
                orientation = HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = if (featured) {
                    UiStyleHelper.rippleCardCornerAccentBg(
                        context = context,
                        fillHex = altBg,
                        radiusDp = 13f,
                        accentHex = accentHex,
                        strong = false
                    )
                } else {
                    UiStyleHelper.rippleHairlineBg(context, altBg, 12f, strokeHex = null)
                }
                setPadding(dp(14), if (subtitle != null) dp(11) else dp(12), dp(12), if (subtitle != null) dp(11) else dp(12))
                setOnClickListener {
                    UiStyleHelper.performTickHaptic(it)
                    dialog.dismiss()
                    onClick()
                }
            }
            row.addView(
                ImageView(context).apply {
                    setImageDrawable(UiStyleHelper.tintedIconDrawable(context, iconRes, iconTintHex, if (featured) 20 else 18))
                    scaleType = ImageView.ScaleType.CENTER_INSIDE
                },
                LayoutParams(dp(22), dp(22)).apply { marginEnd = dp(12) }
            )
            val textCol = LinearLayout(context).apply { orientation = VERTICAL }
            textCol.addView(
                TextView(context).apply {
                    text = label
                    setTextColor(primaryColor)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, if (featured) 15f else 14f)
                    setTypeface(typeface, Typeface.BOLD)
                }
            )
            if (!subtitle.isNullOrBlank()) {
                textCol.addView(
                    TextView(context).apply {
                        text = subtitle
                        setTextColor(secondaryColor)
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                        setPadding(0, dp(1), 0, 0)
                    }
                )
            }
            row.addView(textCol, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(8) })

            if (badgeCount > 0) {
                val (wBg, wBd, wFg) = UiStyleHelper.warningColors(context)
                row.addView(
                    TextView(context).apply {
                        text = badgeCount.toString()
                        setTextColor(UiStyleHelper.parseColorCached(wFg))
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                        setTypeface(typeface, Typeface.BOLD)
                        background = UiStyleHelper.hairlineBg(context, wBg, 99f, wBd)
                        setPadding(dp(8), dp(2), dp(8), dp(2))
                        UiStyleHelper.applyTabularNums(this)
                    },
                    LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply { marginEnd = dp(6) }
                )
            }
            row.addView(
                ImageView(context).apply {
                    setImageDrawable(UiStyleHelper.tintedIconDrawable(context, R.drawable.ic_chevron_small, mutedHex))
                    scaleType = ImageView.ScaleType.CENTER_INSIDE
                },
                LayoutParams(dp(16), dp(16))
            )
            root.addView(
                row,
                LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                    bottomMargin = dp(8)
                }
            )
        }

        // 1. Asetukset korostettuna kärjessä
        addActionRow(
            label = DemoModeHelper.str(context, R.string.nav_settings),
            subtitle = DemoModeHelper.str(context, R.string.menu_settings_sub),
            iconRes = R.drawable.ic_nav_settings,
            iconTintHex = accentHex,
            featured = true,
            onClick = onOpenSettings
        )

        // 2. Kontekstikohtaiset kalenteritoiminnot (vain Vuorot-välilehdellä)
        if (isShiftsTab) {
            addSectionHeader(R.string.ui_791b57fd)
            if (!isOnCurrentMonth && onJumpToCurrentMonth != null) {
                addActionRow(
                    label = DemoModeHelper.str(context, R.string.ui_c19b91c2),
                    iconRes = R.drawable.ic_nav_shifts,
                    iconTintHex = accentHex,
                    onClick = onJumpToCurrentMonth
                )
            }
            if (onRefreshMonth != null) {
                addActionRow(
                    label = DemoModeHelper.str(context, R.string.ui_d3ad06ae),
                    iconRes = R.drawable.ic_refresh,
                    iconTintHex = accentHex,
                    onClick = onRefreshMonth
                )
            }
            if (onShareShifts != null) {
                addActionRow(
                    label = DemoModeHelper.str(context, R.string.ui_1940a576),
                    iconRes = R.drawable.ic_share,
                    iconTintHex = UiStyleHelper.textSecondaryHex(context),
                    onClick = onShareShifts
                )
            }
        }

        // 3. Koosteet ja tilastot (käytettävissä jokaiselta välilehdeltä)
        addSectionHeader(R.string.menu_reports_header)
        addActionRow(
            label = DemoModeHelper.str(context, R.string.yearly_menu_action),
            iconRes = R.drawable.ic_list,
            iconTintHex = accentHex,
            onClick = { onOpenYearlyReport(reportYear) }
        )
        addActionRow(
            label = DemoModeHelper.str(context, R.string.hof_menu_action),
            iconRes = R.drawable.ic_list,
            iconTintHex = UiStyleHelper.warningIconHex(context),
            onClick = onOpenHallOfFame
        )
        addActionRow(
            label = DemoModeHelper.str(context, R.string.menu_absurd_stats),
            iconRes = R.drawable.ic_list,
            iconTintHex = UiStyleHelper.positiveAccentHex(context),
            onClick = onOpenAbsurdStats
        )

        // 4. Synkronointi ja muutosten hallinta
        addSectionHeader(R.string.menu_tools_header)
        addActionRow(
            label = DemoModeHelper.str(context, R.string.menu_sync_now),
            iconRes = R.drawable.ic_refresh,
            iconTintHex = accentHex,
            onClick = onManualSync
        )
        if (changesCount > 0 || syncCalEnabled) {
            addActionRow(
                label = DemoModeHelper.str(context, R.string.ui_91c04807),
                iconRes = R.drawable.ic_nav_shifts,
                iconTintHex = if (changesCount > 0) UiStyleHelper.warningIconHex(context) else UiStyleHelper.textSecondaryHex(context),
                badgeCount = changesCount,
                onClick = onManageChanges
            )
        }

        root.addView(
            UiStyleHelper.createSheetCloseButton(context, dialog),
            LayoutParams(LayoutParams.MATCH_PARENT, dp(40)).apply { topMargin = dp(2) }
        )

        dialog.show()
    }
}
