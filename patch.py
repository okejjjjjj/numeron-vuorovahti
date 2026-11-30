#!/usr/bin/env python3
"""
Numeron Vuorovahti (V2-with-light-theme) – Viimeistely ja siivous (patch_final_polish_and_cleanup.py):
- MainActivity.kt:
  * Lisää openStampFormBottomSheet()-kortin WebView:lle verkkovirhe- ja HTTP-virhekäsittelyn
    (onReceivedError & onReceivedHttpError): 401/403 uusii istunnon kerran automaattisesti,
    ja verkkovirhe/palvelinvirhe näyttää selkeän virheilmoituksen + "Yritä uudelleen" -painikkeen
    raakavirhesivun sijaan (vaalea, tumma & AMOLED)
  * Lisää kevyen CLOCK_TICK-haptiikan pääalapalkin painikkeisiin (Leimaus, Toiveet, Vuorot,
    Asetukset, Sulje) sekä WebView-overlayn Takaisin-painikkeeseen
  * Siivoaa vanhan WebView-puuttuvan/muokattavan leimauksen käyttämättä jääneen koodin
    (pendingOverlayAction, onCloseOverlay, #forgotStampPanel-CSS ja _forgotStampHelperInstalled-JS)
- UiStyleHelper.kt:
  * Poistaa käyttämättä jääneen softPeriodBarBg()-apumetodin
- QuickStampActivity.kt:
  * Varmistaa, että väliaikainen IS_PREVIEW-testihaara ja Random-import on poistettu
- app/build.gradle.kts:
  * Nostaa versionCode +1 ja versionName +1 vain tiedostojen muuttuessa (idempotentti)
"""

import re
import sys
from pathlib import Path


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
    if old in content:
        print(f"  [PÄIVITETTY] {label}")
        return content.replace(old, new, 1)
    if new and new in content:
        print(f"  [OK - jo sovellettu] {label}")
        return content
    if not new:
        print(f"  [OK - jo poistettu] {label}")
        return content
    print(f"  [VAROITUS - kohdetta ei löytynyt] {label}")
    return content


def patch_main_activity(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    # 1. Haptiikka WebView-overlayn Takaisin-nappiin
    old_back_btn = """        btnWebOverlayBack.setOnClickListener {
            closeWebOverlay(refreshNative = true)
        }"""
    new_back_btn = """        btnWebOverlayBack.setOnClickListener {
            UiStyleHelper.performTickHaptic(it)
            closeWebOverlay(refreshNative = true)
        }"""
    text = replace_once(text, old_back_btn, new_back_btn, "MainActivity: btnWebOverlayBack haptiikka")

    # 2. Haptiikka alapalkin välilehtiin ja painikkeisiin
    nav_replacements = [
        (
            """        btnNavStamp.setOnClickListener {
            pendingAction = Action.NONE
            navigateToTab(Tab.STAMP)
        }""",
            """        btnNavStamp.setOnClickListener {
            UiStyleHelper.performTickHaptic(it)
            pendingAction = Action.NONE
            navigateToTab(Tab.STAMP)
        }""",
            "MainActivity: btnNavStamp haptiikka",
        ),
        (
            """        btnNavRequests.setOnClickListener {
            pendingAction = Action.NONE
            navigateToTab(Tab.REQUESTS)
        }""",
            """        btnNavRequests.setOnClickListener {
            UiStyleHelper.performTickHaptic(it)
            pendingAction = Action.NONE
            navigateToTab(Tab.REQUESTS)
        }""",
            "MainActivity: btnNavRequests haptiikka",
        ),
        (
            """        btnNavShifts.setOnClickListener {
            pendingAction = Action.NONE
            navigateToTab(Tab.SHIFTS)
        }""",
            """        btnNavShifts.setOnClickListener {
            UiStyleHelper.performTickHaptic(it)
            pendingAction = Action.NONE
            navigateToTab(Tab.SHIFTS)
        }""",
            "MainActivity: btnNavShifts haptiikka",
        ),
        (
            """        btnNavSettings.setOnClickListener {
            endSnapshotTransition()""",
            """        btnNavSettings.setOnClickListener {
            UiStyleHelper.performTickHaptic(it)
            endSnapshotTransition()""",
            "MainActivity: btnNavSettings haptiikka",
        ),
        (
            """        btnNavClose.setOnClickListener {
            finishAndRemoveTask()
        }""",
            """        btnNavClose.setOnClickListener {
            UiStyleHelper.performTickHaptic(it)
            finishAndRemoveTask()
        }""",
            "MainActivity: btnNavClose haptiikka",
        ),
    ]
    for old, new, label in nav_replacements:
        text = replace_once(text, old, new, label)

    # 3. Verkkovirhe- ja HTTP-virhekäsittely + uudelleenyritys openStampFormBottomSheet()-korttiin
    old_sheet_loading = """        val loadingSpinner = ProgressBar(this).apply {
            isIndeterminate = true
            indeterminateTintList = ColorStateList.valueOf(Color.parseColor(accentHex))
        }
        formHost.addView(
            loadingSpinner,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.CENTER
            )
        )
        sheetContent.addView(
            formHost,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, formHeightPx)
        )

        var sheetClosed = false
        var formRevealed = false
        var reauthAttempted = false
        var sheetLoadJob: Job? = null"""

    new_sheet_loading = """        val loadingSpinner = ProgressBar(this).apply {
            isIndeterminate = true
            indeterminateTintList = ColorStateList.valueOf(Color.parseColor(accentHex))
        }
        formHost.addView(
            loadingSpinner,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.CENTER
            )
        )

        val (errBgHex, errBdHex, errFgHex) = UiStyleHelper.negativeColors(this)
        val errorBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(UiStyleHelper.dp(this@MainActivity, 18), UiStyleHelper.dp(this@MainActivity, 18), UiStyleHelper.dp(this@MainActivity, 18), UiStyleHelper.dp(this@MainActivity, 18))
            visibility = View.GONE
        }
        val errorMessageTv = TextView(this).apply {
            gravity = Gravity.CENTER
            setTextColor(Color.parseColor(errFgHex))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            setTypeface(null, Typeface.BOLD)
            background = UiStyleHelper.hairlineBg(this@MainActivity, errBgHex, 12f, errBdHex)
            setPadding(UiStyleHelper.dp(this@MainActivity, 14), UiStyleHelper.dp(this@MainActivity, 12), UiStyleHelper.dp(this@MainActivity, 14), UiStyleHelper.dp(this@MainActivity, 12))
        }
        errorBox.addView(
            errorMessageTv,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                bottomMargin = UiStyleHelper.dp(this@MainActivity, 14)
            }
        )
        val btnRetrySheet = Button(this).apply {
            text = if (en) "Try again" else "Yritä uudelleen"
            isAllCaps = false
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            setTypeface(null, Typeface.BOLD)
            background = UiStyleHelper.rippleGradientRoundedBg(this@MainActivity, "#2090D8", "#1675B5", 12f)
            setPadding(UiStyleHelper.dp(this@MainActivity, 20), UiStyleHelper.dp(this@MainActivity, 10), UiStyleHelper.dp(this@MainActivity, 20), UiStyleHelper.dp(this@MainActivity, 10))
            UiStyleHelper.attachPressScale(this)
        }
        errorBox.addView(
            btnRetrySheet,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                UiStyleHelper.dp(this, 44)
            )
        )
        formHost.addView(
            errorBox,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.CENTER
            )
        )

        sheetContent.addView(
            formHost,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, formHeightPx)
        )

        var sheetClosed = false
        var formRevealed = false
        var hasLoadError = false
        var reauthAttempted = false
        var sheetLoadJob: Job? = null"""

    text = replace_once(text, old_sheet_loading, new_sheet_loading, "MainActivity: BottomSheetin virhenäkymä ja Yritä uudelleen -painike")

    old_reveal_fn = """        fun revealForm() {
            if (sheetClosed || formRevealed) return
            formRevealed = true
            loadingSpinner.visibility = View.GONE
            sheetWebView.animate()
                .alpha(1f)
                .setDuration(160L)
                .start()
        }"""

    new_reveal_fn = """        fun revealForm() {
            if (sheetClosed || formRevealed || hasLoadError) return
            formRevealed = true
            loadingSpinner.visibility = View.GONE
            errorBox.visibility = View.GONE
            sheetWebView.visibility = View.VISIBLE
            sheetWebView.animate()
                .alpha(1f)
                .setDuration(160L)
                .start()
        }

        val fallbackRevealRunnable = Runnable {
            if (!sheetClosed && !formRevealed && !hasLoadError && !isFinishing && !isDestroyed) {
                revealForm()
            }
        }

        fun showSheetError(message: String) {
            if (sheetClosed || isFinishing || isDestroyed) return
            hasLoadError = true
            sheetWebView.removeCallbacks(fallbackRevealRunnable)
            sheetWebView.animate().cancel()
            sheetWebView.alpha = 0f
            sheetWebView.visibility = View.INVISIBLE
            loadingSpinner.visibility = View.GONE
            errorMessageTv.text = message
            errorBox.visibility = View.VISIBLE
        }

        fun startSheetLoad(forceReauth: Boolean = false) {
            if (sheetClosed || isFinishing || isDestroyed) return
            hasLoadError = false
            formRevealed = false
            errorBox.visibility = View.GONE
            loadingSpinner.visibility = View.VISIBLE
            sheetWebView.animate().cancel()
            sheetWebView.alpha = 0f
            sheetWebView.visibility = View.VISIBLE
            sheetWebView.removeCallbacks(fallbackRevealRunnable)
            sheetWebView.postDelayed(fallbackRevealRunnable, 3500L)

            sheetLoadJob?.cancel()
            sheetLoadJob = scope.launch {
                val needAuth = forceReauth || !NumeronApiClient.isSessionLikelyValid(this@MainActivity, baseUrl, isAutoStamping = false)
                var authOk = true
                if (needAuth) {
                    authOk = try {
                        BackgroundAuthHelper.ensureAuthenticatedSession(this@MainActivity, forceRefresh = forceReauth)
                    } catch (_: Exception) {
                        false
                    }
                }
                if (sheetClosed || isFinishing || isDestroyed) return@launch
                if (forceReauth && !authOk) {
                    showSheetError(
                        if (en) "Session expired – check login in Settings."
                        else "Istunto vanhentunut – tarkista kirjautuminen asetuksista."
                    )
                    return@launch
                }
                SessionCookieStore.syncToWebViewCookieManager(this@MainActivity, baseUrl)
                sheetWebView.stopLoading()
                sheetWebView.loadUrl("$baseUrl/WorktimeStamping")
            }
        }

        btnRetrySheet.setOnClickListener {
            UiStyleHelper.performTickHaptic(it)
            reauthAttempted = false
            startSheetLoad(forceReauth = false)
        }"""

    text = replace_once(text, old_reveal_fn, new_reveal_fn, "MainActivity: showSheetError() ja startSheetLoad()")

    old_sheet_client = """            override fun onPageFinished(view: WebView?, url: String?) {
                super.onPageFinished(view, url)
                if (url == null || sheetClosed || isFinishing || isDestroyed) return

                if (url.contains("/Login/", ignoreCase = true)) {
                    if (!reauthAttempted) {
                        reauthAttempted = true
                        sheetLoadJob?.cancel()
                        sheetLoadJob = scope.launch {
                            val ok = BackgroundAuthHelper.ensureAuthenticatedSession(this@MainActivity, forceRefresh = true)
                            if (!sheetClosed && !isFinishing && !isDestroyed) {
                                if (ok) {
                                    SessionCookieStore.syncToWebViewCookieManager(this@MainActivity, baseUrl)
                                    sheetWebView.loadUrl("$baseUrl/WorktimeStamping")
                                } else {
                                    closeSheet(refreshNative = false)
                                    Toast.makeText(
                                        this@MainActivity,
                                        if (en) "Session expired – check login in Settings" else "Istunto vanhentunut – tarkista kirjautuminen asetuksista",
                                        Toast.LENGTH_LONG
                                    ).show()
                                }
                            }
                        }
                    } else {
                        closeSheet(refreshNative = false)
                    }
                    return
                }"""

    new_sheet_client = """            override fun onReceivedError(
                view: WebView?,
                request: WebResourceRequest?,
                error: WebResourceError?
            ) {
                super.onReceivedError(view, request, error)
                if (request?.isForMainFrame != true || sheetClosed || isFinishing || isDestroyed) return
                val code = error?.errorCode ?: 0
                if (code == -1 || code == ERROR_UNKNOWN) return
                showSheetError(
                    if (en) "Could not load stamp form – check your internet connection."
                    else "Lomakkeen lataus epäonnistui – tarkista verkkoyhteys."
                )
            }

            override fun onReceivedHttpError(
                view: WebView?,
                request: WebResourceRequest?,
                errorResponse: WebResourceResponse?
            ) {
                super.onReceivedHttpError(view, request, errorResponse)
                if (request?.isForMainFrame != true || sheetClosed || isFinishing || isDestroyed) return
                val status = errorResponse?.statusCode ?: 0
                if (status == 401 || status == 403) {
                    if (!reauthAttempted) {
                        reauthAttempted = true
                        startSheetLoad(forceReauth = true)
                    } else {
                        showSheetError(
                            if (en) "Session expired – check login in Settings."
                            else "Istunto vanhentunut – tarkista kirjautuminen asetuksista."
                        )
                    }
                    return
                }
                if (status >= 400) {
                    showSheetError(
                        if (en) "Server error (HTTP $status). Please try again."
                        else "Palvelinvirhe (HTTP $status). Yritä hetken kuluttua uudelleen."
                    )
                }
            }

            override fun onPageFinished(view: WebView?, url: String?) {
                super.onPageFinished(view, url)
                if (url == null || sheetClosed || hasLoadError || isFinishing || isDestroyed) return

                if (url.contains("/Login/", ignoreCase = true)) {
                    if (!reauthAttempted) {
                        reauthAttempted = true
                        startSheetLoad(forceReauth = true)
                    } else {
                        showSheetError(
                            if (en) "Session expired – check login in Settings."
                            else "Istunto vanhentunut – tarkista kirjautuminen asetuksista."
                        )
                    }
                    return
                }"""

    text = replace_once(text, old_sheet_client, new_sheet_client, "MainActivity: sheetWebView onReceivedError & onReceivedHttpError")

    old_sheet_launch = """        sheetDialog.setOnDismissListener {
            sheetClosed = true
            sheetLoadJob?.cancel()
            if (activeStampSheetDialog === sheetDialog) {
                activeStampSheetDialog = null
            }
            try {
                CookieManager.getInstance().flush()
                SessionCookieStore.importFromWebViewCookieManager(this@MainActivity, baseUrl)
            } catch (_: Exception) {
            }
            try {
                (sheetWebView.parent as? ViewGroup)?.removeView(sheetWebView)
                sheetWebView.stopLoading()
                sheetWebView.destroy()
            } catch (_: Exception) {
            }
        }

        sheetDialog.show()

        sheetLoadJob = scope.launch {
            if (!NumeronApiClient.isSessionLikelyValid(this@MainActivity, baseUrl, isAutoStamping = false)) {
                try {
                    BackgroundAuthHelper.ensureAuthenticatedSession(this@MainActivity)
                } catch (_: Exception) {
                }
            }
            if (!sheetClosed && !isFinishing && !isDestroyed) {
                SessionCookieStore.syncToWebViewCookieManager(this@MainActivity, baseUrl)
                sheetWebView.loadUrl("$baseUrl/WorktimeStamping")
            }
        }

        sheetWebView.postDelayed({
            if (!sheetClosed && !formRevealed && !isFinishing && !isDestroyed) {
                revealForm()
            }
        }, 3200L)"""

    new_sheet_launch = """        sheetDialog.setOnDismissListener {
            sheetClosed = true
            sheetLoadJob?.cancel()
            sheetWebView.removeCallbacks(fallbackRevealRunnable)
            if (activeStampSheetDialog === sheetDialog) {
                activeStampSheetDialog = null
            }
            try {
                CookieManager.getInstance().flush()
                SessionCookieStore.importFromWebViewCookieManager(this@MainActivity, baseUrl)
            } catch (_: Exception) {
            }
            try {
                (sheetWebView.parent as? ViewGroup)?.removeView(sheetWebView)
                sheetWebView.stopLoading()
                sheetWebView.destroy()
            } catch (_: Exception) {
            }
        }

        sheetDialog.show()
        startSheetLoad(forceReauth = false)"""

    text = replace_once(text, old_sheet_launch, new_sheet_launch, "MainActivity: sheetDialog käyttää startSheetLoad()-latausta ja siivoaa ajastimen")

    # 4. Käyttämättä jääneen vanhan puuttuvan/muokattavan leimauksen WebView-koodin siivous
    text = replace_once(text, "    private var pendingOverlayAction: String? = null\n", "", "MainActivity: poistettu käyttämätön pendingOverlayAction-kenttä")
    text = replace_once(
        text,
        "    private fun openWebOverlayUrl(url: String, title: String, overlayAction: String? = null) {",
        "    private fun openWebOverlayUrl(url: String, title: String) {",
        "MainActivity: siistitty openWebOverlayUrl()-allekirjoitus",
    )
    text = replace_once(text, "        pendingOverlayAction = overlayAction\n", "", "MainActivity: poistettu pendingOverlayAction-asetus")
    text = replace_once(
        text,
        "        pendingOverlayUrl = null\n        pendingOverlayAction = null\n",
        "        pendingOverlayUrl = null\n",
        "MainActivity: poistettu pendingOverlayAction-nollaus (closeWebOverlay)",
    )
    text = replace_once(
        text,
        "        pendingOverlayUrl = null\n        pendingOverlayAction = null\n",
        "        pendingOverlayUrl = null\n",
        "MainActivity: poistettu pendingOverlayAction-nollaus (navigateToTab)",
    )

    old_bridge_close = """

                @JavascriptInterface
                fun onCloseOverlay(refreshNative: Boolean) {
                    runOnUiThread {
                        if (isWebOverlayOpen && !isFinishing && !isDestroyed) {
                            closeWebOverlay(refreshNative = refreshNative)
                        }
                    }
                }"""
    text = replace_once(text, old_bridge_close, "", "MainActivity: poistettu käyttämätön SessionBridge.onCloseOverlay")

    old_wt_action = """                    url.contains("/WorktimeStamping", ignoreCase = true) -> {
                        isAutoSubmittingLogin = false
                        if (!isWebOverlayOpen && pendingAction != Action.SYNC_CALENDAR) setActiveTab(btnNavStamp)
                        val action = pendingOverlayAction
                        if (isWebOverlayOpen && action != null) {
                            pendingOverlayAction = null
                            view?.postDelayed({
                                if (isFinishing || isDestroyed || !isWebOverlayOpen || pageNavToken != navigationToken) return@postDelayed
                                if (action == "FORGOTTEN") {
                                    view.evaluateJavascript(
                                        "(function(){ try { window._vvOverlayCloseSent = false; window._vvOverlayOpenedAt = Date.now(); if (typeof window.reloadForgottenStampPane === 'function') window.reloadForgottenStampPane(); if (typeof window.openForgottenStampPane === 'function') window.openForgottenStampPane(); if (typeof window._vvOpenForgotPanel === 'function') window._vvOpenForgotPanel(); var b = document.getElementById('forgottenStampButton'); if (b) b.click(); } catch(e){} })();",
                                        null
                                    )
                                } else if (action.startsWith("EDIT:")) {
                                    val rowId = action.removePrefix("EDIT:").filter { it.isDigit() }
                                    if (rowId.isNotEmpty()) {
                                        view.evaluateJavascript(
                                            "(function(){ try { if (typeof window._vvOpenEditStamp === 'function') { window._vvOpenEditStamp($rowId); } else { window._vvOverlayCloseSent = false; window._vvOverlayOpenedAt = Date.now(); if (typeof window.getStampEditModal === 'function') window.getStampEditModal($rowId); if (typeof window._vvOpenForgotPanel === 'function') window._vvOpenForgotPanel(); } } catch(e){} })();",
                                            null
                                        )
                                    }
                                }
                            }, 250L)
                            view?.postDelayed({
                                if (!isFinishing && !isDestroyed && !isAutoSubmittingLogin && pageNavToken == navigationToken) {
                                    endSnapshotTransition()
                                }
                            }, 460L)
                            return
                        }
                    }"""
    new_wt_action = """                    url.contains("/WorktimeStamping", ignoreCase = true) -> {
                        isAutoSubmittingLogin = false
                        if (!isWebOverlayOpen && pendingAction != Action.SYNC_CALENDAR) setActiveTab(btnNavStamp)
                    }"""
    text = replace_once(text, old_wt_action, new_wt_action, "MainActivity: siistitty vanha WorktimeStamping overlayAction -haara")

    old_dead_css = """            /* === 4. PUUTTUVA / MUOKATTAVA LEIMAUS (#forgotStampPanel & KENDO PICKER) === */
            .forgotten-stamp-labels {
                color: var(--vv-text-sec) !important;
                font-size: 13px !important;
                margin-top: 10px !important;
                margin-bottom: 4px !important;
            }
            #dropdownMenu2, #dropdownMenuStampDirection {
                width: 100% !important;
                display: flex !important;
                justify-content: space-between !important;
                align-items: center !important;
                background-color: var(--vv-input) !important;
            }
            #forgotStampPanel:not(.force-open) { display: none !important; }
            #forgotStampPanel.force-open:not(.minimized) {
                display: block !important;
                position: fixed !important;
                left: 12px !important;
                right: 12px !important;
                bottom: 12px !important;
                top: auto !important;
                z-index: 1050 !important;
                background-color: var(--vv-card) !important;
                border: 1px solid var(--vv-border) !important;
                border-radius: 14px !important;
                padding: 16px !important;
                box-shadow: var(--vv-shadow) !important;
                max-height: 85vh !important;
                overflow-y: auto !important;
                color: var(--vv-text) !important;
            }
            .drw-fog-of-war.showing {
                display: block !important;
                position: fixed !important;
                inset: 0 !important;
                background-color: var(--vv-fog) !important;
                z-index: 1040 !important;
            }
            #waitPunch, .fog-of-war-punch, #wait, .container .fog-of-war { display: none !important; }
            .k-widget,"""

    new_kendo_css = """            /* === 4. KENDO-VALITSIMET === */
            #wait, .container .fog-of-war { display: none !important; }
            .k-widget,"""
    text = replace_once(text, old_dead_css, new_kendo_css, "MainActivity: siistitty vanha #forgotStampPanel-CSS pää-WebView:stä")

    old_dead_js = """
                // === PUUTTUVAN / MUOKATTAVAN LEIMAUKSEN PANEELIN TUKI ===
                if (!window._forgotStampHelperInstalled) {
                    window._forgotStampHelperInstalled = true;
                    window._vvOverlayCloseSent = false;
                    window._vvOverlayPanelSeenOpen = false;
                    window._vvOverlayOpenedAt = Date.now();
                    function isWorktimeStampingPage() {
                        return (window.location.pathname || '').toLowerCase().indexOf('/worktimestamping') !== -1;
                    }
                    function notifyCloseOverlay(refreshNative) {
                        if (!isWorktimeStampingPage() || window._vvOverlayCloseSent) return;
                        window._vvOverlayCloseSent = true;
                        if (window.SessionBridge && typeof window.SessionBridge.onCloseOverlay === 'function') {
                            window.SessionBridge.onCloseOverlay(!!refreshNative);
                        }
                    }
                    function getForgotPanel() {
                        return document.getElementById('forgotStampPanel') || document.querySelector('[id*="forgotStampPanel" i], [id*="ForgotStampPanel" i]');
                    }
                    function isElVisible(el) {
                        if (!el) return false;
                        if (el.classList.contains('minimized') || el.classList.contains('hidden') || el.classList.contains('hide')) return false;
                        var st = window.getComputedStyle(el);
                        return st && st.display !== 'none' && st.visibility !== 'hidden' && parseFloat(st.opacity || '1') > 0;
                    }
                    function isAnyNonSessionModalOpen() {
                        var modals = document.querySelectorAll('.modal');
                        for (var i = 0; i < modals.length; i++) {
                            var m = modals[i];
                            if (m.id && m.id.toLowerCase().indexOf('session') !== -1) continue;
                            if ((m.classList.contains('in') || m.classList.contains('show')) && isElVisible(m)) return true;
                        }
                        return false;
                    }
                    function hasOpenStampDialog() {
                        var panel = getForgotPanel();
                        if (panel && panel.classList.contains('force-open') && isElVisible(panel)) return true;
                        return isAnyNonSessionModalOpen();
                    }
                    function hideForgotPanelSilently() {
                        var panel = getForgotPanel();
                        if (panel) {
                            panel.classList.remove('force-open');
                            panel.classList.add('minimized');
                            panel.style.top = '100%';
                            panel.style.display = 'none';
                        }
                        var fog = document.querySelector('.drw-fog-of-war');
                        if (fog) {
                            fog.classList.remove('showing');
                            fog.style.display = 'none';
                        }
                    }
                    function openForgotPanel() {
                        window._vvOverlayCloseSent = false;
                        window._vvOverlayPanelSeenOpen = true;
                        window._vvOverlayOpenedAt = Date.now();
                        var panel = getForgotPanel();
                        if (panel) {
                            panel.classList.remove('minimized', 'hidden', 'hide');
                            panel.classList.add('force-open');
                            panel.style.top = '10%';
                            panel.style.display = 'block';
                        }
                        var fog = document.querySelector('.drw-fog-of-war');
                        if (fog) {
                            fog.classList.add('showing');
                            fog.style.display = 'block';
                        }
                    }
                    function closeForgotPanel(refreshNative) {
                        hideForgotPanelSilently();
                        notifyCloseOverlay(!!refreshNative);
                    }
                    function openEditStamp(rowId) {
                        window._vvOverlayCloseSent = false;
                        window._vvOverlayPanelSeenOpen = false;
                        window._vvOverlayOpenedAt = Date.now();
                        var triggered = false;
                        if (typeof window.getStampEditModal === 'function') {
                            try {
                                window.getStampEditModal(rowId);
                                triggered = true;
                            } catch (_editErr) {}
                        }
                        if (!triggered) {
                            var rows = document.querySelectorAll('#table-latest-stamps tbody tr');
                            var idStr = String(rowId);
                            for (var i = 0; i < rows.length; i++) {
                                var tr = rows[i];
                                var meta = (tr.getAttribute('onclick') || '') + ' ' + (tr.getAttribute('data-id') || '') + ' ' + (tr.id || '');
                                if (meta.indexOf(idStr) !== -1) {
                                    tr.click();
                                    triggered = true;
                                    break;
                                }
                            }
                        }
                        function ensureEditVisible() {
                            if (window._vvOverlayCloseSent) return;
                            if (isAnyNonSessionModalOpen()) {
                                hideForgotPanelSilently();
                                window._vvOverlayPanelSeenOpen = true;
                                return;
                            }
                            var panel = getForgotPanel();
                            if (panel) {
                                openForgotPanel();
                            }
                        }
                        setTimeout(ensureEditVisible, 120);
                        setTimeout(ensureEditVisible, 300);
                        setTimeout(ensureEditVisible, 550);
                    }
                    if (typeof window.openForgottenStampPane === 'function' && !window._vvOpenPaneWrapped) {
                        window._vvOpenPaneWrapped = true;
                        var origOpenPane = window.openForgottenStampPane;
                        window.openForgottenStampPane = function() {
                            var res = origOpenPane.apply(this, arguments);
                            openForgotPanel();
                            return res;
                        };
                    }
                    if (typeof window.closeForgottenStampPane === 'function' && !window._vvClosePaneWrapped) {
                        window._vvClosePaneWrapped = true;
                        var origClosePane = window.closeForgottenStampPane;
                        window.closeForgottenStampPane = function() {
                            var res = origClosePane.apply(this, arguments);
                            if (window._vvOverlayPanelSeenOpen && (Date.now() - (window._vvOverlayOpenedAt || 0)) > 650) {
                                closeForgotPanel(true);
                            }
                            return res;
                        };
                    }
                    document.addEventListener('click', function(e) {
                        if (!e.target) return;
                        var openBtn = e.target.closest('#forgottenStampButton, #table-latest-stamps tbody tr');
                        if (openBtn && !e.target.closest('#forgotStampPanel') && !e.target.closest('.modal')) {
                            openForgotPanel();
                            setTimeout(openForgotPanel, 80);
                            setTimeout(openForgotPanel, 250);
                            return;
                        }
                        var cancelBtn = e.target.closest('#cancelPunchForgottenButton, #cancelPunchForgottenButtonHeader, .drw-fog-of-war, .modal-backdrop');
                        if (cancelBtn) {
                            closeForgotPanel(false);
                            return;
                        }
                        var inDialog = e.target.closest('#forgotStampPanel, .modal');
                        if (inDialog && isWorktimeStampingPage()) {
                            var dismissEl = e.target.closest('[data-dismiss="modal"], button.close, .close');
                            if (dismissEl) {
                                closeForgotPanel(false);
                                return;
                            }
                            var clickedBtn = e.target.closest('button, input[type="button"], a.btn');
                            if (clickedBtn) {
                                var lbl = (clickedBtn.innerText || clickedBtn.value || '').replace(/\s+/g, ' ').trim().toLowerCase();
                                if (lbl === 'peruuta' || lbl === 'cancel' || lbl === 'sulje' || lbl === 'close' || lbl === 'avbryt') {
                                    closeForgotPanel(false);
                                    return;
                                }
                            }
                        }
                    }, true);
                    if (window.jQuery) {
                        try {
                            window.jQuery(document).on('shown.bs.modal', '.modal', function() {
                                if (isWorktimeStampingPage()) {
                                    hideForgotPanelSilently();
                                    window._vvOverlayPanelSeenOpen = true;
                                    window._vvOverlayOpenedAt = Date.now();
                                }
                            });
                            window.jQuery(document).on('hidden.bs.modal', '.modal', function() {
                                if (isWorktimeStampingPage() && window._vvOverlayPanelSeenOpen && !window._vvOverlayCloseSent) {
                                    notifyCloseOverlay(true);
                                }
                            });
                        } catch (_jqErr) {}
                    }
                    if (document.body && !document.body._vvDialogCloseObs && typeof MutationObserver !== 'undefined') {
                        document.body._vvDialogCloseObs = true;
                        new MutationObserver(function() {
                            if (!isWorktimeStampingPage() || window._vvOverlayCloseSent) return;
                            if (isAnyNonSessionModalOpen()) {
                                var pOpen = getForgotPanel();
                                if (pOpen && pOpen.classList.contains('force-open')) {
                                    hideForgotPanelSilently();
                                }
                                window._vvOverlayPanelSeenOpen = true;
                                return;
                            }
                            var p = getForgotPanel();
                            if (p && !p.classList.contains('minimized') && !p.classList.contains('force-open') && (Date.now() - (window._vvOverlayOpenedAt || 0)) < 3000) {
                                openForgotPanel();
                                return;
                            }
                            if (hasOpenStampDialog()) {
                                window._vvOverlayPanelSeenOpen = true;
                                return;
                            }
                            if (window._vvOverlayPanelSeenOpen && (Date.now() - (window._vvOverlayOpenedAt || 0)) > 650) {
                                notifyCloseOverlay(true);
                            }
                        }).observe(document.body, { childList: true, subtree: true, attributes: true, attributeFilter: ['class', 'style'] });
                    }
                    window._vvOpenForgotPanel = openForgotPanel;
                    window._vvOpenEditStamp = openEditStamp;
                }
"""
    text = replace_once(text, old_dead_js, "", "MainActivity: poistettu käyttämätön _forgotStampHelperInstalled-JS")

    if text != orig:
        write_text_keep_nl(path, text, nl)
        return True
    return False


def patch_ui_style_helper(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    old_soft_period_bar = """
    fun softPeriodBarBg(
        context: Context,
        fillHex: String,
        leftAccentHex: String
    ): Drawable {
        val radius = dpF(context, 8f)
        val base = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = radius
            setColor(Color.parseColor(fillHex))
        }
        val accent = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadii = floatArrayOf(radius, radius, 0f, 0f, 0f, 0f, radius, radius)
            setColor(Color.parseColor(leftAccentHex))
        }
        val layered = LayerDrawable(arrayOf(base, accent)).apply {
            setLayerWidth(1, dp(context, 3))
            setLayerGravity(1, Gravity.START or Gravity.FILL_VERTICAL)
        }
        return wrapRipple(context, layered, 8f, rippleAccentHex(context))
    }
"""
    text = replace_once(text, old_soft_period_bar, "", "UiStyleHelper: poistettu käyttämätön softPeriodBarBg()")

    if text != orig:
        write_text_keep_nl(path, text, nl)
        return True
    return False


def patch_quick_stamp_activity(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    preview_block = """

        // Väliaikainen testi: satunnainen leimausruudun esikatselu ilman oikeaa leimausta
        if (incoming?.getBooleanExtra("IS_PREVIEW", false) == true) {
            val previewEnding = Random.nextBoolean()
            val previewCloseMs = incoming.getLongExtra("PREVIEW_DELAY_MS", 10_000L).coerceIn(2_000L, 30_000L)
            val targetText = if (en) {
                if (previewEnding) "Out" else "In"
            } else {
                if (previewEnding) "Ulos" else "Sisään"
            }
            val actionTitle = if (en) {
                if (previewEnding) "Clocking out" else "Clocking in"
            } else {
                if (previewEnding) "Leimataan ulos" else "Leimataan sisään"
            }
            val dirColor = Color.parseColor(if (previewEnding) "#EA580C" else "#16A34A")
            accentBar.setBackgroundColor(dirColor)
            progressBar.indeterminateTintList = ColorStateList.valueOf(dirColor)
            titleText.text = actionTitle
            statusText.text = if (en) "Previewing stamp screen ($targetText)…" else "Esikatsellaan leimausruutua ($targetText)…"

            val randomCtx = if (previewEnding) {
                listOf(
                    GreetingContext.VACATION_START,
                    GreetingContext.LONG_BREAK,
                    GreetingContext.FREE_WEEKEND,
                    GreetingContext.HOLIDAY_TOMORROW,
                    GreetingContext.DAY_OFF_TOMORROW,
                    GreetingContext.NIGHT_SHIFT_END,
                    GreetingContext.NORMAL_OUT
                ).random()
            } else {
                listOf(
                    GreetingContext.LAST_BEFORE_VACATION,
                    GreetingContext.LAST_BEFORE_WEEKEND,
                    GreetingContext.NORMAL_IN
                ).random()
            }
            val sampleHoliday = if (randomCtx == GreetingContext.HOLIDAY_TOMORROW) {
                if (en) {
                    listOf("Midsummer Eve", "Christmas Eve", "May Day", "Independence Day").random()
                } else {
                    listOf("Juhannusaatto", "Jouluaatto", "Vappu", "Itsenäisyyspäivä").random()
                }
            } else {
                null
            }
            applyGreetingPayload(buildGreeting(previewEnding, forcedContext = randomCtx, forcedHolidayName = sampleHoliday))

            activeJob = scope.launch {
                delay(550L)
                val nowTime = LocalTime.now().format(FMT_TIME)
                val secs = (previewCloseMs / 1000L).toInt()
                showFinalState(
                    title = if (en) "Stamp confirmed (Test)" else "Leimaus vahvistettu (Testi)",
                    subtitle = if (en) {
                        "$targetText • at $nowTime • Tap to close (${secs}s)"
                    } else {
                        "$targetText • klo $nowTime • Napauta sulkeaksesi ($secs s)"
                    },
                    style = ResultStyle.SUCCESS,
                    closeDelayMs = previewCloseMs
                )
            }
            return
        }"""

    if preview_block in text:
        text = text.replace(preview_block, "", 1)
        print("  [PÄIVITETTY] QuickStampActivity: poistettu väliaikainen IS_PREVIEW-esikatselu")
    else:
        print("  [OK - jo poistettu] QuickStampActivity: IS_PREVIEW-esikatselu")

    random_import = "import kotlin.random.Random\n"
    if random_import in text and "Random." not in text:
        text = text.replace(random_import, "", 1)
        print("  [PÄIVITETTY] QuickStampActivity: poistettu käyttämätön Random-import")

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
        ("UiStyleHelper.kt", patch_ui_style_helper),
    ]:
        fpath = find_file(filename)
        if fpath is None:
            print(f"[VIRHE] {filename} ei löytynyt!")
            missing += 1
            continue
        print(f"Käsitellään: {fpath}")
        if fn(fpath):
            changed += 1

    qsa_path = find_file("QuickStampActivity.kt")
    if qsa_path is not None:
        print(f"Käsitellään: {qsa_path}")
        if patch_quick_stamp_activity(qsa_path):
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
