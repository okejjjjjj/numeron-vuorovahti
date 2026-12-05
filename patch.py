#!/usr/bin/env python3
# Numeron Vuorovahti - Julkaisua edeltävä bugikorjaus-, Play-valmius- ja eriyttämispaketti (patch.py)
# Huom: app/build.gradle.kts-versiota ei koroteta, koska .github/workflows/build.yml hoitaa versionkorotuksen.

import re
import sys
from pathlib import Path


SETTINGS_DIALOG_COMPONENTS_KT = """package fi.numeron.vuorovahti

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.app.Activity
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.animation.DecelerateInterpolator
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.Spinner
import android.widget.Switch
import android.widget.TextView
import com.google.android.play.core.appupdate.AppUpdateManagerFactory
import com.google.android.play.core.install.model.UpdateAvailability

/**
 * Asetusdialogin uudelleenkäytettävät UI-komponentit, animaatiot, vahvistuskortit ja Play-päivitystarkistus.
 * Erotettu SettingsDialogHelper.kt-tiedostosta.
 */
internal class SettingsUiKit(private val context: Context) {

    val isLight: Boolean = UiStyleHelper.isLight(context)
    val themeBgHex: String = UiStyleHelper.bgHex(context)
    val themeCardHex: String = UiStyleHelper.cardHex(context)
    val themeCardAltHex: String = UiStyleHelper.cardAltHex(context)
    val themeBtnHex: String = UiStyleHelper.headerCellHex(context)
    val themeBorderHex: String = UiStyleHelper.hairlineHex(context)
    val themeTextPrimary: String = UiStyleHelper.textPrimaryHex(context)
    val themeTextSoft: String = UiStyleHelper.textSoftHex(context)
    val themeTextSecondary: String = UiStyleHelper.textSecondaryHex(context)
    val themeTextMuted: String = UiStyleHelper.textMutedHex(context)
    val themeTextHint: String = UiStyleHelper.textHintHex(context)
    val themeAccent: String = UiStyleHelper.accentHex(context)
    val themePosText: String = UiStyleHelper.positiveTextHex(context)
    val themeNegText: String = UiStyleHelper.negativeTextHex(context)
    val themeWarnIcon: String = UiStyleHelper.warningIconHex(context)

    val infoColors: Triple<String, String, String> = UiStyleHelper.infoColors(context)
    val warningColors: Triple<String, String, String> = UiStyleHelper.warningColors(context)
    val negativeColors: Triple<String, String, String> = UiStyleHelper.negativeColors(context)

    val bgColor: Int = Color.parseColor(themeBgHex)
    val cardColor: Int = Color.parseColor(themeCardHex)
    val borderColor: Int = Color.parseColor(themeBorderHex)
    val primaryTextColor: Int = Color.parseColor(themeTextPrimary)
    val softTextColor: Int = Color.parseColor(themeTextSoft)
    val secondaryTextColor: Int = Color.parseColor(themeTextSecondary)
    val mutedTextColor: Int = Color.parseColor(themeTextMuted)
    val hintTextColor: Int = Color.parseColor(themeTextHint)
    val accentColor: Int = Color.parseColor(themeAccent)
    val posTextColor: Int = Color.parseColor(themePosText)
    val negTextColor: Int = Color.parseColor(themeNegText)
    val warnIconColor: Int = Color.parseColor(themeWarnIcon)

    private val collapsibleAnimators = HashMap<View, ValueAnimator>()

    fun dp(v: Int): Int = UiStyleHelper.dp(context, v)

    fun cancelAllAnimations() {
        collapsibleAnimators.values.toList().forEach { it.cancel() }
        collapsibleAnimators.clear()
    }

    fun makeCardBg(
        fillHex: String = themeCardHex,
        strokeHex: String = themeBorderHex,
        radiusDp: Int = 14
    ): GradientDrawable = GradientDrawable().apply {
        setColor(Color.parseColor(fillHex))
        setStroke(1, Color.parseColor(strokeHex))
        cornerRadius = dp(radiusDp).toFloat()
    }

    fun createCollapsibleContainer(initialVisible: Boolean): LinearLayout =
        LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            clipChildren = true
            clipToPadding = true
            visibility = if (initialVisible) View.VISIBLE else View.GONE
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }

    fun animateCollapsibleSection(container: View, expand: Boolean) {
        collapsibleAnimators.remove(container)?.cancel()
        val lp = container.layoutParams ?: return
        if (expand) {
            if (container.visibility == View.VISIBLE && lp.height == ViewGroup.LayoutParams.WRAP_CONTENT) {
                container.alpha = 1f
                return
            }
            val parentView = container.parent as? View
            val availW = if (parentView != null && parentView.width > 0) {
                (parentView.width - parentView.paddingLeft - parentView.paddingRight).coerceAtLeast(1)
            } else {
                0
            }
            if (availW <= 0) {
                lp.height = ViewGroup.LayoutParams.WRAP_CONTENT
                container.layoutParams = lp
                container.alpha = 1f
                container.visibility = View.VISIBLE
                return
            }
            val startH = if (container.visibility == View.VISIBLE) container.height.coerceAtLeast(0) else 0
            val startAlpha = if (container.visibility == View.VISIBLE) container.alpha else 0f
            container.measure(
                View.MeasureSpec.makeMeasureSpec(availW, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
            )
            val targetH = container.measuredHeight.coerceAtLeast(1)
            lp.height = startH
            container.layoutParams = lp
            container.alpha = startAlpha
            container.visibility = View.VISIBLE

            var cancelled = false
            val anim = ValueAnimator.ofInt(startH, targetH).apply {
                duration = 210L
                interpolator = DecelerateInterpolator()
                addUpdateListener { va ->
                    lp.height = va.animatedValue as Int
                    container.layoutParams = lp
                    container.alpha = startAlpha + (1f - startAlpha) * va.animatedFraction
                }
                addListener(object : AnimatorListenerAdapter() {
                    override fun onAnimationCancel(animation: Animator) {
                        cancelled = true
                    }
                    override fun onAnimationEnd(animation: Animator) {
                        collapsibleAnimators.remove(container)
                        if (!cancelled) {
                            lp.height = ViewGroup.LayoutParams.WRAP_CONTENT
                            container.layoutParams = lp
                            container.alpha = 1f
                        }
                    }
                })
            }
            collapsibleAnimators[container] = anim
            anim.start()
        } else {
            container.clearFocus()
            if (container.visibility == View.GONE) return
            val startH = container.height
            if (startH <= 0) {
                container.visibility = View.GONE
                lp.height = ViewGroup.LayoutParams.WRAP_CONTENT
                container.layoutParams = lp
                container.alpha = 1f
                return
            }
            val startAlpha = container.alpha
            var cancelled = false
            val anim = ValueAnimator.ofInt(startH, 0).apply {
                duration = 190L
                interpolator = DecelerateInterpolator()
                addUpdateListener { va ->
                    lp.height = va.animatedValue as Int
                    container.layoutParams = lp
                    container.alpha = startAlpha * (1f - va.animatedFraction)
                }
                addListener(object : AnimatorListenerAdapter() {
                    override fun onAnimationCancel(animation: Animator) {
                        cancelled = true
                    }
                    override fun onAnimationEnd(animation: Animator) {
                        collapsibleAnimators.remove(container)
                        if (!cancelled) {
                            container.visibility = View.GONE
                            lp.height = ViewGroup.LayoutParams.WRAP_CONTENT
                            container.layoutParams = lp
                            container.alpha = 1f
                        }
                    }
                })
            }
            collapsibleAnimators[container] = anim
            anim.start()
        }
    }

    fun createSectionCard(
        parentSection: LinearLayout,
        title: String,
        cardAccentHex: String = themeAccent,
        strongAccent: Boolean = false
    ): LinearLayout {
        val card = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            background = UiStyleHelper.cardCornerAccentBg(
                context = context,
                fillHex = themeCardHex,
                radiusDp = 16f,
                accentHex = cardAccentHex,
                strong = strongAccent
            )
            setPadding(dp(16), dp(14), dp(16), dp(16))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                bottomMargin = dp(12)
            }
        }
        val sectionHeader = TextView(context).apply {
            text = title.uppercase()
            textSize = 11f
            letterSpacing = 0.06f
            setTypeface(null, Typeface.BOLD)
            setTextColor(accentColor)
            setPadding(0, 0, 0, dp(8))
        }
        card.addView(sectionHeader)
        parentSection.addView(card)
        return card
    }

    fun createLabel(text: String): TextView = TextView(context).apply {
        this.text = text
        textSize = 12.5f
        setTextColor(secondaryTextColor)
        setPadding(dp(2), dp(10), 0, dp(5))
    }

    fun styleEditText(et: EditText) {
        et.background = makeCardBg(themeCardAltHex, themeBorderHex, 12)
        et.setTextColor(primaryTextColor)
        et.setHintTextColor(hintTextColor)
        et.setPadding(dp(12), dp(10), dp(12), dp(10))
        et.textSize = 14f
    }

    fun styleButton(
        btn: Button,
        bgHex: String = themeBtnHex,
        strokeHex: String = themeBorderHex,
        textHex: String = themeTextPrimary
    ) {
        btn.background = UiStyleHelper.rippleHairlineBg(context, bgHex, 12f, strokeHex = strokeHex)
        btn.setTextColor(Color.parseColor(textHex))
        btn.isAllCaps = false
        btn.textSize = 14f
        btn.setTypeface(null, Typeface.BOLD)
        btn.setPadding(dp(14), dp(11), dp(14), dp(11))
        btn.layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply {
            topMargin = dp(10)
        }
    }

    fun styleSpinner(spinner: Spinner) {
        spinner.background = makeCardBg(themeCardAltHex, themeBorderHex, 12)
        spinner.setPadding(dp(8), dp(6), dp(8), dp(6))
    }

    fun createToggleRow(
        parent: LinearLayout,
        title: String,
        subtitle: String,
        initialChecked: Boolean,
        onToggle: ((Boolean) -> Unit)? = null
    ): Switch {
        val row = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = makeCardBg(themeCardAltHex, themeBorderHex, 12)
            setPadding(dp(12), dp(10), dp(12), dp(10))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                topMargin = dp(6)
                bottomMargin = dp(4)
            }
        }

        val textCol = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = dp(10)
            }
        }
        textCol.addView(TextView(context).apply {
            text = title
            textSize = 14f
            setTypeface(null, Typeface.BOLD)
            setTextColor(primaryTextColor)
        })
        textCol.addView(TextView(context).apply {
            text = subtitle
            textSize = 12f
            setTextColor(mutedTextColor)
            setPadding(0, dp(2), 0, 0)
        })

        val sw = Switch(context).apply {
            isChecked = initialChecked
            thumbTintList = ColorStateList(
                arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()),
                intArrayOf(
                    accentColor,
                    Color.parseColor(if (isLight) "#FFFFFF" else "#94A3B8")
                )
            )
            trackTintList = ColorStateList(
                arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()),
                intArrayOf(
                    Color.parseColor(if (isLight) "#BAE6FD" else "#1E3A5F"),
                    Color.parseColor(if (isLight) "#CBD5E1" else "#233040")
                )
            )
            setOnCheckedChangeListener { swView, checked ->
                UiStyleHelper.performTickHaptic(swView)
                onToggle?.invoke(checked)
            }
        }

        row.setOnClickListener { sw.isChecked = !sw.isChecked }
        row.addView(textCol)
        row.addView(sw)
        parent.addView(row)
        return sw
    }

    fun createDarkAdapter(items: List<Any>): ArrayAdapter<Any> {
        return object : ArrayAdapter<Any>(context, android.R.layout.simple_spinner_item, items) {
            override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
                val tv = super.getView(position, convertView, parent) as TextView
                tv.setTextColor(primaryTextColor)
                tv.textSize = 14f
                return tv
            }

            override fun getDropDownView(position: Int, convertView: View?, parent: ViewGroup): View {
                val tv = super.getDropDownView(position, convertView, parent) as TextView
                tv.setBackgroundColor(cardColor)
                tv.setTextColor(primaryTextColor)
                tv.setPadding(dp(14), dp(12), dp(14), dp(12))
                tv.textSize = 14f
                return tv
            }
        }
    }

    fun addStatusRow(
        parent: LinearLayout,
        title: String,
        value: String,
        subValue: String? = null
    ): Pair<TextView, TextView> {
        val box = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            background = makeCardBg(themeCardAltHex, themeBorderHex, 12)
            setPadding(dp(12), dp(9), dp(12), dp(9))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                bottomMargin = dp(8)
            }
        }
        box.addView(TextView(context).apply {
            text = title
            textSize = 11f
            setTextColor(mutedTextColor)
        })
        val valueTv = TextView(context).apply {
            text = value
            textSize = 14f
            setTypeface(null, Typeface.BOLD)
            setTextColor(primaryTextColor)
            setPadding(0, dp(2), 0, 0)
            UiStyleHelper.applyTabularNums(this)
        }
        box.addView(valueTv)
        val subTv = TextView(context).apply {
            text = subValue ?: ""
            textSize = 12f
            setTextColor(accentColor)
            setPadding(0, dp(2), 0, 0)
            visibility = if (!subValue.isNullOrEmpty()) View.VISIBLE else View.GONE
        }
        box.addView(subTv)
        parent.addView(box)
        return Pair(valueTv, subTv)
    }

    fun addColorDotPicker(
        parent: LinearLayout,
        titlePrefix: String,
        localizedColors: List<ShiftColorChoice>,
        initialRgb: Int,
        onPicked: (Int) -> Unit
    ) {
        val dotActiveStrokeColor = if (isLight) Color.parseColor("#0F172A") else Color.WHITE
        val dotIdleStrokeColor = Color.parseColor(if (isLight) "#330F172A" else "#33FFFFFF")
        var currentRgb = initialRgb
        val nameOf: (Int) -> String = { rgb ->
            localizedColors.firstOrNull { it.rgb == rgb }?.toString() ?: ""
        }
        val lbl = TextView(context).apply {
            text = "$titlePrefix  •  ${nameOf(currentRgb)}"
            textSize = 12.5f
            setTextColor(secondaryTextColor)
            setPadding(dp(2), dp(8), 0, dp(6))
        }
        parent.addView(lbl)

        val row = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(2), dp(2), dp(2), dp(4))
        }
        val dotViews = mutableListOf<Pair<Int, View>>()

        fun refreshDots(animate: Boolean = false) {
            lbl.text = "$titlePrefix  •  ${nameOf(currentRgb)}"
            for ((rgb, v) in dotViews) {
                val active = (rgb == currentRgb)
                v.background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(rgb)
                    if (active) {
                        setStroke(dp(3), dotActiveStrokeColor)
                    } else {
                        setStroke(1, dotIdleStrokeColor)
                    }
                }
                val targetScale = if (active) 1.12f else 1f
                if (animate) {
                    v.animate().cancel()
                    v.animate()
                        .scaleX(targetScale)
                        .scaleY(targetScale)
                        .setDuration(135L)
                        .setInterpolator(DecelerateInterpolator())
                        .start()
                } else {
                    v.scaleX = targetScale
                    v.scaleY = targetScale
                }
            }
        }

        for (choice in localizedColors) {
            val dot = View(context).apply {
                contentDescription = choice.toString()
                setOnClickListener {
                    if (currentRgb != choice.rgb) {
                        UiStyleHelper.performTickHaptic(it)
                        currentRgb = choice.rgb
                        onPicked(choice.rgb)
                        refreshDots(animate = true)
                    }
                }
            }
            dotViews.add(choice.rgb to dot)
            row.addView(
                dot,
                LinearLayout.LayoutParams(dp(30), dp(30)).apply {
                    marginEnd = dp(9)
                }
            )
        }
        refreshDots(animate = false)

        val hScroll = HorizontalScrollView(context).apply {
            isHorizontalScrollBarEnabled = false
            addView(row)
        }
        parent.addView(
            hScroll,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        )
    }

    fun showConfirmSheet(
        header: String,
        message: String,
        positiveLabel: String,
        negativeLabel: String,
        positiveDanger: Boolean,
        onPositive: () -> Unit,
        onNegative: () -> Unit
    ) {
        val sheetContent = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(4), dp(20), dp(8))
        }
        sheetContent.addView(TextView(context).apply {
            text = header.uppercase()
            setTextColor(if (positiveDanger) warnIconColor else accentColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            setTypeface(null, Typeface.BOLD)
            letterSpacing = 0.06f
        })
        sheetContent.addView(TextView(context).apply {
            text = message
            setTextColor(softTextColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            setPadding(0, dp(8), 0, dp(16))
        })
        val sheet = UiStyleHelper.createBottomSheetDialog(context, sheetContent)
        sheet.setCancelable(false)
        sheet.setCanceledOnTouchOutside(false)
        val row = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }
        val bNeg = Button(context).apply {
            text = negativeLabel
            isAllCaps = false
            setTextColor(secondaryTextColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            background = UiStyleHelper.rippleHairlineBg(context, themeBtnHex, 12f)
            setOnClickListener {
                sheet.dismiss()
                onNegative()
            }
        }
        val bPos = Button(context).apply {
            text = positiveLabel
            isAllCaps = false
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            setTypeface(null, Typeface.BOLD)
            background = if (positiveDanger) {
                UiStyleHelper.rippleGradientRoundedBg(context, "#DC2626", "#B91C1C", 12f)
            } else {
                UiStyleHelper.rippleGradientRoundedBg(context, "#2090D8", "#1675B5", 12f)
            }
            UiStyleHelper.attachPressScale(this)
            setOnClickListener {
                sheet.dismiss()
                onPositive()
            }
        }
        row.addView(bNeg, LinearLayout.LayoutParams(0, dp(44), 1f).apply { marginEnd = dp(8) })
        row.addView(bPos, LinearLayout.LayoutParams(0, dp(44), 1f))
        sheetContent.addView(row)
        sheet.show()
    }

    fun showUnsavedChangesSheet(
        en: Boolean,
        onDiscard: () -> Unit,
        onSaveNow: () -> Unit,
        onDismiss: () -> Unit
    ) {
        val (themeNegBg, themeNegBd, _) = negativeColors
        val sheetContent = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(4), dp(20), dp(6))
        }
        sheetContent.addView(TextView(context).apply {
            text = if (en) "UNSAVED CHANGES" else "TALLENTAMATTOMAT MUUTOKSET"
            setTextColor(warnIconColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            setTypeface(null, Typeface.BOLD)
            letterSpacing = 0.06f
        })
        sheetContent.addView(TextView(context).apply {
            text = if (en) {
                "You have unsaved settings changes. Do you want to save them before closing?"
            } else {
                "Olet muuttanut asetuksia. Haluatko tallentaa muutokset ennen sulkemista?"
            }
            setTextColor(softTextColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            setPadding(0, dp(8), 0, dp(16))
        })

        val sheet = UiStyleHelper.createBottomSheetDialog(context, sheetContent)
        sheet.setOnDismissListener { onDismiss() }

        val row = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }
        val bDiscard = Button(context).apply {
            text = if (en) "Discard" else "Hylkää"
            isAllCaps = false
            setTextColor(negTextColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            setTypeface(null, Typeface.BOLD)
            background = UiStyleHelper.rippleHairlineBg(context, themeNegBg, 12f, "#33F87171", themeNegBd)
            setOnClickListener {
                sheet.dismiss()
                onDiscard()
            }
        }
        val bSaveNow = Button(context).apply {
            text = if (en) "Save" else "Tallenna"
            isAllCaps = false
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            setTypeface(null, Typeface.BOLD)
            background = UiStyleHelper.rippleGradientRoundedBg(context, "#16A34A", "#15803D", 12f)
            UiStyleHelper.attachPressScale(this)
            setOnClickListener {
                sheet.dismiss()
                onSaveNow()
            }
        }
        row.addView(bDiscard, LinearLayout.LayoutParams(0, dp(44), 1f).apply { marginEnd = dp(8) })
        row.addView(bSaveNow, LinearLayout.LayoutParams(0, dp(44), 1f))
        sheetContent.addView(row)

        val bKeepEditing = Button(context).apply {
            text = if (en) "Keep editing" else "Jatka muokkausta"
            isAllCaps = false
            setTextColor(mutedTextColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            background = UiStyleHelper.rippleTransparentBg(context, 12f)
            setOnClickListener { sheet.dismiss() }
        }
        sheetContent.addView(
            bKeepEditing,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(40)).apply { topMargin = dp(4) }
        )
        sheet.show()
    }

    fun checkForAppUpdate(
        en: Boolean,
        isDialogDismissedProvider: () -> Boolean,
        updateBanner: View,
        updateBannerSubTv: TextView,
        versionSubTv: TextView,
        btnUpdateApp: View
    ) {
        try {
            val appUpdateManager = AppUpdateManagerFactory.create(context.applicationContext)
            appUpdateManager.appUpdateInfo
                .addOnSuccessListener { info ->
                    val act = context as? Activity
                    if (isDialogDismissedProvider() || (act != null && (act.isFinishing || act.isDestroyed))) {
                        return@addOnSuccessListener
                    }
                    val availability = info.updateAvailability()
                    val updateAvailable =
                        availability == UpdateAvailability.UPDATE_AVAILABLE ||
                            availability == UpdateAvailability.DEVELOPER_TRIGGERED_UPDATE_IN_PROGRESS
                    if (updateAvailable) {
                        val availCode = info.availableVersionCode()
                        updateBanner.visibility = View.VISIBLE
                        updateBannerSubTv.text = if (en) {
                            "A newer version (build $availCode) is available on Google Play. Please update for the latest fixes."
                        } else {
                            "Uudempi versio (koontiversio $availCode) on saatavilla Google Playssa. Päivitä sovellus saadaksesi uusimmat korjaukset."
                        }
                        versionSubTv.text = if (en) "Outdated – update available (build $availCode)" else "Vanhentunut – uusi versio saatavilla (koontiversio $availCode)"
                        versionSubTv.setTextColor(warnIconColor)
                        versionSubTv.visibility = View.VISIBLE
                        btnUpdateApp.visibility = View.VISIBLE
                    } else {
                        versionSubTv.text = if (en) "Up to date" else "Sovellus on ajan tasalla"
                        versionSubTv.setTextColor(posTextColor)
                        versionSubTv.visibility = View.VISIBLE
                    }
                }
                .addOnFailureListener {
                    val act = context as? Activity
                    if (isDialogDismissedProvider() || (act != null && (act.isFinishing || act.isDestroyed))) {
                        return@addOnFailureListener
                    }
                    versionSubTv.text = if (en) "Tap to check Google Play for updates" else "Napauta tarkistaaksesi päivitykset Google Playsta"
                    versionSubTv.setTextColor(mutedTextColor)
                    versionSubTv.visibility = View.VISIBLE
                }
        } catch (_: Exception) {
            versionSubTv.text = if (en) "Tap to check Google Play for updates" else "Napauta tarkistaaksesi päivitykset Google Playsta"
            versionSubTv.setTextColor(mutedTextColor)
            versionSubTv.visibility = View.VISIBLE
        }
    }
}
"""

PRIVACY_MD = """Tietosuojaseloste / Privacy Policy

Numeron Vuorovahti ei kerää, tallenna tai luovuta käyttäjien henkilökohtaisia tietoja kolmansille osapuolille.

Tietojen käsittely
Kirjautumistiedot: Käyttäjätunnus ja salasana tallennetaan ainoastaan käyttäjän omalle laitteelle salatussa muodossa (Android Keystore / EncryptedSharedPreferences). Tietoihin ei ole pääsyä sovelluksen ulkopuolelta.

Kalenteritiedot: Sovellus lukee ja kirjoittaa merkintöjä puhelimen kalenteriin vain käyttäjän antamalla luvalla työvuorojen synkronointia varten.

Verkkoliikenne: Sovellus kommunikoi suoraan käyttäjän organisaation Visma Numeron -järjestelmän kanssa salatun HTTPS-yhteyden yli ilman välikäsiä tai kehittäjän omia palvelimia.

Google Play -palvelut: Sovellus voi tarkistaa saatavilla olevat sovelluspäivitykset Google Playsta ja tarjoaa halukkaille vapaaehtoisen kertaluonteisen kehitystuen Google Play Billing -laskutuksen kautta. Mahdolliset tukimaksut käsittelee Google Play oman tietosuojakäytäntönsä mukaisesti, eikä kehittäjä saa käyttäjän maksutietoja.

Sovellus ei sisällä mainoksia eikä se käytä analytiikka- tai seurantatyökaluja.

Tietojen poistaminen
Käyttäjä voi poistaa kaikki laitteelle tallennetut tiedot ja kirjautumistiedot milloin tahansa sovelluksen Asetuksista ("Poista kaikki tietoni sovelluksesta"), tyhjentämällä sovelluksen tiedot laitteen asetuksista tai poistamalla sovelluksen laitteesta. Kalenteriin synkronoidut merkinnät voi poistaa samalla tai suoraan laitteen kalenterisovelluksesta.

Yhteystiedot ja päivitys
Kehittäjä: Musju
Sähköposti: jukka.mustonen[at]gmail.com
Päivitetty: 5.12.2026

-----------------

Privacy Policy – Numeron Vuorovahti

Numeron Vuorovahti does not collect, store, or share users' personal data with third parties.

Data Processing
Login Credentials: The username and password are stored exclusively on the user's own device in encrypted form (Android Keystore / EncryptedSharedPreferences). This data cannot be accessed from outside the application.

Calendar Data: The application reads and writes entries to the phone's calendar only with the user's permission for the purpose of synchronizing work shifts.

Network Traffic: The application communicates directly with the user's organization's Visma Numeron system over encrypted HTTPS without intermediaries or developer-operated servers.

Google Play Services: The application may check for available app updates via Google Play and offers optional, voluntary one-time support tips processed via Google Play Billing. Any voluntary payments are handled by Google Play under its privacy policy, and the developer does not receive your payment details.

The application contains no advertisements and does not use analytics or tracking tools.

Data Deletion
Users can delete all locally stored data and login credentials at any time from the app's Settings ("Delete all my data from the app"), by clearing application data in device settings, or by uninstalling the application. Entries synchronized to the calendar can be deleted at the same time or directly via the device's calendar app.

Contact Information & Updates
Developer: musju
Email: jukka.mustonen[at]gmail.com
Last Updated: 5.12.2026
"""

BACKUP_RULES_XML = """<?xml version="1.0" encoding="utf-8"?>
<full-backup-content>
    <!-- Varmuuskopiointi estetty: laitekohtaiset kalenteri-ID:t, hälytykset ja tunnukset eivät siirry laitteelta toiselle -->
    <exclude domain="sharedpref" path="." />
    <exclude domain="file" path="." />
    <exclude domain="database" path="." />
</full-backup-content>
"""

DATA_EXTRACTION_RULES_XML = """<?xml version="1.0" encoding="utf-8"?>
<data-extraction-rules>
    <cloud-backup>
        <exclude domain="sharedpref" path="." />
        <exclude domain="file" path="." />
        <exclude domain="database" path="." />
    </cloud-backup>
    <device-transfer>
        <exclude domain="sharedpref" path="." />
        <exclude domain="file" path="." />
        <exclude domain="database" path="." />
    </device-transfer>
</data-extraction-rules>
"""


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


def write_if_changed(path: Path, content: str, nl: str = "\n") -> bool:
    if path.exists():
        cur, existing_nl = read_text_keep_nl(path)
        if cur == content.replace("\r\n", "\n"):
            return False
        nl = existing_nl
    path.parent.mkdir(parents=True, exist_ok=True)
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


def remove_unused_imports(text: str, candidates: list[str]) -> str:
    body = "\n".join(
        l for l in text.splitlines()
        if not l.strip().startswith("import ") and not l.strip().startswith("package ")
    )
    for imp in candidates:
        sym = imp.split(".")[-1].strip()
        if not re.search(r"\b" + re.escape(sym) + r"\b", body):
            text = re.sub(r"^" + re.escape(imp) + r"\s*\n", "", text, flags=re.MULTILINE)
    return text


# 1. AndroidManifest.xml
def patch_manifest(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    text = text.replace('android:allowBackup="true"', 'android:allowBackup="false"')
    if 'android:usesCleartextTraffic="false"' not in text:
        text = text.replace(
            '        android:allowBackup="false"',
            '        android:allowBackup="false"\n        android:usesCleartextTraffic="false"',
            1,
        )

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] AndroidManifest.xml: allowBackup=false & usesCleartextTraffic=false")
        return True
    print("  [OK - jo sovellettu] AndroidManifest.xml")
    return False


# 2. UrlNormalizer.kt
def patch_url_normalizer(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    old_custom = """        if ((lower.startsWith("http://") || lower.startsWith("https://")) && !isNumeronHost) {
            val cleanCustom = trimmed.substringBefore("?").substringBefore("#").trimEnd('/')
            val hostPart = cleanCustom.substringAfter("://").substringBefore("/")
            if (hostPart.isBlank() || !hostPart.contains(".")) return ""
            return cleanCustom
        }"""

    new_custom = """        if ((lower.startsWith("http://") || lower.startsWith("https://")) && !isNumeronHost) {
            val cleanCustom = trimmed.substringBefore("?").substringBefore("#").trimEnd('/')
            val afterScheme = cleanCustom.substringAfter("://")
            val hostPart = afterScheme.substringBefore("/")
            if (hostPart.isBlank() || !hostPart.contains(".")) return ""
            return "https://$afterScheme"
        }"""

    if old_custom in text:
        text = text.replace(old_custom, new_custom, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] UrlNormalizer.kt: pakottaa HTTPS-yhteyden myös custom-osoitteille")
        return True
    print("  [OK - jo sovellettu] UrlNormalizer.kt")
    return False


# 3. UiStyleHelper.kt (Edge-to-Edge WindowInsets bottom sheeteihin)
def patch_ui_style_helper(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    text = ensure_import_exact(text, "import androidx.core.view.ViewCompat")
    text = ensure_import_exact(text, "import androidx.core.view.WindowInsetsCompat")

    old_pad = """        ).apply {
            orientation = LinearLayout.VERTICAL
            background = sheetBg
            setPadding(0, 0, 0, dp(context, 12))
        }"""

    new_pad = """        ).apply {
            orientation = LinearLayout.VERTICAL
            background = sheetBg
            setPadding(0, 0, 0, dp(context, 12))
        }
        val baseBottomPad = dp(context, 12)
        ViewCompat.setOnApplyWindowInsetsListener(sheetRoot) { v, windowInsets ->
            val insets = windowInsets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.ime()
            )
            v.setPadding(insets.left, 0, insets.right, baseBottomPad + insets.bottom)
            windowInsets
        }"""

    if "ViewCompat.setOnApplyWindowInsetsListener(sheetRoot)" not in text and old_pad in text:
        text = text.replace(old_pad, new_pad, 1)

    old_show = """        dialog.setOnShowListener {
            sheetRoot.translationY = dp(context, 56).toFloat()"""

    new_show = """        dialog.setOnShowListener {
            ViewCompat.requestApplyInsets(sheetRoot)
            sheetRoot.translationY = dp(context, 56).toFloat()"""

    if "ViewCompat.requestApplyInsets(sheetRoot)" not in text and old_show in text:
        text = text.replace(old_show, new_show, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] UiStyleHelper.kt: Edge-to-Edge WindowInsets bottom sheet -ikkunoihin")
        return True
    print("  [OK - jo sovellettu] UiStyleHelper.kt")
    return False


# 4. SupportBillingHelper.kt (keskeneräisten PENDING-ostosten taustakuittaus)
def patch_support_billing_helper(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    text = ensure_import_exact(text, "import java.util.concurrent.atomic.AtomicBoolean")

    old_comp = """    companion object {
        // Luo nämä kertaluonteiset kulutustuotteet (In-app products) Google Play Consolessa
        val TIP_PRODUCT_IDS = listOf(
            "vuorovahti_tip_small",
            "vuorovahti_tip_medium",
            "vuorovahti_tip_large"
        )
    }"""

    new_comp = """    companion object {
        // Luo nämä kertaluonteiset kulutustuotteet (In-app products) Google Play Consolessa
        val TIP_PRODUCT_IDS = listOf(
            "vuorovahti_tip_small",
            "vuorovahti_tip_medium",
            "vuorovahti_tip_large"
        )

        private val bgConsumeInProgress = AtomicBoolean(false)

        fun consumeUnfinishedPurchasesInBackground(context: Context) {
            if (!bgConsumeInProgress.compareAndSet(false, true)) return
            val appCtx = context.applicationContext
            var clientRef: BillingClient? = null
            fun finishClient() {
                try {
                    clientRef?.let { c ->
                        if (c.connectionState != BillingClient.ConnectionState.CLOSED) {
                            c.endConnection()
                        }
                    }
                } catch (_: Exception) {
                } finally {
                    bgConsumeInProgress.set(false)
                }
            }
            try {
                val client = BillingClient.newBuilder(appCtx)
                    .setListener { _, _ -> }
                    .enablePendingPurchases(
                        PendingPurchasesParams.newBuilder()
                            .enableOneTimeProducts()
                            .build()
                    )
                    .build()
                clientRef = client
                client.startConnection(object : BillingClientStateListener {
                    override fun onBillingSetupFinished(billingResult: BillingResult) {
                        if (billingResult.responseCode != BillingClient.BillingResponseCode.OK) {
                            finishClient()
                            return
                        }
                        val params = QueryPurchasesParams.newBuilder()
                            .setProductType(BillingClient.ProductType.INAPP)
                            .build()
                        client.queryPurchasesAsync(params) { queryRes, purchases ->
                            if (queryRes.responseCode != BillingClient.BillingResponseCode.OK) {
                                finishClient()
                                return@queryPurchasesAsync
                            }
                            val toConsume = purchases.filter {
                                it.purchaseState == Purchase.PurchaseState.PURCHASED
                            }
                            if (toConsume.isEmpty()) {
                                finishClient()
                                return@queryPurchasesAsync
                            }
                            val remaining = AtomicInteger(toConsume.size)
                            for (purchase in toConsume) {
                                val consumeParams = ConsumeParams.newBuilder()
                                    .setPurchaseToken(purchase.purchaseToken)
                                    .build()
                                client.consumeAsync(consumeParams) { _, _ ->
                                    if (remaining.decrementAndGet() <= 0) {
                                        finishClient()
                                    }
                                }
                            }
                        }
                    }

                    override fun onBillingServiceDisconnected() {
                        finishClient()
                    }
                })
            } catch (_: Exception) {
                finishClient()
            }
        }
    }"""

    if "fun consumeUnfinishedPurchasesInBackground(" not in text and old_comp in text:
        text = text.replace(old_comp, new_comp, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] SupportBillingHelper.kt: keskeneräisten Play-tukimaksujen taustakuittaus")
        return True
    print("  [OK - jo sovellettu] SupportBillingHelper.kt")
    return False


# 5. MainActivity.kt (taustakuittaus käynnistyksessä)
def patch_main_activity(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    old_startup = """            if (!isFinishing && !isDestroyed) {
                ShiftReminderReceiver.ensureBackgroundSyncScheduled(this@MainActivity)
                CalendarSyncHelper.scheduleShiftReminders(this@MainActivity)
            }"""

    new_startup = """            if (!isFinishing && !isDestroyed) {
                ShiftReminderReceiver.ensureBackgroundSyncScheduled(this@MainActivity)
                CalendarSyncHelper.scheduleShiftReminders(this@MainActivity)
                if (!DemoModeHelper.isDemoEnabled(this@MainActivity)) {
                    SupportBillingHelper.consumeUnfinishedPurchasesInBackground(this@MainActivity)
                }
            }"""

    if "SupportBillingHelper.consumeUnfinishedPurchasesInBackground(" not in text and old_startup in text:
        text = text.replace(old_startup, new_startup, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] MainActivity.kt: keskeneräisten Play-ostosten taustakuittaus käynnistyksessä")
        return True
    print("  [OK - jo sovellettu] MainActivity.kt")
    return False


# 6. QuickStampActivity.kt (WebView-evästeiden tuonti & tunnusluku pois pääsäikeestä)
def patch_quick_stamp_activity(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    old_page_fin = """                if (!url.contains("/Login/", ignoreCase = true)) {
                    SessionCookieStore.importFromWebViewCookieManager(this@QuickStampActivity, baseUrl)
                    getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                        .edit()
                        .putLong("last_valid_session_ms", System.currentTimeMillis())
                        .apply()
                }"""

    new_page_fin = """                if (!url.contains("/Login/", ignoreCase = true)) {
                    val appCtx = applicationContext
                    AppCoroutines.launchIo {
                        SessionCookieStore.importFromWebViewCookieManager(appCtx, baseUrl)
                    }
                    getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                        .edit()
                        .putLong("last_valid_session_ms", System.currentTimeMillis())
                        .apply()
                }"""

    if old_page_fin in text:
        text = text.replace(old_page_fin, new_page_fin, 1)

    old_auto_login = """    private fun submitAutoLogin(view: WebView?, attempt: Int = 0) {
        if (view == null || isCompleted) return
        val userJson = JSONObject.quote(SecureCredentialManager.getUsername(this) ?: "")
        val passJson = JSONObject.quote(SecureCredentialManager.getPassword(this) ?: "")

        val js = \"\"\"
            (function() {
                var u = document.getElementById('Username');
                var p = document.getElementById('Password');
                var f = document.getElementById('LoginForm');
                if (u && p && f) {
                    u.value = $userJson;
                    p.value = $passJson;
                    u.dispatchEvent(new Event('input', { bubbles: true }));
                    p.dispatchEvent(new Event('input', { bubbles: true }));
                    f.submit();
                    return 'SUBMITTED';
                }
                return 'WAITING';
            })();
        \"\"\".trimIndent()

        view.evaluateJavascript(js) { res ->
            if (res?.contains("WAITING") == true && attempt < 10 && !isCompleted) {
                mainHandler.postDelayed({ submitAutoLogin(view, attempt + 1) }, 250L)
            }
        }
    }"""

    new_auto_login = """    private fun submitAutoLogin(view: WebView?, attempt: Int = 0) {
        if (view == null || isCompleted) return
        val appCtx = applicationContext
        scope.launch {
            val (userRaw, passRaw) = withContext(Dispatchers.IO) {
                (SecureCredentialManager.getUsername(appCtx) ?: "") to
                    (SecureCredentialManager.getPassword(appCtx) ?: "")
            }
            if (isCompleted || hiddenWebView !== view) return@launch
            val userJson = JSONObject.quote(userRaw)
            val passJson = JSONObject.quote(passRaw)

            val js = \"\"\"
                (function() {
                    var u = document.getElementById('Username');
                    var p = document.getElementById('Password');
                    var f = document.getElementById('LoginForm');
                    if (u && p && f) {
                        u.value = $userJson;
                        p.value = $passJson;
                        u.dispatchEvent(new Event('input', { bubbles: true }));
                        p.dispatchEvent(new Event('input', { bubbles: true }));
                        f.submit();
                        return 'SUBMITTED';
                    }
                    return 'WAITING';
                })();
            \"\"\".trimIndent()

            view.evaluateJavascript(js) { res ->
                if (res?.contains("WAITING") == true && attempt < 10 && !isCompleted) {
                    mainHandler.postDelayed({ submitAutoLogin(view, attempt + 1) }, 250L)
                }
            }
        }
    }"""

    if "val (userRaw, passRaw) = withContext(Dispatchers.IO)" not in text and old_auto_login in text:
        text = text.replace(old_auto_login, new_auto_login, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] QuickStampActivity.kt: siirretty evästeiden tuonti ja tunnusluku IO-säikeeseen")
        return True
    print("  [OK - jo sovellettu] QuickStampActivity.kt")
    return False


# 7. NativeStampFormSheet.kt (aktiivisen korutiinin peruutus dialogin sulkeutuessa)
def patch_native_stamp_form_sheet(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    text = ensure_import_exact(text, "import kotlinx.coroutines.Job")

    old_show = """    val dialog = UiStyleHelper.createBottomSheetDialog(context, root, accentHex = sheetAccentHex)
    root.addView(
        createSheetCloseButton(en) { dialog.dismiss() },
        LayoutParams(LayoutParams.MATCH_PARENT, dp(40)).apply { topMargin = dp(6) }
    )
    dialog.show()

    scope.launch {"""

    new_show = """    val dialog = UiStyleHelper.createBottomSheetDialog(context, root, accentHex = sheetAccentHex)
    var activeStampSheetJob: Job? = null
    dialog.setOnDismissListener {
        activeStampSheetJob?.cancel()
        activeStampSheetJob = null
    }
    root.addView(
        createSheetCloseButton(en) { dialog.dismiss() },
        LayoutParams(LayoutParams.MATCH_PARENT, dp(40)).apply { topMargin = dp(6) }
    )
    dialog.show()

    activeStampSheetJob = scope.launch {"""

    if "var activeStampSheetJob: Job? = null" not in text and old_show in text:
        text = text.replace(old_show, new_show, 1)

    old_save = "            scope.launch saveStampJob@{"
    new_save = "            activeStampSheetJob?.cancel()\n            activeStampSheetJob = scope.launch saveStampJob@{"
    if "activeStampSheetJob = scope.launch saveStampJob@{" not in text and old_save in text:
        text = text.replace(old_save, new_save, 1)

    old_del = "                    scope.launch deleteStampJob@{"
    new_del = "                    activeStampSheetJob?.cancel()\n                    activeStampSheetJob = scope.launch deleteStampJob@{"
    if "activeStampSheetJob = scope.launch deleteStampJob@{" not in text and old_del in text:
        text = text.replace(old_del, new_del, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] NativeStampFormSheet.kt: keskeyttää aktiivisen korutiinin dialogin sulkeutuessa")
        return True
    print("  [OK - jo sovellettu] NativeStampFormSheet.kt")
    return False


# 8. SettingsSystemHelper.kt (täydellinen wipeLocalAppData)
def patch_settings_system_helper(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    text = ensure_import_exact(text, "import androidx.work.WorkManager")

    old_wipe = """    fun wipeLocalAppData(appCtx: Context) {
        SecureCredentialManager.clearCredentials(appCtx)
        SessionCookieStore.clear(appCtx)
        PeriodBalanceManager.clearAllBaselines(appCtx)
        CalendarSyncHelper.clearCachedShifts(appCtx)
        CalendarChangeTracker.clearChanges(appCtx)
        ShiftReminderReceiver.cancelActiveStampNotifications(appCtx)
        appCtx.cacheDir?.listFiles()?.forEach { f ->
            if (f.isFile && (f.name.endsWith(".json") || f.name.endsWith(".tmp"))) {
                try { f.delete() } catch (_: Exception) {}
            }
        }
        NumeronCacheStore.clearMemoryCaches()
        File(appCtx.cacheDir, "shared_schedules").listFiles()?.forEach { f ->
            try { f.delete() } catch (_: Exception) {}
        }
        appCtx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .clear()
            .apply()
        ShiftWidgetProvider.updateAllWidgets(appCtx)
        QuickStampTileService.requestTileUpdate(appCtx)
    }"""

    new_wipe = """    fun wipeLocalAppData(appCtx: Context) {
        try {
            CalendarSyncHelper.cancelAllShiftReminders(appCtx)
        } catch (_: Exception) {
        }
        try {
            WorkManager.getInstance(appCtx).cancelAllWork()
        } catch (_: Exception) {
        }
        SecureCredentialManager.clearCredentials(appCtx)
        BackgroundAuthHelper.clearSessionCache(appCtx)
        NativeBulletinsSheet.clearDemoState()
        PeriodBalanceManager.clearAllBaselines(appCtx)
        CalendarSyncHelper.clearCachedShifts(appCtx)
        CalendarChangeTracker.clearChanges(appCtx)
        ShiftReminderReceiver.cancelActiveStampNotifications(appCtx)
        appCtx.cacheDir?.listFiles()?.forEach { f ->
            if (f.isFile && (f.name.endsWith(".json") || f.name.endsWith(".tmp"))) {
                try { f.delete() } catch (_: Exception) {}
            }
        }
        NumeronCacheStore.clearMemoryCaches()
        File(appCtx.cacheDir, "shared_schedules").listFiles()?.forEach { f ->
            try { f.delete() } catch (_: Exception) {}
        }
        appCtx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .clear()
            .apply()
        ShiftWidgetProvider.updateAllWidgets(appCtx)
        QuickStampTileService.requestTileUpdate(appCtx)
    }"""

    if "WorkManager.getInstance(appCtx).cancelAllWork()" not in text and old_wipe in text:
        text = text.replace(old_wipe, new_wipe, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] SettingsSystemHelper.kt: wipeLocalAppData() peruuttaa hälytykset, WorkManagerin ja välimuistit")
        return True
    print("  [OK - jo sovellettu] SettingsSystemHelper.kt")
    return False


# 9. CalendarSyncHelper.kt + ShiftReminderScheduler.kt
def patch_calendar_sync_and_extract_scheduler(pkg: Path) -> int:
    changed = 0
    path = pkg / "CalendarSyncHelper.kt"
    sched_path = pkg / "ShiftReminderScheduler.kt"
    text, nl = read_text_keep_nl(path)
    orig = text

    text = text.replace("    private fun getUserTag(context: Context): String {", "    internal fun getUserTag(context: Context): String {", 1)
    text = text.replace("    private fun formatShiftTitle(baseTitle: String, userTag: String): String {", "    internal fun formatShiftTitle(baseTitle: String, userTag: String): String {", 1)
    text = text.replace("    private fun belongsToCurrentUser(description: String, title: String, userTag: String): Boolean {", "    internal fun belongsToCurrentUser(description: String, title: String, userTag: String): Boolean {", 1)

    old_q = """    private fun queryFutureOwnedEventIds(context: Context, calendarId: Long): List<Long> {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.READ_CALENDAR) != PackageManager.PERMISSION_GRANTED) {
            return emptyList()
        }
        val nowMs = System.currentTimeMillis()
        val userTag = getUserTag(context)"""

    new_q = """    private fun queryFutureOwnedEventIds(
        context: Context,
        calendarId: Long,
        userTagOverride: String? = null
    ): List<Long> {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.READ_CALENDAR) != PackageManager.PERMISSION_GRANTED) {
            return emptyList()
        }
        val nowMs = System.currentTimeMillis()
        val userTag = userTagOverride?.trim() ?: getUserTag(context)"""

    if "userTagOverride: String? = null" not in text and old_q in text:
        text = text.replace(old_q, new_q, 1)

    old_cnt = """    fun countFutureSyncedEvents(context: Context, calendarId: Long): Int {
        return queryFutureOwnedEventIds(context, calendarId).size
    }"""
    new_cnt = """    fun countFutureSyncedEvents(
        context: Context,
        calendarId: Long,
        userTagOverride: String? = null
    ): Int {
        return queryFutureOwnedEventIds(context, calendarId, userTagOverride).size
    }"""
    if old_cnt in text:
        text = text.replace(old_cnt, new_cnt, 1)

    old_del = """    fun deleteFutureSyncedEvents(context: Context, calendarId: Long): Int {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.WRITE_CALENDAR) != PackageManager.PERMISSION_GRANTED ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.READ_CALENDAR) != PackageManager.PERMISSION_GRANTED
        ) {
            return 0
        }
        val resolver = context.contentResolver
        val toDeleteIds = queryFutureOwnedEventIds(context, calendarId)"""

    new_del = """    fun deleteFutureSyncedEvents(
        context: Context,
        calendarId: Long,
        userTagOverride: String? = null
    ): Int {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.WRITE_CALENDAR) != PackageManager.PERMISSION_GRANTED ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.READ_CALENDAR) != PackageManager.PERMISSION_GRANTED
        ) {
            return 0
        }
        val resolver = context.contentResolver
        val toDeleteIds = queryFutureOwnedEventIds(context, calendarId, userTagOverride)"""
    if old_del in text:
        text = text.replace(old_del, new_del, 1)

    start_sched = "    fun canScheduleExactAlarms(context: Context): Boolean {"
    end_sched = "    private fun isOtherLocationWorkShift("
    if "ShiftReminderScheduler.scheduleShiftReminders(" not in text and start_sched in text and end_sched in text:
        s_idx = text.index(start_sched)
        e_idx = text.index(end_sched)
        extracted = text[s_idx:e_idx].rstrip()
        for helper_fn in ["getTargetCalendarId", "getUserTag", "loadCachedShifts", "formatShiftTitle", "belongsToCurrentUser"]:
            extracted = re.sub(r"(?<![A-Za-z0-9_.])" + re.escape(helper_fn) + r"\s*\(", f"CalendarSyncHelper.{helper_fn}(", extracted)
        extracted = re.sub(r"(?<![A-Za-z0-9_.])EVENT_DESCRIPTION_TAG\b", "CalendarSyncHelper.EVENT_DESCRIPTION_TAG", extracted)

        scheduler_kt = (
            "package fi.numeron.vuorovahti\n\n"
            "import android.Manifest\n"
            "import android.app.AlarmManager\n"
            "import android.app.PendingIntent\n"
            "import android.content.Context\n"
            "import android.content.Intent\n"
            "import android.content.pm.PackageManager\n"
            "import android.os.Build\n"
            "import android.provider.CalendarContract\n"
            "import androidx.core.content.ContextCompat\n"
            "import java.time.Instant\n"
            "import java.time.ZoneId\n"
            "import java.time.format.DateTimeFormatter\n\n"
            "/**\n"
            " * Työvuoromuistutusten ja unohtuneen leimauksen vahtihälytysten AlarmManager-ajastus.\n"
            " * Erotettu CalendarSyncHelper.kt-tiedostosta.\n"
            " */\n"
            "internal object ShiftReminderScheduler {\n\n"
            '    private const val PREFS_NAME = "NumeronPrefs"\n'
            '    private val FMT_TIME: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm")\n\n'
            "    private data class ReminderEventItem(\n"
            "        val displayTitle: String,\n"
            "        val startMs: Long,\n"
            "        val endMs: Long\n"
            "    )\n\n"
            + extracted
            + "\n}\n"
        )
        if write_if_changed(sched_path, scheduler_kt, nl):
            print("  [LUOTU] ShiftReminderScheduler.kt")
            changed += 1

        delegates = (
            "    fun canScheduleExactAlarms(context: Context): Boolean =\n"
            "        ShiftReminderScheduler.canScheduleExactAlarms(context)\n\n"
            "    fun cancelAllShiftReminders(context: Context) =\n"
            "        ShiftReminderScheduler.cancelAllShiftReminders(context)\n\n"
            "    fun scheduleShiftReminders(context: Context, calendarId: Long? = getTargetCalendarId(context)) =\n"
            "        ShiftReminderScheduler.scheduleShiftReminders(context, calendarId)\n\n"
        )
        text = text[:s_idx] + delegates + text[e_idx:]

    text = text.replace('    private val FMT_TIME: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm")\n', "")
    text = text.replace(
        "    private data class ReminderEventItem(\n"
        "        val displayTitle: String,\n"
        "        val startMs: Long,\n"
        "        val endMs: Long\n"
        "    )\n\n",
        "",
    )
    text = remove_unused_imports(
        text,
        [
            "import android.app.AlarmManager",
            "import android.app.PendingIntent",
            "import android.content.Intent",
            "import android.os.Build",
            "import java.time.format.DateTimeFormatter",
        ],
    )

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] CalendarSyncHelper.kt: userTagOverride + eriyttäminen ShiftReminderScheduler.kt:een")
        changed += 1
    else:
        print("  [OK - jo sovellettu] CalendarSyncHelper.kt")
    return changed


# 10. NativeRequestsView.kt + NativeRequestsFormSheet.kt
def patch_requests_and_extract_form_sheet(pkg: Path) -> int:
    changed = 0
    path = pkg / "NativeRequestsView.kt"
    sheet_path = pkg / "NativeRequestsFormSheet.kt"
    text, nl = read_text_keep_nl(path)
    orig = text

    text = text.replace(
        "class NativeRequestsView(\n"
        "    private val context: Context,\n"
        "    private val scope: CoroutineScope,\n"
        "    private val onRequestSaved: (() -> Unit)? = null\n"
        ") : LinearLayout(context) {",
        "class NativeRequestsView(\n"
        "    private val context: Context,\n"
        "    internal val scope: CoroutineScope,\n"
        "    internal val onRequestSaved: (() -> Unit)? = null\n"
        ") : LinearLayout(context) {",
        1,
    )
    text = text.replace(
        '        private val FMT_DATE: DateTimeFormatter = DateTimeFormatter.ofPattern("dd.MM.yyyy")',
        '        internal val FMT_DATE: DateTimeFormatter = DateTimeFormatter.ofPattern("dd.MM.yyyy")',
        1,
    )
    text = text.replace(
        '        private val FMT_TIME: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm")',
        '        internal val FMT_TIME: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm")',
        1,
    )
    text = text.replace(
        "    private fun getNewRequestBlockReason(targetDate: LocalDate, en: Boolean): String? =",
        "    internal fun getNewRequestBlockReason(targetDate: LocalDate, en: Boolean): String? =",
        1,
    )
    text = text.replace(
        "    private fun dp(value: Int): Int = UiStyleHelper.dp(context, value)",
        "    internal fun dp(value: Int): Int = UiStyleHelper.dp(context, value)",
        1,
    )

    start_form = "    fun openRequestFormSheet("
    end_form = "    override fun onDetachedFromWindow() {"
    if "openRequestFormSheetInternal(" not in text and start_form in text and end_form in text:
        s_idx = text.index(start_form)
        e_idx = text.index(end_form)
        raw_form = text[s_idx:e_idx].rstrip()
        dedented = "\n".join(l[4:] if l.startswith("    ") else l for l in raw_form.splitlines())
        dedented = dedented.replace("fun openRequestFormSheet(", "internal fun NativeRequestsView.openRequestFormSheetInternal(", 1)
        dedented = re.sub(r"\bFMT_DATE\b", "NativeRequestsView.FMT_DATE", dedented)
        dedented = re.sub(r"\bFMT_TIME\b", "NativeRequestsView.FMT_TIME", dedented)
        dedented = dedented.replace(
            "    val dialog = UiStyleHelper.createBottomSheetDialog(context, root, accentHex = accentHex)\n",
            "    val dialog = UiStyleHelper.createBottomSheetDialog(context, root, accentHex = accentHex)\n"
            "    var activeFormJob: Job? = null\n"
            "    dialog.setOnDismissListener {\n"
            "        activeFormJob?.cancel()\n"
            "        activeFormJob = null\n"
            "    }\n",
            1,
        )
        dedented = re.sub(
            r"([ \t]+)scope\.launch \{\n([ \t]+(?:val reloaded = NumeronApiClient\.fetchRequestFormState|val res = NumeronApiClient\.submitRequestForm|val delRes = NumeronApiClient\.submitRequestForm))",
            r"\1activeFormJob?.cancel()\n\1activeFormJob = scope.launch {\n\2",
            dedented,
        )
        dedented = re.sub(
            r"([ \t]+)scope\.launch \{\n([ \t]+val minAllowedDate = if \(!isEdit\))",
            r"\1activeFormJob = scope.launch {\n\2",
            dedented,
        )

        sheet_kt = (
            "package fi.numeron.vuorovahti\n\n"
            "import android.app.DatePickerDialog\n"
            "import android.app.TimePickerDialog\n"
            "import android.content.res.ColorStateList\n"
            "import android.graphics.Color\n"
            "import android.graphics.Typeface\n"
            "import android.text.Editable\n"
            "import android.text.InputFilter\n"
            "import android.text.TextWatcher\n"
            "import android.util.TypedValue\n"
            "import android.view.Gravity\n"
            "import android.view.View\n"
            "import android.widget.Button\n"
            "import android.widget.EditText\n"
            "import android.widget.LinearLayout\n"
            "import android.widget.LinearLayout.HORIZONTAL\n"
            "import android.widget.LinearLayout.LayoutParams\n"
            "import android.widget.LinearLayout.VERTICAL\n"
            "import android.widget.ProgressBar\n"
            "import android.widget.Switch\n"
            "import android.widget.TextView\n"
            "import android.widget.Toast\n"
            "import kotlinx.coroutines.Dispatchers\n"
            "import kotlinx.coroutines.Job\n"
            "import kotlinx.coroutines.launch\n"
            "import kotlinx.coroutines.withContext\n"
            "import java.time.LocalDate\n"
            "import java.time.LocalTime\n"
            "import java.time.ZoneId\n\n"
            "/**\n"
            " * Toiveiden luonti- ja muokkauslomake (erotettu NativeRequestsView.kt-tiedostosta).\n"
            " */\n"
            + dedented
            + "\n"
        )
        if write_if_changed(sheet_path, sheet_kt, nl):
            print("  [LUOTU] NativeRequestsFormSheet.kt")
            changed += 1

        delegate = (
            "    fun openRequestFormSheet(\n"
            "        requestId: Int? = null,\n"
            "        preselectedDate: LocalDate? = null,\n"
            "        preselectedTypeId: Int? = null\n"
            "    ) = openRequestFormSheetInternal(requestId, preselectedDate, preselectedTypeId)\n\n"
        )
        text = text[:s_idx] + delegate + text[e_idx:]

    text = remove_unused_imports(
        text,
        [
            "import android.app.DatePickerDialog",
            "import android.app.TimePickerDialog",
            "import android.text.Editable",
            "import android.text.InputFilter",
            "import android.text.TextWatcher",
            "import android.widget.EditText",
            "import android.widget.Switch",
            "import java.time.LocalTime",
        ],
    )

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] NativeRequestsView.kt: toivelomake erotettu NativeRequestsFormSheet.kt:een")
        changed += 1
    else:
        print("  [OK - jo sovellettu] NativeRequestsView.kt")
    return changed


# 11. NumeronApiClient.kt + NumeronRequestsApi.kt + NumeronBulletinsApi.kt
def patch_api_client_and_extract_modules(pkg: Path) -> int:
    changed = 0
    path = pkg / "NumeronApiClient.kt"
    req_api_path = pkg / "NumeronRequestsApi.kt"
    bul_api_path = pkg / "NumeronBulletinsApi.kt"
    text, nl = read_text_keep_nl(path)
    orig = text

    text = text.replace("    private data class SimpleHttpResponse(", "    internal data class SimpleHttpResponse(", 1)
    for fn_sig in [
        "    private fun normalizeSpaces(",
        "    private fun optCleanString(",
        "    private fun resolveAbsoluteUrl(",
        "    private fun formEncode(",
        "    private fun executeAjaxPost(",
        "    private fun executeAjaxGet(",
        "    private fun isSessionExpiredResponse(",
    ]:
        text = text.replace(fn_sig, fn_sig.replace("private fun ", "internal fun "), 1)

    s1 = "    private fun parseRequestFormHtml(html: String, fallbackUrl: String): RequestFormState? {"
    e1 = "    // =========================================================================\n    // KALENTERI JA TOIVEET (Vaiheet 1–3)"
    s2 = '    suspend fun fetchRequests(context: Context, filter: String = "active"): RequestsFetchResult ='
    e2 = "    // =========================================================================\n    // ETUSIVUN TIEDOTTEET (/Widget/GetBulletinsData)"
    s3 = "    fun parseBulletinsJson(jsonStr: String): List<BulletinItem>? {"
    e3 = "    fun loadCachedBulletins(context: Context): List<BulletinItem>? ="

    def qualify_api_helpers(block: str, helpers: list[str]) -> str:
        for h in helpers:
            block = re.sub(r"(?<![A-Za-z0-9_.])" + re.escape(h) + r"\s*\(", f"NumeronApiClient.{h}(", block)
        return re.sub(r"(?<![A-Za-z0-9_.])SimpleHttpResponse\b", "NumeronApiClient.SimpleHttpResponse", block)

    if "NumeronRequestsApi.fetchRequestFormState(" not in text and s1 in text and e1 in text and s2 in text and e2 in text:
        req_part1 = text[text.index(s1) : text.index(e1)].rstrip()
        req_part2 = text[text.index(s2) : text.index(e2)].rstrip()
        req_body = qualify_api_helpers(
            req_part1 + "\n\n" + req_part2,
            [
                "normalizeSpaces", "optCleanString", "extractAndSaveMaxSessionTime",
                "isSessionLikelyValid", "resolveAbsoluteUrl", "formEncode",
                "executeAjaxPost", "executeAjaxGet", "isSessionExpiredResponse",
            ],
        )
        req_kt = (
            "package fi.numeron.vuorovahti\n\n"
            "import android.content.Context\n"
            "import kotlinx.coroutines.Dispatchers\n"
            "import kotlinx.coroutines.withContext\n"
            "import org.json.JSONObject\n"
            "import org.jsoup.Jsoup\n"
            "import java.time.Instant\n"
            "import java.time.LocalDate\n"
            "import java.time.ZoneId\n"
            "import java.util.Locale\n\n"
            "/**\n"
            " * Toiveiden listahaku, lomakkeen parsinta ja tallennus (/PersonRequests).\n"
            " * Erotettu NumeronApiClient.kt-tiedostosta.\n"
            " */\n"
            "internal object NumeronRequestsApi {\n\n"
            '    private val DOTNET_DATE_REGEX = Regex("/Date\\\\((-?\\\\d+)\\\\)/")\n'
            '    private val ISO_DATE_PREFIX_REGEX = Regex("^(\\\\d{4}-\\\\d{2}-\\\\d{2})")\n\n'
            + req_body
            + "\n}\n"
        )
        if write_if_changed(req_api_path, req_kt, nl):
            print("  [LUOTU] NumeronRequestsApi.kt")
            changed += 1

    if "NumeronBulletinsApi.fetchBulletins(" not in text and s3 in text and e3 in text:
        bul_raw = text[text.index(s3) : text.index(e3)].rstrip()
        bul_body = qualify_api_helpers(
            bul_raw,
            [
                "optCleanString", "extractAndSaveMaxSessionTime", "isSessionLikelyValid",
                "resolveAbsoluteUrl", "executeAjaxPost", "isSessionExpiredResponse",
            ],
        )
        bul_kt = (
            "package fi.numeron.vuorovahti\n\n"
            "import android.content.Context\n"
            "import kotlinx.coroutines.Dispatchers\n"
            "import kotlinx.coroutines.withContext\n"
            "import org.json.JSONArray\n"
            "import org.json.JSONObject\n\n"
            "/**\n"
            " * Etusivun tiedotteiden widget-tunnistus ja haku (/InfraDashboardNew.aspx & /Widget/GetBulletinsData).\n"
            " * Erotettu NumeronApiClient.kt-tiedostosta.\n"
            " */\n"
            "internal object NumeronBulletinsApi {\n\n"
            '    private const val PREFS_NAME = "NumeronPrefs"\n'
            "    private val BULLETINS_WIDGET_BLOCK_REGEX = Regex(\n"
            '        "\\\\{\\\\s*\\"Model\\"\\\\s*:\\\\s*\\\\{[^}]*\\"WidgetName\\"\\\\s*:\\\\s*\\"Bulletins\\"[^}]*\\\\}[^}]*\\\\}",\n'
            "        RegexOption.IGNORE_CASE\n"
            "    )\n"
            '    private val WIDGET_ID_IN_BLOCK_REGEX = Regex("\\"WidgetId\\"\\\\s*:\\\\s*(\\\\d+)", RegexOption.IGNORE_CASE)\n'
            '    private val WIDGET_URL_IN_BLOCK_REGEX = Regex("\\"url\\"\\\\s*:\\\\s*\\"([^\\"]+)\\"", RegexOption.IGNORE_CASE)\n\n'
            + bul_body
            + "\n}\n"
        )
        if write_if_changed(bul_api_path, bul_kt, nl):
            print("  [LUOTU] NumeronBulletinsApi.kt")
            changed += 1

    # Replace extracted blocks in NumeronApiClient.kt with thin delegates
    if "NumeronRequestsApi.fetchRequestFormState(" not in text and s1 in text and e1 in text:
        del1 = (
            "    suspend fun fetchRequestFormState(\n"
            "        context: Context,\n"
            "        requestId: Int? = null,\n"
            "        preselectedDate: LocalDate? = null,\n"
            "        preselectedTypeId: Int? = null\n"
            "    ): RequestFormState? = NumeronRequestsApi.fetchRequestFormState(\n"
            "        context = context,\n"
            "        requestId = requestId,\n"
            "        preselectedDate = preselectedDate,\n"
            "        preselectedTypeId = preselectedTypeId\n"
            "    )\n\n"
            "    suspend fun submitRequestForm(\n"
            "        context: Context,\n"
            "        formState: RequestFormState,\n"
            "        selectedTypeId: Int,\n"
            "        isFullDay: Boolean,\n"
            "        dateFromText: String,\n"
            "        timeFromText: String,\n"
            "        dateToText: String,\n"
            "        timeToText: String,\n"
            "        infoText: String,\n"
            "        isDelete: Boolean = false\n"
            "    ): RequestSubmitResult = NumeronRequestsApi.submitRequestForm(\n"
            "        context = context,\n"
            "        formState = formState,\n"
            "        selectedTypeId = selectedTypeId,\n"
            "        isFullDay = isFullDay,\n"
            "        dateFromText = dateFromText,\n"
            "        timeFromText = timeFromText,\n"
            "        dateToText = dateToText,\n"
            "        timeToText = timeToText,\n"
            "        infoText = infoText,\n"
            "        isDelete = isDelete\n"
            "    )\n\n"
        )
        text = text[: text.index(s1)] + del1 + text[text.index(e1) :]

    if "NumeronBulletinsApi.fetchBulletins(" not in text and s2 in text and e3 in text:
        del2 = (
            '    suspend fun fetchRequests(context: Context, filter: String = "active"): RequestsFetchResult =\n'
            "        NumeronRequestsApi.fetchRequests(context, filter)\n\n"
            "    fun parseRequestsJson(context: Context, jsonStr: String): List<PersonRequestItem>? =\n"
            "        NumeronRequestsApi.parseRequestsJson(context, jsonStr)\n\n"
            "    // =========================================================================\n"
            "    // ETUSIVUN TIEDOTTEET (/Widget/GetBulletinsData)\n"
            "    // =========================================================================\n\n"
            "    fun parseBulletinsJson(jsonStr: String): List<BulletinItem>? =\n"
            "        NumeronBulletinsApi.parseBulletinsJson(jsonStr)\n\n"
            "    suspend fun fetchBulletins(context: Context): List<BulletinItem>? =\n"
            "        NumeronBulletinsApi.fetchBulletins(context)\n\n"
        )
        text = text[: text.index(s2)] + del2 + text[text.index(e3) :]

    for moved_rx in [
        '    private val DOTNET_DATE_REGEX = Regex("/Date\\\\((-?\\\\d+)\\\\)/")\n',
        '    private val ISO_DATE_PREFIX_REGEX = Regex("^(\\\\d{4}-\\\\d{2}-\\\\d{2})")\n',
        '    private val BULLETINS_WIDGET_BLOCK_REGEX = Regex(\n        "\\\\{\\\\s*\\"Model\\"\\\\s*:\\\\s*\\\\{[^}]*\\"WidgetName\\"\\\\s*:\\\\s*\\"Bulletins\\"[^}]*\\\\}[^}]*\\\\}",\n        RegexOption.IGNORE_CASE\n    )\n',
        '    private val WIDGET_ID_IN_BLOCK_REGEX = Regex("\\"WidgetId\\"\\\\s*:\\\\s*(\\\\d+)", RegexOption.IGNORE_CASE)\n',
        '    private val WIDGET_URL_IN_BLOCK_REGEX = Regex("\\"url\\"\\\\s*:\\\\s*\\"([^\\"]+)\\"", RegexOption.IGNORE_CASE)\n',
    ]:
        text = text.replace(moved_rx, "")

    text = remove_unused_imports(
        text,
        [
            "import java.time.Instant",
            "import org.json.JSONArray",
        ],
    )

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] NumeronApiClient.kt: toive- ja tiedoterajapinnat erotettu omiin tiedostoihin")
        changed += 1
    else:
        print("  [OK - jo sovellettu] NumeronApiClient.kt")
    return changed


# 12. SettingsDialogHelper.kt (WindowInsets + wipe order + SettingsDialogComponents.kt)
def patch_settings_dialog_helper(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    text = ensure_import_exact(text, "import androidx.core.view.ViewCompat")
    text = ensure_import_exact(text, "import androidx.core.view.WindowInsetsCompat")

    old_palette = """        fun dp(v: Int): Int = UiStyleHelper.dp(context, v)

        val isLight = UiStyleHelper.isLight(context)
        val themeBgHex = UiStyleHelper.bgHex(context)
        val themeCardHex = UiStyleHelper.cardHex(context)
        val themeCardAltHex = UiStyleHelper.cardAltHex(context)
        val themeBtnHex = UiStyleHelper.headerCellHex(context)
        val themeBorderHex = UiStyleHelper.hairlineHex(context)
        val themeTextPrimary = UiStyleHelper.textPrimaryHex(context)
        val themeTextSoft = UiStyleHelper.textSoftHex(context)
        val themeTextSecondary = UiStyleHelper.textSecondaryHex(context)
        val themeTextMuted = UiStyleHelper.textMutedHex(context)
        val themeTextHint = UiStyleHelper.textHintHex(context)
        val themeAccent = UiStyleHelper.accentHex(context)
        val themePosText = UiStyleHelper.positiveTextHex(context)
        val themeNegText = UiStyleHelper.negativeTextHex(context)
        val themeWarnIcon = UiStyleHelper.warningIconHex(context)
        val (themeInfoBg, themeInfoBd, themeInfoFg) = UiStyleHelper.infoColors(context)
        val (themeWarnBg, _, themeWarnFg) = UiStyleHelper.warningColors(context)
        val (themeNegBg, themeNegBd, themeNegFg) = UiStyleHelper.negativeColors(context)

        val bgColor = Color.parseColor(themeBgHex)
        val cardColor = Color.parseColor(themeCardHex)
        val borderColor = Color.parseColor(themeBorderHex)
        val primaryTextColor = Color.parseColor(themeTextPrimary)
        val softTextColor = Color.parseColor(themeTextSoft)
        val secondaryTextColor = Color.parseColor(themeTextSecondary)
        val mutedTextColor = Color.parseColor(themeTextMuted)
        val hintTextColor = Color.parseColor(themeTextHint)
        val accentColor = Color.parseColor(themeAccent)
        val posTextColor = Color.parseColor(themePosText)
        val negTextColor = Color.parseColor(themeNegText)
        val warnIconColor = Color.parseColor(themeWarnIcon)

        fun makeCardBg(fillHex: String = themeCardHex, strokeHex: String = themeBorderHex, radiusDp: Int = 14): GradientDrawable {
            return GradientDrawable().apply {
                setColor(Color.parseColor(fillHex))
                setStroke(1, Color.parseColor(strokeHex))
                cornerRadius = dp(radiusDp).toFloat()
            }
        }"""

    new_palette = """        val ui = SettingsUiKit(context)
        fun dp(v: Int): Int = ui.dp(v)

        val isLight = ui.isLight
        val themeBgHex = ui.themeBgHex
        val themeCardHex = ui.themeCardHex
        val themeCardAltHex = ui.themeCardAltHex
        val themeBtnHex = ui.themeBtnHex
        val themeBorderHex = ui.themeBorderHex
        val themeTextPrimary = ui.themeTextPrimary
        val themeTextSoft = ui.themeTextSoft
        val themeTextSecondary = ui.themeTextSecondary
        val themeTextMuted = ui.themeTextMuted
        val themeTextHint = ui.themeTextHint
        val themeAccent = ui.themeAccent
        val themePosText = ui.themePosText
        val themeNegText = ui.themeNegText
        val themeWarnIcon = ui.themeWarnIcon
        val (themeInfoBg, themeInfoBd, themeInfoFg) = ui.infoColors
        val (themeWarnBg, _, themeWarnFg) = ui.warningColors
        val (themeNegBg, themeNegBd, themeNegFg) = ui.negativeColors

        val bgColor = ui.bgColor
        val cardColor = ui.cardColor
        val borderColor = ui.borderColor
        val primaryTextColor = ui.primaryTextColor
        val softTextColor = ui.softTextColor
        val secondaryTextColor = ui.secondaryTextColor
        val mutedTextColor = ui.mutedTextColor
        val hintTextColor = ui.hintTextColor
        val accentColor = ui.accentColor
        val posTextColor = ui.posTextColor
        val negTextColor = ui.negTextColor
        val warnIconColor = ui.warnIconColor

        fun makeCardBg(fillHex: String = themeCardHex, strokeHex: String = themeBorderHex, radiusDp: Int = 14): GradientDrawable =
            ui.makeCardBg(fillHex, strokeHex, radiusDp)"""

    if "val ui = SettingsUiKit(context)" not in text and old_palette in text:
        text = text.replace(old_palette, new_palette, 1)

    s_helpers = "        val collapsibleAnimators = HashMap<View, ValueAnimator>()"
    e_helpers = "        // Päivitysbanneri ylimmäksi"
    if "fun animateCollapsibleSection(container: View, expand: Boolean) = ui.animateCollapsibleSection" not in text and s_helpers in text and e_helpers in text:
        helper_delegates = (
            "        fun animateCollapsibleSection(container: View, expand: Boolean) = ui.animateCollapsibleSection(container, expand)\n"
            "        fun createCollapsibleContainer(initialVisible: Boolean): LinearLayout = ui.createCollapsibleContainer(initialVisible)\n"
            "        fun createSectionCard(\n"
            "            parentSection: LinearLayout,\n"
            "            title: String,\n"
            "            cardAccentHex: String = themeAccent,\n"
            "            strongAccent: Boolean = false\n"
            "        ): LinearLayout = ui.createSectionCard(parentSection, title, cardAccentHex, strongAccent)\n"
            "        fun createLabel(text: String): TextView = ui.createLabel(text)\n"
            "        fun styleEditText(et: EditText) = ui.styleEditText(et)\n"
            "        fun styleButton(btn: Button, bgHex: String = themeBtnHex, strokeHex: String = themeBorderHex, textHex: String = themeTextPrimary) =\n"
            "            ui.styleButton(btn, bgHex, strokeHex, textHex)\n"
            "        fun styleSpinner(spinner: Spinner) = ui.styleSpinner(spinner)\n"
            "        fun createToggleRow(\n"
            "            parent: LinearLayout,\n"
            "            title: String,\n"
            "            subtitle: String,\n"
            "            initialChecked: Boolean,\n"
            "            onToggle: ((Boolean) -> Unit)? = null\n"
            "        ): Switch = ui.createToggleRow(parent, title, subtitle, initialChecked, onToggle)\n"
            "        fun createDarkAdapter(items: List<Any>): ArrayAdapter<Any> = ui.createDarkAdapter(items)\n"
            "        fun addStatusRow(parent: LinearLayout, title: String, value: String, subValue: String? = null): Pair<TextView, TextView> =\n"
            "            ui.addStatusRow(parent, title, value, subValue)\n\n"
        )
        text = text[: text.index(s_helpers)] + helper_delegates + text[text.index(e_helpers) :]

    old_wipe_click = """                    {
                        val appCtx = context.applicationContext
                        val targetCalId = CalendarSyncHelper.getTargetCalendarId(appCtx)
                        AppCoroutines.launchIo {
                            SettingsSystemHelper.wipeLocalAppData(appCtx)
                            val futureCount = if (targetCalId != null) {
                                CalendarSyncHelper.countFutureSyncedEvents(appCtx, targetCalId)
                            } else {
                                0
                            }
                            withContext(Dispatchers.Main) {
                                val act = context as? Activity
                                if (act != null && (act.isFinishing || act.isDestroyed)) return@withContext
                                fun finishWipe(deletedCalEvents: Boolean = false) {
                                    isDialogDismissed = true
                                    try { dialogRef?.dismiss() } catch (_: Exception) {}
                                    onSaved()
                                    val msg = if (en) {
                                        if (deletedCalEvents) "All app data and synced calendar events deleted"
                                        else "All local app data deleted"
                                    } else {
                                        if (deletedCalEvents) "Kaikki sovellustiedot ja kalenterimerkinnät poistettu"
                                        else "Kaikki sovelluksen paikalliset tiedot poistettu"
                                    }
                                    Toast.makeText(appCtx, msg, Toast.LENGTH_SHORT).show()
                                }
                                if (targetCalId != null && futureCount > 0) {
                                    openConfirmSheetFn?.invoke(
                                        if (en) "Delete calendar events?" else "Poistetaanko kalenterimerkinnät?",
                                        if (en) {
                                            "Do you also want to delete the upcoming shifts added to Google Calendar by this app ($futureCount events)?"
                                        } else {
                                            "Poistetaanko myös tämän sovelluksen Google-kalenteriin lisäämät tulevat työvuorot ($futureCount kpl)?"
                                        },
                                        if (en) "Delete events" else "Poista merkinnät",
                                        if (en) "Keep events" else "Säilytä merkinnät",
                                        true,
                                        {
                                            AppCoroutines.launchIo {
                                                CalendarSyncHelper.deleteFutureSyncedEvents(appCtx, targetCalId)
                                                withContext(Dispatchers.Main) {
                                                    finishWipe(deletedCalEvents = true)
                                                }
                                            }
                                        },
                                        { finishWipe(deletedCalEvents = false) }
                                    )
                                } else {
                                    finishWipe(deletedCalEvents = false)
                                }
                            }
                        }
                    },"""

    new_wipe_click = """                    {
                        val appCtx = context.applicationContext
                        AppCoroutines.launchIo {
                            val savedUserTag = try {
                                CalendarSyncHelper.getUserTag(appCtx)
                            } catch (_: Exception) {
                                ""
                            }
                            val (targetCalId, futureCount) = try {
                                val calId = CalendarSyncHelper.getTargetCalendarId(appCtx)
                                val cnt = if (calId != null) {
                                    CalendarSyncHelper.countFutureSyncedEvents(
                                        appCtx,
                                        calId,
                                        userTagOverride = savedUserTag
                                    )
                                } else {
                                    0
                                }
                                calId to cnt
                            } catch (_: Exception) {
                                null to 0
                            }
                            SettingsSystemHelper.wipeLocalAppData(appCtx)
                            withContext(Dispatchers.Main) {
                                val act = context as? Activity
                                if (act != null && (act.isFinishing || act.isDestroyed)) return@withContext
                                fun finishWipe(deletedCalEvents: Boolean = false) {
                                    isDialogDismissed = true
                                    try { dialogRef?.dismiss() } catch (_: Exception) {}
                                    onSaved()
                                    val msg = if (en) {
                                        if (deletedCalEvents) "All app data and synced calendar events deleted"
                                        else "All local app data deleted"
                                    } else {
                                        if (deletedCalEvents) "Kaikki sovellustiedot ja kalenterimerkinnät poistettu"
                                        else "Kaikki sovelluksen paikalliset tiedot poistettu"
                                    }
                                    Toast.makeText(appCtx, msg, Toast.LENGTH_SHORT).show()
                                }
                                if (targetCalId != null && futureCount > 0) {
                                    openConfirmSheetFn?.invoke(
                                        if (en) "Delete calendar events?" else "Poistetaanko kalenterimerkinnät?",
                                        if (en) {
                                            "Do you also want to delete the upcoming shifts added to Google Calendar by this app ($futureCount events)?"
                                        } else {
                                            "Poistetaanko myös tämän sovelluksen Google-kalenteriin lisäämät tulevat työvuorot ($futureCount kpl)?"
                                        },
                                        if (en) "Delete events" else "Poista merkinnät",
                                        if (en) "Keep events" else "Säilytä merkinnät",
                                        true,
                                        {
                                            AppCoroutines.launchIo {
                                                try {
                                                    CalendarSyncHelper.deleteFutureSyncedEvents(
                                                        appCtx,
                                                        targetCalId,
                                                        userTagOverride = savedUserTag
                                                    )
                                                } catch (_: Exception) {
                                                }
                                                withContext(Dispatchers.Main) {
                                                    finishWipe(deletedCalEvents = true)
                                                }
                                            }
                                        },
                                        { finishWipe(deletedCalEvents = false) }
                                    )
                                } else {
                                    finishWipe(deletedCalEvents = false)
                                }
                            }
                        }
                    },"""

    if "userTagOverride = savedUserTag" not in text and old_wipe_click in text:
        text = text.replace(old_wipe_click, new_wipe_click, 1)

    s_dot = "        val dotActiveStrokeColor = if (isLight)"
    e_dot = "        val initialTintedShifts = prefs.getBoolean("
    if "ui.addColorDotPicker(" not in text and s_dot in text and e_dot in text:
        dot_del = (
            '        ui.addColorDotPicker(colorsCard, if (en) "Morning shift" else "Aamuvuoro", localizedColors, selectedMorningRgb) { selectedMorningRgb = it }\n'
            '        ui.addColorDotPicker(colorsCard, if (en) "Evening shift" else "Iltavuoro", localizedColors, selectedEveningRgb) { selectedEveningRgb = it }\n'
            '        ui.addColorDotPicker(colorsCard, if (en) "Night shift" else "Yövuoro", localizedColors, selectedNightRgb) { selectedNightRgb = it }\n\n'
        )
        text = text[: text.index(s_dot)] + dot_del + text[text.index(e_dot) :]

    old_dlg_win = """        dialog.setContentView(rootContainer)
        dialog.window?.apply {"""
    new_dlg_win = """        val headerBaseTop = dp(16)
        val headerBaseStart = dp(18)
        val headerBaseEnd = dp(16)
        val headerBaseBottom = dp(12)
        val footerBaseStart = dp(16)
        val footerBaseTop = dp(10)
        val footerBaseEnd = dp(16)
        val footerBaseBottom = dp(12)
        ViewCompat.setOnApplyWindowInsetsListener(rootContainer) { _, windowInsets ->
            val sysInsets = windowInsets.getInsets(WindowInsetsCompat.Type.systemBars())
            val imeInsets = windowInsets.getInsets(WindowInsetsCompat.Type.ime())
            val bottomInset = maxOf(sysInsets.bottom, imeInsets.bottom)
            headerBar.setPadding(
                headerBaseStart + sysInsets.left,
                headerBaseTop + sysInsets.top,
                headerBaseEnd + sysInsets.right,
                headerBaseBottom
            )
            footerBar.setPadding(
                footerBaseStart + sysInsets.left,
                footerBaseTop,
                footerBaseEnd + sysInsets.right,
                footerBaseBottom + bottomInset
            )
            windowInsets
        }
        dialog.setContentView(rootContainer)
        dialog.window?.apply {"""
    if "ViewCompat.setOnApplyWindowInsetsListener(rootContainer)" not in text and old_dlg_win in text:
        text = text.replace(old_dlg_win, new_dlg_win, 1)

    old_show_call = """        dialog.show()
        checkForAppUpdate()"""
    new_show_call = """        dialog.show()
        ViewCompat.requestApplyInsets(rootContainer)
        checkForAppUpdate()"""
    if "ViewCompat.requestApplyInsets(rootContainer)" not in text and old_show_call in text:
        text = text.replace(old_show_call, new_show_call, 1)

    s_unsaved = "            val sheetContent = LinearLayout(context).apply {\n                orientation = LinearLayout.VERTICAL\n                setPadding(dp(20), dp(4), dp(20), dp(6))"
    e_unsaved = "        dialog.setCancelable(false)"
    if "ui.showUnsavedChangesSheet(" not in text and s_unsaved in text and e_unsaved in text:
        unsaved_del = (
            "            ui.showUnsavedChangesSheet(\n"
            "                en = en,\n"
            "                onDiscard = {\n"
            "                    dialog.dismiss()\n"
            "                    afterClose?.invoke()\n"
            "                },\n"
            "                onSaveNow = {\n"
            "                    pendingAfterSaveAction = afterClose\n"
            "                    pendingAfterSaveIsManualSync = suppressAutoSyncOnSave\n"
            "                    btnSave.performClick()\n"
            "                },\n"
            "                onDismiss = { unsavedConfirmShowing = false }\n"
            "            )\n"
            "        }\n\n"
        )
        text = text[: text.index(s_unsaved)] + unsaved_del + text[text.index(e_unsaved) :]

    s_upd = "        fun checkForAppUpdate() {"
    e_upd = "        openConfirmSheetFn = { h, m, posL, negL, danger, onPos, onNeg ->"
    if "ui.checkForAppUpdate(" not in text and s_upd in text and e_upd in text:
        upd_del = (
            "        fun checkForAppUpdate() = ui.checkForAppUpdate(\n"
            "            en = en,\n"
            "            isDialogDismissedProvider = { isDialogDismissed },\n"
            "            updateBanner = updateBanner,\n"
            "            updateBannerSubTv = updateBannerSubTv,\n"
            "            versionSubTv = versionSubTv,\n"
            "            btnUpdateApp = btnUpdateApp\n"
            "        )\n\n"
            "        fun showConfirmSheet(\n"
            "            header: String,\n"
            "            message: String,\n"
            "            positiveLabel: String,\n"
            "            negativeLabel: String,\n"
            "            positiveDanger: Boolean,\n"
            "            onPositive: () -> Unit,\n"
            "            onNegative: () -> Unit\n"
            "        ) = ui.showConfirmSheet(header, message, positiveLabel, negativeLabel, positiveDanger, onPositive, onNegative)\n\n"
        )
        text = text[: text.index(s_upd)] + upd_del + text[text.index(e_upd) :]

    old_dismiss_anim = """            collapsibleAnimators.values.toList().forEach { it.cancel() }
            collapsibleAnimators.clear()"""
    if old_dismiss_anim in text:
        text = text.replace(old_dismiss_anim, "            ui.cancelAllAnimations()", 1)

    text = remove_unused_imports(
        text,
        [
            "import android.animation.Animator",
            "import android.animation.AnimatorListenerAdapter",
            "import android.animation.ValueAnimator",
            "import android.content.res.ColorStateList",
            "import android.util.TypedValue",
            "import android.view.animation.DecelerateInterpolator",
            "import android.widget.HorizontalScrollView",
            "import com.google.android.play.core.appupdate.AppUpdateManagerFactory",
            "import com.google.android.play.core.install.model.UpdateAvailability",
        ],
    )

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] SettingsDialogHelper.kt: WindowInsets + tietojen poiston järjestys + eriyttäminen")
        return True
    print("  [OK - jo sovellettu] SettingsDialogHelper.kt")
    return False


def main() -> int:
    root = find_repo_root()
    if root is None:
        print("[VIRHE] Projektin juurihakemistoa ei löytynyt.")
        return 1

    pkg = root / "app/src/main/java/fi/numeron/vuorovahti"
    changed = 0

    for fpath, fcontent in [
        (pkg / "SettingsDialogComponents.kt", SETTINGS_DIALOG_COMPONENTS_KT),
        (root / "privacy.md", PRIVACY_MD),
        (root / "app/src/main/res/xml/backup_rules.xml", BACKUP_RULES_XML),
        (root / "app/src/main/res/xml/data_extraction_rules.xml", DATA_EXTRACTION_RULES_XML),
    ]:
        if write_if_changed(fpath, fcontent):
            print(f"  [LUOTU/PÄIVITETTY] {fpath.relative_to(root)}")
            changed += 1
        else:
            print(f"  [OK - jo ajantasalla] {fpath.relative_to(root)}")

    for fpath, fn in [
        (root / "app/src/main/AndroidManifest.xml", patch_manifest),
        (pkg / "UrlNormalizer.kt", patch_url_normalizer),
        (pkg / "UiStyleHelper.kt", patch_ui_style_helper),
        (pkg / "SupportBillingHelper.kt", patch_support_billing_helper),
        (pkg / "MainActivity.kt", patch_main_activity),
        (pkg / "QuickStampActivity.kt", patch_quick_stamp_activity),
        (pkg / "NativeStampFormSheet.kt", patch_native_stamp_form_sheet),
        (pkg / "SettingsSystemHelper.kt", patch_settings_system_helper),
        (pkg / "SettingsDialogHelper.kt", patch_settings_dialog_helper),
    ]:
        if fpath.exists():
            print(f"Käsitellään: {fpath.relative_to(root)}")
            if fn(fpath):
                changed += 1
        else:
            print(f"  [VIRHE] Tiedostoa ei löytynyt: {fpath}")
            return 1

    changed += patch_calendar_sync_and_extract_scheduler(pkg)
    changed += patch_requests_and_extract_form_sheet(pkg)
    changed += patch_api_client_and_extract_modules(pkg)

    print(f"\nValmis! Muokattuja tai luotuja tiedostoja: {changed}.")
    print("Huom: app/build.gradle.kts-versiota ei korotettu, koska build.yml hoitaa versionkorotuksen.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
