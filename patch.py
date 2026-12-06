#!/usr/bin/env python3
# Numeron Vuorovahti - Osa 4: SettingsDialogHelper.kt:n modularisointi (patch.py)
#
# 1. Luo SettingsConnectionTabBuilder.kt (Osio 1: Yleiset, yhteys, kirjautumistesti,
#    tietojen poisto, taustatila ja tiedotteet)
# 2. Luo SettingsCalendarTabBuilder.kt (Osio 2: Kalenterisynkronointi, vuorovärit & tyyli,
#    jaksot, saldoseuranta, pyhät, lepoaika ja kotiyksikköehdotukset)
# 3. Päivittää SettingsDialogHelper.kt:n kutsumaan uusia rakentajia samalla mallilla kuin
#    SettingsNotifTabBuilder.kt ja SettingsAboutTabBuilder.kt, ja siivoaa käyttämättömäksi
#    jääneet paikalliset muuttujat, apufunktiot ja importit (0 kääntäjävaroitusta).
#
# Huom: app/build.gradle.kts-versiota ei koroteta, koska .github/workflows/build.yml hoitaa versionkorotuksen.

import re
import sys
from pathlib import Path

SETTINGS_CONNECTION_TAB_BUILDER_KT = 'package fi.numeron.vuorovahti\n\nimport android.app.Activity\nimport android.content.Context\nimport android.content.SharedPreferences\nimport android.graphics.Paint\nimport android.graphics.Typeface\nimport android.os.PowerManager\nimport android.text.Editable\nimport android.text.InputType\nimport android.text.TextWatcher\nimport android.text.method.PasswordTransformationMethod\nimport android.util.TypedValue\nimport android.view.Gravity\nimport android.view.View\nimport android.view.ViewGroup\nimport android.widget.Button\nimport android.widget.EditText\nimport android.widget.FrameLayout\nimport android.widget.ImageButton\nimport android.widget.ImageView\nimport android.widget.LinearLayout\nimport android.widget.TextView\nimport android.widget.Toast\nimport androidx.core.content.ContextCompat\nimport androidx.work.WorkManager\nimport kotlinx.coroutines.Dispatchers\nimport kotlinx.coroutines.Job\nimport kotlinx.coroutines.withContext\n\ninternal data class SettingsConnectionTabResult(\n    val initialThemeMode: String,\n    val getSelectedThemeMode: () -> String,\n    val initialAppLanguage: String,\n    val getSelectedAppLanguage: () -> String,\n    val savedServerUrlPref: String,\n    val savedOrgPref: String,\n    val editOrg: EditText,\n    val editUser: EditText,\n    val editPass: EditText,\n    val tvTestStatus: TextView,\n    val powerManager: PowerManager,\n    val batteryOptValueTv: TextView,\n    val batteryOptSubTv: TextView,\n    val btnManageBulletins: Button,\n    val updateBulletinsButtonLabel: (List<BulletinItem>?) -> Unit,\n    val cancelTestCredentialsJob: () -> Unit\n)\n\n/**\n * Asetusten Osio 1: Yleiset (teema, kieli), Numeron-yhteys, kirjautumistesti,\n * tietojen poisto, taustatila ja tiedotteiden hallintalinkki.\n * Erotettu SettingsDialogHelper.kt-tiedostosta.\n */\ninternal object SettingsConnectionTabBuilder {\n\n    fun build(\n        context: Context,\n        secConn: LinearLayout,\n        ui: SettingsUiKit,\n        prefs: SharedPreferences,\n        en: Boolean,\n        anyBackgroundEnabled: Boolean,\n        isDialogDismissedProvider: () -> Boolean,\n        existingPasswordProvider: () -> String,\n        onWipeDismissAndSave: () -> Unit\n    ): SettingsConnectionTabResult {\n        fun dp(v: Int): Int = ui.dp(v)\n\n        val (themeInfoBg, themeInfoBd, themeInfoFg) = ui.infoColors\n        val (themeNegBg, themeNegBd, themeNegFg) = ui.negativeColors\n\n        val themeCard = ui.createSectionCard(secConn, DemoModeHelper.str(context, R.string.ui_a877dc2f))\n        val initialThemeMode = UiStyleHelper.getThemeMode(context)\n        var selectedThemeMode = initialThemeMode\n        themeCard.addView(ui.createLabel(DemoModeHelper.str(context, R.string.ui_a82be9d0)))\n        val themeSegBar = UiStyleHelper.SlidingSegmentBar(context, paddingDp = 3).apply {\n            applyTheme(ui.themeCardAltHex)\n            layoutParams = LinearLayout.LayoutParams(\n                LinearLayout.LayoutParams.MATCH_PARENT,\n                LinearLayout.LayoutParams.WRAP_CONTENT\n            ).apply {\n                bottomMargin = dp(2)\n            }\n        }\n        val themeModeChoices = listOf(\n            UiStyleHelper.THEME_SYSTEM to DemoModeHelper.str(context, R.string.settings_lang_auto),\n            UiStyleHelper.THEME_LIGHT to DemoModeHelper.str(context, R.string.ui_be48c6d8),\n            UiStyleHelper.THEME_DARK to DemoModeHelper.str(context, R.string.ui_7a977434),\n            UiStyleHelper.THEME_AMOLED to "AMOLED"\n        )\n        fun refreshThemeModeBtns(animate: Boolean = true) {\n            val idx = themeModeChoices.indexOfFirst { it.first == selectedThemeMode }.coerceAtLeast(0)\n            themeSegBar.selectIndex(idx, animate = animate)\n        }\n        for ((modeKey, modeLabel) in themeModeChoices) {\n            val b = Button(context).apply {\n                text = modeLabel\n                isAllCaps = false\n                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)\n                setPadding(dp(2), dp(2), dp(2), dp(2))\n                minWidth = 0\n                minimumWidth = 0\n                minHeight = 0\n                minimumHeight = dp(34)\n                maxLines = 1\n                setOnClickListener {\n                    if (selectedThemeMode != modeKey) {\n                        UiStyleHelper.performTickHaptic(it)\n                        selectedThemeMode = modeKey\n                        refreshThemeModeBtns(animate = true)\n                    }\n                }\n            }\n            themeSegBar.addSegmentButton(b, heightDp = 34)\n        }\n        refreshThemeModeBtns(animate = false)\n        themeCard.addView(themeSegBar)\n\n        val initialAppLanguage = DemoModeHelper.getAppLanguage(context)\n        var selectedAppLanguage = initialAppLanguage\n        themeCard.addView(ui.createLabel(DemoModeHelper.str(context, R.string.settings_app_language_label)))\n        val langSegBar = UiStyleHelper.SlidingSegmentBar(context, paddingDp = 3).apply {\n            applyTheme(ui.themeCardAltHex)\n            layoutParams = LinearLayout.LayoutParams(\n                LinearLayout.LayoutParams.MATCH_PARENT,\n                LinearLayout.LayoutParams.WRAP_CONTENT\n            ).apply {\n                bottomMargin = dp(2)\n            }\n        }\n        val langModeChoices = listOf(\n            DemoModeHelper.LANG_SYSTEM to DemoModeHelper.str(context, R.string.settings_lang_auto),\n            DemoModeHelper.LANG_FI to DemoModeHelper.str(context, R.string.settings_lang_fi),\n            DemoModeHelper.LANG_EN to DemoModeHelper.str(context, R.string.settings_lang_en)\n        )\n        fun refreshLangModeBtns(animate: Boolean = true) {\n            val idx = langModeChoices.indexOfFirst { it.first == selectedAppLanguage }.coerceAtLeast(0)\n            langSegBar.selectIndex(idx, animate = animate)\n        }\n        for ((langKey, langLabel) in langModeChoices) {\n            val b = Button(context).apply {\n                text = langLabel\n                isAllCaps = false\n                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)\n                setPadding(dp(2), dp(2), dp(2), dp(2))\n                minWidth = 0\n                minimumWidth = 0\n                minHeight = 0\n                minimumHeight = dp(34)\n                maxLines = 1\n                setOnClickListener {\n                    if (selectedAppLanguage != langKey) {\n                        UiStyleHelper.performTickHaptic(it)\n                        selectedAppLanguage = langKey\n                        refreshLangModeBtns(animate = true)\n                    }\n                }\n            }\n            langSegBar.addSegmentButton(b, heightDp = 34)\n        }\n        refreshLangModeBtns(animate = false)\n        themeCard.addView(langSegBar)\n\n        val authCard = ui.createSectionCard(secConn, DemoModeHelper.str(context, R.string.ui_8c4a5c47))\n\n        authCard.addView(ui.createLabel(DemoModeHelper.str(context, R.string.ui_454a3710)))\n        val savedServerUrlPref = (prefs.getString("server_url", "") ?: "").trim()\n        val savedOrgPref = (prefs.getString("org_raw_input", "") ?: "").trim()\n            .ifEmpty { savedServerUrlPref }\n        val editOrg = EditText(context).apply {\n            hint = "demo"\n            setText(savedOrgPref)\n            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI\n            isSingleLine = true\n            ui.styleEditText(this)\n        }\n        authCard.addView(editOrg)\n        val tvOrgPreview = TextView(context).apply {\n            setTextColor(ui.accentColor)\n            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)\n            setPadding(dp(4), dp(4), dp(4), dp(2))\n            visibility = View.GONE\n        }\n        fun updateOrgPreview() {\n            val raw = editOrg.text.toString().trim()\n            if (raw.isEmpty()) {\n                tvOrgPreview.visibility = View.GONE\n            } else if (UrlNormalizer.isDemoInput(raw)) {\n                tvOrgPreview.text = "→ ${DemoModeHelper.str(context, R.string.settings_org_preview_demo)}"\n                tvOrgPreview.setTextColor(ui.mutedTextColor)\n                tvOrgPreview.visibility = View.VISIBLE\n            } else {\n                val norm = UrlNormalizer.normalizeOrgUrl(raw)\n                if (norm.isNotEmpty()) {\n                    tvOrgPreview.text = "→ $norm"\n                    tvOrgPreview.setTextColor(ui.accentColor)\n                    tvOrgPreview.visibility = View.VISIBLE\n                } else {\n                    tvOrgPreview.visibility = View.GONE\n                }\n            }\n        }\n        updateOrgPreview()\n        editOrg.addTextChangedListener(object : TextWatcher {\n            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}\n            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}\n            override fun afterTextChanged(s: Editable?) {\n                updateOrgPreview()\n            }\n        })\n        authCard.addView(tvOrgPreview)\n\n        authCard.addView(ui.createLabel(DemoModeHelper.str(context, R.string.ui_c5623e20)))\n        val editUser = EditText(context).apply {\n            hint = DemoModeHelper.str(context, R.string.ui_c5623e20)\n            setText("")\n            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS\n            isSingleLine = true\n            setAutofillHints(View.AUTOFILL_HINT_USERNAME)\n            importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_YES\n            ui.styleEditText(this)\n        }\n        authCard.addView(editUser)\n\n        authCard.addView(ui.createLabel(DemoModeHelper.str(context, R.string.ui_f8d223a3)))\n        var passwordVisible = false\n        val editPass = EditText(context).apply {\n            hint = DemoModeHelper.str(context, R.string.ui_f8d223a3)\n            setText("")\n            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD\n            transformationMethod = PasswordTransformationMethod.getInstance()\n            isSingleLine = true\n            setAutofillHints(View.AUTOFILL_HINT_PASSWORD)\n            importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_YES\n            ui.styleEditText(this)\n            setPadding(dp(12), dp(10), dp(46), dp(10))\n        }\n        val btnTogglePass = ImageButton(context).apply {\n            background = UiStyleHelper.rippleTransparentBg(context, 99f)\n            scaleType = ImageView.ScaleType.CENTER_INSIDE\n            setImageDrawable(UiStyleHelper.tintedIconDrawable(context, R.drawable.ic_visibility, ui.themeTextMuted, 20))\n            contentDescription = DemoModeHelper.str(context, R.string.settings_pass_show)\n            setOnClickListener {\n                UiStyleHelper.performTickHaptic(it)\n                val selStart = editPass.selectionStart.coerceAtLeast(0)\n                val selEnd = editPass.selectionEnd.coerceAtLeast(0)\n                passwordVisible = !passwordVisible\n                editPass.transformationMethod = if (passwordVisible) null else PasswordTransformationMethod.getInstance()\n                val iconRes = if (passwordVisible) R.drawable.ic_visibility_off else R.drawable.ic_visibility\n                setImageDrawable(UiStyleHelper.tintedIconDrawable(context, iconRes, ui.themeTextMuted, 20))\n                contentDescription = DemoModeHelper.str(\n                    context,\n                    if (passwordVisible) R.string.settings_pass_hide else R.string.settings_pass_show\n                )\n                val len = editPass.text?.length ?: 0\n                editPass.setSelection(selStart.coerceAtMost(len), selEnd.coerceAtMost(len))\n            }\n        }\n        val passWrap = FrameLayout(context).apply {\n            addView(\n                editPass,\n                FrameLayout.LayoutParams(\n                    FrameLayout.LayoutParams.MATCH_PARENT,\n                    FrameLayout.LayoutParams.WRAP_CONTENT\n                )\n            )\n            addView(\n                btnTogglePass,\n                FrameLayout.LayoutParams(dp(40), dp(40), Gravity.END or Gravity.CENTER_VERTICAL).apply {\n                    marginEnd = dp(4)\n                }\n            )\n        }\n        authCard.addView(passWrap)\n\n        val tvTestStatus = TextView(context).apply {\n            text = ""\n            setTextColor(ui.mutedTextColor)\n            textSize = 13f\n            setPadding(0, dp(8), 0, dp(2))\n        }\n\n        var testCredentialsJob: Job? = null\n        val btnTestCredentials = Button(context).apply {\n            text = DemoModeHelper.str(context, R.string.ui_b9bc63ac)\n            ui.styleButton(this, themeInfoBg, themeInfoBd, themeInfoFg)\n            setOnClickListener {\n                val normalizedUrl = UrlNormalizer.normalizeOrgUrl(editOrg.text.toString())\n                val user = editUser.text.toString().trim()\n                val typedPass = editPass.text.toString()\n                val pass = if (typedPass.isNotEmpty()) typedPass else existingPasswordProvider()\n\n                if (normalizedUrl.isEmpty()) {\n                    tvTestStatus.setTextColor(ui.negTextColor)\n                    tvTestStatus.text = DemoModeHelper.str(context, R.string.ui_ced5f25c)\n                    return@setOnClickListener\n                }\n                if (user.isEmpty() || pass.isEmpty()) {\n                    tvTestStatus.setTextColor(ui.negTextColor)\n                    tvTestStatus.text = DemoModeHelper.str(context, R.string.ui_4d22b341)\n                    return@setOnClickListener\n                }\n                if (DemoModeHelper.isDemoCredentials(editOrg.text.toString(), user, pass)) {\n                    tvTestStatus.setTextColor(ui.posTextColor)\n                    tvTestStatus.text = DemoModeHelper.str(context, R.string.ui_c5ed3800)\n                    return@setOnClickListener\n                }\n\n                isEnabled = false\n                tvTestStatus.setTextColor(ui.accentColor)\n                tvTestStatus.text = DemoModeHelper.str(context, R.string.auth_testing_url, normalizedUrl)\n\n                testCredentialsJob?.cancel()\n                testCredentialsJob = SettingsSystemHelper.testCredentialsAsync(context, normalizedUrl, user, pass) { success, message ->\n                    if (isDialogDismissedProvider()) return@testCredentialsAsync\n                    isEnabled = true\n                    tvTestStatus.setTextColor(if (success) ui.posTextColor else ui.negTextColor)\n                    tvTestStatus.text = message\n                }\n            }\n        }\n        authCard.addView(btnTestCredentials)\n        authCard.addView(tvTestStatus)\n        authCard.addView(TextView(context).apply {\n            text = DemoModeHelper.str(context, R.string.ui_36fc19d3)\n            textSize = 11f\n            setTextColor(ui.mutedTextColor)\n            setPadding(0, dp(8), 0, dp(4))\n        })\n        authCard.addView(TextView(context).apply {\n            text = DemoModeHelper.str(context, R.string.ui_81489e67)\n            textSize = 12.5f\n            setTypeface(null, Typeface.BOLD)\n            setTextColor(ui.accentColor)\n            paintFlags = paintFlags or Paint.UNDERLINE_TEXT_FLAG\n            setPadding(0, dp(4), 0, dp(2))\n            setOnClickListener { SettingsSystemHelper.openPrivacyPolicy(context) }\n        })\n\n        val btnDeleteAllData = Button(context).apply {\n            text = DemoModeHelper.str(context, R.string.ui_3613bee8)\n            ui.styleButton(this, themeNegBg, themeNegBd, themeNegFg)\n            setOnClickListener {\n                UiStyleHelper.performTickHaptic(it)\n                ui.showConfirmSheet(\n                    header = DemoModeHelper.str(context, R.string.ui_a3b7d606),\n                    message = DemoModeHelper.str(context, R.string.ui_faed1df2),\n                    positiveLabel = DemoModeHelper.str(context, R.string.ui_aa38971c),\n                    negativeLabel = DemoModeHelper.str(context, R.string.ui_10cb154e),\n                    positiveDanger = true,\n                    onPositive = {\n                        val appCtx = context.applicationContext\n                        val wipeLangEn = DemoModeHelper.isEnglish(context)\n                        AppCoroutines.launchIo {\n                            val savedUserTag = try {\n                                CalendarSyncHelper.getUserTag(appCtx)\n                            } catch (_: Exception) {\n                                ""\n                            }\n                            val (targetCalId, futureCount) = try {\n                                val calId = CalendarSyncHelper.getTargetCalendarId(appCtx)\n                                val cnt = if (calId != null) {\n                                    CalendarSyncHelper.countFutureSyncedEvents(\n                                        appCtx,\n                                        calId,\n                                        userTagOverride = savedUserTag\n                                    )\n                                } else {\n                                    0\n                                }\n                                calId to cnt\n                            } catch (_: Exception) {\n                                null to 0\n                            }\n                            SettingsSystemHelper.wipeLocalAppData(appCtx)\n                            withContext(Dispatchers.Main) {\n                                val act = context as? Activity\n                                if (act != null && (act.isFinishing || act.isDestroyed)) return@withContext\n                                fun finishWipe(deletedCalEvents: Boolean = false) {\n                                    onWipeDismissAndSave()\n                                    val msg = DemoModeHelper.strByLang(\n                                        appCtx,\n                                        wipeLangEn,\n                                        if (deletedCalEvents) R.string.settings_wipe_done_all else R.string.settings_wipe_done_local\n                                    )\n                                    Toast.makeText(appCtx, msg, Toast.LENGTH_SHORT).show()\n                                }\n                                if (targetCalId != null && futureCount > 0) {\n                                    ui.showConfirmSheet(\n                                        header = DemoModeHelper.strByLang(context, wipeLangEn, R.string.ui_e707b642),\n                                        message = DemoModeHelper.strByLang(context, wipeLangEn, R.string.settings_wipe_cal_confirm_msg, futureCount),\n                                        positiveLabel = DemoModeHelper.strByLang(context, wipeLangEn, R.string.ui_66f0683e),\n                                        negativeLabel = DemoModeHelper.strByLang(context, wipeLangEn, R.string.ui_26417e4f),\n                                        positiveDanger = true,\n                                        onPositive = {\n                                            AppCoroutines.launchIo {\n                                                try {\n                                                    CalendarSyncHelper.deleteFutureSyncedEvents(\n                                                        appCtx,\n                                                        targetCalId,\n                                                        userTagOverride = savedUserTag\n                                                    )\n                                                } catch (_: Exception) {\n                                                }\n                                                withContext(Dispatchers.Main) {\n                                                    finishWipe(deletedCalEvents = true)\n                                                }\n                                            }\n                                        },\n                                        onNegative = { finishWipe(deletedCalEvents = false) }\n                                    )\n                                } else {\n                                    finishWipe(deletedCalEvents = false)\n                                }\n                            }\n                        }\n                    },\n                    onNegative = {}\n                )\n            }\n        }\n        authCard.addView(\n            btnDeleteAllData,\n            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {\n                topMargin = dp(10)\n            }\n        )\n\n        val statusCard = ui.createSectionCard(secConn, DemoModeHelper.str(context, R.string.ui_bbffaf25))\n        val lastSyncMs = prefs.getLong("last_calendar_sync_ms", 0L)\n\n        ui.addStatusRow(\n            statusCard,\n            DemoModeHelper.str(context, R.string.ui_be44ee05),\n            SettingsSystemHelper.formatTimestamp(lastSyncMs, DemoModeHelper.str(context, R.string.ui_361a56d7), en)\n        )\n        val (nextSyncValueTv, _) = ui.addStatusRow(\n            statusCard,\n            DemoModeHelper.str(context, R.string.ui_2a325f71),\n            if (!anyBackgroundEnabled) {\n                DemoModeHelper.str(context, R.string.ui_c59b3898)\n            } else {\n                SettingsSystemHelper.formatTimestamp(\n                    prefs.getLong("next_calendar_sync_ms", 0L),\n                    DemoModeHelper.str(context, R.string.ui_892328a9),\n                    en\n                )\n            }\n        )\n        if (anyBackgroundEnabled) {\n            try {\n                val future = WorkManager.getInstance(context).getWorkInfosForUniqueWork("NumeronVuorovahtiSync")\n                future.addListener({\n                    if (isDialogDismissedProvider()) return@addListener\n                    try {\n                        val infos = future.get()\n                        val nextRun = infos.firstOrNull { !it.state.isFinished }?.nextScheduleTimeMillis ?: 0L\n                        if (nextRun > System.currentTimeMillis() && nextRun < Long.MAX_VALUE) {\n                            nextSyncValueTv.text = SettingsSystemHelper.formatTimestamp(\n                                nextRun,\n                                DemoModeHelper.str(context, R.string.ui_892328a9),\n                                en\n                            )\n                        }\n                    } catch (_: Exception) {\n                    }\n                }, ContextCompat.getMainExecutor(context))\n            } catch (_: Exception) {\n            }\n        }\n        val powerManager = context.getSystemService(Context.POWER_SERVICE) as PowerManager\n        val (batteryOptValueTv, batteryOptSubTv) = ui.addStatusRow(\n            statusCard,\n            DemoModeHelper.str(context, R.string.ui_785b54a2),\n            "",\n            ""\n        )\n        statusCard.getChildAt(statusCard.childCount - 1).setOnClickListener {\n            SettingsSystemHelper.openBatteryOptimizationSettings(context)\n        }\n\n        val bulletinsSettingsCard = ui.createSectionCard(secConn, DemoModeHelper.str(context, R.string.bulletins_section_title))\n        bulletinsSettingsCard.addView(\n            TextView(context).apply {\n                text = DemoModeHelper.str(context, R.string.bulletins_section_desc)\n                setTextColor(ui.mutedTextColor)\n                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)\n                setPadding(0, 0, 0, dp(10))\n            }\n        )\n        val btnManageBulletins = Button(context).apply {\n            text = DemoModeHelper.str(context, R.string.bulletins_open_btn)\n            ui.styleButton(this, themeInfoBg, themeInfoBd, themeInfoFg)\n        }\n        bulletinsSettingsCard.addView(btnManageBulletins)\n\n        val updateBulletinsButtonLabel: (List<BulletinItem>?) -> Unit = { items ->\n            val list = items.orEmpty()\n            val hidden = NativeBulletinsSheet.countHiddenBulletins(context, list)\n            btnManageBulletins.text = when {\n                hidden > 0 -> DemoModeHelper.str(context, R.string.bulletins_btn_with_hidden, list.size, hidden)\n                list.isNotEmpty() -> DemoModeHelper.str(context, R.string.bulletins_btn_with_count, list.size)\n                else -> DemoModeHelper.str(context, R.string.bulletins_open_btn)\n            }\n        }\n\n        return SettingsConnectionTabResult(\n            initialThemeMode = initialThemeMode,\n            getSelectedThemeMode = { selectedThemeMode },\n            initialAppLanguage = initialAppLanguage,\n            getSelectedAppLanguage = { selectedAppLanguage },\n            savedServerUrlPref = savedServerUrlPref,\n            savedOrgPref = savedOrgPref,\n            editOrg = editOrg,\n            editUser = editUser,\n            editPass = editPass,\n            tvTestStatus = tvTestStatus,\n            powerManager = powerManager,\n            batteryOptValueTv = batteryOptValueTv,\n            batteryOptSubTv = batteryOptSubTv,\n            btnManageBulletins = btnManageBulletins,\n            updateBulletinsButtonLabel = updateBulletinsButtonLabel,\n            cancelTestCredentialsJob = { testCredentialsJob?.cancel() }\n        )\n    }\n}\n'

SETTINGS_CALENDAR_TAB_BUILDER_KT = 'package fi.numeron.vuorovahti\n\nimport android.Manifest\nimport android.app.Activity\nimport android.content.Context\nimport android.content.SharedPreferences\nimport android.content.pm.PackageManager\nimport android.graphics.Color\nimport android.graphics.Typeface\nimport android.text.Editable\nimport android.text.InputType\nimport android.text.TextUtils\nimport android.text.TextWatcher\nimport android.util.TypedValue\nimport android.view.Gravity\nimport android.view.View\nimport android.widget.Button\nimport android.widget.EditText\nimport android.widget.HorizontalScrollView\nimport android.widget.LinearLayout\nimport android.widget.Switch\nimport android.widget.TextView\nimport android.widget.Toast\nimport androidx.core.app.ActivityCompat\nimport androidx.core.content.ContextCompat\nimport kotlinx.coroutines.Dispatchers\nimport kotlinx.coroutines.withContext\n\ninternal data class SettingsCalendarTabResult(\n    val switchSyncCalendar: Switch,\n    val getSelectedCalendarOption: () -> CalendarOption?,\n    val getInitialSelectedCalId: () -> Long?,\n    val applyCalendarOptions: (List<CalendarOption>) -> Unit,\n    val editUserTag: EditText,\n    val btnSync: Button,\n    val btnChanges: Button,\n    val initialMorningRgb: Int,\n    val initialEveningRgb: Int,\n    val initialNightRgb: Int,\n    val getSelectedMorningRgb: () -> Int,\n    val getSelectedEveningRgb: () -> Int,\n    val getSelectedNightRgb: () -> Int,\n    val initialTintedShifts: Boolean,\n    val shiftStylePicker: ShiftStylePickerHandle,\n    val initialShowShiftPeriods: Boolean,\n    val switchShowShiftPeriods: Switch,\n    val initialPeriodBalance: Boolean,\n    val switchPeriodBalance: Switch,\n    val initialShowHolidays: Boolean,\n    val switchShowHolidays: Switch,\n    val initialShortRest: Boolean,\n    val switchShortRest: Switch,\n    val initialHighlightOther: Boolean,\n    val switchHighlightOther: Switch,\n    val editHomeUnit: EditText,\n    val populateHomeUnitChips: (List<String>) -> Unit\n)\n\n/**\n * Asetusten Osio 2: Kalenterisynkronointi, vuorovärit & tyyli, jaksot, saldoseuranta\n * sekä korostukset.\n * Erotettu SettingsDialogHelper.kt-tiedostosta.\n */\ninternal object SettingsCalendarTabBuilder {\n\n    private val SHIFT_COLOR_RGBS = listOf(\n        Color.rgb(22, 101, 74),\n        Color.rgb(62, 138, 110),\n        Color.rgb(32, 98, 148),\n        Color.rgb(58, 92, 138),\n        Color.rgb(106, 58, 128),\n        Color.rgb(138, 78, 124),\n        Color.rgb(166, 86, 46),\n        Color.rgb(168, 124, 38),\n        Color.rgb(156, 58, 58),\n        Color.rgb(82, 92, 108)\n    )\n\n    fun build(\n        context: Context,\n        secCal: LinearLayout,\n        ui: SettingsUiKit,\n        prefs: SharedPreferences,\n        initialSyncCalendar: Boolean,\n        defaultMorningRgb: Int,\n        defaultEveningRgb: Int,\n        defaultNightRgb: Int\n    ): SettingsCalendarTabResult {\n        fun dp(v: Int): Int = ui.dp(v)\n\n        val (themeInfoBg, themeInfoBd, themeInfoFg) = ui.infoColors\n\n        val calCard = ui.createSectionCard(secCal, DemoModeHelper.str(context, R.string.ui_63a55a53))\n        val calDetailsContainer = ui.createCollapsibleContainer(initialSyncCalendar)\n\n        val switchSyncCalendar = ui.createToggleRow(\n            parent = calCard,\n            title = DemoModeHelper.str(context, R.string.ui_1d9f2dec),\n            subtitle = DemoModeHelper.str(context, R.string.ui_790e5d4c),\n            initialChecked = initialSyncCalendar\n        ) { enabled ->\n            ui.animateCollapsibleSection(calDetailsContainer, enabled)\n        }\n\n        calDetailsContainer.addView(ui.createLabel(DemoModeHelper.str(context, R.string.ui_d00a352c)))\n        var availableCalendars: List<CalendarOption> = emptyList()\n        var selectedCalendarOption: CalendarOption? = null\n        var initialSelectedCalId: Long? = null\n        val calChevronDrawable = UiStyleHelper.tintedIconDrawable(context, R.drawable.ic_chevron_down, UiStyleHelper.textMutedHex(context), 18)\n        lateinit var btnCalendarPicker: Button\n        fun setCalendarPickerDisplay(opt: CalendarOption?) {\n            if (opt != null) {\n                btnCalendarPicker.text = opt.toString()\n                btnCalendarPicker.setTextColor(ui.primaryTextColor)\n                btnCalendarPicker.setCompoundDrawables(\n                    ui.createCalendarColorDotDrawable(opt.color, 10),\n                    null,\n                    calChevronDrawable,\n                    null\n                )\n            } else {\n                btnCalendarPicker.setCompoundDrawables(null, null, calChevronDrawable, null)\n            }\n        }\n        btnCalendarPicker = Button(context).apply {\n            text = DemoModeHelper.str(context, R.string.ui_f1f9014b)\n            isAllCaps = false\n            gravity = Gravity.START or Gravity.CENTER_VERTICAL\n            maxLines = 1\n            ellipsize = TextUtils.TruncateAt.END\n            setTextColor(ui.mutedTextColor)\n            textSize = 14f\n            background = UiStyleHelper.rippleHairlineBg(context, ui.themeCardAltHex, 12f, strokeHex = ui.themeBorderHex)\n            setPadding(dp(12), dp(10), dp(10), dp(10))\n            compoundDrawablePadding = dp(8)\n            setCompoundDrawables(null, null, calChevronDrawable, null)\n            isEnabled = false\n            setOnClickListener {\n                if (availableCalendars.isEmpty()) return@setOnClickListener\n                UiStyleHelper.performTickHaptic(it)\n                val sheetRoot = LinearLayout(context).apply {\n                    orientation = LinearLayout.VERTICAL\n                    setPadding(dp(20), dp(4), dp(20), dp(6))\n                }\n                sheetRoot.addView(TextView(context).apply {\n                    text = DemoModeHelper.str(context, R.string.ui_4bb0a19c)\n                    setTextColor(ui.accentColor)\n                    textSize = 11.5f\n                    setTypeface(null, Typeface.BOLD)\n                    letterSpacing = 0.06f\n                    setPadding(0, 0, 0, dp(10))\n                })\n                val calSheet = UiStyleHelper.createBottomSheetDialog(context, sheetRoot, accentHex = ui.themeAccent)\n                for (opt in availableCalendars) {\n                    val active = opt.id == selectedCalendarOption?.id\n                    val optBtn = Button(context).apply {\n                        text = opt.toString()\n                        isAllCaps = false\n                        gravity = Gravity.START or Gravity.CENTER_VERTICAL\n                        setTextColor(if (active) ui.primaryTextColor else ui.secondaryTextColor)\n                        textSize = 14f\n                        setTypeface(null, if (active) Typeface.BOLD else Typeface.NORMAL)\n                        background = if (active) {\n                            UiStyleHelper.rippleHairlineBg(context, themeInfoBg, 12f, strokeHex = themeInfoBd)\n                        } else {\n                            UiStyleHelper.rippleHairlineBg(context, ui.themeCardAltHex, 12f, strokeHex = null)\n                        }\n                        setPadding(dp(14), dp(11), dp(14), dp(11))\n                        compoundDrawablePadding = dp(10)\n                        setCompoundDrawables(ui.createCalendarColorDotDrawable(opt.color, 11), null, null, null)\n                        setOnClickListener {\n                            UiStyleHelper.performTickHaptic(it)\n                            selectedCalendarOption = opt\n                            setCalendarPickerDisplay(opt)\n                            calSheet.dismiss()\n                        }\n                    }\n                    sheetRoot.addView(\n                        optBtn,\n                        LinearLayout.LayoutParams(\n                            LinearLayout.LayoutParams.MATCH_PARENT,\n                            LinearLayout.LayoutParams.WRAP_CONTENT\n                        ).apply { bottomMargin = dp(8) }\n                    )\n                }\n                calSheet.show()\n            }\n        }\n        calDetailsContainer.addView(\n            btnCalendarPicker,\n            LinearLayout.LayoutParams(\n                LinearLayout.LayoutParams.MATCH_PARENT,\n                LinearLayout.LayoutParams.WRAP_CONTENT\n            )\n        )\n\n        val btnGrantCalPerm = Button(context).apply {\n            text = DemoModeHelper.str(context, R.string.settings_grant_cal_perm)\n            ui.styleButton(this, themeInfoBg, themeInfoBd, themeInfoFg)\n            visibility = View.GONE\n            setOnClickListener {\n                UiStyleHelper.performTickHaptic(it)\n                val hostAct = context as? Activity\n                if (hostAct != null) {\n                    ActivityCompat.requestPermissions(\n                        hostAct,\n                        arrayOf(Manifest.permission.READ_CALENDAR, Manifest.permission.WRITE_CALENDAR),\n                        109\n                    )\n                } else {\n                    SettingsSystemHelper.openBatteryOptimizationSettings(context)\n                }\n            }\n        }\n        calDetailsContainer.addView(btnGrantCalPerm)\n\n        val applyCalendarOptions: (List<CalendarOption>) -> Unit = { cals ->\n            availableCalendars = cals\n            val hasCalPerm = ContextCompat.checkSelfPermission(context, Manifest.permission.READ_CALENDAR) == PackageManager.PERMISSION_GRANTED &&\n                ContextCompat.checkSelfPermission(context, Manifest.permission.WRITE_CALENDAR) == PackageManager.PERMISSION_GRANTED\n            btnGrantCalPerm.visibility = if (hasCalPerm) View.GONE else View.VISIBLE\n            if (cals.isNotEmpty()) {\n                val targetId = selectedCalendarOption?.id ?: prefs.getLong("calendar_id", -1L)\n                val idx = cals.indexOfFirst { it.id == targetId }\n                val targetIdx = if (idx >= 0) idx else 0\n                val chosen = cals[targetIdx]\n                if (initialSelectedCalId == null) {\n                    initialSelectedCalId = chosen.id\n                }\n                selectedCalendarOption = chosen\n                setCalendarPickerDisplay(chosen)\n                btnCalendarPicker.isEnabled = true\n            } else {\n                selectedCalendarOption = null\n                val emptyLabel = if (hasCalPerm) {\n                    DemoModeHelper.str(context, R.string.ui_b8387ecb)\n                } else {\n                    DemoModeHelper.str(context, R.string.ui_11e1e7e6)\n                }\n                setCalendarPickerDisplay(null)\n                btnCalendarPicker.text = emptyLabel\n                btnCalendarPicker.setTextColor(ui.mutedTextColor)\n                btnCalendarPicker.isEnabled = false\n            }\n        }\n\n        calDetailsContainer.addView(ui.createLabel(DemoModeHelper.str(context, R.string.ui_63968ae1)))\n        val editUserTag = EditText(context).apply {\n            hint = DemoModeHelper.str(context, R.string.ui_f834a166)\n            setText(prefs.getString("calendar_user_tag", ""))\n            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_WORDS\n            isSingleLine = true\n            ui.styleEditText(this)\n        }\n        calDetailsContainer.addView(editUserTag)\n        val tvUserTagPreview = TextView(context).apply {\n            setTextColor(ui.mutedTextColor)\n            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)\n            setPadding(dp(4), dp(4), dp(4), dp(2))\n            visibility = View.GONE\n        }\n        fun updateUserTagPreview() {\n            val tag = editUserTag.text.toString().trim()\n            if (tag.isNotEmpty()) {\n                tvUserTagPreview.text = DemoModeHelper.str(\n                    context,\n                    R.string.settings_tag_preview,\n                    DemoModeHelper.str(context, R.string.notif_default_subtitle),\n                    tag\n                )\n                tvUserTagPreview.visibility = View.VISIBLE\n            } else {\n                tvUserTagPreview.visibility = View.GONE\n            }\n        }\n        updateUserTagPreview()\n        editUserTag.addTextChangedListener(object : TextWatcher {\n            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}\n            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}\n            override fun afterTextChanged(s: Editable?) {\n                updateUserTagPreview()\n            }\n        })\n        calDetailsContainer.addView(tvUserTagPreview)\n        calCard.addView(calDetailsContainer)\n\n        val calActionsCard = ui.createSectionCard(secCal, DemoModeHelper.str(context, R.string.ui_d3ff0e17))\n        val btnSync = Button(context).apply {\n            text = DemoModeHelper.str(context, R.string.ui_d56c95b7)\n            ui.styleButton(this, "#1982C4", "#38BDF8", "#FFFFFF")\n        }\n        calActionsCard.addView(btnSync)\n\n        val btnChanges = Button(context).apply {\n            text = DemoModeHelper.str(context, R.string.ui_91c04807)\n            ui.styleButton(this, ui.themeBtnHex, ui.themeBorderHex, ui.themeTextPrimary)\n        }\n        calActionsCard.addView(btnChanges)\n\n        // Väripallovalitsimet (näkyvät aina, koska värit vaikuttavat myös natiivikalenteriin ja widgettiin!)\n        val colorsCard = ui.createSectionCard(secCal, DemoModeHelper.str(context, R.string.ui_1db049a2))\n        val colorNames = DemoModeHelper.strArray(context, R.array.shift_color_names)\n        val localizedColors = SHIFT_COLOR_RGBS.mapIndexed { idx, rgb ->\n            ShiftColorChoice(colorNames.getOrElse(idx) { "" }, rgb)\n        }\n\n        val initialMorningRgb = prefs.getInt("color_morning_rgb", defaultMorningRgb)\n        val initialEveningRgb = prefs.getInt("color_evening_rgb", defaultEveningRgb)\n        val initialNightRgb = prefs.getInt("color_night_rgb", defaultNightRgb)\n        var selectedMorningRgb = initialMorningRgb\n        var selectedEveningRgb = initialEveningRgb\n        var selectedNightRgb = initialNightRgb\n\n        lateinit var shiftStylePicker: ShiftStylePickerHandle\n        val setMorningDot = ui.addColorDotPicker(colorsCard, DemoModeHelper.str(context, R.string.notif_default_subtitle), localizedColors, selectedMorningRgb) {\n            selectedMorningRgb = it\n            shiftStylePicker.updatePreviewColor(it)\n        }\n        val setEveningDot = ui.addColorDotPicker(colorsCard, DemoModeHelper.str(context, R.string.ui_1ccb808d), localizedColors, selectedEveningRgb) { selectedEveningRgb = it }\n        val setNightDot = ui.addColorDotPicker(colorsCard, DemoModeHelper.str(context, R.string.ui_452c6e5d), localizedColors, selectedNightRgb) { selectedNightRgb = it }\n\n        val initialTintedShifts = prefs.getBoolean(UiStyleHelper.PREF_TINTED_SHIFTS, false)\n        shiftStylePicker = ui.createShiftStylePicker(\n            parent = colorsCard,\n            initialTinted = initialTintedShifts,\n            initialPreviewRgb = selectedMorningRgb\n        )\n\n        val origColorsHeader = colorsCard.getChildAt(0)\n        if (origColorsHeader is TextView) {\n            colorsCard.removeViewAt(0)\n            origColorsHeader.setPadding(0, 0, 0, 0)\n            val headerRow = LinearLayout(context).apply {\n                orientation = LinearLayout.HORIZONTAL\n                gravity = Gravity.CENTER_VERTICAL\n                setPadding(0, 0, 0, dp(8))\n            }\n            headerRow.addView(origColorsHeader, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))\n            val btnResetColors = TextView(context).apply {\n                text = DemoModeHelper.str(context, R.string.settings_colors_reset)\n                setTextColor(ui.accentColor)\n                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)\n                setTypeface(null, Typeface.BOLD)\n                background = UiStyleHelper.rippleTransparentBg(context, 8f)\n                setPadding(dp(8), dp(4), dp(6), dp(4))\n                setOnClickListener {\n                    UiStyleHelper.performTickHaptic(it)\n                    selectedMorningRgb = defaultMorningRgb\n                    selectedEveningRgb = defaultEveningRgb\n                    selectedNightRgb = defaultNightRgb\n                    setMorningDot(defaultMorningRgb)\n                    setEveningDot(defaultEveningRgb)\n                    setNightDot(defaultNightRgb)\n                    shiftStylePicker.updatePreviewColor(defaultMorningRgb)\n                }\n            }\n            headerRow.addView(btnResetColors)\n            colorsCard.addView(headerRow, 0)\n        }\n\n        val displayCard = ui.createSectionCard(secCal, DemoModeHelper.str(context, R.string.ui_5715babd))\n\n        val initialShowShiftPeriods = prefs.getBoolean("show_shift_periods", true)\n        val periodBalanceContainer = ui.createCollapsibleContainer(initialShowShiftPeriods)\n        val switchShowShiftPeriods = ui.createToggleRow(\n            parent = displayCard,\n            title = DemoModeHelper.str(context, R.string.ui_e0b683d4),\n            subtitle = DemoModeHelper.str(context, R.string.ui_cdaa07cb),\n            initialChecked = initialShowShiftPeriods\n        ) { enabled ->\n            ui.animateCollapsibleSection(periodBalanceContainer, enabled)\n        }\n\n        val initialPeriodBalance = prefs.getBoolean(PeriodBalanceManager.PREF_ENABLED, true)\n        val balanceResetContainer = ui.createCollapsibleContainer(initialPeriodBalance)\n        val switchPeriodBalance = ui.createToggleRow(\n            parent = periodBalanceContainer,\n            title = DemoModeHelper.str(context, R.string.ui_e706a128),\n            subtitle = DemoModeHelper.str(context, R.string.ui_7d97999e),\n            initialChecked = initialPeriodBalance\n        ) { enabled ->\n            ui.animateCollapsibleSection(balanceResetContainer, enabled)\n        }\n        val btnResetBalance = Button(context).apply {\n            text = DemoModeHelper.str(context, R.string.settings_reset_balance_btn)\n            ui.styleButton(this, ui.themeBtnHex, ui.themeBorderHex, ui.themeTextSecondary)\n            (layoutParams as? LinearLayout.LayoutParams)?.apply {\n                topMargin = dp(4)\n                bottomMargin = dp(4)\n            }\n            setOnClickListener {\n                UiStyleHelper.performTickHaptic(it)\n                ui.showConfirmSheet(\n                    header = DemoModeHelper.str(context, R.string.settings_reset_balance_title),\n                    message = DemoModeHelper.str(context, R.string.settings_reset_balance_msg),\n                    positiveLabel = DemoModeHelper.str(context, R.string.ui_66f0683e),\n                    negativeLabel = DemoModeHelper.str(context, R.string.ui_10cb154e),\n                    positiveDanger = true,\n                    onPositive = {\n                        val appCtx = context.applicationContext\n                        AppCoroutines.launchIo {\n                            PeriodBalanceManager.clearAllBaselines(appCtx)\n                            withContext(Dispatchers.Main) {\n                                Toast.makeText(\n                                    appCtx,\n                                    DemoModeHelper.str(appCtx, R.string.settings_reset_balance_done),\n                                    Toast.LENGTH_SHORT\n                                ).show()\n                            }\n                        }\n                    },\n                    onNegative = {}\n                )\n            }\n        }\n        balanceResetContainer.addView(btnResetBalance)\n        periodBalanceContainer.addView(balanceResetContainer)\n        displayCard.addView(periodBalanceContainer)\n\n        val initialShowHolidays = prefs.getBoolean("show_finnish_holidays", true)\n        val switchShowHolidays = ui.createToggleRow(\n            parent = displayCard,\n            title = DemoModeHelper.str(context, R.string.ui_d0b8aa4d),\n            subtitle = DemoModeHelper.str(context, R.string.ui_3dfb1972),\n            initialChecked = initialShowHolidays\n        )\n\n        val initialShortRest = prefs.getBoolean("show_short_rest_warning", true)\n        val switchShortRest = ui.createToggleRow(\n            parent = displayCard,\n            title = DemoModeHelper.str(context, R.string.ui_66c21b42),\n            subtitle = DemoModeHelper.str(context, R.string.ui_ca795625),\n            initialChecked = initialShortRest\n        )\n\n        val initialHighlightOther = prefs.getBoolean("highlight_other_location_shifts", false)\n        val otherDetailsContainer = ui.createCollapsibleContainer(initialHighlightOther)\n        val switchHighlightOther = ui.createToggleRow(\n            parent = displayCard,\n            title = DemoModeHelper.str(context, R.string.ui_8339744f),\n            subtitle = DemoModeHelper.str(context, R.string.ui_617d1ac6),\n            initialChecked = initialHighlightOther\n        ) { enabled ->\n            ui.animateCollapsibleSection(otherDetailsContainer, enabled)\n        }\n        otherDetailsContainer.addView(\n            ui.createLabel(DemoModeHelper.str(context, R.string.ui_c31d1f3f))\n        )\n        val editHomeUnit = EditText(context).apply {\n            hint = DemoModeHelper.str(context, R.string.ui_3bf6949d)\n            setText(prefs.getString("home_unit_name", ""))\n            inputType = InputType.TYPE_CLASS_TEXT\n            isSingleLine = true\n            ui.styleEditText(this)\n        }\n        otherDetailsContainer.addView(editHomeUnit)\n        val tvHomeUnitWarn = TextView(context).apply {\n            text = DemoModeHelper.str(context, R.string.settings_home_unit_missing_warn)\n            setTextColor(ui.warnIconColor)\n            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)\n            setPadding(dp(2), dp(6), dp(2), dp(2))\n        }\n        fun updateHomeUnitWarn() {\n            val needWarn = editHomeUnit.text.toString().trim().length < 2\n            tvHomeUnitWarn.visibility = if (needWarn) View.VISIBLE else View.GONE\n        }\n        updateHomeUnitWarn()\n        otherDetailsContainer.addView(tvHomeUnitWarn)\n\n        val homeUnitChipsBox = LinearLayout(context).apply {\n            orientation = LinearLayout.VERTICAL\n            visibility = View.GONE\n            setPadding(0, dp(6), 0, dp(2))\n        }\n        homeUnitChipsBox.addView(\n            TextView(context).apply {\n                text = DemoModeHelper.str(context, R.string.settings_home_unit_chips_hint)\n                setTextColor(ui.mutedTextColor)\n                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)\n                setPadding(dp(2), 0, 0, dp(5))\n            }\n        )\n        val homeUnitChipsRow = LinearLayout(context).apply {\n            orientation = LinearLayout.HORIZONTAL\n            gravity = Gravity.CENTER_VERTICAL\n        }\n        val homeUnitChipsScroll = HorizontalScrollView(context).apply {\n            isHorizontalScrollBarEnabled = false\n            addView(homeUnitChipsRow)\n        }\n        homeUnitChipsBox.addView(homeUnitChipsScroll)\n        val homeUnitChipButtons = mutableListOf<Pair<String, Button>>()\n        val homeUnitInfoFgColor = UiStyleHelper.parseColorCached(themeInfoFg)\n\n        fun refreshHomeUnitChipsState() {\n            val selectedNorms = editHomeUnit.text.toString()\n                .split(",", ";", "|")\n                .map { ShiftDomainUtils.normalizeUnitToken(it) }\n                .filter { it.length >= 2 }\n                .toSet()\n            for ((unitName, btn) in homeUnitChipButtons) {\n                val norm = ShiftDomainUtils.normalizeUnitToken(unitName)\n                val active = norm.isNotEmpty() && selectedNorms.contains(norm)\n                btn.background = if (active) {\n                    UiStyleHelper.rippleHairlineBg(context, themeInfoBg, 99f, strokeHex = themeInfoBd)\n                } else {\n                    UiStyleHelper.rippleHairlineBg(context, ui.themeCardAltHex, 99f, strokeHex = ui.themeBorderHex)\n                }\n                btn.setTextColor(if (active) homeUnitInfoFgColor else ui.secondaryTextColor)\n                btn.setTypeface(null, if (active) Typeface.BOLD else Typeface.NORMAL)\n            }\n        }\n\n        val populateHomeUnitChips: (List<String>) -> Unit = { units ->\n            homeUnitChipsRow.removeAllViews()\n            homeUnitChipButtons.clear()\n            if (units.isEmpty()) {\n                homeUnitChipsBox.visibility = View.GONE\n            } else {\n                for (uName in units) {\n                    val chipBtn = Button(context).apply {\n                        text = uName\n                        isAllCaps = false\n                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)\n                        setPadding(dp(10), dp(4), dp(10), dp(4))\n                        minWidth = 0\n                        minimumWidth = 0\n                        minHeight = 0\n                        minimumHeight = dp(30)\n                        setOnClickListener {\n                            UiStyleHelper.performTickHaptic(it)\n                            val normTarget = ShiftDomainUtils.normalizeUnitToken(uName)\n                            val existingParts = editHomeUnit.text.toString()\n                                .split(",")\n                                .map { p -> p.trim() }\n                                .filter { p -> p.isNotEmpty() }\n                                .toMutableList()\n                            val matchIdx = existingParts.indexOfFirst { p ->\n                                ShiftDomainUtils.normalizeUnitToken(p) == normTarget\n                            }\n                            if (matchIdx >= 0) {\n                                existingParts.removeAt(matchIdx)\n                            } else {\n                                existingParts.add(uName)\n                            }\n                            val nextText = existingParts.joinToString(", ")\n                            editHomeUnit.setText(nextText)\n                            editHomeUnit.setSelection(nextText.length)\n                            refreshHomeUnitChipsState()\n                        }\n                    }\n                    homeUnitChipButtons.add(uName to chipBtn)\n                    homeUnitChipsRow.addView(\n                        chipBtn,\n                        LinearLayout.LayoutParams(\n                            LinearLayout.LayoutParams.WRAP_CONTENT,\n                            LinearLayout.LayoutParams.WRAP_CONTENT\n                        ).apply { marginEnd = dp(6) }\n                    )\n                }\n                refreshHomeUnitChipsState()\n                homeUnitChipsBox.visibility = View.VISIBLE\n            }\n        }\n\n        editHomeUnit.addTextChangedListener(object : TextWatcher {\n            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}\n            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}\n            override fun afterTextChanged(s: Editable?) {\n                updateHomeUnitWarn()\n                refreshHomeUnitChipsState()\n            }\n        })\n        otherDetailsContainer.addView(homeUnitChipsBox)\n        displayCard.addView(otherDetailsContainer)\n\n        return SettingsCalendarTabResult(\n            switchSyncCalendar = switchSyncCalendar,\n            getSelectedCalendarOption = { selectedCalendarOption },\n            getInitialSelectedCalId = { initialSelectedCalId },\n            applyCalendarOptions = applyCalendarOptions,\n            editUserTag = editUserTag,\n            btnSync = btnSync,\n            btnChanges = btnChanges,\n            initialMorningRgb = initialMorningRgb,\n            initialEveningRgb = initialEveningRgb,\n            initialNightRgb = initialNightRgb,\n            getSelectedMorningRgb = { selectedMorningRgb },\n            getSelectedEveningRgb = { selectedEveningRgb },\n            getSelectedNightRgb = { selectedNightRgb },\n            initialTintedShifts = initialTintedShifts,\n            shiftStylePicker = shiftStylePicker,\n            initialShowShiftPeriods = initialShowShiftPeriods,\n            switchShowShiftPeriods = switchShowShiftPeriods,\n            initialPeriodBalance = initialPeriodBalance,\n            switchPeriodBalance = switchPeriodBalance,\n            initialShowHolidays = initialShowHolidays,\n            switchShowHolidays = switchShowHolidays,\n            initialShortRest = initialShortRest,\n            switchShortRest = switchShortRest,\n            initialHighlightOther = initialHighlightOther,\n            switchHighlightOther = switchHighlightOther,\n            editHomeUnit = editHomeUnit,\n            populateHomeUnitChips = populateHomeUnitChips\n        )\n    }\n}\n'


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


def strip_comments_keep_tpl(code: str) -> str:
    out = []
    i = 0
    n = len(code)
    in_s = in_t = in_lc = in_bc = False
    while i < n:
        if in_lc:
            if code[i] == "\n":
                in_lc = False
                out.append("\n")
            i += 1
            continue
        if in_bc:
            if code[i : i + 2] == "*/":
                in_bc = False
                i += 2
                continue
            if code[i] == "\n":
                out.append("\n")
            i += 1
            continue
        if in_t:
            if code[i : i + 3] == '"""':
                in_t = False
                i += 3
                out.append(" ")
                continue
            if code[i] == "$":
                if i + 1 < n and code[i + 1] == "{":
                    depth = 1
                    j = i + 2
                    while j < n and depth > 0:
                        if code[j] == "{":
                            depth += 1
                        elif code[j] == "}":
                            depth -= 1
                        j += 1
                    out.append(" " + code[i + 2 : j - 1] + " ")
                    i = j
                    continue
                m = re.match(r"\$([A-Za-z_][A-Za-z0-9_]*)", code[i:])
                if m:
                    out.append(" " + m.group(1) + " ")
                    i += len(m.group(0))
                    continue
            if code[i] == "\n":
                out.append("\n")
            i += 1
            continue
        if in_s:
            if code[i] == "\\" and i + 1 < n:
                i += 2
                continue
            if code[i] == '"':
                in_s = False
                i += 1
                out.append(" ")
                continue
            if code[i] == "$":
                if i + 1 < n and code[i + 1] == "{":
                    depth = 1
                    j = i + 2
                    while j < n and depth > 0:
                        if code[j] == "{":
                            depth += 1
                        elif code[j] == "}":
                            depth -= 1
                        j += 1
                    out.append(" " + code[i + 2 : j - 1] + " ")
                    i = j
                    continue
                m = re.match(r"\$([A-Za-z_][A-Za-z0-9_]*)", code[i:])
                if m:
                    out.append(" " + m.group(1) + " ")
                    i += len(m.group(0))
                    continue
            i += 1
            continue
        if code[i : i + 2] == "//":
            in_lc = True
            i += 2
            continue
        if code[i : i + 2] == "/*":
            in_bc = True
            i += 2
            continue
        if code[i : i + 3] == '"""':
            in_t = True
            i += 3
            continue
        if code[i] == '"':
            in_s = True
            i += 1
            continue
        out.append(code[i])
        i += 1
    return "".join(out)


def remove_unused_imports_in_text(text: str) -> str:
    body = strip_comments_keep_tpl(
        "\n".join(
            l for l in text.splitlines()
            if not l.strip().startswith(("import ", "package "))
        )
    )
    out_lines = []
    for l in text.splitlines(keepends=True):
        ls = l.strip()
        if ls.startswith("import ") and not ls.endswith(".*"):
            sym = ls.split(".")[-1].strip()
            if " as " in sym:
                sym = sym.split(" as ")[-1].strip()
            if not re.search(r"\b" + re.escape(sym) + r"\b", body):
                continue
        out_lines.append(l)
    return "".join(out_lines)


def write_new_file_if_changed(path: Path, content: str) -> bool:
    target = content.replace("\r\n", "\n")
    if path.exists():
        cur = path.read_bytes().decode("utf-8").replace("\r\n", "\n")
        if cur == target:
            print(f"  [OK - jo sovellettu] {path.name}")
            return False
    path.write_bytes(target.encode("utf-8"))
    print(f"  [LUOTU / PÄIVITETTY] {path.name} ({len(target.splitlines())} riviä)")
    return True


def patch_settings_dialog_helper(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    # 1. Poista SHIFT_COLOR_RGBS / SHIFT_COLOR_CHOICES (siirretty SettingsCalendarTabBuilder.kt:hen)
    text = re.sub(
        r"\n\s*(?:private\s+)?val\s+SHIFT_COLOR_(?:RGBS|CHOICES)\s*=\s*listOf\(.*?\n\s*\)\n",
        "\n",
        text,
        count=1,
        flags=re.DOTALL,
    )

    # 2. Siivoa käyttämättömät väri-/teemamuuttujat & makeCardBg()
    for unused_line in [
        "        val themeCardHex = ui.themeCardHex\n",
        "        val themeBorderHex = ui.themeBorderHex\n",
        "        val themeTextPrimary = ui.themeTextPrimary\n",
        "        val themeTextSecondary = ui.themeTextSecondary\n",
        "        val themeTextMuted = ui.themeTextMuted\n",
        "        val themeAccent = ui.themeAccent\n",
        "        val (themeInfoBg, themeInfoBd, themeInfoFg) = ui.infoColors\n",
        "        val (themeNegBg, themeNegBd, themeNegFg) = ui.negativeColors\n",
        "        val accentColor = ui.accentColor\n",
        "        fun makeCardBg(fillHex: String = themeCardHex, strokeHex: String = themeBorderHex, radiusDp: Int = 14): GradientDrawable =\n"
        "            ui.makeCardBg(fillHex, strokeHex, radiusDp)\n\n",
        "        var testCredentialsJob: Job? = null\n",
        "        var openConfirmSheetFn: ((String, String, String, String, Boolean, () -> Unit, () -> Unit) -> Unit)? = null\n",
    ]:
        text = text.replace(unused_line, "")

    # 3. Korvaa OSIO 1 & OSIO 2 kutsuilla SettingsConnectionTabBuilder & SettingsCalendarTabBuilder
    start_marker = (
        "        // =====================================================================\n"
        "        // OSIO 1: YLEISET, YHTEYS & TILA (secConn)\n"
        "        // =====================================================================\n"
    )
    end_marker = (
        "\n        // =====================================================================\n"
        "        // OSIO 3: ILMOITUKSET & TOIMINNOT (secNotif) -> SettingsNotifTabBuilder.kt"
    )

    new_sections = """        var asyncInitCompleted = false
        var initialUser = ""
        var existingPassword = ""
        var wasBlockedOnOpen = false

        // =====================================================================
        // OSIO 1: YLEISET, YHTEYS & TILA (secConn) -> SettingsConnectionTabBuilder.kt
        // =====================================================================
        val connTab = SettingsConnectionTabBuilder.build(
            context = context,
            secConn = secConn,
            ui = ui,
            prefs = prefs,
            en = en,
            anyBackgroundEnabled = anyBackgroundEnabled,
            isDialogDismissedProvider = { isDialogDismissed },
            existingPasswordProvider = { existingPassword },
            onWipeDismissAndSave = {
                isDialogDismissed = true
                try { dialogRef?.dismiss() } catch (_: Exception) {}
                onSaved()
            }
        )
        val initialThemeMode = connTab.initialThemeMode
        val initialAppLanguage = connTab.initialAppLanguage
        val savedServerUrlPref = connTab.savedServerUrlPref
        val savedOrgPref = connTab.savedOrgPref
        val editOrg = connTab.editOrg
        val editUser = connTab.editUser
        val editPass = connTab.editPass
        val tvTestStatus = connTab.tvTestStatus
        val powerManager = connTab.powerManager
        val batteryOptValueTv = connTab.batteryOptValueTv
        val batteryOptSubTv = connTab.batteryOptSubTv
        val btnManageBulletins = connTab.btnManageBulletins
        val updateBulletinsButtonLabel = connTab.updateBulletinsButtonLabel

        // =====================================================================
        // OSIO 2: KALENTERI & ULKOASU (secCal) -> SettingsCalendarTabBuilder.kt
        // =====================================================================
        val calTab = SettingsCalendarTabBuilder.build(
            context = context,
            secCal = secCal,
            ui = ui,
            prefs = prefs,
            initialSyncCalendar = initialSyncCalendar,
            defaultMorningRgb = DEFAULT_MORNING_RGB,
            defaultEveningRgb = DEFAULT_EVENING_RGB,
            defaultNightRgb = DEFAULT_NIGHT_RGB
        )
        val switchSyncCalendar = calTab.switchSyncCalendar
        val applyCalendarOptions = calTab.applyCalendarOptions
        val editUserTag = calTab.editUserTag
        val btnSync = calTab.btnSync
        val btnChanges = calTab.btnChanges
        val initialMorningRgb = calTab.initialMorningRgb
        val initialEveningRgb = calTab.initialEveningRgb
        val initialNightRgb = calTab.initialNightRgb
        val initialTintedShifts = calTab.initialTintedShifts
        val shiftStylePicker = calTab.shiftStylePicker
        val initialShowShiftPeriods = calTab.initialShowShiftPeriods
        val switchShowShiftPeriods = calTab.switchShowShiftPeriods
        val initialPeriodBalance = calTab.initialPeriodBalance
        val switchPeriodBalance = calTab.switchPeriodBalance
        val initialShowHolidays = calTab.initialShowHolidays
        val switchShowHolidays = calTab.switchShowHolidays
        val initialShortRest = calTab.initialShortRest
        val switchShortRest = calTab.switchShortRest
        val initialHighlightOther = calTab.initialHighlightOther
        val switchHighlightOther = calTab.switchHighlightOther
        val editHomeUnit = calTab.editHomeUnit
        val populateHomeUnitChips = calTab.populateHomeUnitChips
"""

    if "SettingsConnectionTabBuilder.build(" not in text and start_marker in text and end_marker in text:
        s_idx = text.index(start_marker)
        e_idx = text.index(end_marker)
        text = text[:s_idx] + new_sections + text[e_idx:]

    # 4. Päivitä getter-viittaukset hasUnsavedChanges(), btnSave & onDismiss -kohdissa
    repls = [
        (
            "            val selCal = if (asyncInitCompleted) selectedCalendarOption else null\n"
            "            val calChanged = initialSelectedCalId != null && selCal != null && selCal.id != initialSelectedCalId",
            "            val selCal = if (asyncInitCompleted) calTab.getSelectedCalendarOption() else null\n"
            "            val initCalId = calTab.getInitialSelectedCalId()\n"
            "            val calChanged = initCalId != null && selCal != null && selCal.id != initCalId",
        ),
        ("                selectedThemeMode != initialThemeMode ||", "                connTab.getSelectedThemeMode() != initialThemeMode ||"),
        ("                selectedAppLanguage != initialAppLanguage ||", "                connTab.getSelectedAppLanguage() != initialAppLanguage ||"),
        ("                selectedMorningRgb != initialMorningRgb ||", "                calTab.getSelectedMorningRgb() != initialMorningRgb ||"),
        ("                selectedEveningRgb != initialEveningRgb ||", "                calTab.getSelectedEveningRgb() != initialEveningRgb ||"),
        ("                selectedNightRgb != initialNightRgb ||", "                calTab.getSelectedNightRgb() != initialNightRgb ||"),
        (
            "        openConfirmSheetFn = { h, m, posL, negL, danger, onPos, onNeg ->\n"
            "            ui.showConfirmSheet(h, m, posL, negL, danger, onPos, onNeg)\n"
            "        }\n\n",
            "",
        ),
        (
            "            val selectedCal = selectedCalendarOption",
            "            val selectedCal = calTab.getSelectedCalendarOption()\n"
            "            val initialSelectedCalId = calTab.getInitialSelectedCalId()\n"
            "            val selectedThemeMode = connTab.getSelectedThemeMode()\n"
            "            val selectedAppLanguage = connTab.getSelectedAppLanguage()\n"
            "            val selectedMorningRgb = calTab.getSelectedMorningRgb()\n"
            "            val selectedEveningRgb = calTab.getSelectedEveningRgb()\n"
            "            val selectedNightRgb = calTab.getSelectedNightRgb()",
        ),
        ("            testCredentialsJob?.cancel()", "            connTab.cancelTestCredentialsJob()"),
    ]
    for old_s, new_s in repls:
        if old_s in text:
            text = text.replace(old_s, new_s, 1)

    # 5. Poista käyttämättömät importit
    text = remove_unused_imports_in_text(text)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print(f"  [PÄIVITETTY] SettingsDialogHelper.kt ({len(text.splitlines())} riviä)")
        return True
    print("  [OK - jo sovellettu] SettingsDialogHelper.kt")
    return False


def main() -> int:
    root = find_repo_root()
    if root is None:
        print("[VIRHE] Projektin juurihakemistoa ei löytynyt.")
        return 1

    pkg = root / "app/src/main/java/fi/numeron/vuorovahti"
    sdh = pkg / "SettingsDialogHelper.kt"
    if not sdh.exists():
        print("[VIRHE] SettingsDialogHelper.kt ei löytynyt.")
        return 1

    changed = 0
    if write_new_file_if_changed(pkg / "SettingsConnectionTabBuilder.kt", SETTINGS_CONNECTION_TAB_BUILDER_KT):
        changed += 1
    if write_new_file_if_changed(pkg / "SettingsCalendarTabBuilder.kt", SETTINGS_CALENDAR_TAB_BUILDER_KT):
        changed += 1
    if patch_settings_dialog_helper(sdh):
        changed += 1

    print(f"\nValmis! Muokattuja/luotuja tiedostoja: {changed}.")
    print("Huom: app/build.gradle.kts-versiota ei korotettu, koska build.yml hoitaa versionkorotuksen.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
