#!/usr/bin/env python3
"""
Numeron Vuorovahti (V2-with-light-theme) – Korttien hennot reunakorostukset, alasvedettävät BottomSheetit,
Uusi/Muokkaa leimaus -BottomSheet ja takaisin-navigoinnin korjaus (vaalea, tumma & AMOLED):
- UiStyleHelper.kt:
  * Lisää CornerAccentDrawable-piirtimen ja apufunktiot (cardCornerAccentBg, heroCornerAccentBg,
    rippleCardCornerAccentBg), jotka piirtävät kortin vasempaan ja yläreunaan hennon,
    molemmista päistään häipyvän korostusviivan (säädetty erikseen vaalealle, tummalle ja AMOLED-teemalle)
  * Lisää createBottomSheetDialog()-funktioon aidon alasveto-sulkemiseleen (drag-to-dismiss),
    hennon yläkulmakorostuksen, näppäimistön SOFT_INPUT_ADJUST_RESIZE -tuen sekä AMOLED-tummennuksen
- NativeStampView.kt:
  * Lisää hennon ylä- ja vasemman reunan korostuksen Tänään-, Leimaus- ja Viimeisimmät leimaukset -kortteihin
    (Leimaus-kortin korostusväri mukautuu sisään/ulos-tilaan ja teemaan)
- NativeRequestsView.kt:
  * Päivittää toivekortit käyttämään yhtenäistä kaareutuvaa ja häipyvää tilavärikorostusta
- NativeShiftsView.kt:
  * Lisää isOnCurrentMonth()-apumetodin ja hennon korostusviivan kuukausikoostekorttiin
- MainActivity.kt:
  * Korjaa setupBackNavigation()-kuuntelijan (ei enää poista kuuntelijaa käytöstä):
    overlay auki -> sulje overlay; Vuorot muussa kuussa -> kuluvaan kuukauteen;
    Vuorot (kuluva kuu) / Toiveet -> Leimaus-välilehdelle; Leimaus -> taustalle (moveTaskToBack)
  * Avaa "Puuttuva leimaus" ja "Muokkaa leimausta" -lomakkeet alhaalta nousevana, alasvedettävänä
    BottomSheet-korttina suoraan natiivin Leimaus-sivun päällä (sama tyyli kuin Kalenterimuutosten hallinta,
    vaalea / tumma / AMOLED -teemoilla)
- app/build.gradle.kts:
  * Nostaa versionCode +1 ja versionName +1 vain tiedostojen muuttuessa (idempotentti)
"""

import re
import sys
from pathlib import Path

NEW_CLOSE_OVERLAY_AND_SHEET_KT = '        if (refreshNative) {\n            when (currentTab) {\n                Tab.STAMP -> ensureNativeStampView().refreshFromNetwork()\n                Tab.SHIFTS -> ensureNativeShiftsView().refreshFromCacheAndNetwork()\n                Tab.REQUESTS -> ensureNativeRequestsView().refreshAfterWebEdit()\n            }\n        }\n    }\n\n    @SuppressLint("SetJavaScriptEnabled")\n    private fun openStampFormBottomSheet(action: String) {\n        val baseUrl = getBaseUrl()\n        val en = DemoModeHelper.isEnglish(this)\n        if (baseUrl.isBlank()) {\n            Toast.makeText(\n                this,\n                if (en) "Set organization ID in settings first" else "Aseta ensin organisaatiotunnus asetuksista",\n                Toast.LENGTH_LONG\n            ).show()\n            return\n        }\n\n        try {\n            activeStampSheetDialog?.dismiss()\n        } catch (_: Exception) {\n        }\n        activeStampSheetDialog = null\n\n        val isEdit = action.startsWith("EDIT:")\n        val rowIdDigits = if (isEdit) action.removePrefix("EDIT:").filter { it.isDigit() } else ""\n        val isLightSheet = UiStyleHelper.isLight(this)\n        val isAmoledSheet = UiStyleHelper.isAmoled(this)\n        val cardHex = UiStyleHelper.cardHex(this)\n        val cardColor = Color.parseColor(cardHex)\n        val accentHex = UiStyleHelper.accentHex(this)\n        val sheetAccentHex = if (isEdit) accentHex else (if (isLightSheet) "#16A34A" else "#22C55E")\n        val primaryColor = Color.parseColor(UiStyleHelper.textPrimaryHex(this))\n        val mutedColor = Color.parseColor(UiStyleHelper.textMutedHex(this))\n\n        val dp20 = UiStyleHelper.dp(this, 20)\n\n        val sheetContent = LinearLayout(this).apply {\n            orientation = LinearLayout.VERTICAL\n            setPadding(dp20, 0, dp20, UiStyleHelper.dp(this@MainActivity, 4))\n        }\n\n        val headerArea = LinearLayout(this).apply {\n            orientation = LinearLayout.VERTICAL\n            setPadding(0, UiStyleHelper.dp(this@MainActivity, 2), 0, UiStyleHelper.dp(this@MainActivity, 10))\n        }\n        headerArea.addView(\n            TextView(this).apply {\n                text = if (en) "TIME STAMPING" else "TYÖAIKALEIMAUS"\n                setTextColor(Color.parseColor(sheetAccentHex))\n                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)\n                setTypeface(null, Typeface.BOLD)\n                letterSpacing = 0.06f\n            }\n        )\n        headerArea.addView(\n            TextView(this).apply {\n                text = if (isEdit) {\n                    if (en) "Edit stamp" else "Muokkaa leimausta"\n                } else {\n                    if (en) "New stamp" else "Uusi leimaus"\n                }\n                setTextColor(primaryColor)\n                setTextSize(TypedValue.COMPLEX_UNIT_SP, 19f)\n                setTypeface(null, Typeface.BOLD)\n                setPadding(0, UiStyleHelper.dp(this@MainActivity, 2), 0, 0)\n            }\n        )\n        sheetContent.addView(\n            headerArea,\n            LinearLayout.LayoutParams(\n                LinearLayout.LayoutParams.MATCH_PARENT,\n                LinearLayout.LayoutParams.WRAP_CONTENT\n            )\n        )\n\n        val screenH = resources.displayMetrics.heightPixels\n        val formHeightPx = minOf(UiStyleHelper.dp(this, 490), (screenH * 0.66f).toInt())\n            .coerceAtLeast(UiStyleHelper.dp(this, 360))\n\n        val formHost = FrameLayout(this).apply {\n            setBackgroundColor(cardColor)\n        }\n        val sheetWebView = WebView(this).apply {\n            setBackgroundColor(cardColor)\n            alpha = 0f\n            settings.javaScriptEnabled = true\n            settings.domStorageEnabled = true\n            settings.userAgentString = WebSettings.getDefaultUserAgent(this@MainActivity)\n            webChromeClient = WebChromeClient()\n        }\n        formHost.addView(\n            sheetWebView,\n            FrameLayout.LayoutParams(\n                FrameLayout.LayoutParams.MATCH_PARENT,\n                FrameLayout.LayoutParams.MATCH_PARENT\n            )\n        )\n\n        val loadingSpinner = ProgressBar(this).apply {\n            isIndeterminate = true\n            indeterminateTintList = ColorStateList.valueOf(Color.parseColor(accentHex))\n        }\n        formHost.addView(\n            loadingSpinner,\n            FrameLayout.LayoutParams(\n                FrameLayout.LayoutParams.WRAP_CONTENT,\n                FrameLayout.LayoutParams.WRAP_CONTENT,\n                Gravity.CENTER\n            )\n        )\n        sheetContent.addView(\n            formHost,\n            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, formHeightPx)\n        )\n\n        var sheetClosed = false\n        var formRevealed = false\n        var reauthAttempted = false\n        var sheetLoadJob: Job? = null\n\n        val sheetDialog = UiStyleHelper.createBottomSheetDialog(\n            context = this,\n            contentView = sheetContent,\n            accentHex = sheetAccentHex,\n            wrapInScrollView = false,\n            dragHeaderExtraPx = UiStyleHelper.dp(this, 58),\n            canChildScrollUp = { true }\n        )\n        activeStampSheetDialog = sheetDialog\n\n        val btnCloseSheet = Button(this).apply {\n            text = if (en) "Close" else "Sulje"\n            isAllCaps = false\n            setTextColor(mutedColor)\n            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)\n            background = UiStyleHelper.rippleTransparentBg(this@MainActivity, 12f)\n            setOnClickListener { sheetDialog.dismiss() }\n        }\n        sheetContent.addView(\n            btnCloseSheet,\n            LinearLayout.LayoutParams(\n                LinearLayout.LayoutParams.MATCH_PARENT,\n                UiStyleHelper.dp(this, 40)\n            ).apply {\n                topMargin = UiStyleHelper.dp(this@MainActivity, 6)\n            }\n        )\n\n        fun revealForm() {\n            if (sheetClosed || formRevealed) return\n            formRevealed = true\n            loadingSpinner.visibility = View.GONE\n            sheetWebView.animate()\n                .alpha(1f)\n                .setDuration(160L)\n                .start()\n        }\n\n        fun closeSheet(refreshNative: Boolean) {\n            if (sheetClosed) return\n            sheetClosed = true\n            if (sheetDialog.isShowing) {\n                sheetDialog.dismiss()\n            }\n            if (refreshNative && !isFinishing && !isDestroyed) {\n                SessionCookieStore.importFromWebViewCookieManager(this@MainActivity, baseUrl)\n                ensureNativeStampView().refreshFromNetwork()\n            }\n        }\n\n        val sheetCssVars = when {\n            isLightSheet -> ":root{" +\n                "--vv-bg:#FFFFFF;--vv-card:#FFFFFF;--vv-card-alt:#F1F5F9;--vv-input:#F1F5F9;" +\n                "--vv-btn:#E2E8F0;--vv-border:#E2E8F0;--vv-border-strong:#CBD5E1;--vv-hover:#E2E8F0;" +\n                "--vv-text:#0F172A;--vv-text-sec:#334155;--vv-muted:#64748B;--vv-hint:#94A3B8;" +\n                "--vv-accent:#0284C7;--vv-primary:#16A34A;--vv-primary-fg:#FFFFFF;" +\n                "--vv-danger-bg:#FEE2E2;--vv-danger-bd:#DC2626;--vv-danger-fg:#991B1B;" +\n                "--vv-warn-bg:#FEF3C7;--vv-warn-bd:#D97706;--vv-warn-fg:#92400E;" +\n                "--vv-ok-bg:#DCFCE7;--vv-ok-bd:#16A34A;--vv-ok-fg:#166534;" +\n                "}"\n            isAmoledSheet -> ":root{" +\n                "--vv-bg:#0C1017;--vv-card:#0C1017;--vv-card-alt:#06080C;--vv-input:#06080C;" +\n                "--vv-btn:#141B26;--vv-border:#1E293B;--vv-border-strong:#263447;--vv-hover:#1E293B;" +\n                "--vv-text:#F1F5F9;--vv-text-sec:#CBD5E1;--vv-muted:#94A3B8;--vv-hint:#64748B;" +\n                "--vv-accent:#38BDF8;--vv-primary:#16A34A;--vv-primary-fg:#FFFFFF;" +\n                "--vv-danger-bg:#3F1D24;--vv-danger-bd:#DC2626;--vv-danger-fg:#FEE2E2;" +\n                "--vv-warn-bg:#3B2810;--vv-warn-bd:#F59E0B;--vv-warn-fg:#FEF3C7;" +\n                "--vv-ok-bg:#0F2E26;--vv-ok-bd:#10B981;--vv-ok-fg:#D1FAE5;" +\n                "}"\n            else -> ":root{" +\n                "--vv-bg:#141E2C;--vv-card:#141E2C;--vv-card-alt:#0F1722;--vv-input:#0F1722;" +\n                "--vv-btn:#1C2838;--vv-border:#253447;--vv-border-strong:#314359;--vv-hover:#253447;" +\n                "--vv-text:#F1F5F9;--vv-text-sec:#CBD5E1;--vv-muted:#94A3B8;--vv-hint:#64748B;" +\n                "--vv-accent:#38BDF8;--vv-primary:#16A34A;--vv-primary-fg:#FFFFFF;" +\n                "--vv-danger-bg:#3F1D24;--vv-danger-bd:#DC2626;--vv-danger-fg:#FEE2E2;" +\n                "--vv-warn-bg:#3B2810;--vv-warn-bd:#F59E0B;--vv-warn-fg:#FEF3C7;" +\n                "--vv-ok-bg:#0F2E26;--vv-ok-bd:#10B981;--vv-ok-fg:#D1FAE5;" +\n                "}"\n        }\n\n        val sheetFormCss = (sheetCssVars + """\n            html, body {\n                background-color: var(--vv-card) !important;\n                background-image: none !important;\n                color: var(--vv-text) !important;\n                font-family: -apple-system, BlinkMacSystemFont, "Segoe UI", Roboto, sans-serif !important;\n                margin: 0 !important;\n                padding: 0 !important;\n                overflow: hidden !important;\n            }\n            header, nav, footer, .drw-fog-of-war, .modal-backdrop, #waitPunch, .fog-of-war-punch, #wait, .fog-of-war {\n                display: none !important;\n            }\n            #forgotStampPanel:not(.force-open) { display: none !important; }\n            #forgotStampPanel.force-open:not(.minimized) {\n                display: block !important;\n                position: fixed !important;\n                inset: 0 !important;\n                z-index: 1050 !important;\n                background-color: var(--vv-card) !important;\n                border: none !important;\n                border-radius: 0 !important;\n                box-shadow: none !important;\n                padding: 0 2px 10px 2px !important;\n                margin: 0 !important;\n                max-height: none !important;\n                overflow-y: auto !important;\n                -webkit-overflow-scrolling: touch !important;\n                color: var(--vv-text) !important;\n            }\n            #forgotStampPanel .panel, #forgotStampPanel .panel-default, #forgotStampPanel .panel-body,\n            #forgotStampPanel .whitebox, #forgotStampPanel .box {\n                background: transparent !important;\n                border: none !important;\n                box-shadow: none !important;\n                padding: 0 !important;\n                margin: 0 !important;\n            }\n            #forgotStampPanel h1, #forgotStampPanel h2, #forgotStampPanel h3, #forgotStampPanel h4,\n            #cancelPunchForgottenButtonHeader, #forgotStampPanel button.close, #forgotStampPanel .close,\n            #cancelPunchForgottenButton,\n            .modal .modal-header, .modal button.close {\n                display: none !important;\n            }\n            .modal.in, .modal.show {\n                display: block !important;\n                position: fixed !important;\n                inset: 0 !important;\n                z-index: 1060 !important;\n                background-color: var(--vv-card) !important;\n                padding: 0 !important;\n                overflow-y: auto !important;\n            }\n            .modal.in .modal-dialog, .modal.show .modal-dialog {\n                margin: 0 !important;\n                width: 100% !important;\n                max-width: 100% !important;\n            }\n            .modal .modal-content {\n                background-color: var(--vv-card) !important;\n                border: none !important;\n                border-radius: 0 !important;\n                box-shadow: none !important;\n                color: var(--vv-text) !important;\n            }\n            .modal .modal-body { padding: 0 2px 8px 2px !important; }\n            .modal .modal-footer {\n                background: transparent !important;\n                border: none !important;\n                padding: 10px 2px 4px 2px !important;\n            }\n            .forgotten-stamp-labels, #forgotStampPanel label, .modal label {\n                color: var(--vv-muted) !important;\n                font-size: 12.5px !important;\n                font-weight: 600 !important;\n                margin-top: 8px !important;\n                margin-bottom: 4px !important;\n                display: block !important;\n            }\n            #forgotStampPanel p, .modal p {\n                color: var(--vv-text-sec) !important;\n                font-size: 13px !important;\n            }\n            #dropdownMenu2, #dropdownMenuStampDirection,\n            #forgotStampPanel input, #forgotStampPanel select, #forgotStampPanel textarea, #forgotStampPanel .form-control,\n            .modal input, .modal select, .modal textarea, .modal .form-control {\n                background-color: var(--vv-input) !important;\n                color: var(--vv-text) !important;\n                border: 1px solid var(--vv-border-strong) !important;\n                border-radius: 12px !important;\n                box-shadow: none !important;\n                font-size: 14px !important;\n            }\n            #dropdownMenu2, #dropdownMenuStampDirection {\n                width: 100% !important;\n                display: flex !important;\n                justify-content: space-between !important;\n                align-items: center !important;\n                padding: 10px 12px !important;\n                min-height: 42px !important;\n            }\n            #forgotStampPanel textarea, .modal textarea {\n                padding: 10px 12px !important;\n                min-height: 74px !important;\n            }\n            .k-widget, .k-dropdown-wrap, .k-picker-wrap, .k-numeric-wrap, .k-select, .k-input,\n            .k-picker, .k-dropdownlist, .k-input-inner, .k-input-value-text {\n                background-color: var(--vv-input) !important;\n                color: var(--vv-text) !important;\n                border-color: var(--vv-border-strong) !important;\n                border-radius: 12px !important;\n            }\n            .k-input-button {\n                background-color: var(--vv-btn) !important;\n                color: var(--vv-text) !important;\n                border-left: 1px solid var(--vv-border-strong) !important;\n            }\n            .k-animation-container, .k-popup, .k-list-container, .k-list, .k-list-ul, .k-calendar, .k-time-list-wrapper {\n                z-index: 10002 !important;\n                background-color: var(--vv-card) !important;\n                color: var(--vv-text) !important;\n                border: 1px solid var(--vv-border-strong) !important;\n                border-radius: 12px !important;\n            }\n            .k-calendar-header, .k-calendar-view, .k-calendar td, .k-calendar th {\n                background-color: var(--vv-card) !important;\n                color: var(--vv-text) !important;\n                border-color: var(--vv-border) !important;\n            }\n            .k-calendar td.k-selected .k-link, .k-calendar td.k-state-selected .k-link {\n                background-color: var(--vv-accent) !important;\n                color: #FFFFFF !important;\n            }\n            .k-list .k-item, .k-list-item, .k-time-list .k-item {\n                color: var(--vv-text) !important;\n                background-color: var(--vv-card) !important;\n                padding: 10px 12px !important;\n            }\n            .k-list .k-item:hover, .k-list .k-state-focused, .k-list .k-state-selected,\n            .k-list-item:hover, .k-list-item.k-hover, .k-list-item.k-selected, .k-list-item.k-focus {\n                background-color: var(--vv-hover) !important;\n                color: var(--vv-text) !important;\n            }\n            .dropdown-menu {\n                background-color: var(--vv-card) !important;\n                border: 1px solid var(--vv-border-strong) !important;\n                border-radius: 12px !important;\n                z-index: 10002 !important;\n            }\n            .dropdown-menu > li > a {\n                color: var(--vv-text) !important;\n                padding: 10px 14px !important;\n            }\n            .dropdown-menu > li > a:hover, .dropdown-menu > li > a:focus {\n                background-color: var(--vv-hover) !important;\n                color: var(--vv-text) !important;\n            }\n            #forgotStampPanel .btn-primary, .modal .btn-primary, #savePunchForgottenButton {\n                width: 100% !important;\n                display: block !important;\n                margin-top: 12px !important;\n                padding: 12px 16px !important;\n                min-height: 46px !important;\n                border-radius: 12px !important;\n                border: none !important;\n                background: linear-gradient(180deg, #16A34A, #15803D) !important;\n                color: #FFFFFF !important;\n                font-size: 15px !important;\n                font-weight: 700 !important;\n                text-align: center !important;\n            }\n            .alert-danger { background-color: var(--vv-danger-bg) !important; border-color: var(--vv-danger-bd) !important; color: var(--vv-danger-fg) !important; border-radius: 10px !important; padding: 10px 12px !important; }\n            .alert-warning { background-color: var(--vv-warn-bg) !important; border-color: var(--vv-warn-bd) !important; color: var(--vv-warn-fg) !important; border-radius: 10px !important; padding: 10px 12px !important; }\n            .alert-success { background-color: var(--vv-ok-bg) !important; border-color: var(--vv-ok-bd) !important; color: var(--vv-ok-fg) !important; border-radius: 10px !important; padding: 10px 12px !important; }\n        """).trimIndent()\n            .replace("\\r", " ")\n            .replace("\\n", " ")\n            .replace("\\\\", "\\\\\\\\")\n            .replace("\'", "\\\\\'")\n\n        sheetWebView.addJavascriptInterface(\n            object {\n                @JavascriptInterface\n                fun onFormReady() {\n                    runOnUiThread { revealForm() }\n                }\n\n                @JavascriptInterface\n                fun onSheetClose(refreshNative: Boolean) {\n                    runOnUiThread { closeSheet(refreshNative) }\n                }\n            },\n            "SheetBridge"\n        )\n\n        CookieManager.getInstance().setAcceptCookie(true)\n        CookieManager.getInstance().setAcceptThirdPartyCookies(sheetWebView, true)\n\n        sheetWebView.webViewClient = object : WebViewClient() {\n            override fun shouldInterceptRequest(\n                view: WebView?,\n                request: WebResourceRequest?\n            ): WebResourceResponse? {\n                val url = request?.url?.toString()?.lowercase()\n                    ?: return super.shouldInterceptRequest(view, request)\n                if (url.contains("amplitude") || url.contains("eligibility.")) {\n                    return WebResourceResponse("application/javascript", "UTF-8", ByteArrayInputStream(ByteArray(0)))\n                }\n                if (BLOCKED_CSS_PATTERNS.any { url.contains(it) }) {\n                    return WebResourceResponse("text/css", "UTF-8", ByteArrayInputStream(ByteArray(0)))\n                }\n                return super.shouldInterceptRequest(view, request)\n            }\n\n            override fun onPageFinished(view: WebView?, url: String?) {\n                super.onPageFinished(view, url)\n                if (url == null || sheetClosed || isFinishing || isDestroyed) return\n\n                if (url.contains("/Login/", ignoreCase = true)) {\n                    if (!reauthAttempted) {\n                        reauthAttempted = true\n                        sheetLoadJob?.cancel()\n                        sheetLoadJob = scope.launch {\n                            val ok = BackgroundAuthHelper.ensureAuthenticatedSession(this@MainActivity, forceRefresh = true)\n                            if (!sheetClosed && !isFinishing && !isDestroyed) {\n                                if (ok) {\n                                    SessionCookieStore.syncToWebViewCookieManager(this@MainActivity, baseUrl)\n                                    sheetWebView.loadUrl("$baseUrl/WorktimeStamping")\n                                } else {\n                                    closeSheet(refreshNative = false)\n                                    Toast.makeText(\n                                        this@MainActivity,\n                                        if (en) "Session expired – check login in Settings" else "Istunto vanhentunut – tarkista kirjautuminen asetuksista",\n                                        Toast.LENGTH_LONG\n                                    ).show()\n                                }\n                            }\n                        }\n                    } else {\n                        closeSheet(refreshNative = false)\n                    }\n                    return\n                }\n\n                if (!url.contains("/WorktimeStamping", ignoreCase = true)) {\n                    view?.loadUrl("$baseUrl/WorktimeStamping")\n                    return\n                }\n\n                SessionCookieStore.importFromWebViewCookieManager(this@MainActivity, baseUrl)\n                val openActionJs = if (isEdit && rowIdDigits.isNotEmpty()) {\n                    """\n                    var triggered = false;\n                    if (typeof window.getStampEditModal === \'function\') {\n                        try { window.getStampEditModal($rowIdDigits); triggered = true; } catch(e) {}\n                    }\n                    if (!triggered) {\n                        var rows = document.querySelectorAll(\'#table-latest-stamps tbody tr\');\n                        for (var ri = 0; ri < rows.length; ri++) {\n                            var tr = rows[ri];\n                            var meta = (tr.getAttribute(\'onclick\') || \'\') + \' \' + (tr.getAttribute(\'data-id\') || \'\') + \' \' + (tr.id || \'\');\n                            if (meta.indexOf(\'$rowIdDigits\') !== -1) { tr.click(); break; }\n                        }\n                    }\n                    """.trimIndent()\n                } else {\n                    """\n                    try {\n                        if (typeof window.reloadForgottenStampPane === \'function\') window.reloadForgottenStampPane();\n                        if (typeof window.openForgottenStampPane === \'function\') window.openForgottenStampPane();\n                        var fb = document.getElementById(\'forgottenStampButton\');\n                        if (fb) fb.click();\n                    } catch(e) {}\n                    """.trimIndent()\n                }\n\n                val initJs = """\n                    (function() {\n                        var st = document.getElementById(\'vv-sheet-theme\');\n                        if (!st) {\n                            st = document.createElement(\'style\');\n                            st.id = \'vv-sheet-theme\';\n                            (document.head || document.documentElement).appendChild(st);\n                        }\n                        st.textContent = \'$sheetFormCss\';\n\n                        window._vvSheetCloseSent = false;\n                        window._vvSheetSeenOpen = false;\n                        window._vvSheetReadySent = false;\n                        window._vvSheetOpenedAt = Date.now();\n\n                        function getPanel() {\n                            return document.getElementById(\'forgotStampPanel\') || document.querySelector(\'[id*="forgotStampPanel" i], [id*="ForgotStampPanel" i]\');\n                        }\n                        function isVis(el) {\n                            if (!el) return false;\n                            if (el.classList.contains(\'minimized\') || el.classList.contains(\'hidden\') || el.classList.contains(\'hide\')) return false;\n                            var cs = window.getComputedStyle(el);\n                            return cs && cs.display !== \'none\' && cs.visibility !== \'hidden\' && parseFloat(cs.opacity || \'1\') > 0;\n                        }\n                        function hasOpenModal() {\n                            var ms = document.querySelectorAll(\'.modal\');\n                            for (var i = 0; i < ms.length; i++) {\n                                var m = ms[i];\n                                if (m.id && m.id.toLowerCase().indexOf(\'session\') !== -1) continue;\n                                if ((m.classList.contains(\'in\') || m.classList.contains(\'show\')) && isVis(m)) return true;\n                            }\n                            return false;\n                        }\n                        function hideCancelButtons(rootEl) {\n                            if (!rootEl) return;\n                            var btns = rootEl.querySelectorAll(\'button, input[type="button"], a.btn\');\n                            for (var i = 0; i < btns.length; i++) {\n                                var lbl = (btns[i].innerText || btns[i].value || \'\').replace(/\\s+/g, \' \').trim().toLowerCase();\n                                if (lbl === \'peruuta\' || lbl === \'cancel\' || lbl === \'sulje\' || lbl === \'close\' || lbl === \'avbryt\') {\n                                    btns[i].style.setProperty(\'display\', \'none\', \'important\');\n                                }\n                            }\n                        }\n                        function notifyReady() {\n                            if (window._vvSheetReadySent) return;\n                            window._vvSheetReadySent = true;\n                            if (window.SheetBridge && typeof window.SheetBridge.onFormReady === \'function\') {\n                                window.SheetBridge.onFormReady();\n                            }\n                        }\n                        function notifyClose(refreshNative) {\n                            if (window._vvSheetCloseSent) return;\n                            window._vvSheetCloseSent = true;\n                            if (window.SheetBridge && typeof window.SheetBridge.onSheetClose === \'function\') {\n                                window.SheetBridge.onSheetClose(!!refreshNative);\n                            }\n                        }\n                        function forceShowPanel() {\n                            var p = getPanel();\n                            if (p) {\n                                p.classList.remove(\'minimized\', \'hidden\', \'hide\');\n                                p.classList.add(\'force-open\');\n                                p.style.display = \'block\';\n                                hideCancelButtons(p);\n                                window._vvSheetSeenOpen = true;\n                                notifyReady();\n                            }\n                        }\n\n                        if (typeof window.openForgottenStampPane === \'function\' && !window._vvSheetOpenWrap) {\n                            window._vvSheetOpenWrap = true;\n                            var origOpen = window.openForgottenStampPane;\n                            window.openForgottenStampPane = function() {\n                                var r = origOpen.apply(this, arguments);\n                                forceShowPanel();\n                                return r;\n                            };\n                        }\n                        if (typeof window.closeForgottenStampPane === \'function\' && !window._vvSheetCloseWrap) {\n                            window._vvSheetCloseWrap = true;\n                            var origClose = window.closeForgottenStampPane;\n                            window.closeForgottenStampPane = function() {\n                                var r = origClose.apply(this, arguments);\n                                if (window._vvSheetSeenOpen && (Date.now() - window._vvSheetOpenedAt) > 650) {\n                                    notifyClose(true);\n                                }\n                                return r;\n                            };\n                        }\n                        if (window.jQuery && !window._vvSheetJqBound) {\n                            window._vvSheetJqBound = true;\n                            try {\n                                window.jQuery(document).on(\'shown.bs.modal\', \'.modal\', function() {\n                                    hideCancelButtons(this);\n                                    window._vvSheetSeenOpen = true;\n                                    window._vvSheetOpenedAt = Date.now();\n                                    notifyReady();\n                                });\n                                window.jQuery(document).on(\'hidden.bs.modal\', \'.modal\', function() {\n                                    if (window._vvSheetSeenOpen && !window._vvSheetCloseSent) {\n                                        notifyClose(true);\n                                    }\n                                });\n                            } catch(e) {}\n                        }\n                        if (document.body && !document.body._vvSheetObs && typeof MutationObserver !== \'undefined\') {\n                            document.body._vvSheetObs = true;\n                            new MutationObserver(function() {\n                                if (window._vvSheetCloseSent) return;\n                                if (hasOpenModal()) {\n                                    var mVis = document.querySelector(\'.modal.in, .modal.show\');\n                                    hideCancelButtons(mVis);\n                                    window._vvSheetSeenOpen = true;\n                                    notifyReady();\n                                    return;\n                                }\n                                var p = getPanel();\n                                if (p && p.classList.contains(\'force-open\') && isVis(p)) {\n                                    hideCancelButtons(p);\n                                    window._vvSheetSeenOpen = true;\n                                    notifyReady();\n                                    return;\n                                }\n                                if (window._vvSheetSeenOpen && (Date.now() - window._vvSheetOpenedAt) > 650) {\n                                    notifyClose(true);\n                                }\n                            }).observe(document.body, { childList: true, subtree: true, attributes: true, attributeFilter: [\'class\', \'style\'] });\n                        }\n\n                        $openActionJs\n                        setTimeout(function() {\n                            if (hasOpenModal()) {\n                                hideCancelButtons(document.querySelector(\'.modal.in, .modal.show\'));\n                                window._vvSheetSeenOpen = true;\n                                notifyReady();\n                            } else {\n                                forceShowPanel();\n                            }\n                        }, 180);\n                        setTimeout(function() {\n                            if (!window._vvSheetReadySent) {\n                                forceShowPanel();\n                                notifyReady();\n                            }\n                        }, 550);\n                    })();\n                """.trimIndent()\n                view?.evaluateJavascript(initJs, null)\n            }\n        }\n\n        sheetDialog.setOnDismissListener {\n            sheetClosed = true\n            sheetLoadJob?.cancel()\n            if (activeStampSheetDialog === sheetDialog) {\n                activeStampSheetDialog = null\n            }\n            try {\n                CookieManager.getInstance().flush()\n                SessionCookieStore.importFromWebViewCookieManager(this@MainActivity, baseUrl)\n            } catch (_: Exception) {\n            }\n            try {\n                (sheetWebView.parent as? ViewGroup)?.removeView(sheetWebView)\n                sheetWebView.stopLoading()\n                sheetWebView.destroy()\n            } catch (_: Exception) {\n            }\n        }\n\n        sheetDialog.show()\n\n        sheetLoadJob = scope.launch {\n            if (!NumeronApiClient.isSessionLikelyValid(this@MainActivity, baseUrl, isAutoStamping = false)) {\n                try {\n                    BackgroundAuthHelper.ensureAuthenticatedSession(this@MainActivity)\n                } catch (_: Exception) {\n                }\n            }\n            if (!sheetClosed && !isFinishing && !isDestroyed) {\n                SessionCookieStore.syncToWebViewCookieManager(this@MainActivity, baseUrl)\n                sheetWebView.loadUrl("$baseUrl/WorktimeStamping")\n            }\n        }\n\n        sheetWebView.postDelayed({\n            if (!sheetClosed && !formRevealed && !isFinishing && !isDestroyed) {\n                revealForm()\n            }\n        }, 3200L)\n    }'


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
    if new in content:
        print(f"  [OK - jo sovellettu] {label}")
        return content
    if old in content:
        print(f"  [PÄIVITETTY] {label}")
        return content.replace(old, new, 1)
    print(f"  [VAROITUS - kohdetta ei löytynyt] {label}")
    return content


def patch_ui_style_helper(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    old_imports = """import android.graphics.Color
import android.graphics.drawable.ColorDrawable"""

    new_imports = """import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.drawable.ColorDrawable"""

    text = replace_once(text, old_imports, new_imports, "UiStyleHelper: grafiikkaimportit")

    old_view_imports = """import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.view.WindowManager
import android.view.animation.DecelerateInterpolator
import android.widget.LinearLayout"""

    new_view_imports = """import android.view.Gravity
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.view.Window
import android.view.WindowManager
import android.view.animation.DecelerateInterpolator
import android.widget.FrameLayout
import android.widget.LinearLayout"""

    text = replace_once(text, old_view_imports, new_view_imports, "UiStyleHelper: ele- ja layout-importit")

    old_time_import = "import java.time.format.DateTimeFormatter\n"
    new_time_import = (
        "import java.time.format.DateTimeFormatter\n"
        "import kotlin.math.abs\n"
        "import kotlin.math.ceil\n"
    )
    if "import kotlin.math.ceil\n" not in text:
        text = replace_once(text, old_time_import, new_time_import, "UiStyleHelper: math-importit")
    else:
        print("  [OK - jo sovellettu] UiStyleHelper: math-importit")

    old_marker = """    fun hairlineBg(
        context: Context,
        fillHex: String,
        radiusDp: Float,
        strokeHex: String? = hairlineHex(context)
    ): GradientDrawable {"""

    new_accent_helpers = """    private class CornerAccentDrawable(
        context: Context,
        accentRgb: Int,
        radiusDp: Float,
        strokeDp: Float,
        alphaInt: Int,
        private val topWidthFraction: Float = 0.64f,
        private val maxLeftFadeDp: Float = 66f
    ) : Drawable() {
        private val strokeWidthPx = dpF(context, strokeDp)
        private val cornerRadiusPx = dpF(context, radiusDp)
        private val maxLeftFadePx = dpF(context, maxLeftFadeDp)
        private val solidColor = Color.argb(
            alphaInt.coerceIn(0, 255),
            Color.red(accentRgb),
            Color.green(accentRgb),
            Color.blue(accentRgb)
        )
        private val transparentColor = Color.argb(
            0,
            Color.red(accentRgb),
            Color.green(accentRgb),
            Color.blue(accentRgb)
        )

        private val borderPath = Path()
        private val arcRect = RectF()
        private var splitX = 0f

        private val verticalPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = strokeWidthPx
            strokeCap = Paint.Cap.BUTT
            strokeJoin = Paint.Join.ROUND
        }
        private val horizontalPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = strokeWidthPx
            strokeCap = Paint.Cap.BUTT
            strokeJoin = Paint.Join.ROUND
        }

        override fun onBoundsChange(bounds: Rect) {
            super.onBoundsChange(bounds)
            val w = bounds.width().toFloat()
            val h = bounds.height().toFloat()
            if (w <= 2f || h <= 2f) return

            val left = bounds.left.toFloat()
            val top = bounds.top.toFloat()
            val half = strokeWidthPx / 2f
            val r = cornerRadiusPx.coerceAtMost(minOf(w, h) / 2f - half).coerceAtLeast(1f)
            val cornerEndX = left + half + r
            val cornerEndY = top + half + r
            splitX = ceil(cornerEndX.toDouble()).toFloat().coerceAtMost(left + w)

            val topEndX = (left + w * topWidthFraction).coerceAtLeast(splitX + 1f)
            val maxBottom = (top + h - half).coerceAtLeast(cornerEndY + 1f)
            val desiredBottom = cornerEndY + minOf((maxBottom - cornerEndY) * 0.72f, maxLeftFadePx)
            val bottomEndY = desiredBottom.coerceAtMost(maxBottom).coerceAtLeast(cornerEndY + 1f)

            borderPath.reset()
            borderPath.moveTo(left + half, bottomEndY)
            borderPath.lineTo(left + half, cornerEndY)
            arcRect.set(left + half, top + half, left + half + 2f * r, top + half + 2f * r)
            borderPath.arcTo(arcRect, 180f, 90f, false)
            borderPath.lineTo(topEndX, top + half)

            verticalPaint.shader = LinearGradient(
                left, cornerEndY,
                left, bottomEndY,
                intArrayOf(solidColor, solidColor, transparentColor),
                floatArrayOf(0f, 0.22f, 1f),
                Shader.TileMode.CLAMP
            )

            horizontalPaint.shader = LinearGradient(
                splitX, top,
                topEndX, top,
                intArrayOf(solidColor, solidColor, transparentColor),
                floatArrayOf(0f, 0.24f, 1f),
                Shader.TileMode.CLAMP
            )
        }

        override fun draw(canvas: Canvas) {
            if (bounds.isEmpty) return
            val saveLeft = canvas.save()
            canvas.clipRect(bounds.left.toFloat(), bounds.top.toFloat(), splitX, bounds.bottom.toFloat())
            canvas.drawPath(borderPath, verticalPaint)
            canvas.restoreToCount(saveLeft)

            if (splitX < bounds.right.toFloat()) {
                val saveTop = canvas.save()
                canvas.clipRect(splitX, bounds.top.toFloat(), bounds.right.toFloat(), bounds.bottom.toFloat())
                canvas.drawPath(borderPath, horizontalPaint)
                canvas.restoreToCount(saveTop)
            }
        }

        override fun setAlpha(alpha: Int) {
            verticalPaint.alpha = alpha
            horizontalPaint.alpha = alpha
        }

        override fun setColorFilter(colorFilter: ColorFilter?) {
            verticalPaint.colorFilter = colorFilter
            horizontalPaint.colorFilter = colorFilter
        }

        @Suppress("OVERRIDE_DEPRECATION")
        override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
    }

    private fun cardAccentAlpha(context: Context, strong: Boolean): Int =
        when (resolveSurfaceStyle(context)) {
            SurfaceStyle.LIGHT -> if (strong) 125 else 85
            SurfaceStyle.AMOLED -> if (strong) 175 else 120
            SurfaceStyle.DARK -> if (strong) 150 else 102
        }

    fun cardCornerAccentBg(
        context: Context,
        fillHex: String,
        radiusDp: Float = 16f,
        accentHex: String = accentHex(context),
        strong: Boolean = false
    ): Drawable {
        val base = hairlineBg(context, fillHex, radiusDp)
        val accent = CornerAccentDrawable(
            context = context,
            accentRgb = Color.parseColor(accentHex),
            radiusDp = radiusDp,
            strokeDp = if (strong) 1.35f else 1.15f,
            alphaInt = cardAccentAlpha(context, strong)
        )
        return LayerDrawable(arrayOf(base, accent))
    }

    fun heroCornerAccentBg(
        context: Context,
        startHex: String,
        endHex: String,
        radiusDp: Float = 16f,
        accentHex: String = accentHex(context),
        strong: Boolean = true
    ): Drawable {
        val base = gradientRoundedBg(context, startHex, endHex, radiusDp, GradientDrawable.Orientation.TL_BR)
        val accent = CornerAccentDrawable(
            context = context,
            accentRgb = Color.parseColor(accentHex),
            radiusDp = radiusDp,
            strokeDp = 1.4f,
            alphaInt = cardAccentAlpha(context, strong),
            topWidthFraction = 0.72f,
            maxLeftFadeDp = 82f
        )
        return LayerDrawable(arrayOf(base, accent))
    }

    fun rippleCardCornerAccentBg(
        context: Context,
        fillHex: String,
        radiusDp: Float = 16f,
        accentHex: String = accentHex(context),
        strong: Boolean = false,
        rippleHex: String = rippleAccentHex(context)
    ): Drawable = wrapRipple(context, cardCornerAccentBg(context, fillHex, radiusDp, accentHex, strong), radiusDp, rippleHex)

    fun hairlineBg(
        context: Context,
        fillHex: String,
        radiusDp: Float,
        strokeHex: String? = hairlineHex(context)
    ): GradientDrawable {"""

    text = replace_once(text, old_marker, new_accent_helpers, "UiStyleHelper: CornerAccentDrawable ja korttikorostusfunktiot")

    old_sheet_fn = """    fun createBottomSheetDialog(context: Context, contentView: View): Dialog {
        val cardBg = cardHex(context)
        val topR = dpF(context, 22f)
        val sheetBg = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            setColor(Color.parseColor(cardBg))
            cornerRadii = floatArrayOf(topR, topR, topR, topR, 0f, 0f, 0f, 0f)
            setStroke(1, Color.parseColor(hairlineHex(context)))
        }

        val sheetRoot = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            background = sheetBg
            setPadding(0, dp(context, 10), 0, dp(context, 12))
        }

        val handle = View(context).apply {
            background = roundedBg(context, sheetHandleHex(context), "#00000000", 99f, 0)
        }
        sheetRoot.addView(
            handle,
            LinearLayout.LayoutParams(dp(context, 38), dp(context, 4)).apply {
                gravity = Gravity.CENTER_HORIZONTAL
                bottomMargin = dp(context, 8)
            }
        )

        val scroll = ScrollView(context).apply {
            isFillViewport = false
            overScrollMode = View.OVER_SCROLL_IF_CONTENT_SCROLLS
        }
        scroll.addView(
            contentView,
            ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        )
        sheetRoot.addView(
            scroll,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        )

        val dialog = Dialog(context)
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
        dialog.setContentView(sheetRoot)
        dialog.setCancelable(true)
        dialog.setCanceledOnTouchOutside(true)

        dialog.window?.apply {
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            setGravity(Gravity.BOTTOM)
            setLayout(WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.WRAP_CONTENT)
            setDimAmount(if (isLight(context)) 0.42f else 0.62f)
            addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
        }

        dialog.setOnShowListener {
            sheetRoot.translationY = dp(context, 48).toFloat()
            sheetRoot.alpha = 0.7f
            sheetRoot.animate()
                .translationY(0f)
                .alpha(1f)
                .setDuration(190L)
                .setInterpolator(DecelerateInterpolator())
                .start()
        }

        return dialog
    }"""

    new_sheet_fn = """    private class SwipeDismissSheetLayout(
        context: Context,
        private val dragHeaderBottomProvider: () -> Int,
        private val canChildScrollUpProvider: () -> Boolean,
        private val onDismissRequested: () -> Unit
    ) : LinearLayout(context) {
        private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop
        private val dismissThresholdPx = dp(context, 108).toFloat()
        private var downX = 0f
        private var downY = 0f
        private var dragStartRawY = 0f
        private var startedInDragHeader = false
        private var isDragging = false
        private var isDismissing = false
        private var velocityTracker: VelocityTracker? = null

        override fun onInterceptTouchEvent(ev: MotionEvent): Boolean {
            if (isDismissing) return true
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downX = ev.x
                    downY = ev.y
                    dragStartRawY = ev.rawY
                    startedInDragHeader = (ev.y <= dragHeaderBottomProvider().toFloat())
                    isDragging = false
                    velocityTracker?.recycle()
                    velocityTracker = VelocityTracker.obtain().apply { addMovement(ev) }
                }
                MotionEvent.ACTION_MOVE -> {
                    velocityTracker?.addMovement(ev)
                    val dx = ev.x - downX
                    val dy = ev.y - downY
                    if (dy > touchSlop && dy > abs(dx) * 1.25f) {
                        if (startedInDragHeader || !canChildScrollUpProvider()) {
                            isDragging = true
                            dragStartRawY = ev.rawY
                            animate().cancel()
                            return true
                        }
                    }
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    isDragging = false
                    velocityTracker?.recycle()
                    velocityTracker = null
                }
            }
            return false
        }

        @SuppressLint("ClickableViewAccessibility")
        override fun onTouchEvent(ev: MotionEvent): Boolean {
            if (isDismissing) return true
            velocityTracker?.addMovement(ev)
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downX = ev.x
                    downY = ev.y
                    dragStartRawY = ev.rawY
                    startedInDragHeader = (ev.y <= dragHeaderBottomProvider().toFloat())
                    if (velocityTracker == null) {
                        velocityTracker = VelocityTracker.obtain().apply { addMovement(ev) }
                    }
                    return true
                }
                MotionEvent.ACTION_MOVE -> {
                    if (!isDragging) {
                        val dx = ev.x - downX
                        val dy = ev.y - downY
                        if (dy > touchSlop && dy > abs(dx) * 1.15f && (startedInDragHeader || !canChildScrollUpProvider())) {
                            isDragging = true
                            dragStartRawY = ev.rawY
                            animate().cancel()
                        }
                    }
                    if (isDragging) {
                        val deltaY = (ev.rawY - dragStartRawY).coerceAtLeast(0f)
                        translationY = deltaY
                        val h = height.coerceAtLeast(1).toFloat()
                        alpha = (1f - (deltaY / (h * 1.9f))).coerceIn(0.62f, 1f)
                    }
                    return true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    var vy = 0f
                    velocityTracker?.let { vt ->
                        vt.computeCurrentVelocity(1000)
                        vy = vt.yVelocity
                        vt.recycle()
                    }
                    velocityTracker = null
                    if (isDragging) {
                        isDragging = false
                        val threshold = minOf(dismissThresholdPx, height * 0.28f).coerceAtLeast(dp(context, 64).toFloat())
                        val shouldDismiss = (translationY > threshold) || (vy > 1100f && translationY > dp(context, 24))
                        if (shouldDismiss) {
                            isDismissing = true
                            val targetY = height.coerceAtLeast(dp(context, 220)).toFloat()
                            animate()
                                .translationY(targetY)
                                .alpha(0f)
                                .setDuration(155L)
                                .setInterpolator(DecelerateInterpolator())
                                .withEndAction { onDismissRequested() }
                                .start()
                        } else {
                            animate()
                                .translationY(0f)
                                .alpha(1f)
                                .setDuration(175L)
                                .setInterpolator(DecelerateInterpolator())
                                .start()
                        }
                    }
                    return true
                }
            }
            return super.onTouchEvent(ev)
        }
    }

    fun createBottomSheetDialog(
        context: Context,
        contentView: View,
        accentHex: String? = null,
        wrapInScrollView: Boolean = true,
        dragHeaderExtraPx: Int = 0,
        canChildScrollUp: (() -> Boolean)? = null
    ): Dialog {
        val cardBg = cardHex(context)
        val resolvedAccent = accentHex ?: accentHex(context)
        val topR = dpF(context, 22f)
        val sheetBaseBg = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            setColor(Color.parseColor(cardBg))
            cornerRadii = floatArrayOf(topR, topR, topR, topR, 0f, 0f, 0f, 0f)
            setStroke(1, Color.parseColor(hairlineHex(context)))
        }
        val sheetAccent = CornerAccentDrawable(
            context = context,
            accentRgb = Color.parseColor(resolvedAccent),
            radiusDp = 22f,
            strokeDp = 1.4f,
            alphaInt = cardAccentAlpha(context, strong = true),
            topWidthFraction = 0.78f,
            maxLeftFadeDp = 64f
        )
        val sheetBg = LayerDrawable(arrayOf(sheetBaseBg, sheetAccent))

        val dialog = Dialog(context)
        var scrollViewRef: ScrollView? = null
        var handleZoneRef: FrameLayout? = null

        val sheetRoot = SwipeDismissSheetLayout(
            context = context,
            dragHeaderBottomProvider = {
                val baseH = handleZoneRef?.bottom?.takeIf { it > 0 } ?: dp(context, 34)
                baseH + dragHeaderExtraPx.coerceAtLeast(0)
            },
            canChildScrollUpProvider = {
                canChildScrollUp?.invoke() ?: ((scrollViewRef?.scrollY ?: 0) > 0)
            },
            onDismissRequested = {
                if (dialog.isShowing) dialog.dismiss()
            }
        ).apply {
            orientation = LinearLayout.VERTICAL
            background = sheetBg
            setPadding(0, 0, 0, dp(context, 12))
        }

        val handleZone = FrameLayout(context).apply {
            setPadding(0, dp(context, 11), 0, dp(context, 9))
            isClickable = true
        }
        handleZoneRef = handleZone
        val handle = View(context).apply {
            background = roundedBg(context, sheetHandleHex(context), "#00000000", 99f, 0)
        }
        handleZone.addView(
            handle,
            FrameLayout.LayoutParams(dp(context, 40), dp(context, 4), Gravity.CENTER)
        )
        sheetRoot.addView(
            handleZone,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        )

        if (wrapInScrollView) {
            val scroll = ScrollView(context).apply {
                isFillViewport = false
                overScrollMode = View.OVER_SCROLL_IF_CONTENT_SCROLLS
            }
            scrollViewRef = scroll
            scroll.addView(
                contentView,
                ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                )
            )
            sheetRoot.addView(
                scroll,
                LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                )
            )
        } else {
            sheetRoot.addView(
                contentView,
                LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                )
            )
        }

        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
        dialog.setContentView(sheetRoot)
        dialog.setCancelable(true)
        dialog.setCanceledOnTouchOutside(true)

        val dimAmount = when (resolveSurfaceStyle(context)) {
            SurfaceStyle.LIGHT -> 0.42f
            SurfaceStyle.AMOLED -> 0.72f
            SurfaceStyle.DARK -> 0.62f
        }
        dialog.window?.apply {
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            setGravity(Gravity.BOTTOM)
            setLayout(WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.WRAP_CONTENT)
            setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
            setDimAmount(dimAmount)
            addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
        }

        dialog.setOnShowListener {
            sheetRoot.translationY = dp(context, 56).toFloat()
            sheetRoot.alpha = 0.75f
            sheetRoot.animate()
                .translationY(0f)
                .alpha(1f)
                .setDuration(200L)
                .setInterpolator(DecelerateInterpolator())
                .start()
        }

        return dialog
    }"""

    text = replace_once(text, old_sheet_fn, new_sheet_fn, "UiStyleHelper.createBottomSheetDialog: alasvetoele, yläkulmakorostus ja teematuki")

    if text != orig:
        write_text_keep_nl(path, text, nl)
        return True
    return False


def patch_native_stamp_view(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    old_cards_bg = """        todayCard.background = UiStyleHelper.gradientRoundedBg(
            context,
            UiStyleHelper.heroStartHex(context),
            UiStyleHelper.heroEndHex(context),
            16f,
            GradientDrawable.Orientation.TL_BR
        )
        stampCard.background = UiStyleHelper.hairlineBg(context, card, 16f)
        historyCard.background = UiStyleHelper.hairlineBg(context, card, 16f)"""

    new_cards_bg = """        todayCard.background = UiStyleHelper.heroCornerAccentBg(
            context = context,
            startHex = UiStyleHelper.heroStartHex(context),
            endHex = UiStyleHelper.heroEndHex(context),
            radiusDp = 16f,
            accentHex = accent,
            strong = true
        )
        stampCard.background = UiStyleHelper.cardCornerAccentBg(
            context = context,
            fillHex = card,
            radiusDp = 16f,
            accentHex = accent,
            strong = false
        )
        historyCard.background = UiStyleHelper.cardCornerAccentBg(
            context = context,
            fillHex = card,
            radiusDp = 16f,
            accentHex = accent,
            strong = false
        )"""

    text = replace_once(text, old_cards_bg, new_cards_bg, "NativeStampView.applyThemeColors: korttien ylä- ja vasemman reunan korostus")

    old_punch_style = """        if (isOutNext) {
            btnPunch.setTextColor(Color.WHITE)
            btnPunch.background = UiStyleHelper.rippleGradientRoundedBg(context, "#DC2626", "#B91C1C", 12f)
        } else if (completed != null) {
            val (_, posBorder, _) = UiStyleHelper.positiveColors(context)
            btnPunch.setTextColor(Color.parseColor(UiStyleHelper.textSecondaryHex(context)))
            btnPunch.background = UiStyleHelper.rippleHairlineBg(
                context,
                UiStyleHelper.headerCellHex(context),
                12f,
                "#3322C55E",
                posBorder
            )
        } else {
            btnPunch.setTextColor(Color.WHITE)
            btnPunch.background = UiStyleHelper.rippleGradientRoundedBg(context, "#16A34A", "#15803D", 12f)
        }"""

    new_punch_style = """        val isLightTheme = UiStyleHelper.isLight(context)
        val stampCardHex = UiStyleHelper.cardHex(context)
        if (isOutNext) {
            btnPunch.setTextColor(Color.WHITE)
            btnPunch.background = UiStyleHelper.rippleGradientRoundedBg(context, "#DC2626", "#B91C1C", 12f)
            stampCard.background = UiStyleHelper.cardCornerAccentBg(
                context = context,
                fillHex = stampCardHex,
                radiusDp = 16f,
                accentHex = if (isLightTheme) "#DC2626" else "#F87171",
                strong = true
            )
        } else if (completed != null) {
            val (_, posBorder, _) = UiStyleHelper.positiveColors(context)
            btnPunch.setTextColor(Color.parseColor(UiStyleHelper.textSecondaryHex(context)))
            btnPunch.background = UiStyleHelper.rippleHairlineBg(
                context,
                UiStyleHelper.headerCellHex(context),
                12f,
                "#3322C55E",
                posBorder
            )
            stampCard.background = UiStyleHelper.cardCornerAccentBg(
                context = context,
                fillHex = stampCardHex,
                radiusDp = 16f,
                accentHex = UiStyleHelper.accentHex(context),
                strong = false
            )
        } else {
            btnPunch.setTextColor(Color.WHITE)
            btnPunch.background = UiStyleHelper.rippleGradientRoundedBg(context, "#16A34A", "#15803D", 12f)
            stampCard.background = UiStyleHelper.cardCornerAccentBg(
                context = context,
                fillHex = stampCardHex,
                radiusDp = 16f,
                accentHex = if (isLightTheme) "#16A34A" else "#22C55E",
                strong = true
            )
        }"""

    text = replace_once(text, old_punch_style, new_punch_style, "NativeStampView.renderState: Leimaus-kortin tilakohtainen reunakorostus")

    if text != orig:
        write_text_keep_nl(path, text, nl)
        return True
    return False


def patch_native_requests_view(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    old_empty = """                background = UiStyleHelper.hairlineBg(context, cardHex, 16f)"""
    new_empty = """                background = UiStyleHelper.cardCornerAccentBg(context, cardHex, 16f, UiStyleHelper.accentHex(context), strong = false)"""
    text = replace_once(text, old_empty, new_empty, "NativeRequestsView: tyhjän näkymän kortin korostus")

    old_req_card = """            val cardOuter = LinearLayout(context).apply {
                orientation = HORIZONTAL
                background = UiStyleHelper.rippleHairlineBg(context, cardHex, 16f)
                setPadding(dp(12), dp(14), dp(16), dp(14))
                setOnClickListener {
                    if (isDemo) {
                        Toast.makeText(
                            context,
                            if (en) "Demo mode: Editing is disabled" else "Demotila: Muokkaus ei ole käytössä demossa",
                            Toast.LENGTH_SHORT
                        ).show()
                    } else if (baseUrl.isNotBlank()) {
                        onOpenWebUrl("$baseUrl/PersonRequests/Edit/${item.id}", item.type)
                    }
                }
            }

            val accentBar = View(context).apply {
                background = UiStyleHelper.roundedBg(context, barAccentHex, barAccentHex, 99f, 0)
            }
            cardOuter.addView(
                accentBar,
                LayoutParams(dp(4), LayoutParams.MATCH_PARENT).apply {
                    marginEnd = dp(12)
                }
            )"""

    new_req_card = """            val cardOuter = LinearLayout(context).apply {
                orientation = HORIZONTAL
                background = UiStyleHelper.rippleCardCornerAccentBg(
                    context = context,
                    fillHex = cardHex,
                    radiusDp = 16f,
                    accentHex = barAccentHex,
                    strong = true
                )
                setPadding(dp(15), dp(14), dp(15), dp(14))
                setOnClickListener {
                    if (isDemo) {
                        Toast.makeText(
                            context,
                            if (en) "Demo mode: Editing is disabled" else "Demotila: Muokkaus ei ole käytössä demossa",
                            Toast.LENGTH_SHORT
                        ).show()
                    } else if (baseUrl.isNotBlank()) {
                        onOpenWebUrl("$baseUrl/PersonRequests/Edit/${item.id}", item.type)
                    }
                }
            }"""

    text = replace_once(text, old_req_card, new_req_card, "NativeRequestsView: toivekorttien kaareutuva reunakorostus")

    if text != orig:
        write_text_keep_nl(path, text, nl)
        return True
    return False


def patch_native_shifts_view(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    old_sum_bg = """        monthSummaryCard.background = UiStyleHelper.rippleHairlineBg(context, card, 16f)"""
    new_sum_bg = """        monthSummaryCard.background = UiStyleHelper.rippleCardCornerAccentBg(context, card, 16f, accentHex = accent, strong = false)"""
    text = replace_once(text, old_sum_bg, new_sum_bg, "NativeShiftsView: kuukausikoostekortin reunakorostus")

    old_jump = """    fun jumpToCurrentMonth() {"""
    new_jump = """    fun isOnCurrentMonth(): Boolean = displayedMonth == YearMonth.now()

    fun jumpToCurrentMonth() {"""
    if "fun isOnCurrentMonth(): Boolean" not in text:
        text = replace_once(text, old_jump, new_jump, "NativeShiftsView: isOnCurrentMonth()-apumetodi")
    else:
        print("  [OK - jo sovellettu] NativeShiftsView: isOnCurrentMonth()-apumetodi")

    if text != orig:
        write_text_keep_nl(path, text, nl)
        return True
    return False


def patch_main_activity(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    old_notif_imp = "import android.app.NotificationManager\n"
    new_notif_imp = "import android.app.Dialog\nimport android.app.NotificationManager\n"
    if "import android.app.Dialog\n" not in text:
        text = replace_once(text, old_notif_imp, new_notif_imp, "MainActivity: Dialog-import")
    else:
        print("  [OK - jo sovellettu] MainActivity: Dialog-import")

    old_uri_imp = "import android.net.Uri\n"
    new_uri_imp = "import android.net.Uri\nimport android.util.TypedValue\n"
    if "import android.util.TypedValue\n" not in text:
        text = replace_once(text, old_uri_imp, new_uri_imp, "MainActivity: TypedValue-import")
    else:
        print("  [OK - jo sovellettu] MainActivity: TypedValue-import")

    old_overlay_field = "    private var pendingOverlayAction: String? = null\n"
    new_overlay_field = (
        "    private var pendingOverlayAction: String? = null\n"
        "    private var activeStampSheetDialog: Dialog? = null\n"
    )
    if "private var activeStampSheetDialog: Dialog? = null" not in text:
        text = replace_once(text, old_overlay_field, new_overlay_field, "MainActivity: activeStampSheetDialog-kenttä")
    else:
        print("  [OK - jo sovellettu] MainActivity: activeStampSheetDialog-kenttä")

    old_stamp_callbacks = """            onOpenForgottenStampWeb = {
                val baseUrl = getBaseUrl()
                val en = DemoModeHelper.isEnglish(this)
                if (baseUrl.isNotBlank()) {
                    openWebOverlayUrl(
                        url = "$baseUrl/WorktimeStamping",
                        title = if (en) "Missing stamp" else "Puuttuva leimaus",
                        overlayAction = "FORGOTTEN"
                    )
                }
            },
            onOpenEditStampWeb = { rowId ->
                val baseUrl = getBaseUrl()
                val en = DemoModeHelper.isEnglish(this)
                if (baseUrl.isNotBlank()) {
                    openWebOverlayUrl(
                        url = "$baseUrl/WorktimeStamping",
                        title = if (en) "Edit stamp" else "Muokkaa leimausta",
                        overlayAction = "EDIT:$rowId"
                    )
                }
            },"""

    new_stamp_callbacks = """            onOpenForgottenStampWeb = {
                openStampFormBottomSheet(action = "FORGOTTEN")
            },
            onOpenEditStampWeb = { rowId ->
                openStampFormBottomSheet(action = "EDIT:$rowId")
            },"""

    text = replace_once(text, old_stamp_callbacks, new_stamp_callbacks, "MainActivity: Puuttuva/Muokkaa leimaus -> BottomSheet")

    old_close_overlay_end = """        if (refreshNative) {
            when (currentTab) {
                Tab.STAMP -> ensureNativeStampView().refreshFromNetwork()
                Tab.SHIFTS -> ensureNativeShiftsView().refreshFromCacheAndNetwork()
                Tab.REQUESTS -> ensureNativeRequestsView().refreshAfterWebEdit()
            }
        }
    }"""

    if "private fun openStampFormBottomSheet(" in text:
        text = replace_once(
            text,
            "setPadding(dp20, 0, dp20, UiStyleHelper.dp(this, 4))",
            "setPadding(dp20, 0, dp20, UiStyleHelper.dp(this@MainActivity, 4))",
            "MainActivity: korjaus sheetContent this@MainActivity"
        )
        text = replace_once(
            text,
            "setPadding(0, UiStyleHelper.dp(this, 2), 0, UiStyleHelper.dp(this, 10))",
            "setPadding(0, UiStyleHelper.dp(this@MainActivity, 2), 0, UiStyleHelper.dp(this@MainActivity, 10))",
            "MainActivity: korjaus headerArea this@MainActivity"
        )
    else:
        text = replace_once(text, old_close_overlay_end, NEW_CLOSE_OVERLAY_AND_SHEET_KT, "MainActivity: openStampFormBottomSheet()-toteutus")

    old_back = """    private fun setupBackNavigation() {
        onBackPressedDispatcher.addCallback(
            this,
            object : OnBackPressedCallback(true) {
                override fun handleOnBackPressed() {
                    if (isWebOverlayOpen) {
                        closeWebOverlay(refreshNative = true)
                        return
                    }
                    isEnabled = false
                    onBackPressedDispatcher.onBackPressed()
                }
            }
        )
    }"""

    new_back = """    private fun setupBackNavigation() {
        onBackPressedDispatcher.addCallback(
            this,
            object : OnBackPressedCallback(true) {
                override fun handleOnBackPressed() {
                    if (isWebOverlayOpen) {
                        closeWebOverlay(refreshNative = true)
                        return
                    }
                    when (currentTab) {
                        Tab.SHIFTS -> {
                            val shiftsView = nativeShiftsView
                            if (shiftsView != null && !shiftsView.isOnCurrentMonth()) {
                                shiftsView.jumpToCurrentMonth()
                            } else {
                                navigateToTab(Tab.STAMP)
                            }
                        }
                        Tab.REQUESTS -> {
                            navigateToTab(Tab.STAMP)
                        }
                        Tab.STAMP -> {
                            moveTaskToBack(true)
                        }
                    }
                }
            }
        )
    }"""

    text = replace_once(text, old_back, new_back, "MainActivity.setupBackNavigation: korjattu paluulogiikka")

    old_destroy_head = """    override fun onDestroy() {
        navigateJob?.cancel()"""
    new_destroy_head = """    override fun onDestroy() {
        try {
            activeStampSheetDialog?.dismiss()
        } catch (_: Exception) {}
        activeStampSheetDialog = null
        navigateJob?.cancel()"""
    text = replace_once(text, old_destroy_head, new_destroy_head, "MainActivity.onDestroy: activeStampSheetDialog siivous")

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

    targets = [
        ("UiStyleHelper.kt", patch_ui_style_helper),
        ("NativeStampView.kt", patch_native_stamp_view),
        ("NativeRequestsView.kt", patch_native_requests_view),
        ("NativeShiftsView.kt", patch_native_shifts_view),
        ("MainActivity.kt", patch_main_activity),
    ]

    for filename, fn in targets:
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
