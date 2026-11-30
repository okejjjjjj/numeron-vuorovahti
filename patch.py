#!/usr/bin/env python3
"""
Numeron Vuorovahti (V2-with-light-theme) – Viimeisimmän leimauksen muokkauspaneelin avaus (patch_edit_stamp_open.py):
- MainActivity.kt:
  * Lisää WebView-puolelle window._vvOpenEditStamp(rowId) -funktion ja käärii Numeronin
    window.openForgottenStampPane -funktion kutsumaan myös openForgotPanel()-funktiota
  * Korjaa EDIT:$rowId -haaran kutsumaan _vvOpenEditStamp($rowId):ta (getStampEditModal +
    varaklikkaus #table-latest-stamps -riville + .force-open -luokan varmistus paneelille,
    mutta ei peitä mahdollista Bootstrap .modal -ikkunaa)
  * Pidentää alkulatauksen suoja-aikaa (400 ms -> 650 ms), jottei AJAX-lataus sulje paneelia
    ennen sen avautumista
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

    # 1. Päivitä EDIT:$rowId -haara kutsumaan _vvOpenEditStamp($rowId) ja hieman pidempi siirtymäviive
    old_edit_branch = """                                } else if (action.startsWith("EDIT:")) {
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
                            }, 360L)"""

    new_edit_branch = """                                } else if (action.startsWith("EDIT:")) {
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
                                if (!isAutoSubmittingLogin) {
                                    endSnapshotTransition()
                                }
                            }, 460L)"""

    text = replace_once(
        text,
        old_edit_branch,
        new_edit_branch,
        "MainActivity.onPageFinished: EDIT-haaran _vvOpenEditStamp-kutsu ja siirtymäviive"
    )

    # 2. Lisää openForgottenStampPane-kääre, _vvOpenEditStamp ja modal/paneeli-yhteensopivuus
    old_panel_helpers = """                    function hasOpenStampDialog() {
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
                    }"""

    new_panel_helpers = """                    function isAnyNonSessionModalOpen() {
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
                    }"""

    text = replace_once(
        text,
        old_panel_helpers,
        new_panel_helpers,
        "MainActivity JS: _vvOpenEditStamp, openForgottenStampPane-kääre ja modal/paneeli-suoja"
    )

    # 3. Eksportoi _vvOpenEditStamp ja piilota forgotStampPanel jos Bootstrap .modal avautuu
    old_modal_and_export = """                            window.jQuery(document).on('shown.bs.modal', '.modal', function() {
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
                    window._vvOpenForgotPanel = openForgotPanel;"""

    new_modal_and_export = """                            window.jQuery(document).on('shown.bs.modal', '.modal', function() {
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
                    window._vvOpenEditStamp = openEditStamp;"""

    text = replace_once(
        text,
        old_modal_and_export,
        new_modal_and_export,
        "MainActivity JS: modal/paneeli-synkronointi MutationObserverissa ja _vvOpenEditStamp-vienti"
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
