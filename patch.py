#!/usr/bin/env python3
"""
Numeron Vuorovahti (V2-with-light-theme) – Leimaus- ja toivelomakkeiden BottomSheet-siistintä sekä kalenterin päivänäkymä:
- MainActivity.kt:
  * Siistii Uusi leimaus- ja Muokkaa leimausta -BottomSheetit (poistaa irtonaiset vaakaviivat <hr>
    ja turhan "Lisää leimaus" -alaotsikon, tyylittelee "Nykyinen leimaus" -tiedon selkeäksi
    tietolaatikoksi sekä venyttää "Poista"-painikkeen siistiksi täysleveäksi vaarapainikkeeksi
    "Tallenna"-painikkeen alle)
  * Avaa "Uusi toive" ja "Muokkaa toivetta" (/PersonRequests/Edit) täsmälleen samanlaisessa
    alhaalta nousevassa, alasvedettävässä BottomSheet-kortissa (myös suoraan kalenterin päiväluettelosta)
  * Siistii kalenterin päiväluettelon (/Calendar/List): poistaa kirkkaan valkoisen yläpalkin hehkun,
    siivoaa alun osastonumerot (esim. "90Outokumpu" -> "Outokumpu"), korostaa avatun päivän ja
    vierittää sen suoraan näkyviin
- NativeShiftsView.kt:
  * Siivoaa mahdollisen alun osastonumeron päiväkohtaisesta kortista ja lisää kortille hennon
    ylä- ja vasemman reunan korostuksen
- app/build.gradle.kts:
  * Nostaa versionCode +1 ja versionName +1 vain tiedostojen muuttuessa (idempotentti)
"""

import re
import sys
from pathlib import Path

REQUEST_SHEET_AND_HELPERS_KT = '    @SuppressLint("SetJavaScriptEnabled")\n    private fun openRequestFormBottomSheet(url: String, title: String) {\n        val baseUrl = getBaseUrl()\n        val en = DemoModeHelper.isEnglish(this)\n        if (baseUrl.isBlank()) {\n            Toast.makeText(\n                this,\n                if (en) "Set organization ID in settings first" else "Aseta ensin organisaatiotunnus asetuksista",\n                Toast.LENGTH_LONG\n            ).show()\n            return\n        }\n\n        try {\n            activeStampSheetDialog?.dismiss()\n        } catch (_: Exception) {\n        }\n        activeStampSheetDialog = null\n\n        val isEdit = Regex("/PersonRequests/Edit/\\\\d+", RegexOption.IGNORE_CASE).containsMatchIn(url)\n        val isLightSheet = UiStyleHelper.isLight(this)\n        val isAmoledSheet = UiStyleHelper.isAmoled(this)\n        val cardHex = UiStyleHelper.cardHex(this)\n        val cardColor = Color.parseColor(cardHex)\n        val accentHex = UiStyleHelper.accentHex(this)\n        val primaryColor = Color.parseColor(UiStyleHelper.textPrimaryHex(this))\n        val mutedColor = Color.parseColor(UiStyleHelper.textMutedHex(this))\n\n        val dp20 = UiStyleHelper.dp(this, 20)\n\n        val sheetContent = LinearLayout(this).apply {\n            orientation = LinearLayout.VERTICAL\n            setPadding(dp20, 0, dp20, UiStyleHelper.dp(this@MainActivity, 4))\n        }\n\n        val headerArea = LinearLayout(this).apply {\n            orientation = LinearLayout.VERTICAL\n            setPadding(0, UiStyleHelper.dp(this@MainActivity, 2), 0, UiStyleHelper.dp(this@MainActivity, 10))\n        }\n        headerArea.addView(\n            TextView(this).apply {\n                text = if (en) "REQUESTS" else "TOIVEET"\n                setTextColor(Color.parseColor(accentHex))\n                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)\n                setTypeface(null, Typeface.BOLD)\n                letterSpacing = 0.06f\n            }\n        )\n        val cleanTitle = title.trim()\n        val resolvedTitle = when {\n            isEdit -> if (en) "Edit request" else "Muokkaa toivetta"\n            cleanTitle.isNotEmpty() -> cleanTitle\n            else -> if (en) "New request" else "Uusi toive"\n        }\n        headerArea.addView(\n            TextView(this).apply {\n                text = resolvedTitle\n                setTextColor(primaryColor)\n                setTextSize(TypedValue.COMPLEX_UNIT_SP, 19f)\n                setTypeface(null, Typeface.BOLD)\n                setPadding(0, UiStyleHelper.dp(this@MainActivity, 2), 0, 0)\n            }\n        )\n        if (isEdit && cleanTitle.isNotEmpty() && !cleanTitle.equals(resolvedTitle, ignoreCase = true)) {\n            headerArea.addView(\n                TextView(this).apply {\n                    text = cleanTitle\n                    setTextColor(mutedColor)\n                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)\n                    setPadding(0, UiStyleHelper.dp(this@MainActivity, 2), 0, 0)\n                }\n            )\n        }\n        sheetContent.addView(\n            headerArea,\n            LinearLayout.LayoutParams(\n                LinearLayout.LayoutParams.MATCH_PARENT,\n                LinearLayout.LayoutParams.WRAP_CONTENT\n            )\n        )\n\n        val screenH = resources.displayMetrics.heightPixels\n        val formHeightPx = minOf(UiStyleHelper.dp(this, 455), (screenH * 0.62f).toInt())\n            .coerceAtLeast(UiStyleHelper.dp(this, 340))\n\n        val formHost = FrameLayout(this).apply {\n            setBackgroundColor(cardColor)\n        }\n        val sheetWebView = WebView(this).apply {\n            setBackgroundColor(cardColor)\n            alpha = 0f\n            settings.javaScriptEnabled = true\n            settings.domStorageEnabled = true\n            settings.userAgentString = WebSettings.getDefaultUserAgent(this@MainActivity)\n            webChromeClient = WebChromeClient()\n        }\n        formHost.addView(\n            sheetWebView,\n            FrameLayout.LayoutParams(\n                FrameLayout.LayoutParams.MATCH_PARENT,\n                FrameLayout.LayoutParams.MATCH_PARENT\n            )\n        )\n\n        val loadingSpinner = ProgressBar(this).apply {\n            isIndeterminate = true\n            indeterminateTintList = ColorStateList.valueOf(Color.parseColor(accentHex))\n        }\n        formHost.addView(\n            loadingSpinner,\n            FrameLayout.LayoutParams(\n                FrameLayout.LayoutParams.WRAP_CONTENT,\n                FrameLayout.LayoutParams.WRAP_CONTENT,\n                Gravity.CENTER\n            )\n        )\n\n        val (errBgHex, errBdHex, errFgHex) = UiStyleHelper.negativeColors(this)\n        val errorBox = LinearLayout(this).apply {\n            orientation = LinearLayout.VERTICAL\n            gravity = Gravity.CENTER\n            setPadding(UiStyleHelper.dp(this@MainActivity, 18), UiStyleHelper.dp(this@MainActivity, 18), UiStyleHelper.dp(this@MainActivity, 18), UiStyleHelper.dp(this@MainActivity, 18))\n            visibility = View.GONE\n        }\n        val errorMessageTv = TextView(this).apply {\n            gravity = Gravity.CENTER\n            setTextColor(Color.parseColor(errFgHex))\n            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)\n            setTypeface(null, Typeface.BOLD)\n            background = UiStyleHelper.hairlineBg(this@MainActivity, errBgHex, 12f, errBdHex)\n            setPadding(UiStyleHelper.dp(this@MainActivity, 14), UiStyleHelper.dp(this@MainActivity, 12), UiStyleHelper.dp(this@MainActivity, 14), UiStyleHelper.dp(this@MainActivity, 12))\n        }\n        errorBox.addView(\n            errorMessageTv,\n            LinearLayout.LayoutParams(\n                LinearLayout.LayoutParams.MATCH_PARENT,\n                LinearLayout.LayoutParams.WRAP_CONTENT\n            ).apply {\n                bottomMargin = UiStyleHelper.dp(this@MainActivity, 14)\n            }\n        )\n        val btnRetrySheet = Button(this).apply {\n            text = if (en) "Try again" else "Yritä uudelleen"\n            isAllCaps = false\n            setTextColor(Color.WHITE)\n            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)\n            setTypeface(null, Typeface.BOLD)\n            background = UiStyleHelper.rippleGradientRoundedBg(this@MainActivity, "#2090D8", "#1675B5", 12f)\n            setPadding(UiStyleHelper.dp(this@MainActivity, 20), UiStyleHelper.dp(this@MainActivity, 10), UiStyleHelper.dp(this@MainActivity, 20), UiStyleHelper.dp(this@MainActivity, 10))\n            UiStyleHelper.attachPressScale(this)\n        }\n        errorBox.addView(\n            btnRetrySheet,\n            LinearLayout.LayoutParams(\n                LinearLayout.LayoutParams.WRAP_CONTENT,\n                UiStyleHelper.dp(this, 44)\n            )\n        )\n        formHost.addView(\n            errorBox,\n            FrameLayout.LayoutParams(\n                FrameLayout.LayoutParams.MATCH_PARENT,\n                FrameLayout.LayoutParams.WRAP_CONTENT,\n                Gravity.CENTER\n            )\n        )\n\n        sheetContent.addView(\n            formHost,\n            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, formHeightPx)\n        )\n\n        var sheetClosed = false\n        var formRevealed = false\n        var hasLoadError = false\n        var reauthAttempted = false\n        var sheetLoadJob: Job? = null\n\n        val sheetDialog = UiStyleHelper.createBottomSheetDialog(\n            context = this,\n            contentView = sheetContent,\n            accentHex = accentHex,\n            wrapInScrollView = false,\n            dragHeaderExtraPx = UiStyleHelper.dp(this, 58),\n            canChildScrollUp = { true }\n        )\n        activeStampSheetDialog = sheetDialog\n\n        val btnCloseSheet = Button(this).apply {\n            text = if (en) "Close" else "Sulje"\n            isAllCaps = false\n            setTextColor(mutedColor)\n            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)\n            background = UiStyleHelper.rippleTransparentBg(this@MainActivity, 12f)\n            setOnClickListener { sheetDialog.dismiss() }\n        }\n        sheetContent.addView(\n            btnCloseSheet,\n            LinearLayout.LayoutParams(\n                LinearLayout.LayoutParams.MATCH_PARENT,\n                UiStyleHelper.dp(this, 40)\n            ).apply {\n                topMargin = UiStyleHelper.dp(this@MainActivity, 6)\n            }\n        )\n\n        fun revealForm() {\n            if (sheetClosed || formRevealed || hasLoadError) return\n            formRevealed = true\n            loadingSpinner.visibility = View.GONE\n            errorBox.visibility = View.GONE\n            sheetWebView.visibility = View.VISIBLE\n            sheetWebView.animate()\n                .alpha(1f)\n                .setDuration(160L)\n                .start()\n        }\n\n        val fallbackRevealRunnable = Runnable {\n            if (!sheetClosed && !formRevealed && !hasLoadError && !isFinishing && !isDestroyed) {\n                revealForm()\n            }\n        }\n\n        fun showSheetError(message: String) {\n            if (sheetClosed || isFinishing || isDestroyed) return\n            hasLoadError = true\n            sheetWebView.removeCallbacks(fallbackRevealRunnable)\n            sheetWebView.animate().cancel()\n            sheetWebView.alpha = 0f\n            sheetWebView.visibility = View.INVISIBLE\n            loadingSpinner.visibility = View.GONE\n            errorMessageTv.text = message\n            errorBox.visibility = View.VISIBLE\n        }\n\n        fun closeSheet(refreshNative: Boolean) {\n            if (sheetClosed) return\n            sheetClosed = true\n            sheetWebView.removeCallbacks(fallbackRevealRunnable)\n            if (sheetDialog.isShowing) {\n                sheetDialog.dismiss()\n            }\n            if (refreshNative && !isFinishing && !isDestroyed) {\n                SessionCookieStore.importFromWebViewCookieManager(this@MainActivity, baseUrl)\n                nativeRequestsView?.refreshAfterWebEdit()\n                nativeShiftsView?.refreshFromCacheAndNetwork()\n            }\n        }\n\n        fun startSheetLoad(forceReauth: Boolean = false) {\n            if (sheetClosed || isFinishing || isDestroyed) return\n            hasLoadError = false\n            formRevealed = false\n            errorBox.visibility = View.GONE\n            loadingSpinner.visibility = View.VISIBLE\n            sheetWebView.animate().cancel()\n            sheetWebView.alpha = 0f\n            sheetWebView.visibility = View.VISIBLE\n            sheetWebView.removeCallbacks(fallbackRevealRunnable)\n            sheetWebView.postDelayed(fallbackRevealRunnable, 3500L)\n\n            sheetLoadJob?.cancel()\n            sheetLoadJob = scope.launch {\n                val needAuth = forceReauth || !NumeronApiClient.isSessionLikelyValid(this@MainActivity, baseUrl, isAutoStamping = false)\n                var authOk = true\n                if (needAuth) {\n                    authOk = try {\n                        BackgroundAuthHelper.ensureAuthenticatedSession(this@MainActivity, forceRefresh = forceReauth)\n                    } catch (_: Exception) {\n                        false\n                    }\n                }\n                if (sheetClosed || isFinishing || isDestroyed) return@launch\n                if (forceReauth && !authOk) {\n                    showSheetError(\n                        if (en) "Session expired – check login in Settings."\n                        else "Istunto vanhentunut – tarkista kirjautuminen asetuksista."\n                    )\n                    return@launch\n                }\n                SessionCookieStore.syncToWebViewCookieManager(this@MainActivity, baseUrl)\n                sheetWebView.stopLoading()\n                sheetWebView.loadUrl(url)\n            }\n        }\n\n        btnRetrySheet.setOnClickListener {\n            UiStyleHelper.performTickHaptic(it)\n            reauthAttempted = false\n            startSheetLoad(forceReauth = false)\n        }\n\n        val sheetCssVars = when {\n            isLightSheet -> ":root{" +\n                "--vv-bg:#FFFFFF;--vv-card:#FFFFFF;--vv-card-alt:#F1F5F9;--vv-input:#F1F5F9;" +\n                "--vv-btn:#E2E8F0;--vv-border:#E2E8F0;--vv-border-strong:#CBD5E1;--vv-hover:#E2E8F0;" +\n                "--vv-text:#0F172A;--vv-text-sec:#334155;--vv-muted:#64748B;--vv-hint:#94A3B8;" +\n                "--vv-accent:#0284C7;--vv-primary:#2090D8;--vv-primary-fg:#FFFFFF;--vv-knob:#FFFFFF;" +\n                "--vv-danger-bg:#FEE2E2;--vv-danger-bd:#FCA5A5;--vv-danger-fg:#B91C1C;" +\n                "--vv-warn-bg:#FEF3C7;--vv-warn-bd:#D97706;--vv-warn-fg:#92400E;" +\n                "--vv-ok-bg:#DCFCE7;--vv-ok-bd:#16A34A;--vv-ok-fg:#166534;" +\n                "}"\n            isAmoledSheet -> ":root{" +\n                "--vv-bg:#0C1017;--vv-card:#0C1017;--vv-card-alt:#06080C;--vv-input:#06080C;" +\n                "--vv-btn:#141B26;--vv-border:#1E293B;--vv-border-strong:#263447;--vv-hover:#1E293B;" +\n                "--vv-text:#F1F5F9;--vv-text-sec:#CBD5E1;--vv-muted:#94A3B8;--vv-hint:#64748B;" +\n                "--vv-accent:#38BDF8;--vv-primary:#2090D8;--vv-primary-fg:#FFFFFF;--vv-knob:#F1F5F9;" +\n                "--vv-danger-bg:#321820;--vv-danger-bd:#44F87171;--vv-danger-fg:#F87171;" +\n                "--vv-warn-bg:#3B2810;--vv-warn-bd:#F59E0B;--vv-warn-fg:#FEF3C7;" +\n                "--vv-ok-bg:#0F2E26;--vv-ok-bd:#10B981;--vv-ok-fg:#D1FAE5;" +\n                "}"\n            else -> ":root{" +\n                "--vv-bg:#141E2C;--vv-card:#141E2C;--vv-card-alt:#0F1722;--vv-input:#0F1722;" +\n                "--vv-btn:#1C2838;--vv-border:#253447;--vv-border-strong:#314359;--vv-hover:#253447;" +\n                "--vv-text:#F1F5F9;--vv-text-sec:#CBD5E1;--vv-muted:#94A3B8;--vv-hint:#64748B;" +\n                "--vv-accent:#38BDF8;--vv-primary:#2090D8;--vv-primary-fg:#FFFFFF;--vv-knob:#F1F5F9;" +\n                "--vv-danger-bg:#321820;--vv-danger-bd:#44F87171;--vv-danger-fg:#F87171;" +\n                "--vv-warn-bg:#3B2810;--vv-warn-bd:#F59E0B;--vv-warn-fg:#FEF3C7;" +\n                "--vv-ok-bg:#0F2E26;--vv-ok-bd:#10B981;--vv-ok-fg:#D1FAE5;" +\n                "}"\n        }\n\n        val iconStrokeHex = if (isLightSheet) "%230284C7" else "%2338BDF8"\n        val calSvgUri = "url(\\"data:image/svg+xml;utf8,<svg xmlns=\'http://www.w3.org/2000/svg\' width=\'18\' height=\'18\' viewBox=\'0 0 24 24\' fill=\'none\' stroke=\'$iconStrokeHex\' stroke-width=\'2\' stroke-linecap=\'round\' stroke-linejoin=\'round\'><rect x=\'3\' y=\'4\' width=\'18\' height=\'18\' rx=\'2\'/><line x1=\'16\' y1=\'2\' x2=\'16\' y2=\'6\'/><line x1=\'8\' y1=\'2\' x2=\'8\' y2=\'6\'/><line x1=\'3\' y1=\'10\' x2=\'21\' y2=\'10\'/></svg>\\")"\n        val clockSvgUri = "url(\\"data:image/svg+xml;utf8,<svg xmlns=\'http://www.w3.org/2000/svg\' width=\'18\' height=\'18\' viewBox=\'0 0 24 24\' fill=\'none\' stroke=\'$iconStrokeHex\' stroke-width=\'2\' stroke-linecap=\'round\' stroke-linejoin=\'round\'><circle cx=\'12\' cy=\'12\' r=\'10\'/><polyline points=\'12 6 12 12 16 14\'/></svg>\\")"\n\n        val requestFormCss = (sheetCssVars + """\n            html, body {\n                background-color: var(--vv-card) !important;\n                background-image: none !important;\n                color: var(--vv-text) !important;\n                font-family: -apple-system, BlinkMacSystemFont, "Segoe UI", Roboto, sans-serif !important;\n                margin: 0 !important;\n                padding: 0 !important;\n                overflow-x: hidden !important;\n                overflow-y: auto !important;\n                -webkit-overflow-scrolling: touch !important;\n            }\n            header, nav, footer, .footer, .copyright, .loginnav, .bottom-nav,\n            .container h1, .container-fluid h1, .container .h1, .container-fluid .h1,\n            hr, .drw-fog-of-war, .modal-backdrop, #wait, .fog-of-war {\n                display: none !important;\n            }\n            .container, .container-fluid, .editPageContainer,\n            .panel, .panel-default, .panel-body, .panel-heading, .panel-footer,\n            .whitebox, .card, .box, .form-actions {\n                background: transparent !important;\n                border: none !important;\n                box-shadow: none !important;\n                padding: 0 !important;\n                margin: 0 !important;\n                width: 100% !important;\n                max-width: 100% !important;\n            }\n            label, .control-label {\n                color: var(--vv-muted) !important;\n                font-size: 12.5px !important;\n                font-weight: 600 !important;\n                margin-top: 8px !important;\n                margin-bottom: 4px !important;\n                display: block !important;\n            }\n            .form-group { margin-bottom: 8px !important; }\n            input, select, textarea, .form-control {\n                background-color: var(--vv-input) !important;\n                color: var(--vv-text) !important;\n                border: 1px solid var(--vv-border-strong) !important;\n                border-radius: 12px !important;\n                box-shadow: none !important;\n                font-size: 14px !important;\n            }\n            input::placeholder, textarea::placeholder { color: var(--vv-hint) !important; }\n            .select2-container { width: 100% !important; }\n            .select2-container--default .select2-selection--single {\n                background-color: var(--vv-input) !important;\n                border: 1px solid var(--vv-border-strong) !important;\n                border-radius: 12px !important;\n                height: 42px !important;\n                display: flex !important;\n                align-items: center !important;\n            }\n            .select2-container--default .select2-selection--single .select2-selection__rendered {\n                color: var(--vv-text) !important;\n                line-height: 40px !important;\n                padding-left: 12px !important;\n                padding-right: 30px !important;\n                font-size: 14px !important;\n            }\n            .select2-container--default .select2-selection--single .select2-selection__placeholder { color: var(--vv-hint) !important; }\n            .select2-container--default .select2-selection--single .select2-selection__arrow { height: 40px !important; right: 8px !important; }\n            .select2-container--default .select2-selection--single .select2-selection__arrow b { border-color: var(--vv-muted) transparent transparent transparent !important; }\n            .select2-dropdown {\n                z-index: 10002 !important;\n                background-color: var(--vv-card) !important;\n                border: 1px solid var(--vv-border-strong) !important;\n                border-radius: 12px !important;\n                color: var(--vv-text) !important;\n            }\n            .select2-search--dropdown .select2-search__field {\n                background-color: var(--vv-input) !important;\n                color: var(--vv-text) !important;\n                border: 1px solid var(--vv-border-strong) !important;\n                border-radius: 8px !important;\n            }\n            .select2-results__option { background-color: var(--vv-card) !important; color: var(--vv-text) !important; padding: 10px 12px !important; }\n            .select2-container--default .select2-results__option--highlighted[aria-selected],\n            .select2-container--default .select2-results__option--highlighted { background-color: var(--vv-primary) !important; color: var(--vv-primary-fg) !important; }\n            .select2-container--default .select2-results__option[aria-selected="true"] { background-color: var(--vv-btn) !important; color: var(--vv-accent) !important; }\n            #FullDaySwitch, #SeriesRequestSwitch {\n                min-width: 52px !important;\n                height: 28px !important;\n                border-radius: 14px !important;\n                position: relative !important;\n            }\n            #FullDaySwitch:not(.active), #SeriesRequestSwitch:not(.active) { background-color: var(--vv-btn) !important; border: 1px solid var(--vv-border-strong) !important; }\n            #FullDaySwitch.active, #SeriesRequestSwitch.active { background-color: var(--vv-primary) !important; border: 1px solid var(--vv-accent) !important; }\n            #FullDaySwitch::after, #SeriesRequestSwitch::after {\n                content: "" !important;\n                position: absolute !important;\n                top: 3px !important;\n                left: 4px !important;\n                width: 20px !important;\n                height: 20px !important;\n                border-radius: 50% !important;\n                background-color: var(--vv-knob) !important;\n                transition: left 0.15s ease !important;\n            }\n            #FullDaySwitch.active::after, #SeriesRequestSwitch.active::after { left: 26px !important; }\n            .input-group {\n                display: flex !important;\n                align-items: stretch !important;\n                width: 100% !important;\n            }\n            .input-group .form-control {\n                flex: 1 1 auto !important;\n                min-height: 42px !important;\n                border-radius: 12px 0 0 12px !important;\n                border-right: none !important;\n            }\n            .input-group-addon {\n                width: 44px !important;\n                min-width: 44px !important;\n                display: flex !important;\n                align-items: center !important;\n                justify-content: center !important;\n                background-color: var(--vv-btn) !important;\n                border: 1px solid var(--vv-border-strong) !important;\n                border-left: none !important;\n                border-radius: 0 12px 12px 0 !important;\n                color: var(--vv-accent) !important;\n                padding: 0 !important;\n            }\n            .input-group-addon img { display: none !important; }\n            .vismaicon-datepicker, .vismaicon-time {\n                display: inline-block !important;\n                width: 18px !important;\n                height: 18px !important;\n                background-repeat: no-repeat !important;\n                background-position: center !important;\n                background-size: 18px 18px !important;\n            }\n            .vismaicon-datepicker { background-image: $calSvgUri !important; }\n            .vismaicon-time { background-image: $clockSvgUri !important; }\n            .vismaicon-datepicker::before, .vismaicon-time::before { content: "" !important; }\n            .bootstrap-datetimepicker-widget, .bootstrap-datetimepicker-widget.dropdown-menu {\n                z-index: 10002 !important;\n                background-color: var(--vv-card) !important;\n                color: var(--vv-text) !important;\n                border: 1px solid var(--vv-border-strong) !important;\n                border-radius: 12px !important;\n            }\n            .bootstrap-datetimepicker-widget table td, .bootstrap-datetimepicker-widget table th {\n                color: var(--vv-text) !important;\n                background-color: transparent !important;\n            }\n            .bootstrap-datetimepicker-widget table td.day:hover,\n            .bootstrap-datetimepicker-widget table td.hour:hover,\n            .bootstrap-datetimepicker-widget table td.minute:hover,\n            .bootstrap-datetimepicker-widget table th:hover { background-color: var(--vv-hover) !important; color: var(--vv-text) !important; }\n            .bootstrap-datetimepicker-widget table td.active,\n            .bootstrap-datetimepicker-widget table td.active:hover { background-color: var(--vv-primary) !important; color: var(--vv-primary-fg) !important; }\n            .bootstrap-datetimepicker-widget table td.old,\n            .bootstrap-datetimepicker-widget table td.new { color: var(--vv-hint) !important; }\n            .editPageContainer table { width: 100% !important; table-layout: fixed !important; }\n            .editPageContainer td { padding-right: 6px !important; vertical-align: top !important; }\n            .editPageContainer td:last-child { padding-right: 0 !important; }\n            #InfoTextArea, textarea {\n                width: 100% !important;\n                min-height: 66px !important;\n                padding: 10px 12px !important;\n            }\n            .FooterPanel {\n                display: flex !important;\n                flex-direction: column !important;\n                gap: 8px !important;\n                margin-top: 10px !important;\n                padding-bottom: 4px !important;\n            }\n            .FooterPanel .SubmitButton:not(.hidden),\n            .FooterPanel .btn-primary,\n            .FooterPanel input[type="submit"],\n            button.btn-primary,\n            input[type="submit"].btn-primary {\n                width: 100% !important;\n                display: block !important;\n                float: none !important;\n                margin: 0 !important;\n                padding: 12px 16px !important;\n                min-height: 46px !important;\n                border-radius: 12px !important;\n                border: none !important;\n                background: linear-gradient(180deg, #2090D8, #1675B5) !important;\n                color: #FFFFFF !important;\n                font-size: 15px !important;\n                font-weight: 700 !important;\n                text-align: center !important;\n            }\n            .FooterPanel .btn-danger,\n            .btn-danger,\n            button[id*="delete" i],\n            a[id*="delete" i] {\n                width: 100% !important;\n                display: block !important;\n                float: none !important;\n                margin: 0 !important;\n                padding: 11px 16px !important;\n                min-height: 42px !important;\n                border-radius: 12px !important;\n                background: var(--vv-danger-bg) !important;\n                border: 1px solid var(--vv-danger-bd) !important;\n                color: var(--vv-danger-fg) !important;\n                font-size: 14px !important;\n                font-weight: 700 !important;\n                text-align: center !important;\n            }\n            .alert-danger { background-color: var(--vv-danger-bg) !important; border-color: var(--vv-danger-bd) !important; color: var(--vv-danger-fg) !important; border-radius: 10px !important; padding: 10px 12px !important; }\n            .alert-warning { background-color: var(--vv-warn-bg) !important; border-color: var(--vv-warn-bd) !important; color: var(--vv-warn-fg) !important; border-radius: 10px !important; padding: 10px 12px !important; }\n            .alert-success { background-color: var(--vv-ok-bg) !important; border-color: var(--vv-ok-bd) !important; color: var(--vv-ok-fg) !important; border-radius: 10px !important; padding: 10px 12px !important; }\n        """).trimIndent()\n            .replace("\\r", " ")\n            .replace("\\n", " ")\n            .replace("\\\\", "\\\\\\\\")\n            .replace("\'", "\\\\\'")\n\n        sheetWebView.addJavascriptInterface(\n            object {\n                @JavascriptInterface\n                fun onFormReady() {\n                    runOnUiThread { revealForm() }\n                }\n\n                @JavascriptInterface\n                fun onSheetClose(refreshNative: Boolean) {\n                    runOnUiThread { closeSheet(refreshNative) }\n                }\n            },\n            "SheetBridge"\n        )\n\n        CookieManager.getInstance().setAcceptCookie(true)\n        CookieManager.getInstance().setAcceptThirdPartyCookies(sheetWebView, true)\n\n        sheetWebView.webViewClient = object : WebViewClient() {\n            override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {\n                val targetUrl = request?.url?.toString() ?: return false\n                if (request.isForMainFrame &&\n                    (targetUrl.contains("/PersonRequests/List", ignoreCase = true) ||\n                        targetUrl.contains("/Calendar/Month", ignoreCase = true) ||\n                        targetUrl.contains("/InfraDashboard", ignoreCase = true))\n                ) {\n                    closeSheet(refreshNative = true)\n                    return true\n                }\n                return super.shouldOverrideUrlLoading(view, request)\n            }\n\n            override fun shouldInterceptRequest(\n                view: WebView?,\n                request: WebResourceRequest?\n            ): WebResourceResponse? {\n                val reqUrl = request?.url?.toString()?.lowercase()\n                    ?: return super.shouldInterceptRequest(view, request)\n                if (reqUrl.contains("amplitude") || reqUrl.contains("eligibility.")) {\n                    return WebResourceResponse("application/javascript", "UTF-8", ByteArrayInputStream(ByteArray(0)))\n                }\n                if (BLOCKED_CSS_PATTERNS.any { reqUrl.contains(it) }) {\n                    return WebResourceResponse("text/css", "UTF-8", ByteArrayInputStream(ByteArray(0)))\n                }\n                return super.shouldInterceptRequest(view, request)\n            }\n\n            override fun onReceivedError(\n                view: WebView?,\n                request: WebResourceRequest?,\n                error: WebResourceError?\n            ) {\n                super.onReceivedError(view, request, error)\n                if (request?.isForMainFrame != true || sheetClosed || isFinishing || isDestroyed) return\n                val code = error?.errorCode ?: 0\n                if (code == -1 || code == ERROR_UNKNOWN) return\n                showSheetError(\n                    if (en) "Could not load request form – check your internet connection."\n                    else "Lomakkeen lataus epäonnistui – tarkista verkkoyhteys."\n                )\n            }\n\n            override fun onReceivedHttpError(\n                view: WebView?,\n                request: WebResourceRequest?,\n                errorResponse: WebResourceResponse?\n            ) {\n                super.onReceivedHttpError(view, request, errorResponse)\n                if (request?.isForMainFrame != true || sheetClosed || isFinishing || isDestroyed) return\n                val status = errorResponse?.statusCode ?: 0\n                if (status == 401 || status == 403) {\n                    if (!reauthAttempted) {\n                        reauthAttempted = true\n                        startSheetLoad(forceReauth = true)\n                    } else {\n                        showSheetError(\n                            if (en) "Session expired – check login in Settings."\n                            else "Istunto vanhentunut – tarkista kirjautuminen asetuksista."\n                        )\n                    }\n                    return\n                }\n                if (status >= 400) {\n                    showSheetError(\n                        if (en) "Server error (HTTP $status). Please try again."\n                        else "Palvelinvirhe (HTTP $status). Yritä hetken kuluttua uudelleen."\n                    )\n                }\n            }\n\n            override fun onPageFinished(view: WebView?, loadedUrl: String?) {\n                super.onPageFinished(view, loadedUrl)\n                if (loadedUrl == null || sheetClosed || hasLoadError || isFinishing || isDestroyed) return\n\n                if (loadedUrl.contains("/Login/", ignoreCase = true)) {\n                    if (!reauthAttempted) {\n                        reauthAttempted = true\n                        startSheetLoad(forceReauth = true)\n                    } else {\n                        showSheetError(\n                            if (en) "Session expired – check login in Settings."\n                            else "Istunto vanhentunut – tarkista kirjautuminen asetuksista."\n                        )\n                    }\n                    return\n                }\n\n                if (loadedUrl.contains("/PersonRequests/List", ignoreCase = true) ||\n                    loadedUrl.contains("/Calendar/Month", ignoreCase = true) ||\n                    loadedUrl.contains("/InfraDashboard", ignoreCase = true)\n                ) {\n                    closeSheet(refreshNative = true)\n                    return\n                }\n\n                SessionCookieStore.importFromWebViewCookieManager(this@MainActivity, baseUrl)\n\n                val initJs = """\n                    (function() {\n                        var st = document.getElementById(\'vv-req-sheet-theme\');\n                        if (!st) {\n                            st = document.createElement(\'style\');\n                            st.id = \'vv-req-sheet-theme\';\n                            (document.head || document.documentElement).appendChild(st);\n                        }\n                        st.textContent = \'$requestFormCss\';\n\n                        var hrs = document.querySelectorAll(\'hr\');\n                        for (var h = 0; h < hrs.length; h++) {\n                            hrs[h].style.setProperty(\'display\', \'none\', \'important\');\n                        }\n\n                        var btns = document.querySelectorAll(\'.FooterPanel button, .FooterPanel input[type="button"], .FooterPanel input[type="submit"], .FooterPanel a.btn, button, a.btn\');\n                        for (var i = 0; i < btns.length; i++) {\n                            var b = btns[i];\n                            var lbl = (b.innerText || b.value || \'\').replace(/\\s+/g, \' \').trim().toLowerCase();\n                            if (lbl === \'peruuta\' || lbl === \'cancel\' || lbl === \'sulje\' || lbl === \'close\' || lbl === \'avbryt\') {\n                                b.style.setProperty(\'display\', \'none\', \'important\');\n                            } else if (lbl === \'poista\' || lbl === \'delete\' || lbl === \'ta bort\') {\n                                b.classList.add(\'btn-danger\');\n                            }\n                        }\n\n                        var imgs = document.querySelectorAll(\'.input-group-addon img\');\n                        for (var j = 0; j < imgs.length; j++) {\n                            imgs[j].style.setProperty(\'display\', \'none\', \'important\');\n                        }\n\n                        if (window.SheetBridge && typeof window.SheetBridge.onFormReady === \'function\') {\n                            window.SheetBridge.onFormReady();\n                        }\n                    })();\n                """.trimIndent()\n                view?.evaluateJavascript(initJs, null)\n            }\n        }\n\n        sheetDialog.setOnDismissListener {\n            sheetClosed = true\n            sheetLoadJob?.cancel()\n            sheetWebView.removeCallbacks(fallbackRevealRunnable)\n            if (activeStampSheetDialog === sheetDialog) {\n                activeStampSheetDialog = null\n            }\n            try {\n                CookieManager.getInstance().flush()\n                SessionCookieStore.importFromWebViewCookieManager(this@MainActivity, baseUrl)\n            } catch (_: Exception) {\n            }\n            try {\n                (sheetWebView.parent as? ViewGroup)?.removeView(sheetWebView)\n                sheetWebView.stopLoading()\n                sheetWebView.destroy()\n            } catch (_: Exception) {\n            }\n        }\n\n        sheetDialog.show()\n        startSheetLoad(forceReauth = false)\n    }'


def find_file(filename: str) -> Path | None:
    candidates = [
        Path("app/src/main/java/fi/numeron/vuorovahti") / filename,
        Path("src/main/java/fi/numeron/vuorovahti") / filename,
        Path("app") / filename,
        Path(filename),
    ]
    for c in candidates:
        if c.exists():
            return c
    for p in Path(".").rglob(filename):
        if ".git" not in p.parts and "build" not in p.parts:
            return p
    return None


def read_text_keep_nl(path: Path) -> tuple[str, str]:
    raw = path.read_bytes().decode("utf-8")
    newline = "\r\n" if "\r\n" in raw else "\n"
    return raw.replace("\r\n", "\n"), newline


def write_text_keep_nl(path: Path, content: str, newline: str) -> None:
    normalized = content.replace("\r\n", "\n")
    if newline == "\r\n":
        normalized = normalized.replace("\n", "\r\n")
    path.write_bytes(normalized.encode("utf-8"))


def replace_once(content: str, old: str, new: str, label: str) -> str:
    if new and new in content:
        print(f"  [OK - jo sovellettu] {label}")
        return content
    if old in content:
        print(f"  [PÄIVITETTY] {label}")
        return content.replace(old, new, 1)
    if not new:
        print(f"  [OK - jo poistettu] {label}")
        return content
    print(f"  [VAROITUS - kohdetta ei löytynyt] {label}")
    return content


def patch_main_activity(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    # 1. Ohjaa /PersonRequests/Edit suoraan BottomSheet-korttiin kaikista kutsupaikoista
    old_open_overlay = """    private fun openWebOverlayUrl(url: String, title: String) {
        val baseUrl = getBaseUrl()"""

    new_open_overlay = """    private fun openWebOverlayUrl(url: String, title: String) {
        if (url.contains("/PersonRequests/Edit", ignoreCase = true)) {
            openRequestFormBottomSheet(url = url, title = title)
            return
        }
        val baseUrl = getBaseUrl()"""

    text = replace_once(text, old_open_overlay, new_open_overlay, "MainActivity: /PersonRequests/Edit -> openRequestFormBottomSheet")

    # 2. Lisää openRequestFormBottomSheet() ennen openStampFormBottomSheet()-metodia
    old_stamp_sheet_sig = """    @SuppressLint("SetJavaScriptEnabled")
    private fun openStampFormBottomSheet(action: String) {"""

    new_stamp_sheet_sig = REQUEST_SHEET_AND_HELPERS_KT + """

    @SuppressLint("SetJavaScriptEnabled")
    private fun openStampFormBottomSheet(action: String) {"""

    old_unused_strip = '    private fun stripLeadingCode(raw: String): String =\n        raw.trim().replace(Regex("^\\\\d+\\\\s*"), "").trim()\n\n'
    if old_unused_strip in text:
        text = replace_once(text, old_unused_strip, "", "MainActivity: poistettu käyttämätön stripLeadingCode()")
    if "private fun openRequestFormBottomSheet(" not in text:
        text = replace_once(text, old_stamp_sheet_sig, new_stamp_sheet_sig, "MainActivity: lisätty openRequestFormBottomSheet()")
    else:
        print("  [OK - jo sovellettu] MainActivity: openRequestFormBottomSheet()")

    # 3. Tiivistä openStampFormBottomSheet()-kortin korkeus hieman, jotta Sulje ei leikkaudu alareunasta
    old_stamp_height = """        val formHeightPx = minOf(UiStyleHelper.dp(this, 490), (screenH * 0.66f).toInt())
            .coerceAtLeast(UiStyleHelper.dp(this, 360))"""
    new_stamp_height = """        val formHeightPx = minOf(UiStyleHelper.dp(this, 440), (screenH * 0.59f).toInt())
            .coerceAtLeast(UiStyleHelper.dp(this, 330))"""
    text = replace_once(text, old_stamp_height, new_stamp_height, "MainActivity: tiivistetty leimauskortin korkeus")

    # 4. Poista irtonaiset <hr>-viivat, tyylittele "Nykyinen leimaus" ja venytä "Poista"-nappi täysleveäksi
    old_stamp_h_hide = """            #forgotStampPanel h1, #forgotStampPanel h2, #forgotStampPanel h3, #forgotStampPanel h4,
            #cancelPunchForgottenButtonHeader, #forgotStampPanel button.close, #forgotStampPanel .close,
            #cancelPunchForgottenButton,
            .modal .modal-header, .modal button.close {
                display: none !important;
            }"""

    new_stamp_h_hide = """            #forgotStampPanel h1, #forgotStampPanel h2, #forgotStampPanel h3, #forgotStampPanel h4,
            #forgotStampPanel hr, .modal hr,
            #cancelPunchForgottenButtonHeader, #forgotStampPanel button.close, #forgotStampPanel .close,
            #cancelPunchForgottenButton,
            .modal .modal-header, .modal button.close {
                display: none !important;
            }
            .vv-current-stamp-box {
                background-color: var(--vv-card-alt) !important;
                border: 1px solid var(--vv-border) !important;
                border-radius: 12px !important;
                padding: 10px 12px !important;
                margin-bottom: 10px !important;
            }
            .vv-current-stamp-title {
                color: var(--vv-muted) !important;
                font-size: 11px !important;
                font-weight: 700 !important;
                letter-spacing: 0.05em !important;
                text-transform: uppercase !important;
                margin-bottom: 3px !important;
            }
            .vv-current-stamp-val {
                color: var(--vv-text) !important;
                font-size: 13.5px !important;
                font-weight: 700 !important;
            }"""

    text = replace_once(text, old_stamp_h_hide, new_stamp_h_hide, "MainActivity: piilotettu <hr> ja lisätty Nykyinen leimaus -korttityyli")

    old_stamp_save_css = """            #forgotStampPanel .btn-primary, .modal .btn-primary, #savePunchForgottenButton {
                width: 100% !important;
                display: block !important;
                margin-top: 12px !important;
                padding: 12px 16px !important;
                min-height: 46px !important;
                border-radius: 12px !important;
                border: none !important;
                background: linear-gradient(180deg, #16A34A, #15803D) !important;
                color: #FFFFFF !important;
                font-size: 15px !important;
                font-weight: 700 !important;
                text-align: center !important;
            }"""

    new_stamp_save_and_delete_css = """            #forgotStampPanel .pull-left, #forgotStampPanel .pull-right,
            .modal .pull-left, .modal .pull-right {
                float: none !important;
                width: 100% !important;
            }
            #forgotStampPanel .btn-primary, .modal .btn-primary, #savePunchForgottenButton {
                width: 100% !important;
                display: block !important;
                float: none !important;
                margin-top: 12px !important;
                padding: 12px 16px !important;
                min-height: 46px !important;
                border-radius: 12px !important;
                border: none !important;
                background: linear-gradient(180deg, #16A34A, #15803D) !important;
                color: #FFFFFF !important;
                font-size: 15px !important;
                font-weight: 700 !important;
                text-align: center !important;
            }
            #deletePunchForgottenButton,
            #forgotStampPanel .btn-danger,
            .modal .btn-danger,
            #forgotStampPanel button[id*="delete" i],
            .modal button[id*="delete" i],
            #forgotStampPanel a[id*="delete" i],
            .modal a[id*="delete" i] {
                width: 100% !important;
                display: block !important;
                float: none !important;
                margin-top: 8px !important;
                padding: 11px 16px !important;
                min-height: 42px !important;
                border-radius: 12px !important;
                background: var(--vv-danger-bg) !important;
                border: 1px solid var(--vv-danger-bd) !important;
                color: var(--vv-danger-fg) !important;
                font-size: 14px !important;
                font-weight: 700 !important;
                text-align: center !important;
            }"""

    text = replace_once(text, old_stamp_save_css, new_stamp_save_and_delete_css, "MainActivity: täysleveä Poista-painike Tallenna-napin alle")

    old_hide_cancel_js = """                        function hideCancelButtons(rootEl) {
                            if (!rootEl) return;
                            var btns = rootEl.querySelectorAll('button, input[type="button"], a.btn');
                            for (var i = 0; i < btns.length; i++) {
                                var lbl = (btns[i].innerText || btns[i].value || '').replace(/\\s+/g, ' ').trim().toLowerCase();
                                if (lbl === 'peruuta' || lbl === 'cancel' || lbl === 'sulje' || lbl === 'close' || lbl === 'avbryt') {
                                    btns[i].style.setProperty('display', 'none', 'important');
                                }
                            }
                        }"""

    new_hide_cancel_js = """                        function hideCancelButtons(rootEl) {
                            if (!rootEl) return;
                            var hrs = rootEl.querySelectorAll('hr');
                            for (var h = 0; h < hrs.length; h++) {
                                hrs[h].style.setProperty('display', 'none', 'important');
                            }
                            var headings = rootEl.querySelectorAll('h1, h2, h3, h4, h5, p, div, span, strong, b');
                            for (var k = 0; k < headings.length; k++) {
                                var el = headings[k];
                                if (el.children && el.children.length > 0) continue;
                                var t = (el.innerText || el.textContent || '').replace(/\\s+/g, ' ').trim();
                                var low = t.toLowerCase();
                                if (low === 'lisää leimaus' || low === 'add stamp' || low === 'uusi leimaus' || low === 'new stamp' || low === 'muokkaa leimausta' || low === 'edit stamp') {
                                    el.style.setProperty('display', 'none', 'important');
                                } else if ((low === 'nykyinen leimaus' || low === 'current stamp') && !el.getAttribute('data-vv-cur-styled')) {
                                    el.setAttribute('data-vv-cur-styled', '1');
                                    var next = el.nextElementSibling;
                                    if (next && next.parentNode) {
                                        var box = document.createElement('div');
                                        box.className = 'vv-current-stamp-box';
                                        el.className = 'vv-current-stamp-title';
                                        next.className = 'vv-current-stamp-val';
                                        el.parentNode.insertBefore(box, el);
                                        box.appendChild(el);
                                        box.appendChild(next);
                                    }
                                }
                            }
                            var btns = rootEl.querySelectorAll('button, input[type="button"], a.btn');
                            for (var i = 0; i < btns.length; i++) {
                                var lbl = (btns[i].innerText || btns[i].value || '').replace(/\\s+/g, ' ').trim().toLowerCase();
                                if (lbl === 'peruuta' || lbl === 'cancel' || lbl === 'sulje' || lbl === 'close' || lbl === 'avbryt') {
                                    btns[i].style.setProperty('display', 'none', 'important');
                                } else if (lbl === 'poista' || lbl === 'delete' || lbl === 'ta bort') {
                                    btns[i].classList.add('btn-danger');
                                }
                            }
                        }"""

    text = replace_once(text, old_hide_cancel_js, new_hide_cancel_js, "MainActivity: JS-siivous <hr>-, Lisää leimaus-, Nykyinen leimaus- ja Poista-elementeille")

    # 5. Lisää SessionBridge.onOpenUrl jotta /Calendar/List-näkymän "Toive"-linkki avaa saman BottomSheetin
    old_bridge_expiring = """                @JavascriptInterface
                fun onSessionExpiringSoon() {
                    runOnUiThread {
                        handleWebSessionExpiringSoon()
                    }
                }"""

    new_bridge_with_open_url = """                @JavascriptInterface
                fun onSessionExpiringSoon() {
                    runOnUiThread {
                        handleWebSessionExpiringSoon()
                    }
                }

                @JavascriptInterface
                fun onOpenUrl(targetUrl: String, title: String) {
                    runOnUiThread {
                        if (!isFinishing && !isDestroyed && targetUrl.isNotBlank()) {
                            openWebOverlayUrl(targetUrl, title)
                        }
                    }
                }"""

    text = replace_once(text, old_bridge_expiring, new_bridge_with_open_url, "MainActivity: SessionBridge.onOpenUrl")

    # 6. Siisti kalenterin päiväluettelo (/Calendar/List): valkoinen yläpalkki pois, osastonumerot pois, päivän korostus & vieritys
    old_list_css = """            /* === 6. KALENTERIN PÄIVÄLUETTELO (/Calendar/List) === */
            .schedule-content #calendar-content {
                height: calc(100vh - 115px) !important;
                overflow-y: auto !important;
                -webkit-overflow-scrolling: touch !important;
            }
            .schedule-week-separator { margin: 14px 0 8px 0 !important; padding: 4px 2px !important; border-bottom: 1px solid var(--vv-border) !important; }
            .schedule-week-separator-text { color: var(--vv-accent) !important; font-size: 13px !important; font-weight: 700 !important; text-transform: uppercase !important; letter-spacing: 0.05em !important; }
            .schedule-day-container { background-color: var(--vv-card) !important; border: 1px solid var(--vv-border) !important; border-radius: 12px !important; padding: 12px !important; margin-bottom: 10px !important; }"""

    new_list_css = """            /* === 6. KALENTERIN PÄIVÄLUETTELO (/Calendar/List) === */
            .schedule-content, .schedule-header, .mobile-calendar-header, .calendar-week-header, .week-navigation-bar {
                background-color: var(--vv-bg) !important;
                background-image: none !important;
                box-shadow: none !important;
            }
            .schedule-content > div:first-child {
                background-color: var(--vv-card) !important;
                background-image: none !important;
                box-shadow: none !important;
                border: 1px solid var(--vv-border) !important;
                border-radius: 14px !important;
                padding: 10px 14px !important;
                margin-bottom: 10px !important;
            }
            .schedule-content #calendar-content {
                height: calc(100vh - 135px) !important;
                overflow-y: auto !important;
                -webkit-overflow-scrolling: touch !important;
            }
            .schedule-week-separator { margin: 10px 0 8px 0 !important; padding: 4px 2px !important; border-bottom: 1px solid var(--vv-border) !important; }
            .schedule-week-separator-text { color: var(--vv-accent) !important; font-size: 12.5px !important; font-weight: 700 !important; text-transform: uppercase !important; letter-spacing: 0.05em !important; }
            .schedule-day-container { background-color: var(--vv-card) !important; border: 1px solid var(--vv-border) !important; border-radius: 16px !important; padding: 14px !important; margin-bottom: 10px !important; }
            .schedule-day-container.vv-target-day { border-color: var(--vv-accent) !important; box-shadow: inset 3px 0 0 var(--vv-accent) !important; }"""

    text = replace_once(text, old_list_css, new_list_css, "MainActivity: siistitty /Calendar/List yläpalkki ja päiväkortit")

    old_list_js = """                // === PÄIVÄLUETTELON (/Calendar/List) SIISTINTÄ JA VÄRIKOODAUS ===
                if (window.location.pathname.toLowerCase().indexOf('/calendar/list') !== -1) {
                    var ignoreRegex = /^(vapaa|vapaapäivä|arkipyhä|arkipyhävapaa|viikkolepo|viikkovapaa|tasausvapaa|saldovapaa|pekkanen|pekkaspäivä|ei\\s+(suunniteltuja\\s+töitä|(työ)?vuoroa))(?=$|[\\s,.:;!?()\\-–—])/i;
                    function styleListView() {
                        var absBoxes = document.querySelectorAll('.schedule-item-container.schedule-item-absence:not([data-vv-done])');
                        for (var i = 0; i < absBoxes.length; i++) {
                            var box = absBoxes[i];
                            box.setAttribute('data-vv-done', '1');
                            var heading = box.querySelector('.schedule-item-description-heading');
                            var title = heading ? (heading.textContent || '').replace(/\\s+/g, ' ').trim() : '';
                            if (!title || ignoreRegex.test(title)) {
                                box.style.display = 'none';
                            } else if (/sairaus|hoitovapaa/i.test(title)) {
                                box.style.setProperty('background-color', '$listSickBg', 'important');
                                box.style.setProperty('border-left-color', '#EF4444', 'important');
                            } else if (/loma|säästövapaa|lomarahavapaa/i.test(title)) {
                                box.style.setProperty('background-color', '$listVacBg', 'important');
                                box.style.setProperty('border-left-color', '#22C55E', 'important');
                            }
                        }
                        var workBoxes = document.querySelectorAll('.schedule-item-container.schedule-item-work');
                        for (var j = 0; j < workBoxes.length; j++) {
                            var ltEl = workBoxes[j].querySelector('.schedule-item-times');
                            var m = (ltEl ? (ltEl.textContent || '') : '').match(/(\\d{1,2}):(\\d{2})\\s*[-–—]\\s*(\\d{1,2}):(\\d{2})/);
                            if (m) {
                                var sMin = parseInt(m[1], 10) * 60 + parseInt(m[2], 10);
                                var eMin = parseInt(m[3], 10) * 60 + parseInt(m[4], 10);
                                var col = (eMin < sMin || sMin >= 20 * 60 || sMin < 4 * 60) ? '$nightBg' : (sMin >= 11 * 60 + 30 ? '$eveningBg' : '$morningBg');
                                workBoxes[j].style.setProperty('border-left-color', col, 'important');
                            }
                        }
                    }
                    styleListView();
                }"""

    new_list_js = """                // === PÄIVÄLUETTELON (/Calendar/List) SIISTINTÄ JA VÄRIKOODAUS ===
                if (window.location.pathname.toLowerCase().indexOf('/calendar/list') !== -1) {
                    var ignoreRegex = /^(vapaa|vapaapäivä|arkipyhä|arkipyhävapaa|viikkolepo|viikkovapaa|tasausvapaa|saldovapaa|pekkanen|pekkaspäivä|ei\\s+(suunniteltuja\\s+töitä|(työ)?vuoroa))(?=$|[\\s,.:;!?()\\-–—])/i;
                    function parseTargetDateAttr() {
                        try {
                            var m = (window.location.search || '').match(/[?&]date=([^&]+)/i);
                            if (!m) return '';
                            var decoded = decodeURIComponent(m[1]).split(' ')[0];
                            var parts = decoded.split('/');
                            if (parts.length === 3) {
                                return parseInt(parts[0], 10) + '-' + parseInt(parts[1], 10) + '-' + parseInt(parts[2], 10);
                            }
                        } catch (_e) {}
                        return '';
                    }
                    function styleListView() {
                        var schedRoot = document.querySelector('.schedule-content');
                        if (schedRoot) {
                            var children = schedRoot.children;
                            for (var c = 0; c < children.length; c++) {
                                var ch = children[c];
                                if (ch.id === 'calendar-content') continue;
                                var txt = (ch.innerText || ch.textContent || '').replace(/\\s+/g, ' ').trim();
                                if (!txt && ch.querySelectorAll('button, a, input, select').length === 0) {
                                    ch.style.setProperty('display', 'none', 'important');
                                } else {
                                    ch.style.setProperty('background', 'var(--vv-card)', 'important');
                                    ch.style.setProperty('background-image', 'none', 'important');
                                    ch.style.setProperty('box-shadow', 'none', 'important');
                                }
                            }
                        }
                        var absBoxes = document.querySelectorAll('.schedule-item-container.schedule-item-absence:not([data-vv-done])');
                        for (var i = 0; i < absBoxes.length; i++) {
                            var box = absBoxes[i];
                            box.setAttribute('data-vv-done', '1');
                            var heading = box.querySelector('.schedule-item-description-heading');
                            var title = heading ? (heading.textContent || '').replace(/^\\d+\\s*/, '').replace(/\\s+/g, ' ').trim() : '';
                            if (heading && title) heading.textContent = title;
                            if (!title || ignoreRegex.test(title)) {
                                box.style.display = 'none';
                            } else if (/sairaus|hoitovapaa/i.test(title)) {
                                box.style.setProperty('background-color', '$listSickBg', 'important');
                                box.style.setProperty('border-left-color', '#EF4444', 'important');
                            } else if (/loma|säästövapaa|lomarahavapaa/i.test(title)) {
                                box.style.setProperty('background-color', '$listVacBg', 'important');
                                box.style.setProperty('border-left-color', '#22C55E', 'important');
                            }
                        }
                        var workBoxes = document.querySelectorAll('.schedule-item-container.schedule-item-work');
                        for (var j = 0; j < workBoxes.length; j++) {
                            var wHead = workBoxes[j].querySelector('.schedule-item-description-heading');
                            if (wHead && !wHead.getAttribute('data-vv-cleaned')) {
                                wHead.setAttribute('data-vv-cleaned', '1');
                                wHead.textContent = (wHead.textContent || '').replace(/^\\d+\\s*/, '').replace(/\\s+/g, ' ').trim();
                            }
                            var ltEl = workBoxes[j].querySelector('.schedule-item-times');
                            var m = (ltEl ? (ltEl.textContent || '') : '').match(/(\\d{1,2}):(\\d{2})\\s*[-–—]\\s*(\\d{1,2}):(\\d{2})/);
                            if (m) {
                                var sMin = parseInt(m[1], 10) * 60 + parseInt(m[2], 10);
                                var eMin = parseInt(m[3], 10) * 60 + parseInt(m[4], 10);
                                var col = (eMin < sMin || sMin >= 20 * 60 || sMin < 4 * 60) ? '$nightBg' : (sMin >= 11 * 60 + 30 ? '$eveningBg' : '$morningBg');
                                workBoxes[j].style.setProperty('border-left-color', col, 'important');
                            }
                        }
                        var targetDateAttr = parseTargetDateAttr();
                        if (targetDateAttr && !window._vvListScrolled) {
                            var targetCard = document.querySelector('div.schedule-day-container[date="' + targetDateAttr + '"]');
                            if (targetCard) {
                                window._vvListScrolled = true;
                                targetCard.classList.add('vv-target-day');
                                setTimeout(function() {
                                    try { targetCard.scrollIntoView({ block: 'start', behavior: 'smooth' }); } catch (_se) {}
                                }, 120);
                            }
                        }
                    }
                    if (!window._vvListReqIntercept) {
                        window._vvListReqIntercept = true;
                        document.addEventListener('click', function(ev) {
                            var a = ev.target && ev.target.closest ? ev.target.closest('a[href]') : null;
                            if (!a) return;
                            var href = a.href || '';
                            if (href.toLowerCase().indexOf('/personrequests/edit') !== -1 && window.SessionBridge && typeof window.SessionBridge.onOpenUrl === 'function') {
                                ev.preventDefault();
                                ev.stopPropagation();
                                window.SessionBridge.onOpenUrl(href, '');
                            }
                        }, true);
                    }
                    styleListView();
                }"""

    text = replace_once(text, old_list_js, new_list_js, "MainActivity: /Calendar/List JS-siivous (osastonumerot, tyhjä laatikko, kohdepäivän vieritys & Toive-sheet)")

    if text != orig:
        write_text_keep_nl(path, text, nl)
        return True
    return False


def patch_native_shifts_view(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    old_shift_card = """        dayData?.shifts?.forEach { shift ->
            hasAny = true
            val card = LinearLayout(context).apply {
                orientation = VERTICAL
                background = UiStyleHelper.hairlineBg(context, altBg, 14f)
                setPadding(dp(14), dp(12), dp(14), dp(12))
            }
            card.addView(
                TextView(context).apply {
                    text = "${shift.startText} – ${shift.endText}"
                    setTextColor(Color.parseColor(UiStyleHelper.accentHex(context)))
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 17f)
                    setTypeface(null, Typeface.BOLD)
                    UiStyleHelper.applyTabularNums(this)
                }
            )
            if (shift.location.isNotEmpty()) {
                card.addView(
                    TextView(context).apply {
                        text = shift.location
                        setTextColor(Color.parseColor(UiStyleHelper.textPrimaryHex(context)))
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f)
                        setTypeface(null, Typeface.BOLD)
                        setPadding(0, dp(3), 0, 0)
                    }
                )
            }"""

    new_shift_card = """        dayData?.shifts?.forEach { shift ->
            hasAny = true
            val card = LinearLayout(context).apply {
                orientation = VERTICAL
                background = UiStyleHelper.cardCornerAccentBg(
                    context = context,
                    fillHex = altBg,
                    radiusDp = 14f,
                    accentHex = UiStyleHelper.accentHex(context),
                    strong = true
                )
                setPadding(dp(14), dp(12), dp(14), dp(12))
            }
            card.addView(
                TextView(context).apply {
                    text = "${shift.startText} – ${shift.endText}"
                    setTextColor(Color.parseColor(UiStyleHelper.accentHex(context)))
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 17f)
                    setTypeface(null, Typeface.BOLD)
                    UiStyleHelper.applyTabularNums(this)
                }
            )
            val cleanLoc = shift.location.replace(Regex("^\\\\d+\\\\s*"), "").trim()
            if (cleanLoc.isNotEmpty()) {
                card.addView(
                    TextView(context).apply {
                        text = cleanLoc
                        setTextColor(Color.parseColor(UiStyleHelper.textPrimaryHex(context)))
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f)
                        setTypeface(null, Typeface.BOLD)
                        setPadding(0, dp(3), 0, 0)
                    }
                )
            }"""

    broken_regex_snippet = 'val cleanLoc = shift.location.replace(Regex("^\\d+\\s*"), "").trim()'
    fixed_regex_snippet = 'val cleanLoc = shift.location.replace(Regex("^\\\\d+\\\\s*"), "").trim()'
    if broken_regex_snippet in text:
        text = replace_once(text, broken_regex_snippet, fixed_regex_snippet, "NativeShiftsView: korjattu Regex-escape")
    else:
        text = replace_once(text, old_shift_card, new_shift_card, "NativeShiftsView.showDayDetailsDialog: reunakorostus ja osastonumeron siivous")

    if text != orig:
        write_text_keep_nl(path, text, nl)
        return True
    return False


def patch_build_gradle(path: Path, should_bump: bool) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    if should_bump:
        m_code = re.search(r"versionCode\s*=\s*(\d+)", text)
        if m_code:
            old_code = int(m_code.group(1))
            new_code = old_code + 1
            text = text[:m_code.start()] + f"versionCode = {new_code}" + text[m_code.end():]
            print(f"  [PÄIVITETTY] versionCode {old_code} -> {new_code}")

        m_name = re.search(r'versionName\s*=\s*"(\d+)\.(\d+)\.(\d+)"', text)
        if m_name:
            maj, minor, patch_num = int(m_name.group(1)), int(m_name.group(2)), int(m_name.group(3))
            old_name = f"{maj}.{minor}.{patch_num}"
            new_name = f"{maj}.{minor}.{patch_num + 1}"
            text = text[:m_name.start()] + f'versionName = "{new_name}"' + text[m_name.end():]
            print(f'  [PÄIVITETTY] versionName "{old_name}" -> "{new_name}"')
    else:
        print("  [OK - jo sovellettu] versiota ei koroteta toistuvassa ajossa")

    if text != orig:
        write_text_keep_nl(path, text, nl)
        return True
    return False


def main() -> int:
    changed = 0
    missing = 0

    for filename, fn in [
        ("MainActivity.kt", patch_main_activity),
        ("NativeShiftsView.kt", patch_native_shifts_view),
    ]:
        fpath = find_file(filename)
        if fpath is None:
            print(f"[VIRHE] {filename} ei löytynyt!")
            missing += 1
            continue
        print(f"Käsitellään: {fpath}")
        if fn(fpath):
            changed += 1

    total_changed = changed
    gr_path = find_file("build.gradle.kts")
    if gr_path is not None:
        print(f"Käsitellään: {gr_path}")
        if patch_build_gradle(gr_path, should_bump=(changed > 0)):
            total_changed += 1
    else:
        print("[EI LÖYTYNYT] build.gradle.kts")

    print(f"\nValmis! Muokattuja tiedostoja: {total_changed}.")
    return 1 if missing > 0 else 0


if __name__ == "__main__":
    sys.exit(main())
