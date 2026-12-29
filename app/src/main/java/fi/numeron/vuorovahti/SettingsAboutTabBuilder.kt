package fi.numeron.vuorovahti

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.pm.PackageInfoCompat

internal data class SettingsAboutTabResult(
    val billingHelper: SupportBillingHelper,
    val versionSubTv: TextView
)

/**
 * Asetusten Osio 4: Tietoja, tietoturva ja Google Play -kehitystuki.
 * Erotettu SettingsDialogHelper.kt-tiedostosta.
 */
internal object SettingsAboutTabBuilder {

    fun build(
        context: Context,
        secAbout: LinearLayout,
        ui: SettingsUiKit,
        onBulletinsChanged: () -> Unit = {},
        onImportBackup: (() -> Unit)? = null,
        onOpenOnboarding: (() -> Unit)? = null
    ): SettingsAboutTabResult {
        val (themeInfoBg, themeInfoBd, themeInfoFg) = ui.infoColors
        val supportCard = ui.createSectionCard(secAbout, DemoModeHelper.str(context, R.string.ui_ed3f0e76))
        supportCard.addView(TextView(context).apply {
            text = DemoModeHelper.str(context, R.string.ui_896e9355)
            textSize = 12.5f
            setTextColor(ui.secondaryTextColor)
            setPadding(0, 0, 0, ui.dp(8))
        })

        val tvSupportStatus = TextView(context).apply {
            text = DemoModeHelper.str(context, R.string.ui_46e569ad)
            textSize = 12f
            setTextColor(ui.mutedTextColor)
            setPadding(0, ui.dp(2), 0, ui.dp(4))
        }
        supportCard.addView(tvSupportStatus)

        val tipButtonsContainer = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        supportCard.addView(tipButtonsContainer)

        lateinit var billingHelper: SupportBillingHelper

        val btnFallbackSupport = Button(context).apply {
            text = DemoModeHelper.str(context, R.string.ui_5cdc0afa)
            ui.styleButton(this, themeInfoBg, themeInfoBd, themeInfoFg)
            setOnClickListener {
                tvSupportStatus.setTextColor(ui.accentColor)
                tvSupportStatus.text = DemoModeHelper.str(context, R.string.ui_b4842432)
                billingHelper.startConnection()
            }
        }
        tipButtonsContainer.addView(btnFallbackSupport)

        billingHelper = SupportBillingHelper(
            context = context,
            onProductsLoaded = { products ->
                tvSupportStatus.setTextColor(ui.mutedTextColor)
                tvSupportStatus.text = DemoModeHelper.str(context, R.string.ui_4655b00e)
                tipButtonsContainer.removeAllViews()
                val icons = listOf("☕", "🥐", "🍲")
                products.forEachIndexed { index, product ->
                    val price = product.oneTimePurchaseOfferDetails?.formattedPrice ?: ""
                    val title = product.name.ifBlank { DemoModeHelper.str(context, R.string.ui_b7035e08) }
                    val icon = icons.getOrElse(index) { "☕" }
                    val btnTier = Button(context).apply {
                        text = if (price.isNotEmpty()) "$icon $title • $price" else "$icon $title"
                        ui.styleButton(this, themeInfoBg, themeInfoBd, themeInfoFg)
                        setOnClickListener { billingHelper.launchPurchase(product) }
                    }
                    tipButtonsContainer.addView(btnTier)
                }
            },
            onStatusMessage = { msg, isSuccess ->
                tvSupportStatus.setTextColor(if (isSuccess) ui.posTextColor else ui.mutedTextColor)
                tvSupportStatus.text = msg
            }
        )
        billingHelper.startConnection()

        val aboutCard = ui.createSectionCard(secAbout, DemoModeHelper.str(context, R.string.ui_016a5028))

        val (installedVersionName, installedVersionCode) = try {
            val pInfo = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                context.packageManager.getPackageInfo(context.packageName, PackageManager.PackageInfoFlags.of(0))
            } else {
                @Suppress("DEPRECATION")
                context.packageManager.getPackageInfo(context.packageName, 0)
            }
            val vCode = PackageInfoCompat.getLongVersionCode(pInfo)
            (pInfo.versionName ?: "?") to vCode
        } catch (_: Exception) {
            "?" to 0L
        }

        val (_, versionSubTv) = ui.addStatusRow(
            aboutCard,
            DemoModeHelper.str(context, R.string.ui_c87ac940),
            "v$installedVersionName ($installedVersionCode)",
            DemoModeHelper.str(context, R.string.ui_adb78804)
        )
        val versionRow = aboutCard.getChildAt(aboutCard.childCount - 1)
        versionRow.setOnClickListener { SettingsSystemHelper.openPlayStorePage(context) }

        val btnShareApp = Button(context).apply {
            text = DemoModeHelper.str(context, R.string.share_app_btn)
            ui.styleButton(this, themeInfoBg, themeInfoBd, themeInfoFg)
            setOnClickListener {
                UiStyleHelper.performTickHaptic(it)
                SettingsSystemHelper.shareAppWithFriend(context)
            }
        }
        aboutCard.addView(btnShareApp)

        if (onOpenOnboarding != null) {
            val btnRestartOnboarding = Button(context).apply {
                text = DemoModeHelper.str(context, R.string.settings_restart_onboarding_btn)
                ui.styleButton(this, ui.themeBtnHex, ui.themeBorderHex, ui.themeAccent)
                setOnClickListener {
                    UiStyleHelper.performTickHaptic(it)
                    onOpenOnboarding.invoke()
                }
            }
            aboutCard.addView(btnRestartOnboarding)
        }

        val btnPrivacyPolicy = Button(context).apply {
            text = DemoModeHelper.str(context, R.string.ui_16c2262e)
            ui.styleButton(this, ui.themeBtnHex, ui.themeBorderHex, ui.themeAccent)
            setOnClickListener { SettingsSystemHelper.openPrivacyPolicy(context) }
        }
        aboutCard.addView(btnPrivacyPolicy)

        aboutCard.addView(TextView(context).apply {
            text = DemoModeHelper.str(context, R.string.ui_5a9bf8c6)
            textSize = 11f
            setTextColor(ui.mutedTextColor)
            setPadding(0, ui.dp(10), 0, ui.dp(2))
        })

        val backupCard = ui.createSectionCard(secAbout, DemoModeHelper.str(context, R.string.backup_section_title))
        backupCard.addView(TextView(context).apply {
            text = DemoModeHelper.str(context, R.string.backup_section_desc)
            textSize = 12.5f
            setTextColor(ui.secondaryTextColor)
            setPadding(0, 0, 0, ui.dp(8))
        })
        val btnExportBackup = Button(context).apply {
            text = DemoModeHelper.str(context, R.string.backup_btn_export)
            ui.styleButton(this, themeInfoBg, themeInfoBd, themeInfoFg)
            setOnClickListener {
                UiStyleHelper.performTickHaptic(it)
                SettingsBackupManager.exportAndShareBackup(context)
            }
        }
        backupCard.addView(btnExportBackup)
        if (onImportBackup != null) {
            val btnImportBackup = Button(context).apply {
                text = DemoModeHelper.str(context, R.string.backup_btn_import)
                ui.styleButton(this, ui.themeBtnHex, ui.themeBorderHex, ui.themeAccent)
                setOnClickListener {
                    UiStyleHelper.performTickHaptic(it)
                    onImportBackup.invoke()
                }
            }
            backupCard.addView(btnImportBackup)
        }

        secAbout.removeAllViews()
        secAbout.addView(aboutCard)
        secAbout.addView(backupCard)
        secAbout.addView(supportCard)

        return SettingsAboutTabResult(
            billingHelper = billingHelper,
            versionSubTv = versionSubTv
        )
    }
}
