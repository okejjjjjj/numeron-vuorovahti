#!/usr/bin/env python3
# Numeron Vuorovahti - Widgetin varmistus väärään aikaan leimatessa + RemoteViews-korjaus (patch.py)
#
# 1. app/src/main/res/layout/widget_shift_info.xml:
#    - Vaihtaa widgetAccentBar-elementin <View> -> <FrameLayout>, jotta kaikki Android-launcherit
#      hyväksyvät RemoteViews-layoutin ilman InflateException-virhettä
# 2. ShiftWidgetProvider.kt:
#    - Lisää widgetin pikaleimaus-intentiin extra-lipun CONFIRM_OFF_HOURS = true
# 3. QuickStampActivity.kt:
#    - Kun CONFIRM_OFF_HOURS = true (widgetin napista), tarkistaa ennen leimauksen lähetystä
#      samat ehdot kuin päänäkymä:
#      * Juuri tehty leimaus (0–4 min sitten)
#      * Tämän päivän vuoro jo leimattu ulos (sisäänleimauksessa)
#      * Etuajassa ulosleimaus (>= 30 min ennen vuoron loppua)
#      * Etuajassa sisäänleimaus (> 90 min ennen vuoron alkua) tai vapaapäivä (ei vuoroa)
#    - Jos jokin ehto täyttyy, näyttää vahvistuksen (Peruuta / Leimaa silti) suoraan
#      pikaleimauskortissa ennen Numeron-palvelinkutsua; normaalissa vuoroikkunassa
#      leimaus menee edelleen läpi yhdellä painalluksella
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


# 1. widget_shift_info.xml
def patch_widget_layout(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    old_view = """    <View
        android:id="@+id/widgetAccentBar" """.rstrip()
    new_view = """    <FrameLayout
        android:id="@+id/widgetAccentBar" """.rstrip()

    if old_view in text:
        text = text.replace(old_view, new_view, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] widget_shift_info.xml: <View> -> <FrameLayout>")
        return True
    print("  [OK - jo sovellettu] widget_shift_info.xml")
    return False


# 2. ShiftWidgetProvider.kt
def patch_shift_widget_provider(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    old_intent = """                putExtra("AUTO_STAMP", true)
                putExtra("IS_ENDING", snapshot.isClockedIn)
                putExtra("IS_TEST", false)"""
    new_intent = """                putExtra("AUTO_STAMP", true)
                putExtra("IS_ENDING", snapshot.isClockedIn)
                putExtra("IS_TEST", false)
                putExtra("CONFIRM_OFF_HOURS", true)"""

    if 'putExtra("CONFIRM_OFF_HOURS", true)' not in text and old_intent in text:
        text = text.replace(old_intent, new_intent, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] ShiftWidgetProvider.kt: lisätty CONFIRM_OFF_HOURS-lippu")
        return True
    print("  [OK - jo sovellettu] ShiftWidgetProvider.kt")
    return False


# 3. QuickStampActivity.kt
def patch_quick_stamp_activity(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    for imp in [
        "import android.util.TypedValue",
        "import android.widget.Button",
        "import java.time.Duration",
        "import java.time.Instant",
        "import java.time.LocalDate",
        "import java.time.LocalDateTime",
        "import java.time.ZoneId",
        "import kotlin.math.abs",
    ]:
        text = ensure_import_exact(text, imp)

    old_fields = """    private lateinit var greetingText: TextView

    private var isCompleted = false
    private var isClosing = false
    private var currentGreetingExtendedRead = false"""

    new_fields = """    private lateinit var greetingText: TextView
    private lateinit var confirmRow: LinearLayout
    private lateinit var btnConfirmCancel: Button
    private lateinit var btnConfirmProceed: Button

    private var isCompleted = false
    private var isClosing = false
    private var isAwaitingConfirm = false
    private var currentGreetingExtendedRead = false"""

    if "private var isAwaitingConfirm = false" not in text and old_fields in text:
        text = text.replace(old_fields, new_fields, 1)

    old_new_intent = """            isCompleted = false
            isClosing = false
            lastFinalStyle = null"""
    new_new_intent = """            isCompleted = false
            isClosing = false
            isAwaitingConfirm = false
            lastFinalStyle = null"""
    if old_new_intent in text:
        text = text.replace(old_new_intent, new_new_intent, 1)

    old_dim_click = """            setOnClickListener {
                if (isCompleted) {
                    finishCleanly()
                }
            }
        }
        root.addView(dimView)"""
    new_dim_click = """            setOnClickListener {
                if (isCompleted || isAwaitingConfirm) {
                    finishCleanly()
                }
            }
        }
        root.addView(dimView)"""
    if old_dim_click in text:
        text = text.replace(old_dim_click, new_dim_click, 1)

    old_greeting_add = """        body.addView(greetingText)

        cardContainer.addView(body)"""

    new_greeting_add = """        body.addView(greetingText)

        confirmRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            visibility = View.GONE
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                topMargin = dp(18)
            }
        }
        btnConfirmCancel = Button(this).apply {
            text = DemoModeHelper.str(this@QuickStampActivity, R.string.ui_10cb154e)
            isAllCaps = false
            setTextColor(UiStyleHelper.parseColorCached(UiStyleHelper.textSecondaryHex(this@QuickStampActivity)))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            background = UiStyleHelper.rippleHairlineBg(
                this@QuickStampActivity,
                UiStyleHelper.headerCellHex(this@QuickStampActivity),
                12f
            )
            setOnClickListener {
                UiStyleHelper.performTickHaptic(it)
                finishCleanly()
            }
        }
        btnConfirmProceed = Button(this).apply {
            text = DemoModeHelper.str(this@QuickStampActivity, R.string.ui_faead0f5)
            isAllCaps = false
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            setTypeface(null, Typeface.BOLD)
            background = UiStyleHelper.rippleGradientRoundedBg(this@QuickStampActivity, "#D97706", "#B45309", 12f)
            UiStyleHelper.attachPressScale(this)
        }
        confirmRow.addView(btnConfirmCancel, LinearLayout.LayoutParams(0, dp(42), 1f).apply { marginEnd = dp(8) })
        confirmRow.addView(btnConfirmProceed, LinearLayout.LayoutParams(0, dp(42), 1f))
        body.addView(confirmRow)

        cardContainer.addView(body)"""

    if "confirmRow = LinearLayout(this)" not in text and old_greeting_add in text:
        text = text.replace(old_greeting_add, new_greeting_add, 1)

    old_reset = """        greetingText.visibility = View.GONE
    }"""
    new_reset = """        greetingText.visibility = View.GONE
        if (::confirmRow.isInitialized) {
            confirmRow.visibility = View.GONE
        }
        isAwaitingConfirm = false
    }"""
    if "if (::confirmRow.isInitialized)" not in text and old_reset in text:
        text = text.replace(old_reset, new_reset, 1)

    old_process_tail = """        val isEnding = incoming?.getBooleanExtra("IS_ENDING", false) ?: false
        val isTest = incoming?.getBooleanExtra("IS_TEST", false) ?: false
        val isPreviewOverlay = incoming?.getBooleanExtra("IS_PREVIEW_OVERLAY", false) ?: false
        val targetText = DemoModeHelper.str(this, if (isEnding) R.string.stamp_dir_out else R.string.stamp_dir_in)
        val actionTitle = DemoModeHelper.str(
            this,
            when {
                isPreviewOverlay -> R.string.qs_title_preview
                isEnding -> R.string.qs_title_clocking_out
                else -> R.string.qs_title_clocking_in
            }
        )

        val loadingAccentColor = UiStyleHelper.parseColorCached(UiStyleHelper.accentHex(this))
        cardContainer.setAccentColorImmediate(loadingAccentColor)
        indicatorView.startLoading(loadingAccentColor)
        titleText.text = actionTitle
        statusText.text = DemoModeHelper.str(this@QuickStampActivity, R.string.ui_0ff63921)

        if (isPreviewOverlay) {
            val loadingGreeting = GreetingPayload(
                text = DemoModeHelper.str(this@QuickStampActivity, R.string.ui_7e9d2f9a),
                tone = GreetingTone.DEFAULT,
                extendedReadTime = true
            )
            applyGreetingPayload(loadingGreeting, forceNeutralWhileLoading = true)
            activeJob = scope.launch {
                val finalGreeting = withContext(Dispatchers.IO) {
                    QuickStampGreetingHelper.buildGreeting(this@QuickStampActivity, isEnding)
                }
                delay(520L)
                if (isCompleted) return@launch
                animateTextSwap(
                    statusText,
                    DemoModeHelper.str(this@QuickStampActivity, R.string.ui_08d9a6fe)
                )
                delay(680L)
                if (isCompleted) return@launch
                val nowTime = LocalTime.now().format(FMT_TIME)
                applyGreetingPayload(finalGreeting, forceNeutralWhileLoading = false)
                showFinalState(
                    title = DemoModeHelper.str(this@QuickStampActivity, R.string.ui_6b3c392c),
                    subtitle = DemoModeHelper.str(this@QuickStampActivity, R.string.qs_sub_preview_done, targetText, nowTime),
                    style = ResultStyle.SUCCESS,
                    closeDelayMs = 2600L
                )
            }
            return
        }

        greetingText.visibility = View.GONE
        greetingJob?.cancel()
        greetingJob = scope.launch {
            val payload = withContext(Dispatchers.IO) {
                QuickStampGreetingHelper.buildGreeting(this@QuickStampActivity, isEnding)
            }
            if (isFinishing || isDestroyed || isClosing) return@launch
            val finalStyle = lastFinalStyle
            if (finalStyle == ResultStyle.WARNING || finalStyle == ResultStyle.ERROR) return@launch
            applyGreetingPayload(payload, forceNeutralWhileLoading = !isCompleted)
            if (isCompleted && finalStyle == ResultStyle.SUCCESS) {
                styleGreetingBox(usePositiveStyle = true, animate = true)
            }
        }

        if (isTest) {
            statusText.text = DemoModeHelper.str(this@QuickStampActivity, R.string.qs_status_test_running, targetText)
            activeJob = scope.launch {
                delay(750L)
                showFinalState(
                    title = DemoModeHelper.str(this@QuickStampActivity, R.string.qs_title_test_done, targetText),
                    subtitle = DemoModeHelper.str(this@QuickStampActivity, R.string.ui_31c5bf9f),
                    style = ResultStyle.SUCCESS,
                    closeDelayMs = EXTENDED_SUCCESS_CLOSE_MS
                )
            }
            return
        }

        if (DemoModeHelper.isDemoEnabled(this)) {
            handleDemoQuickStamp(wantIn = !isEnding, targetText = targetText)
            return
        }

        val baseUrl = UrlNormalizer.getSavedBaseUrl(this)
        if (baseUrl.isEmpty()) {
            showFinalState(
                title = DemoModeHelper.str(this@QuickStampActivity, R.string.ui_c4f45b2f),
                subtitle = DemoModeHelper.str(this@QuickStampActivity, R.string.ui_d00bd268),
                style = ResultStyle.WARNING,
                closeDelayMs = 1900L
            )
            return
        }

        scheduleTimeout(22_000L)

        activeJob = scope.launch {
            val (hasCredentials, isBlocked) = withContext(Dispatchers.IO) {
                val u = SecureCredentialManager.getUsername(this@QuickStampActivity).orEmpty()
                val p = SecureCredentialManager.getPassword(this@QuickStampActivity).orEmpty()
                val blocked = if (u.isNotEmpty() && p.isNotEmpty()) {
                    BackgroundAuthHelper.isCredentialBlocked(this@QuickStampActivity)
                } else {
                    false
                }
                (u.isNotEmpty() && p.isNotEmpty()) to blocked
            }
            if (isCompleted) return@launch

            if (!hasCredentials) {
                showFinalState(
                    title = DemoModeHelper.str(this@QuickStampActivity, R.string.ui_c4f45b2f),
                    subtitle = DemoModeHelper.str(this@QuickStampActivity, R.string.ui_d00bd268),
                    style = ResultStyle.WARNING,
                    closeDelayMs = 1900L
                )
                return@launch
            }

            if (isBlocked) {
                showFinalState(
                    title = DemoModeHelper.str(this@QuickStampActivity, R.string.ui_4e2b9e11),
                    subtitle = DemoModeHelper.str(this@QuickStampActivity, R.string.ui_92862003),
                    style = ResultStyle.ERROR,
                    closeDelayMs = 1900L
                )
                return@launch
            }

            val wantIn = !isEnding
            val result = NumeronApiClient.performQuickStamp(
                context = this@QuickStampActivity,
                wantIn = wantIn,
                onStatusUpdate = { msg ->
                    runOnUiThread {
                        if (!isCompleted) statusText.text = msg
                    }
                }
            )
            if (isCompleted) return@launch

            when (result) {
                is StampSubmitResult.Success -> {
                    ShiftReminderReceiver.recordLocalStampCompleted(this@QuickStampActivity, stampedIn = wantIn)
                    ShiftWidgetProvider.updateAllWidgets(this@QuickStampActivity)
                    QuickStampTileService.requestTileUpdate(this@QuickStampActivity)
                    val nowTime = LocalTime.now().format(FMT_TIME)
                    showFinalState(
                        title = DemoModeHelper.str(this@QuickStampActivity, R.string.ui_6b3c392c),
                        subtitle = DemoModeHelper.str(this@QuickStampActivity, R.string.qs_sub_time_done, targetText, nowTime),
                        style = ResultStyle.SUCCESS,
                        closeDelayMs = successCloseDelayMs()
                    )
                }
                is StampSubmitResult.AlreadyInDirection -> {
                    ShiftReminderReceiver.recordLocalStampCompleted(this@QuickStampActivity, stampedIn = wantIn)
                    ShiftWidgetProvider.updateAllWidgets(this@QuickStampActivity)
                    QuickStampTileService.requestTileUpdate(this@QuickStampActivity)
                    showFinalState(
                        title = DemoModeHelper.str(this@QuickStampActivity, R.string.ui_4ffcb887),
                        subtitle = DemoModeHelper.str(this@QuickStampActivity, R.string.stamp_already_dir, targetText),
                        style = ResultStyle.INFO,
                        closeDelayMs = 1650L
                    )
                }
                is StampSubmitResult.ValidationRejected -> {
                    showFinalState(
                        title = DemoModeHelper.str(this@QuickStampActivity, R.string.ui_7cf58b41),
                        subtitle = result.message,
                        style = ResultStyle.WARNING,
                        closeDelayMs = 2200L
                    )
                }
                is StampSubmitResult.Failed -> {
                    showFinalState(
                        title = DemoModeHelper.str(this@QuickStampActivity, R.string.ui_49b50607),
                        subtitle = result.message,
                        style = ResultStyle.ERROR,
                        closeDelayMs = 1900L
                    )
                }
            }
        }
    }"""

    new_process_tail = """        val isEnding = incoming?.getBooleanExtra("IS_ENDING", false) ?: false
        val isTest = incoming?.getBooleanExtra("IS_TEST", false) ?: false
        val isPreviewOverlay = incoming?.getBooleanExtra("IS_PREVIEW_OVERLAY", false) ?: false
        val confirmOffHours = incoming?.getBooleanExtra("CONFIRM_OFF_HOURS", false) ?: false
        val targetText = DemoModeHelper.str(this, if (isEnding) R.string.stamp_dir_out else R.string.stamp_dir_in)
        val actionTitle = DemoModeHelper.str(
            this,
            when {
                isPreviewOverlay -> R.string.qs_title_preview
                isEnding -> R.string.qs_title_clocking_out
                else -> R.string.qs_title_clocking_in
            }
        )

        val loadingAccentColor = UiStyleHelper.parseColorCached(UiStyleHelper.accentHex(this))
        cardContainer.setAccentColorImmediate(loadingAccentColor)
        indicatorView.startLoading(loadingAccentColor)
        titleText.text = actionTitle
        statusText.text = DemoModeHelper.str(this@QuickStampActivity, R.string.ui_0ff63921)

        if (isPreviewOverlay) {
            val loadingGreeting = GreetingPayload(
                text = DemoModeHelper.str(this@QuickStampActivity, R.string.ui_7e9d2f9a),
                tone = GreetingTone.DEFAULT,
                extendedReadTime = true
            )
            applyGreetingPayload(loadingGreeting, forceNeutralWhileLoading = true)
            activeJob = scope.launch {
                val finalGreeting = withContext(Dispatchers.IO) {
                    QuickStampGreetingHelper.buildGreeting(this@QuickStampActivity, isEnding)
                }
                delay(520L)
                if (isCompleted) return@launch
                animateTextSwap(
                    statusText,
                    DemoModeHelper.str(this@QuickStampActivity, R.string.ui_08d9a6fe)
                )
                delay(680L)
                if (isCompleted) return@launch
                val nowTime = LocalTime.now().format(FMT_TIME)
                applyGreetingPayload(finalGreeting, forceNeutralWhileLoading = false)
                showFinalState(
                    title = DemoModeHelper.str(this@QuickStampActivity, R.string.ui_6b3c392c),
                    subtitle = DemoModeHelper.str(this@QuickStampActivity, R.string.qs_sub_preview_done, targetText, nowTime),
                    style = ResultStyle.SUCCESS,
                    closeDelayMs = 2600L
                )
            }
            return
        }

        if (isTest) {
            startGreetingLoad(isEnding)
            statusText.text = DemoModeHelper.str(this@QuickStampActivity, R.string.qs_status_test_running, targetText)
            activeJob = scope.launch {
                delay(750L)
                showFinalState(
                    title = DemoModeHelper.str(this@QuickStampActivity, R.string.qs_title_test_done, targetText),
                    subtitle = DemoModeHelper.str(this@QuickStampActivity, R.string.ui_31c5bf9f),
                    style = ResultStyle.SUCCESS,
                    closeDelayMs = EXTENDED_SUCCESS_CLOSE_MS
                )
            }
            return
        }

        if (DemoModeHelper.isDemoEnabled(this)) {
            startGreetingLoad(isEnding)
            handleDemoQuickStamp(wantIn = !isEnding, targetText = targetText)
            return
        }

        val baseUrl = UrlNormalizer.getSavedBaseUrl(this)
        if (baseUrl.isEmpty()) {
            showFinalState(
                title = DemoModeHelper.str(this@QuickStampActivity, R.string.ui_c4f45b2f),
                subtitle = DemoModeHelper.str(this@QuickStampActivity, R.string.ui_d00bd268),
                style = ResultStyle.WARNING,
                closeDelayMs = 1900L
            )
            return
        }

        val wantIn = !isEnding
        if (confirmOffHours) {
            activeJob = scope.launch {
                val confirmPrompt = withContext(Dispatchers.IO) {
                    detectOffHoursConfirmPrompt(wantIn)
                }
                if (isCompleted || isClosing || isFinishing || isDestroyed) return@launch
                if (confirmPrompt != null) {
                    showOffHoursConfirm(
                        header = confirmPrompt.first,
                        body = confirmPrompt.second,
                        onConfirm = {
                            resetToLoadingUi()
                            titleText.text = actionTitle
                            statusText.text = DemoModeHelper.str(this@QuickStampActivity, R.string.ui_0ff63921)
                            executeRealQuickStamp(isEnding = isEnding, targetText = targetText)
                        }
                    )
                } else {
                    executeRealQuickStamp(isEnding = isEnding, targetText = targetText)
                }
            }
            return
        }

        executeRealQuickStamp(isEnding = isEnding, targetText = targetText)
    }

    private fun startGreetingLoad(isEnding: Boolean) {
        greetingText.visibility = View.GONE
        greetingJob?.cancel()
        greetingJob = scope.launch {
            val payload = withContext(Dispatchers.IO) {
                QuickStampGreetingHelper.buildGreeting(this@QuickStampActivity, isEnding)
            }
            if (isFinishing || isDestroyed || isClosing || isAwaitingConfirm) return@launch
            val finalStyle = lastFinalStyle
            if (finalStyle == ResultStyle.WARNING || finalStyle == ResultStyle.ERROR) return@launch
            applyGreetingPayload(payload, forceNeutralWhileLoading = !isCompleted)
            if (isCompleted && finalStyle == ResultStyle.SUCCESS) {
                styleGreetingBox(usePositiveStyle = true, animate = true)
            }
        }
    }

    private fun formatDurationShort(mins: Long): String {
        val h = mins / 60L
        val m = mins % 60L
        return when {
            h > 0L && m > 0L -> DemoModeHelper.str(this, R.string.dur_hm, h, m)
            h > 0L -> DemoModeHelper.str(this, R.string.dur_h, h)
            else -> DemoModeHelper.str(this, R.string.dur_m, m)
        }
    }

    private fun parseShiftBoundsFromText(shiftTimes: String, referenceInDt: LocalDateTime?): Pair<LocalDateTime, LocalDateTime>? {
        val m = NativeStampView.SHIFT_BOUNDS_REGEX.find(shiftTimes) ?: return null
        val sTime = try {
            LocalTime.of(m.groupValues[1].toInt(), m.groupValues[2].toInt())
        } catch (_: Exception) {
            return null
        }
        val eTime = try {
            LocalTime.of(m.groupValues[3].toInt(), m.groupValues[4].toInt())
        } catch (_: Exception) {
            return null
        }
        val baseDate = referenceInDt?.toLocalDate() ?: LocalDate.now()
        var startDt = LocalDateTime.of(baseDate, sTime)
        var endDt = LocalDateTime.of(if (eTime.isBefore(sTime)) baseDate.plusDays(1) else baseDate, eTime)
        if (eTime.isBefore(sTime)) {
            val refTime = referenceInDt?.toLocalTime() ?: LocalTime.now()
            val refMin = refTime.hour * 60 + refTime.minute
            val startMin = sTime.hour * 60 + sTime.minute
            val endPlus2Min = eTime.hour * 60 + eTime.minute + 120
            if (refMin < endPlus2Min && refMin < startMin - 60) {
                startDt = startDt.minusDays(1)
                endDt = endDt.minusDays(1)
            }
        }
        return startDt to endDt
    }

    private fun detectOffHoursConfirmPrompt(wantIn: Boolean): Pair<String, String>? {
        val cachedState = NumeronCacheStore.loadCachedStampingState(this)
        val shifts = CalendarSyncHelper.loadCachedShifts(this).orEmpty()
        val now = LocalDateTime.now()
        val today = now.toLocalDate()
        val zone = ZoneId.systemDefault()

        // 1. Juuri tehty leimaus (0-4 min sitten)
        val latest = cachedState?.latestStamps?.firstOrNull()
        if (latest != null) {
            val latestDt = ShiftDomainUtils.parseStampRowDateTime(latest)
            if (latestDt != null) {
                val diffMins = Duration.between(latestDt, now).toMinutes()
                if (diffMins in 0L..4L) {
                    return DemoModeHelper.str(this, R.string.ui_5896ebea) to
                        DemoModeHelper.str(this, R.string.stamp_confirm_recent, latestDt.format(FMT_TIME))
                }
            }
        }

        if (wantIn) {
            // 2. Tämän päivän vuoro jo leimattu ulos
            if (cachedState != null && cachedState.latestStamps.size >= 2) {
                val s0 = cachedState.latestStamps[0]
                val s1 = cachedState.latestStamps[1]
                if (!s0.isIn && s1.isIn) {
                    val outDt = ShiftDomainUtils.parseStampRowDateTime(s0)
                    val inDt = ShiftDomainUtils.parseStampRowDateTime(s1)
                    if (outDt != null && inDt != null &&
                        outDt.toLocalDate() == today &&
                        !outDt.isAfter(now.plusMinutes(5))
                    ) {
                        val actualMins = Duration.between(inDt.atZone(zone), outDt.atZone(zone)).toMinutes()
                        if (actualMins in 15L..(20L * 60L)) {
                            val nextStart = shifts
                                .filter { !it.isAllDayLeave && it.start.isAfter(outDt.plusMinutes(30)) && it.start.isAfter(now.minusMinutes(30)) }
                                .minOfOrNull { it.start }
                            if (nextStart == null || Duration.between(now, nextStart).toMinutes() > 120L) {
                                return DemoModeHelper.str(this, R.string.ui_d30f5d41) to
                                    DemoModeHelper.str(this, R.string.stamp_confirm_completed_today, outDt.format(FMT_TIME))
                            }
                        }
                    }
                }
            }

            // 3. Etuajassa sisäänleimaus (> 90 min ennen alkua) tai vapaapäivä
            var upcomingStart: LocalDateTime? = null
            if (!cachedState?.shiftTimes.isNullOrBlank()) {
                val bounds = parseShiftBoundsFromText(cachedState!!.shiftTimes, null)
                if (bounds != null && now.isBefore(bounds.second)) {
                    upcomingStart = bounds.first
                }
            }
            if (upcomingStart == null) {
                for (s in shifts) {
                    if (s.isAllDayLeave) continue
                    if ((s.start.toLocalDate() == today || (!now.isBefore(s.start.minusHours(4)) && now.isBefore(s.end))) &&
                        now.isBefore(s.end)
                    ) {
                        upcomingStart = s.start
                        break
                    }
                }
            }
            if (upcomingStart == null) {
                return DemoModeHelper.str(this, R.string.ui_21710f05) to
                    DemoModeHelper.str(this, R.string.ui_49e624ac)
            }
            if (now.isBefore(upcomingStart.minusMinutes(90))) {
                return DemoModeHelper.str(this, R.string.ui_74bab051) to
                    DemoModeHelper.str(this, R.string.stamp_confirm_early_in, upcomingStart.format(FMT_TIME))
            }
        } else {
            // 4. Etuajassa ulosleimaus (>= 30 min ennen vuoron loppua)
            val latestIn = cachedState?.latestStamps?.firstOrNull { it.isIn }
            val inDt = latestIn?.let { ShiftDomainUtils.parseStampRowDateTime(it) }
            var bounds = if (!cachedState?.shiftTimes.isNullOrBlank()) {
                parseShiftBoundsFromText(cachedState!!.shiftTimes, inDt)
            } else {
                null
            }
            if (bounds == null) {
                val matched = shifts
                    .filter { !it.isAllDayLeave }
                    .firstOrNull { s ->
                        if (inDt != null) {
                            abs(Duration.between(s.start, inDt).toMinutes()) <= 4L * 60L
                        } else {
                            !now.isBefore(s.start.minusHours(1)) && now.isBefore(s.end.plusHours(2))
                        }
                    }
                if (matched != null) {
                    bounds = matched.start to matched.end
                }
            }
            if (bounds != null) {
                val remainingMins = Duration.between(Instant.now().atZone(zone), bounds.second.atZone(zone)).toMinutes()
                if (remainingMins in 30L..(16L * 60L)) {
                    return DemoModeHelper.str(this, R.string.ui_24eafef5) to
                        DemoModeHelper.str(
                            this,
                            R.string.stamp_confirm_early_out,
                            bounds.second.format(FMT_TIME),
                            formatDurationShort(remainingMins)
                        )
                }
            }
        }

        return null
    }

    private fun showOffHoursConfirm(header: String, body: String, onConfirm: () -> Unit) {
        if (isCompleted || isClosing || isFinishing || isDestroyed) return
        isAwaitingConfirm = true
        cancelTimeout()
        greetingJob?.cancel()
        greetingText.visibility = View.GONE
        UiStyleHelper.performStampInfoHaptic(this)

        val (warnBg, warnStroke, warnFg) = UiStyleHelper.warningColors(this)
        cardContainer.animateAccentColor(UiStyleHelper.parseColorCached("#F59E0B"), durationMs = 260L)
        indicatorView.animateToResult(
            isSuccess = false,
            fillColor = UiStyleHelper.parseColorCached(warnBg),
            strokeColor = UiStyleHelper.parseColorCached(warnStroke),
            iconColor = UiStyleHelper.parseColorCached(warnFg)
        )
        animateTextSwap(titleText, header)
        animateTextSwap(statusText, body)
        btnConfirmProceed.setOnClickListener {
            UiStyleHelper.performTickHaptic(it, strong = true)
            onConfirm()
        }
        confirmRow.visibility = View.VISIBLE
    }

    private fun executeRealQuickStamp(isEnding: Boolean, targetText: String) {
        startGreetingLoad(isEnding)
        scheduleTimeout(22_000L)

        activeJob = scope.launch {
            val (hasCredentials, isBlocked) = withContext(Dispatchers.IO) {
                val u = SecureCredentialManager.getUsername(this@QuickStampActivity).orEmpty()
                val p = SecureCredentialManager.getPassword(this@QuickStampActivity).orEmpty()
                val blocked = if (u.isNotEmpty() && p.isNotEmpty()) {
                    BackgroundAuthHelper.isCredentialBlocked(this@QuickStampActivity)
                } else {
                    false
                }
                (u.isNotEmpty() && p.isNotEmpty()) to blocked
            }
            if (isCompleted) return@launch

            if (!hasCredentials) {
                showFinalState(
                    title = DemoModeHelper.str(this@QuickStampActivity, R.string.ui_c4f45b2f),
                    subtitle = DemoModeHelper.str(this@QuickStampActivity, R.string.ui_d00bd268),
                    style = ResultStyle.WARNING,
                    closeDelayMs = 1900L
                )
                return@launch
            }

            if (isBlocked) {
                showFinalState(
                    title = DemoModeHelper.str(this@QuickStampActivity, R.string.ui_4e2b9e11),
                    subtitle = DemoModeHelper.str(this@QuickStampActivity, R.string.ui_92862003),
                    style = ResultStyle.ERROR,
                    closeDelayMs = 1900L
                )
                return@launch
            }

            val wantIn = !isEnding
            val result = NumeronApiClient.performQuickStamp(
                context = this@QuickStampActivity,
                wantIn = wantIn,
                onStatusUpdate = { msg ->
                    runOnUiThread {
                        if (!isCompleted) statusText.text = msg
                    }
                }
            )
            if (isCompleted) return@launch

            when (result) {
                is StampSubmitResult.Success -> {
                    ShiftReminderReceiver.recordLocalStampCompleted(this@QuickStampActivity, stampedIn = wantIn)
                    ShiftWidgetProvider.updateAllWidgets(this@QuickStampActivity)
                    QuickStampTileService.requestTileUpdate(this@QuickStampActivity)
                    val nowTime = LocalTime.now().format(FMT_TIME)
                    showFinalState(
                        title = DemoModeHelper.str(this@QuickStampActivity, R.string.ui_6b3c392c),
                        subtitle = DemoModeHelper.str(this@QuickStampActivity, R.string.qs_sub_time_done, targetText, nowTime),
                        style = ResultStyle.SUCCESS,
                        closeDelayMs = successCloseDelayMs()
                    )
                }
                is StampSubmitResult.AlreadyInDirection -> {
                    ShiftReminderReceiver.recordLocalStampCompleted(this@QuickStampActivity, stampedIn = wantIn)
                    ShiftWidgetProvider.updateAllWidgets(this@QuickStampActivity)
                    QuickStampTileService.requestTileUpdate(this@QuickStampActivity)
                    showFinalState(
                        title = DemoModeHelper.str(this@QuickStampActivity, R.string.ui_4ffcb887),
                        subtitle = DemoModeHelper.str(this@QuickStampActivity, R.string.stamp_already_dir, targetText),
                        style = ResultStyle.INFO,
                        closeDelayMs = 1650L
                    )
                }
                is StampSubmitResult.ValidationRejected -> {
                    showFinalState(
                        title = DemoModeHelper.str(this@QuickStampActivity, R.string.ui_7cf58b41),
                        subtitle = result.message,
                        style = ResultStyle.WARNING,
                        closeDelayMs = 2200L
                    )
                }
                is StampSubmitResult.Failed -> {
                    showFinalState(
                        title = DemoModeHelper.str(this@QuickStampActivity, R.string.ui_49b50607),
                        subtitle = result.message,
                        style = ResultStyle.ERROR,
                        closeDelayMs = 1900L
                    )
                }
            }
        }
    }"""

    if "private fun detectOffHoursConfirmPrompt(" not in text and old_process_tail in text:
        text = text.replace(old_process_tail, new_process_tail, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] QuickStampActivity.kt: lisätty widgetin vahvistus väärään aikaan leimatessa")
        return True
    print("  [OK - jo sovellettu] QuickStampActivity.kt")
    return False


def main() -> int:
    root = find_repo_root()
    if root is None:
        print("[VIRHE] Projektin juurihakemistoa ei löytynyt.")
        return 1

    pkg = root / "app/src/main/java/fi/numeron/vuorovahti"
    layout_p = root / "app/src/main/res/layout/widget_shift_info.xml"
    changed = 0

    if not layout_p.exists():
        print("[VIRHE] Tiedostoa ei löytynyt: widget_shift_info.xml")
        return 1
    if patch_widget_layout(layout_p):
        changed += 1

    for fname, fn in [
        ("ShiftWidgetProvider.kt", patch_shift_widget_provider),
        ("QuickStampActivity.kt", patch_quick_stamp_activity),
    ]:
        p = pkg / fname
        if not p.exists():
            print(f"[VIRHE] Tiedostoa ei löytynyt: {fname}")
            return 1
        if fn(p):
            changed += 1

    print(f"\nValmis! Muokattuja tiedostoja: {changed}.")
    print("Huom: app/build.gradle.kts-versiota ei korotettu, koska build.yml hoitaa versionkorotuksen.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
