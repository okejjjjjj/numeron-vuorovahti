package fi.numeron.vuorovahti

import android.Manifest
import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.app.Activity
import android.app.Dialog
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.CalendarContract
import android.provider.Settings
import android.text.InputType
import android.text.method.PasswordTransformationMethod
import android.transition.Fade
import android.transition.TransitionManager
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
import android.view.Window
import android.view.WindowManager
import android.view.animation.DecelerateInterpolator
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.core.content.pm.PackageInfoCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.work.WorkManager
import com.google.android.play.core.appupdate.AppUpdateManagerFactory
import com.google.android.play.core.install.model.UpdateAvailability
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlin.math.abs

data class CalendarOption(
    val id: Long,
    val name: String,
    val accountName: String,
    val accountType: String,
    val isEnglish: Boolean = false
) {
    override fun toString(): String {
        val typeTag = if (accountType == "com.google") "Google" else if (isEnglish) "Local" else "Paikallinen"
        return "$name ($accountName) [$typeTag]"
    }
}

data class ShiftColorChoice(
    val name: String,
    val rgb: Int,
    val enName: String = name,
    val isEnglish: Boolean = false
) {
    override fun toString(): String = if (isEnglish) enName else name
}

object SettingsDialogHelper {

    private const val PREFS_NAME = "NumeronPrefs"
    const val PRIVACY_POLICY_URL = "https://github.com/okejjjjjj/numeron-vuorovahti/blob/main/privacy.md"

    private val FMT_TS_FI: DateTimeFormatter = DateTimeFormatter.ofPattern("dd.MM.yyyy 'klo' HH:mm")
    private val FMT_TS_EN: DateTimeFormatter = DateTimeFormatter.ofPattern("dd.MM.yyyy 'at' HH:mm")
    private val FMT_DATE_DMY: DateTimeFormatter = DateTimeFormatter.ofPattern("dd.MM.yyyy")

    val SHIFT_COLOR_CHOICES = listOf(
        ShiftColorChoice("Havunvihreä", Color.rgb(22, 101, 74), "Pine Green"),
        ShiftColorChoice("Salvia", Color.rgb(62, 138, 110), "Sage"),
        ShiftColorChoice("Meren sininen", Color.rgb(32, 98, 148), "Marine Blue"),
        ShiftColorChoice("Teräksensininen", Color.rgb(58, 92, 138), "Steel Blue"),
        ShiftColorChoice("Luumu", Color.rgb(106, 58, 128), "Plum"),
        ShiftColorChoice("Kanerva", Color.rgb(138, 78, 124), "Heather"),
        ShiftColorChoice("Kupari", Color.rgb(166, 86, 46), "Copper"),
        ShiftColorChoice("Okra", Color.rgb(168, 124, 38), "Ochre"),
        ShiftColorChoice("Ruosteenpunainen", Color.rgb(156, 58, 58), "Rust Red"),
        ShiftColorChoice("Liuskekivi", Color.rgb(82, 92, 108), "Slate")
    )

    val DEFAULT_MORNING_RGB = Color.rgb(22, 101, 74)
    val DEFAULT_EVENING_RGB = Color.rgb(168, 124, 38)
    val DEFAULT_NIGHT_RGB = Color.rgb(106, 58, 128)

    fun getAvailableCalendars(context: Context): List<CalendarOption> {
        val en = DemoModeHelper.isEnglish(context)
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.READ_CALENDAR) != PackageManager.PERMISSION_GRANTED) {
            return emptyList()
        }
        val list = mutableListOf<Pair<CalendarOption, Boolean>>()
        val projection = arrayOf(
            CalendarContract.Calendars._ID,
            CalendarContract.Calendars.CALENDAR_DISPLAY_NAME,
            CalendarContract.Calendars.ACCOUNT_NAME,
            CalendarContract.Calendars.ACCOUNT_TYPE,
            CalendarContract.Calendars.IS_PRIMARY
        )
        val selection = "${CalendarContract.Calendars.CALENDAR_ACCESS_LEVEL} >= ? AND ${CalendarContract.Calendars.VISIBLE} = 1"
        val selectionArgs = arrayOf(CalendarContract.Calendars.CAL_ACCESS_CONTRIBUTOR.toString())

        context.contentResolver.query(
            CalendarContract.Calendars.CONTENT_URI,
            projection,
            selection,
            selectionArgs,
            null
        )?.use { cursor ->
            while (cursor.moveToNext()) {
                val id = cursor.getLong(0)
                val name = cursor.getString(1) ?: (if (en) "Calendar" else "Kalenteri")
                val account = cursor.getString(2) ?: ""
                val accountType = cursor.getString(3) ?: ""
                val isPrimary = cursor.getInt(4) == 1
                list.add(CalendarOption(id, name, account, accountType, en) to isPrimary)
            }
        }
        return list
            .sortedWith(
                compareBy<Pair<CalendarOption, Boolean>>(
                    { if (it.first.accountType == "com.google") 0 else 1 },
                    { if (it.second) 0 else 1 },
                    { it.first.id }
                )
            )
            .map { it.first }
    }

    private fun formatTimestamp(ms: Long, fallback: String, en: Boolean = false): String {
        if (ms <= 0L) return fallback
        val fmt = if (en) FMT_TS_EN else FMT_TS_FI
        return Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault()).format(fmt)
    }

    fun showSettingsDialog(
        context: Context,
        onManualSync: () -> Unit,
        onManageChanges: () -> Unit,
        onTestNotification: (Int) -> Unit,
        onSaved: () -> Unit
    ) {
        val en = DemoModeHelper.isEnglish(context)
        val isDemoActive = DemoModeHelper.isDemoEnabled(context)
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        fun dp(v: Int): Int = UiStyleHelper.dp(context, v)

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
        }

        val rootContainer = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(bgColor)
        }

        // === YLÄPALKKI ===
        val headerBar = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(cardColor)
            setPadding(dp(18), dp(16), dp(16), dp(12))
        }
        val headerTitleCol = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        headerTitleCol.addView(TextView(context).apply {
            text = if (en) "Settings" else "Asetukset"
            textSize = 20f
            setTypeface(null, Typeface.BOLD)
            setTextColor(primaryTextColor)
        })
        headerTitleCol.addView(TextView(context).apply {
            text = if (en) "Vuorovahti" else "Numeron Vuorovahti"
            textSize = 12f
            setTextColor(mutedTextColor)
            setPadding(0, dp(1), 0, 0)
        })
        headerBar.addView(headerTitleCol)

        var dialogRef: Dialog? = null
        var testCredentialsJob: Job? = null
        var isDialogDismissed = false
        var openConfirmSheetFn: ((String, String, String, String, Boolean, () -> Unit, () -> Unit) -> Unit)? = null

        if (isDemoActive) {
            val langPill = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                background = makeCardBg(themeCardAltHex, themeBorderHex, 10)
                setPadding(dp(2), dp(2), dp(2), dp(2))
            }
            fun makeLangBtn(label: String, targetLang: String, active: Boolean): TextView {
                return TextView(context).apply {
                    text = label
                    textSize = 11f
                    setTypeface(null, Typeface.BOLD)
                    setTextColor(if (active) Color.WHITE else mutedTextColor)
                    setPadding(dp(9), dp(5), dp(9), dp(5))
                    if (active) {
                        background = makeCardBg("#1982C4", "#38BDF8", 8)
                    }
                    setOnClickListener {
                        DemoModeHelper.setDemoLanguage(context, targetLang)
                        dialogRef?.dismiss()
                        onSaved()
                        showSettingsDialog(context, onManualSync, onManageChanges, onTestNotification, onSaved)
                    }
                }
            }
            langPill.addView(makeLangBtn("FI", "fi", !en))
            langPill.addView(makeLangBtn("EN", "en", en))
            headerBar.addView(langPill)
        }

        rootContainer.addView(headerBar)

        // === 4 VÄLILEHDEN SEGMENTTIPALKKI ===
        val tabBarHost = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(cardColor)
            setPadding(dp(12), dp(2), dp(12), dp(10))
        }
        val tabBar = UiStyleHelper.SlidingSegmentBar(context, paddingDp = 3).apply {
            applyTheme(themeCardAltHex)
        }
        tabBarHost.addView(tabBar, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        rootContainer.addView(tabBarHost)

        val divider = View(context).apply {
            setBackgroundColor(borderColor)
        }
        rootContainer.addView(divider, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 1))

        // === SISÄLTÖALUE (4 OSION SÄILIÖT + VAAKAPYYHKÄISY) ===
        val contentRoot = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(12), dp(14), dp(16))
        }

        val hitLoc = IntArray(2)
        fun isInsideHorizontalControl(v: View, rawX: Float, rawY: Float): Boolean {
            if (v.visibility != View.VISIBLE) return false
            v.getLocationOnScreen(hitLoc)
            val left = hitLoc[0].toFloat()
            val top = hitLoc[1].toFloat()
            if (rawX < left || rawX > left + v.width || rawY < top || rawY > top + v.height) {
                return false
            }
            if (v is HorizontalScrollView || v is Switch || (v is EditText && v.hasFocus())) {
                return true
            }
            if (v is ViewGroup) {
                for (i in 0 until v.childCount) {
                    if (isInsideHorizontalControl(v.getChildAt(i), rawX, rawY)) return true
                }
            }
            return false
        }

        var onTabSwipe: ((Int) -> Boolean)? = null
        val swipeThresholdPx = dp(64)
        val scrollView = object : ScrollView(context) {
            private var swipeDownX = 0f
            private var swipeDownY = 0f
            private var ignoreSwipe = false

            override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
                when (ev.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        swipeDownX = ev.x
                        swipeDownY = ev.y
                        ignoreSwipe = isInsideHorizontalControl(contentRoot, ev.rawX, ev.rawY)
                    }
                    MotionEvent.ACTION_UP -> {
                        val shouldCheck = !ignoreSwipe
                        ignoreSwipe = false
                        if (shouldCheck) {
                            val dx = ev.x - swipeDownX
                            val dy = ev.y - swipeDownY
                            if (abs(dx) > swipeThresholdPx && abs(dx) > abs(dy) * 1.8f) {
                                val dir = if (dx < 0f) 1 else -1
                                if (onTabSwipe?.invoke(dir) == true) {
                                    val cancelEv = MotionEvent.obtain(ev)
                                    cancelEv.action = MotionEvent.ACTION_CANCEL
                                    super.dispatchTouchEvent(cancelEv)
                                    cancelEv.recycle()
                                    return true
                                }
                            }
                        }
                    }
                    MotionEvent.ACTION_CANCEL -> {
                        ignoreSwipe = false
                    }
                }
                return super.dispatchTouchEvent(ev)
            }
        }.apply {
            isFillViewport = true
        }
        scrollView.addView(contentRoot)
        rootContainer.addView(scrollView, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))

        val secConn = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        val secCal = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL; visibility = View.GONE }
        val secNotif = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL; visibility = View.GONE }
        val secAbout = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL; visibility = View.GONE }

        val tabSections = listOf(
            Triple(if (en) "General" else "Yleiset", secConn, 0),
            Triple(if (en) "Calendar" else "Kalenteri", secCal, 1),
            Triple(if (en) "Alerts" else "Ilmoitukset", secNotif, 2),
            Triple(if (en) "About" else "Tietoja", secAbout, 3)
        )
        var activeTabIdx = 0
        var didAutoPersistOnTabSwitch = false
        var savedExplicitly = false
        var autoPersistCurrentTab: ((Int) -> Unit)? = null

        fun selectSettingsTab(idx: Int, slideDirection: Int = 0, animatePill: Boolean = true) {
            if (activeTabIdx != idx) {
                autoPersistCurrentTab?.invoke(activeTabIdx)
            }
            activeTabIdx = idx
            if (slideDirection == 0) {
                try {
                    TransitionManager.beginDelayedTransition(contentRoot, Fade().apply { duration = 110L })
                } catch (_: Exception) {
                }
            }
            tabSections.forEachIndexed { i, (_, sec, _) ->
                sec.animate().cancel()
                if (i == idx) {
                    sec.visibility = View.VISIBLE
                    if (slideDirection != 0) {
                        sec.translationX = dp(28).toFloat() * slideDirection
                        sec.alpha = 0.35f
                        sec.animate()
                            .translationX(0f)
                            .alpha(1f)
                            .setDuration(150L)
                            .start()
                    } else {
                        sec.translationX = 0f
                        sec.alpha = 1f
                    }
                } else {
                    sec.visibility = View.GONE
                    sec.translationX = 0f
                    sec.alpha = 1f
                }
            }
            tabBar.selectIndex(idx, animate = animatePill)
            scrollView.scrollTo(0, 0)
        }

        onTabSwipe = { dir ->
            val nextIdx = (activeTabIdx + dir).coerceIn(0, tabSections.lastIndex)
            if (nextIdx != activeTabIdx) {
                UiStyleHelper.performTickHaptic(tabBar)
                selectSettingsTab(nextIdx, slideDirection = dir, animatePill = true)
                true
            } else {
                false
            }
        }

        tabSections.forEachIndexed { idx, (label, _, _) ->
            val btn = Button(context).apply {
                text = label
                isAllCaps = false
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                setPadding(dp(4), dp(2), dp(4), dp(2))
                minWidth = 0
                minimumWidth = 0
                minHeight = 0
                minimumHeight = dp(34)
                maxLines = 1
                setOnClickListener {
                    if (activeTabIdx != idx) {
                        UiStyleHelper.performTickHaptic(it)
                        selectSettingsTab(idx, slideDirection = 0, animatePill = true)
                    }
                }
            }
            tabBar.addSegmentButton(btn, heightDp = 34)
        }

        val collapsibleAnimators = HashMap<View, ValueAnimator>()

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

        fun styleButton(btn: Button, bgHex: String = themeBtnHex, strokeHex: String = themeBorderHex, textHex: String = themeTextPrimary) {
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

        fun launchSystemSettingsIntent(intent: Intent): Boolean {
            return try {
                if (context !is Activity) {
                    intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                context.startActivity(intent)
                true
            } catch (_: Exception) {
                false
            }
        }

        fun openPlayStorePage() {
            val pkg = context.packageName
            val marketIntent = Intent(Intent.ACTION_VIEW, Uri.parse("market://details?id=$pkg"))
            if (!launchSystemSettingsIntent(marketIntent)) {
                launchSystemSettingsIntent(Intent(Intent.ACTION_VIEW, Uri.parse("https://play.google.com/store/apps/details?id=$pkg")))
            }
        }

        fun openPrivacyPolicy() {
            val url = PRIVACY_POLICY_URL.trim()
            if (url.startsWith("https://") || url.startsWith("http://")) {
                if (!launchSystemSettingsIntent(Intent(Intent.ACTION_VIEW, Uri.parse(url)))) {
                    Toast.makeText(
                        context,
                        if (en) "Could not open browser" else "Selainta ei voitu avata",
                        Toast.LENGTH_SHORT
                    ).show()
                }
            }
        }

        fun openBatteryOptimizationSettings() {
            val pkgUri = Uri.parse("package:${context.packageName}")
            if (!launchSystemSettingsIntent(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, pkgUri))) {
                launchSystemSettingsIntent(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
            }
        }

        fun openNotificationSettings() {
            val pkgUri = Uri.parse("package:${context.packageName}")
            val notifIntent = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply {
                putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
            }
            if (!launchSystemSettingsIntent(notifIntent)) {
                launchSystemSettingsIntent(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, pkgUri))
            }
        }

        fun openLiveUpdatesSettings() {
            val pkgUri = Uri.parse("package:${context.packageName}")
            val liveIntent = Intent("android.settings.APP_NOTIFICATION_PROMOTION_SETTINGS").apply {
                putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
                data = pkgUri
            }
            if (!launchSystemSettingsIntent(liveIntent)) {
                val fallbackLiveIntent = Intent("android.settings.APP_NOTIFICATION_PROMOTION_SETTINGS").apply {
                    putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
                }
                if (!launchSystemSettingsIntent(fallbackLiveIntent)) {
                    openNotificationSettings()
                }
            }
        }

        fun openExactAlarmSettings() {
            val pkgUri = Uri.parse("package:${context.packageName}")
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val exactIntent = Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, pkgUri)
                if (!launchSystemSettingsIntent(exactIntent)) {
                    launchSystemSettingsIntent(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, pkgUri))
                }
            } else {
                launchSystemSettingsIntent(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, pkgUri))
            }
        }

        fun areAppNotificationsAllowed(): Boolean {
            val hasRuntimePerm = Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
                ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
            return hasRuntimePerm && NotificationManagerCompat.from(context).areNotificationsEnabled()
        }

        fun addStatusRow(parent: LinearLayout, title: String, value: String, subValue: String? = null): Pair<TextView, TextView> {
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

        // Päivitysbanneri ylimmäksi (näkyy välilehdestä riippumatta jos Play-kaupassa on uudempi versio)
        val updateBanner = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            background = UiStyleHelper.cardCornerAccentBg(
                context = context,
                fillHex = themeWarnBg,
                radiusDp = 14f,
                accentHex = themeWarnIcon,
                strong = true
            )
            setPadding(dp(16), dp(14), dp(16), dp(14))
            visibility = View.GONE
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                bottomMargin = dp(12)
            }
        }
        updateBanner.addView(TextView(context).apply {
            text = if (en) "UPDATE AVAILABLE" else "PÄIVITYS SAATAVILLA"
            textSize = 11f
            letterSpacing = 0.06f
            setTypeface(null, Typeface.BOLD)
            setTextColor(warnIconColor)
        })
        val updateBannerSubTv = TextView(context).apply {
            text = if (en) {
                "Your app version is outdated. Update to the latest version from Google Play."
            } else {
                "Käytössäsi ei ole uusin versio. Suosittelemme päivittämään sovelluksen Google Playsta."
            }
            textSize = 13f
            setTextColor(Color.parseColor(themeWarnFg))
            setPadding(0, dp(4), 0, dp(8))
        }
        updateBanner.addView(updateBannerSubTv)
        val btnBannerUpdate = Button(context).apply {
            text = if (en) "Update on Google Play" else "Päivitä Google Playsta"
            styleButton(this, "#D97706", "#FBBF24", "#FFFFFF")
            (layoutParams as? LinearLayout.LayoutParams)?.topMargin = dp(2)
            setOnClickListener { openPlayStorePage() }
        }
        updateBanner.addView(btnBannerUpdate)
        contentRoot.addView(updateBanner)

        contentRoot.addView(secConn)
        contentRoot.addView(secCal)
        contentRoot.addView(secNotif)
        contentRoot.addView(secAbout)

        val initialSyncCalendar = prefs.getBoolean("sync_calendar_enabled", false)
        val initialShiftReminders = prefs.getBoolean("shift_reminders_enabled", true)
        val initialTrackRequests = prefs.getBoolean("track_requests", true)
        val anyBackgroundEnabled = initialSyncCalendar || initialShiftReminders || initialTrackRequests

        // =====================================================================
        // OSIO 1: YLEISET, YHTEYS & TILA (secConn)
        // =====================================================================
        val themeCard = createSectionCard(secConn, if (en) "Appearance" else "Ulkoasu")
        var selectedThemeMode = UiStyleHelper.getThemeMode(context)
        themeCard.addView(createLabel(if (en) "App theme" else "Sovelluksen teema"))
        val themeSegBar = UiStyleHelper.SlidingSegmentBar(context, paddingDp = 3).apply {
            applyTheme(themeCardAltHex)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                bottomMargin = dp(2)
            }
        }
        val themeModeChoices = listOf(
            UiStyleHelper.THEME_SYSTEM to (if (en) "System" else "Järj."),
            UiStyleHelper.THEME_LIGHT to (if (en) "Light" else "Vaalea"),
            UiStyleHelper.THEME_DARK to (if (en) "Dark" else "Tumma"),
            UiStyleHelper.THEME_AMOLED to "AMOLED"
        )
        fun refreshThemeModeBtns(animate: Boolean = true) {
            val idx = themeModeChoices.indexOfFirst { it.first == selectedThemeMode }.coerceAtLeast(0)
            themeSegBar.selectIndex(idx, animate = animate)
        }
        for ((modeKey, modeLabel) in themeModeChoices) {
            val b = Button(context).apply {
                text = modeLabel
                isAllCaps = false
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                setPadding(dp(2), dp(2), dp(2), dp(2))
                minWidth = 0
                minimumWidth = 0
                minHeight = 0
                minimumHeight = dp(34)
                maxLines = 1
                setOnClickListener {
                    if (selectedThemeMode != modeKey) {
                        UiStyleHelper.performTickHaptic(it)
                        selectedThemeMode = modeKey
                        refreshThemeModeBtns(animate = true)
                    }
                }
            }
            themeSegBar.addSegmentButton(b, heightDp = 34)
        }
        refreshThemeModeBtns(animate = false)
        themeCard.addView(themeSegBar)

        val authCard = createSectionCard(secConn, if (en) "Login and connection" else "Kirjautuminen ja yhteys")

        authCard.addView(createLabel(if (en) "Organization ID or address (e.g. demo)" else "Organisaatiotunnus tai osoite (esim. demo)"))
        val savedServerUrlPref = (prefs.getString("server_url", "") ?: "").trim()
        val savedOrgPref = (prefs.getString("org_raw_input", "") ?: "").trim()
            .ifEmpty { savedServerUrlPref }
        val editOrg = EditText(context).apply {
            hint = "demo"
            setText(savedOrgPref)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
            isSingleLine = true
            styleEditText(this)
        }
        authCard.addView(editOrg)

        authCard.addView(createLabel(if (en) "Username" else "Käyttäjätunnus"))
        val editUser = EditText(context).apply {
            hint = if (en) "Username" else "Käyttäjätunnus"
            setText("")
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            isSingleLine = true
            styleEditText(this)
        }
        authCard.addView(editUser)

        var asyncInitCompleted = false
        var initialUser = ""
        var existingPassword = ""
        var wasBlockedOnOpen = false

        authCard.addView(createLabel(if (en) "Password" else "Salasana"))
        val editPass = EditText(context).apply {
            hint = if (en) "Password" else "Salasana"
            setText("")
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            transformationMethod = PasswordTransformationMethod.getInstance()
            isSingleLine = true
            styleEditText(this)
        }
        authCard.addView(editPass)

        val tvTestStatus = TextView(context).apply {
            text = ""
            setTextColor(mutedTextColor)
            textSize = 13f
            setPadding(0, dp(8), 0, dp(2))
        }

        val btnTestCredentials = Button(context).apply {
            text = if (en) "Test connection and credentials" else "Testaa yhteys ja tunnukset"
            styleButton(this, themeInfoBg, themeInfoBd, themeInfoFg)
            setOnClickListener {
                val normalizedUrl = UrlNormalizer.normalizeOrgUrl(editOrg.text.toString())
                val user = editUser.text.toString().trim()
                val typedPass = editPass.text.toString()
                val pass = if (typedPass.isNotEmpty()) typedPass else existingPassword

                if (normalizedUrl.isEmpty()) {
                    tvTestStatus.setTextColor(negTextColor)
                    tvTestStatus.text = if (en) "Error: Enter organization ID." else "Virhe: Syötä organisaatiotunnus."
                    return@setOnClickListener
                }
                if (user.isEmpty() || pass.isEmpty()) {
                    tvTestStatus.setTextColor(negTextColor)
                    tvTestStatus.text = if (en) "Error: Enter username and password." else "Virhe: Syötä käyttäjätunnus ja salasana."
                    return@setOnClickListener
                }
                if (DemoModeHelper.isDemoCredentials(editOrg.text.toString(), user, pass)) {
                    tvTestStatus.setTextColor(posTextColor)
                    tvTestStatus.text = if (en) {
                        "Demo mode recognized! Save settings to enable demo mode."
                    } else {
                        "Demotila tunnistettu! Tallenna asetukset ottaaksesi demotilan käyttöön."
                    }
                    return@setOnClickListener
                }

                isEnabled = false
                tvTestStatus.setTextColor(accentColor)
                tvTestStatus.text = if (en) "Testing address $normalizedUrl..." else "Testataan osoitetta $normalizedUrl..."

                testCredentialsJob?.cancel()
                testCredentialsJob = testCredentialsAsync(normalizedUrl, user, pass) { success, message ->
                    if (isDialogDismissed) return@testCredentialsAsync
                    isEnabled = true
                    tvTestStatus.setTextColor(if (success) posTextColor else negTextColor)
                    tvTestStatus.text = message
                }
            }
        }
        authCard.addView(btnTestCredentials)
        authCard.addView(tvTestStatus)
        authCard.addView(TextView(context).apply {
            text = if (en) {
                "Credentials are stored only on your device and sent solely to the Numeron address you enter. They are never shared with third parties or external servers."
            } else {
                "Tunnukset tallennetaan vain laitteellesi ja välitetään ainoastaan antamaasi Numeron-osoitteeseen. Niitä ei tallenneta tai jaeta ulkopuolisille palvelimille."
            }
            textSize = 11f
            setTextColor(mutedTextColor)
            setPadding(0, dp(8), 0, dp(4))
        })
        authCard.addView(TextView(context).apply {
            text = if (en) "Read privacy policy →" else "Lue tietoturvaseloste →"
            textSize = 12.5f
            setTypeface(null, Typeface.BOLD)
            setTextColor(accentColor)
            paintFlags = paintFlags or Paint.UNDERLINE_TEXT_FLAG
            setPadding(0, dp(4), 0, dp(2))
            setOnClickListener { openPrivacyPolicy() }
        })

        fun wipeLocalAppData(appCtx: Context) {
            SecureCredentialManager.clearCredentials(appCtx)
            SessionCookieStore.clear(appCtx)
            PeriodBalanceManager.clearAllBaselines(appCtx)
            CalendarChangeTracker.clearChanges(appCtx)
            ShiftReminderReceiver.cancelActiveStampNotifications(appCtx)
            appCtx.cacheDir?.listFiles()?.forEach { f ->
                if (f.isFile && (f.name.endsWith(".json") || f.name.endsWith(".tmp"))) {
                    try { f.delete() } catch (_: Exception) {}
                }
            }
            java.io.File(appCtx.cacheDir, "shared_schedules").listFiles()?.forEach { f ->
                try { f.delete() } catch (_: Exception) {}
            }
            appCtx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .clear()
                .apply()
            ShiftWidgetProvider.updateAllWidgets(appCtx)
            QuickStampTileService.requestTileUpdate(appCtx)
        }

        val btnDeleteAllData = Button(context).apply {
            text = if (en) "Delete all my data from the app" else "Poista kaikki tietoni sovelluksesta"
            styleButton(this, themeNegBg, themeNegBd, themeNegFg)
            setOnClickListener {
                UiStyleHelper.performTickHaptic(it)
                openConfirmSheetFn?.invoke(
                    if (en) "Delete all app data?" else "Poistetaanko kaikki tiedot?",
                    if (en) {
                        "This deletes saved credentials, session cookies, organization settings, period balance history, and local caches from the app."
                    } else {
                        "Tämä poistaa sovelluksesta tallennetut tunnukset, istuntotiedot, organisaatioasetukset, jaksojen saldohistorian ja paikalliset välimuistit."
                    },
                    if (en) "Delete all data" else "Poista kaikki",
                    if (en) "Cancel" else "Peruuta",
                    true,
                    {
                        val appCtx = context.applicationContext
                        val targetCalId = CalendarSyncHelper.getTargetCalendarId(appCtx)
                        CoroutineScope(Dispatchers.IO).launch {
                            wipeLocalAppData(appCtx)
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
                                            CoroutineScope(Dispatchers.IO).launch {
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
                    },
                    {}
                )
            }
        }
        authCard.addView(
            btnDeleteAllData,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(10)
            }
        )

        val statusCard = createSectionCard(secConn, if (en) "Status and schedules" else "Tila ja aikataulut")
        val lastSyncMs = prefs.getLong("last_calendar_sync_ms", 0L)

        addStatusRow(
            statusCard,
            if (en) "Shifts and calendar checked" else "Työvuorot ja kalenteri tarkistettu",
            formatTimestamp(lastSyncMs, if (en) "Not checked yet" else "Ei vielä tarkistettu", en)
        )
        val (nextSyncValueTv, _) = addStatusRow(
            statusCard,
            if (en) "Next automatic check" else "Seuraava automaattinen tarkistus",
            if (!anyBackgroundEnabled) {
                if (en) "Disabled" else "Pois käytöstä"
            } else {
                formatTimestamp(
                    prefs.getLong("next_calendar_sync_ms", 0L),
                    if (en) "Weekdays at 10:15–11:00 and 14:30–15:00" else "Arkisin klo 10:15–11:00 ja 14:30–15:00",
                    en
                )
            }
        )
        if (anyBackgroundEnabled) {
            try {
                val future = WorkManager.getInstance(context).getWorkInfosForUniqueWork("NumeronVuorovahtiSync")
                future.addListener({
                    if (isDialogDismissed) return@addListener
                    try {
                        val infos = future.get()
                        val nextRun = infos.firstOrNull { !it.state.isFinished }?.nextScheduleTimeMillis ?: 0L
                        if (nextRun > System.currentTimeMillis() && nextRun < Long.MAX_VALUE) {
                            nextSyncValueTv.text = formatTimestamp(
                                nextRun,
                                if (en) "Weekdays at 10:15–11:00 and 14:30–15:00" else "Arkisin klo 10:15–11:00 ja 14:30–15:00",
                                en
                            )
                        }
                    } catch (_: Exception) {
                    }
                }, ContextCompat.getMainExecutor(context))
            } catch (_: Exception) {
            }
        }
        val powerManager = context.getSystemService(Context.POWER_SERVICE) as PowerManager
        val (batteryOptValueTv, batteryOptSubTv) = addStatusRow(
            statusCard,
            if (en) "Battery optimization" else "Akun virransäästörajoitukset",
            "",
            ""
        )
        statusCard.getChildAt(statusCard.childCount - 1).setOnClickListener { openBatteryOptimizationSettings() }

        // =====================================================================
        // OSIO 2: KALENTERI & ULKOASU (secCal)
        // =====================================================================
        val calCard = createSectionCard(secCal, if (en) "Calendar sync" else "Kalenterisynkronointi")

        val calDetailsContainer = createCollapsibleContainer(initialSyncCalendar)

        val switchSyncCalendar = createToggleRow(
            parent = calCard,
            title = if (en) "Sync shifts to Google Calendar" else "Synkronoi työvuorot Google-kalenteriin",
            subtitle = if (en) "Automatically export work shifts and vacations to the selected calendar" else "Vie työvuorot ja lomat valittuun kalenteriin automaattisesti",
            initialChecked = initialSyncCalendar
        ) { enabled ->
            animateCollapsibleSection(calDetailsContainer, enabled)
        }

        calDetailsContainer.addView(createLabel(if (en) "Target calendar" else "Kohdekalenteri"))
        val spinnerCalendar = Spinner(context).apply { styleSpinner(this) }
        spinnerCalendar.adapter = createDarkAdapter(listOf(if (en) "Loading calendars…" else "Haetaan kalentereita…"))
        calDetailsContainer.addView(spinnerCalendar)

        calDetailsContainer.addView(createLabel(if (en) "Person tag for shared calendar (optional)" else "Henkilötunniste yhteiskalenteriin (valinnainen)"))
        val editUserTag = EditText(context).apply {
            hint = if (en) "Leave empty for personal calendar" else "Jätä tyhjäksi omassa kalenterissa"
            setText(prefs.getString("calendar_user_tag", ""))
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_WORDS
            isSingleLine = true
            styleEditText(this)
        }
        calDetailsContainer.addView(editUserTag)
        calCard.addView(calDetailsContainer)

        val calActionsCard = createSectionCard(secCal, if (en) "Calendar actions" else "Kalenteritoiminnot")
        val btnSync = Button(context).apply {
            text = if (en) "Fetch and update shifts now" else "Hae ja päivitä työvuorot nyt"
            styleButton(this, "#1982C4", "#38BDF8", "#FFFFFF")
        }
        calActionsCard.addView(btnSync)

        val btnChanges = Button(context).apply {
            text = if (en) "Manage calendar changes" else "Hallitse kalenterimuutoksia"
            styleButton(this, themeBtnHex, themeBorderHex, themeTextPrimary)
        }
        calActionsCard.addView(btnChanges)

        // Väripallovalitsimet (näkyvät aina, koska värit vaikuttavat myös natiivikalenteriin ja widgettiin!)
        val colorsCard = createSectionCard(secCal, if (en) "Shift colors & style" else "Vuorovärit ja tyyli")
        val localizedColors = SHIFT_COLOR_CHOICES.map { it.copy(isEnglish = en) }

        var selectedMorningRgb = prefs.getInt("color_morning_rgb", DEFAULT_MORNING_RGB)
        var selectedEveningRgb = prefs.getInt("color_evening_rgb", DEFAULT_EVENING_RGB)
        var selectedNightRgb = prefs.getInt("color_night_rgb", DEFAULT_NIGHT_RGB)

        val dotActiveStrokeColor = if (isLight) Color.parseColor("#0F172A") else Color.WHITE
        val dotIdleStrokeColor = Color.parseColor(if (isLight) "#330F172A" else "#33FFFFFF")

        fun addColorDotPicker(
            parent: LinearLayout,
            titlePrefix: String,
            initialRgb: Int,
            onPicked: (Int) -> Unit
        ) {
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
            parent.addView(hScroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }

        addColorDotPicker(colorsCard, if (en) "Morning shift" else "Aamuvuoro", selectedMorningRgb) { selectedMorningRgb = it }
        addColorDotPicker(colorsCard, if (en) "Evening shift" else "Iltavuoro", selectedEveningRgb) { selectedEveningRgb = it }
        addColorDotPicker(colorsCard, if (en) "Night shift" else "Yövuoro", selectedNightRgb) { selectedNightRgb = it }

        val initialTintedShifts = prefs.getBoolean(UiStyleHelper.PREF_TINTED_SHIFTS, false)
        val switchTintedShifts = createToggleRow(
            parent = colorsCard,
            title = if (en) "Soft tinted shift badges" else "Pehmeä vuoropalkkien tyyli (Tinted)",
            subtitle = if (en) "Translucent shift pills with an accent bar" else "Läpikuultavat vuoropalkit korostusreunalla",
            initialChecked = initialTintedShifts
        )

        val displayCard = createSectionCard(secCal, if (en) "Periods, balance & highlights" else "Jaksot, saldo ja korostukset")

        val initialShowShiftPeriods = prefs.getBoolean("show_shift_periods", true)
        val periodDetailsContainer = createCollapsibleContainer(initialShowShiftPeriods)

        val switchShowShiftPeriods = createToggleRow(
            parent = displayCard,
            title = if (en) "Show 3-week shift periods" else "Näytä 3 viikon työvuorolistajaksot",
            subtitle = if (en) "Marks 3-week schedule boundaries in the Shifts calendar" else "Näyttää 3 viikon työvuorolistojen rajat Vuorot-kalenterissa",
            initialChecked = initialShowShiftPeriods
        ) { enabled ->
            animateCollapsibleSection(periodDetailsContainer, enabled)
        }

        displayCard.addView(periodDetailsContainer)

        val initialPeriodBalance = prefs.getBoolean(PeriodBalanceManager.PREF_ENABLED, true)
        val switchPeriodBalance = createToggleRow(
            parent = displayCard,
            title = if (en) "Track 3-week period hour balance" else "Seuraa työvuorolistan tuntisaldoa",
            subtitle = if (en) {
                "Compares worked hours against the published schedule. Automatic tracking starts from the next new schedule."
            } else {
                "Vertaa toteutuneita tunteja julkaistuun listaan. Automaattinen seuranta alkaa seuraavasta uudesta listasta."
            },
            initialChecked = initialPeriodBalance
        )

        val initialShowHolidays = prefs.getBoolean("show_finnish_holidays", true)
        val switchShowHolidays = createToggleRow(
            parent = displayCard,
            title = if (en) "Show Finnish public holidays" else "Näytä Suomen arkipyhät kalenterissa",
            subtitle = if (en) "Highlights national holidays in red on the Shifts calendar" else "Korostaa arkipyhät punaisella Vuorot-kalenterissa",
            initialChecked = initialShowHolidays
        )

        val initialShortRest = prefs.getBoolean("show_short_rest_warning", true)
        val switchShortRest = createToggleRow(
            parent = displayCard,
            title = if (en) "Short rest warning (< 11 h)" else "Varoita lyhyestä lepoajasta (< 11 h)",
            subtitle = if (en) "Marks days where rest between consecutive shifts is under 11 hours" else "Näyttää varoitusmerkin, jos peräkkäisten vuorojen väli on alle 11 tuntia",
            initialChecked = initialShortRest
        )

        val initialHighlightOther = prefs.getBoolean("highlight_other_location_shifts", true)
        val otherDetailsContainer = createCollapsibleContainer(initialHighlightOther)
        val switchHighlightOther = createToggleRow(
            parent = displayCard,
            title = if (en) "Highlight shifts at other locations" else "Korosta vuorot muualla",
            subtitle = if (en) {
                "Highlights shifts outside your main unit in the calendar and list"
            } else {
                "Korostaa muut kuin kotiosaston työvuorot kalenterissa ja listassa"
            },
            initialChecked = initialHighlightOther
        ) { enabled ->
            animateCollapsibleSection(otherDetailsContainer, enabled)
        }
        otherDetailsContainer.addView(
            createLabel(if (en) "Home unit / ward (separate multiple with ,)" else "Kotiosasto tai kustannuspaikka (useampi pilkulla erotettuna)")
        )
        val editHomeUnit = EditText(context).apply {
            hint = if (en) "e.g. E-ward, 2576" else "esim. K-talo, 2576"
            setText(prefs.getString("home_unit_name", ""))
            inputType = InputType.TYPE_CLASS_TEXT
            isSingleLine = true
            styleEditText(this)
        }
        otherDetailsContainer.addView(editHomeUnit)
        displayCard.addView(otherDetailsContainer)

        // =====================================================================
        // OSIO 3: ILMOITUKSET & TOIMINNOT (secNotif)
        // =====================================================================
        val actionCard = createSectionCard(secNotif, if (en) "Reminders and notifications" else "Muistutukset ja ilmoitukset")

        val reminderDetailsContainer = createCollapsibleContainer(initialShiftReminders)

        val switchShiftReminders = createToggleRow(
            parent = actionCard,
            title = if (en) "Shift stamp reminders" else "Työvuorojen leimausmuistutukset",
            subtitle = if (en) "Notification before shift start and end with quick-stamp action" else "Ilmoitus ennen vuoron alkua ja loppua pikaleimauspainikkeella",
            initialChecked = initialShiftReminders
        ) { enabled ->
            animateCollapsibleSection(reminderDetailsContainer, enabled)
        }

        reminderDetailsContainer.addView(createLabel(if (en) "Reminder before shift (min)" else "Muistutus ennen vuoroa (min)"))
        val editReminder = EditText(context).apply {
            setText(prefs.getInt("reminder_minutes", 30).toString())
            inputType = InputType.TYPE_CLASS_NUMBER
            isSingleLine = true
            styleEditText(this)
            UiStyleHelper.applyTabularNums(this)
        }
        reminderDetailsContainer.addView(editReminder)

        val switchLivePill = if (Build.VERSION.SDK_INT >= 36) {
            createToggleRow(
                parent = reminderDetailsContainer,
                title = if (en) "Status bar countdown pill" else "Yläpalkin lähtölaskentapilleri",
                subtitle = if (en) "Shows live countdown to shift start/end in Android 16 Live Alerts" else "Näyttää vuoron lähtölaskennan yläpalkin Live-pillerinä (Android 16+)",
                initialChecked = ShiftReminderReceiver.isLivePillEnabled(context)
            )
        } else {
            null
        }
        actionCard.addView(reminderDetailsContainer)

        val initialGuardEnabled = prefs.getBoolean("forgotten_stamp_guard_enabled", true)
        val guardDetailsContainer = createCollapsibleContainer(initialGuardEnabled)
        val switchForgottenGuard = createToggleRow(
            parent = actionCard,
            title = if (en) "Forgot-to-stamp safety check" else "Unohditko leimata? -turvavahti",
            subtitle = if (en) "Checks stamp status after shift start/end and alerts if a stamp is missing" else "Tarkistaa leimaustilan vuoron alun/lopun jälkeen ja muistuttaa jos leimaus puuttuu",
            initialChecked = initialGuardEnabled
        ) { enabled ->
            animateCollapsibleSection(guardDetailsContainer, enabled)
        }
        guardDetailsContainer.addView(
            createLabel(if (en) "Safety check delay after shift start/end (min)" else "Tarkistusviive vuoron alun/lopun jälkeen (min)")
        )
        val editGuardMinutes = EditText(context).apply {
            setText(prefs.getInt("forgotten_stamp_guard_minutes", 15).toString())
            inputType = InputType.TYPE_CLASS_NUMBER
            isSingleLine = true
            styleEditText(this)
            UiStyleHelper.applyTabularNums(this)
        }
        guardDetailsContainer.addView(editGuardMinutes)
        actionCard.addView(guardDetailsContainer)

        val switchTrackRequests = createToggleRow(
            parent = actionCard,
            title = if (en) "Notify about processed requests" else "Ilmoita käsitellyistä toiveista",
            subtitle = if (en) "Sends a notification when your shift or leave request is approved or rejected" else "Lähettää ilmoituksen, kun työvuoro- tai lomatoiveesi hyväksytään tai hylätään",
            initialChecked = initialTrackRequests
        )

        val btnTestNotif = Button(context).apply {
            text = if (en) "Send test notification" else "Lähetä testi-ilmoitus"
            styleButton(this, themeBtnHex, themeBorderHex, themeTextPrimary)
        }
        actionCard.addView(btnTestNotif)

        val btnTestQuickStamp = Button(context).apply {
            text = if (en) "Test quick stamp window" else "Testaa pikaleimausikkunaa"
            styleButton(this, themeInfoBg, themeInfoBd, themeInfoFg)
        }
        actionCard.addView(btnTestQuickStamp)

        val notifStatusCard = createSectionCard(secNotif, if (en) "Notification status & permissions" else "Ilmoitusten tila ja luvat")
        val lastNotifMs = prefs.getLong("last_reminder_sent_ms", 0L)
        val lastNotifLabel = prefs.getString("last_reminder_sent_label", "") ?: ""
        val nextNotifMs = prefs.getLong("next_reminder_ms", 0L)
        val nextNotifLabel = prefs.getString("next_reminder_label", "") ?: ""

        addStatusRow(
            notifStatusCard,
            if (en) "Last stamp reminder sent" else "Edellinen leimausmuistutus lähetetty",
            formatTimestamp(lastNotifMs, if (en) "Not sent yet" else "Ei vielä lähetetty", en),
            if (lastNotifMs > 0L) lastNotifLabel else null
        )
        addStatusRow(
            notifStatusCard,
            if (en) "Next stamp reminder scheduled" else "Seuraava leimausmuistutus lähetetään",
            when {
                !initialShiftReminders -> if (en) "Stamp reminders disabled" else "Leimausmuistutukset pois käytöstä"
                nextNotifMs > System.currentTimeMillis() -> formatTimestamp(nextNotifMs, "", en)
                else -> if (en) "No upcoming scheduled alarms" else "Ei tulevia ajoitettuja hälytyksiä"
            },
            if (initialShiftReminders && nextNotifMs > System.currentTimeMillis()) nextNotifLabel else null
        )

        val (exactAlarmValueTv, exactAlarmSubTv) = addStatusRow(
            notifStatusCard,
            if (en) "Exact alarms" else "Tarkat leimaushälytykset",
            "",
            ""
        )
        notifStatusCard.getChildAt(notifStatusCard.childCount - 1).setOnClickListener { openExactAlarmSettings() }

        val (notifPermValueTv, notifPermSubTv) = addStatusRow(
            notifStatusCard,
            if (en) "Notification permission" else "Ilmoitusten tila",
            "",
            ""
        )
        notifStatusCard.getChildAt(notifStatusCard.childCount - 1).setOnClickListener { openNotificationSettings() }

        val livePillStatusPair = if (Build.VERSION.SDK_INT >= 36) {
            addStatusRow(
                notifStatusCard,
                if (en) "Live Updates pill (status bar)" else "Yläpalkin Live-ilmoitukset",
                "",
                ""
            ).also {
                notifStatusCard.getChildAt(notifStatusCard.childCount - 1).setOnClickListener { openLiveUpdatesSettings() }
            }
        } else {
            null
        }

        // =====================================================================
        // OSIO 4: TIETOJA & TUKI (secAbout)
        // =====================================================================
        val supportCard = createSectionCard(secAbout, if (en) "Support app development" else "Tue sovelluksen kehitystä")
        supportCard.addView(TextView(context).apply {
            text = if (en) {
                "Vuorovahti is a free, independent hobby project. All features are always available to everyone. If you wish, you can support development with a voluntary one-time tip:"
            } else {
                "Vuorovahti on maksuton ja itsenäinen harrastusprojekti. Kaikki ominaisuudet ovat aina kaikkien käytössä. Halutessasi voit tukea kehitystä vapaaehtoisella kertamaksulla:"
            }
            textSize = 12.5f
            setTextColor(secondaryTextColor)
            setPadding(0, 0, 0, dp(8))
        })

        val tvSupportStatus = TextView(context).apply {
            text = if (en) "Fetching support options from Google Play..." else "Haetaan tukivaihtoehtoja Google Playsta..."
            textSize = 12f
            setTextColor(mutedTextColor)
            setPadding(0, dp(2), 0, dp(4))
        }
        supportCard.addView(tvSupportStatus)

        val tipButtonsContainer = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        supportCard.addView(tipButtonsContainer)

        lateinit var billingHelper: SupportBillingHelper

        val btnFallbackSupport = Button(context).apply {
            text = if (en) "☕ Buy the developer a coffee" else "☕ Tarjoa kehittäjälle kahvit"
            styleButton(this, themeInfoBg, themeInfoBd, themeInfoFg)
            setOnClickListener {
                tvSupportStatus.setTextColor(accentColor)
                tvSupportStatus.text = if (en) "Connecting to Google Play..." else "Yhdistetään Google Playhin..."
                billingHelper.startConnection()
            }
        }
        tipButtonsContainer.addView(btnFallbackSupport)

        billingHelper = SupportBillingHelper(
            context = context,
            onProductsLoaded = { products ->
                tvSupportStatus.setTextColor(mutedTextColor)
                tvSupportStatus.text = if (en) "Choose a one-time tip (Google Play):" else "Valitse sopiva kertatuki (Google Play):"
                tipButtonsContainer.removeAllViews()
                val icons = listOf("☕", "🥐", "🍲")
                products.forEachIndexed { index, product ->
                    val price = product.oneTimePurchaseOfferDetails?.formattedPrice ?: ""
                    val title = product.name.ifBlank { if (en) "Support development" else "Tue kehitystä" }
                    val icon = icons.getOrElse(index) { "☕" }
                    val btnTier = Button(context).apply {
                        text = if (price.isNotEmpty()) "$icon $title — $price" else "$icon $title"
                        styleButton(this, themeInfoBg, themeInfoBd, themeInfoFg)
                        setOnClickListener { billingHelper.launchPurchase(product) }
                    }
                    tipButtonsContainer.addView(btnTier)
                }
            },
            onStatusMessage = { msg, isSuccess ->
                tvSupportStatus.setTextColor(if (isSuccess) posTextColor else mutedTextColor)
                tvSupportStatus.text = msg
            }
        )
        billingHelper.startConnection()

        val aboutCard = createSectionCard(secAbout, if (en) "About and privacy" else "Tietoja ja tietoturva")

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

        val (_, versionSubTv) = addStatusRow(
            aboutCard,
            if (en) "App version" else "Sovelluksen versio",
            "v$installedVersionName ($installedVersionCode)",
            if (en) "Checking for updates..." else "Tarkistetaan päivityksiä..."
        )
        aboutCard.getChildAt(aboutCard.childCount - 1).setOnClickListener { openPlayStorePage() }

        val btnUpdateApp = Button(context).apply {
            text = if (en) "Update to latest version (Google Play)" else "Päivitä uusimpaan versioon (Google Play)"
            styleButton(this, "#D97706", "#FBBF24", "#FFFFFF")
            visibility = View.GONE
            setOnClickListener { openPlayStorePage() }
        }
        aboutCard.addView(btnUpdateApp)

        val btnPrivacyPolicy = Button(context).apply {
            text = if (en) "Privacy policy" else "Tietoturvaseloste"
            styleButton(this, themeBtnHex, themeBorderHex, themeAccent)
            setOnClickListener { openPrivacyPolicy() }
        }
        aboutCard.addView(btnPrivacyPolicy)

        aboutCard.addView(TextView(context).apply {
            text = if (en) {
                "This is an independent, unofficial third-party client application. Numeron vuorovahti is not affiliated with Visma, Numeron, or any other entity."
            } else {
                "Tämä on itsenäinen, epävirallinen kolmannen osapuolen asiakassovellus. Numeron vuorovahti ei ole millään tavalla sidoksissa Vismaan, Numeroniin tai muihin mahdollisiin tahoihin."
            }
            textSize = 11f
            setTextColor(mutedTextColor)
            setPadding(0, dp(10), 0, dp(2))
        })

        // === ALAPALKKI ===
        val bottomDivider = View(context).apply {
            setBackgroundColor(borderColor)
        }
        rootContainer.addView(bottomDivider, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 1))

        val footerBar = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.END
            setBackgroundColor(cardColor)
            setPadding(dp(16), dp(10), dp(16), dp(12))
        }

        val btnCancel = Button(context).apply {
            text = if (en) "Cancel" else "Peruuta"
            background = UiStyleHelper.rippleHairlineBg(context, themeBtnHex, 12f)
            setTextColor(secondaryTextColor)
            isAllCaps = false
            textSize = 14f
            setPadding(dp(18), dp(10), dp(18), dp(10))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                marginEnd = dp(10)
            }
        }

        val btnSave = Button(context).apply {
            text = if (en) "Save" else "Tallenna"
            background = UiStyleHelper.rippleGradientRoundedBg(context, "#2090D8", "#1675B5", 12f)
            setTextColor(Color.WHITE)
            isAllCaps = false
            textSize = 14f
            setTypeface(null, Typeface.BOLD)
            setPadding(dp(26), dp(10), dp(26), dp(10))
            UiStyleHelper.attachPressScale(this)
        }

        footerBar.addView(btnCancel)
        footerBar.addView(btnSave)
        rootContainer.addView(footerBar)

        // Kokoruudun dialogi
        val dialog = Dialog(context)
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
        dialog.setContentView(rootContainer)
        dialog.window?.apply {
            setBackgroundDrawable(ColorDrawable(bgColor))
            setLayout(WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT)
            @Suppress("DEPRECATION")
            run {
                statusBarColor = cardColor
                navigationBarColor = cardColor
                setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
            }
            WindowInsetsControllerCompat(this, decorView).apply {
                isAppearanceLightStatusBars = isLight
                isAppearanceLightNavigationBars = isLight
            }
        }
        dialogRef = dialog

        autoPersistCurrentTab = { prevTabIdx ->
            val editor = prefs.edit()
            var tabChanged = false
            when (prevTabIdx) {
                0 -> {
                    val curMode = UiStyleHelper.getThemeMode(context)
                    if (selectedThemeMode != curMode) {
                        editor
                            .putString(UiStyleHelper.PREF_THEME_MODE, selectedThemeMode)
                            .putBoolean("amoled_black_theme", selectedThemeMode == UiStyleHelper.THEME_AMOLED)
                        tabChanged = true
                    }
                }
                1 -> {
                    // sync_calendar_enabled tallennetaan Tallenna-napilla, jotta synkronoinnin
                    // poisto-/käynnistysdialogit eivät ohitu välilehteä vaihdettaessa.
                    val newUserTag = editUserTag.text.toString().trim()
                    val newHomeUnit = editHomeUnit.text.toString().trim()
                    if (newUserTag != prefs.getString("calendar_user_tag", "").orEmpty()) {
                        editor.putString("calendar_user_tag", newUserTag)
                        tabChanged = true
                    }
                    if (selectedMorningRgb != prefs.getInt("color_morning_rgb", DEFAULT_MORNING_RGB)) {
                        editor.putInt("color_morning_rgb", selectedMorningRgb)
                        tabChanged = true
                    }
                    if (selectedEveningRgb != prefs.getInt("color_evening_rgb", DEFAULT_EVENING_RGB)) {
                        editor.putInt("color_evening_rgb", selectedEveningRgb)
                        tabChanged = true
                    }
                    if (selectedNightRgb != prefs.getInt("color_night_rgb", DEFAULT_NIGHT_RGB)) {
                        editor.putInt("color_night_rgb", selectedNightRgb)
                        tabChanged = true
                    }
                    if (switchTintedShifts.isChecked != prefs.getBoolean(UiStyleHelper.PREF_TINTED_SHIFTS, false)) {
                        editor.putBoolean(UiStyleHelper.PREF_TINTED_SHIFTS, switchTintedShifts.isChecked)
                        tabChanged = true
                    }
                    if (switchShowShiftPeriods.isChecked != prefs.getBoolean("show_shift_periods", true)) {
                        editor.putBoolean("show_shift_periods", switchShowShiftPeriods.isChecked)
                        tabChanged = true
                    }
                    if (switchPeriodBalance.isChecked != prefs.getBoolean(PeriodBalanceManager.PREF_ENABLED, true)) {
                        editor.putBoolean(PeriodBalanceManager.PREF_ENABLED, switchPeriodBalance.isChecked)
                        tabChanged = true
                    }
                    if (switchShowHolidays.isChecked != prefs.getBoolean("show_finnish_holidays", true)) {
                        editor.putBoolean("show_finnish_holidays", switchShowHolidays.isChecked)
                        tabChanged = true
                    }
                    if (switchShortRest.isChecked != prefs.getBoolean("show_short_rest_warning", true)) {
                        editor.putBoolean("show_short_rest_warning", switchShortRest.isChecked)
                        tabChanged = true
                    }
                    if (switchHighlightOther.isChecked != prefs.getBoolean("highlight_other_location_shifts", true)) {
                        editor.putBoolean("highlight_other_location_shifts", switchHighlightOther.isChecked)
                        tabChanged = true
                    }
                    if (newHomeUnit != prefs.getString("home_unit_name", "").orEmpty()) {
                        editor.putString("home_unit_name", newHomeUnit)
                        tabChanged = true
                    }
                    val selCal = if (asyncInitCompleted) spinnerCalendar.selectedItem as? CalendarOption else null
                    if (selCal != null && selCal.id != prefs.getLong("calendar_id", -1L)) {
                        editor.putLong("calendar_id", selCal.id)
                        tabChanged = true
                    }
                }
                2 -> {
                    val remMins = (editReminder.text.toString().toIntOrNull() ?: 30).coerceIn(1, 240)
                    val grdMins = (editGuardMinutes.text.toString().toIntOrNull() ?: 15).coerceIn(5, 60)
                    if (switchShiftReminders.isChecked != prefs.getBoolean("shift_reminders_enabled", true)) {
                        editor.putBoolean("shift_reminders_enabled", switchShiftReminders.isChecked)
                        tabChanged = true
                    }
                    if (remMins != prefs.getInt("reminder_minutes", 30)) {
                        editor.putInt("reminder_minutes", remMins)
                        tabChanged = true
                    }
                    if (switchForgottenGuard.isChecked != prefs.getBoolean("forgotten_stamp_guard_enabled", true)) {
                        editor.putBoolean("forgotten_stamp_guard_enabled", switchForgottenGuard.isChecked)
                        tabChanged = true
                    }
                    if (grdMins != prefs.getInt("forgotten_stamp_guard_minutes", 15)) {
                        editor.putInt("forgotten_stamp_guard_minutes", grdMins)
                        tabChanged = true
                    }
                    if (switchTrackRequests.isChecked != prefs.getBoolean("track_requests", true)) {
                        editor.putBoolean("track_requests", switchTrackRequests.isChecked)
                        tabChanged = true
                    }
                    if (switchLivePill != null && switchLivePill.isChecked != ShiftReminderReceiver.isLivePillEnabled(context)) {
                        editor.putBoolean(ShiftReminderReceiver.PREF_LIVE_PILL_ENABLED, switchLivePill.isChecked)
                        tabChanged = true
                    }
                }
            }
            if (tabChanged) {
                editor.apply()
                didAutoPersistOnTabSwitch = true
            }
        }

        selectSettingsTab(0, slideDirection = 0, animatePill = false)

        // Ladataan raskas I/O taustasäikeessä (kalenterit, salatut tunnukset, estotila, muutosten määrä)
        val asyncInitJob = CoroutineScope(Dispatchers.Main).launch {
            val loadedData = withContext(Dispatchers.IO) {
                val cals = getAvailableCalendars(context)
                val u = SecureCredentialManager.getUsername(context) ?: ""
                val p = SecureCredentialManager.getPassword(context) ?: ""
                val blocked = !isDemoActive && BackgroundAuthHelper.isCredentialBlocked(context)
                val changesCount = CalendarChangeTracker.getLastChanges(context).size
                arrayOf<Any>(cals, u, p, blocked, changesCount)
            }
            if (isDialogDismissed) return@launch

            @Suppress("UNCHECKED_CAST")
            val cals = loadedData[0] as List<CalendarOption>
            val u = loadedData[1] as String
            initialUser = u
            existingPassword = loadedData[2] as String
            wasBlockedOnOpen = loadedData[3] as Boolean
            val pendingChangesCount = loadedData[4] as Int
            asyncInitCompleted = true

            if (editUser.text.isNullOrEmpty() && u.isNotEmpty()) {
                editUser.setText(u)
            }
            if (existingPassword.isNotEmpty()) {
                editPass.hint = if (en) "•••••••• (saved – type new to change)" else "•••••••• (tallennettu – kirjoita uusi vaihtaaksesi)"
            }
            if (wasBlockedOnOpen) {
                tvTestStatus.setTextColor(negTextColor)
                tvTestStatus.text = if (en) {
                    "Automatic login paused after a rejected password. Please verify your credentials and save."
                } else {
                    "Automaattinen kirjautuminen pysäytettiin virheellisen tunnuksen tai salasanan vuoksi. Tarkista tiedot ja tallenna."
                }
            }
            if (cals.isNotEmpty()) {
                spinnerCalendar.adapter = createDarkAdapter(cals)
                val savedCalId = prefs.getLong("calendar_id", -1L)
                val idx = cals.indexOfFirst { it.id == savedCalId }
                spinnerCalendar.setSelection(if (idx >= 0) idx else 0)
            } else {
                val hasCalPerm = ContextCompat.checkSelfPermission(context, Manifest.permission.READ_CALENDAR) == PackageManager.PERMISSION_GRANTED
                val emptyLabel = if (hasCalPerm) {
                    if (en) "No writable calendars" else "Ei kirjoitettavia kalentereita"
                } else {
                    if (en) "Calendar permission requested on save" else "Kalenterilupa pyydetään tallennettaessa"
                }
                spinnerCalendar.adapter = createDarkAdapter(listOf(emptyLabel))
            }
            val baseLabel = if (en) "Manage calendar changes" else "Hallitse kalenterimuutoksia"
            btnChanges.text = if (pendingChangesCount > 0) "$baseLabel ($pendingChangesCount)" else baseLabel
        }

        fun checkForAppUpdate() {
            try {
                val appUpdateManager = AppUpdateManagerFactory.create(context.applicationContext)
                appUpdateManager.appUpdateInfo
                    .addOnSuccessListener { info ->
                        val act = context as? Activity
                        if (isDialogDismissed || (act != null && (act.isFinishing || act.isDestroyed))) return@addOnSuccessListener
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
                        if (isDialogDismissed || (act != null && (act.isFinishing || act.isDestroyed))) return@addOnFailureListener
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
        openConfirmSheetFn = { h, m, posL, negL, danger, onPos, onNeg ->
            showConfirmSheet(h, m, posL, negL, danger, onPos, onNeg)
        }

        btnSync.setOnClickListener {
            dialog.dismiss()
            onManualSync()
        }
        btnChanges.setOnClickListener {
            dialog.dismiss()
            onManageChanges()
        }
        btnTestNotif.setOnClickListener {
            val testMins = (editReminder.text.toString().toIntOrNull()
                ?: prefs.getInt("reminder_minutes", 30)).coerceIn(1, 240)
            onTestNotification(testMins)
        }
        var nextPreviewIsEnding = true
        btnTestQuickStamp.setOnClickListener {
            UiStyleHelper.performTickHaptic(it)
            val previewIntent = Intent(context, QuickStampActivity::class.java).apply {
                putExtra("IS_TEST", true)
                putExtra("IS_PREVIEW_OVERLAY", true)
                putExtra("IS_ENDING", nextPreviewIsEnding)
            }
            nextPreviewIsEnding = !nextPreviewIsEnding
            if (context !is Activity) {
                previewIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(previewIntent)
        }
        btnCancel.setOnClickListener { dialog.dismiss() }

        btnSave.setOnClickListener {
            btnSave.isEnabled = false
            val rawOrg = editOrg.text.toString().trim()
            val normalizedUrl = UrlNormalizer.normalizeOrgUrl(rawOrg)
            val selectedCal = spinnerCalendar.selectedItem as? CalendarOption
            val userTag = editUserTag.text.toString().trim()
            val reminderMins = (editReminder.text.toString().toIntOrNull() ?: 30).coerceIn(1, 240)

            val typedUser = editUser.text.toString().trim()
            val typedPass = editPass.text.toString()

            // Suojaa tilanne, jossa käyttäjä painaa Tallenna ennen asyncInitJob:n valmistumista
            val effectiveInitialUser = if (asyncInitCompleted) initialUser else SecureCredentialManager.getUsername(context).orEmpty()
            val effectiveExistingPass = if (asyncInitCompleted) existingPassword else SecureCredentialManager.getPassword(context).orEmpty()

            val savedUser = if (!asyncInitCompleted && typedUser.isEmpty()) effectiveInitialUser else typedUser
            val savedPass = when {
                savedUser.isEmpty() -> ""
                typedPass.isNotEmpty() -> typedPass
                else -> effectiveExistingPass
            }
            val newSyncCalendar = switchSyncCalendar.isChecked
            val newShiftReminders = switchShiftReminders.isChecked
            val newTrackRequests = switchTrackRequests.isChecked
            val newShowShiftPeriods = switchShowShiftPeriods.isChecked
            val newPeriodBalance = switchPeriodBalance.isChecked
            val newShowHolidays = switchShowHolidays.isChecked
            val newShortRest = switchShortRest.isChecked
            val newTintedShifts = switchTintedShifts.isChecked
            val newAmoledTheme = (selectedThemeMode == UiStyleHelper.THEME_AMOLED)
            val newGuardEnabled = switchForgottenGuard.isChecked
            val guardMins = (editGuardMinutes.text.toString().toIntOrNull() ?: 15).coerceIn(5, 60)
            val isDemo = savedUser.isEmpty() || savedPass.isEmpty() || rawOrg.isEmpty() ||
                UrlNormalizer.isDemoInput(rawOrg) ||
                DemoModeHelper.isDemoCredentials(rawOrg, savedUser, savedPass)

            val authChanged = (rawOrg != savedOrgPref) ||
                (normalizedUrl != savedServerUrlPref) ||
                (savedUser != effectiveInitialUser) ||
                (savedPass != effectiveExistingPass) ||
                (isDemo != isDemoActive) ||
                wasBlockedOnOpen

            if (isDemoActive && !isDemo) {
                DemoModeHelper.clearDemoDataOnExit(context)
            }
            if (authChanged) {
                SecureCredentialManager.saveCredentials(context, savedUser, savedPass)
                BackgroundAuthHelper.clearSessionCache(context)
            }

            prefs.edit()
                .putString("org_raw_input", rawOrg)
                .putString("server_url", normalizedUrl)
                .putBoolean("demo_mode", isDemo)
                .putBoolean("sync_calendar_enabled", newSyncCalendar)
                .putBoolean("shift_reminders_enabled", newShiftReminders)
                .putBoolean("track_requests", newTrackRequests)
                .putBoolean("show_shift_periods", newShowShiftPeriods)
                .putBoolean(PeriodBalanceManager.PREF_ENABLED, newPeriodBalance)
                .putBoolean("show_finnish_holidays", newShowHolidays)
                .putBoolean("show_short_rest_warning", newShortRest)
                .putBoolean("highlight_other_location_shifts", switchHighlightOther.isChecked)
                .putString("home_unit_name", editHomeUnit.text.toString().trim())
                .putBoolean(UiStyleHelper.PREF_TINTED_SHIFTS, newTintedShifts)
                .putString(UiStyleHelper.PREF_THEME_MODE, selectedThemeMode)
                .putBoolean("amoled_black_theme", newAmoledTheme)
                .putBoolean("forgotten_stamp_guard_enabled", newGuardEnabled)
                .putInt("forgotten_stamp_guard_minutes", guardMins)
                .putString("calendar_user_tag", userTag)
                .putInt("reminder_minutes", reminderMins)
                .putInt("color_morning_rgb", selectedMorningRgb)
                .putInt("color_evening_rgb", selectedEveningRgb)
                .putInt("color_night_rgb", selectedNightRgb)
                .also { if (switchLivePill != null) it.putBoolean(ShiftReminderReceiver.PREF_LIVE_PILL_ENABLED, switchLivePill.isChecked) }
                .also { if (selectedCal != null) it.putLong("calendar_id", selectedCal.id) }
                .apply()

            val turnedOnSync = !initialSyncCalendar && newSyncCalendar
            val missingCacheForReminders = newShiftReminders && !CalendarSyncHelper.hasCachedShifts(context)
            val shouldTriggerSync = turnedOnSync || (!initialShiftReminders && missingCacheForReminders)

            fun finishSave(forceSync: Boolean = false) {
                savedExplicitly = true
                dialog.dismiss()
                onSaved()
                if ((shouldTriggerSync || forceSync) && !isDemo && savedUser.isNotEmpty() && savedPass.isNotEmpty() && normalizedUrl.isNotEmpty()) {
                    ShiftReminderReceiver.triggerImmediateSync(context)
                }
            }

            fun checkSyncDisableAndFinish() {
                if (initialSyncCalendar && !newSyncCalendar) {
                    val appCtx = context.applicationContext
                    CoroutineScope(Dispatchers.IO).launch {
                        val targetCalId = selectedCal?.id ?: CalendarSyncHelper.getTargetCalendarId(appCtx)
                        val futureCount = if (targetCalId != null) {
                            CalendarSyncHelper.countFutureSyncedEvents(appCtx, targetCalId)
                        } else {
                            0
                        }
                        withContext(Dispatchers.Main) {
                            val act = context as? Activity
                            if (isDialogDismissed || (act != null && (act.isFinishing || act.isDestroyed))) return@withContext
                            if (targetCalId != null && futureCount > 0) {
                                showConfirmSheet(
                                    header = if (en) "Delete calendar events?" else "Poistetaanko kalenterimerkinnät?",
                                    message = if (en) {
                                        "Calendar sync was disabled. Do you want to delete the upcoming events added by this app to Google Calendar ($futureCount events)?"
                                    } else {
                                        "Kalenterisynkronointi otettiin pois käytöstä. Haluatko poistaa sovelluksen Google-kalenteriin lisäämät tulevat merkinnät ($futureCount kpl)?"
                                    },
                                    positiveLabel = if (en) "Delete events" else "Poista merkinnät",
                                    negativeLabel = if (en) "Keep in calendar" else "Jätä kalenteriin",
                                    positiveDanger = true,
                                    onPositive = {
                                        CoroutineScope(Dispatchers.IO).launch {
                                            CalendarSyncHelper.deleteFutureSyncedEvents(appCtx, targetCalId)
                                            withContext(Dispatchers.Main) {
                                                val curAct = context as? Activity
                                                if (curAct == null || (!curAct.isFinishing && !curAct.isDestroyed)) {
                                                    finishSave(forceSync = missingCacheForReminders)
                                                }
                                            }
                                        }
                                    },
                                    onNegative = { finishSave() }
                                )
                            } else {
                                finishSave()
                            }
                        }
                    }
                } else {
                    finishSave()
                }
            }

                checkSyncDisableAndFinish()
        }

        fun refreshSystemPermissionStates() {
            val nowIgnoringBattery = powerManager.isIgnoringBatteryOptimizations(context.packageName)
            if (nowIgnoringBattery) {
                batteryOptValueTv.text = if (en) "Unrestricted (background sync active)" else "Ei rajoitettu (taustasynkronointi aktiivinen)"
                batteryOptValueTv.setTextColor(posTextColor)
                batteryOptSubTv.text = if (en) "App info → Battery usage" else "Sovelluksen tiedot → Akun käyttö"
                batteryOptSubTv.visibility = View.VISIBLE
            } else {
                batteryOptValueTv.text = if (en) "Optimized – tap to remove restriction" else "Optimoitu – napauta poistaaksesi rajoitus"
                batteryOptValueTv.setTextColor(primaryTextColor)
                batteryOptSubTv.text = if (en) "Open App info → Battery usage → Allow background / Unrestricted" else "Avaa Sovelluksen tiedot → Akun käyttö → Salli taustatoiminta / Ei rajoitettu"
                batteryOptSubTv.visibility = View.VISIBLE
            }

            val exactAllowed = CalendarSyncHelper.canScheduleExactAlarms(context)
            if (exactAllowed) {
                exactAlarmValueTv.text = if (en) "Allowed (on-time reminders)" else "Käytössä (ilmoitukset ajallaan)"
                exactAlarmValueTv.setTextColor(posTextColor)
                exactAlarmSubTv.text = if (en) "Tap to open alarm settings" else "Napauta avataksesi hälytysasetukset"
                exactAlarmSubTv.visibility = View.VISIBLE
            } else {
                exactAlarmValueTv.text = if (en) "Restricted – tap to allow exact alarms" else "Rajoitettu – napauta salliaksesi tarkat hälytykset"
                exactAlarmValueTv.setTextColor(warnIconColor)
                exactAlarmSubTv.text = if (en) "Prevents Android from delaying clock-in/out reminders" else "Estää Androidia viivästyttämästä leimausilmoituksia"
                exactAlarmSubTv.visibility = View.VISIBLE
            }

            val notifsAllowed = areAppNotificationsAllowed()
            if (notifsAllowed) {
                notifPermValueTv.text = if (en) "Enabled" else "Käytössä"
                notifPermValueTv.setTextColor(posTextColor)
                notifPermSubTv.text = if (en) "Tap to open notification settings" else "Napauta avataksesi ilmoitusasetukset"
                notifPermSubTv.visibility = View.VISIBLE
            } else {
                notifPermValueTv.text = if (en) "Blocked – tap to enable" else "Estetty – napauta ottaaksesi käyttöön"
                notifPermValueTv.setTextColor(negTextColor)
                notifPermSubTv.text = if (en) "Required for shift and calendar alerts" else "Vaaditaan leimaus- ja kalenteri-ilmoituksiin"
                notifPermSubTv.visibility = View.VISIBLE
            }

            if (livePillStatusPair != null) {
                val (liveValTv, liveSubTv) = livePillStatusPair
                val liveAllowed = ShiftReminderReceiver.canPostPromotedNotifications(context)
                if (liveAllowed) {
                    liveValTv.text = if (en) "Allowed (countdown pill active)" else "Käytössä (lähtölaskentapilleri)"
                    liveValTv.setTextColor(posTextColor)
                    liveSubTv.text = if (en) "Tap to open Live Updates settings" else "Napauta avataksesi Live-ilmoitusasetukset"
                    liveSubTv.visibility = View.VISIBLE
                } else {
                    liveValTv.text = if (en) "Disabled – tap to enable" else "Ei sallittu – napauta ottaaksesi käyttöön"
                    liveValTv.setTextColor(warnIconColor)
                    liveSubTv.text = if (en) "Shows shift countdown in the status bar pill" else "Näyttää vuoron lähtölaskennan yläpalkin pillerissä"
                    liveSubTv.visibility = View.VISIBLE
                }
            }
        }

        refreshSystemPermissionStates()

        var lastExactAllowed = CalendarSyncHelper.canScheduleExactAlarms(context)
        val focusListener = ViewTreeObserver.OnWindowFocusChangeListener { hasFocus ->
            if (hasFocus) {
                refreshSystemPermissionStates()
                val nowExact = CalendarSyncHelper.canScheduleExactAlarms(context)
                if (!lastExactAllowed && nowExact) {
                    val appCtx = context.applicationContext
                    CoroutineScope(Dispatchers.IO).launch {
                        CalendarSyncHelper.scheduleShiftReminders(appCtx)
                    }
                }
                lastExactAllowed = nowExact
            }
        }
        rootContainer.viewTreeObserver.addOnWindowFocusChangeListener(focusListener)

        dialog.setOnDismissListener {
            isDialogDismissed = true
            if (didAutoPersistOnTabSwitch && !savedExplicitly) {
                onSaved()
            }
            collapsibleAnimators.values.toList().forEach { it.cancel() }
            collapsibleAnimators.clear()
            testCredentialsJob?.cancel()
            asyncInitJob.cancel()
            rootContainer.viewTreeObserver.removeOnWindowFocusChangeListener(focusListener)
            billingHelper.destroy()
        }
        dialog.show()
        checkForAppUpdate()
    }

    private fun testCredentialsAsync(
        baseUrl: String,
        username: String,
        password: String,
        callback: (Boolean, String) -> Unit
    ): Job {
        return CoroutineScope(Dispatchers.IO).launch {
            val (success, msg) = BackgroundAuthHelper.testCredentials(baseUrl, username, password)
            withContext(Dispatchers.Main) {
                callback(success, msg)
            }
        }
    }

}
