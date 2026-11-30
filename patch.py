#!/usr/bin/env python3
"""
Numeron Vuorovahti (V2-with-light-theme) – Asetuskorttien reunakorostukset ja animoitu alakohtien sulkeutuminen:
- SettingsDialogHelper.kt:
  * Lisää kaikkiin asetuskortteihin (createSectionCard) ja päivitysbanneriin saman hennon,
    vasempaan ja yläreunaan kaartuvan ja molemmista päistään häipyvän korostusviivan
    (UiStyleHelper.cardCornerAccentBg – toimii vaaleassa, tummassa ja AMOLED-teemassa)
  * Lisää sulavan korkeus- ja häivytysanimaation (ValueAnimator + DecelerateInterpolator)
    alakohtien avautumiseen ja sulkeutumiseen, kun pääasetus kytketään päälle tai pois:
    - Kalenterisynkronointi -> Kohdekalenteri & Henkilötunniste
    - 3 viikon työvuorolistajaksot -> Jakson alkamismaanantai
    - Työvuorojen leimausmuistutukset -> Muistutus ennen vuoroa (min) & Yläpalkin lähtölaskentapilleri (Android 16+)
    - Unohditko leimata? -turvavahti -> Tarkistusviive vuoron alun/lopun jälkeen (min)
  * Siivoaa käynnissä olevat animaatiot dialogin sulkeutuessa
- app/build.gradle.kts:
  * Nostaa versionCode +1 ja versionName +1 vain tiedoston muuttuessa (idempotentti)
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


def patch_settings_dialog_helper(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    # 1. Animaatioimportit
    old_imp_manifest = "import android.Manifest\n"
    new_imp_manifest = (
        "import android.Manifest\n"
        "import android.animation.Animator\n"
        "import android.animation.AnimatorListenerAdapter\n"
        "import android.animation.ValueAnimator\n"
    )
    if "import android.animation.ValueAnimator\n" not in text:
        text = replace_once(text, old_imp_manifest, new_imp_manifest, "SettingsDialogHelper: Animator-importit")
    else:
        print("  [OK - jo sovellettu] SettingsDialogHelper: Animator-importit")

    old_imp_wm = "import android.view.WindowManager\n"
    new_imp_wm = (
        "import android.view.WindowManager\n"
        "import android.view.animation.DecelerateInterpolator\n"
    )
    if "import android.view.animation.DecelerateInterpolator\n" not in text:
        text = replace_once(text, old_imp_wm, new_imp_wm, "SettingsDialogHelper: DecelerateInterpolator-import")
    else:
        print("  [OK - jo sovellettu] SettingsDialogHelper: DecelerateInterpolator-import")

    # 2. Korttien hennot ylä- ja vasemman reunan korostukset + animoitu sulkeutuminen/avautuminen
    old_create_card = """        fun createSectionCard(parentSection: LinearLayout, title: String): LinearLayout {
            val card = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                background = makeCardBg(themeCardHex, themeBorderHex, 16)
                setPadding(dp(16), dp(14), dp(16), dp(16))
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply {
                    bottomMargin = dp(12)
                }
            }
            val sectionHeader = TextView(context).apply {
                text = title.uppercase()
                textSize = 11f
                letterSpacing = 0.06f
                setTypeface(null, Typeface.BOLD)
                setTextColor(accentColor)
                setPadding(0, 0, 0, dp(8))
            }
            card.addView(sectionHeader)
            parentSection.addView(card)
            return card
        }"""

    new_create_card = """        val collapsibleAnimators = HashMap<View, ValueAnimator>()

        fun animateCollapsibleSection(container: View, expand: Boolean) {
            collapsibleAnimators.remove(container)?.cancel()
            val lp = container.layoutParams ?: return
            if (expand) {
                if (container.visibility == View.VISIBLE && lp.height == ViewGroup.LayoutParams.WRAP_CONTENT) {
                    container.alpha = 1f
                    return
                }
                val parentView = container.parent as? View
                val availW = if (parentView != null && parentView.width > 0) {
                    (parentView.width - parentView.paddingLeft - parentView.paddingRight).coerceAtLeast(1)
                } else {
                    0
                }
                if (availW <= 0) {
                    lp.height = ViewGroup.LayoutParams.WRAP_CONTENT
                    container.layoutParams = lp
                    container.alpha = 1f
                    container.visibility = View.VISIBLE
                    return
                }
                val startH = if (container.visibility == View.VISIBLE) container.height.coerceAtLeast(0) else 0
                val startAlpha = if (container.visibility == View.VISIBLE) container.alpha else 0f
                container.measure(
                    View.MeasureSpec.makeMeasureSpec(availW, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
                )
                val targetH = container.measuredHeight.coerceAtLeast(1)
                lp.height = startH
                container.layoutParams = lp
                container.alpha = startAlpha
                container.visibility = View.VISIBLE

                var cancelled = false
                val anim = ValueAnimator.ofInt(startH, targetH).apply {
                    duration = 210L
                    interpolator = DecelerateInterpolator()
                    addUpdateListener { va ->
                        lp.height = va.animatedValue as Int
                        container.layoutParams = lp
                        container.alpha = startAlpha + (1f - startAlpha) * va.animatedFraction
                    }
                    addListener(object : AnimatorListenerAdapter() {
                        override fun onAnimationCancel(animation: Animator) {
                            cancelled = true
                        }
                        override fun onAnimationEnd(animation: Animator) {
                            collapsibleAnimators.remove(container)
                            if (!cancelled) {
                                lp.height = ViewGroup.LayoutParams.WRAP_CONTENT
                                container.layoutParams = lp
                                container.alpha = 1f
                            }
                        }
                    })
                }
                collapsibleAnimators[container] = anim
                anim.start()
            } else {
                container.clearFocus()
                if (container.visibility == View.GONE) return
                val startH = container.height
                if (startH <= 0) {
                    container.visibility = View.GONE
                    lp.height = ViewGroup.LayoutParams.WRAP_CONTENT
                    container.layoutParams = lp
                    container.alpha = 1f
                    return
                }
                val startAlpha = container.alpha
                var cancelled = false
                val anim = ValueAnimator.ofInt(startH, 0).apply {
                    duration = 190L
                    interpolator = DecelerateInterpolator()
                    addUpdateListener { va ->
                        lp.height = va.animatedValue as Int
                        container.layoutParams = lp
                        container.alpha = startAlpha * (1f - va.animatedFraction)
                    }
                    addListener(object : AnimatorListenerAdapter() {
                        override fun onAnimationCancel(animation: Animator) {
                            cancelled = true
                        }
                        override fun onAnimationEnd(animation: Animator) {
                            collapsibleAnimators.remove(container)
                            if (!cancelled) {
                                container.visibility = View.GONE
                                lp.height = ViewGroup.LayoutParams.WRAP_CONTENT
                                container.layoutParams = lp
                                container.alpha = 1f
                            }
                        }
                    })
                }
                collapsibleAnimators[container] = anim
                anim.start()
            }
        }

        fun createCollapsibleContainer(initialVisible: Boolean): LinearLayout =
            LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                clipChildren = true
                clipToPadding = true
                visibility = if (initialVisible) View.VISIBLE else View.GONE
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                )
            }

        fun createSectionCard(
            parentSection: LinearLayout,
            title: String,
            cardAccentHex: String = themeAccent,
            strongAccent: Boolean = false
        ): LinearLayout {
            val card = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                background = UiStyleHelper.cardCornerAccentBg(
                    context = context,
                    fillHex = themeCardHex,
                    radiusDp = 16f,
                    accentHex = cardAccentHex,
                    strong = strongAccent
                )
                setPadding(dp(16), dp(14), dp(16), dp(16))
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply {
                    bottomMargin = dp(12)
                }
            }
            val sectionHeader = TextView(context).apply {
                text = title.uppercase()
                textSize = 11f
                letterSpacing = 0.06f
                setTypeface(null, Typeface.BOLD)
                setTextColor(accentColor)
                setPadding(0, 0, 0, dp(8))
            }
            card.addView(sectionHeader)
            parentSection.addView(card)
            return card
        }"""

    text = replace_once(text, old_create_card, new_create_card, "SettingsDialogHelper: animateCollapsibleSection + createSectionCard korostus")

    # 3. Päivitysbannerin reunakorostus
    old_banner_bg = """        val updateBanner = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            background = makeCardBg(themeWarnBg, themeWarnBd, 14)"""
    new_banner_bg = """        val updateBanner = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            background = UiStyleHelper.cardCornerAccentBg(
                context = context,
                fillHex = themeWarnBg,
                radiusDp = 14f,
                accentHex = themeWarnIcon,
                strong = true
            )"""
    text = replace_once(text, old_banner_bg, new_banner_bg, "SettingsDialogHelper: updateBanner reunakorostus")

    # 4. Kalenterisynkronointi -> animoitu sulkeutuminen/avautuminen
    old_cal_toggle = """        val calDetailsContainer = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            visibility = if (initialSyncCalendar) View.VISIBLE else View.GONE
        }

        val switchSyncCalendar = createToggleRow(
            parent = calCard,
            title = if (en) "Sync shifts to Google Calendar" else "Synkronoi työvuorot Google-kalenteriin",
            subtitle = if (en) "Automatically export work shifts and leaves to the selected calendar" else "Vie työvuorot ja poissaolot valittuun kalenteriin automaattisesti",
            initialChecked = initialSyncCalendar
        ) { enabled ->
            calDetailsContainer.visibility = if (enabled) View.VISIBLE else View.GONE
        }"""

    new_cal_toggle = """        val calDetailsContainer = createCollapsibleContainer(initialSyncCalendar)

        val switchSyncCalendar = createToggleRow(
            parent = calCard,
            title = if (en) "Sync shifts to Google Calendar" else "Synkronoi työvuorot Google-kalenteriin",
            subtitle = if (en) "Automatically export work shifts and leaves to the selected calendar" else "Vie työvuorot ja poissaolot valittuun kalenteriin automaattisesti",
            initialChecked = initialSyncCalendar
        ) { enabled ->
            animateCollapsibleSection(calDetailsContainer, enabled)
        }"""

    text = replace_once(text, old_cal_toggle, new_cal_toggle, "SettingsDialogHelper: Kalenterisynkronoinnin animoitu alaosio")

    # 5. 3 viikon työvuorolistajaksot -> animoitu sulkeutuminen/avautuminen
    old_period_toggle = """        val periodDetailsContainer = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            visibility = if (initialShowShiftPeriods) View.VISIBLE else View.GONE
        }

        val switchShowShiftPeriods = createToggleRow(
            parent = displayCard,
            title = if (en) "Show 3-week shift periods" else "Näytä 3 viikon työvuorolistajaksot",
            subtitle = if (en) "Marks 3-week schedule boundaries in the Shifts calendar" else "Näyttää 3 viikon työvuorolistojen rajat Vuorot-kalenterissa",
            initialChecked = initialShowShiftPeriods
        ) { enabled ->
            periodDetailsContainer.visibility = if (enabled) View.VISIBLE else View.GONE
        }"""

    new_period_toggle = """        val periodDetailsContainer = createCollapsibleContainer(initialShowShiftPeriods)

        val switchShowShiftPeriods = createToggleRow(
            parent = displayCard,
            title = if (en) "Show 3-week shift periods" else "Näytä 3 viikon työvuorolistajaksot",
            subtitle = if (en) "Marks 3-week schedule boundaries in the Shifts calendar" else "Näyttää 3 viikon työvuorolistojen rajat Vuorot-kalenterissa",
            initialChecked = initialShowShiftPeriods
        ) { enabled ->
            animateCollapsibleSection(periodDetailsContainer, enabled)
        }"""

    text = replace_once(text, old_period_toggle, new_period_toggle, "SettingsDialogHelper: 3 viikon jaksojen animoitu alaosio")

    # 6. Leimausmuistutukset (+ Live-pilleri suoraan muistutusten alakohtana) & Turvavahti -> animoitu sulkeutuminen/avautuminen
    old_notif_toggles = """        val reminderDetailsContainer = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            visibility = if (initialShiftReminders) View.VISIBLE else View.GONE
        }

        val switchShiftReminders = createToggleRow(
            parent = actionCard,
            title = if (en) "Shift stamp reminders" else "Työvuorojen leimausmuistutukset",
            subtitle = if (en) "Notification before shift start and end with quick-stamp action" else "Ilmoitus ennen vuoron alkua ja loppua pikaleimauspainikkeella",
            initialChecked = initialShiftReminders
        ) { enabled ->
            reminderDetailsContainer.visibility = if (enabled) View.VISIBLE else View.GONE
        }

        reminderDetailsContainer.addView(createLabel(if (en) "Reminder before shift (min)" else "Muistutus ennen vuoroa (min)"))
        val editReminder = EditText(context).apply {
            setText(prefs.getInt("reminder_minutes", 30).toString())
            inputType = InputType.TYPE_CLASS_NUMBER
            isSingleLine = true
            styleEditText(this)
            UiStyleHelper.applyTabularNums(this)
        }
        reminderDetailsContainer.addView(editReminder)
        actionCard.addView(reminderDetailsContainer)

        val switchLivePill = if (Build.VERSION.SDK_INT >= 36) {
            createToggleRow(
                parent = actionCard,
                title = if (en) "Status bar countdown pill" else "Yläpalkin lähtölaskentapilleri",
                subtitle = if (en) "Shows live countdown to shift start/end in Android 16 Live Alerts" else "Näyttää vuoron lähtölaskennan yläpalkin Live-pillerinä (Android 16+)",
                initialChecked = ShiftReminderReceiver.isLivePillEnabled(context)
            )
        } else {
            null
        }

        val initialGuardEnabled = prefs.getBoolean("forgotten_stamp_guard_enabled", true)
        val guardDetailsContainer = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            visibility = if (initialGuardEnabled) View.VISIBLE else View.GONE
        }
        val switchForgottenGuard = createToggleRow(
            parent = actionCard,
            title = if (en) "Forgot-to-stamp safety check" else "Unohditko leimata? -turvavahti",
            subtitle = if (en) "Checks stamp status after shift start/end and alerts if a stamp is missing" else "Tarkistaa leimaustilan vuoron alun/lopun jälkeen ja muistuttaa jos leimaus puuttuu",
            initialChecked = initialGuardEnabled
        ) { enabled ->
            guardDetailsContainer.visibility = if (enabled) View.VISIBLE else View.GONE
        }"""

    new_notif_toggles = """        val reminderDetailsContainer = createCollapsibleContainer(initialShiftReminders)

        val switchShiftReminders = createToggleRow(
            parent = actionCard,
            title = if (en) "Shift stamp reminders" else "Työvuorojen leimausmuistutukset",
            subtitle = if (en) "Notification before shift start and end with quick-stamp action" else "Ilmoitus ennen vuoron alkua ja loppua pikaleimauspainikkeella",
            initialChecked = initialShiftReminders
        ) { enabled ->
            animateCollapsibleSection(reminderDetailsContainer, enabled)
        }

        reminderDetailsContainer.addView(createLabel(if (en) "Reminder before shift (min)" else "Muistutus ennen vuoroa (min)"))
        val editReminder = EditText(context).apply {
            setText(prefs.getInt("reminder_minutes", 30).toString())
            inputType = InputType.TYPE_CLASS_NUMBER
            isSingleLine = true
            styleEditText(this)
            UiStyleHelper.applyTabularNums(this)
        }
        reminderDetailsContainer.addView(editReminder)

        val switchLivePill = if (Build.VERSION.SDK_INT >= 36) {
            createToggleRow(
                parent = reminderDetailsContainer,
                title = if (en) "Status bar countdown pill" else "Yläpalkin lähtölaskentapilleri",
                subtitle = if (en) "Shows live countdown to shift start/end in Android 16 Live Alerts" else "Näyttää vuoron lähtölaskennan yläpalkin Live-pillerinä (Android 16+)",
                initialChecked = ShiftReminderReceiver.isLivePillEnabled(context)
            )
        } else {
            null
        }
        actionCard.addView(reminderDetailsContainer)

        val initialGuardEnabled = prefs.getBoolean("forgotten_stamp_guard_enabled", true)
        val guardDetailsContainer = createCollapsibleContainer(initialGuardEnabled)
        val switchForgottenGuard = createToggleRow(
            parent = actionCard,
            title = if (en) "Forgot-to-stamp safety check" else "Unohditko leimata? -turvavahti",
            subtitle = if (en) "Checks stamp status after shift start/end and alerts if a stamp is missing" else "Tarkistaa leimaustilan vuoron alun/lopun jälkeen ja muistuttaa jos leimaus puuttuu",
            initialChecked = initialGuardEnabled
        ) { enabled ->
            animateCollapsibleSection(guardDetailsContainer, enabled)
        }"""

    text = replace_once(text, old_notif_toggles, new_notif_toggles, "SettingsDialogHelper: Muistutusten (+ Live-pilleri) ja turvavahdin animoitu alaosio")

    # 7. Siivoa käyttämätön themeWarnBd-muuttuja (jos korvattu) ja peruuta animaatiot dialogin sulkeutuessa
    old_warn_unpack = "        val (themeWarnBg, themeWarnBd, themeWarnFg) = UiStyleHelper.warningColors(context)\n"
    new_warn_unpack = "        val (themeWarnBg, _, themeWarnFg) = UiStyleHelper.warningColors(context)\n"
    if "themeWarnBd" in text and text.count("themeWarnBd") == 1:
        text = replace_once(text, old_warn_unpack, new_warn_unpack, "SettingsDialogHelper: siistitty käyttämätön themeWarnBd")

    old_dismiss = """        dialog.setOnDismissListener {
            isDialogDismissed = true
            testCredentialsJob?.cancel()"""
    new_dismiss = """        dialog.setOnDismissListener {
            isDialogDismissed = true
            collapsibleAnimators.values.toList().forEach { it.cancel() }
            collapsibleAnimators.clear()
            testCredentialsJob?.cancel()"""
    text = replace_once(text, old_dismiss, new_dismiss, "SettingsDialogHelper: animaatioiden siivous sulkeutuessa")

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

    sdh_path = find_file("SettingsDialogHelper.kt")
    if sdh_path is None:
        print("[VIRHE] SettingsDialogHelper.kt ei löytynyt!")
        return 1

    print(f"Käsitellään: {sdh_path}")
    sdh_changed = patch_settings_dialog_helper(sdh_path)
    if sdh_changed:
        changed += 1

    gr_path = find_file("build.gradle.kts")
    if gr_path is not None:
        print(f"Käsitellään: {gr_path}")
        if patch_build_gradle(gr_path, should_bump=sdh_changed):
            changed += 1
    else:
        print("[EI LÖYTYNYT] build.gradle.kts")

    print(f"\nValmis! Muokattuja tiedostoja: {changed}.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
