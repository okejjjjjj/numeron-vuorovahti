package fi.numeron.vuorovahti

import android.content.Context
import android.content.SharedPreferences
import android.os.Build
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.Switch
import android.widget.TextView

internal data class SettingsNotifTabResult(
    val switchShiftReminders: Switch,
    val reminderPicker: MinutesControlHandle,
    val switchForgottenGuard: Switch,
    val guardPicker: MinutesControlHandle,
    val switchLivePill: Switch?,
    val updateLivePillPermCtaVisibility: (Boolean) -> Unit,
    val switchTrackRequests: Switch,
    val switchNotifyShiftChanges: Switch,
    val btnTestNotif: Button,
    val btnTestQuickStamp: Button,
    val exactAlarmValueTv: TextView,
    val exactAlarmSubTv: TextView,
    val notifPermValueTv: TextView,
    val notifPermSubTv: TextView,
    val livePillStatusPair: Pair<TextView, TextView>?,
    val updateHealthBanner: (notifAllowed: Boolean, exactAllowed: Boolean, ignoringBattery: Boolean) -> Unit
)

/**
 * Asetusten Osio 3: Ilmoitukset, muistutukset, turvavahti ja järjestelmälupien tila.
 * Erotettu SettingsDialogHelper.kt-tiedostosta.
 */
internal object SettingsNotifTabBuilder {

    fun build(
        context: Context,
        secNotif: LinearLayout,
        ui: SettingsUiKit,
        prefs: SharedPreferences,
        en: Boolean,
        initialShiftReminders: Boolean,
        initialGuardEnabled: Boolean,
        initialTrackRequests: Boolean,
        initialNotifyShiftChanges: Boolean
    ): SettingsNotifTabResult {
        val (themeInfoBg, themeInfoBd, themeInfoFg) = ui.infoColors
        val (themeWarnBg, _, themeWarnFg) = ui.warningColors

        val healthBannerCard = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(ui.dp(14), ui.dp(12), ui.dp(14), ui.dp(12))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                bottomMargin = ui.dp(12)
            }
        }
        val tvHealthTitle = TextView(context).apply {
            textSize = 14f
            setTypeface(typeface, android.graphics.Typeface.BOLD)
        }
        val tvHealthSub = TextView(context).apply {
            textSize = 12.5f
            setPadding(0, ui.dp(3), 0, 0)
        }
        var currentFixAction: (() -> Unit)? = null
        val btnHealthFix = Button(context).apply {
            text = DemoModeHelper.str(context, R.string.notif_health_fix_btn)
            ui.styleButton(this, ui.themeBtnHex, ui.themeBorderHex, ui.themeAccent)
            visibility = View.GONE
            setOnClickListener {
                UiStyleHelper.performTickHaptic(it)
                currentFixAction?.invoke()
            }
        }
        healthBannerCard.addView(tvHealthTitle)
        healthBannerCard.addView(tvHealthSub)
        healthBannerCard.addView(
            btnHealthFix,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = ui.dp(8) }
        )
        secNotif.addView(healthBannerCard)

        val (posBgHex, posBdHex, posFgHex) = UiStyleHelper.positiveColors(context)
        val posFgColor = UiStyleHelper.parseColorCached(posFgHex)
        val warnFgColor = UiStyleHelper.parseColorCached(themeWarnFg)
        val updateHealthBanner: (Boolean, Boolean, Boolean) -> Unit = { notifAllowed, exactAllowed, ignoringBattery ->
            when {
                !notifAllowed -> {
                    healthBannerCard.background = UiStyleHelper.hairlineBg(context, themeWarnBg, 14f, themeWarnFg)
                    tvHealthTitle.setTextColor(warnFgColor)
                    tvHealthSub.setTextColor(warnFgColor)
                    tvHealthTitle.text = DemoModeHelper.str(context, R.string.notif_health_warn_title)
                    tvHealthSub.text = DemoModeHelper.str(context, R.string.notif_health_fix_notif_sub)
                    currentFixAction = { SettingsSystemHelper.openNotificationSettings(context) }
                    btnHealthFix.visibility = View.VISIBLE
                }
                !exactAllowed -> {
                    healthBannerCard.background = UiStyleHelper.hairlineBg(context, themeWarnBg, 14f, themeWarnFg)
                    tvHealthTitle.setTextColor(warnFgColor)
                    tvHealthSub.setTextColor(warnFgColor)
                    tvHealthTitle.text = DemoModeHelper.str(context, R.string.notif_health_warn_title)
                    tvHealthSub.text = DemoModeHelper.str(context, R.string.notif_health_fix_exact_sub)
                    currentFixAction = { SettingsSystemHelper.openExactAlarmSettings(context) }
                    btnHealthFix.visibility = View.VISIBLE
                }
                !ignoringBattery -> {
                    healthBannerCard.background = UiStyleHelper.hairlineBg(context, themeWarnBg, 14f, themeWarnFg)
                    tvHealthTitle.setTextColor(warnFgColor)
                    tvHealthSub.setTextColor(warnFgColor)
                    tvHealthTitle.text = DemoModeHelper.str(context, R.string.notif_health_warn_title)
                    tvHealthSub.text = DemoModeHelper.str(context, R.string.notif_health_fix_battery_sub)
                    currentFixAction = { SettingsSystemHelper.openBatteryOptimizationSettings(context) }
                    btnHealthFix.visibility = View.VISIBLE
                }
                else -> {
                    healthBannerCard.background = UiStyleHelper.hairlineBg(context, posBgHex, 14f, posBdHex)
                    tvHealthTitle.setTextColor(posFgColor)
                    tvHealthSub.setTextColor(posFgColor)
                    tvHealthTitle.text = DemoModeHelper.str(context, R.string.notif_health_ok_title)
                    tvHealthSub.text = DemoModeHelper.str(context, R.string.notif_health_ok_sub)
                    currentFixAction = null
                    btnHealthFix.visibility = View.GONE
                }
            }
        }

        val actionCard = ui.createSectionCard(secNotif, DemoModeHelper.str(context, R.string.ui_9de8ef69))

        val reminderDetailsContainer = ui.createCollapsibleContainer(initialShiftReminders)

        val livePillContainer = if (Build.VERSION.SDK_INT >= 36) {
            ui.createCollapsibleContainer(initialShiftReminders || initialGuardEnabled)
        } else {
            null
        }
        var currentRemindersOn = initialShiftReminders
        var currentGuardOn = initialGuardEnabled
        fun syncLivePillVisibility() {
            livePillContainer?.let { ui.animateCollapsibleSection(it, currentRemindersOn || currentGuardOn) }
        }

        val switchShiftReminders = ui.createToggleRow(
            parent = actionCard,
            title = DemoModeHelper.str(context, R.string.ui_fb1acf52),
            subtitle = DemoModeHelper.str(context, R.string.ui_f92cc78b),
            initialChecked = initialShiftReminders
        ) { enabled ->
            currentRemindersOn = enabled
            ui.animateCollapsibleSection(reminderDetailsContainer, enabled)
            syncLivePillVisibility()
        }

        val reminderPicker = ui.createMinutesPickerControl(
            parent = reminderDetailsContainer,
            title = DemoModeHelper.str(context, R.string.ui_1ec9e937),
            initialMinutes = prefs.getInt(PrefKeys.REMINDER_MINUTES, 15).coerceIn(1, 240),
            presets = listOf(5, 10, 15, 20, 30, 45, 60),
            allowCustom = true,
            minVal = 1,
            maxVal = 240
        )
        actionCard.addView(reminderDetailsContainer)

        val guardDetailsContainer = ui.createCollapsibleContainer(initialGuardEnabled)
        val switchForgottenGuard = ui.createToggleRow(
            parent = actionCard,
            title = DemoModeHelper.str(context, R.string.ui_f4190378),
            subtitle = DemoModeHelper.str(context, R.string.ui_e5c4f8d9),
            initialChecked = initialGuardEnabled
        ) { enabled ->
            currentGuardOn = enabled
            ui.animateCollapsibleSection(guardDetailsContainer, enabled)
            syncLivePillVisibility()
        }
        val guardPicker = ui.createMinutesPickerControl(
            parent = guardDetailsContainer,
            title = DemoModeHelper.str(context, R.string.ui_5e7f8755),
            initialMinutes = prefs.getInt(PrefKeys.FORGOTTEN_STAMP_GUARD_MINUTES, 15).coerceIn(5, 60),
            presets = listOf(5, 10, 15, 20, 30, 45, 60),
            allowCustom = false,
            minVal = 5,
            maxVal = 60
        )
        actionCard.addView(guardDetailsContainer)

        var btnLivePillPermCta: Button? = null
        val updateLivePillPermCtaVisibility: (Boolean) -> Unit = { checked ->
            val nextLivePermVis = if (
                Build.VERSION.SDK_INT >= 36 &&
                checked &&
                !ShiftReminderReceiver.canPostPromotedNotifications(context)
            ) View.VISIBLE else View.GONE
            if (btnLivePillPermCta != null && btnLivePillPermCta?.visibility != nextLivePermVis) {
                UiStyleHelper.beginSmoothLayoutTransition(livePillContainer, 145L)
                btnLivePillPermCta?.visibility = nextLivePermVis
            }
        }
        val switchLivePill = if (livePillContainer != null) {
            ui.createToggleRow(
                parent = livePillContainer,
                title = DemoModeHelper.str(context, R.string.ui_d9e98247),
                subtitle = DemoModeHelper.str(context, R.string.ui_e8a198c1),
                initialChecked = ShiftReminderReceiver.isLivePillEnabled(context)
            ) { checked ->
                updateLivePillPermCtaVisibility(checked)
            }.also { sw ->
                val cta = Button(context).apply {
                    text = DemoModeHelper.str(context, R.string.settings_live_pill_perm_cta)
                    ui.styleButton(this, themeWarnBg, ui.themeWarnIcon, themeWarnFg)
                    textSize = 12.5f
                    (layoutParams as? LinearLayout.LayoutParams)?.apply {
                        topMargin = ui.dp(4)
                        bottomMargin = ui.dp(4)
                    }
                    setOnClickListener {
                        UiStyleHelper.performTickHaptic(it)
                        SettingsSystemHelper.openLiveUpdatesSettings(context)
                    }
                }
                btnLivePillPermCta = cta
                livePillContainer.addView(cta)
                updateLivePillPermCtaVisibility(sw.isChecked)
                actionCard.addView(livePillContainer)
            }
        } else {
            null
        }

        val switchTrackRequests = ui.createToggleRow(
            parent = actionCard,
            title = DemoModeHelper.str(context, R.string.ui_7e45b109),
            subtitle = DemoModeHelper.str(context, R.string.ui_b2fed4a5),
            initialChecked = initialTrackRequests
        )

        val switchNotifyShiftChanges = ui.createToggleRow(
            parent = actionCard,
            title = DemoModeHelper.str(context, R.string.settings_notify_shift_changes_title),
            subtitle = DemoModeHelper.str(context, R.string.settings_notify_shift_changes_sub),
            initialChecked = initialNotifyShiftChanges
        )

        val btnTestNotif = Button(context).apply {
            text = DemoModeHelper.str(context, R.string.ui_fc160e5e)
            ui.styleButton(this, ui.themeBtnHex, ui.themeBorderHex, ui.themeTextPrimary)
        }
        actionCard.addView(btnTestNotif)

        val btnTestQuickStamp = Button(context).apply {
            text = DemoModeHelper.str(context, R.string.ui_1b29ad65)
            ui.styleButton(this, themeInfoBg, themeInfoBd, themeInfoFg)
        }
        actionCard.addView(btnTestQuickStamp)

        val notifStatusCard = ui.createSectionCard(secNotif, DemoModeHelper.str(context, R.string.ui_9435060a))
        val lastNotifMs = prefs.getLong(PrefKeys.LAST_REMINDER_SENT_MS, 0L)
        val lastNotifLabel = prefs.getString(PrefKeys.LAST_REMINDER_SENT_LABEL, "") ?: ""
        val nextNotifMs = prefs.getLong("next_reminder_ms", 0L)
        val nextNotifLabel = prefs.getString("next_reminder_label", "") ?: ""

        ui.addStatusRow(
            notifStatusCard,
            DemoModeHelper.str(context, R.string.ui_69e2f68d),
            SettingsSystemHelper.formatTimestamp(lastNotifMs, DemoModeHelper.str(context, R.string.ui_e7e9b9dc), en),
            if (lastNotifMs > 0L) lastNotifLabel else null
        )
        ui.addStatusRow(
            notifStatusCard,
            DemoModeHelper.str(context, R.string.ui_15247d11),
            when {
                !initialShiftReminders -> DemoModeHelper.str(context, R.string.ui_9f86198f)
                nextNotifMs > System.currentTimeMillis() -> SettingsSystemHelper.formatTimestamp(nextNotifMs, "", en)
                else -> DemoModeHelper.str(context, R.string.ui_1a7f80cc)
            },
            if (initialShiftReminders && nextNotifMs > System.currentTimeMillis()) nextNotifLabel else null
        )

        val (exactAlarmValueTv, exactAlarmSubTv) = ui.addStatusRow(
            notifStatusCard,
            DemoModeHelper.str(context, R.string.ui_d2cd119a),
            "",
            ""
        )
        notifStatusCard.getChildAt(notifStatusCard.childCount - 1).setOnClickListener {
            SettingsSystemHelper.openExactAlarmSettings(context)
        }

        val (notifPermValueTv, notifPermSubTv) = ui.addStatusRow(
            notifStatusCard,
            DemoModeHelper.str(context, R.string.ui_11273b07),
            "",
            ""
        )
        notifStatusCard.getChildAt(notifStatusCard.childCount - 1).setOnClickListener {
            SettingsSystemHelper.openNotificationSettings(context)
        }

        val livePillStatusPair = if (Build.VERSION.SDK_INT >= 36) {
            ui.addStatusRow(
                notifStatusCard,
                DemoModeHelper.str(context, R.string.ui_11fc582a),
                "",
                ""
            ).also {
                notifStatusCard.getChildAt(notifStatusCard.childCount - 1).setOnClickListener {
                    SettingsSystemHelper.openLiveUpdatesSettings(context)
                }
            }
        } else {
            null
        }

        return SettingsNotifTabResult(
            switchShiftReminders = switchShiftReminders,
            reminderPicker = reminderPicker,
            switchForgottenGuard = switchForgottenGuard,
            guardPicker = guardPicker,
            switchLivePill = switchLivePill,
            updateLivePillPermCtaVisibility = updateLivePillPermCtaVisibility,
            switchTrackRequests = switchTrackRequests,
            switchNotifyShiftChanges = switchNotifyShiftChanges,
            btnTestNotif = btnTestNotif,
            btnTestQuickStamp = btnTestQuickStamp,
            exactAlarmValueTv = exactAlarmValueTv,
            exactAlarmSubTv = exactAlarmSubTv,
            notifPermValueTv = notifPermValueTv,
            notifPermSubTv = notifPermSubTv,
            livePillStatusPair = livePillStatusPair,
            updateHealthBanner = updateHealthBanner
        )
    }
}
