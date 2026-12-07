#!/usr/bin/env python3
# Numeron Vuorovahti - Kaikkien varmistusdialogien yhtenäistäminen (patch.py)
#
# 1. UiStyleHelper.kt:
#    - Lisää ConfirmStyle (ACCENT, WARNING, DANGER) ja yhteisen
#      showConfirmBottomSheet()-apumetodin (yhtenäinen otsikko, tekstikoko 14sp,
#      tabularNums, nappijärjestys aina Peruuta vasemmalla / Vahvista oikealla,
#      nappikorkeus 44dp ja attachPressScale)
# 2. NativeStampView.kt:
#    - Korvaa etuajassa/vapaapäivänä leimauksen varmistusdialogin
#      UiStyleHelper.showConfirmBottomSheet(style = WARNING) -kutsulla
# 3. NativeRequestsFormSheet.kt:
#    - Korvaa toiveen poiston varmistusdialogin
#      UiStyleHelper.showConfirmBottomSheet(style = DANGER) -kutsulla
# 4. NativeStampFormSheet.kt:
#    - Korvaa leimauksen poiston varmistusdialogin
#      UiStyleHelper.showConfirmBottomSheet(style = DANGER) -kutsulla
# 5. NativeShiftsDialogs.kt:
#    - Korvaa jakson perustason nollaus-/poistovarmistuksen
#      UiStyleHelper.showConfirmBottomSheet()-kutsulla ja korjaa samalla
#      käänteisen nappijärjestyksen (Peruuta vasemmalle, Vahvista oikealle)
# 6. SettingsDialogComponents.kt:
#    - Ohjaa showConfirmSheet()-metodin suoraan UiStyleHelper.showConfirmBottomSheet()-kutsuun
#
# Huom: app/build.gradle.kts-versiota ei koroteta, koska .github/workflows/build.yml hoitaa versionkorotuksen.

import re
import sys
from pathlib import Path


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


def ensure_import_exact(text: str, import_line: str) -> str:
    if re.search(r"^" + re.escape(import_line) + r"\s*$", text, flags=re.MULTILINE):
        return text
    matches = list(re.finditer(r"^import [^\n]+$", text, flags=re.MULTILINE))
    if matches:
        last = matches[-1]
        return text[: last.end()] + "\n" + import_line + text[last.end() :]
    return import_line + "\n" + text


# 1. UiStyleHelper.kt
def patch_ui_style_helper(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    for imp in [
        "import android.graphics.Typeface",
        "import android.util.TypedValue",
        "import android.widget.Button",
    ]:
        text = ensure_import_exact(text, imp)

    old_tail = """        return DemoModeHelper.str(
            context,
            if (isCache) R.string.status_cached_at else R.string.status_updated_at,
            timePart
        )
    }
}"""

    new_tail = """        return DemoModeHelper.str(
            context,
            if (isCache) R.string.status_cached_at else R.string.status_updated_at,
            timePart
        )
    }

    enum class ConfirmStyle { ACCENT, WARNING, DANGER }

    fun showConfirmBottomSheet(
        context: Context,
        header: String,
        message: String,
        positiveLabel: String,
        negativeLabel: String = DemoModeHelper.str(context, R.string.ui_10cb154e),
        style: ConfirmStyle = ConfirmStyle.ACCENT,
        cancelable: Boolean = true,
        onPositive: () -> Unit,
        onNegative: (() -> Unit)? = null
    ) {
        val headerColorHex = when (style) {
            ConfirmStyle.DANGER -> negativeTextHex(context)
            ConfirmStyle.WARNING -> warningIconHex(context)
            ConfirmStyle.ACCENT -> accentHex(context)
        }
        val (gradStart, gradEnd) = when (style) {
            ConfirmStyle.DANGER -> "#DC2626" to "#B91C1C"
            ConfirmStyle.WARNING -> "#D97706" to "#B45309"
            ConfirmStyle.ACCENT -> "#2090D8" to "#1675B5"
        }

        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(context, 20), dp(context, 4), dp(context, 20), dp(context, 8))
        }
        root.addView(
            TextView(context).apply {
                text = header.uppercase()
                setTextColor(parseColorCached(headerColorHex))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                setTypeface(null, Typeface.BOLD)
                letterSpacing = 0.06f
            }
        )
        root.addView(
            TextView(context).apply {
                text = message
                setTextColor(parseColorCached(textSoftHex(context)))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                setPadding(0, dp(context, 8), 0, dp(context, 16))
                applyTabularNums(this)
            }
        )

        val dialog = createBottomSheetDialog(context, root)
        if (!cancelable) {
            dialog.setCancelable(false)
            dialog.setCanceledOnTouchOutside(false)
        }

        val row = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }
        val btnNeg = Button(context).apply {
            text = negativeLabel
            isAllCaps = false
            setTextColor(parseColorCached(textSecondaryHex(context)))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            background = rippleHairlineBg(context, headerCellHex(context), 12f)
            setOnClickListener {
                dialog.dismiss()
                onNegative?.invoke()
            }
        }
        val btnPos = Button(context).apply {
            text = positiveLabel
            isAllCaps = false
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            setTypeface(null, Typeface.BOLD)
            background = rippleGradientRoundedBg(context, gradStart, gradEnd, 12f)
            attachPressScale(this)
            setOnClickListener {
                dialog.dismiss()
                onPositive()
            }
        }
        row.addView(
            btnNeg,
            LinearLayout.LayoutParams(0, dp(context, 44), 1f).apply { marginEnd = dp(context, 8) }
        )
        row.addView(btnPos, LinearLayout.LayoutParams(0, dp(context, 44), 1f))
        root.addView(row)
        dialog.show()
    }
}"""

    if "fun showConfirmBottomSheet(" not in text and old_tail in text:
        text = text.replace(old_tail, new_tail, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] UiStyleHelper.kt: lisätty showConfirmBottomSheet()")
        return True
    print("  [OK - jo sovellettu] UiStyleHelper.kt")
    return False


# 2. NativeStampView.kt
def patch_native_stamp_view(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    old_block = """        if (needConfirm) {
            val root = LinearLayout(context).apply {
                orientation = VERTICAL
                setPadding(dp(20), dp(4), dp(20), dp(8))
            }
            val headerTxt = when {
                recentTime != null -> DemoModeHelper.str(context, R.string.ui_5896ebea)
                completedToday != null -> DemoModeHelper.str(context, R.string.ui_d30f5d41)
                earlyClockOut != null -> DemoModeHelper.str(context, R.string.ui_24eafef5)
                upcomingShiftStart != null -> DemoModeHelper.str(context, R.string.ui_74bab051)
                else -> DemoModeHelper.str(context, R.string.ui_21710f05)
            }
            val outTimeStr = completedToday?.outDt?.format(FMT_TIME).orEmpty()
            val bodyTxt = when {
                recentTime != null -> {
                    DemoModeHelper.str(context, R.string.stamp_confirm_recent, recentTime)
                }
                completedToday != null -> {
                    DemoModeHelper.str(context, R.string.stamp_confirm_completed_today, outTimeStr)
                }
                earlyClockOut != null -> {
                    val (remMins, endDt) = earlyClockOut
                    val endStr = endDt.format(FMT_TIME)
                    val remStr = formatDurationCompact(remMins)
                    DemoModeHelper.str(context, R.string.stamp_confirm_early_out, endStr, remStr)
                }
                upcomingShiftStart != null -> {
                    val startStr = upcomingShiftStart.format(FMT_TIME)
                    DemoModeHelper.str(context, R.string.stamp_confirm_early_in, startStr)
                }
                else -> {
                    DemoModeHelper.str(context, R.string.ui_49e624ac)
                }
            }
            root.addView(
                TextView(context).apply {
                    text = headerTxt
                    setTextColor(UiStyleHelper.parseColorCached(UiStyleHelper.warningIconHex(context)))
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                    setTypeface(null, Typeface.BOLD)
                    letterSpacing = 0.06f
                }
            )
            root.addView(
                TextView(context).apply {
                    text = bodyTxt
                    setTextColor(UiStyleHelper.parseColorCached(UiStyleHelper.textSoftHex(context)))
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f)
                    setPadding(0, dp(8), 0, dp(16))
                    UiStyleHelper.applyTabularNums(this)
                }
            )
            val dialog = UiStyleHelper.createBottomSheetDialog(context, root)
            val btnRow = LinearLayout(context).apply { orientation = HORIZONTAL }
            val btnCancel = Button(context).apply {
                text = DemoModeHelper.str(context, R.string.ui_10cb154e)
                isAllCaps = false
                setTextColor(UiStyleHelper.parseColorCached(UiStyleHelper.textSecondaryHex(context)))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                background = UiStyleHelper.rippleHairlineBg(context, UiStyleHelper.headerCellHex(context), 12f)
                setOnClickListener { dialog.dismiss() }
            }
            val btnConfirm = Button(context).apply {
                text = DemoModeHelper.str(context, R.string.ui_faead0f5)
                isAllCaps = false
                setTextColor(Color.WHITE)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                setTypeface(null, Typeface.BOLD)
                background = UiStyleHelper.rippleGradientRoundedBg(context, "#D97706", "#B45309", 12f)
                UiStyleHelper.attachPressScale(this)
                setOnClickListener {
                    dialog.dismiss()
                    executePunchNow()
                }
            }
            btnRow.addView(btnCancel, LayoutParams(0, dp(44), 1f).apply { marginEnd = dp(8) })
            btnRow.addView(btnConfirm, LayoutParams(0, dp(44), 1f))
            root.addView(btnRow)
            dialog.show()
            return
        }"""

    new_block = """        if (needConfirm) {
            val headerTxt = when {
                recentTime != null -> DemoModeHelper.str(context, R.string.ui_5896ebea)
                completedToday != null -> DemoModeHelper.str(context, R.string.ui_d30f5d41)
                earlyClockOut != null -> DemoModeHelper.str(context, R.string.ui_24eafef5)
                upcomingShiftStart != null -> DemoModeHelper.str(context, R.string.ui_74bab051)
                else -> DemoModeHelper.str(context, R.string.ui_21710f05)
            }
            val outTimeStr = completedToday?.outDt?.format(FMT_TIME).orEmpty()
            val bodyTxt = when {
                recentTime != null -> {
                    DemoModeHelper.str(context, R.string.stamp_confirm_recent, recentTime)
                }
                completedToday != null -> {
                    DemoModeHelper.str(context, R.string.stamp_confirm_completed_today, outTimeStr)
                }
                earlyClockOut != null -> {
                    val (remMins, endDt) = earlyClockOut
                    val endStr = endDt.format(FMT_TIME)
                    val remStr = formatDurationCompact(remMins)
                    DemoModeHelper.str(context, R.string.stamp_confirm_early_out, endStr, remStr)
                }
                upcomingShiftStart != null -> {
                    val startStr = upcomingShiftStart.format(FMT_TIME)
                    DemoModeHelper.str(context, R.string.stamp_confirm_early_in, startStr)
                }
                else -> {
                    DemoModeHelper.str(context, R.string.ui_49e624ac)
                }
            }
            UiStyleHelper.showConfirmBottomSheet(
                context = context,
                header = headerTxt,
                message = bodyTxt,
                positiveLabel = DemoModeHelper.str(context, R.string.ui_faead0f5),
                style = UiStyleHelper.ConfirmStyle.WARNING,
                onPositive = { executePunchNow() }
            )
            return
        }"""

    if old_block in text:
        text = text.replace(old_block, new_block, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] NativeStampView.kt: showConfirmBottomSheet()")
        return True
    print("  [OK - jo sovellettu] NativeStampView.kt")
    return False


# 3. NativeRequestsFormSheet.kt
def patch_native_requests_form_sheet(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    old_block = """        btnDelete.setOnClickListener {
            UiStyleHelper.performTickHaptic(it)
            val confirmRoot = LinearLayout(context).apply {
                orientation = VERTICAL
                setPadding(dp(20), dp(4), dp(20), dp(8))
            }
            confirmRoot.addView(
                TextView(context).apply {
                    text = DemoModeHelper.str(context, R.string.ui_be4a5692)
                    setTextColor(UiStyleHelper.parseColorCached(UiStyleHelper.negativeTextHex(context)))
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                    setTypeface(null, Typeface.BOLD)
                    letterSpacing = 0.06f
                }
            )
            confirmRoot.addView(
                TextView(context).apply {
                    text = DemoModeHelper.str(context, R.string.ui_e417068c)
                    setTextColor(secondaryColor)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                    setPadding(0, dp(8), 0, dp(16))
                }
            )
            val confirmSheet = UiStyleHelper.createBottomSheetDialog(context, confirmRoot)
            val cRow = LinearLayout(context).apply { orientation = HORIZONTAL }
            val bNo = Button(context).apply {
                text = DemoModeHelper.str(context, R.string.ui_10cb154e)
                isAllCaps = false
                setTextColor(secondaryColor)
                background = UiStyleHelper.rippleHairlineBg(context, btnBg, 12f)
                setOnClickListener { confirmSheet.dismiss() }
            }
            val bYes = Button(context).apply {
                text = DemoModeHelper.str(context, R.string.ui_f8c6aad9)
                isAllCaps = false
                setTextColor(Color.WHITE)
                setTypeface(null, Typeface.BOLD)
                background = UiStyleHelper.rippleGradientRoundedBg(context, "#DC2626", "#B91C1C", 12f)
                setOnClickListener {
                    confirmSheet.dismiss()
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
            }
            cRow.addView(bNo, LayoutParams(0, dp(44), 1f).apply { marginEnd = dp(8) })
            cRow.addView(bYes, LayoutParams(0, dp(44), 1f))
            confirmRoot.addView(cRow)
            confirmSheet.show()
        }"""

    new_block = """        btnDelete.setOnClickListener {
            UiStyleHelper.performTickHaptic(it)
            UiStyleHelper.showConfirmBottomSheet(
                context = context,
                header = DemoModeHelper.str(context, R.string.ui_be4a5692),
                message = DemoModeHelper.str(context, R.string.ui_e417068c),
                positiveLabel = DemoModeHelper.str(context, R.string.ui_f8c6aad9),
                style = UiStyleHelper.ConfirmStyle.DANGER,
                onPositive = {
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
        }"""

    if old_block in text:
        text = text.replace(old_block, new_block, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] NativeRequestsFormSheet.kt: showConfirmBottomSheet()")
        return True
    print("  [OK - jo sovellettu] NativeRequestsFormSheet.kt")
    return False


# 4. NativeStampFormSheet.kt
def patch_native_stamp_form_sheet(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    old_block = """            UiStyleHelper.performTickHaptic(it)
            val confirmRoot = LinearLayout(context).apply {
                orientation = VERTICAL
                setPadding(dp(20), dp(4), dp(20), dp(8))
            }
            confirmRoot.addView(
                TextView(context).apply {
                    text = DemoModeHelper.str(context, R.string.ui_12218c3f)
                    setTextColor(UiStyleHelper.parseColorCached(UiStyleHelper.negativeTextHex(context)))
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                    setTypeface(null, Typeface.BOLD)
                    letterSpacing = 0.06f
                }
            )
            confirmRoot.addView(
                TextView(context).apply {
                    text = DemoModeHelper.str(context, R.string.ui_df0d8d68)
                    setTextColor(secondaryColor)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                    setPadding(0, dp(8), 0, dp(16))
                }
            )
            val confirmSheet = UiStyleHelper.createBottomSheetDialog(context, confirmRoot)
            val cRow = LinearLayout(context).apply { orientation = HORIZONTAL }
            val bNo = Button(context).apply {
                text = DemoModeHelper.str(context, R.string.ui_10cb154e)
                isAllCaps = false
                setTextColor(secondaryColor)
                background = UiStyleHelper.rippleHairlineBg(context, btnBg, 12f)
                setOnClickListener { confirmSheet.dismiss() }
            }
            val bYes = Button(context).apply {
                text = DemoModeHelper.str(context, R.string.ui_f8c6aad9)
                isAllCaps = false
                setTextColor(Color.WHITE)
                setTypeface(null, Typeface.BOLD)
                background = UiStyleHelper.rippleGradientRoundedBg(context, "#DC2626", "#B91C1C", 12f)
                setOnClickListener {
                    confirmSheet.dismiss()
                    txtSheetError.visibility = View.GONE
                    setSheetBusy(true)
                    activeStampSheetJob?.cancel()
                    activeStampSheetJob = scope.launch deleteStampJob@{
                        val delRes = NumeronApiClient.deleteStamp(context, panelState.stampId, note)
                        if (!dialog.isShowing) return@deleteStampJob
                        setSheetBusy(false)
                        when (delRes) {
                            is StampSubmitResult.Success -> {
                                UiStyleHelper.performStampSuccessHaptic(context)
                                dialog.dismiss()
                                delRes.updatedState?.let {
                                    currentState = it
                                    lastNetworkFetchMs = System.currentTimeMillis()
                                    renderStateIfChanged(it, forceRender = true)
                                } ?: loadState(forceNetwork = true, fromSwipe = false)
                                ShiftWidgetProvider.updateAllWidgets(context)
                                QuickStampTileService.requestTileUpdate(context)
                                Toast.makeText(
                                    context,
                                    DemoModeHelper.str(context, R.string.ui_4d6f1f6b),
                                    Toast.LENGTH_SHORT
                                ).show()
                            }
                            is StampSubmitResult.ValidationRejected -> {
                                UiStyleHelper.performStampErrorHaptic(context)
                                txtSheetError.text = delRes.message
                                txtSheetError.visibility = View.VISIBLE
                            }
                            is StampSubmitResult.Failed -> {
                                UiStyleHelper.performStampErrorHaptic(context)
                                txtSheetError.text = delRes.message
                                txtSheetError.visibility = View.VISIBLE
                            }
                            else -> {}
                        }
                    }
                }
            }
            cRow.addView(bNo, LayoutParams(0, dp(44), 1f).apply { marginEnd = dp(8) })
            cRow.addView(bYes, LayoutParams(0, dp(44), 1f))
            confirmRoot.addView(cRow)
            confirmSheet.show()"""

    new_block = """            UiStyleHelper.performTickHaptic(it)
            UiStyleHelper.showConfirmBottomSheet(
                context = context,
                header = DemoModeHelper.str(context, R.string.ui_12218c3f),
                message = DemoModeHelper.str(context, R.string.ui_df0d8d68),
                positiveLabel = DemoModeHelper.str(context, R.string.ui_f8c6aad9),
                style = UiStyleHelper.ConfirmStyle.DANGER,
                onPositive = {
                    txtSheetError.visibility = View.GONE
                    setSheetBusy(true)
                    activeStampSheetJob?.cancel()
                    activeStampSheetJob = scope.launch deleteStampJob@{
                        val delRes = NumeronApiClient.deleteStamp(context, panelState.stampId, note)
                        if (!dialog.isShowing) return@deleteStampJob
                        setSheetBusy(false)
                        when (delRes) {
                            is StampSubmitResult.Success -> {
                                UiStyleHelper.performStampSuccessHaptic(context)
                                dialog.dismiss()
                                delRes.updatedState?.let {
                                    currentState = it
                                    lastNetworkFetchMs = System.currentTimeMillis()
                                    renderStateIfChanged(it, forceRender = true)
                                } ?: loadState(forceNetwork = true, fromSwipe = false)
                                ShiftWidgetProvider.updateAllWidgets(context)
                                QuickStampTileService.requestTileUpdate(context)
                                Toast.makeText(
                                    context,
                                    DemoModeHelper.str(context, R.string.ui_4d6f1f6b),
                                    Toast.LENGTH_SHORT
                                ).show()
                            }
                            is StampSubmitResult.ValidationRejected -> {
                                UiStyleHelper.performStampErrorHaptic(context)
                                txtSheetError.text = delRes.message
                                txtSheetError.visibility = View.VISIBLE
                            }
                            is StampSubmitResult.Failed -> {
                                UiStyleHelper.performStampErrorHaptic(context)
                                txtSheetError.text = delRes.message
                                txtSheetError.visibility = View.VISIBLE
                            }
                            else -> {}
                        }
                    }
                }
            )"""

    if old_block in text:
        text = text.replace(old_block, new_block, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] NativeStampFormSheet.kt: showConfirmBottomSheet()")
        return True
    print("  [OK - jo sovellettu] NativeStampFormSheet.kt")
    return False


# 5. NativeShiftsDialogs.kt
def patch_native_shifts_dialogs(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    old_block = """            fun showBalanceConfirmDialog(isRemove: Boolean) {
                val cRoot = LinearLayout(context).apply {
                    orientation = VERTICAL
                    setPadding(dp(20), dp(4), dp(20), dp(6))
                }
                cRoot.addView(
                    TextView(context).apply {
                        text = if (isRemove) {
                            DemoModeHelper.str(context, R.string.ui_cd7983f8)
                        } else {
                            DemoModeHelper.str(context, R.string.ui_f4804d6a)
                        }
                        setTextColor(
                            UiStyleHelper.parseColorCached(
                                if (isRemove) UiStyleHelper.negativeTextHex(context) else UiStyleHelper.accentHex(context)
                            )
                        )
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                        setTypeface(null, Typeface.BOLD)
                        letterSpacing = 0.06f
                    }
                )
                cRoot.addView(
                    TextView(context).apply {
                        text = if (isRemove) {
                            DemoModeHelper.str(context, R.string.ui_949e0355)
                        } else {
                            DemoModeHelper.str(context, R.string.ui_5a92e504)
                        }
                        setTextColor(UiStyleHelper.parseColorCached(UiStyleHelper.textSecondaryHex(context)))
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
                        setPadding(0, dp(8), 0, dp(14))
                        UiStyleHelper.applyTabularNums(this)
                    }
                )
                val cDialog = UiStyleHelper.createBottomSheetDialog(context, cRoot)
                val cRow = LinearLayout(context).apply {
                    orientation = HORIZONTAL
                }
                val btnConfirm = Button(context).apply {
                    text = if (isRemove) {
                        DemoModeHelper.str(context, R.string.ui_c97714bb)
                    } else {
                        DemoModeHelper.str(context, R.string.ui_23e7274c)
                    }
                    isAllCaps = false
                    setTextColor(Color.WHITE)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
                    setTypeface(null, Typeface.BOLD)
                    background = if (isRemove) {
                        UiStyleHelper.rippleGradientRoundedBg(context, "#DC2626", "#991B1B", 12f)
                    } else {
                        UiStyleHelper.rippleGradientRoundedBg(context, "#2090D8", "#1675B5", 12f)
                    }
                    setOnClickListener {
                        cDialog.dismiss()
                        if (isRemove) {
                            PeriodBalanceManager.removeBaseline(context, periodStart)
                            dialog.dismiss()
                            renderCalendarGridIfChanged(forceRender = true)
                            Toast.makeText(
                                context,
                                DemoModeHelper.str(context, R.string.ui_55e9c185),
                                Toast.LENGTH_SHORT
                            ).show()
                        } else if (PeriodBalanceManager.saveManualBaseline(context, periodStart, periodEnd, combinedMap)) {
                            dialog.dismiss()
                            renderCalendarGridIfChanged(forceRender = true)
                            Toast.makeText(
                                context,
                                DemoModeHelper.str(context, R.string.ui_b05daec9),
                                Toast.LENGTH_SHORT
                            ).show()
                        }
                    }
                }
                val btnCancel = Button(context).apply {
                    text = DemoModeHelper.str(context, R.string.ui_10cb154e)
                    isAllCaps = false
                    setTextColor(UiStyleHelper.parseColorCached(UiStyleHelper.textMutedHex(context)))
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
                    background = UiStyleHelper.rippleHairlineBg(context, btnBg, 12f)
                    setOnClickListener { cDialog.dismiss() }
                }
                cRow.addView(btnConfirm, LayoutParams(0, dp(42), 1f).apply { marginEnd = dp(8) })
                cRow.addView(btnCancel, LayoutParams(0, dp(42), 1f))
                cRoot.addView(cRow)
                cDialog.show()
            }"""

    new_block = """            fun showBalanceConfirmDialog(isRemove: Boolean) {
                UiStyleHelper.showConfirmBottomSheet(
                    context = context,
                    header = if (isRemove) {
                        DemoModeHelper.str(context, R.string.ui_cd7983f8)
                    } else {
                        DemoModeHelper.str(context, R.string.ui_f4804d6a)
                    },
                    message = if (isRemove) {
                        DemoModeHelper.str(context, R.string.ui_949e0355)
                    } else {
                        DemoModeHelper.str(context, R.string.ui_5a92e504)
                    },
                    positiveLabel = if (isRemove) {
                        DemoModeHelper.str(context, R.string.ui_c97714bb)
                    } else {
                        DemoModeHelper.str(context, R.string.ui_23e7274c)
                    },
                    style = if (isRemove) UiStyleHelper.ConfirmStyle.DANGER else UiStyleHelper.ConfirmStyle.ACCENT,
                    onPositive = {
                        if (isRemove) {
                            PeriodBalanceManager.removeBaseline(context, periodStart)
                            dialog.dismiss()
                            renderCalendarGridIfChanged(forceRender = true)
                            Toast.makeText(
                                context,
                                DemoModeHelper.str(context, R.string.ui_55e9c185),
                                Toast.LENGTH_SHORT
                            ).show()
                        } else if (PeriodBalanceManager.saveManualBaseline(context, periodStart, periodEnd, combinedMap)) {
                            dialog.dismiss()
                            renderCalendarGridIfChanged(forceRender = true)
                            Toast.makeText(
                                context,
                                DemoModeHelper.str(context, R.string.ui_b05daec9),
                                Toast.LENGTH_SHORT
                            ).show()
                        }
                    }
                )
            }"""

    if old_block in text:
        text = text.replace(old_block, new_block, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] NativeShiftsDialogs.kt: showConfirmBottomSheet() & yhtenäinen nappijärjestys")
        return True
    print("  [OK - jo sovellettu] NativeShiftsDialogs.kt")
    return False


# 6. SettingsDialogComponents.kt
def patch_settings_dialog_components(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    old_block = """    fun showConfirmSheet(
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
    }"""

    new_block = """    fun showConfirmSheet(
        header: String,
        message: String,
        positiveLabel: String,
        negativeLabel: String,
        positiveDanger: Boolean,
        onPositive: () -> Unit,
        onNegative: () -> Unit
    ) {
        UiStyleHelper.showConfirmBottomSheet(
            context = context,
            header = header,
            message = message,
            positiveLabel = positiveLabel,
            negativeLabel = negativeLabel,
            style = if (positiveDanger) UiStyleHelper.ConfirmStyle.DANGER else UiStyleHelper.ConfirmStyle.ACCENT,
            cancelable = false,
            onPositive = onPositive,
            onNegative = onNegative
        )
    }"""

    if old_block in text:
        text = text.replace(old_block, new_block, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] SettingsDialogComponents.kt: showConfirmSheet() -> showConfirmBottomSheet()")
        return True
    print("  [OK - jo sovellettu] SettingsDialogComponents.kt")
    return False




# 7. NativeRequestsView.kt: poista Poistetut-välilehti, suodata aktiiviset pois Menneet-välilehdeltä,
#    tyhjän tilan ohjeistus sekä haku- ja suodatustoiminto (status, vuosi, tyyppi, teksti)
def patch_native_requests_view_structure(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    for imp in [
        "import android.graphics.Color",
        "import android.text.Editable",
        "import android.text.TextWatcher",
        "import android.widget.EditText",
        "import android.widget.HorizontalScrollView",
    ]:
        text = ensure_import_exact(text, imp)

    text = text.replace("    private val btnFilterRemoved: Button\n", "")
    text = text.replace('        btnFilterRemoved = makeFilterButton("removed")\n', "")
    text = text.replace("        filterSegmentBar.addSegmentButton(btnFilterRemoved, heightDp = 34)\n", "")
    text = text.replace("        btnFilterRemoved.text = DemoModeHelper.str(context, R.string.ui_573b3088)\n", "")
    text = text.replace('val order = listOf("active", "old", "removed")', 'val order = listOf("active", "old")')

    old_update_styles = """        val idx = when (currentFilter) {
            "old" -> 1
            "removed" -> 2
            else -> 0
        }"""
    new_update_styles = """        val idx = when (currentFilter) {
            "old" -> 1
            else -> 0
        }"""
    if old_update_styles in text:
        text = text.replace(old_update_styles, new_update_styles, 1)

    # Add search/filter state fields + btnSearch
    old_state_fields = """    private val btnRefresh: ImageButton"""
    new_state_fields = """    private var searchQuery: String = ""
    private var statusFilterCode: Int? = null
    private var yearFilter: Int? = null
    private var typeFilter: String? = null

    private val btnSearch: ImageButton
    private val btnRefresh: ImageButton"""
    if "private val btnSearch: ImageButton" not in text and old_state_fields in text:
        text = text.replace(old_state_fields, new_state_fields, 1)

    # Add btnSearch in titleRow right before btnRefresh
    old_refresh_init = """        btnRefresh = ImageButton(context).apply {"""
    new_search_and_refresh = """        btnSearch = ImageButton(context).apply {
            scaleType = ImageView.ScaleType.CENTER
            setPadding(0, 0, 0, 0)
            contentDescription = DemoModeHelper.str(context, R.string.req_filter_title)
            setOnClickListener {
                UiStyleHelper.performTickHaptic(it)
                openFilterSheet()
            }
        }
        titleRow.addView(
            btnSearch,
            LayoutParams(dp(38), dp(38)).apply {
                marginEnd = dp(8)
            }
        )

        btnRefresh = ImageButton(context).apply {"""
    if "btnSearch = ImageButton(context)" not in text and old_refresh_init in text:
        text = text.replace(old_refresh_init, new_search_and_refresh, 1)

    # Style btnSearch in applyThemeColors
    old_refresh_theme = """        btnRefresh.setImageDrawable(UiStyleHelper.tintedIconDrawable(context, R.drawable.ic_refresh, accent))
        btnRefresh.background = UiStyleHelper.rippleHairlineBg(context, headerBtn, 99f, strokeHex = null)"""
    new_refresh_theme = """        btnRefresh.setImageDrawable(UiStyleHelper.tintedIconDrawable(context, R.drawable.ic_refresh, accent))
        btnRefresh.background = UiStyleHelper.rippleHairlineBg(context, headerBtn, 99f, strokeHex = null)
        updateSearchButtonStyle()"""
    if "updateSearchButtonStyle()" not in text and old_refresh_theme in text:
        text = text.replace(old_refresh_theme, new_refresh_theme, 1)

    # Update renderRequests: filter activeIds on "old", apply search/status/year/type filters,
    # show filter summary bar + improved empty state
    old_empty = """    private fun renderRequests(items: List<PersonRequestItem>) {
        listContainer.removeAllViews()
        val cardHex = UiStyleHelper.cardHex(context)
        val mutedColor = UiStyleHelper.parseColorCached(UiStyleHelper.textMutedHex(context))

        if (items.isEmpty()) {
            val emptyCard = TextView(context).apply {
                text = DemoModeHelper.str(context, R.string.ui_e27aa8ff)
                setTextColor(mutedColor)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                gravity = Gravity.CENTER
                background = UiStyleHelper.cardCornerAccentBg(context, cardHex, 16f, UiStyleHelper.accentHex(context), strong = false)
                setPadding(dp(16), dp(26), dp(16), dp(26))
            }
            listContainer.addView(emptyCard, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
            return
        }"""

    new_empty = """    private fun hasActiveRequestFilters(): Boolean =
        searchQuery.isNotBlank() || statusFilterCode != null || yearFilter != null || typeFilter != null

    private fun clearRequestFilters() {
        searchQuery = ""
        statusFilterCode = null
        yearFilter = null
        typeFilter = null
        updateSearchButtonStyle()
        lastRenderedItems?.let { renderRequests(it) }
    }

    private fun updateSearchButtonStyle() {
        val headerBtn = UiStyleHelper.headerCellHex(context)
        val accent = UiStyleHelper.accentHex(context)
        if (hasActiveRequestFilters()) {
            btnSearch.setImageDrawable(UiStyleHelper.tintedIconDrawable(context, R.drawable.ic_search, "#FFFFFF"))
            btnSearch.background = UiStyleHelper.rippleGradientRoundedBg(context, "#2090D8", "#1675B5", 99f)
        } else {
            btnSearch.setImageDrawable(UiStyleHelper.tintedIconDrawable(context, R.drawable.ic_search, accent))
            btnSearch.background = UiStyleHelper.rippleHairlineBg(context, headerBtn, 99f, strokeHex = null)
        }
    }

    private fun baseTabItems(rawItems: List<PersonRequestItem>): List<PersonRequestItem> {
        if (currentFilter != "old") return rawItems
        val activeIds = memoryByFilter["active"]?.first?.mapTo(HashSet()) { it.id }.orEmpty()
        return if (activeIds.isNotEmpty()) rawItems.filterNot { it.id in activeIds } else rawItems
    }

    private fun applyRequestFilters(baseItems: List<PersonRequestItem>): List<PersonRequestItem> {
        val q = searchQuery.trim().lowercase()
        return baseItems.filter { item ->
            val okStatus = statusFilterCode == null ||
                ShiftRequestsHelper.resolveStatusCode(item.statusCode, item.statusDescription) == statusFilterCode
            val okYear = yearFilter == null ||
                item.dateFrom?.year == yearFilter ||
                item.dateTo?.year == yearFilter
            val okType = typeFilter == null || item.type.equals(typeFilter, ignoreCase = true)
            val okQuery = q.isEmpty() ||
                item.type.lowercase().contains(q) ||
                item.info.lowercase().contains(q) ||
                item.approvedBy.lowercase().contains(q) ||
                item.statusDescription.lowercase().contains(q)
            okStatus && okYear && okType && okQuery
        }
    }

    private fun openFilterSheet() {
        val baseItems = baseTabItems(lastRenderedItems.orEmpty())
        val accentHex = UiStyleHelper.accentHex(context)
        val primaryColor = UiStyleHelper.parseColorCached(UiStyleHelper.textPrimaryHex(context))
        val secondaryColor = UiStyleHelper.parseColorCached(UiStyleHelper.textSecondaryHex(context))
        val mutedColor = UiStyleHelper.parseColorCached(UiStyleHelper.textMutedHex(context))
        val chipBg = UiStyleHelper.headerCellHex(context)

        val root = LinearLayout(context).apply {
            orientation = VERTICAL
            setPadding(dp(20), dp(4), dp(20), dp(12))
        }

        val headerRow = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        headerRow.addView(
            TextView(context).apply {
                text = DemoModeHelper.str(context, R.string.req_filter_title)
                setTextColor(primaryColor)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 17f)
                setTypeface(null, Typeface.BOLD)
            },
            LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f)
        )
        val btnClearTop = Button(context).apply {
            text = DemoModeHelper.str(context, R.string.req_filter_clear)
            isAllCaps = false
            setTextColor(UiStyleHelper.parseColorCached(accentHex))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            setTypeface(null, Typeface.BOLD)
            background = UiStyleHelper.rippleHairlineBg(context, chipBg, 10f)
            setPadding(dp(12), dp(2), dp(12), dp(2))
            minHeight = 0
            minimumHeight = dp(32)
            visibility = if (hasActiveRequestFilters()) View.VISIBLE else View.GONE
        }
        headerRow.addView(btnClearTop, LayoutParams(LayoutParams.WRAP_CONTENT, dp(32)))
        root.addView(headerRow, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

        val editSearch = EditText(context).apply {
            hint = DemoModeHelper.str(context, R.string.req_filter_search_hint)
            setText(searchQuery)
            setSelection(searchQuery.length)
            setTextColor(primaryColor)
            setHintTextColor(mutedColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            isSingleLine = true
            background = UiStyleHelper.hairlineBg(context, UiStyleHelper.cardAltHex(context), 12f, UiStyleHelper.hairlineHex(context))
            setPadding(dp(12), dp(10), dp(12), dp(10))
        }
        root.addView(
            editSearch,
            LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { topMargin = dp(12) }
        )

        fun addSectionLabel(textStr: String) {
            root.addView(
                TextView(context).apply {
                    text = textStr.uppercase()
                    setTextColor(mutedColor)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                    setTypeface(null, Typeface.BOLD)
                    letterSpacing = 0.06f
                    setPadding(dp(2), dp(14), 0, dp(6))
                }
            )
        }

        val chipRefreshers = mutableListOf<() -> Unit>()
        fun notifyFiltersChanged() {
            updateSearchButtonStyle()
            btnClearTop.visibility = if (hasActiveRequestFilters()) View.VISIBLE else View.GONE
            chipRefreshers.forEach { it() }
            lastRenderedItems?.let { renderRequests(it) }
        }

        fun <T> addChipRow(options: List<Pair<T?, String>>, getSelected: () -> T?, onSelect: (T?) -> Unit) {
            val hsv = HorizontalScrollView(context).apply { isHorizontalScrollBarEnabled = false }
            val row = LinearLayout(context).apply { orientation = HORIZONTAL }
            val btns = mutableListOf<Pair<T?, Button>>()
            for ((value, label) in options) {
                val b = Button(context).apply {
                    text = label
                    isAllCaps = false
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                    setPadding(dp(12), dp(4), dp(12), dp(4))
                    minHeight = 0
                    minimumHeight = dp(34)
                    setOnClickListener {
                        UiStyleHelper.performTickHaptic(it)
                        onSelect(value)
                        notifyFiltersChanged()
                    }
                }
                row.addView(b, LayoutParams(LayoutParams.WRAP_CONTENT, dp(34)).apply { marginEnd = dp(8) })
                btns.add(value to b)
            }
            val refreshRow = {
                val sel = getSelected()
                for ((value, b) in btns) {
                    val active = (value == sel)
                    b.setTextColor(if (active) Color.WHITE else secondaryColor)
                    b.setTypeface(null, if (active) Typeface.BOLD else Typeface.NORMAL)
                    b.background = if (active) {
                        UiStyleHelper.rippleGradientRoundedBg(context, "#2090D8", "#1675B5", 99f)
                    } else {
                        UiStyleHelper.rippleHairlineBg(context, chipBg, 99f)
                    }
                }
            }
            refreshRow()
            chipRefreshers.add(refreshRow)
            hsv.addView(row)
            root.addView(hsv, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        }

        val allLabel = DemoModeHelper.str(context, R.string.req_filter_all)
        addSectionLabel(DemoModeHelper.str(context, R.string.req_filter_status))
        val statusOptions = mutableListOf<Pair<Int?, String>>(
            null to allLabel,
            10 to DemoModeHelper.str(context, R.string.req_status_pending),
            50 to DemoModeHelper.str(context, R.string.req_status_approved),
            80 to DemoModeHelper.str(context, R.string.req_status_rejected)
        )
        if (baseItems.any { ShiftRequestsHelper.resolveStatusCode(it.statusCode, it.statusDescription) == 40 }) {
            statusOptions.add(40 to DemoModeHelper.str(context, R.string.req_status_partial))
        }
        addChipRow(statusOptions, { statusFilterCode }, { statusFilterCode = it })

        val years = baseItems.mapNotNull { it.dateFrom?.year ?: it.dateTo?.year }.distinct().sortedDescending()
        if (years.isNotEmpty()) {
            addSectionLabel(DemoModeHelper.str(context, R.string.req_filter_year))
            val yearOptions = mutableListOf<Pair<Int?, String>>(null to allLabel)
            years.forEach { y -> yearOptions.add(y to y.toString()) }
            addChipRow(yearOptions, { yearFilter }, { yearFilter = it })
        }

        val types = baseItems.map { it.type.trim() }.filter { it.isNotEmpty() }.distinct().sorted()
        if (types.size > 1) {
            addSectionLabel(DemoModeHelper.str(context, R.string.req_filter_type))
            val typeOptions = mutableListOf<Pair<String?, String>>(null to allLabel)
            types.forEach { t -> typeOptions.add(t to t) }
            addChipRow(typeOptions, { typeFilter }, { typeFilter = it })
        }

        val dialog = UiStyleHelper.createBottomSheetDialog(context, root, accentHex = accentHex)

        editSearch.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                searchQuery = s?.toString().orEmpty()
                notifyFiltersChanged()
            }
            override fun afterTextChanged(s: Editable?) {}
        })

        btnClearTop.setOnClickListener {
            UiStyleHelper.performTickHaptic(it)
            searchQuery = ""
            statusFilterCode = null
            yearFilter = null
            typeFilter = null
            editSearch.setText("")
            notifyFiltersChanged()
        }

        val btnDone = Button(context).apply {
            text = DemoModeHelper.str(context, R.string.req_filter_done)
            isAllCaps = false
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            setTypeface(null, Typeface.BOLD)
            background = UiStyleHelper.rippleGradientRoundedBg(context, "#2090D8", "#1675B5", 12f)
            UiStyleHelper.attachPressScale(this)
            setOnClickListener { dialog.dismiss() }
        }
        root.addView(btnDone, LayoutParams(LayoutParams.MATCH_PARENT, dp(44)).apply { topMargin = dp(18) })
        dialog.show()
    }

    private fun renderRequests(rawItems: List<PersonRequestItem>) {
        val baseItems = baseTabItems(rawItems)
        val filteredActive = hasActiveRequestFilters()
        val items = if (filteredActive) applyRequestFilters(baseItems) else baseItems

        listContainer.removeAllViews()
        val cardHex = UiStyleHelper.cardHex(context)
        val mutedColor = UiStyleHelper.parseColorCached(UiStyleHelper.textMutedHex(context))
        val filterAccentHex = UiStyleHelper.accentHex(context)

        if (filteredActive) {
            val bar = LinearLayout(context).apply {
                orientation = HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = UiStyleHelper.hairlineBg(context, UiStyleHelper.cardAltHex(context), 12f, UiStyleHelper.hairlineHex(context))
                setPadding(dp(12), dp(8), dp(8), dp(8))
            }
            bar.addView(
                TextView(context).apply {
                    text = DemoModeHelper.str(context, R.string.req_filter_active_count, items.size, baseItems.size)
                    setTextColor(UiStyleHelper.parseColorCached(UiStyleHelper.textSecondaryHex(context)))
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                    UiStyleHelper.applyTabularNums(this)
                },
                LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f)
            )
            bar.addView(
                Button(context).apply {
                    text = DemoModeHelper.str(context, R.string.req_filter_clear)
                    isAllCaps = false
                    setTextColor(UiStyleHelper.parseColorCached(filterAccentHex))
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                    setTypeface(null, Typeface.BOLD)
                    background = UiStyleHelper.rippleHairlineBg(context, UiStyleHelper.headerCellHex(context), 8f)
                    setPadding(dp(10), dp(2), dp(10), dp(2))
                    minHeight = 0
                    minimumHeight = dp(30)
                    setOnClickListener {
                        UiStyleHelper.performTickHaptic(it)
                        clearRequestFilters()
                    }
                },
                LayoutParams(LayoutParams.WRAP_CONTENT, dp(30))
            )
            listContainer.addView(bar, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(10) })
        }

        if (items.isEmpty()) {
            val emptyCard = LinearLayout(context).apply {
                orientation = VERTICAL
                gravity = Gravity.CENTER_HORIZONTAL
                background = UiStyleHelper.cardCornerAccentBg(context, cardHex, 16f, filterAccentHex, strong = false)
                setPadding(dp(18), dp(24), dp(18), dp(24))
            }
            emptyCard.addView(
                TextView(context).apply {
                    text = if (filteredActive) {
                        DemoModeHelper.str(context, R.string.req_filter_no_matches)
                    } else {
                        DemoModeHelper.str(context, R.string.ui_e27aa8ff)
                    }
                    setTextColor(UiStyleHelper.parseColorCached(UiStyleHelper.textPrimaryHex(context)))
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f)
                    setTypeface(null, Typeface.BOLD)
                    gravity = Gravity.CENTER
                }
            )
            if (!filteredActive && currentFilter == "active") {
                emptyCard.addView(
                    TextView(context).apply {
                        text = DemoModeHelper.str(context, R.string.req_empty_hint_active)
                        setTextColor(mutedColor)
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                        gravity = Gravity.CENTER
                        setPadding(0, dp(6), 0, 0)
                    }
                )
            }
            listContainer.addView(emptyCard, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
            return
        }"""

    if "private fun openFilterSheet()" not in text and old_empty in text:
        text = text.replace(old_empty, new_empty, 1)
    else:
        # Korjaa aiemman ajon jäljiltä päällekkäinen val accentHex renderRequests()-funktiossa
        dup_top = """        val cardHex = UiStyleHelper.cardHex(context)
        val mutedColor = UiStyleHelper.parseColorCached(UiStyleHelper.textMutedHex(context))
        val accentHex = UiStyleHelper.accentHex(context)"""
        if dup_top in text:
            text = text.replace(
                dup_top,
                """        val cardHex = UiStyleHelper.cardHex(context)
        val mutedColor = UiStyleHelper.parseColorCached(UiStyleHelper.textMutedHex(context))
        val filterAccentHex = UiStyleHelper.accentHex(context)""",
                1,
            )
            text = text.replace(
                "setTextColor(UiStyleHelper.parseColorCached(accentHex))\n                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)",
                "setTextColor(UiStyleHelper.parseColorCached(filterAccentHex))\n                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)",
                1,
            )
            text = text.replace(
                "background = UiStyleHelper.cardCornerAccentBg(context, cardHex, 16f, accentHex, strong = false)",
                "background = UiStyleHelper.cardCornerAccentBg(context, cardHex, 16f, filterAccentHex, strong = false)",
                1,
            )

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] NativeRequestsView.kt: Poistetut poistettu, Menneet suodatettu, tyhjän tilan ohje & haku/suodatus")
        return True
    print("  [OK - jo sovellettu] NativeRequestsView.kt")
    return False


# 8. strings.xml (EN & FI): Myös vanhat -> Menneet/Past, tyhjän tilan ohje & hakutekstit
def patch_strings_xml(path: Path, is_fi: bool) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    tab_label = "Menneet" if is_fi else "Past"
    text = re.sub(
        r'<string name="ui_257e3942">[^<]*</string>',
        f'<string name="ui_257e3942">{tab_label}</string>',
        text,
        count=1,
    )
    text = text.replace(
        '<string name="req_filter_title">Search & filter requests</string>',
        '<string name="req_filter_title">Search &amp; filter requests</string>',
    )

    new_strings = (
        [
            ("req_empty_hint_active", "Luo uusi toive alakulman +-painikkeesta."),
            ("req_filter_title", "Hae ja suodata toiveita"),
            ("req_filter_search_hint", "Hae tyypillä, lisätiedolla tai käsittelijällä…"),
            ("req_filter_status", "Tila"),
            ("req_filter_year", "Vuosi"),
            ("req_filter_type", "Tyyppi"),
            ("req_filter_all", "Kaikki"),
            ("req_filter_clear", "Tyhjennä"),
            ("req_filter_done", "Valmis"),
            ("req_filter_active_count", "Näytetään %1$d / %2$d toivetta"),
            ("req_filter_no_matches", "Ei hakuehtoja vastaavia toiveita"),
        ]
        if is_fi
        else [
            ("req_empty_hint_active", "Create a new request using the + button at the bottom right."),
            ("req_filter_title", "Search &amp; filter requests"),
            ("req_filter_search_hint", "Search by type, note, or approver…"),
            ("req_filter_status", "Status"),
            ("req_filter_year", "Year"),
            ("req_filter_type", "Type"),
            ("req_filter_all", "All"),
            ("req_filter_clear", "Clear"),
            ("req_filter_done", "Done"),
            ("req_filter_active_count", "Showing %1$d / %2$d requests"),
            ("req_filter_no_matches", "No requests match the filters"),
        ]
    )

    to_add = []
    for key, val in new_strings:
        if f'name="{key}"' not in text:
            to_add.append(f'    <string name="{key}">{val}</string>')
    if to_add and "</resources>" in text:
        text = text.replace("</resources>", "\n".join(to_add) + "\n</resources>", 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print(f"  [PÄIVITETTY] {path.parent.name}/{path.name}: {tab_label} & suodatusmerkkijonot")
        return True
    print(f"  [OK - jo sovellettu] {path.parent.name}/{path.name}")
    return False


def main() -> int:
    root = find_repo_root()
    if root is None:
        print("[VIRHE] Projektin juurihakemistoa ei löytynyt.")
        return 1

    pkg = root / "app/src/main/java/fi/numeron/vuorovahti"
    changed = 0

    for fname, fn in [
        ("UiStyleHelper.kt", patch_ui_style_helper),
        ("NativeStampView.kt", patch_native_stamp_view),
        ("NativeRequestsFormSheet.kt", patch_native_requests_form_sheet),
        ("NativeStampFormSheet.kt", patch_native_stamp_form_sheet),
        ("NativeShiftsDialogs.kt", patch_native_shifts_dialogs),
        ("SettingsDialogComponents.kt", patch_settings_dialog_components),
    ]:
        p = pkg / fname
        if not p.exists():
            print(f"[VIRHE] Tiedostoa ei löytynyt: {fname}")
            return 1
        if fn(p):
            changed += 1

    nrv_p = pkg / "NativeRequestsView.kt"
    if not nrv_p.exists():
        print("[VIRHE] Tiedostoa ei löytynyt: NativeRequestsView.kt")
        return 1
    if patch_native_requests_view_structure(nrv_p):
        changed += 1

    for rel, is_fi in [
        ("app/src/main/res/values/strings.xml", False),
        ("app/src/main/res/values-fi/strings.xml", True),
    ]:
        sp = root / rel
        if not sp.exists():
            print(f"[VIRHE] Tiedostoa ei löytynyt: {rel}")
            return 1
        if patch_strings_xml(sp, is_fi):
            changed += 1

    print(f"\nValmis! Muokattuja tiedostoja: {changed}.")
    print("Huom: app/build.gradle.kts-versiota ei korotettu, koska build.yml hoitaa versionkorotuksen.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
