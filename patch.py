#!/usr/bin/env python3
# Numeron Vuorovahti - Tekstitoistojen ja ylimääräisten päivitysilmoitusten siivous (patch.py)
#
# 1. NativeBulletinsSheet.kt (showManageBulletinsSheet):
#    - Otsikoi kortin pelkästään "Numeronin tiedotteet" (poistaa ylimääräisen "TIEDOTTEET"-yläotsikon)
#    - Poistaa toisen päällekkäisen latauspyörän (spinWrap / ProgressBar) — jättää vain yhden
#      statusRow-latausindikaattorin
#    - Poistaa tyhjän ja virhetilan tekstitoiston piilottamalla statusRow:n, kun tiedotteita ei ole
#      eikä haku ole käynnissä
# 2. CalendarChangeTracker.kt (showManageChangesDialog):
#    - Poistaa toistuvan "Ei avoimia muutoksia" -väliotsikon tyhjässä tilassa
# 3. SettingsAboutTabBuilder.kt, SettingsDialogComponents.kt & SettingsDialogHelper.kt:
#    - Poistaa Tietoja-välilehden ylimääräisen päivityspainikkeen (btnUpdateApp) ja päällekkäisen
#      vanhentunut-tekstin — jättää näkyvimmän, kaikilla välilehdillä näkyvän yläbannerin (updateBanner)
# 4. NativeStampView.kt (updateOptionsToggleText):
#    - Näyttää leimauksen tiivistelmäpainikkeessa vain olennaisen tekstin (esim. "Normaali työaika",
#      ja suljettuna lisätiedon vain jos käyttäjä on kirjoittanut muistiinpanon)
# 5. res/values/strings.xml & res/values-fi/strings.xml:
#    - Siivoaa käyttämättömiksi jääneet merkkijonoavaimet (ui_110af0c0, ui_64eaf3be, ui_6605eb05,
#      update_version_outdated)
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


def remove_unused_imports(text: str, candidates: list[str]) -> str:
    body = "\n".join(
        l for l in text.splitlines()
        if not l.strip().startswith("import ") and not l.strip().startswith("package ")
    )
    for imp in candidates:
        sym = imp.split(".")[-1].strip()
        if not re.search(r"\b" + re.escape(sym) + r"\b", body):
            text = re.sub(r"^" + re.escape(imp) + r"\s*\n", "", text, flags=re.MULTILINE)
    return text


# 1. NativeBulletinsSheet.kt
def patch_native_bulletins_sheet(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    old_header = """        val titleCol = LinearLayout(context).apply {
            orientation = VERTICAL
        }
        titleCol.addView(
            TextView(context).apply {
                text = DemoModeHelper.str(context, R.string.ui_12952415)
                setTextColor(accentColor)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                setTypeface(null, Typeface.BOLD)
                letterSpacing = 0.08f
            },
            LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT)
        )
        titleCol.addView(
            TextView(context).apply {
                text = DemoModeHelper.str(context, R.string.bulletins_section_title)
                setTextColor(strongColor)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 18.5f)
                setTypeface(null, Typeface.BOLD)
                setPadding(0, dp(2), 0, 0)
            },
            LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT)
        )
        headerRow.addView(titleCol, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))"""

    new_header = """        headerRow.addView(
            TextView(context).apply {
                text = DemoModeHelper.str(context, R.string.bulletins_section_title)
                setTextColor(strongColor)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 18.5f)
                setTypeface(null, Typeface.BOLD)
            },
            LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f)
        )"""

    if old_header in text:
        text = text.replace(old_header, new_header, 1)

    old_render = """            statusTv.text = when {
                isFetching && currentItems.isEmpty() -> DemoModeHelper.str(context, R.string.bulletins_loading)
                isFetching -> DemoModeHelper.str(context, R.string.bulletins_updating)
                fetchErrorText != null -> fetchErrorText
                currentItems.isEmpty() -> DemoModeHelper.str(context, R.string.bulletins_empty)
                hiddenCount > 0 -> DemoModeHelper.str(context, R.string.bulletins_summary_counts, visibleCount, hiddenCount)
                else -> DemoModeHelper.str(context, R.string.bulletins_summary_all_home, visibleCount)
            }
            statusTv.setTextColor(if (!isFetching && fetchErrorText != null && currentItems.isEmpty()) negFgColor else mutedColor)

            if (hiddenCount > 0) {
                btnRestoreAll.text = DemoModeHelper.str(context, R.string.bulletins_restore_all, hiddenCount)
                btnRestoreAll.visibility = View.VISIBLE
            } else {
                btnRestoreAll.visibility = View.GONE
            }

            if (currentItems.isEmpty()) {
                if (isFetching) {
                    val spinWrap = LinearLayout(context).apply {
                        orientation = VERTICAL
                        gravity = Gravity.CENTER
                        setPadding(0, dp(22), 0, dp(26))
                    }
                    spinWrap.addView(
                        ProgressBar(context).apply {
                            isIndeterminate = true
                            indeterminateTintList = ColorStateList.valueOf(accentColor)
                        },
                        LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT)
                    )
                    listHost.addView(spinWrap, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
                } else if (fetchErrorText != null) {"""

    new_render = """            val showStatusRow = isFetching || currentItems.isNotEmpty()
            statusRow.visibility = if (showStatusRow) View.VISIBLE else View.GONE
            if (showStatusRow) {
                statusTv.text = when {
                    isFetching && currentItems.isEmpty() -> DemoModeHelper.str(context, R.string.bulletins_loading)
                    isFetching -> DemoModeHelper.str(context, R.string.bulletins_updating)
                    fetchErrorText != null -> fetchErrorText
                    hiddenCount > 0 -> DemoModeHelper.str(context, R.string.bulletins_summary_counts, visibleCount, hiddenCount)
                    else -> DemoModeHelper.str(context, R.string.bulletins_summary_all_home, visibleCount)
                }
                statusTv.setTextColor(mutedColor)
            }

            if (hiddenCount > 0) {
                btnRestoreAll.text = DemoModeHelper.str(context, R.string.bulletins_restore_all, hiddenCount)
                btnRestoreAll.visibility = View.VISIBLE
            } else {
                btnRestoreAll.visibility = View.GONE
            }

            if (currentItems.isEmpty()) {
                if (isFetching) {
                    return
                } else if (fetchErrorText != null) {"""

    if old_render in text:
        text = text.replace(old_render, new_render, 1)

    old_empty_pad = """                    listHost.addView(
                        TextView(context).apply {
                            text = fetchErrorText
                            setTextColor(negFgColor)
                            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
                            setTypeface(null, Typeface.BOLD)
                            background = UiStyleHelper.hairlineBg(context, negBg, 12f, negBd)
                            setPadding(dp(14), dp(12), dp(14), dp(12))
                        },
                        LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(12) }
                    )
                } else {
                    listHost.addView(
                        TextView(context).apply {
                            text = DemoModeHelper.str(context, R.string.bulletins_empty)
                            setTextColor(mutedColor)
                            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
                            background = UiStyleHelper.hairlineBg(context, cardAltHex, 12f)
                            setPadding(dp(14), dp(12), dp(14), dp(12))
                        },
                        LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(12) }
                    )"""

    new_empty_pad = """                    listHost.addView(
                        TextView(context).apply {
                            text = fetchErrorText
                            setTextColor(negFgColor)
                            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
                            setTypeface(null, Typeface.BOLD)
                            background = UiStyleHelper.hairlineBg(context, negBg, 12f, negBd)
                            setPadding(dp(14), dp(12), dp(14), dp(12))
                        },
                        LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                            topMargin = dp(10)
                            bottomMargin = dp(12)
                        }
                    )
                } else {
                    listHost.addView(
                        TextView(context).apply {
                            text = DemoModeHelper.str(context, R.string.bulletins_empty)
                            setTextColor(mutedColor)
                            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
                            background = UiStyleHelper.hairlineBg(context, cardAltHex, 12f)
                            setPadding(dp(14), dp(12), dp(14), dp(12))
                        },
                        LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                            topMargin = dp(10)
                            bottomMargin = dp(12)
                        }
                    )"""

    if old_empty_pad in text:
        text = text.replace(old_empty_pad, new_empty_pad, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] NativeBulletinsSheet.kt: otsikko Numeronin tiedotteet, toisto & toinen latauspyörä poistettu")
        return True
    print("  [OK - jo sovellettu] NativeBulletinsSheet.kt")
    return False


# 2. CalendarChangeTracker.kt
def patch_calendar_change_tracker(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    # Handles both pre-Phase-2 and post-Phase-2 summary text
    old_block_p2 = """        rootLayout.addView(TextView(context).apply {
            text = if (changes.isEmpty()) {
                DemoModeHelper.str(context, R.string.ui_110af0c0)
            } else {
                DemoModeHelper.str(context, R.string.cal_chg_summary_line, formatSummary(context, changes))
            }
            textSize = 16.5f
            setTypeface(null, Typeface.BOLD)
            setTextColor(textPrimaryColor)
            setPadding(0, dp(3), 0, dp(12))
        })"""

    new_block_p2 = """        if (changes.isNotEmpty()) {
            rootLayout.addView(TextView(context).apply {
                text = DemoModeHelper.str(context, R.string.cal_chg_summary_line, formatSummary(context, changes))
                textSize = 16.5f
                setTypeface(null, Typeface.BOLD)
                setTextColor(textPrimaryColor)
                setPadding(0, dp(3), 0, dp(12))
            })
        }"""

    old_block_raw = """        rootLayout.addView(TextView(context).apply {
            text = if (changes.isEmpty()) {
                DemoModeHelper.str(context, R.string.ui_110af0c0)
            } else {
                if (en) "Summary: ${formatSummary(changes, true)}" else "Yhteenveto: ${formatSummary(changes, false)}"
            }
            textSize = 16.5f
            setTypeface(null, Typeface.BOLD)
            setTextColor(textPrimaryColor)
            setPadding(0, dp(3), 0, dp(12))
        })"""

    new_block_raw = """        if (changes.isNotEmpty()) {
            rootLayout.addView(TextView(context).apply {
                text = if (en) "Summary: ${formatSummary(changes, true)}" else "Yhteenveto: ${formatSummary(changes, false)}"
                textSize = 16.5f
                setTypeface(null, Typeface.BOLD)
                setTextColor(textPrimaryColor)
                setPadding(0, dp(3), 0, dp(12))
            })
        }"""

    if old_block_p2 in text:
        text = text.replace(old_block_p2, new_block_p2, 1)
    elif old_block_raw in text:
        text = text.replace(old_block_raw, new_block_raw, 1)

    old_empty_lp = """            rootLayout.addView(
                emptyBox,
                LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(12) }
            )"""
    new_empty_lp = """            rootLayout.addView(
                emptyBox,
                LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply {
                    topMargin = dp(10)
                    bottomMargin = dp(12)
                }
            )"""
    if old_empty_lp in text:
        text = text.replace(old_empty_lp, new_empty_lp, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] CalendarChangeTracker.kt: poistettu tyhjän tilan tekstitoisto")
        return True
    print("  [OK - jo sovellettu] CalendarChangeTracker.kt")
    return False


# 3a. SettingsAboutTabBuilder.kt
def patch_settings_about_tab(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    old_res_dc = """internal data class SettingsAboutTabResult(
    val billingHelper: SupportBillingHelper,
    val versionSubTv: TextView,
    val btnUpdateApp: Button
)"""
    new_res_dc = """internal data class SettingsAboutTabResult(
    val billingHelper: SupportBillingHelper,
    val versionSubTv: TextView
)"""
    if old_res_dc in text:
        text = text.replace(old_res_dc, new_res_dc, 1)

    old_btn = """        val btnUpdateApp = Button(context).apply {
            text = DemoModeHelper.str(context, R.string.ui_64eaf3be)
            ui.styleButton(this, "#D97706", "#FBBF24", "#FFFFFF")
            visibility = View.GONE
            setOnClickListener { SettingsSystemHelper.openPlayStorePage(context) }
        }
        aboutCard.addView(btnUpdateApp)

"""
    if old_btn in text:
        text = text.replace(old_btn, "", 1)

    old_ret = """        return SettingsAboutTabResult(
            billingHelper = billingHelper,
            versionSubTv = versionSubTv,
            btnUpdateApp = btnUpdateApp
        )"""
    new_ret = """        return SettingsAboutTabResult(
            billingHelper = billingHelper,
            versionSubTv = versionSubTv
        )"""
    if old_ret in text:
        text = text.replace(old_ret, new_ret, 1)

    text = remove_unused_imports(text, ["import android.view.View"])

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] SettingsAboutTabBuilder.kt: poistettu ylimääräinen btnUpdateApp")
        return True
    print("  [OK - jo sovellettu] SettingsAboutTabBuilder.kt")
    return False


# 3b. SettingsDialogComponents.kt
def patch_settings_dialog_components(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    old_sig = """    fun checkForAppUpdate(
        en: Boolean,
        isDialogDismissedProvider: () -> Boolean,
        updateBanner: View,
        updateBannerSubTv: TextView,
        versionSubTv: TextView,
        btnUpdateApp: View
    ) {"""
    new_sig = """    fun checkForAppUpdate(
        @Suppress("UNUSED_PARAMETER") en: Boolean,
        isDialogDismissedProvider: () -> Boolean,
        updateBanner: View,
        updateBannerSubTv: TextView,
        versionSubTv: TextView
    ) {"""
    if old_sig in text:
        text = text.replace(old_sig, new_sig, 1)

    old_upd_p2 = """                        updateBannerSubTv.text = DemoModeHelper.str(context, R.string.update_banner_sub, availCode)
                        versionSubTv.text = DemoModeHelper.str(context, R.string.update_version_outdated, availCode)
                        versionSubTv.setTextColor(warnIconColor)
                        versionSubTv.visibility = View.VISIBLE
                        btnUpdateApp.visibility = View.VISIBLE"""

    new_upd_p2 = """                        updateBannerSubTv.text = DemoModeHelper.str(context, R.string.update_banner_sub, availCode)
                        versionSubTv.visibility = View.GONE"""

    old_upd_raw = """                        updateBannerSubTv.text = if (en) {
                            "A newer version (build $availCode) is available on Google Play. Please update for the latest fixes."
                        } else {
                            "Uudempi versio (koontiversio $availCode) on saatavilla Google Playssa. Päivitä sovellus saadaksesi uusimmat korjaukset."
                        }
                        versionSubTv.text = if (en) "Outdated – update available (build $availCode)" else "Vanhentunut – uusi versio saatavilla (koontiversio $availCode)"
                        versionSubTv.setTextColor(warnIconColor)
                        versionSubTv.visibility = View.VISIBLE
                        btnUpdateApp.visibility = View.VISIBLE"""

    new_upd_raw = """                        updateBannerSubTv.text = if (en) {
                            "A newer version (build $availCode) is available on Google Play. Please update for the latest fixes."
                        } else {
                            "Uudempi versio (koontiversio $availCode) on saatavilla Google Playssa. Päivitä sovellus saadaksesi uusimmat korjaukset."
                        }
                        versionSubTv.visibility = View.GONE"""

    if old_upd_p2 in text:
        text = text.replace(old_upd_p2, new_upd_p2, 1)
    elif old_upd_raw in text:
        text = text.replace(old_upd_raw, new_upd_raw, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] SettingsDialogComponents.kt: vain yläbanneri näkyy päivityksen ollessa saatavilla")
        return True
    print("  [OK - jo sovellettu] SettingsDialogComponents.kt")
    return False


# 3c. SettingsDialogHelper.kt
def patch_settings_dialog_helper(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    text = text.replace("        val btnUpdateApp = aboutTab.btnUpdateApp\n", "", 1)

    old_call = """        ui.checkForAppUpdate(
            en = en,
            isDialogDismissedProvider = { isDialogDismissed },
            updateBanner = updateBanner,
            updateBannerSubTv = updateBannerSubTv,
            versionSubTv = versionSubTv,
            btnUpdateApp = btnUpdateApp
        )"""
    new_call = """        ui.checkForAppUpdate(
            en = en,
            isDialogDismissedProvider = { isDialogDismissed },
            updateBanner = updateBanner,
            updateBannerSubTv = updateBannerSubTv,
            versionSubTv = versionSubTv
        )"""
    if old_call in text:
        text = text.replace(old_call, new_call, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] SettingsDialogHelper.kt: poistettu btnUpdateApp-viittaukset")
        return True
    print("  [OK - jo sovellettu] SettingsDialogHelper.kt")
    return False


# 4. NativeStampView.kt
def patch_native_stamp_view(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    old_toggle = """        val comment = editComment.text?.toString()?.trim().orEmpty()
        val notePart = if (comment.isNotEmpty()) {
            val shortNote = if (comment.length > 18) comment.take(18) + "…" else comment
            "\\"$shortNote\\""
        } else {
            DemoModeHelper.str(context, R.string.ui_6605eb05)
        }
        btnOptionsToggle.text = "$rcLabel  •  $notePart\""""

    new_toggle = """        val comment = editComment.text?.toString()?.trim().orEmpty()
        btnOptionsToggle.text = if (!isOptionsExpanded && comment.isNotEmpty()) {
            val shortNote = if (comment.length > 18) comment.take(18) + "…" else comment
            "$rcLabel  •  \\"$shortNote\\""
        } else {
            rcLabel
        }"""

    if old_toggle in text:
        text = text.replace(old_toggle, new_toggle, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] NativeStampView.kt: tiivistelmäpainikkeessa vain olennainen teksti")
        return True
    print("  [OK - jo sovellettu] NativeStampView.kt")
    return False


# 5. strings.xml & values-fi/strings.xml (siivoa käyttämättömät avaimet)
def patch_strings_cleanup(root: Path) -> int:
    dead_keys = ["ui_110af0c0", "ui_64eaf3be", "ui_6605eb05", "update_version_outdated"]
    changed = 0
    for rel in ["app/src/main/res/values/strings.xml", "app/src/main/res/values-fi/strings.xml"]:
        p = root / rel
        if not p.exists():
            continue
        text, nl = read_text_keep_nl(p)
        orig = text
        for k in dead_keys:
            text = re.sub(rf'^\s*<string\s+name="{k}"[^>]*>.*?</string>\s*\n', "", text, flags=re.MULTILINE)
        if text != orig:
            write_text_keep_nl(p, text, nl)
            print(f"  [PÄIVITETTY] {rel}: poistettu käyttämättömät avaimet")
            changed += 1
        else:
            print(f"  [OK - jo sovellettu] {rel}")
    return changed


def main() -> int:
    root = find_repo_root()
    if root is None:
        print("[VIRHE] Projektin juurihakemistoa ei löytynyt.")
        return 1

    pkg = root / "app/src/main/java/fi/numeron/vuorovahti"
    changed = 0

    for fname, fn in [
        ("NativeBulletinsSheet.kt", patch_native_bulletins_sheet),
        ("CalendarChangeTracker.kt", patch_calendar_change_tracker),
        ("SettingsAboutTabBuilder.kt", patch_settings_about_tab),
        ("SettingsDialogComponents.kt", patch_settings_dialog_components),
        ("SettingsDialogHelper.kt", patch_settings_dialog_helper),
        ("NativeStampView.kt", patch_native_stamp_view),
    ]:
        p = pkg / fname
        if not p.exists():
            print(f"  [VIRHE] Tiedostoa ei löytynyt: {fname}")
            return 1
        print(f"Käsitellään: {p.relative_to(root)}")
        if fn(p):
            changed += 1

    changed += patch_strings_cleanup(root)

    print(f"\nValmis! Muokattuja tiedostoja: {changed}.")
    print("Huom: app/build.gradle.kts-versiota ei korotettu, koska build.yml hoitaa versionkorotuksen.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
