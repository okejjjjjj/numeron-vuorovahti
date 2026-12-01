#!/usr/bin/env python3
"""
Numeron Vuorovahti (V2-with-light-theme) – Korjaus BottomSheet-lomakkeisiin ja kalenterin päivänäkymään:
- MainActivity.kt:
  * Korjaa "Avaa päivä" (/Calendar/List) -näkymän tyhjän ruudun: poistaa virheellisen
    .schedule-content-lapsielementtien piilotussilmukan, joka piilotti #calendar-content-kääreen
    ennen kuin Numeronin AJAX ehti ladata päivät
  * Korjaa "Uusi toive"- ja "Muokkaa toivetta" -BottomSheetien tyhjän näkymän: asettaa
    sheetWebView:lle eksplisiittisen pikselikorkeuden (formHeightPx) WRAP_CONTENT-dialogin sisällä,
    jotta Chromium WebView ei kutistu 0 px korkuiseksi
  * Korjaa "Uusi leimaus" -BottomSheetin tyhjän näkymän: avaa valmiiksi ladatun #forgotStampPanel-lomakkeen
    suoraan ilman reloadForgottenStampPane()-tyhjennystä tai #forgottenStampButton-togglea
  * Korjaa "Muokkaa leimausta" -BottomSheetin: etsii muokattavan rivin #table-latest-stamps-taulukosta
    RowID_-kentän ja td.punching-rowid-col-solun perusteella (eikä avaa Uusi leimaus -lomaketta
    varalla), ja poistaa ylimääräiset valkoiset reunaviivat lomakkeen kehyksistä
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

    # 1. Eksplisiittinen pikselikorkeus molempien BottomSheet-korttien WebView-komponenteille
    old_req_wv_layout = """        val sheetWebView = WebView(this).apply {
            setBackgroundColor(cardColor)
            alpha = 0f
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.userAgentString = WebSettings.getDefaultUserAgent(this@MainActivity)
            webChromeClient = WebChromeClient()
        }
        formHost.addView(
            sheetWebView,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        )"""

    new_req_wv_layout = """        val sheetWebView = WebView(this).apply {
            setBackgroundColor(cardColor)
            minimumHeight = formHeightPx
            alpha = 0f
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.userAgentString = WebSettings.getDefaultUserAgent(this@MainActivity)
            webChromeClient = WebChromeClient()
        }
        formHost.addView(
            sheetWebView,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                formHeightPx
            )
        )"""

    # Ensimmäinen osuma = openRequestFormBottomSheet, toinen osuma = openStampFormBottomSheet
    if text.count(old_req_wv_layout) >= 1:
        text = text.replace(old_req_wv_layout, new_req_wv_layout, 1)
        print("  [PÄIVITETTY] MainActivity: openRequestFormBottomSheet WebView eksplisiittinen korkeus")
    else:
        print("  [OK - jo sovellettu] MainActivity: openRequestFormBottomSheet WebView eksplisiittinen korkeus")

    if text.count(old_req_wv_layout) >= 1:
        text = text.replace(old_req_wv_layout, new_req_wv_layout, 1)
        print("  [PÄIVITETTY] MainActivity: openStampFormBottomSheet WebView eksplisiittinen korkeus")
    else:
        print("  [OK - jo sovellettu] MainActivity: openStampFormBottomSheet WebView eksplisiittinen korkeus")

    # 2. Varmista toivelomakkeen CSS- ja nappisiivous myös dynaamisille muutoksille
    old_req_on_ready = """                        if (window.SheetBridge && typeof window.SheetBridge.onFormReady === 'function') {
                            window.SheetBridge.onFormReady();
                        }
                    })();"""

    new_req_on_ready = """                        function cleanReqDom() {
                            var hrs = document.querySelectorAll('hr');
                            for (var h = 0; h < hrs.length; h++) {
                                hrs[h].style.setProperty('display', 'none', 'important');
                            }
                            var btns = document.querySelectorAll('.FooterPanel button, .FooterPanel input[type="button"], .FooterPanel input[type="submit"], .FooterPanel a.btn, button, a.btn');
                            for (var i = 0; i < btns.length; i++) {
                                var b = btns[i];
                                var lbl = (b.innerText || b.value || '').replace(/\\s+/g, ' ').trim().toLowerCase();
                                if (lbl === 'peruuta' || lbl === 'cancel' || lbl === 'sulje' || lbl === 'close' || lbl === 'avbryt') {
                                    b.style.setProperty('display', 'none', 'important');
                                } else if (lbl === 'poista' || lbl === 'delete' || lbl === 'ta bort') {
                                    b.classList.add('btn-danger');
                                }
                            }
                            var imgs = document.querySelectorAll('.input-group-addon img');
                            for (var j = 0; j < imgs.length; j++) {
                                imgs[j].style.setProperty('display', 'none', 'important');
                            }
                        }
                        cleanReqDom();
                        if (document.body && !document.body._vvReqObs && typeof MutationObserver !== 'undefined') {
                            document.body._vvReqObs = true;
                            new MutationObserver(cleanReqDom).observe(document.body, { childList: true, subtree: true });
                        }
                        if (window.SheetBridge && typeof window.SheetBridge.onFormReady === 'function') {
                            window.SheetBridge.onFormReady();
                        }
                    })();"""

    text = replace_once(text, old_req_on_ready, new_req_on_ready, "MainActivity: toivelomakkeen MutationObserver-siivous")

    # 3. Poista leimauslomakkeen kaikki irtonaiset valkoiset reunaviivat (panel-heading, panel-footer, fieldset, legend, div-kehykset)
    old_stamp_panel_css = """            #forgotStampPanel .panel, #forgotStampPanel .panel-default, #forgotStampPanel .panel-body,
            #forgotStampPanel .whitebox, #forgotStampPanel .box {
                background: transparent !important;
                border: none !important;
                box-shadow: none !important;
                padding: 0 !important;
                margin: 0 !important;
            }"""

    new_stamp_panel_css = """            #forgotStampPanel .panel, #forgotStampPanel .panel-default, #forgotStampPanel .panel-body,
            #forgotStampPanel .panel-heading, #forgotStampPanel .panel-footer,
            #forgotStampPanel .whitebox, #forgotStampPanel .box,
            #forgotStampPanel fieldset, #forgotStampPanel legend,
            #forgotStampPanel div, .modal div, .modal fieldset, .modal legend {
                background-color: transparent !important;
                background-image: none !important;
                border: none !important;
                box-shadow: none !important;
            }
            #forgotStampPanel .panel, #forgotStampPanel .panel-default, #forgotStampPanel .panel-body,
            #forgotStampPanel .panel-heading, #forgotStampPanel .panel-footer,
            #forgotStampPanel .whitebox, #forgotStampPanel .box {
                padding: 0 !important;
                margin: 0 !important;
            }"""

    text = replace_once(text, old_stamp_panel_css, new_stamp_panel_css, "MainActivity: poistettu valkoiset kehysviivat leimauslomakkeesta")

    old_cur_box_css = """            .vv-current-stamp-box {
                background-color: var(--vv-card-alt) !important;
                border: 1px solid var(--vv-border) !important;
                border-radius: 12px !important;
                padding: 10px 12px !important;
                margin-bottom: 10px !important;
            }"""

    new_cur_box_css = """            #forgotStampPanel .vv-current-stamp-box, .modal .vv-current-stamp-box, .vv-current-stamp-box {
                background-color: var(--vv-card-alt) !important;
                border: 1px solid var(--vv-border) !important;
                border-radius: 12px !important;
                padding: 10px 12px !important;
                margin-bottom: 10px !important;
            }"""

    text = replace_once(text, old_cur_box_css, new_cur_box_css, "MainActivity: säilytetty Nykyinen leimaus -laatikon reunus")

    # 4. Korjaa Uusi leimaus (ei tyhjennä/togglaa valmista paneelia) & Muokkaa leimausta (etsi rivi RowID_-kentällä)
    old_stamp_open_action = """                val openActionJs = if (isEdit && rowIdDigits.isNotEmpty()) {
                    \"\"\"
                    var triggered = false;
                    if (typeof window.getStampEditModal === 'function') {
                        try { window.getStampEditModal($rowIdDigits); triggered = true; } catch(e) {}
                    }
                    if (!triggered) {
                        var rows = document.querySelectorAll('#table-latest-stamps tbody tr');
                        for (var ri = 0; ri < rows.length; ri++) {
                            var tr = rows[ri];
                            var meta = (tr.getAttribute('onclick') || '') + ' ' + (tr.getAttribute('data-id') || '') + ' ' + (tr.id || '');
                            if (meta.indexOf('$rowIdDigits') !== -1) { tr.click(); break; }
                        }
                    }
                    \"\"\".trimIndent()
                } else {
                    \"\"\"
                    try {
                        if (typeof window.reloadForgottenStampPane === 'function') window.reloadForgottenStampPane();
                        if (typeof window.openForgottenStampPane === 'function') window.openForgottenStampPane();
                        var fb = document.getElementById('forgottenStampButton');
                        if (fb) fb.click();
                    } catch(e) {}
                    \"\"\".trimIndent()
                }"""

    new_stamp_open_action = """                val openActionJs = if (isEdit && rowIdDigits.isNotEmpty()) {
                    \"\"\"
                    window._vvIsEditMode = true;
                    window._vvEditTriggered = false;
                    function triggerEditRow() {
                        if (window._vvEditTriggered) return true;
                        var rows = document.querySelectorAll('#table-latest-stamps tbody tr, #table-latest-stamps tr');
                        for (var ri = 0; ri < rows.length; ri++) {
                            var tr = rows[ri];
                            var inp = tr.querySelector('input[name^="RowID_"]');
                            var cell = tr.querySelector('td.punching-rowid-col');
                            var rowVal = inp ? (inp.value || '').trim() : (cell ? (cell.textContent || '').trim() : '');
                            var meta = (tr.getAttribute('onclick') || '') + ' ' + (tr.getAttribute('data-id') || '') + ' ' + (tr.id || '');
                            if (rowVal === '$rowIdDigits' || meta.indexOf('$rowIdDigits') !== -1) {
                                window._vvEditTriggered = true;
                                tr.click();
                                return true;
                            }
                        }
                        if (typeof window.getStampEditModal === 'function') {
                            try {
                                window._vvEditTriggered = true;
                                window.getStampEditModal($rowIdDigits);
                                return true;
                            } catch(e) {
                                window._vvEditTriggered = false;
                            }
                        }
                        return false;
                    }
                    triggerEditRow();
                    setTimeout(triggerEditRow, 150);
                    setTimeout(triggerEditRow, 400);
                    \"\"\".trimIndent()
                } else {
                    \"\"\"
                    window._vvIsEditMode = false;
                    try {
                        var pInit = getPanel();
                        var hasFields = pInit && pInit.querySelectorAll('input, select, textarea, button').length > 0;
                        if (hasFields) {
                            forceShowPanel();
                        } else {
                            if (typeof window.openForgottenStampPane === 'function') window.openForgottenStampPane();
                            var fb = document.getElementById('forgottenStampButton');
                            if (fb) fb.click();
                            setTimeout(forceShowPanel, 150);
                            setTimeout(forceShowPanel, 450);
                        }
                    } catch(e) {}
                    \"\"\".trimIndent()
                }"""

    text = replace_once(text, old_stamp_open_action, new_stamp_open_action, "MainActivity: korjattu Uusi leimaus ja Muokkaa leimausta avauslogiikka")

    old_stamp_fallback_js = """                        $openActionJs
                        setTimeout(function() {
                            if (hasOpenModal()) {
                                hideCancelButtons(document.querySelector('.modal.in, .modal.show'));
                                window._vvSheetSeenOpen = true;
                                notifyReady();
                            } else {
                                forceShowPanel();
                            }
                        }, 180);
                        setTimeout(function() {
                            if (!window._vvSheetReadySent) {
                                forceShowPanel();
                                notifyReady();
                            }
                        }, 550);"""

    new_stamp_fallback_js = """                        $openActionJs
                        setTimeout(function() {
                            if (hasOpenModal()) {
                                hideCancelButtons(document.querySelector('.modal.in, .modal.show'));
                                window._vvSheetSeenOpen = true;
                                notifyReady();
                            } else if (!window._vvIsEditMode) {
                                forceShowPanel();
                            }
                        }, 220);
                        setTimeout(function() {
                            if (!window._vvSheetReadySent) {
                                if (hasOpenModal()) {
                                    hideCancelButtons(document.querySelector('.modal.in, .modal.show'));
                                    window._vvSheetSeenOpen = true;
                                    notifyReady();
                                } else if (!window._vvIsEditMode) {
                                    forceShowPanel();
                                    notifyReady();
                                }
                            }
                        }, 700);"""

    text = replace_once(text, old_stamp_fallback_js, new_stamp_fallback_js, "MainActivity: estetty Uusi leimaus -paneelin avautuminen Muokkaa leimausta -tilassa")

    # 5. Korjaa /Calendar/List tyhjä ruutu: poista virheellinen .schedule-content lapsielementtien piilotussilmukka
    old_broken_list_loop = """                        var schedRoot = document.querySelector('.schedule-content');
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
                        }"""

    new_safe_list_header_style = """                        var listHeaders = document.querySelectorAll('.schedule-header, .mobile-calendar-header, .calendar-week-header, .week-navigation-bar');
                        for (var c = 0; c < listHeaders.length; c++) {
                            listHeaders[c].style.setProperty('background', 'var(--vv-card)', 'important');
                            listHeaders[c].style.setProperty('background-image', 'none', 'important');
                            listHeaders[c].style.setProperty('box-shadow', 'none', 'important');
                        }"""

    text = replace_once(text, old_broken_list_loop, new_safe_list_header_style, "MainActivity: korjattu /Calendar/List tyhjä ruutu (poistettu kääreen piilotus)")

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

    ma_path = find_file("MainActivity.kt")
    if ma_path is None:
        print("[VIRHE] MainActivity.kt ei löytynyt!")
        return 1

    print(f"Käsitellään: {ma_path}")
    ma_changed = patch_main_activity(ma_path)
    if ma_changed:
        changed += 1

    gr_path = find_file("build.gradle.kts")
    if gr_path is not None:
        print(f"Käsitellään: {gr_path}")
        if patch_build_gradle(gr_path, should_bump=ma_changed):
            changed += 1
    else:
        print("[EI LÖYTYNYT] build.gradle.kts")

    print(f"\nValmis! Muokattuja tiedostoja: {changed}.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
