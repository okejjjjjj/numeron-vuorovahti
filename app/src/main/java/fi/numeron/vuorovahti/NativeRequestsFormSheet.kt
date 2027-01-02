package fi.numeron.vuorovahti

import android.app.TimePickerDialog
import android.content.res.ColorStateList
import android.graphics.Typeface
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.LinearLayout.HORIZONTAL
import android.widget.LinearLayout.LayoutParams
import android.widget.LinearLayout.VERTICAL
import android.widget.ProgressBar
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

/**
 * Toiveiden luonti- ja muokkauslomake (erotettu NativeRequestsView.kt-tiedostosta).
 */
internal fun NativeRequestsView.openRequestFormSheetInternal(
    requestId: Int? = null,
    preselectedDate: LocalDate? = null,
    preselectedTypeId: Int? = null
) {
    val isDemo = DemoModeHelper.isDemoEnabled(context)
    if (!isDemo) {
        val baseUrl = UrlNormalizer.getSavedBaseUrl(context)
        if (baseUrl.isBlank()) {
            Toast.makeText(
                context,
                DemoModeHelper.str(context, R.string.ui_f1bb9f37),
                Toast.LENGTH_LONG
            ).show()
            return
        }
    }

    val isEdit = requestId != null && requestId > 0
    val accentHex = UiStyleHelper.accentHex(context)
    val altBg = UiStyleHelper.headerCellHex(context)
    val primaryColor = UiStyleHelper.parseColorCached(UiStyleHelper.textPrimaryHex(context))
    val secondaryColor = UiStyleHelper.parseColorCached(UiStyleHelper.textSecondaryHex(context))
    val mutedColor = UiStyleHelper.parseColorCached(UiStyleHelper.textMutedHex(context))
    val accentColor = UiStyleHelper.parseColorCached(accentHex)

    val root = LinearLayout(context).apply {
        orientation = VERTICAL
        setPadding(dp(20), dp(4), dp(20), dp(8))
    }

    val titleTv = TextView(context).apply {
        text = (if (isEdit) {
            DemoModeHelper.str(context, R.string.ui_7011208c)
        } else {
            DemoModeHelper.str(context, R.string.ui_f6333976)
        }).uppercase()
        setTextColor(accentColor)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
        setTypeface(typeface, Typeface.BOLD)
        letterSpacing = 0.06f
        setPadding(0, 0, 0, dp(10))
    }
    root.addView(titleTv)

    val loadingBox = LinearLayout(context).apply {
        orientation = VERTICAL
        gravity = Gravity.CENTER
        setPadding(0, dp(28), 0, dp(28))
    }
    loadingBox.addView(
        ProgressBar(context).apply {
            isIndeterminate = true
            indeterminateTintList = ColorStateList.valueOf(accentColor)
        },
        LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT)
    )
    loadingBox.addView(
        TextView(context).apply {
            text = DemoModeHelper.str(context, R.string.ui_1e846da7)
            setTextColor(mutedColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            setPadding(0, dp(10), 0, 0)
        }
    )
    root.addView(loadingBox)

    val formBox = LinearLayout(context).apply {
        orientation = VERTICAL
        visibility = View.GONE
    }
    root.addView(formBox)

    val dialog = UiStyleHelper.createBottomSheetDialog(context, root, accentHex = accentHex)
    var activeFormJob: Job? = null
    var silentRefreshJob: Job? = null
    dialog.setOnDismissListener {
        activeFormJob?.cancel()
        activeFormJob = null
        silentRefreshJob?.cancel()
        silentRefreshJob = null
    }
    val btnClose = Button(context).apply {
        text = DemoModeHelper.str(context, R.string.ui_a4b30410)
        isAllCaps = false
        setTextColor(mutedColor)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
        background = UiStyleHelper.rippleTransparentBg(context, 12f)
        setOnClickListener { dialog.dismiss() }
    }
    root.addView(btnClose, LayoutParams(LayoutParams.MATCH_PARENT, dp(40)).apply { topMargin = dp(6) })

    fun populateForm(
        initialState: RequestFormState,
        minAllowedDate: LocalDate? = null,
        fallbackDate: LocalDate? = preselectedDate
    ) {
        if (!dialog.isShowing) return
        val wasLoading = loadingBox.visibility == View.VISIBLE
        loadingBox.visibility = View.GONE
        formBox.removeAllViews()
        formBox.visibility = View.VISIBLE
        if (wasLoading) {
            UiStyleHelper.animateFadeIn(formBox, 150L)
        }

        var activeState = initialState
        var selectedTypeId = activeState.selectedTypeId
        var isFullDay = activeState.isFullDay
        var editInfoRef: EditText? = null
        val defaultAllowedDate = fallbackDate?.takeIf { minAllowedDate == null || !it.isBefore(minAllowedDate) }
            ?: minAllowedDate
            ?: LocalDate.now()
        var dateFrom = ShiftDomainUtils.parseFlexibleServerDate(activeState.dateFromText) ?: defaultAllowedDate
        if (!isEdit && minAllowedDate != null && dateFrom.isBefore(minAllowedDate)) {
            dateFrom = defaultAllowedDate
        }
        var dateTo = ShiftDomainUtils.parseFlexibleServerDate(activeState.dateToText) ?: dateFrom
        if (dateTo.isBefore(dateFrom)) {
            dateTo = dateFrom
        }
        var timeFrom = try {
            val p = activeState.timeFromText.split(":")
            LocalTime.of(p[0].toInt(), p[1].toInt())
        } catch (_: Exception) {
            LocalTime.of(8, 0)
        }
        var timeTo = try {
            val p = activeState.timeToText.split(":")
            LocalTime.of(p[0].toInt(), p[1].toInt())
        } catch (_: Exception) {
            LocalTime.of(16, 0)
        }

        fun makeLabel(label: String): TextView = TextView(context).apply {
            text = label
            setTextColor(mutedColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            setTypeface(typeface, Typeface.BOLD)
            setPadding(dp(2), dp(6), 0, dp(4))
        }

        if (activeState.statusText.isNotEmpty()) {
            val resolvedStatusCode = ShiftRequestsHelper.resolveStatusCode(activeState.statusCode, activeState.statusText)
            val (sBg, sBd, sFg) = when (resolvedStatusCode) {
                50 -> UiStyleHelper.positiveColors(context)
                40 -> UiStyleHelper.warningColors(context)
                80 -> UiStyleHelper.negativeColors(context)
                else -> UiStyleHelper.infoColors(context)
            }
            val statusLabel = ShiftRequestsHelper.resolveStatusLabelByCode(context, resolvedStatusCode, activeState.statusText)
            val sFgColor = UiStyleHelper.parseColorCached(sFg)
            val mainAct = MainActivity.findIn(context)
            val statusRow = LinearLayout(context).apply {
                orientation = HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = if (mainAct != null) {
                    UiStyleHelper.rippleHairlineBg(context, sBg, 10f, strokeHex = sBd)
                } else {
                    UiStyleHelper.hairlineBg(context, sBg, 10f, sBd)
                }
                setPadding(dp(12), dp(8), dp(10), dp(8))
                if (mainAct != null) {
                    setOnClickListener {
                        UiStyleHelper.performTickHaptic(it)
                        val startD = dateFrom
                        val endD = if (activeState.isOneDayOnly || dateTo.isBefore(dateFrom)) dateFrom else dateTo
                        val typeLabel = activeState.requestTypes.firstOrNull { opt -> opt.id == selectedTypeId }
                            ?.let { opt -> ShiftRequestsHelper.translateRequestTypeLabel(context, opt.label) }
                            ?.takeIf { lbl -> lbl.isNotBlank() }
                        val dateRangeLabel = if (endD == startD) {
                            startD.format(ShiftDomainUtils.FMT_DATE_SINGLE)
                        } else {
                            "${startD.format(ShiftDomainUtils.FMT_DATE_SINGLE)}–${endD.format(ShiftDomainUtils.FMT_DATE_SINGLE)}"
                        }
                        val bannerLabel = if (typeLabel != null) {
                            "$typeLabel • $statusLabel ($dateRangeLabel)"
                        } else {
                            "$statusLabel ($dateRangeLabel)"
                        }
                        val highlight = CalendarFocusHighlight(
                            startDate = startD,
                            endDate = endD,
                            label = bannerLabel,
                            accentHex = UiStyleHelper.requestStatusAccentHex(context, resolvedStatusCode),
                            highlightCells = true
                        )
                        val fromRequestsTab = this@openRequestFormSheetInternal.isShown
                        dialog.dismiss()
                        mainAct.openCalendarHighlight(
                            highlight = highlight,
                            onReturnToReport = if (fromRequestsTab) ({}) else null
                        )
                    }
                }
            }
            statusRow.addView(
                TextView(context).apply {
                    text = statusLabel
                    setTextColor(sFgColor)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                    setTypeface(typeface, Typeface.BOLD)
                },
                LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f)
            )
            if (mainAct != null) {
                statusRow.addView(
                    TextView(context).apply {
                        text = DemoModeHelper.str(context, R.string.req_status_open_calendar)
                        setTextColor(sFgColor)
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                        setTypeface(typeface, Typeface.BOLD)
                        alpha = 0.85f
                        setPadding(dp(8), 0, 0, 0)
                    }
                )
                statusRow.addView(
                    ImageView(context).apply {
                        setImageDrawable(UiStyleHelper.tintedIconDrawable(context, R.drawable.ic_chevron_small, sFg))
                        scaleType = ImageView.ScaleType.CENTER_INSIDE
                    },
                    LayoutParams(dp(16), dp(16)).apply {
                        marginStart = dp(4)
                    }
                )
            }
            formBox.addView(
                statusRow,
                LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(8) }
            )
        }

        if (activeState.setupMessage.isNotEmpty()) {
            val (iBg, iBd, iFg) = UiStyleHelper.infoColors(context)
            formBox.addView(
                TextView(context).apply {
                    text = activeState.setupMessage
                    setTextColor(UiStyleHelper.parseColorCached(iFg))
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                    background = UiStyleHelper.hairlineBg(context, iBg, 10f, iBd)
                    setPadding(dp(10), dp(8), dp(10), dp(8))
                },
                LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(6) }
            )
        }

        // Pikapohjat (vain uuden toiveen lomakkeessa)
        var templateBarHost: LinearLayout? = null
        var swFullDayRef: Switch? = null
        var btnTimeFromRef: Button? = null
        var btnTimeToRef: Button? = null
        var syncTimeVisRef: (() -> Unit)? = null
        var applyTemplateRef: ((RequestTemplate) -> Unit)? = null

        fun refreshTemplateBar() {
            val host = templateBarHost ?: return
            host.removeAllViews()
            val templates = ShiftRequestsHelper.getTemplates(context)
            val (iBg, iBd, iFg) = UiStyleHelper.infoColors(context)
            val iFgColor = UiStyleHelper.parseColorCached(iFg)

            val chipRow = LinearLayout(context).apply {
                orientation = HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            for (tpl in templates) {
                val chip = TextView(context).apply {
                    text = tpl.name
                    setTextColor(iFgColor)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                    setTypeface(typeface, Typeface.BOLD)
                    maxLines = 1
                    background = UiStyleHelper.rippleHairlineBg(context, iBg, 99f, strokeHex = iBd)
                    setPadding(dp(11), dp(6), dp(11), dp(6))
                    setOnClickListener {
                        UiStyleHelper.performTickHaptic(it)
                        applyTemplateRef?.invoke(tpl)
                    }
                    setOnLongClickListener { v ->
                        UiStyleHelper.performTickHaptic(v)
                        UiStyleHelper.showConfirmBottomSheet(
                            context = context,
                            header = DemoModeHelper.str(context, R.string.req_template_delete_title),
                            message = DemoModeHelper.str(context, R.string.req_template_delete_body, tpl.name),
                            positiveLabel = DemoModeHelper.str(context, R.string.ui_99b6ea6d),
                            style = UiStyleHelper.ConfirmStyle.DANGER,
                            onPositive = {
                                ShiftRequestsHelper.deleteTemplate(context, tpl.id)
                                refreshTemplateBar()
                            }
                        )
                        true
                    }
                }
                chipRow.addView(
                    chip,
                    LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply {
                        marginEnd = dp(6)
                    }
                )
            }

            val addChip = TextView(context).apply {
                text = DemoModeHelper.str(context, R.string.req_template_save_btn)
                setTextColor(secondaryColor)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                setTypeface(typeface, Typeface.BOLD)
                maxLines = 1
                background = UiStyleHelper.rippleHairlineBg(context, altBg, 99f)
                setPadding(dp(11), dp(6), dp(11), dp(6))
                setOnClickListener {
                    UiStyleHelper.performTickHaptic(it)
                    val curTypeObj = activeState.requestTypes.firstOrNull { o -> o.id == selectedTypeId }
                    val curTypeLabel = curTypeObj?.let { o -> ShiftRequestsHelper.translateRequestTypeLabel(context, o.label) }.orEmpty()
                    val defaultName = if (!isFullDay) {
                        "$curTypeLabel ${timeFrom.format(NativeRequestsView.FMT_TIME)}–${timeTo.format(NativeRequestsView.FMT_TIME)}".trim()
                    } else {
                        curTypeLabel.ifEmpty { DemoModeHelper.str(context, R.string.req_template_default_name) }
                    }
                    val pRoot = LinearLayout(context).apply {
                        orientation = VERTICAL
                        setPadding(dp(20), dp(6), dp(20), dp(10))
                    }
                    pRoot.addView(
                        TextView(context).apply {
                            text = DemoModeHelper.str(context, R.string.req_template_save_title)
                            setTextColor(accentColor)
                            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                            setTypeface(typeface, Typeface.BOLD)
                            isAllCaps = true
                            letterSpacing = 0.06f
                            setPadding(0, 0, 0, dp(8))
                        }
                    )
                    val editName = EditText(context).apply {
                        setText(defaultName)
                        setSelection(text.length)
                        hint = DemoModeHelper.str(context, R.string.req_template_name_hint)
                        setTextColor(primaryColor)
                        setHintTextColor(UiStyleHelper.parseColorCached(UiStyleHelper.textHintHex(context)))
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f)
                        isSingleLine = true
                        background = UiStyleHelper.hairlineBg(context, altBg, 10f)
                        setPadding(dp(12), dp(10), dp(12), dp(10))
                    }
                    pRoot.addView(
                        editName,
                        LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(10) }
                    )
                    val pDialog = UiStyleHelper.createBottomSheetDialog(context, pRoot)
                    val btnSaveTpl = Button(context).apply {
                        text = DemoModeHelper.str(context, R.string.allowance_salary_save)
                        isAllCaps = false
                        setTextColor(UiStyleHelper.onAccentColor())
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
                        setTypeface(typeface, Typeface.BOLD)
                        background = UiStyleHelper.primaryButtonBg(context, 10f)
                        setOnClickListener { btnV ->
                            UiStyleHelper.performTickHaptic(btnV)
                            val tplName = editName.text?.toString().orEmpty().trim()
                            if (tplName.isEmpty()) return@setOnClickListener
                            val typeIdSave = selectedTypeId.takeIf { id -> id > 0 }
                                ?: activeState.requestTypes.firstOrNull()?.id
                                ?: return@setOnClickListener
                            val tpl = RequestTemplate(
                                id = "tpl_${System.currentTimeMillis()}",
                                name = tplName.take(36),
                                typeId = typeIdSave,
                                typeLabel = curTypeObj?.label.orEmpty(),
                                isFullDay = isFullDay,
                                timeFrom = timeFrom.format(NativeRequestsView.FMT_TIME),
                                timeTo = timeTo.format(NativeRequestsView.FMT_TIME),
                                info = editInfoRef?.text?.toString().orEmpty().trim()
                            )
                            ShiftRequestsHelper.saveTemplate(context, tpl)
                            pDialog.dismiss()
                            refreshTemplateBar()
                            Toast.makeText(context, DemoModeHelper.str(context, R.string.req_template_saved_toast), Toast.LENGTH_SHORT).show()
                        }
                    }
                    pRoot.addView(btnSaveTpl, LayoutParams(LayoutParams.MATCH_PARENT, dp(42)))
                    pRoot.addView(
                        UiStyleHelper.createSheetCloseButton(context, pDialog),
                        LayoutParams(LayoutParams.MATCH_PARENT, dp(40)).apply { topMargin = dp(4) }
                    )
                    pDialog.show()
                }
            }
            chipRow.addView(addChip, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT))

            val hScroll = HorizontalScrollView(context).apply {
                isHorizontalScrollBarEnabled = false
                overScrollMode = View.OVER_SCROLL_IF_CONTENT_SCROLLS
                addView(chipRow)
            }
            host.addView(makeLabel(DemoModeHelper.str(context, R.string.req_templates_label)))
            host.addView(
                hScroll,
                LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                    bottomMargin = dp(4)
                }
            )
            host.addView(
                TextView(context).apply {
                    text = DemoModeHelper.str(
                        context,
                        if (templates.isNotEmpty()) R.string.req_templates_hint else R.string.req_templates_empty_hint
                    )
                    setTextColor(mutedColor)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
                    setPadding(dp(2), 0, 0, dp(4))
                }
            )
        }

        if (!isEdit && activeState.canSave) {
            templateBarHost = LinearLayout(context).apply { orientation = VERTICAL }
            formBox.addView(templateBarHost, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
            refreshTemplateBar()
        }

        // Toivetyyppi
        formBox.addView(makeLabel(DemoModeHelper.str(context, R.string.ui_13412fb8)))
        val btnType = Button(context).apply {
            isAllCaps = false
            gravity = Gravity.START or Gravity.CENTER_VERTICAL
            setTextColor(if (activeState.isTypeReadOnly) mutedColor else primaryColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            background = UiStyleHelper.rippleHairlineBg(context, altBg, 12f)
            setPadding(dp(12), dp(10), dp(10), dp(10))
            compoundDrawablePadding = dp(6)
            isEnabled = !activeState.isTypeReadOnly
            alpha = if (activeState.isTypeReadOnly) 0.7f else 1f
            if (!activeState.isTypeReadOnly) {
                setCompoundDrawables(
                    null,
                    null,
                    UiStyleHelper.tintedIconDrawable(context, R.drawable.ic_chevron_down, UiStyleHelper.textMutedHex(context), 18),
                    null
                )
            }
        }
        val currentOpt = activeState.requestTypes.firstOrNull { it.id == selectedTypeId }
            ?: activeState.requestTypes.firstOrNull()
        if (currentOpt != null) {
            selectedTypeId = currentOpt.id
            btnType.text = ShiftRequestsHelper.translateRequestTypeLabel(context, currentOpt.label)
        } else {
            btnType.text = DemoModeHelper.str(context, R.string.ui_269f1819)
        }
        formBox.addView(
            btnType,
            LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(6) }
        )

        btnType.setOnClickListener {
            if (activeState.requestTypes.isEmpty() || activeState.isTypeReadOnly) return@setOnClickListener
            val typeRoot = LinearLayout(context).apply {
                orientation = VERTICAL
                setPadding(dp(20), dp(4), dp(20), dp(6))
            }
            typeRoot.addView(
                TextView(context).apply {
                    text = DemoModeHelper.str(context, R.string.ui_70843fd1)
                    setTextColor(accentColor)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                    setTypeface(typeface, Typeface.BOLD)
                    letterSpacing = 0.06f
                    setPadding(0, 0, 0, dp(10))
                }
            )
            val typeDialog = UiStyleHelper.createBottomSheetDialog(context, typeRoot, accentHex = accentHex)
            val (infoBg, infoBd, _) = UiStyleHelper.infoColors(context)
            val isWeekdaySingleDate = dateFrom.dayOfWeek.value in 1..5 &&
                (activeState.isOneDayOnly || !dateTo.isAfter(dateFrom))

            fun isWeekendOnlyType(label: String): Boolean {
                val lower = label.lowercase()
                return lower.contains("viikonloppu") ||
                    lower.contains("la&su") ||
                    lower.contains("la-su") ||
                    lower.contains("la–su") ||
                    lower.contains("weekend") ||
                    lower.contains("sat&sun")
            }

            val allOpts = activeState.requestTypes
            val filteredOpts = if (isWeekdaySingleDate) {
                allOpts.filter { opt -> opt.id == selectedTypeId || !isWeekendOnlyType(opt.label) }
            } else {
                allOpts
            }
            val hiddenCount = (allOpts.size - filteredOpts.size).coerceAtLeast(0)
            var showAllTypes = hiddenCount == 0

            val gridHost = LinearLayout(context).apply { orientation = VERTICAL }
            typeRoot.addView(gridHost, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

            fun onPickTypeOption(opt: RequestTypeOption) {
                typeDialog.dismiss()
                if (opt.id != selectedTypeId) {
                    if (isDemo) {
                        selectedTypeId = opt.id
                        btnType.text = ShiftRequestsHelper.translateRequestTypeLabel(context, opt.label)
                        return
                    }
                    val preservedInfo = editInfoRef?.text?.toString().orEmpty()
                    fun applySwitchedTypeState(targetState: RequestFormState) {
                        val useUsFmt = targetState.dateFromText.contains("/") ||
                            targetState.hiddenFields["SeriesDateFrom"]?.contains("/") == true
                        val fmtForState = if (useUsFmt) {
                            ShiftDomainUtils.FMT_DATE_US
                        } else {
                            NativeRequestsView.FMT_DATE
                        }
                        val startStr = dateFrom.format(fmtForState)
                        val endStr = if (targetState.isOneDayOnly || dateTo.isBefore(dateFrom)) {
                            startStr
                        } else {
                            dateTo.format(fmtForState)
                        }
                        populateForm(
                            targetState.copy(
                                dateFromText = startStr,
                                dateToText = endStr,
                                infoText = preservedInfo
                            ),
                            minAllowedDate,
                            dateFrom
                        )
                    }
                    val cachedTypeState = NumeronRequestsApi.getMemoryCachedNewRequestFormTemplate(
                        context = context,
                        preselectedDate = dateFrom,
                        preselectedTypeId = opt.id
                    )
                    if (cachedTypeState != null) {
                        applySwitchedTypeState(cachedTypeState)
                    } else {
                        formBox.visibility = View.GONE
                        loadingBox.visibility = View.VISIBLE
                        activeFormJob?.cancel()
                        activeFormJob = scope.launch {
                            val diskCached = withContext(Dispatchers.IO) {
                                NumeronRequestsApi.getCachedNewRequestFormTemplate(
                                    context = context,
                                    preselectedDate = dateFrom,
                                    preselectedTypeId = opt.id
                                )
                            }
                            val reloaded = diskCached ?: NumeronRequestsApi.fetchRequestFormState(
                                context = context,
                                requestId = null,
                                preselectedDate = dateFrom,
                                preselectedTypeId = opt.id
                            )
                            if (!dialog.isShowing) return@launch
                            if (reloaded != null) {
                                applySwitchedTypeState(reloaded)
                            } else {
                                selectedTypeId = opt.id
                                btnType.text = ShiftRequestsHelper.translateRequestTypeLabel(context, opt.label)
                                loadingBox.visibility = View.GONE
                                formBox.visibility = View.VISIBLE
                            }
                        }
                    }
                }
            }

            fun renderTypeGrid() {
                gridHost.removeAllViews()
                val visibleOpts = if (showAllTypes) allOpts else filteredOpts
                var idx = 0
                while (idx < visibleOpts.size) {
                    val row = LinearLayout(context).apply {
                        orientation = HORIZONTAL
                        isBaselineAligned = false
                    }
                    for (col in 0 until 2) {
                        val opt = visibleOpts.getOrNull(idx + col)
                        if (opt != null) {
                            val active = opt.id == selectedTypeId
                            val cellBtn = Button(context).apply {
                                text = ShiftRequestsHelper.translateRequestTypeLabel(context, opt.label)
                                isAllCaps = false
                                gravity = Gravity.START or Gravity.CENTER_VERTICAL
                                setTextColor(if (active) primaryColor else secondaryColor)
                                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                                setTypeface(typeface, if (active) Typeface.BOLD else Typeface.NORMAL)
                                maxLines = 2
                                ellipsize = android.text.TextUtils.TruncateAt.END
                                minHeight = dp(44)
                                minimumHeight = dp(44)
                                background = if (active) {
                                    UiStyleHelper.rippleHairlineBg(context, infoBg, 12f, strokeHex = infoBd)
                                } else {
                                    UiStyleHelper.rippleHairlineBg(context, altBg, 12f, strokeHex = null)
                                }
                                setPadding(dp(12), dp(9), dp(12), dp(9))
                                setOnClickListener {
                                    UiStyleHelper.performTickHaptic(it)
                                    onPickTypeOption(opt)
                                }
                            }
                            row.addView(
                                cellBtn,
                                LayoutParams(0, LayoutParams.MATCH_PARENT, 1f).apply {
                                    if (col == 0) marginEnd = dp(4) else marginStart = dp(4)
                                }
                            )
                        } else {
                            row.addView(
                                View(context),
                                LayoutParams(0, 1, 1f).apply { marginStart = dp(4) }
                            )
                        }
                    }
                    gridHost.addView(
                        row,
                        LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(7) }
                    )
                    idx += 2
                }
                if (!showAllTypes && hiddenCount > 0) {
                    val btnShowAll = Button(context).apply {
                        text = DemoModeHelper.str(context, R.string.req_type_show_all_more, hiddenCount)
                        isAllCaps = false
                        setTextColor(mutedColor)
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                        background = UiStyleHelper.rippleHairlineBg(context, altBg, 10f, strokeHex = null)
                        minHeight = dp(36)
                        minimumHeight = dp(36)
                        setPadding(dp(12), dp(6), dp(12), dp(6))
                        setOnClickListener {
                            UiStyleHelper.performTickHaptic(it)
                            showAllTypes = true
                            renderTypeGrid()
                        }
                    }
                    gridHost.addView(
                        btnShowAll,
                        LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                            topMargin = dp(2)
                            bottomMargin = dp(4)
                        }
                    )
                }
            }
            renderTypeGrid()
            typeRoot.addView(
                UiStyleHelper.createSheetCloseButton(context, typeDialog, labelRes = R.string.ui_10cb154e),
                LayoutParams(LayoutParams.MATCH_PARENT, dp(40))
            )
            typeDialog.show()
        }

        // Koko päivän -kytkin
        val timeFromBox = LinearLayout(context).apply { orientation = VERTICAL }
        val timeToBox = LinearLayout(context).apply { orientation = VERTICAL }
        val dateToBox = LinearLayout(context).apply { orientation = VERTICAL }

        fun syncTimeAndDateVisibility() {
            val showTimes = !isFullDay
            val nextTimeVis = if (showTimes) View.VISIBLE else View.GONE
            val nextDateToVis = if (activeState.isOneDayOnly) View.GONE else View.VISIBLE
            if (timeFromBox.visibility != nextTimeVis || timeToBox.visibility != nextTimeVis || dateToBox.visibility != nextDateToVis) {
                UiStyleHelper.beginSmoothLayoutTransition(formBox, 150L)
            }
            timeFromBox.visibility = nextTimeVis
            timeToBox.visibility = nextTimeVis
            if (activeState.isOneDayOnly) {
                dateTo = dateFrom
            }
            dateToBox.visibility = nextDateToVis
        }

        if (activeState.showFullDaySwitch) {
            val fdRow = LinearLayout(context).apply {
                orientation = HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = UiStyleHelper.hairlineBg(context, altBg, 12f)
                setPadding(dp(12), dp(9), dp(12), dp(9))
            }
            fdRow.addView(
                TextView(context).apply {
                    text = DemoModeHelper.str(context, R.string.ui_7cd482c7)
                    setTextColor(primaryColor)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                    setTypeface(typeface, Typeface.BOLD)
                },
                LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f)
            )
            val swFullDay = Switch(context).apply {
                isChecked = isFullDay
                isEnabled = activeState.canSave
                UiStyleHelper.applySwitchTheme(context, this)
                setOnCheckedChangeListener { swView, checked ->
                    UiStyleHelper.performTickHaptic(swView)
                    isFullDay = checked
                    syncTimeAndDateVisibility()
                }
            }
            swFullDayRef = swFullDay
            fdRow.addView(swFullDay)
            formBox.addView(
                fdRow,
                LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                    topMargin = dp(4)
                    bottomMargin = dp(6)
                }
            )
        }

        // Alkaa (päivä + kellonaika)
        val fmtDmy = NativeRequestsView.FMT_DATE
        val fmtHm = NativeRequestsView.FMT_TIME

        val startRow = LinearLayout(context).apply { orientation = HORIZONTAL }
        val dateFromBox = LinearLayout(context).apply { orientation = VERTICAL }
        dateFromBox.addView(makeLabel(DemoModeHelper.str(context, R.string.ui_407d153f)))
        val btnDateFrom = Button(context).apply {
            text = dateFrom.format(fmtDmy)
            isAllCaps = false
            gravity = Gravity.START or Gravity.CENTER_VERTICAL
            setTextColor(if (activeState.canSave) primaryColor else mutedColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            background = UiStyleHelper.rippleHairlineBg(context, altBg, 12f)
            setPadding(dp(12), dp(10), dp(12), dp(10))
            UiStyleHelper.applyTabularNums(this)
            isEnabled = activeState.canSave
        }
        dateFromBox.addView(btnDateFrom, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

        timeFromBox.addView(makeLabel(DemoModeHelper.str(context, R.string.ui_a0858a14)))
        val btnTimeFrom = Button(context).apply {
            text = timeFrom.format(fmtHm)
            isAllCaps = false
            gravity = Gravity.START or Gravity.CENTER_VERTICAL
            setTextColor(if (activeState.canSave && !activeState.isTimeFromReadOnly) primaryColor else mutedColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            background = UiStyleHelper.rippleHairlineBg(context, altBg, 12f)
            setPadding(dp(12), dp(10), dp(12), dp(10))
            UiStyleHelper.applyTabularNums(this)
            isEnabled = activeState.canSave && !activeState.isTimeFromReadOnly
            setOnClickListener {
                UiStyleHelper.performTickHaptic(it)
                TimePickerDialog(
                    context, UiStyleHelper.pickerDialogTheme(context),
                    { _, h, min ->
                        timeFrom = LocalTime.of(h, min)
                        text = timeFrom.format(fmtHm)
                    },
                    timeFrom.hour,
                    timeFrom.minute,
                    true
                ).show()
            }
        }
        btnTimeFromRef = btnTimeFrom
        timeFromBox.addView(btnTimeFrom, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

        startRow.addView(dateFromBox, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1.15f).apply { marginEnd = dp(8) })
        startRow.addView(timeFromBox, LayoutParams(0, LayoutParams.WRAP_CONTENT, 0.85f))
        formBox.addView(
            startRow,
            LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(4) }
        )

        // Päättyy (päivä + kellonaika)
        val endRow = LinearLayout(context).apply { orientation = HORIZONTAL }
        dateToBox.addView(makeLabel(DemoModeHelper.str(context, R.string.ui_76f5966f)))
        val btnDateTo = Button(context).apply {
            text = dateTo.format(fmtDmy)
            isAllCaps = false
            gravity = Gravity.START or Gravity.CENTER_VERTICAL
            setTextColor(if (activeState.canSave && !activeState.isDateToReadOnly) primaryColor else mutedColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            background = UiStyleHelper.rippleHairlineBg(context, altBg, 12f)
            setPadding(dp(12), dp(10), dp(12), dp(10))
            UiStyleHelper.applyTabularNums(this)
            isEnabled = activeState.canSave && !activeState.isDateToReadOnly
            setOnClickListener {
                UiStyleHelper.performTickHaptic(it)
                val minEndDate = if (!isEdit && minAllowedDate != null && dateFrom.isBefore(minAllowedDate)) {
                    minAllowedDate
                } else {
                    dateFrom
                }
                val initialEnd = if (dateTo.isBefore(minEndDate)) minEndDate else dateTo
                val picker = UiStyleHelper.createDatePickerDialog(
                    context, UiStyleHelper.pickerDialogTheme(context),
                    { _, y, m, d ->
                        val picked = LocalDate.of(y, m + 1, d)
                        dateTo = if (picked.isBefore(minEndDate)) minEndDate else picked
                        text = dateTo.format(fmtDmy)
                    },
                    initialEnd.year,
                    initialEnd.monthValue - 1,
                    initialEnd.dayOfMonth
                )
                picker.datePicker.minDate = minEndDate
                    .atStartOfDay(ZoneId.systemDefault())
                    .toInstant()
                    .toEpochMilli()
                picker.show()
            }
        }
        dateToBox.addView(btnDateTo, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

        btnDateFrom.setOnClickListener {
            UiStyleHelper.performTickHaptic(it)
            val initialStart = if (!isEdit && minAllowedDate != null && dateFrom.isBefore(minAllowedDate)) {
                minAllowedDate
            } else {
                dateFrom
            }
            val picker = UiStyleHelper.createDatePickerDialog(
                context, UiStyleHelper.pickerDialogTheme(context),
                { _, y, m, d ->
                    val picked = LocalDate.of(y, m + 1, d)
                    dateFrom = if (!isEdit && minAllowedDate != null && picked.isBefore(minAllowedDate)) {
                        minAllowedDate
                    } else {
                        picked
                    }
                    btnDateFrom.text = dateFrom.format(fmtDmy)
                    if (activeState.isOneDayOnly || dateTo.isBefore(dateFrom)) {
                        dateTo = dateFrom
                        btnDateTo.text = dateTo.format(fmtDmy)
                    }
                },
                initialStart.year,
                initialStart.monthValue - 1,
                initialStart.dayOfMonth
            )
            if (!isEdit && minAllowedDate != null) {
                picker.datePicker.minDate = minAllowedDate
                    .atStartOfDay(ZoneId.systemDefault())
                    .toInstant()
                    .toEpochMilli()
            }
            picker.show()
        }

        timeToBox.addView(makeLabel(DemoModeHelper.str(context, R.string.ui_c145a307)))
        val btnTimeTo = Button(context).apply {
            text = timeTo.format(fmtHm)
            isAllCaps = false
            gravity = Gravity.START or Gravity.CENTER_VERTICAL
            setTextColor(if (activeState.canSave && !activeState.isTimeToReadOnly) primaryColor else mutedColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            background = UiStyleHelper.rippleHairlineBg(context, altBg, 12f)
            setPadding(dp(12), dp(10), dp(12), dp(10))
            UiStyleHelper.applyTabularNums(this)
            isEnabled = activeState.canSave && !activeState.isTimeToReadOnly
            setOnClickListener {
                UiStyleHelper.performTickHaptic(it)
                TimePickerDialog(
                    context, UiStyleHelper.pickerDialogTheme(context),
                    { _, h, min ->
                        timeTo = LocalTime.of(h, min)
                        text = timeTo.format(fmtHm)
                    },
                    timeTo.hour,
                    timeTo.minute,
                    true
                ).show()
            }
        }
        btnTimeToRef = btnTimeTo
        timeToBox.addView(btnTimeTo, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

        endRow.addView(dateToBox, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1.15f).apply { marginEnd = dp(8) })
        endRow.addView(timeToBox, LayoutParams(0, LayoutParams.WRAP_CONTENT, 0.85f))
        formBox.addView(
            endRow,
            LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(6) }
        )
        syncTimeVisRef = ::syncTimeAndDateVisibility
        syncTimeAndDateVisibility()

        applyTemplateRef = applyTpl@{ tpl ->
            val targetOpt = activeState.requestTypes.firstOrNull { o -> o.id == tpl.typeId }
                ?: activeState.requestTypes.firstOrNull { o -> o.label.equals(tpl.typeLabel, ignoreCase = true) }
            if (targetOpt == null && activeState.requestTypes.isNotEmpty()) {
                Toast.makeText(
                    context,
                    DemoModeHelper.str(context, R.string.req_template_type_missing, tpl.name),
                    Toast.LENGTH_SHORT
                ).show()
                return@applyTpl
            }
            val parsedFrom = try {
                val p = tpl.timeFrom.split(":")
                LocalTime.of(p[0].toInt(), p[1].toInt())
            } catch (_: Exception) { timeFrom }
            val parsedTo = try {
                val p = tpl.timeTo.split(":")
                LocalTime.of(p[0].toInt(), p[1].toInt())
            } catch (_: Exception) { timeTo }

            fun applyFieldsLocally() {
                if (activeState.showFullDaySwitch) {
                    isFullDay = tpl.isFullDay
                    swFullDayRef?.isChecked = isFullDay
                }
                timeFrom = parsedFrom
                timeTo = parsedTo
                btnTimeFromRef?.text = timeFrom.format(fmtHm)
                btnTimeToRef?.text = timeTo.format(fmtHm)
                editInfoRef?.setText(tpl.info)
                syncTimeVisRef?.invoke()
            }

            if (targetOpt != null && targetOpt.id != selectedTypeId) {
                if (isDemo) {
                    selectedTypeId = targetOpt.id
                    btnType.text = ShiftRequestsHelper.translateRequestTypeLabel(context, targetOpt.label)
                    applyFieldsLocally()
                } else {
                    fun applySwitchedTplState(targetState: RequestFormState) {
                        val useUsFmt = targetState.dateFromText.contains("/") ||
                            targetState.hiddenFields["SeriesDateFrom"]?.contains("/") == true
                        val fmtForState = if (useUsFmt) ShiftDomainUtils.FMT_DATE_US else NativeRequestsView.FMT_DATE
                        val startStr = dateFrom.format(fmtForState)
                        val endStr = if (targetState.isOneDayOnly || dateTo.isBefore(dateFrom)) startStr else dateTo.format(fmtForState)
                        populateForm(
                            targetState.copy(
                                isFullDay = if (targetState.showFullDaySwitch) tpl.isFullDay else targetState.isFullDay,
                                dateFromText = startStr,
                                dateToText = endStr,
                                timeFromText = tpl.timeFrom,
                                timeToText = tpl.timeTo,
                                infoText = tpl.info
                            ),
                            minAllowedDate,
                            dateFrom
                        )
                    }
                    val cachedTplState = NumeronRequestsApi.getMemoryCachedNewRequestFormTemplate(
                        context = context,
                        preselectedDate = dateFrom,
                        preselectedTypeId = targetOpt.id
                    )
                    if (cachedTplState != null) {
                        applySwitchedTplState(cachedTplState)
                    } else {
                        formBox.visibility = View.GONE
                        loadingBox.visibility = View.VISIBLE
                        activeFormJob?.cancel()
                        activeFormJob = scope.launch {
                            val diskCached = withContext(Dispatchers.IO) {
                                NumeronRequestsApi.getCachedNewRequestFormTemplate(
                                    context = context,
                                    preselectedDate = dateFrom,
                                    preselectedTypeId = targetOpt.id
                                )
                            }
                            val reloaded = diskCached ?: NumeronRequestsApi.fetchRequestFormState(
                                context = context,
                                requestId = null,
                                preselectedDate = dateFrom,
                                preselectedTypeId = targetOpt.id
                            )
                            if (!dialog.isShowing) return@launch
                            if (reloaded != null) {
                                applySwitchedTplState(reloaded)
                            } else {
                                selectedTypeId = targetOpt.id
                                btnType.text = ShiftRequestsHelper.translateRequestTypeLabel(context, targetOpt.label)
                                loadingBox.visibility = View.GONE
                                formBox.visibility = View.VISIBLE
                                applyFieldsLocally()
                            }
                        }
                    }
                }
            } else {
                applyFieldsLocally()
            }
        }

        // Info-kenttä
        formBox.addView(makeLabel(DemoModeHelper.str(context, R.string.ui_07970f68)))
        val txtCounter = TextView(context).apply {
            setTextColor(mutedColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            setPadding(dp(2), dp(4), 0, dp(8))
            UiStyleHelper.applyTabularNums(this)
        }
        val editInfo = EditText(context).apply {
            setText(activeState.infoText)
            hint = DemoModeHelper.str(context, R.string.ui_1bfe065f)
            setTextColor(if (activeState.canSave) primaryColor else mutedColor)
            setHintTextColor(UiStyleHelper.parseColorCached(UiStyleHelper.textHintHex(context)))
            textSize = 14f
            minLines = 2
            maxLines = 4
            gravity = Gravity.TOP or Gravity.START
            background = UiStyleHelper.hairlineBg(context, altBg, 12f)
            setPadding(dp(12), dp(10), dp(12), dp(10))
            isEnabled = activeState.canSave
        }
        editInfoRef = editInfo
        UiStyleHelper.attachCharCounter(editInfo, txtCounter, 255)
        formBox.addView(editInfo, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        formBox.addView(txtCounter, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

        val txtErr = TextView(context).apply {
            val (errBg, errBd, errFg) = UiStyleHelper.negativeColors(context)
            setTextColor(UiStyleHelper.parseColorCached(errFg))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            setTypeface(typeface, Typeface.BOLD)
            background = UiStyleHelper.hairlineBg(context, errBg, 10f, errBd)
            setPadding(dp(12), dp(9), dp(12), dp(9))
            visibility = View.GONE
        }
        formBox.addView(
            txtErr,
            LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(8) }
        )

        val btnSave = Button(context).apply {
            text = DemoModeHelper.str(context, R.string.ui_0cf2248b)
            isAllCaps = false
            setTextColor(UiStyleHelper.onAccentColor())
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            setTypeface(typeface, Typeface.BOLD)
            background = UiStyleHelper.primaryButtonBg(context, 12f)
            UiStyleHelper.attachPressScale(this)
            visibility = if (activeState.canSave) View.VISIBLE else View.GONE
        }
        val btnDelete = Button(context).apply {
            val (_, _, negFg) = UiStyleHelper.negativeColors(context)
            text = DemoModeHelper.str(context, R.string.ui_99b6ea6d)
            isAllCaps = false
            setTextColor(UiStyleHelper.parseColorCached(negFg))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            setTypeface(typeface, Typeface.BOLD)
            background = UiStyleHelper.dangerOutlineButtonBg(context, 12f)
            visibility = if (activeState.canDelete) View.VISIBLE else View.GONE
        }

        fun setBusy(busy: Boolean) {
            btnSave.isEnabled = !busy
            btnDelete.isEnabled = !busy
            btnSave.alpha = if (busy) 0.6f else 1f
            btnDelete.alpha = if (busy) 0.6f else 1f
        }

        btnSave.setOnClickListener {
            val effectiveEnd = if (activeState.isOneDayOnly) dateFrom else dateTo
            if (effectiveEnd.isBefore(dateFrom)) {
                val orderErr = DemoModeHelper.str(context, R.string.ui_bce20acd)
                UiStyleHelper.performStampErrorHaptic(context)
                txtErr.text = orderErr
                txtErr.visibility = View.VISIBLE
                return@setOnClickListener
            }
            if (isDemo) {
                txtErr.visibility = View.GONE
                DemoModeHelper.saveDemoRequest(
                    context = context,
                    existingId = activeState.rowId,
                    typeId = selectedTypeId,
                    isFullDay = isFullDay,
                    dateFrom = dateFrom,
                    timeFrom = timeFrom.format(fmtHm),
                    dateTo = effectiveEnd,
                    timeTo = timeTo.format(fmtHm),
                    info = editInfo.text?.toString()?.trim().orEmpty()
                )
                UiStyleHelper.performStampSuccessHaptic(context)
                dialog.dismiss()
                refreshAfterWebEdit()
                onRequestSaved?.invoke()
                Toast.makeText(
                    context,
                    DemoModeHelper.str(context, R.string.demo_req_saved_toast),
                    Toast.LENGTH_LONG
                ).show()
                return@setOnClickListener
            }
            if (!isEdit) {
                val anchorMonday = ShiftDomainUtils.resolvePeriodAnchorMonday(context)
                var blockMsg: String? = null
                var cursor = dateFrom
                var guardPeriods = 0
                while (!cursor.isAfter(effectiveEnd) && guardPeriods < 24) {
                    blockMsg = getNewRequestBlockReason(cursor)
                    if (blockMsg != null) break
                    cursor = ShiftDomainUtils.resolvePeriodRange(cursor, anchorMonday).end.plusDays(1)
                    guardPeriods++
                }
                if (blockMsg == null) {
                    blockMsg = getNewRequestBlockReason(effectiveEnd)
                }
                if (blockMsg != null) {
                    Toast.makeText(context, blockMsg, Toast.LENGTH_SHORT).show()
                    return@setOnClickListener
                }
            }
            txtErr.visibility = View.GONE
            setBusy(true)
            activeFormJob?.cancel()
            activeFormJob = scope.launch {
                val res = NumeronRequestsApi.submitRequestForm(
                    context = context,
                    formState = activeState,
                    selectedTypeId = selectedTypeId,
                    isFullDay = isFullDay,
                    dateFromText = dateFrom.format(fmtDmy),
                    timeFromText = timeFrom.format(fmtHm),
                    dateToText = dateTo.format(fmtDmy),
                    timeToText = timeTo.format(fmtHm),
                    infoText = editInfo.text?.toString()?.trim().orEmpty(),
                    isDelete = false
                )
                if (!dialog.isShowing) return@launch
                setBusy(false)
                when (res) {
                    is RequestSubmitResult.Success -> {
                        NumeronApiClient.invalidatePeriodRequestCaches()
                        UiStyleHelper.performStampSuccessHaptic(context)
                        dialog.dismiss()
                        refreshAfterWebEdit()
                        onRequestSaved?.invoke()
                        Toast.makeText(
                            context,
                            DemoModeHelper.str(context, R.string.ui_26c9814a),
                            Toast.LENGTH_SHORT
                        ).show()
                    }
                    is RequestSubmitResult.Rejected -> {
                        UiStyleHelper.performStampErrorHaptic(context)
                        txtErr.text = res.message
                        txtErr.visibility = View.VISIBLE
                    }
                    is RequestSubmitResult.Failed -> {
                        UiStyleHelper.performStampErrorHaptic(context)
                        txtErr.text = res.message
                        txtErr.visibility = View.VISIBLE
                    }
                }
            }
        }

        btnDelete.setOnClickListener {
            UiStyleHelper.performTickHaptic(it)
            UiStyleHelper.showConfirmBottomSheet(
                context = context,
                header = DemoModeHelper.str(context, R.string.ui_be4a5692),
                message = DemoModeHelper.str(context, R.string.ui_e417068c),
                positiveLabel = DemoModeHelper.str(context, R.string.ui_f8c6aad9),
                style = UiStyleHelper.ConfirmStyle.DANGER,
                onPositive = {
                    if (isDemo) {
                        DemoModeHelper.deleteDemoRequest(context, activeState.rowId)
                        UiStyleHelper.performStampSuccessHaptic(context)
                        dialog.dismiss()
                        refreshAfterWebEdit()
                        onRequestSaved?.invoke()
                        Toast.makeText(
                            context,
                            DemoModeHelper.str(context, R.string.ui_7de7c34c),
                            Toast.LENGTH_SHORT
                        ).show()
                        return@showConfirmBottomSheet
                    }
                    txtErr.visibility = View.GONE
                    setBusy(true)
                    activeFormJob?.cancel()
                    activeFormJob = scope.launch {
                        val delRes = NumeronRequestsApi.submitRequestForm(
                            context = context,
                            formState = activeState,
                            selectedTypeId = selectedTypeId,
                            isFullDay = isFullDay,
                            dateFromText = dateFrom.format(fmtDmy),
                            timeFromText = timeFrom.format(fmtHm),
                            dateToText = dateTo.format(fmtDmy),
                            timeToText = timeTo.format(fmtHm),
                            infoText = editInfo.text?.toString()?.trim().orEmpty(),
                            isDelete = true
                        )
                        if (!dialog.isShowing) return@launch
                        setBusy(false)
                        when (delRes) {
                            is RequestSubmitResult.Success -> {
                                NumeronApiClient.invalidatePeriodRequestCaches()
                                UiStyleHelper.performStampSuccessHaptic(context)
                                dialog.dismiss()
                                refreshAfterWebEdit()
                                onRequestSaved?.invoke()
                                Toast.makeText(
                                    context,
                                    DemoModeHelper.str(context, R.string.ui_7de7c34c),
                                    Toast.LENGTH_SHORT
                                ).show()
                            }
                            is RequestSubmitResult.Rejected -> {
                                UiStyleHelper.performStampErrorHaptic(context)
                                txtErr.text = delRes.message
                                txtErr.visibility = View.VISIBLE
                            }
                            is RequestSubmitResult.Failed -> {
                                UiStyleHelper.performStampErrorHaptic(context)
                                txtErr.text = delRes.message
                                txtErr.visibility = View.VISIBLE
                            }
                        }
                    }
                }
            )
        }

        if (activeState.canSave) {
            formBox.addView(btnSave, LayoutParams(LayoutParams.MATCH_PARENT, dp(46)))
        }
        if (activeState.canDelete) {
            formBox.addView(
                btnDelete,
                LayoutParams(LayoutParams.MATCH_PARENT, dp(42)).apply { topMargin = dp(8) }
            )
        }
    }

    fun launchSilentTokenRefreshIfNeeded(targetDate: LocalDate?, typeId: Int?) {
        if (!NumeronRequestsApi.needsFormTokenRefresh(context)) return
        silentRefreshJob?.cancel()
        silentRefreshJob = scope.launch {
            try {
                NumeronRequestsApi.fetchRequestFormState(
                    context = context,
                    requestId = null,
                    preselectedDate = targetDate,
                    preselectedTypeId = typeId
                )
            } catch (_: Exception) {
            }
        }
    }

    val instantMinDate = if (!isEdit) ShiftDomainUtils.resolveFirstAllowedNewRequestDateFromMemory(context) else null
    val instantDate = when {
        isEdit -> preselectedDate
        preselectedDate != null && instantMinDate != null && preselectedDate.isBefore(instantMinDate) -> instantMinDate
        preselectedDate != null -> preselectedDate
        else -> instantMinDate
    }
    val memCachedNewForm = if (!isEdit && instantMinDate != null) {
        NumeronRequestsApi.getMemoryCachedNewRequestFormTemplate(
            context = context,
            preselectedDate = instantDate,
            preselectedTypeId = preselectedTypeId
        )
    } else {
        null
    }

    dialog.show()

    if (isDemo) {
        val demoForm = DemoModeHelper.buildDemoRequestFormState(
            context = context,
            requestId = requestId,
            preselectedDate = preselectedDate,
            preselectedTypeId = preselectedTypeId
        )
        populateForm(demoForm, null, preselectedDate)
        return
    }

    if (memCachedNewForm != null) {
        populateForm(memCachedNewForm, instantMinDate, instantDate)
        launchSilentTokenRefreshIfNeeded(instantDate, memCachedNewForm.selectedTypeId)
    } else {
        activeFormJob = scope.launch {
            val resolvedMinDate = if (!isEdit) {
                instantMinDate ?: withContext(Dispatchers.IO) {
                    ShiftDomainUtils.resolveFirstAllowedNewRequestDate(context)
                }
            } else {
                null
            }
            if (!dialog.isShowing) return@launch
            val resolvedDate = when {
                isEdit -> preselectedDate
                preselectedDate != null && resolvedMinDate != null && preselectedDate.isBefore(resolvedMinDate) -> resolvedMinDate
                preselectedDate != null -> preselectedDate
                else -> resolvedMinDate
            }
            if (!isEdit) {
                val diskCached = withContext(Dispatchers.IO) {
                    NumeronRequestsApi.getCachedNewRequestFormTemplate(
                        context = context,
                        preselectedDate = resolvedDate,
                        preselectedTypeId = preselectedTypeId
                    )
                }
                if (!dialog.isShowing) return@launch
                if (diskCached != null) {
                    populateForm(diskCached, resolvedMinDate, resolvedDate)
                    launchSilentTokenRefreshIfNeeded(resolvedDate, diskCached.selectedTypeId)
                    return@launch
                }
            }
            val loaded = NumeronRequestsApi.fetchRequestFormState(
                context = context,
                requestId = requestId,
                preselectedDate = resolvedDate,
                preselectedTypeId = preselectedTypeId
            )
            if (!dialog.isShowing) return@launch
            if (loaded != null) {
                populateForm(loaded, resolvedMinDate, resolvedDate)
            } else {
                loadingBox.visibility = View.GONE
                formBox.visibility = View.VISIBLE
                val (errBg, errBd, errFg) = UiStyleHelper.negativeColors(context)
                formBox.addView(
                    TextView(context).apply {
                        text = DemoModeHelper.str(context, R.string.ui_42c00669)
                        setTextColor(UiStyleHelper.parseColorCached(errFg))
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
                        setTypeface(typeface, Typeface.BOLD)
                        background = UiStyleHelper.hairlineBg(context, errBg, 12f, errBd)
                        setPadding(dp(14), dp(12), dp(14), dp(12))
                    }
                )
            }
        }
    }
}
