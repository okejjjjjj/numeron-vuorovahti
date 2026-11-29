#!/usr/bin/env python3
"""
Numeron Vuorovahti (V2-with-light-theme) – Puuttuvan/muokatun leimauksen suora sulku (patch_forgot_stamp_close.py):
- MainActivity.kt:
  * Lisää SessionBridge.onCloseOverlay(refreshNative: Boolean) -rajapinnan WebView:stä natiivipuolelle
  * Kun käyttäjä painaa "Peruuta", "X" tai taustahimmennystä "Lisää puuttuva leimaus"- tai
    "Muokkaa leimausta" -ikkunassa (/WorktimeStamping), WebView-kerros sulkeutuu heti ja palaa
    suoraan natiiviin Leimaus-näkymään (ilman taustalla näkyvää Numeronin WebView-leimaussivua)
  * Kun tallennus tai poisto onnistuu ja Numeron sulkee modaalin/paneelin, WebView-kerros sulkeutuu
    automaattisesti ja päivittää natiivin Leimaus-näkymän palvelimelta
  * Viivästyttää siirtymäverhon poistoa (340 ms) leimausmodaalin avautuessa, jottei taustasivu välähdä
- app/build.gradle.kts:
  * Nostaa versionCode +1 ja versionName +1 (idempotentti)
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
    if new in content:
        print(f"  [OK - jo sovellettu] {label}")
        return content
    if old in content:
        print(f"  [PÄIVITETTY] {label}")
        return content.replace(old, new, 1)
    print(f"  [VAROITUS - kohdetta ei löytynyt] {label}")
    return content


def patch_main_activity(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    # 1. Lisää onCloseOverlay(refreshNative: Boolean) SessionBridgeen
    old_bridge = """                @android.webkit.JavascriptInterface
                fun onSessionExpiringSoon() {
                    runOnUiThread {
                        handleWebSessionExpiringSoon()
                    }
                }
            },
            "SessionBridge"
        )"""

    new_bridge = """                @android.webkit.JavascriptInterface
                fun onSessionExpiringSoon() {
                    runOnUiThread {
                        handleWebSessionExpiringSoon()
                    }
                }

                @android.webkit.JavascriptInterface
                fun onCloseOverlay(refreshNative: Boolean) {
                    runOnUiThread {
                        if (isWebOverlayOpen && !isFinishing && !isDestroyed) {
                            closeWebOverlay(refreshNative = refreshNative)
                        }
                    }
                }
            },
            "SessionBridge"
        )"""

    text = replace_once(
        text,
        old_bridge,
        new_bridge,
        "MainActivity.SessionBridge: onCloseOverlay(refreshNative)-rajapinta"
    )

    # 2. Päivitä revealDelay huomioimaan avattava leimausmodaali (ei välähdystä taustasivusta)
    old_stamp_finish = """                    url.contains("/WorktimeStamping", ignoreCase = true) -> {
                        isAutoSubmittingLogin = false
                        if (!isWebOverlayOpen) setActiveTab(btnNavStamp)
                        val action = pendingOverlayAction
                        if (isWebOverlayOpen && action != null) {
                            pendingOverlayAction = null
                            view?.postDelayed({
                                if (action == "FORGOTTEN") {
                                    view.evaluateJavascript(
                                        "(function(){ try { if (typeof window.reloadForgottenStampPane === 'function') window.reloadForgottenStampPane(); if (typeof window.openForgottenStampPane === 'function') window.openForgottenStampPane(); if (typeof window._vvOpenForgotPanel === 'function') window._vvOpenForgotPanel(); var b = document.getElementById('forgottenStampButton'); if (b) b.click(); } catch(e){} })();",
                                        null
                                    )
                                } else if (action.startsWith("EDIT:")) {
                                    val rowId = action.removePrefix("EDIT:").filter { it.isDigit() }
                                    if (rowId.isNotEmpty()) {
                                        view.evaluateJavascript(
                                            "(function(){ try { if (typeof window.getStampEditModal === 'function') window.getStampEditModal($rowId); } catch(e){} })();",
                                            null
                                        )
                                    }
                                }
                            }, 250L)
                        }
                    }"""

    new_stamp_finish = """                    url.contains("/WorktimeStamping", ignoreCase = true) -> {
                        isAutoSubmittingLogin = false
                        if (!isWebOverlayOpen) setActiveTab(btnNavStamp)
                        val action = pendingOverlayAction
                        if (isWebOverlayOpen && action != null) {
                            pendingOverlayAction = null
                            view?.postDelayed({
                                if (action == "FORGOTTEN") {
                                    view.evaluateJavascript(
                                        "(function(){ try { window._vvOverlayCloseSent = false; window._vvOverlayOpenedAt = Date.now(); if (typeof window.reloadForgottenStampPane === 'function') window.reloadForgottenStampPane(); if (typeof window.openForgottenStampPane === 'function') window.openForgottenStampPane(); if (typeof window._vvOpenForgotPanel === 'function') window._vvOpenForgotPanel(); var b = document.getElementById('forgottenStampButton'); if (b) b.click(); } catch(e){} })();",
                                        null
                                    )
                                } else if (action.startsWith("EDIT:")) {
                                    val rowId = action.removePrefix("EDIT:").filter { it.isDigit() }
                                    if (rowId.isNotEmpty()) {
                                        view.evaluateJavascript(
                                            "(function(){ try { window._vvOverlayCloseSent = false; window._vvOverlayOpenedAt = Date.now(); if (typeof window.getStampEditModal === 'function') window.getStampEditModal($rowId); } catch(e){} })();",
                                            null
                                        )
                                    }
                                }
                            }, 250L)
                            view?.postDelayed({
                                if (!isAutoSubmittingLogin) {
                                    endSnapshotTransition()
                                }
                            }, 360L)
                            return
                        }
                    }"""

    text = replace_once(
        text,
        old_stamp_finish,
        new_stamp_finish,
        "MainActivity.onPageFinished: sulava siirtymä puuttuvan/muokattavan leimauksen modaaliin"
    )

    # 3. CSS: #forgotStampPanel.force-open ei pakota paneelia näkyviin jos Numeron lisää .minimized-luokan
    text = replace_once(
        text,
        "#forgotStampPanel.force-open {",
        "#forgotStampPanel.force-open:not(.minimized) {",
        "MainActivity CSS: #forgotStampPanel.force-open:not(.minimized)"
    )

    # 4. JS: Puuttuvan / muokattavan leimauksen paneelin ja modaalin sulku palaa suoraan natiivinäkymään
    old_forgot_js = """                // === PUUTTUVAN / MUOKATTAVAN LEIMAUKSEN PANEELIN TUKI ===
                if (!window._forgotStampHelperInstalled) {
                    window._forgotStampHelperInstalled = true;
                    function getForgotPanel() {
                        return document.getElementById('forgotStampPanel') || document.querySelector('[id*="forgotStampPanel" i], [id*="ForgotStampPanel" i]');
                    }
                    function openForgotPanel() {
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
                    function closeForgotPanel() {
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
                    document.addEventListener('click', function(e) {
                        var openBtn = e.target && e.target.closest('#forgottenStampButton, #table-latest-stamps tbody tr');
                        if (openBtn && !e.target.closest('#forgotStampPanel')) {
                            openForgotPanel();
                            setTimeout(openForgotPanel, 80);
                            setTimeout(openForgotPanel, 250);
                            return;
                        }
                        var cancelBtn = e.target && e.target.closest('#cancelPunchForgottenButton, #cancelPunchForgottenButtonHeader, .drw-fog-of-war');
                        if (cancelBtn) {
                            closeForgotPanel();
                        }
                    }, true);
                    window._vvOpenForgotPanel = openForgotPanel;
                }"""

    new_forgot_js = """                // === PUUTTUVAN / MUOKATTAVAN LEIMAUKSEN PANEELIN TUKI ===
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
                    function hasOpenStampDialog() {
                        var panel = getForgotPanel();
                        if (panel && panel.classList.contains('force-open') && isElVisible(panel)) return true;
                        var modals = document.querySelectorAll('.modal');
                        for (var i = 0; i < modals.length; i++) {
                            var m = modals[i];
                            if (m.id && m.id.toLowerCase().indexOf('session') !== -1) continue;
                            if ((m.classList.contains('in') || m.classList.contains('show')) && isElVisible(m)) return true;
                        }
                        return false;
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
                        notifyCloseOverlay(!!refreshNative);
                    }
                    if (typeof window.closeForgottenStampPane === 'function' && !window._vvClosePaneWrapped) {
                        window._vvClosePaneWrapped = true;
                        var origClosePane = window.closeForgottenStampPane;
                        window.closeForgottenStampPane = function() {
                            var res = origClosePane.apply(this, arguments);
                            if (window._vvOverlayPanelSeenOpen && (Date.now() - (window._vvOverlayOpenedAt || 0)) > 400) {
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
                            if (hasOpenStampDialog()) {
                                window._vvOverlayPanelSeenOpen = true;
                                return;
                            }
                            if (window._vvOverlayPanelSeenOpen && (Date.now() - (window._vvOverlayOpenedAt || 0)) > 500) {
                                notifyCloseOverlay(true);
                            }
                        }).observe(document.body, { childList: true, subtree: true, attributes: true, attributeFilter: ['class', 'style'] });
                    }
                    window._vvOpenForgotPanel = openForgotPanel;
                }"""

    text = replace_once(
        text,
        old_forgot_js,
        new_forgot_js,
        "MainActivity JS: puuttuvan/muokattavan leimauksen sulku ja tallennus palaa suoraan natiivinäkymään"
    )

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
