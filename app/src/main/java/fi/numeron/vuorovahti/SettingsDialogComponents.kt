package fi.numeron.vuorovahti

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
