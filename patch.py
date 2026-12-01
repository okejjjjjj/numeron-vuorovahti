#!/usr/bin/env python3
"""
Numeron Vuorovahti (V2-with-light-theme) – Nollatoiveiden piilotus päivänäkymässä (patch_hide_zero_other_requests.py):
- MainActivity.kt:
  * Piilottaa avatun päivän (/Calendar/List) "Muiden esittämät toiveet" -osiosta kaikki
    toiverivit, joiden lukumäärä on 0
  * Jos osion kaikissa toivetyypeissä on 0 toivetta, piilottaa koko "Muiden esittämät toiveet"
    -lohkon otsikoineen
  * Siistii mahdollisen osastonumeron otsikosta ("osastolla 2536 Onni" -> "osastolla Onni"),
    asettaa jäljelle jäävät (> 0) toiverivit siistille vaakasuoralle riville ja valvoo
    #calendar-content-päivityksiä MutationObserverilla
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
    print(f"  [VAROITUS - kohdetta ei löytynyt] {label}")
    return content


def patch_main_activity(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    old_list_css_tail = """            .schedule-day-container { background-color: var(--vv-card) !important; border: 1px solid var(--vv-border) !important; border-radius: 16px !important; padding: 14px !important; margin-bottom: 10px !important; }
            .schedule-day-container.vv-target-day { border-color: var(--vv-accent) !important; box-shadow: inset 3px 0 0 var(--vv-accent) !important; }"""

    new_list_css_tail = """            .schedule-day-container { background-color: var(--vv-card) !important; border: 1px solid var(--vv-border) !important; border-radius: 16px !important; padding: 14px !important; margin-bottom: 10px !important; }
            .schedule-day-container.vv-target-day { border-color: var(--vv-accent) !important; box-shadow: inset 3px 0 0 var(--vv-accent) !important; }
            .vv-other-req-row {
                display: flex !important;
                align-items: center !important;
                justify-content: space-between !important;
                gap: 8px !important;
                padding: 6px 0 !important;
                border-top: 1px solid var(--vv-border) !important;
            }
            .vv-other-req-count {
                background-color: var(--vv-btn) !important;
                color: var(--vv-accent) !important;
                border: 1px solid var(--vv-border-strong) !important;
                border-radius: 99px !important;
                padding: 2px 9px !important;
                font-size: 12px !important;
                font-weight: 700 !important;
            }"""

    text = replace_once(text, old_list_css_tail, new_list_css_tail, "MainActivity: muiden toiveiden rivien CSS-tyyli")

    old_list_scroll_and_end = """                        var targetDateAttr = parseTargetDateAttr();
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
                    styleListView();"""

    new_list_scroll_and_end = """                        cleanOtherRequestsSections();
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
                    function cleanOtherRequestsSections() {
                        var otherHeadRegex = /^(muiden\\s+esittämät\\s+toiveet|other\\s+(employees['’]?\\s+)?requests|requests\\s+(made\\s+)?by\\s+others|andras\\s+önskemål)/i;
                        var wishBtnRegex = /^(toivo|request|önska)(\\.\\.\\.|…)?$/i;
                        var dayCards = document.querySelectorAll('div.schedule-day-container');
                        for (var d = 0; d < dayCards.length; d++) {
                            var dayCard = dayCards[d];
                            var leaves = dayCard.querySelectorAll('h1, h2, h3, h4, h5, p, div, span, strong, b, label, th, td');
                            for (var i = 0; i < leaves.length; i++) {
                                var el = leaves[i];
                                if (el.children && el.children.length > 0) continue;
                                var rawTxt = (el.innerText || el.textContent || '').replace(/\\s+/g, ' ').trim();
                                if (!otherHeadRegex.test(rawTxt)) continue;

                                var cleanTxt = rawTxt.replace(/(osastolla|in\\s+unit|på\\s+avdelning)\\s+\\d+\\s+/i, '$1 ');
                                if (cleanTxt !== rawTxt) {
                                    el.textContent = cleanTxt;
                                }

                                var sectionBox = el.parentElement;
                                while (sectionBox && sectionBox !== dayCard && sectionBox.parentElement && sectionBox.parentElement !== dayCard) {
                                    if (sectionBox.parentElement.querySelector('.schedule-day-information, .schedule-item-work, .schedule-item-absence')) {
                                        break;
                                    }
                                    sectionBox = sectionBox.parentElement;
                                }
                                if (!sectionBox || sectionBox === dayCard) {
                                    sectionBox = el.parentElement;
                                }
                                if (!sectionBox) continue;

                                var actionBtns = sectionBox.querySelectorAll('a, button, input[type="button"]');
                                var keptRows = 0;
                                var processedBtns = 0;

                                for (var b = 0; b < actionBtns.length; b++) {
                                    var btn = actionBtns[b];
                                    var bTxt = (btn.innerText || btn.value || '').replace(/\\s+/g, ' ').trim();
                                    if (!wishBtnRegex.test(bTxt)) continue;
                                    processedBtns++;

                                    var rowEl = btn.parentElement;
                                    var foundCountEl = null;
                                    while (rowEl && rowEl !== sectionBox) {
                                        var btnsInRow = 0;
                                        var subBtns = rowEl.querySelectorAll('a, button, input[type="button"]');
                                        for (var sb = 0; sb < subBtns.length; sb++) {
                                            var sbTxt = (subBtns[sb].innerText || subBtns[sb].value || '').replace(/\\s+/g, ' ').trim();
                                            if (wishBtnRegex.test(sbTxt)) btnsInRow++;
                                        }
                                        if (btnsInRow > 1) {
                                            rowEl = null;
                                            break;
                                        }
                                        var candLeaves = rowEl.querySelectorAll('div, span, p, td, label, strong, b');
                                        for (var cl = 0; cl < candLeaves.length; cl++) {
                                            var leaf = candLeaves[cl];
                                            if (leaf.contains(btn) || btn.contains(leaf)) continue;
                                            if (leaf.children && leaf.children.length > 0) continue;
                                            var numStr = (leaf.innerText || leaf.textContent || '').replace(/[()\\s]/g, '');
                                            if (/^\\d+$/.test(numStr)) {
                                                foundCountEl = leaf;
                                                break;
                                            }
                                        }
                                        if (foundCountEl) break;
                                        rowEl = rowEl.parentElement;
                                    }

                                    if (rowEl && foundCountEl) {
                                        var cnt = parseInt((foundCountEl.innerText || foundCountEl.textContent || '').replace(/[()\\s]/g, ''), 10);
                                        if (cnt === 0) {
                                            rowEl.style.setProperty('display', 'none', 'important');
                                        } else {
                                            keptRows++;
                                            rowEl.classList.add('vv-other-req-row');
                                            foundCountEl.classList.add('vv-other-req-count');
                                        }
                                    } else {
                                        var prev1 = btn.previousElementSibling;
                                        var prev2 = prev1 ? prev1.previousElementSibling : null;
                                        var p1Num = prev1 ? (prev1.innerText || prev1.textContent || '').replace(/[()\\s]/g, '') : '';
                                        if (prev1 && /^\\d+$/.test(p1Num)) {
                                            if (parseInt(p1Num, 10) === 0) {
                                                btn.style.setProperty('display', 'none', 'important');
                                                prev1.style.setProperty('display', 'none', 'important');
                                                if (prev2 && prev2 !== el) {
                                                    prev2.style.setProperty('display', 'none', 'important');
                                                }
                                            } else {
                                                keptRows++;
                                                prev1.classList.add('vv-other-req-count');
                                            }
                                        }
                                    }
                                }

                                if (processedBtns > 0 && keptRows === 0) {
                                    sectionBox.style.setProperty('display', 'none', 'important');
                                }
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
                    var isStylingList = false;
                    function runStyleListSafe() {
                        if (isStylingList) return;
                        isStylingList = true;
                        try {
                            styleListView();
                        } finally {
                            isStylingList = false;
                        }
                    }
                    runStyleListSafe();
                    if (document.body && !document.body._vvListMutObs && typeof MutationObserver !== 'undefined') {
                        document.body._vvListMutObs = true;
                        new MutationObserver(function() {
                            runStyleListSafe();
                        }).observe(document.body, { childList: true, subtree: true });
                    }"""

    text = replace_once(text, old_list_scroll_and_end, new_list_scroll_and_end, "MainActivity: piilotettu 0-toiveiset rivit ja tyhjät muiden toiveet -lohkot")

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
