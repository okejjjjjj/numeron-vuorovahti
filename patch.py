#!/usr/bin/env python3
# Numeron Vuorovahti - Vaihe 2: Kaikkien jäljellä olevien käännöstekstien ja tervehdyslistojen
# keskitys strings.xml-tiedostoihin (patch.py)
#
# Keskittää kaikki aiemmin Kotlin-tiedostoihin kovakoodatut kaksikieliset tekstit, kuukausi-/
# viikonpäivä-/arkipyhä-/värinimilistat sekä QuickStampGreetingHelper-tervehdyslistat
# tiedostoihin app/src/main/res/values/strings.xml (EN) ja values-fi/strings.xml (FI).
#
# Edellyttää Vaihe 1:n (DemoModeHelper.strArray & app_language) olevan asennettuna; jos
# strArray() puuttuu, skripti lisää sen automaattisesti.
# Huom: app/build.gradle.kts-versiota ei koroteta, koska .github/workflows/build.yml hoitaa sen.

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


def xml_escape_android(s: str) -> str:
    s = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
    s = s.replace("'", "\\'").replace('"', '\\"')
    return s


# ==============================================================================
# 1. strings.xml & values-fi/strings.xml (uudet <string>- ja <string-array>-avaimet)
# ==============================================================================

NEW_STRINGS: list[tuple[str, str, str]] = [
    # Common direction & units
    ("stamp_dir_in", "In", "Sisään"),
    ("stamp_dir_out", "Out", "Ulos"),
    ("stamp_btn_clock_in", "Clock In", "Leimaa Sisään"),
    ("stamp_btn_clock_out", "Clock Out", "Leimaa Ulos"),
    ("stamp_btn_in_caps", "CLOCK IN", "LEIMAA SISÄÄN"),
    ("stamp_btn_out_caps", "CLOCK OUT", "LEIMAA ULOS"),
    ("stamp_btn_in_now_caps", "CLOCK IN NOW", "LEIMAA SISÄÄN NYT"),
    ("stamp_btn_out_now_caps", "CLOCK OUT NOW", "LEIMAA ULOS NYT"),
    ("stamp_short_in_caps", "IN", "SISÄÄN"),
    ("stamp_short_out_caps", "OUT", "ULOS"),
    ("shift_word_one", "shift", "vuoro"),
    ("shift_word_many", "shifts", "vuoroa"),
    ("breakdown_morn", "%1$d morn", "%1$d aamu"),
    ("breakdown_eve", "%1$d eve", "%1$d ilta"),
    ("breakdown_night", "%1$d night", "%1$d yö"),
    ("dur_hm", "%1$dh %2$dm", "%1$d h %2$d min"),
    ("dur_h", "%1$dh", "%1$d h"),
    ("dur_m", "%1$dm", "%1$d min"),
    ("dur_hm_dec", "%1$dh %2$dm (%3$s h)", "%1$d h %2$d min (%3$s h)"),
    ("dur_signed_zero", "±0m", "±0 min"),
    ("dur_signed_hm", "%1$s%2$dh %3$dm", "%1$s%2$d h %3$d min"),
    ("dur_signed_h", "%1$s%2$dh", "%1$s%2$d h"),
    ("dur_signed_m", "%1$s%2$dm", "%1$s%2$d min"),
    ("cal_wk_header", "Wk", "Vko"),
    ("week_prefix_short", "Wk %1$d", "Vk %1$d"),
    ("list_period_header", "List %1$d/%2$d (%3$s)", "Lista %1$d/%2$d (%3$s)"),
    # Request statuses
    ("req_status_pending", "Pending", "Odottaa käsittelyä"),
    ("req_status_partial", "Partially approved", "Osittain hyväksytty"),
    ("req_status_approved", "Approved", "Hyväksytty"),
    ("req_status_rejected", "Rejected", "Hylätty"),
    ("req_count_one", "1 request", "1 toive"),
    ("req_count_many", "%1$d requests", "%1$d toivetta"),
    ("req_new_for_date", "New request (%1$s)", "Uusi toive (%1$s)"),
    # Request blocking & deadlines
    ("req_block_past_list", "You cannot submit requests for a past list", "Et voi esittää toiveita menneelle listalle"),
    ("req_block_current_list", "You cannot submit requests for the current list", "Et voi esittää toiveita meneillään olevalle listalle"),
    ("req_block_deadline_ended", "Request deadline has ended", "Toiveiden jättöaika on päättynyt"),
    ("req_deadline_compact", "Requests for period %1$s by %2$s", "Toiveet jaksolle %1$s %2$s mennessä"),
    ("req_deadline_by_short", "Requests by %1$s", "Toiveet %1$s asti"),
    ("req_deadline_today", "Request deadline: today (%1$s)", "Toiveiden jättöaika: tänään (%1$s)"),
    ("req_deadline_days_left", "Request deadline: %1$s (%2$d d left)", "Toiveiden jättöaika: %1$s mennessä (%2$d pv jäljellä)"),
    # NumeronRequestsApi errors
    ("req_err_session_expired", "Session expired", "Istunto vanhentunut"),
    ("req_err_network", "Network error", "Verkkovirhe"),
    ("req_err_save_check", "Could not save request. Check dates and type.", "Toivetta ei voitu tallentaa. Tarkista päivät ja toivetyyppi."),
    ("req_err_server_code", "Server error (%1$d)", "Palvelinvirhe (%1$d)"),
    # NumeronApiClient stamping errors/status
    ("stamp_err_token_missing", "Security token missing", "Turvatunniste puuttuu"),
    ("stamp_err_validate_failed", "Stamp validation failed", "Leimauksen tarkistus epäonnistui"),
    ("stamp_err_not_allowed", "Stamping is not allowed right now.", "Leimaus ei ole juuri nyt sallittu."),
    ("stamp_status_sending", "Sending stamp (%1$s)…", "Lähetetään leimaus (%1$s)…"),
    ("stamp_err_save_failed", "Could not save stamp", "Leimauksen tallennus epäonnistui"),
    ("stamp_err_confirm_auto", "Could not confirm stamp automatically", "Leimausta ei voitu vahvistaa automaattisesti"),
    ("stamp_status_refreshing_session", "Refreshing session…", "Uusitaan istuntoa…"),
    ("stamp_err_session_retry", "Session expired – please try again", "Istunto vanhentunut – kokeile uudelleen"),
    # CalendarChangeTracker
    ("cal_chg_none", "No changes", "Ei muutoksia"),
    ("cal_chg_added_count", "%1$d added", "%1$d lisätty"),
    ("cal_chg_modified_count", "%1$d modified", "%1$d muokattu"),
    ("cal_chg_removed_count", "%1$d removed", "%1$d poistettu"),
    ("cal_chg_all_day_suffix", "(all day)", "(koko päivä)"),
    ("cal_chg_range_same_day", "%1$s %2$s–%3$s", "%1$s klo %2$s–%3$s"),
    ("cal_chg_range_multi_day", "%1$s %2$s – %3$s %4$s", "%1$s klo %2$s – %3$s klo %4$s"),
    ("cal_chg_empty", "(empty)", "(tyhjä)"),
    ("cal_chg_lbl_title", "Title", "Otsikko"),
    ("cal_chg_diff_time", "Time (%1$s): %2$s–%3$s → %4$s–%5$s", "Kellonaika (%1$s): klo %2$s–%3$s → klo %4$s–%5$s"),
    ("cal_chg_lbl_schedule", "Schedule", "Ajankohta"),
    ("cal_chg_lbl_location", "Location", "Sijainti"),
    ("cal_chg_lbl_details", "Details", "Lisätiedot"),
    ("cal_chg_tag_added", "[ADDED]", "[LISÄTTY]"),
    ("cal_chg_tag_modified", "[MODIFIED]", "[MUOKATTU]"),
    ("cal_chg_tag_removed", "[REMOVED]", "[POISTETTU]"),
    ("cal_chg_summary_line", "Summary: %1$s", "Yhteenveto: %1$s"),
    ("cal_chg_reverted_single", "Change reverted: %1$s", "Muutos peruttu: %1$s"),
    ("cal_chg_revert_all_btn", "Revert all (%1$d)", "Peru kaikki (%1$d)"),
    ("cal_chg_reverted_count", "Reverted %1$d calendar changes", "Peruttu %1$d kalenterimuutosta"),
    # MainActivity
    ("toast_refreshing_stamp", "Refreshing stamping state…", "Päivitetään leimaustilaa…"),
    ("toast_refreshing_requests", "Refreshing requests…", "Päivitetään toiveita…"),
    ("toast_jumped_current_month", "Jumped to current month", "Siirrytty kuluvaan kuukauteen"),
    ("sync_no_cal_selected", "Shifts fetched (%1$d), but no calendar is selected", "Vuorot haettu (%1$d kpl), mutta kalenteria ei ole valittu"),
    ("sync_demo_changes", "Calendar changes: %1$s", "Kalenterimuutokset: %1$s"),
    ("sync_cal_updated_summary", "Calendar updated: %1$s", "Kalenteria päivitetty: %1$s"),
    ("sync_demo_shifts_updated", "Demo shifts and reminders updated (%1$d shifts)", "Demovuorot ja muistutukset päivitetty (%1$d vuoroa)"),
    ("sync_cal_up_to_date", "Calendar is up to date (%1$d shifts)", "Kalenteri on ajan tasalla (%1$d vuoroa)"),
    ("sync_shifts_updated", "Shifts and reminders updated (%1$d shifts)", "Työvuorot ja muistutukset päivitetty (%1$d vuoroa)"),
    ("test_notif_no_real_stamp", "Test notification (%1$s): No real stamp was performed", "Testi-ilmoitus (%1$s): Oikeaa leimausta ei suoritettu"),
    ("auto_stamp_in_progress", "Performing automatic stamp…", "Suoritetaan automaattinen leimaus…"),
    # Bulletins
    ("bulletins_header_count", "BULLETINS (%1$d)", "TIEDOTTEET (%1$d)"),
    ("bulletins_show_all_count", "Show all (%1$d)", "Näytä kaikki (%1$d)"),
    ("demo_bulletin_req_html", "<p>Shift requests for period (%1$s) must be submitted by <b>%2$s</b>.</p><p>Remember to add notes for any training or partial-day requests.</p>", "<p>Jakson (%1$s) työvuorotoiveet tulee jättää <b>%2$s</b> mennessä.</p><p>Lisääthän selitteen koulutuspäiviin ja osapäivätoiveisiin.</p>"),
    # Shifts / Balance / Week list / Search
    ("period_balance_title", "Period balance: %1$s", "Jakson saldo: %1$s"),
    ("period_balance_sick_note", " (incl. %1$d sick leave credited: %2$s h)", " (sis. %1$d hyvitetty SL: %2$s h)"),
    ("period_balance_detail", "Published plan: %1$s h  •  Credited total: %2$s h%3$s", "Julkaistu lista: %1$s h  •  Hyväksiluettu: %2$s h%3$s"),
    ("grid_sick_credited_tag", " • %1$d SL credited", " • %1$d SL hyvitetty"),
    ("grid_plan_hours", "Plan %1$s h", "Alkup. %1$s h"),
    ("grid_balance_short", "Bal %1$s", "Saldo %1$s"),
    ("search_wk_note", "Wk %1$d • %2$s", "Vko %1$d • %2$s"),
    ("search_wk_free_weekend", "Wk %1$d • Sat & Sun off", "Vko %1$d • La & Su vapaana"),
    ("short_rest_banner", "Short rest: %1$s since previous shift", "Lyhyt lepoaika: %1$s edellisestä vuorosta"),
    ("credited_sick_banner", "Credited sick leave:%1$s (%2$s h) — no negative balance", "Hyvitetty sairausloma:%1$s (%2$s h) — ei kerrytä miinussaldoa"),
    ("week_planned_line", "Planned: %1$s–%2$s (%3$s)", "Suunniteltu: %1$s–%2$s (%3$s)"),
    ("week_actual_line", "Actual: %1$s–%2$s (%3$s) • %4$s", "Toteutunut: %1$s–%2$s (%3$s) • %4$s"),
    ("week_changed_from_orig", "Changed from original: %1$s–%2$s", "Muuttunut alkuperäisestä: %1$s–%2$s"),
    ("week_orig_removed", "Original shift removed (%1$s–%2$s)", "Alkuperäinen vuoro poistunut (%1$s–%2$s)"),
    # NativeStampView & NativeStampShiftLogic
    ("stamp_remaining_pct", "Remaining %1$s • %2$d%%", "Jäljellä %1$s • %2$d %%"),
    ("stamp_overtime_dur", "Overtime +%1$s", "Ylitöillä +%1$s"),
    ("stamp_pill_clocked_in", "Clocked in • %1$s • %2$s", "Töissä • sisään klo %1$s • %2$s"),
    ("stamp_next_shift", "Next shift: %1$s %2$s %3$s%4$s", "Seuraava vuoro: %1$s %2$s klo %3$s%4$s"),
    ("stamp_demo_clocked", "Demo mode: Clocked %1$s", "Demotila: Leimattu (%1$s)"),
    ("stamp_demo_already", "Demo mode: Already clocked %1$s", "Demotila: Olet jo leimannut tilaan %1$s"),
    ("stamp_demo_recorded", "Demo stamp recorded (%1$s)", "Demoleimaus tallennettu (%1$s)"),
    ("stamp_status_stamping", "Stamping (%1$s)…", "Leimataan (%1$s)…"),
    ("stamp_confirmed_dir", "Stamp confirmed (%1$s)", "Leimaus vahvistettu (%1$s)"),
    ("stamp_already_dir", "Already clocked %1$s", "Olet jo leimannut tilaan: %1$s"),
    ("stamp_confirm_recent", "You recorded a stamp just a moment ago (%1$s). Do you want to stamp again?", "Teit leimauksen juuri äsken (klo %1$s). Haluatko varmasti leimata uudelleen?"),
    ("stamp_confirm_completed_today", "You already clocked out today at %1$s. Are you sure you want to clock in again?", "Olet jo leimannut ulos tänään klo %1$s. Haluatko varmasti leimata sisään uudelleen?"),
    ("stamp_confirm_early_out", "Your shift does not end until %1$s (%2$s remaining). Are you sure you want to clock out now?", "Työvuorosi päättyy vasta klo %1$s (jäljellä %2$s). Haluatko varmasti leimata ulos nyt?"),
    ("stamp_confirm_early_in", "Your shift does not start until %1$s (more than 1.5h away). Clock in now?", "Työvuorosi alkaa vasta klo %1$s (yli 1,5 h päässä). Leimataanko sisään nyt?"),
    # QuickStampActivity
    ("qs_title_preview", "Recording stamp", "Suoritetaan leimausta"),
    ("qs_title_clocking_in", "Clocking in", "Leimataan sisään"),
    ("qs_title_clocking_out", "Clocking out", "Leimataan ulos"),
    ("qs_sub_preview_done", "%1$s • at %2$s (Test – not saved)", "%1$s • klo %2$s (Testi – ei tallennettu)"),
    ("qs_status_test_running", "Test notification (%1$s)…", "Testi-ilmoitus (%1$s)…"),
    ("qs_title_test_done", "Test notification (%1$s)", "Testi-ilmoitus (%1$s)"),
    ("qs_sub_time_done", "%1$s • at %2$s", "%1$s • klo %2$s"),
    ("qs_sub_demo_already", "Demo mode: Already clocked %1$s", "Demotila: Olet jo tilassa %1$s"),
    # ScheduleShareHelper
    ("share_period_title", "Shift period %1$s", "Työvuorolista %1$s"),
    ("share_period_img", "Share 3-week period as image (%1$s)", "Jaa 3 vko työvuorolista kuvana (%1$s)"),
    ("share_period_text", "Share 3-week period as text (%1$s)", "Jaa 3 vko työvuorolista tekstinä (%1$s)"),
    ("share_month_img", "Share month as image (%1$s)", "Jaa kuukausi kuvana (%1$s)"),
    ("share_month_text", "Share month as text (%1$s)", "Jaa kuukausi tekstinä (%1$s)"),
    ("share_total_line", "Total: %1$d %2$s • %3$s h", "Yhteensä: %1$d %2$s • %3$s h"),
    # SettingsDialogComponents update
    ("update_banner_sub", "A newer version (build %1$d) is available on Google Play. Please update for the latest fixes.", "Uudempi versio (koontiversio %1$d) on saatavilla Google Playssa. Päivitä sovellus saadaksesi uusimmat korjaukset."),
    ("update_version_outdated", "Outdated – update available (build %1$d)", "Vanhentunut – uusi versio saatavilla (koontiversio %1$d)"),
    # ShiftReminderReceiver
    ("notif_default_shift_title", "Work Shift", "Työvuoro"),
    ("notif_channel_main", "Shift and calendar notifications", "Työvuoro- ja kalenteri-ilmoitukset"),
    ("notif_channel_live_pill", "Shift countdown pill (Live)", "Työvuoron lähtölaskentapilleri (Live)"),
    ("notif_shift_starts_at", "Shift starts at %1$s", "Vuoro alkaa klo %1$s"),
    ("notif_shift_ends_at", "Shift ends at %1$s", "Vuoro päättyy klo %1$s"),
    ("notif_guard_title_in", "⚠ Forgot to clock in? (%1$s)", "⚠ Unohditko leimata sisään? (%1$s)"),
    ("notif_guard_title_out", "⚠ Forgot to clock out? (%1$s)", "⚠ Unohditko leimata ulos? (%1$s)"),
    ("notif_guard_sub_in", "Not clocked in yet • %1$s", "Sisäänleimaus puuttuu • %1$s"),
    ("notif_guard_sub_out", "Still clocked in • %1$s", "Olet yhä leimattuna sisään • %1$s"),
    ("notif_cal_more_changes", "...and %1$d more changes", "...ja %1$d muuta muutosta"),
    ("notif_cal_updated_title", "Google Calendar updated (%1$s)", "Google-kalenteria päivitetty (%1$s)"),
    ("notif_req_processed_title", "Request processed: %1$s", "Toive käsitelty: %1$s"),
    # ShiftSummaryCardsHelper, ShiftWidgetProvider, UiStyleHelper
    ("dst_change_included", "DST change included: %1$s (%2$s)", "Kellojen siirto huomioitu: %1$s (%2$s)"),
    ("widget_clocked_in_left", "● CLOCKED IN • %1$s left", "● TÖISSÄ • Jäljellä %1$s"),
    ("widget_clocked_in_over", "● CLOCKED IN • +%1$s", "● TÖISSÄ • Ylitöillä +%1$s"),
    ("status_cached_at", "Cached %1$s", "Välimuisti %1$s"),
    ("status_updated_at", "Updated %1$s", "Päivitetty %1$s"),
]

NEW_ARRAYS: list[tuple[str, list[str], list[str]]] = [
    (
        "weekdays_short",
        ["Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun"],
        ["Ma", "Ti", "Ke", "To", "Pe", "La", "Su"],
    ),
    (
        "months_full",
        ["January", "February", "March", "April", "May", "June", "July", "August", "September", "October", "November", "December"],
        ["Tammikuu", "Helmikuu", "Maaliskuu", "Huhtikuu", "Toukokuu", "Kesäkuu", "Heinäkuu", "Elokuu", "Syyskuu", "Lokakuu", "Marraskuu", "Joulukuu"],
    ),
    (
        "months_short",
        ["Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec"],
        ["Tammi", "Helmi", "Maalis", "Huhti", "Touko", "Kesä", "Heinä", "Elo", "Syys", "Loka", "Marras", "Joulu"],
    ),
    (
        "shift_color_names",
        ["Pine Green", "Sage", "Marine Blue", "Steel Blue", "Plum", "Heather", "Copper", "Ochre", "Rust Red", "Slate"],
        ["Havunvihreä", "Salvia", "Meren sininen", "Teräksensininen", "Luumu", "Kanerva", "Kupari", "Okra", "Ruosteenpunainen", "Liuskekivi"],
    ),
    (
        "finnish_holidays",
        ["New Year", "Epiphany", "Good Fri", "Easter Sun", "Easter Mon", "May Day", "Ascension", "Pentecost", "Midsum. Eve", "Midsummer", "All Saints", "Indep. Day", "Xmas Eve", "Xmas Day", "Boxing Day"],
        ["Uusivuosi", "Loppiainen", "Pitkäpe", "Pääsiäisp.", "2. pääsiäisp.", "Vappu", "Helato", "Helluntai", "Juhannusaatto", "Juhannusp.", "Pyhäinpäivä", "Itsenäisyysp.", "Jouluaatto", "Joulupäivä", "Tapaninp."],
    ),
    # QuickStampGreetingHelper arrays
    (
        "greeting_in_open_morning",
        ["Good morning!", "Morning!", "Fresh start!", "Ready for the morning!"],
        ["Hyvää huomenta!", "Huomenta!", "Pirteää aamua!", "Uusi päivä käyntiin!"],
    ),
    (
        "greeting_in_open_midday",
        ["Good day!", "Have a great day!", "Midday shift ahead!", "Let's get rolling!"],
        ["Hyvää päivää!", "Mukavaa päivää!", "Hyvää keskipäivää!", "Hommat rullaamaan!"],
    ),
    (
        "greeting_in_open_afternoon",
        ["Good afternoon!", "Afternoon!", "Evening shift ahead!", "Ready for the afternoon!"],
        ["Hyvää iltapäivää!", "Mukavaa iltapäivää!", "Hyvää alkuiltaa!", "Tästä iltavuoroon!"],
    ),
    (
        "greeting_in_open_evening",
        ["Good evening!", "Peaceful evening!", "Evening shift time!", "Here we go!"],
        ["Hyvää iltaa!", "Rauhallista iltaa!", "Ilta käyntiin!", "Tsemppiä vuoroon!"],
    ),
    (
        "greeting_in_open_night",
        ["Good night!", "Calm night ahead!", "Night shift time!", "Steady night ahead!"],
        ["Hyvää yötä!", "Rauhallista yötä!", "Tsemppiä yöhön!", "Yövuoroon!"],
    ),
    (
        "greeting_vac_open",
        ["Shift complete!", "Thanks for your shift!", "Work is done for now!", "Time to switch off!"],
        ["Vuoro paketissa!", "Kiitos työvuorosta!", "Työt tehty tältä erää!", "Nyt saa hengähtää!"],
    ),
    (
        "greeting_vac_close",
        ["Have a wonderful, relaxing holiday!", "Enjoy your well-earned time off!", "Wishing you a refreshing vacation!", "Holiday mode starts now — enjoy every day!"],
        ["Ihanaa ja rentouttavaa lomaa!", "Nauti ansaitusta lomasta täysillä!", "Hyvää lomaa ja akkujen latausta!", "Loma alkaa nyt — nauti joka päivästä!"],
    ),
    (
        "greeting_long_break_open",
        ["Great job!", "Thanks for your shift!", "Shift wrapped up!", "Work all done!"],
        ["Hieno puristus!", "Kiitos työvuorosta!", "Vuoro hoidettu!", "Työt taputeltu!"],
    ),
    (
        "greeting_long_break_close",
        ["Enjoy your well-deserved stretch of days off!", "Plenty of free days ahead — take it easy!", "Have a restful extended break!", "Time to recharge over the next few days!"],
        ["Nauti useamman päivän vapaaputkesta!", "Edessä reilusti vapaata — ota rennosti!", "Hyvää pitkää vapaata ja lepoa!", "Nyt ehtii kunnolla palautua vapailla!"],
    ),
    (
        "greeting_free_wknd_open",
        ["Shift wrapped up!", "Thanks for your work this week!", "All done!", "Great effort!"],
        ["Vuoro pulkassa!", "Kiitos tästä viikosta!", "Työt tehty!", "Hienoa työtä!"],
    ),
    (
        "greeting_free_wknd_close",
        ["Have a relaxing free weekend!", "Enjoy your weekend off!", "Wishing you a peaceful weekend!", "Time to unwind this weekend!"],
        ["Rentouttavaa viikonloppuvapaata!", "Nauti vapaasta viikonlopusta!", "Mukavaa ja leppoisaa viikonloppua!", "Hyvää vapaaviikonloppua!"],
    ),
    (
        "greeting_xmas_open",
        ["Shift complete!", "Thanks for your shift!"],
        ["Vuoro hoidettu!", "Kiitos työvuorosta!"],
    ),
    (
        "greeting_xmas_close",
        ["Wishing you a peaceful and warm Christmas!", "Enjoy a relaxing Christmas holiday!"],
        ["Rauhallista ja tunnelmallista joulun aikaa!", "Ihanaa ja leppoisaa joulua!"],
    ),
    (
        "greeting_midsummer_open",
        ["Shift complete!", "Thanks for your shift!"],
        ["Vuoro paketissa!", "Kiitos työvuorosta!"],
    ),
    (
        "greeting_midsummer_close",
        ["Have a wonderful and relaxing Midsummer!", "Enjoy a bright Midsummer holiday!"],
        ["Hyvää ja rentouttavaa juhannusta!", "Nauti kesäisestä juhannusvapaasta!"],
    ),
    (
        "greeting_holiday_open",
        ["Shift complete!", "Thanks for your shift!", "Work wrapped up!"],
        ["Vuoro hoidettu!", "Kiitos työvuorosta!", "Työt tehty!"],
    ),
    (
        "greeting_holiday_close",
        ["Enjoy your holiday off%1$s!", "Have a peaceful public holiday!", "Relax and enjoy the holiday!"],
        ["Hyvää vapaata pyhäpäivää%1$s!", "Nauti vapaasta pyhäpäivästä!", "Rauhallista pyhäpäivän jatkoa!"],
    ),
    (
        "greeting_dayoff_open_afternoon",
        ["Thanks for your shift!", "Shift wrapped up!", "Good afternoon!"],
        ["Kiitos työvuorosta!", "Vuoro paketissa!", "Hyvää iltapäivää!"],
    ),
    (
        "greeting_dayoff_open_evening",
        ["Good evening!", "Thanks for your shift!", "Evening shift done!"],
        ["Hyvää iltaa!", "Kiitos työvuorosta!", "Iltavuoro takana!"],
    ),
    (
        "greeting_dayoff_open_night",
        ["Good night!", "Thanks for your shift!", "All done for today!"],
        ["Hyvää yötä!", "Kiitos työvuorosta!", "Työpäivä taputeltu!"],
    ),
    (
        "greeting_dayoff_close",
        ["Enjoy your day off tomorrow!", "Take it easy — tomorrow is yours to rest!", "Have a relaxing day off ahead!", "Rest well and enjoy tomorrow off!"],
        ["Nauti huomisen vapaapäivästä!", "Mukavaa vapaapäivää huomiselle!", "Ota rennosti — huomenna saa levätä!", "Hyvää palautumista vapaapäivään!"],
    ),
    (
        "greeting_night_end_open",
        ["Good morning!", "Morning has arrived!", "Thanks for the night shift!", "Night shift complete!"],
        ["Hyvää huomenta!", "Aamu valkenee!", "Kiitos yövuorosta!", "Yövuoro takana!"],
    ),
    (
        "greeting_night_end_close",
        ["Get some well-earned sleep and rest!", "Have a peaceful, restful day ahead.", "Sleep well and recharge.", "Time for some much-deserved rest!"],
        ["Nyt ansaituille unille ja hyvää lepoa.", "Rentouttavaa vapaata yövuoron päälle!", "Nuku hyvin ja palaudu rauhassa.", "Kiitos yön uurastuksesta — hyviä unia!"],
    ),
    (
        "greeting_out_open_afternoon",
        ["Thanks for your shift!", "Shift wrapped up!", "Work done for now!", "Good afternoon!"],
        ["Kiitos työvuorosta!", "Vuoro paketissa!", "Työt tehty tältä erää!", "Hyvää iltapäivää!"],
    ),
    (
        "greeting_out_close_afternoon",
        ["Enjoy the rest of your day!", "Have a great, relaxing afternoon!", "Take it easy for the rest of the day.", "Wishing you a pleasant afternoon!"],
        ["Mukavaa ja rentoa loppupäivää!", "Nauti loppupäivästä!", "Hyvää palautumista iltapäivään.", "Ota loppupäivä rennosti!"],
    ),
    (
        "greeting_out_open_evening",
        ["Good evening!", "Evening shift done!", "Thanks for today's shift!", "Shift complete!"],
        ["Hyvää iltaa!", "Iltavuoro takana!", "Kiitos tästä vuorosta!", "Vuoro pulkassa!"],
    ),
    (
        "greeting_out_close_evening",
        ["Have a calm and relaxing evening!", "Enjoy your evening off.", "Unwind and have a lovely evening!", "Wishing you a restful evening!"],
        ["Mukavaa ja rauhallista iltaa!", "Rentouttavaa iltaa sinulle.", "Nauti rauhallisesta illasta!", "Hyvää lepoa illan päälle."],
    ),
    (
        "greeting_out_open_night",
        ["Good night!", "Thanks for the late shift!", "Shift complete!", "All wrapped up!"],
        ["Hyvää yötä!", "Kiitos myöhäisestä vuorosta!", "Työpäivä taputeltu!", "Vuoro paketissa!"],
    ),
    (
        "greeting_out_close_night",
        ["Sleep well and have a peaceful night!", "Rest up and recharge overnight.", "Wishing you a quiet, restful night!", "Get some good rest!"],
        ["Rauhallista yötä ja hyviä unia!", "Mukavaa palautumista ja hyvää yötä.", "Nuku hyvin!", "Leppoisaa yötä sinulle."],
    ),
    (
        "greeting_last_vac_close",
        ["Last shift before holiday — you've got this!", "Just this shift left before vacation!", "Have a great final shift before your time off!"],
        ["Viimeinen vuoro ennen lomaa — tsemppiä!", "Enää tämä vuoro, sitten alkaa loma!", "Hyvää työvirettä viimeiseen vuoroon ennen lomaa!"],
    ),
    (
        "greeting_last_wknd_close",
        ["Free weekend waiting right after this shift!", "Have a smooth shift — weekend off ahead!", "Great shift ahead, then enjoy your weekend off!"],
        ["Tämän jälkeen kohti vapaata viikonloppua!", "Hyvää työvirettä — viikonloppuvapaa häämöttää!", "Sujuvaa vuoroa ja sitten viikonlopun viettoon!"],
    ),
    (
        "greeting_in_close_morning",
        ["Wishing you a smooth and steady morning shift.", "Have a pleasant and productive shift!", "Great energy for the morning ahead!", "Have a calm and easy morning shift."],
        ["Virkeää mieltä ja sujuvaa aamuvuoroa.", "Mukavaa ja tasaista työvuoroa!", "Hyvää työvirettä päivään!", "Sujuvaa ja mukavaa aamuvuoroa."],
    ),
    (
        "greeting_in_close_midday",
        ["Have a smooth and steady day shift.", "Wishing you a productive shift today!", "Great energy for the day ahead!", "Have a pleasant shift today!"],
        ["Sujuvaa ja mukavaa työvuoroa.", "Tsemppiä päivän vuoroon!", "Hyvää työvirettä ja rauhallista tahtia.", "Mukavaa ja sujuvaa vuoroa!"],
    ),
    (
        "greeting_in_close_afternoon",
        ["Wishing you a smooth evening shift!", "Have a pleasant afternoon and evening shift.", "Steady pace and great focus ahead!", "Have a great shift today!"],
        ["Tsemppiä iltavuoroon ja hyvää työvirettä!", "Sujuvaa ja mukavaa iltavuoroa.", "Rauhallista ja tasaista iltavuoroa!", "Hyvää virettä loppupäivän vuoroon."],
    ),
    (
        "greeting_in_close_evening",
        ["Wishing you a calm and steady evening.", "Have a great shift tonight!", "Smooth sailing for the shift ahead!", "Have a pleasant evening shift."],
        ["Sujuvaa ja rauhallista vuoroa.", "Hyvää virettä alkavaan vuoroon!", "Tasaista ja mukavaa iltavuoroa.", "Sujuvaa työtä iltaan!"],
    ),
    (
        "greeting_in_close_night",
        ["Wishing you a calm and steady night shift!", "Have a smooth night shift ahead.", "Steady pace and peaceful hours tonight!", "Have a great night shift!"],
        ["Rauhallista yövuoroa ja hyvää virettä!", "Sujuvaa ja tasaista yötä töihin.", "Kyllä se siitä rullaa — mukavaa yövuoroa!", "Tasaista ja leppoisaa yövuoroa."],
    ),
]


def patch_strings_xml(root: Path) -> int:
    changed = 0
    for rel, is_fi in [
        ("app/src/main/res/values/strings.xml", False),
        ("app/src/main/res/values-fi/strings.xml", True),
    ]:
        p = root / rel
        if not p.exists():
            continue
        text, nl = read_text_keep_nl(p)
        orig = text

        add_blocks: list[str] = []
        for key, en_val, fi_val in NEW_STRINGS:
            if f'name="{key}"' not in text:
                val = xml_escape_android(fi_val if is_fi else en_val)
                add_blocks.append(f'    <string name="{key}">{val}</string>')

        for arr_key, en_items, fi_items in NEW_ARRAYS:
            if f'name="{arr_key}"' not in text:
                items = fi_items if is_fi else en_items
                lines = [f'    <string-array name="{arr_key}">']
                for item in items:
                    lines.append(f"        <item>{xml_escape_android(item)}</item>")
                lines.append("    </string-array>")
                add_blocks.append("\n".join(lines))

        if add_blocks and "</resources>" in text:
            idx = text.rindex("</resources>")
            text = text[:idx] + "\n".join(add_blocks) + "\n" + text[idx:]

        if text != orig:
            write_text_keep_nl(p, text, nl)
            print(f"  [PÄIVITETTY] {rel}: lisätty {len(add_blocks)} uutta resurssia")
            changed += 1
        else:
            print(f"  [OK - jo sovellettu] {rel}")
    return changed


# ==============================================================================
# 2. DemoModeHelper.kt (varmista strArray + ulkoista demotiedote-HTML)
# ==============================================================================
def patch_demo_mode_helper(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    text = ensure_import_exact(text, "import androidx.annotation.ArrayRes")

    if "fun strArray(" not in text:
        old_str_fn = """    fun str(context: Context, @StringRes resId: Int, vararg formatArgs: Any): String {
        val localizedRes = getLocalizedResources(context, isEnglish(context))
        return if (formatArgs.isEmpty()) {
            localizedRes.getString(resId)
        } else {
            localizedRes.getString(resId, *formatArgs)
        }
    }"""
        new_str_fn = """    fun str(context: Context, @StringRes resId: Int, vararg formatArgs: Any): String =
        strByLang(context, isEnglish(context), resId, *formatArgs)

    fun strByLang(context: Context, en: Boolean, @StringRes resId: Int, vararg formatArgs: Any): String {
        val localizedRes = getLocalizedResources(context, en)
        return if (formatArgs.isEmpty()) {
            localizedRes.getString(resId)
        } else {
            localizedRes.getString(resId, *formatArgs)
        }
    }

    fun strArray(context: Context, @ArrayRes resId: Int): Array<String> =
        getLocalizedResources(context, isEnglish(context)).getStringArray(resId)

    fun strArrayByLang(context: Context, en: Boolean, @ArrayRes resId: Int): Array<String> =
        getLocalizedResources(context, en).getStringArray(resId)"""
        if old_str_fn in text:
            text = text.replace(old_str_fn, new_str_fn, 1)

    old_bul_html = """                htmlBody = if (en) {
                    "<p>Shift requests for period ($rangeStr) must be submitted by <b>$dlStr</b>.</p>" +
                        "<p>Remember to add notes for any training or partial-day requests.</p>"
                } else {
                    "<p>Jakson ($rangeStr) työvuorotoiveet tulee jättää <b>$dlStr</b> mennessä.</p>" +
                        "<p>Lisääthän selitteen koulutuspäiviin ja osapäivätoiveisiin.</p>"
                }"""
    new_bul_html = "                htmlBody = str(context, R.string.demo_bulletin_req_html, rangeStr, dlStr)"
    if old_bul_html in text:
        text = text.replace(old_bul_html, new_bul_html, 1)
        text = text.replace("        val en = isEnglish(context)\n        val today = LocalDate.now()", "        val today = LocalDate.now()", 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] DemoModeHelper.kt")
        return True
    print("  [OK - jo sovellettu] DemoModeHelper.kt")
    return False


# ==============================================================================
# 3. FinnishHolidays.kt (lukee arkipyhät R.array.finnish_holidays-taulukosta)
# ==============================================================================
def patch_finnish_holidays(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    if "R.array.finnish_holidays" not in text:
        text = """package fi.numeron.vuorovahti

import android.content.Context
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.temporal.TemporalAdjusters
import java.util.concurrent.ConcurrentHashMap

/**
 * Laskee Suomen viralliset arkipyhät sekä juhannus- ja jouluaaton paikallisesti
 * ilman verkkopyyntöjä (Gregoriaaninen Meeus/Jones/Butcher-pääsiäisalgoritmi).
 */
object FinnishHolidays {

    private const val MAX_CACHED_YEARS = 32
    private val cacheFi = ConcurrentHashMap<Int, Map<LocalDate, String>>()
    private val cacheEn = ConcurrentHashMap<Int, Map<LocalDate, String>>()

    fun easterSunday(year: Int): LocalDate {
        val a = year % 19
        val b = year / 100
        val c = year % 100
        val d = b / 4
        val e = b % 4
        val f = (b + 8) / 25
        val g = (b - f + 1) / 3
        val h = (19 * a + b - d - g + 15) % 30
        val i = c / 4
        val k = c % 4
        val l = (32 + 2 * e + 2 * i - h - k) % 7
        val m = (a + 11 * h + 22 * l) / 451
        val month = (h + l - 7 * m + 114) / 31
        val day = ((h + l - 7 * m + 114) % 31) + 1
        return LocalDate.of(year, month, day)
    }

    fun getHolidaysForYear(context: Context, year: Int): Map<LocalDate, String> {
        val en = DemoModeHelper.isEnglish(context)
        val targetCache = if (en) cacheEn else cacheFi
        targetCache[year]?.let { return it }

        if (targetCache.size >= MAX_CACHED_YEARS) {
            targetCache.clear()
        }

        val names = DemoModeHelper.strArrayByLang(context, en, R.array.finnish_holidays)
        return targetCache.getOrPut(year) {
            val easter = easterSunday(year)
            val midsummerDay = LocalDate.of(year, 6, 20)
                .with(TemporalAdjusters.nextOrSame(DayOfWeek.SATURDAY))
            val midsummerEve = midsummerDay.minusDays(1)
            val allSaintsDay = LocalDate.of(year, 10, 31)
                .with(TemporalAdjusters.nextOrSame(DayOfWeek.SATURDAY))

            val map = LinkedHashMap<LocalDate, String>(16)
            fun addHoliday(date: LocalDate, idx: Int) {
                val name = names.getOrNull(idx) ?: return
                val existing = map[date]
                map[date] = if (existing == null) name else "$existing / $name"
            }

            addHoliday(LocalDate.of(year, 1, 1), 0)
            addHoliday(LocalDate.of(year, 1, 6), 1)
            addHoliday(easter.minusDays(2), 2)
            addHoliday(easter, 3)
            addHoliday(easter.plusDays(1), 4)
            addHoliday(LocalDate.of(year, 5, 1), 5)
            addHoliday(easter.plusDays(39), 6)
            addHoliday(easter.plusDays(49), 7)
            addHoliday(midsummerEve, 8)
            addHoliday(midsummerDay, 9)
            addHoliday(allSaintsDay, 10)
            addHoliday(LocalDate.of(year, 12, 6), 11)
            addHoliday(LocalDate.of(year, 12, 24), 12)
            addHoliday(LocalDate.of(year, 12, 25), 13)
            addHoliday(LocalDate.of(year, 12, 26), 14)
            map
        }
    }

    fun getHolidayName(context: Context, date: LocalDate): String? {
        return getHolidaysForYear(context, date.year)[date]
    }
}
"""

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] FinnishHolidays.kt: arkipyhät R.array.finnish_holidays-taulukosta")
        return True
    print("  [OK - jo sovellettu] FinnishHolidays.kt")
    return False


# ==============================================================================
# 4. QuickStampGreetingHelper.kt (kaikki tervehdykset <string-array>-resursseihin)
# ==============================================================================
def patch_quick_stamp_greeting_helper(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    text = text.replace(
        "val todayHoliday = if (showHolidays) FinnishHolidays.getHolidayName(today, en) else null",
        "val todayHoliday = if (showHolidays) FinnishHolidays.getHolidayName(context, today) else null",
    )
    text = text.replace(
        "val tomorrowHoliday = if (showHolidays) FinnishHolidays.getHolidayName(tomorrow, en) else null",
        "val tomorrowHoliday = if (showHolidays) FinnishHolidays.getHolidayName(context, tomorrow) else null",
    )
    text = text.replace(
        "    private fun detectGreetingContext(context: Context, isEnding: Boolean): Pair<GreetingContext, String?> {\n        val en = DemoModeHelper.isEnglish(context)\n        val now = LocalDateTime.now()",
        "    private fun detectGreetingContext(context: Context, isEnding: Boolean): Pair<GreetingContext, String?> {\n        val now = LocalDateTime.now()",
        1,
    )

    anchor = "    fun buildGreeting("
    if anchor in text and "R.array.greeting_vac_open" not in text:
        head = text[: text.index(anchor)]
        new_tail = """    fun buildGreeting(
        context: Context,
        isEnding: Boolean,
        forcedContext: GreetingContext? = null,
        forcedHolidayName: String? = null
    ): GreetingPayload {
        val en = DemoModeHelper.isEnglish(context)
        val hour = LocalTime.now().hour
        val (ctx, detectedHoliday) = if (forcedContext != null) {
            forcedContext to forcedHolidayName
        } else {
            detectGreetingContext(context, isEnding)
        }
        val holidayName = forcedHolidayName ?: detectedHoliday

        fun pick(@androidx.annotation.ArrayRes resId: Int): String =
            DemoModeHelper.strArrayByLang(context, en, resId).random()

        fun combine(
            @androidx.annotation.ArrayRes part1Res: Int,
            @androidx.annotation.ArrayRes part2Res: Int,
            prefix: String = ""
        ): String = "$prefix${pick(part1Res)} ${pick(part2Res)}"

        val inTimeOpenersRes = when (hour) {
            in 4..9 -> R.array.greeting_in_open_morning
            in 10..13 -> R.array.greeting_in_open_midday
            in 14..17 -> R.array.greeting_in_open_afternoon
            in 18..21 -> R.array.greeting_in_open_evening
            else -> R.array.greeting_in_open_night
        }

        return when (ctx) {
            GreetingContext.VACATION_START -> GreetingPayload(
                combine(R.array.greeting_vac_open, R.array.greeting_vac_close, prefix = "☀️ "),
                GreetingTone.SPECIAL,
                extendedReadTime = true
            )

            GreetingContext.LONG_BREAK -> GreetingPayload(
                combine(R.array.greeting_long_break_open, R.array.greeting_long_break_close, prefix = "✨ "),
                GreetingTone.POSITIVE,
                extendedReadTime = true
            )

            GreetingContext.FREE_WEEKEND -> GreetingPayload(
                combine(R.array.greeting_free_wknd_open, R.array.greeting_free_wknd_close, prefix = "✨ "),
                GreetingTone.POSITIVE,
                extendedReadTime = true
            )

            GreetingContext.HOLIDAY_TOMORROW -> {
                val hLow = holidayName.orEmpty().lowercase()
                val text = when {
                    hLow.contains("joulu") || hLow.contains("christmas") || hLow.contains("xmas") ->
                        combine(R.array.greeting_xmas_open, R.array.greeting_xmas_close, prefix = "🎄 ")
                    hLow.contains("juhannus") || hLow.contains("midsum") ->
                        combine(R.array.greeting_midsummer_open, R.array.greeting_midsummer_close, prefix = "☀️ ")
                    else -> {
                        val hTag = holidayName?.takeIf { it.isNotBlank() }?.let { " ($it)" }.orEmpty()
                        val open = pick(R.array.greeting_holiday_open)
                        val closeRaw = pick(R.array.greeting_holiday_close)
                        val close = if (closeRaw.contains("%1$s")) String.format(closeRaw, hTag) else closeRaw
                        "✨ $open $close"
                    }
                }
                GreetingPayload(text, GreetingTone.POSITIVE, extendedReadTime = true)
            }

            GreetingContext.DAY_OFF_TOMORROW -> {
                val p1Res = when (hour) {
                    in 11..16 -> R.array.greeting_dayoff_open_afternoon
                    in 17..21 -> R.array.greeting_dayoff_open_evening
                    else -> R.array.greeting_dayoff_open_night
                }
                GreetingPayload(
                    combine(p1Res, R.array.greeting_dayoff_close),
                    GreetingTone.POSITIVE,
                    extendedReadTime = false
                )
            }

            GreetingContext.NIGHT_SHIFT_END -> GreetingPayload(
                combine(R.array.greeting_night_end_open, R.array.greeting_night_end_close, prefix = "🌙 "),
                GreetingTone.DEFAULT,
                extendedReadTime = false
            )

            GreetingContext.NORMAL_OUT -> {
                val text = when (hour) {
                    in 11..16 -> combine(R.array.greeting_out_open_afternoon, R.array.greeting_out_close_afternoon)
                    in 17..21 -> combine(R.array.greeting_out_open_evening, R.array.greeting_out_close_evening)
                    else -> combine(R.array.greeting_out_open_night, R.array.greeting_out_close_night)
                }
                GreetingPayload(text, GreetingTone.DEFAULT, extendedReadTime = false)
            }

            GreetingContext.LAST_BEFORE_VACATION -> GreetingPayload(
                combine(inTimeOpenersRes, R.array.greeting_last_vac_close, prefix = "☀️ "),
                GreetingTone.SPECIAL,
                extendedReadTime = true
            )

            GreetingContext.LAST_BEFORE_WEEKEND -> GreetingPayload(
                combine(inTimeOpenersRes, R.array.greeting_last_wknd_close, prefix = "✨ "),
                GreetingTone.POSITIVE,
                extendedReadTime = false
            )

            GreetingContext.NORMAL_IN -> {
                val p2Res = when (hour) {
                    in 4..9 -> R.array.greeting_in_close_morning
                    in 10..13 -> R.array.greeting_in_close_midday
                    in 14..17 -> R.array.greeting_in_close_afternoon
                    in 18..21 -> R.array.greeting_in_close_evening
                    else -> R.array.greeting_in_close_night
                }
                GreetingPayload(combine(inTimeOpenersRes, p2Res), GreetingTone.DEFAULT, extendedReadTime = false)
            }
        }
    }
}
"""
        text = head + new_tail

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] QuickStampGreetingHelper.kt: kaikki tervehdykset R.array.greeting_* -resursseihin")
        return True
    print("  [OK - jo sovellettu] QuickStampGreetingHelper.kt")
    return False


# ==============================================================================
# 5. ShiftDomainUtils.kt
# ==============================================================================
def patch_shift_domain_utils(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    old_wd = """    val FI_WEEKDAYS = arrayOf("Ma", "Ti", "Ke", "To", "Pe", "La", "Su")
    val EN_WEEKDAYS = arrayOf("Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun")"""
    new_wd = """    fun getWeekdaysShort(context: Context): Array<String> =
        DemoModeHelper.strArray(context, R.array.weekdays_short)"""
    if "fun getWeekdaysShort(" not in text and old_wd in text:
        text = text.replace(old_wd, new_wd, 1)

    old_compact = """    fun formatCompactRequestBulletinHeadline(item: BulletinItem, en: Boolean): String? {
        val dl = parseRequestDeadlineFromBulletin(item)
        if (dl != null && dl.periodLabel.isNotBlank()) {
            val ddmm = dl.deadlineDate.format(FMT_DAY_MONTH_PADDED)
            return if (en) {
                "Requests for period ${dl.periodLabel} by $ddmm"
            } else {
                "Toiveet jaksolle ${dl.periodLabel} $ddmm mennessä"
            }
        }"""
    new_compact = """    fun formatCompactRequestBulletinHeadline(context: Context, item: BulletinItem): String? {
        val dl = parseRequestDeadlineFromBulletin(item)
        if (dl != null && dl.periodLabel.isNotBlank()) {
            val ddmm = dl.deadlineDate.format(FMT_DAY_MONTH_PADDED)
            return DemoModeHelper.str(context, R.string.req_deadline_compact, dl.periodLabel, ddmm)
        }"""
    if old_compact in text:
        text = text.replace(old_compact, new_compact, 1)

    old_compact_end = """        val ddmm = "${dDay.toString().padStart(2, '0')}.${dMonth.toString().padStart(2, '0')}."
        return if (en) {
            "Requests for period $periodLabel by $ddmm"
        } else {
            "Toiveet jaksolle $periodLabel $ddmm mennessä"
        }"""
    new_compact_end = """        val ddmm = "${dDay.toString().padStart(2, '0')}.${dMonth.toString().padStart(2, '0')}."
        return DemoModeHelper.str(context, R.string.req_deadline_compact, periodLabel, ddmm)"""
    if old_compact_end in text:
        text = text.replace(old_compact_end, new_compact_end, 1)

    old_block = """    fun getNewRequestBlockReason(context: Context, targetDate: LocalDate, en: Boolean): String? {
        val today = LocalDate.now()
        val anchorMonday = resolvePeriodAnchorMonday(context)
        val targetIdx = resolvePeriodRange(targetDate, anchorMonday).index
        val currentIdx = resolvePeriodRange(today, anchorMonday).index
        if (targetIdx < currentIdx) {
            return if (en) {
                "You cannot submit requests for a past list"
            } else {
                "Et voi esittää toiveita menneelle listalle"
            }
        }
        if (targetIdx == currentIdx) {
            return if (en) {
                "You cannot submit requests for the current list"
            } else {
                "Et voi esittää toiveita meneillään olevalle listalle"
            }
        }

        val bulletinDeadline = findRawBulletinDeadlineForDate(context, targetDate)
        if (bulletinDeadline != null) {
            return if (today.isAfter(bulletinDeadline.deadlineDate)) {
                if (en) "Request deadline has ended" else "Toiveiden jättöaika on päättynyt"
            } else {
                null
            }
        }

        return if (targetIdx == currentIdx + 1L || targetIdx == currentIdx + 2L) {
            if (en) "Request deadline has ended" else "Toiveiden jättöaika on päättynyt"
        } else {
            null
        }
    }"""

    new_block = """    fun getNewRequestBlockReason(context: Context, targetDate: LocalDate, @Suppress("UNUSED_PARAMETER") en: Boolean = false): String? {
        val today = LocalDate.now()
        val anchorMonday = resolvePeriodAnchorMonday(context)
        val targetIdx = resolvePeriodRange(targetDate, anchorMonday).index
        val currentIdx = resolvePeriodRange(today, anchorMonday).index
        if (targetIdx < currentIdx) {
            return DemoModeHelper.str(context, R.string.req_block_past_list)
        }
        if (targetIdx == currentIdx) {
            return DemoModeHelper.str(context, R.string.req_block_current_list)
        }

        val bulletinDeadline = findRawBulletinDeadlineForDate(context, targetDate)
        if (bulletinDeadline != null) {
            return if (today.isAfter(bulletinDeadline.deadlineDate)) {
                DemoModeHelper.str(context, R.string.req_block_deadline_ended)
            } else {
                null
            }
        }

        return if (targetIdx == currentIdx + 1L || targetIdx == currentIdx + 2L) {
            DemoModeHelper.str(context, R.string.req_block_deadline_ended)
        } else {
            null
        }
    }"""

    if "R.string.req_block_past_list" not in text and old_block in text:
        text = text.replace(old_block, new_block, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] ShiftDomainUtils.kt")
        return True
    print("  [OK - jo sovellettu] ShiftDomainUtils.kt")
    return False


# ==============================================================================
# 6. CalendarChangeTracker.kt
# ==============================================================================
def patch_calendar_change_tracker(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    old_formatters = """    fun formatSummary(changes: List<CalendarChangeItem>, en: Boolean = false): String {
        if (changes.isEmpty()) return if (en) "No changes" else "Ei muutoksia"
        val added = changes.count { it.type == ChangeType.ADDED }
        val modified = changes.count { it.type == ChangeType.MODIFIED }
        val removed = changes.count { it.type == ChangeType.REMOVED }
        val parts = mutableListOf<String>()
        if (added > 0) parts.add(if (en) "$added added" else "$added lisätty")
        if (modified > 0) parts.add(if (en) "$modified modified" else "$modified muokattu")
        if (removed > 0) parts.add(if (en) "$removed removed" else "$removed poistettu")
        return parts.joinToString(", ")
    }

    private fun formatRange(startMs: Long, endMs: Long, isAllDay: Boolean, en: Boolean = false): String {
        return if (isAllDay) {
            val sDate = Instant.ofEpochMilli(startMs).atZone(ZoneOffset.UTC).toLocalDate()
            val eDate = Instant.ofEpochMilli(endMs).atZone(ZoneOffset.UTC).toLocalDate().minusDays(1)
            val allDaySuffix = if (en) "(all day)" else "(koko päivä)"
            if (eDate.isAfter(sDate)) {
                "${sDate.format(FMT_DATE)} – ${eDate.format(FMT_DATE)} $allDaySuffix"
            } else {
                "${sDate.format(FMT_DATE)} $allDaySuffix"
            }
        } else {
            val zone = ZoneId.systemDefault()
            val sDt = Instant.ofEpochMilli(startMs).atZone(zone).toLocalDateTime()
            val eDt = Instant.ofEpochMilli(endMs).atZone(zone).toLocalDateTime()
            if (sDt.toLocalDate() == eDt.toLocalDate()) {
                if (en) {
                    "${sDt.format(FMT_DATE)} ${sDt.format(FMT_TIME)}–${eDt.format(FMT_TIME)}"
                } else {
                    "${sDt.format(FMT_DATE)} klo ${sDt.format(FMT_TIME)}–${eDt.format(FMT_TIME)}"
                }
            } else {
                if (en) {
                    "${sDt.format(FMT_DATE)} ${sDt.format(FMT_TIME)} – ${eDt.format(FMT_DATE)} ${eDt.format(FMT_TIME)}"
                } else {
                    "${sDt.format(FMT_DATE)} klo ${sDt.format(FMT_TIME)} – ${eDt.format(FMT_DATE)} klo ${eDt.format(FMT_TIME)}"
                }
            }
        }
    }

    private fun extractUserNote(desc: String): String {
        return desc.substringBefore(CalendarSyncHelper.EVENT_DESCRIPTION_TAG).trim()
    }

    fun buildModificationDiffLines(item: CalendarChangeItem, en: Boolean = false): List<String> {
        if (item.type != ChangeType.MODIFIED) return emptyList()
        val diffs = mutableListOf<String>()
        val emptyLabel = if (en) "(empty)" else "(tyhjä)"

        val oldTitle = item.prevTitle?.trim()
        if (!oldTitle.isNullOrEmpty() && oldTitle != item.title.trim()) {
            val lbl = if (en) "Title" else "Otsikko"
            diffs.add("$lbl: $oldTitle → ${item.title}")
        }

        val prevStart = item.prevStartMs
        val prevEnd = item.prevEndMs
        if (prevStart != null && prevEnd != null &&
            (prevStart != item.startMs || prevEnd != item.endMs || item.prevIsAllDay != item.isAllDay)
        ) {
            if (!item.prevIsAllDay && !item.isAllDay) {
                val zone = ZoneId.systemDefault()
                val oldStartDt = Instant.ofEpochMilli(prevStart).atZone(zone).toLocalDateTime()
                val oldEndDt = Instant.ofEpochMilli(prevEnd).atZone(zone).toLocalDateTime()
                val newStartDt = Instant.ofEpochMilli(item.startMs).atZone(zone).toLocalDateTime()
                val newEndDt = Instant.ofEpochMilli(item.endMs).atZone(zone).toLocalDateTime()

                val startDeltaMins = abs(Duration.between(oldStartDt, newStartDt).toMinutes())
                val endDeltaMins = abs(Duration.between(oldEndDt, newEndDt).toMinutes())
                val titleChanged = !oldTitle.isNullOrEmpty() && oldTitle != item.title.trim()
                val locChanged = item.prevLocation != null && item.prevLocation.trim() != item.location.trim()
                if (startDeltaMins <= 2L && endDeltaMins <= 2L && !titleChanged && !locChanged) {
                    return emptyList()
                }

                if (oldStartDt.toLocalDate() == newStartDt.toLocalDate() &&
                    oldEndDt.toLocalDate() == newEndDt.toLocalDate()
                ) {
                    if (en) {
                        val oldTime = "${oldStartDt.format(FMT_TIME)}–${oldEndDt.format(FMT_TIME)}"
                        val newTime = "${newStartDt.format(FMT_TIME)}–${newEndDt.format(FMT_TIME)}"
                        diffs.add("Time (${newStartDt.format(FMT_DATE)}): $oldTime → $newTime")
                    } else {
                        val oldTime = "klo ${oldStartDt.format(FMT_TIME)}–${oldEndDt.format(FMT_TIME)}"
                        val newTime = "klo ${newStartDt.format(FMT_TIME)}–${newEndDt.format(FMT_TIME)}"
                        diffs.add("Kellonaika (${newStartDt.format(FMT_DATE)}): $oldTime → $newTime")
                    }
                } else {
                    val oldFull = formatRange(prevStart, prevEnd, false, en)
                    val newFull = formatRange(item.startMs, item.endMs, false, en)
                    val lbl = if (en) "Schedule" else "Ajankohta"
                    diffs.add("$lbl: $oldFull → $newFull")
                }
            } else {
                val oldFull = formatRange(prevStart, prevEnd, item.prevIsAllDay, en)
                val newFull = formatRange(item.startMs, item.endMs, item.isAllDay, en)
                val lbl = if (en) "Schedule" else "Ajankohta"
                diffs.add("$lbl: $oldFull → $newFull")
            }
        }

        val oldLoc = item.prevLocation?.trim()
        val newLoc = item.location.trim()
        if (oldLoc != null && oldLoc != newLoc) {
            val fromStr = oldLoc.ifEmpty { emptyLabel }
            val toStr = newLoc.ifEmpty { emptyLabel }
            val lbl = if (en) "Location" else "Sijainti"
            diffs.add("$lbl: $fromStr → $toStr")
        }

        val prevDescRaw = item.prevDescription
        if (prevDescRaw != null) {
            val oldNote = extractUserNote(prevDescRaw)
            val newNote = extractUserNote(item.description)
            if (oldNote != newNote) {
                val fromStr = oldNote.ifEmpty { emptyLabel }
                val toStr = newNote.ifEmpty { emptyLabel }
                val lbl = if (en) "Details" else "Lisätiedot"
                diffs.add("$lbl: $fromStr → $toStr")
            }
        }

        return diffs
    }

    fun formatNotificationLine(item: CalendarChangeItem, en: Boolean = false): String {
        val whenStr = formatRange(item.startMs, item.endMs, item.isAllDay, en)
        return when (item.type) {
            ChangeType.ADDED -> "+ ${item.title} ($whenStr)"
            ChangeType.REMOVED -> "- ${item.title} ($whenStr)"
            ChangeType.MODIFIED -> {
                val diffs = buildModificationDiffLines(item, en)
                if (diffs.isNotEmpty()) {
                    "~ ${item.title}: ${diffs.joinToString("; ")}"
                } else {
                    "~ ${item.title} ($whenStr)"
                }
            }
        }
    }

    fun formatChangeDisplay(item: CalendarChangeItem, en: Boolean = false): String {
        val tag = when (item.type) {
            ChangeType.ADDED -> if (en) "[ADDED]" else "[LISÄTTY]"
            ChangeType.MODIFIED -> if (en) "[MODIFIED]" else "[MUOKATTU]"
            ChangeType.REMOVED -> if (en) "[REMOVED]" else "[POISTETTU]"
        }
        val whenStr = formatRange(item.startMs, item.endMs, item.isAllDay, en)
        if (item.type == ChangeType.MODIFIED) {
            val diffs = buildModificationDiffLines(item, en)
            if (diffs.isNotEmpty()) {
                return "$tag ${item.title}\\n$whenStr\\n${diffs.joinToString("\\n")}"
            }
        }"""

    new_formatters = """    fun formatSummary(context: Context, changes: List<CalendarChangeItem>): String {
        if (changes.isEmpty()) return DemoModeHelper.str(context, R.string.cal_chg_none)
        val added = changes.count { it.type == ChangeType.ADDED }
        val modified = changes.count { it.type == ChangeType.MODIFIED }
        val removed = changes.count { it.type == ChangeType.REMOVED }
        val parts = mutableListOf<String>()
        if (added > 0) parts.add(DemoModeHelper.str(context, R.string.cal_chg_added_count, added))
        if (modified > 0) parts.add(DemoModeHelper.str(context, R.string.cal_chg_modified_count, modified))
        if (removed > 0) parts.add(DemoModeHelper.str(context, R.string.cal_chg_removed_count, removed))
        return parts.joinToString(", ")
    }

    private fun formatRange(context: Context, startMs: Long, endMs: Long, isAllDay: Boolean): String {
        return if (isAllDay) {
            val sDate = Instant.ofEpochMilli(startMs).atZone(ZoneOffset.UTC).toLocalDate()
            val eDate = Instant.ofEpochMilli(endMs).atZone(ZoneOffset.UTC).toLocalDate().minusDays(1)
            val allDaySuffix = DemoModeHelper.str(context, R.string.cal_chg_all_day_suffix)
            if (eDate.isAfter(sDate)) {
                "${sDate.format(FMT_DATE)} – ${eDate.format(FMT_DATE)} $allDaySuffix"
            } else {
                "${sDate.format(FMT_DATE)} $allDaySuffix"
            }
        } else {
            val zone = ZoneId.systemDefault()
            val sDt = Instant.ofEpochMilli(startMs).atZone(zone).toLocalDateTime()
            val eDt = Instant.ofEpochMilli(endMs).atZone(zone).toLocalDateTime()
            if (sDt.toLocalDate() == eDt.toLocalDate()) {
                DemoModeHelper.str(context, R.string.cal_chg_range_same_day, sDt.format(FMT_DATE), sDt.format(FMT_TIME), eDt.format(FMT_TIME))
            } else {
                DemoModeHelper.str(context, R.string.cal_chg_range_multi_day, sDt.format(FMT_DATE), sDt.format(FMT_TIME), eDt.format(FMT_DATE), eDt.format(FMT_TIME))
            }
        }
    }

    private fun extractUserNote(desc: String): String {
        return desc.substringBefore(CalendarSyncHelper.EVENT_DESCRIPTION_TAG).trim()
    }

    fun buildModificationDiffLines(context: Context, item: CalendarChangeItem): List<String> {
        if (item.type != ChangeType.MODIFIED) return emptyList()
        val diffs = mutableListOf<String>()
        val emptyLabel = DemoModeHelper.str(context, R.string.cal_chg_empty)

        val oldTitle = item.prevTitle?.trim()
        if (!oldTitle.isNullOrEmpty() && oldTitle != item.title.trim()) {
            val lbl = DemoModeHelper.str(context, R.string.cal_chg_lbl_title)
            diffs.add("$lbl: $oldTitle → ${item.title}")
        }

        val prevStart = item.prevStartMs
        val prevEnd = item.prevEndMs
        if (prevStart != null && prevEnd != null &&
            (prevStart != item.startMs || prevEnd != item.endMs || item.prevIsAllDay != item.isAllDay)
        ) {
            if (!item.prevIsAllDay && !item.isAllDay) {
                val zone = ZoneId.systemDefault()
                val oldStartDt = Instant.ofEpochMilli(prevStart).atZone(zone).toLocalDateTime()
                val oldEndDt = Instant.ofEpochMilli(prevEnd).atZone(zone).toLocalDateTime()
                val newStartDt = Instant.ofEpochMilli(item.startMs).atZone(zone).toLocalDateTime()
                val newEndDt = Instant.ofEpochMilli(item.endMs).atZone(zone).toLocalDateTime()

                val startDeltaMins = abs(Duration.between(oldStartDt, newStartDt).toMinutes())
                val endDeltaMins = abs(Duration.between(oldEndDt, newEndDt).toMinutes())
                val titleChanged = !oldTitle.isNullOrEmpty() && oldTitle != item.title.trim()
                val locChanged = item.prevLocation != null && item.prevLocation.trim() != item.location.trim()
                if (startDeltaMins <= 2L && endDeltaMins <= 2L && !titleChanged && !locChanged) {
                    return emptyList()
                }

                if (oldStartDt.toLocalDate() == newStartDt.toLocalDate() &&
                    oldEndDt.toLocalDate() == newEndDt.toLocalDate()
                ) {
                    diffs.add(
                        DemoModeHelper.str(
                            context,
                            R.string.cal_chg_diff_time,
                            newStartDt.format(FMT_DATE),
                            oldStartDt.format(FMT_TIME),
                            oldEndDt.format(FMT_TIME),
                            newStartDt.format(FMT_TIME),
                            newEndDt.format(FMT_TIME)
                        )
                    )
                } else {
                    val oldFull = formatRange(context, prevStart, prevEnd, false)
                    val newFull = formatRange(context, item.startMs, item.endMs, false)
                    val lbl = DemoModeHelper.str(context, R.string.cal_chg_lbl_schedule)
                    diffs.add("$lbl: $oldFull → $newFull")
                }
            } else {
                val oldFull = formatRange(context, prevStart, prevEnd, item.prevIsAllDay)
                val newFull = formatRange(context, item.startMs, item.endMs, item.isAllDay)
                val lbl = DemoModeHelper.str(context, R.string.cal_chg_lbl_schedule)
                diffs.add("$lbl: $oldFull → $newFull")
            }
        }

        val oldLoc = item.prevLocation?.trim()
        val newLoc = item.location.trim()
        if (oldLoc != null && oldLoc != newLoc) {
            val fromStr = oldLoc.ifEmpty { emptyLabel }
            val toStr = newLoc.ifEmpty { emptyLabel }
            val lbl = DemoModeHelper.str(context, R.string.cal_chg_lbl_location)
            diffs.add("$lbl: $fromStr → $toStr")
        }

        val prevDescRaw = item.prevDescription
        if (prevDescRaw != null) {
            val oldNote = extractUserNote(prevDescRaw)
            val newNote = extractUserNote(item.description)
            if (oldNote != newNote) {
                val fromStr = oldNote.ifEmpty { emptyLabel }
                val toStr = newNote.ifEmpty { emptyLabel }
                val lbl = DemoModeHelper.str(context, R.string.cal_chg_lbl_details)
                diffs.add("$lbl: $fromStr → $toStr")
            }
        }

        return diffs
    }

    fun formatNotificationLine(context: Context, item: CalendarChangeItem): String {
        val whenStr = formatRange(context, item.startMs, item.endMs, item.isAllDay)
        return when (item.type) {
            ChangeType.ADDED -> "+ ${item.title} ($whenStr)"
            ChangeType.REMOVED -> "- ${item.title} ($whenStr)"
            ChangeType.MODIFIED -> {
                val diffs = buildModificationDiffLines(context, item)
                if (diffs.isNotEmpty()) {
                    "~ ${item.title}: ${diffs.joinToString("; ")}"
                } else {
                    "~ ${item.title} ($whenStr)"
                }
            }
        }
    }

    fun formatChangeDisplay(context: Context, item: CalendarChangeItem): String {
        val tag = when (item.type) {
            ChangeType.ADDED -> DemoModeHelper.str(context, R.string.cal_chg_tag_added)
            ChangeType.MODIFIED -> DemoModeHelper.str(context, R.string.cal_chg_tag_modified)
            ChangeType.REMOVED -> DemoModeHelper.str(context, R.string.cal_chg_tag_removed)
        }
        val whenStr = formatRange(context, item.startMs, item.endMs, item.isAllDay)
        if (item.type == ChangeType.MODIFIED) {
            val diffs = buildModificationDiffLines(context, item)
            if (diffs.isNotEmpty()) {
                return "$tag ${item.title}\\n$whenStr\\n${diffs.joinToString("\\n")}"
            }
        }"""

    if "fun formatSummary(context: Context," not in text and old_formatters in text:
        text = text.replace(old_formatters, new_formatters, 1)

    for a, b in [
        (
            'if (en) "Summary: ${formatSummary(changes, true)}" else "Yhteenveto: ${formatSummary(changes, false)}"',
            "DemoModeHelper.str(context, R.string.cal_chg_summary_line, formatSummary(context, changes))",
        ),
        (
            'val bodyLines = formatChangeDisplay(item, en).substringAfter("] ").trim()',
            'val bodyLines = formatChangeDisplay(context, item).substringAfter("] ").trim()',
        ),
        (
            'if (en) "Change reverted: ${item.title}" else "Muutos peruttu: ${item.title}",',
            "DemoModeHelper.str(appCtx, R.string.cal_chg_reverted_single, item.title),",
        ),
        (
            'text = if (en) "Revert all (${changes.size})" else "Peru kaikki (${changes.size})"',
            "text = DemoModeHelper.str(context, R.string.cal_chg_revert_all_btn, changes.size)",
        ),
        (
            'if (en) "Reverted $reverted calendar changes" else "Peruttu $reverted kalenterimuutosta",',
            "DemoModeHelper.str(context.applicationContext, R.string.cal_chg_reverted_count, reverted),",
        ),
    ]:
        if a in text:
            text = text.replace(a, b, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] CalendarChangeTracker.kt")
        return True
    print("  [OK - jo sovellettu] CalendarChangeTracker.kt")
    return False


# ==============================================================================
# 7. Kaikki muut tiedostot tarkkojen korvausten taulukolla
# ==============================================================================

FILE_REPLACEMENTS: list[tuple[str, list[tuple[str, str]]]] = [
    (
        "ShiftRequestsHelper.kt",
        [
            (
                """    fun resolveStatusLabel(item: PersonRequestItem?, en: Boolean): String {
        if (item == null) return ""
        val raw = item.statusDescription.toString().trim()
        if (raw.isNotEmpty() && raw != "null") return raw
        return when (item.statusCode) {
            50 -> if (en) "Approved" else "Hyväksytty"
            40 -> if (en) "Partially approved" else "Osittain hyväksytty"
            80 -> if (en) "Rejected" else "Hylätty"
            10 -> if (en) "Pending" else "Odottaa käsittelyä"
            else -> ""
        }
    }""",
                """    fun resolveStatusLabel(context: Context, item: PersonRequestItem?): String {
        if (item == null) return ""
        val raw = item.statusDescription.toString().trim()
        if (raw.isNotEmpty() && raw != "null") return raw
        return when (item.statusCode) {
            50 -> DemoModeHelper.str(context, R.string.req_status_approved)
            40 -> DemoModeHelper.str(context, R.string.req_status_partial)
            80 -> DemoModeHelper.str(context, R.string.req_status_rejected)
            10 -> DemoModeHelper.str(context, R.string.req_status_pending)
            else -> ""
        }
    }""",
            ),
        ],
    ),
    (
        "NumeronRequestsApi.kt",
        [
            (
                'return@withContext RequestSubmitResult.Failed(if (en) "Session expired" else "Istunto vanhentunut")',
                "return@withContext RequestSubmitResult.Failed(DemoModeHelper.str(context, R.string.req_err_session_expired))",
            ),
            (
                'return@withContext RequestSubmitResult.Failed(if (en) "Network error" else "Verkkovirhe")',
                "return@withContext RequestSubmitResult.Failed(DemoModeHelper.str(context, R.string.req_err_network))",
            ),
            (
                '.ifEmpty { if (en) "Could not save request. Check dates and type." else "Toivetta ei voitu tallentaa. Tarkista päivät ja toivetyyppi." }',
                ".ifEmpty { DemoModeHelper.str(context, R.string.req_err_save_check) }",
            ),
            (
                'RequestSubmitResult.Failed(if (en) "Server error (${resp.statusCode})" else "Palvelinvirhe (${resp.statusCode})")',
                "RequestSubmitResult.Failed(DemoModeHelper.str(context, R.string.req_err_server_code, resp.statusCode))",
            ),
            (
                "val statusDesc = rawDesc.ifEmpty { fallbackStatusLabel(statusCode, en) }",
                "val statusDesc = rawDesc.ifEmpty { fallbackStatusLabel(context, statusCode) }",
            ),
            (
                """    private fun fallbackStatusLabel(statusId: Int, en: Boolean): String = when (statusId) {
        10 -> if (en) "Pending" else "Odottaa käsittelyä"
        40 -> if (en) "Partially approved" else "Osittain hyväksytty"
        50 -> if (en) "Approved" else "Hyväksytty"
        80 -> if (en) "Rejected" else "Hylätty"
        else -> ""
    }""",
                """    private fun fallbackStatusLabel(context: Context, statusId: Int): String = when (statusId) {
        10 -> DemoModeHelper.str(context, R.string.req_status_pending)
        40 -> DemoModeHelper.str(context, R.string.req_status_partial)
        50 -> DemoModeHelper.str(context, R.string.req_status_approved)
        80 -> DemoModeHelper.str(context, R.string.req_status_rejected)
        else -> ""
    }""",
            ),
        ],
    ),
    (
        "NumeronApiClient.kt",
        [
            (
                'if (en) "Security token missing" else "Turvatunniste puuttuu",',
                "DemoModeHelper.str(context, R.string.stamp_err_token_missing),",
            ),
            (
                'if (en) "Stamp validation failed" else "Leimauksen tarkistus epäonnistui",',
                "DemoModeHelper.str(context, R.string.stamp_err_validate_failed),",
            ),
            (
                '.ifEmpty { if (en) "Stamping is not allowed right now." else "Leimaus ei ole juuri nyt sallittu." }',
                ".ifEmpty { DemoModeHelper.str(context, R.string.stamp_err_not_allowed) }",
            ),
            (
                """            val dirLabel = if (en) {
                if (eventType == "IN") "In" else "Out"
            } else {
                if (eventType == "IN") "Sisään" else "Ulos"
            }
            onStatusUpdate?.invoke(if (en) "Sending stamp ($dirLabel)…" else "Lähetetään leimaus ($dirLabel)…")""",
                """            val dirLabel = DemoModeHelper.str(context, if (eventType == "IN") R.string.stamp_dir_in else R.string.stamp_dir_out)
            onStatusUpdate?.invoke(DemoModeHelper.str(context, R.string.stamp_status_sending, dirLabel))""",
            ),
            (
                'if (en) "Could not save stamp" else "Leimauksen tallennus epäonnistui",',
                "DemoModeHelper.str(context, R.string.stamp_err_save_failed),",
            ),
            (
                'if (en) "Could not confirm stamp automatically" else "Leimausta ei voitu vahvistaa automaattisesti",',
                "DemoModeHelper.str(context, R.string.stamp_err_confirm_auto),",
            ),
            (
                'onStatusUpdate?.invoke(if (en) "Refreshing session…" else "Uusitaan istuntoa…")',
                "onStatusUpdate?.invoke(DemoModeHelper.str(context, R.string.stamp_status_refreshing_session))",
            ),
            (
                'if (en) "Session expired – please try again" else "Istunto vanhentunut – kokeile uudelleen",',
                "DemoModeHelper.str(context, R.string.stamp_err_session_retry),",
            ),
        ],
    ),
    (
        "MainActivity.kt",
        [
            (
                'if (DemoModeHelper.isEnglish(this)) "Refreshing stamping state…" else "Päivitetään leimaustilaa…",',
                "DemoModeHelper.str(this, R.string.toast_refreshing_stamp),",
            ),
            (
                'if (DemoModeHelper.isEnglish(this)) "Refreshing requests…" else "Päivitetään toiveita…",',
                "DemoModeHelper.str(this, R.string.toast_refreshing_requests),",
            ),
            (
                'if (DemoModeHelper.isEnglish(this)) "Jumped to current month" else "Siirrytty kuluvaan kuukauteen",',
                "DemoModeHelper.str(this, R.string.toast_jumped_current_month),",
            ),
            (
                'if (en) "Shifts fetched ($shiftCount), but no calendar is selected" else "Vuorot haettu ($shiftCount kpl), mutta kalenteria ei ole valittu"',
                "DemoModeHelper.str(this@MainActivity, R.string.sync_no_cal_selected, shiftCount)",
            ),
            (
                "val summary = CalendarChangeTracker.formatSummary(changes, en)",
                "val summary = CalendarChangeTracker.formatSummary(this, changes)",
            ),
            (
                'if (en) "Calendar changes: $summary" else "Kalenterimuutokset: $summary"',
                "DemoModeHelper.str(this@MainActivity, R.string.sync_demo_changes, summary)",
            ),
            (
                'if (en) "Calendar updated: $summary" else "Kalenteria päivitetty: $summary"',
                "DemoModeHelper.str(this@MainActivity, R.string.sync_cal_updated_summary, summary)",
            ),
            (
                'isDemo -> if (en) "Demo shifts and reminders updated ($shiftCount shifts)" else "Demovuorot ja muistutukset päivitetty ($shiftCount vuoroa)"',
                "isDemo -> DemoModeHelper.str(this@MainActivity, R.string.sync_demo_shifts_updated, shiftCount)",
            ),
            (
                'syncCalendar -> if (en) "Calendar is up to date ($shiftCount shifts)" else "Kalenteri on ajan tasalla ($shiftCount vuoroa)"',
                "syncCalendar -> DemoModeHelper.str(this@MainActivity, R.string.sync_cal_up_to_date, shiftCount)",
            ),
            (
                'else -> if (en) "Shifts and reminders updated ($shiftCount shifts)" else "Työvuorot ja muistutukset päivitetty ($shiftCount vuoroa)"',
                "else -> DemoModeHelper.str(this@MainActivity, R.string.sync_shifts_updated, shiftCount)",
            ),
            (
                """                val dir = if (en) (if (isEnding) "Out" else "In") else (if (isEnding) "Ulos" else "Sisään")
                val msg = if (en) "Test notification ($dir): No real stamp was performed" else "Testi-ilmoitus ($dir): Oikeaa leimausta ei suoritettu\"""",
                """                val dir = DemoModeHelper.str(this, if (isEnding) R.string.stamp_dir_out else R.string.stamp_dir_in)
                val msg = DemoModeHelper.str(this, R.string.test_notif_no_real_stamp, dir)""",
            ),
            (
                'val autoMsg = if (DemoModeHelper.isEnglish(this)) "Performing automatic stamp..." else "Suoritetaan automaattinen leimaus..."',
                "val autoMsg = DemoModeHelper.str(this, R.string.auto_stamp_in_progress)",
            ),
        ],
    ),
    (
        "NativeBulletinsSheet.kt",
        [
            (
                'headerTv.text = if (en) "BULLETINS (${visible.size})" else "TIEDOTTEET (${visible.size})"',
                "headerTv.text = DemoModeHelper.str(context, R.string.bulletins_header_count, visible.size)",
            ),
        ],
    ),
    (
        "NativeRequestsView.kt",
        [
            (
                """        val countPart = if (en) {
            if (count == 1) "1 request" else "$count requests"
        } else {
            if (count == 1) "1 toive" else "$count toivetta"
        }""",
                """        val countPart = if (count == 1) {
            DemoModeHelper.str(context, R.string.req_count_one)
        } else {
            DemoModeHelper.str(context, R.string.req_count_many, count)
        }""",
            ),
            (
                "val dow = (if (en) ShiftDomainUtils.EN_WEEKDAYS else ShiftDomainUtils.FI_WEEKDAYS)[date.dayOfWeek.value - 1]",
                "val dow = ShiftDomainUtils.getWeekdaysShort(context)[date.dayOfWeek.value - 1]",
            ),
        ],
    ),
    (
        "PeriodBalanceManager.kt",
        [
            (
                """    fun formatSignedHours(diffMinutes: Int, en: Boolean): String {
        val sep = if (en) "." else ","
        if (diffMinutes == 0) return "±0${sep}0 h"
        val sign = if (diffMinutes > 0) "+" else "−"
        val absMin = abs(diffMinutes)
        if (absMin < 60 && absMin % 6 != 0) {
            return if (en) "${sign}${absMin}m" else "${sign}${absMin} min"
        }
        val hoursStr = String.format(Locale.US, "%.1f", absMin / 60.0).replace(".", sep)
        return "$sign$hoursStr h"
    }

    fun formatSignedExact(diffMinutes: Int, en: Boolean): String {
        if (diffMinutes == 0) return if (en) "±0m" else "±0 min"
        val sign = if (diffMinutes > 0) "+" else "−"
        val absMin = abs(diffMinutes)
        val h = absMin / 60
        val m = absMin % 60
        return when {
            h > 0 && m > 0 -> if (en) "${sign}${h}h ${m}m" else "${sign}${h} h ${m} min"
            h > 0 -> if (en) "${sign}${h}h" else "${sign}${h} h"
            else -> if (en) "${sign}${m}m" else "${sign}${m} min"
        }
    }""",
                """    fun formatSignedHours(context: Context, diffMinutes: Int): String {
        val en = DemoModeHelper.isEnglish(context)
        val sep = if (en) "." else ","
        if (diffMinutes == 0) return "±0${sep}0 h"
        val sign = if (diffMinutes > 0) "+" else "−"
        val absMin = abs(diffMinutes)
        if (absMin < 60 && absMin % 6 != 0) {
            return DemoModeHelper.str(context, R.string.dur_signed_m, sign, absMin)
        }
        val hoursStr = String.format(Locale.US, "%.1f", absMin / 60.0).replace(".", sep)
        return "$sign$hoursStr h"
    }

    fun formatSignedExact(context: Context, diffMinutes: Int): String {
        if (diffMinutes == 0) return DemoModeHelper.str(context, R.string.dur_signed_zero)
        val sign = if (diffMinutes > 0) "+" else "−"
        val absMin = abs(diffMinutes)
        val h = absMin / 60
        val m = absMin % 60
        return when {
            h > 0 && m > 0 -> DemoModeHelper.str(context, R.string.dur_signed_hm, sign, h, m)
            h > 0 -> DemoModeHelper.str(context, R.string.dur_signed_h, sign, h)
            else -> DemoModeHelper.str(context, R.string.dur_signed_m, sign, m)
        }
    }""",
            ),
        ],
    ),
    (
        "ShiftAllowanceHelper.kt",
        [
            (
                """    fun formatMinutesAsHoursAndMins(minutes: Int, en: Boolean): String {
        val safeMin = minutes.coerceAtLeast(0)
        val h = safeMin / 60
        val m = safeMin % 60
        if (m == 0) return "$h h"
        val dec = String.format(Locale.US, "%.1f", safeMin / 60.0).replace(".", if (en) "." else ",")
        return if (en) "${h}h ${m}m ($dec h)" else "$h h $m min ($dec h)"
    }""",
                """    fun formatMinutesAsHoursAndMins(context: android.content.Context, minutes: Int): String {
        val en = DemoModeHelper.isEnglish(context)
        val safeMin = minutes.coerceAtLeast(0)
        val h = safeMin / 60
        val m = safeMin % 60
        if (m == 0) return DemoModeHelper.str(context, R.string.dur_h, h)
        val dec = String.format(Locale.US, "%.1f", safeMin / 60.0).replace(".", if (en) "." else ",")
        return DemoModeHelper.str(context, R.string.dur_hm_dec, h, m, dec)
    }""",
            ),
        ],
    ),
    (
        "ShiftSummaryCardsHelper.kt",
        [
            (
                "text = ShiftAllowanceHelper.formatMinutesAsHoursAndMins(mins, en)",
                "text = ShiftAllowanceHelper.formatMinutesAsHoursAndMins(context, mins)",
            ),
            (
                "val dstDeltaStr = PeriodBalanceManager.formatSignedExact(summary.dstAdjustmentMinutes, en)",
                "val dstDeltaStr = PeriodBalanceManager.formatSignedExact(context, summary.dstAdjustmentMinutes)",
            ),
            (
                """                    text = if (en) {
                        "DST change included: $dstDeltaStr ($dstSeasonLabel)"
                    } else {
                        "Kellojen siirto huomioitu: $dstDeltaStr ($dstSeasonLabel)"
                    }""",
                "                    text = DemoModeHelper.str(context, R.string.dst_change_included, dstDeltaStr, dstSeasonLabel)",
            ),
            (
                "val statusStr = ShiftRequestsHelper.resolveStatusLabel(item, en)",
                "val statusStr = ShiftRequestsHelper.resolveStatusLabel(context, item)",
            ),
            (
                'val word = if (en) (if (summary.shiftCount == 1) "shift" else "shifts") else (if (summary.shiftCount == 1) "vuoro" else "vuoroa")',
                "val word = DemoModeHelper.str(context, if (summary.shiftCount == 1) R.string.shift_word_one else R.string.shift_word_many)",
            ),
        ],
    ),
    (
        "NativeShiftsView.kt",
        [
            (
                """        private val FI_MONTHS = arrayOf(
            "Tammikuu", "Helmikuu", "Maaliskuu", "Huhtikuu", "Toukokuu", "Kesäkuu",
            "Heinäkuu", "Elokuu", "Syyskuu", "Lokakuu", "Marraskuu", "Joulukuu"
        )
        private val EN_MONTHS = arrayOf(
            "January", "February", "March", "April", "May", "June",
            "July", "August", "September", "October", "November", "December"
        )
        internal val FI_SHORT_MONTHS = arrayOf(
            "Tammi", "Helmi", "Maalis", "Huhti", "Touko", "Kesä",
            "Heinä", "Elo", "Syys", "Loka", "Marras", "Joulu"
        )
        internal val EN_SHORT_MONTHS = arrayOf(
            "Jan", "Feb", "Mar", "Apr", "May", "Jun",
            "Jul", "Aug", "Sep", "Oct", "Nov", "Dec"
        )
        internal val FI_WEEKDAYS get() = ShiftDomainUtils.FI_WEEKDAYS
        internal val EN_WEEKDAYS get() = ShiftDomainUtils.EN_WEEKDAYS""",
                """        internal fun getMonthsFull(context: Context): Array<String> =
            DemoModeHelper.strArray(context, R.array.months_full)
        internal fun getMonthsShort(context: Context): Array<String> =
            DemoModeHelper.strArray(context, R.array.months_short)
        internal fun getWeekdaysShort(context: Context): Array<String> =
            ShiftDomainUtils.getWeekdaysShort(context)""",
            ),
            (
                "val mName = (if (en) EN_MONTHS else FI_MONTHS)[displayedMonth.monthValue - 1]",
                "val mName = getMonthsFull(context)[displayedMonth.monthValue - 1]",
            ),
            (
                "val monthName = (if (en) EN_MONTHS else FI_MONTHS)[displayedMonth.monthValue - 1]",
                "val monthName = getMonthsFull(context)[displayedMonth.monthValue - 1]",
            ),
            (
                "val sum = CalendarChangeTracker.formatSummary(detected, en)",
                "val sum = CalendarChangeTracker.formatSummary(context, detected)",
            ),
            (
                'if (en) "Calendar updated: $sum" else "Kalenteria päivitetty: $sum",',
                "DemoModeHelper.str(context, R.string.sync_cal_updated_summary, sum),",
            ),
            (
                """    internal fun formatShiftBreakdown(morning: Int, evening: Int, night: Int, en: Boolean): String {
        val parts = mutableListOf<String>()
        if (morning > 0) parts.add(if (en) "$morning morn" else "$morning aamu")
        if (evening > 0) parts.add(if (en) "$evening eve" else "$evening ilta")
        if (night > 0) parts.add(if (en) "$night night" else "$night yö")
        return parts.joinToString(" / ")
    }""",
                """    internal fun formatShiftBreakdown(morning: Int, evening: Int, night: Int, @Suppress("UNUSED_PARAMETER") en: Boolean = false): String {
        val parts = mutableListOf<String>()
        if (morning > 0) parts.add(DemoModeHelper.str(context, R.string.breakdown_morn, morning))
        if (evening > 0) parts.add(DemoModeHelper.str(context, R.string.breakdown_eve, evening))
        if (night > 0) parts.add(DemoModeHelper.str(context, R.string.breakdown_night, night))
        return parts.joinToString(" / ")
    }""",
            ),
            (
                "val monthName = (if (en) EN_MONTHS else FI_MONTHS)[ym.monthValue - 1]",
                "val monthName = getMonthsFull(context)[ym.monthValue - 1]",
            ),
        ],
    ),
    (
        "NativeShiftsDialogs.kt",
        [
            (
                """    val cardTitleText = if (en) {
        "List ${pNum.number}/${pNum.year} ($fullRange)"
    } else {
        "Lista ${pNum.number}/${pNum.year} ($fullRange)"
    }""",
                "    val cardTitleText = DemoModeHelper.str(context, R.string.list_period_header, pNum.number, pNum.year, fullRange)",
            ),
            (
                """        val word = if (en) {
            if (stats.shiftCount == 1) "shift" else "shifts"
        } else {
            if (stats.shiftCount == 1) "vuoro" else "vuoroa"
        }""",
                "        val word = DemoModeHelper.str(context, if (stats.shiftCount == 1) R.string.shift_word_one else R.string.shift_word_many)",
            ),
            (
                """            val dlText = if (daysLeft == 0L) {
                if (en) "Request deadline: today ($dlDateStr)"
                else "Toiveiden jättöaika: tänään ($dlDateStr)"
            } else {
                if (en) "Request deadline: $dlDateStr ($daysLeft d left)"
                else "Toiveiden jättöaika: $dlDateStr mennessä ($daysLeft pv jäljellä)"
            }""",
                """            val dlText = if (daysLeft == 0L) {
                DemoModeHelper.str(context, R.string.req_deadline_today, dlDateStr)
            } else {
                DemoModeHelper.str(context, R.string.req_deadline_days_left, dlDateStr, daysLeft)
            }""",
            ),
            (
                "val diffExact = PeriodBalanceManager.formatSignedExact(periodBalance.diffMinutes, en)",
                "val diffExact = PeriodBalanceManager.formatSignedExact(context, periodBalance.diffMinutes)",
            ),
            (
                'text = (if (en) "Period balance: $diffExact" else "Jakson saldo: $diffExact") + frozenTag',
                "text = DemoModeHelper.str(context, R.string.period_balance_title, diffExact) + frozenTag",
            ),
            (
                """                if (en) " (incl. ${periodBalance.creditedSickDays} sick leave credited: $sickH h)"
                else " (sis. ${periodBalance.creditedSickDays} hyvitetty SL: $sickH h)\"""",
                "                DemoModeHelper.str(context, R.string.period_balance_sick_note, periodBalance.creditedSickDays, sickH)",
            ),
            (
                """                    text = if (en) {
                        "Published plan: $planH h  •  Credited total: $effH h$sickNote"
                    } else {
                        "Julkaistu lista: $planH h  •  Hyväksiluettu: $effH h$sickNote"
                    }""",
                "                    text = DemoModeHelper.str(context, R.string.period_balance_detail, planH, effH, sickNote)",
            ),
            (
                """internal fun formatShiftDurationExact(minutes: Int, en: Boolean): String {
    val safe = minutes.coerceAtLeast(0)
    val h = safe / 60
    val m = safe % 60
    return when {
        h > 0 && m > 0 -> if (en) "${h}h ${m}m" else "$h h $m min"
        h > 0 -> if (en) "${h}h" else "$h h"
        else -> if (en) "${m}m" else "$m min"
    }
}""",
                """internal fun formatShiftDurationExact(context: android.content.Context, minutes: Int): String {
    val safe = minutes.coerceAtLeast(0)
    val h = safe / 60
    val m = safe % 60
    return when {
        h > 0 && m > 0 -> DemoModeHelper.str(context, R.string.dur_hm, h, m)
        h > 0 -> DemoModeHelper.str(context, R.string.dur_h, h)
        else -> DemoModeHelper.str(context, R.string.dur_m, m)
    }
}""",
            ),
            (
                "val shortNames = if (en) EN_SHORT_MONTHS else FI_SHORT_MONTHS",
                "val shortNames = NativeShiftsView.getMonthsShort(context)",
            ),
        ],
    ),
    (
        "NativeShiftsGridRenderer.kt",
        [
            (
                """    val dayHeaders = if (en) {
        arrayOf("Wk", "Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun")
    } else {
        arrayOf("Vko", "Ma", "Ti", "Ke", "To", "Pe", "La", "Su")
    }""",
                "    val dayHeaders = arrayOf(DemoModeHelper.str(context, R.string.cal_wk_header)) + ShiftDomainUtils.getWeekdaysShort(context)",
            ),
            (
                """            val listHeaderText = if (en) {
                "List ${pNum.number}/${pNum.year} ($shortRange)"
            } else {
                "Lista ${pNum.number}/${pNum.year} ($shortRange)"
            }""",
                "            val listHeaderText = DemoModeHelper.str(context, R.string.list_period_header, pNum.number, pNum.year, shortRange)",
            ),
            (
                'val dlLabel = if (en) "Requests by $dlShort" else "Toiveet $dlShort asti"',
                "val dlLabel = DemoModeHelper.str(context, R.string.req_deadline_by_short, dlShort)",
            ),
            (
                'if (en) " • ${periodBalance.creditedSickDays} SL credited" else " • ${periodBalance.creditedSickDays} SL hyvitetty"',
                "DemoModeHelper.str(context, R.string.grid_sick_credited_tag, periodBalance.creditedSickDays)",
            ),
            (
                'text = (if (en) "Plan $planH h" else "Alkup. $planH h") + sickTag',
                "text = DemoModeHelper.str(context, R.string.grid_plan_hours, planH) + sickTag",
            ),
            (
                "val signedStr = PeriodBalanceManager.formatSignedHours(periodBalance.diffMinutes, en)",
                "val signedStr = PeriodBalanceManager.formatSignedHours(context, periodBalance.diffMinutes)",
            ),
            (
                'text = if (en) "Bal $signedStr" else "Saldo $signedStr"',
                "text = DemoModeHelper.str(context, R.string.grid_balance_short, signedStr)",
            ),
            (
                "val holidayName = if (showHolidays) FinnishHolidays.getHolidayName(date, en) else null",
                "val holidayName = if (showHolidays) FinnishHolidays.getHolidayName(context, date) else null",
            ),
            (
                """        val shiftWord = if (en) {
            if (shiftCount == 1) "shift" else "shifts"
        } else {
            if (shiftCount == 1) "vuoro" else "vuoroa"
        }""",
                "        val shiftWord = DemoModeHelper.str(context, if (shiftCount == 1) R.string.shift_word_one else R.string.shift_word_many)",
            ),
        ],
    ),
    (
        "NativeShiftsSearchSheet.kt",
        [
            (
                """                        val sub = if (absNote.isNotEmpty()) {
                            (if (en) "Wk $wk • $absNote" else "Vko $wk • $absNote")
                        } else {
                            if (en) "Wk $wk • Sat & Sun off" else "Vko $wk • La & Su vapaana"
                        }""",
                """                        val sub = if (absNote.isNotEmpty()) {
                            DemoModeHelper.str(context, R.string.search_wk_note, wk, absNote)
                        } else {
                            DemoModeHelper.str(context, R.string.search_wk_free_weekend, wk)
                        }""",
            ),
            (
                "val dowStart = (if (en) EN_WEEKDAYS else FI_WEEKDAYS)[sDate.dayOfWeek.value - 1]",
                "val dowStart = ShiftDomainUtils.getWeekdaysShort(context)[sDate.dayOfWeek.value - 1]",
            ),
            (
                "val dowEnd = (if (en) EN_WEEKDAYS else FI_WEEKDAYS)[eDate.dayOfWeek.value - 1]",
                "val dowEnd = ShiftDomainUtils.getWeekdaysShort(context)[eDate.dayOfWeek.value - 1]",
            ),
            (
                "val dow = (if (en) EN_WEEKDAYS else FI_WEEKDAYS)[d.dayOfWeek.value - 1]",
                "val dow = ShiftDomainUtils.getWeekdaysShort(context)[d.dayOfWeek.value - 1]",
            ),
        ],
    ),
    (
        "NativeShiftsWeekListSheet.kt",
        [
            (
                "val dow = (if (en) EN_WEEKDAYS else FI_WEEKDAYS)[entry.date.dayOfWeek.value - 1]",
                "val dow = ShiftDomainUtils.getWeekdaysShort(context)[entry.date.dayOfWeek.value - 1]",
            ),
            (
                "val holiday = if (showHolidays) FinnishHolidays.getHolidayName(entry.date, en) else null",
                "val holiday = if (showHolidays) FinnishHolidays.getHolidayName(context, entry.date) else null",
            ),
            (
                """                            if (en) "New request (${entry.date.format(FMT_DATE_PADDED)})"
                            else "Uusi toive (${entry.date.format(FMT_DATE_PADDED)})\"""" ,
                "                            DemoModeHelper.str(context, R.string.req_new_for_date, entry.date.format(FMT_DATE_PADDED))",
            ),
            (
                """                val durStr = if (en) {
                    if (rm > 0L) "${rh}h ${rm}m" else "${rh}h"
                } else {
                    if (rm > 0L) "$rh h $rm min" else "$rh h"
                }""",
                """                val durStr = if (rm > 0L) {
                    DemoModeHelper.str(context, R.string.dur_hm, rh, rm)
                } else {
                    DemoModeHelper.str(context, R.string.dur_h, rh)
                }""",
            ),
            (
                """                        text = if (en) {
                            "Short rest: $durStr since previous shift"
                        } else {
                            "Lyhyt lepoaika: $durStr edellisestä vuorosta"
                        }""",
                "                        text = DemoModeHelper.str(context, R.string.short_rest_banner, durStr)",
            ),
            (
                """                        text = if (en) {
                            "Credited sick leave:$timesPart ($credH h) — no negative balance"
                        } else {
                            "Hyvitetty sairausloma:$timesPart ($credH h) — ei kerrytä miinussaldoa"
                        }""",
                "                        text = DemoModeHelper.str(context, R.string.credited_sick_banner, timesPart, credH)",
            ),
            (
                "val diffStr = PeriodBalanceManager.formatSignedExact(diffMin, en)",
                "val diffStr = PeriodBalanceManager.formatSignedExact(context, diffMin)",
            ),
            (
                "val plannedDur = formatShiftDurationExact(entryDayBalance.plannedMinutes, en)",
                "val plannedDur = formatShiftDurationExact(context, entryDayBalance.plannedMinutes)",
            ),
            (
                "val actualDur = formatShiftDurationExact(entryDayBalance.actualMinutes, en)",
                "val actualDur = formatShiftDurationExact(context, entryDayBalance.actualMinutes)",
            ),
            (
                """                        text = if (en) {
                            "Planned: ${entryDayBalance.plannedStartText}–${entryDayBalance.plannedEndText} ($plannedDur)"
                        } else {
                            "Suunniteltu: ${entryDayBalance.plannedStartText}–${entryDayBalance.plannedEndText} ($plannedDur)"
                        }""",
                "                        text = DemoModeHelper.str(context, R.string.week_planned_line, entryDayBalance.plannedStartText, entryDayBalance.plannedEndText, plannedDur)",
            ),
            (
                """                        text = if (en) {
                            "Actual: ${entry.shifts.first().startText}–${entry.shifts.last().endText} ($actualDur) • $diffStr"
                        } else {
                            "Toteutunut: ${entry.shifts.first().startText}–${entry.shifts.last().endText} ($actualDur) • $diffStr"
                        }""",
                "                        text = DemoModeHelper.str(context, R.string.week_actual_line, entry.shifts.first().startText, entry.shifts.last().endText, actualDur, diffStr)",
            ),
            (
                "val relDow = (if (en) EN_WEEKDAYS else FI_WEEKDAYS)[relDate.dayOfWeek.value - 1]",
                "val relDow = ShiftDomainUtils.getWeekdaysShort(context)[relDate.dayOfWeek.value - 1]",
            ),
            (
                """                    DayShiftChangeKind.CHANGED -> if (en) {
                        "Changed from original: ${entryDayBalance.plannedStartText}–${entryDayBalance.plannedEndText}"
                    } else {
                        "Muuttunut alkuperäisestä: ${entryDayBalance.plannedStartText}–${entryDayBalance.plannedEndText}"
                    }""",
                "                    DayShiftChangeKind.CHANGED -> DemoModeHelper.str(context, R.string.week_changed_from_orig, entryDayBalance.plannedStartText, entryDayBalance.plannedEndText)",
            ),
            (
                """                        val base = if (en) {
                            "Original shift removed (${entryDayBalance.plannedStartText}–${entryDayBalance.plannedEndText})"
                        } else {
                            "Alkuperäinen vuoro poistunut (${entryDayBalance.plannedStartText}–${entryDayBalance.plannedEndText})"
                        }""",
                "                        val base = DemoModeHelper.str(context, R.string.week_orig_removed, entryDayBalance.plannedStartText, entryDayBalance.plannedEndText)",
            ),
            (
                "val statusText = ShiftRequestsHelper.resolveStatusLabel(matchedReq, en)",
                "val statusText = ShiftRequestsHelper.resolveStatusLabel(context, matchedReq)",
            ),
            (
                'val wkPrefix = if (en) "Wk $wkNum" else "Vk $wkNum"',
                "val wkPrefix = DemoModeHelper.str(context, R.string.week_prefix_short, wkNum)",
            ),
        ],
    ),
    (
        "NativeStampShiftLogic.kt",
        [
            (
                'if (en) "Remaining $dur • $pct%" else "Jäljellä $dur • $pct %"',
                "DemoModeHelper.str(context, R.string.stamp_remaining_pct, dur, pct)",
            ),
            (
                'if (en) "Overtime +$over" else "Ylitöillä +$over"',
                "DemoModeHelper.str(context, R.string.stamp_overtime_dur, over)",
            ),
            (
                """internal fun NativeStampView.formatDurationCompact(mins: Long, en: Boolean): String {
    val h = mins / 60L
    val m = mins % 60L
    return if (en) {
        if (h > 0L && m > 0L) "${h}h ${m}m" else if (h > 0L) "${h}h" else "${m}m"
    } else {
        if (h > 0L && m > 0L) "$h h $m min" else if (h > 0L) "$h h" else "$m min"
    }
}""",
                """internal fun NativeStampView.formatDurationCompact(mins: Long, @Suppress("UNUSED_PARAMETER") en: Boolean = false): String {
    val h = mins / 60L
    val m = mins % 60L
    return when {
        h > 0L && m > 0L -> DemoModeHelper.str(context, R.string.dur_hm, h, m)
        h > 0L -> DemoModeHelper.str(context, R.string.dur_h, h)
        else -> DemoModeHelper.str(context, R.string.dur_m, m)
    }
}""",
            ),
            (
                """            txtWorkingPill.text = if (en) {
                "Clocked in • $timeStr • $durStr"
            } else {
                "Töissä • sisään klo $timeStr • $durStr"
            }""",
                "            txtWorkingPill.text = DemoModeHelper.str(context, R.string.stamp_pill_clocked_in, timeStr, durStr)",
            ),
            (
                "val dow = (if (en) ShiftDomainUtils.EN_WEEKDAYS else ShiftDomainUtils.FI_WEEKDAYS)[nextFromShifts.start.dayOfWeek.value - 1]",
                "val dow = ShiftDomainUtils.getWeekdaysShort(context)[nextFromShifts.start.dayOfWeek.value - 1]",
            ),
            (
                """        return if (en) {
            "Next shift: $dow $datePart $timePart$locPart"
        } else {
            "Seuraava vuoro: $dow $datePart klo $timePart$locPart"
        }""",
                "        return DemoModeHelper.str(context, R.string.stamp_next_shift, dow, datePart, timePart, locPart)",
            ),
            (
                "val dow = (if (en) ShiftDomainUtils.EN_WEEKDAYS else ShiftDomainUtils.FI_WEEKDAYS)[d.dayOfWeek.value - 1]",
                "val dow = ShiftDomainUtils.getWeekdaysShort(context)[d.dayOfWeek.value - 1]",
            ),
            (
                """                        bestLabel = if (en) {
                            "Next shift: $dow $datePart $timePart$locPart"
                        } else {
                            "Seuraava vuoro: $dow $datePart klo $timePart$locPart"
                        }""",
                "                        bestLabel = DemoModeHelper.str(context, R.string.stamp_next_shift, dow, datePart, timePart, locPart)",
            ),
        ],
    ),
    (
        "NativeStampView.kt",
        [
            (
                'val dirLabel = if (en) (if (wantIn) "In" else "Out") else (if (wantIn) "Sisään" else "Ulos")',
                "val dirLabel = DemoModeHelper.str(context, if (wantIn) R.string.stamp_dir_in else R.string.stamp_dir_out)",
            ),
            (
                'if (en) "Demo mode: Clocked $dirLabel" else "Demotila: Leimattu ($dirLabel)",',
                "DemoModeHelper.str(context, R.string.stamp_demo_clocked, dirLabel),",
            ),
            (
                'if (en) "Demo mode: Already clocked $dirLabel" else "Demotila: Olet jo leimannut tilaan $dirLabel",',
                "DemoModeHelper.str(context, R.string.stamp_demo_already, dirLabel),",
            ),
            (
                'setControlsBusy(true, if (en) "Stamping ($dirLabel)…" else "Leimataan ($dirLabel)…")',
                "setControlsBusy(true, DemoModeHelper.str(context, R.string.stamp_status_stamping, dirLabel))",
            ),
            (
                'if (en) "Stamp confirmed ($dirLabel)" else "Leimaus vahvistettu ($dirLabel)",',
                "DemoModeHelper.str(context, R.string.stamp_confirmed_dir, dirLabel),",
            ),
            (
                'if (en) "Already clocked $dirLabel" else "Olet jo leimannut tilaan: $dirLabel",',
                "DemoModeHelper.str(context, R.string.stamp_already_dir, dirLabel),",
            ),
            (
                "val diffStr = PeriodBalanceManager.formatSignedExact(bal.diffMinutes, en)",
                "val diffStr = PeriodBalanceManager.formatSignedExact(context, bal.diffMinutes)",
            ),
            (
                """            if (en) {
                if (isOutNext) "Clock Out" else "Clock In"
            } else {
                if (isOutNext) "Leimaa Ulos" else "Leimaa Sisään"
            }""",
                "            DemoModeHelper.str(context, if (isOutNext) R.string.stamp_btn_clock_out else R.string.stamp_btn_clock_in)",
            ),
            (
                """                    if (en) "You recorded a stamp just a moment ago ($recentTime). Do you want to stamp again?"
                    else "Teit leimauksen juuri äsken (klo $recentTime). Haluatko varmasti leimata uudelleen?\"""" ,
                "                    DemoModeHelper.str(context, R.string.stamp_confirm_recent, recentTime)",
            ),
            (
                """                    if (en) "You already clocked out today at $outTimeStr. Are you sure you want to clock in again?"
                    else "Olet jo leimannut ulos tänään klo $outTimeStr. Haluatko varmasti leimata sisään uudelleen?\"""" ,
                "                    DemoModeHelper.str(context, R.string.stamp_confirm_completed_today, outTimeStr)",
            ),
            (
                """                    if (en) "Your shift does not end until $endStr ($remStr remaining). Are you sure you want to clock out now?"
                    else "Työvuorosi päättyy vasta klo $endStr (jäljellä $remStr). Haluatko varmasti leimata ulos nyt?\"""" ,
                "                    DemoModeHelper.str(context, R.string.stamp_confirm_early_out, endStr, remStr)",
            ),
            (
                """                    if (en) "Your shift does not start until $startStr (more than 1.5h away). Clock in now?"
                    else "Työvuorosi alkaa vasta klo $startStr (yli 1,5 h päässä). Leimataanko sisään nyt?\"""" ,
                "                    DemoModeHelper.str(context, R.string.stamp_confirm_early_in, startStr)",
            ),
            (
                'if (en) "Demo stamp recorded ($dirLabel)" else "Demoleimaus tallennettu ($dirLabel)",',
                "DemoModeHelper.str(context, R.string.stamp_demo_recorded, dirLabel),",
            ),
            (
                """                    val dirLabel = if (en) {
                        if (result.directionUsed == "IN") "In" else "Out"
                    } else {
                        if (result.directionUsed == "IN") "Sisään" else "Ulos"
                    }""",
                '                    val dirLabel = DemoModeHelper.str(context, if (result.directionUsed == "IN") R.string.stamp_dir_in else R.string.stamp_dir_out)',
            ),
            (
                'btnAllBulletins.text = if (en) "Show all (${items.size})" else "Näytä kaikki (${items.size})"',
                "btnAllBulletins.text = DemoModeHelper.str(context, R.string.bulletins_show_all_count, items.size)",
            ),
            (
                "val compactRequestHeadline = ShiftDomainUtils.formatCompactRequestBulletinHeadline(latest, en)",
                "val compactRequestHeadline = ShiftDomainUtils.formatCompactRequestBulletinHeadline(context, latest)",
            ),
            (
                'val dirLabel = if (en) (if (isRowIn) "In" else "Out") else (if (isRowIn) "Sisään" else "Ulos")',
                "val dirLabel = DemoModeHelper.str(context, if (isRowIn) R.string.stamp_dir_in else R.string.stamp_dir_out)",
            ),
            (
                """            punchButtonText = if (en) {
                if (isIn) "Clock Out" else "Clock In"
            } else {
                if (isIn) "Leimaa Ulos" else "Leimaa Sisään"
            },""",
                "            punchButtonText = DemoModeHelper.str(context, if (isIn) R.string.stamp_btn_clock_out else R.string.stamp_btn_clock_in),",
            ),
        ],
    ),
    (
        "QuickStampActivity.kt",
        [
            (
                """        val targetText = if (en) {
            if (isEnding) "Out" else "In"
        } else {
            if (isEnding) "Ulos" else "Sisään"
        }
        val actionTitle = if (en) {
            if (isPreviewOverlay) "Recording stamp" else if (isEnding) "Clocking out" else "Clocking in"
        } else {
            if (isPreviewOverlay) "Suoritetaan leimausta" else if (isEnding) "Leimataan ulos" else "Leimataan sisään"
        }""",
                """        val targetText = DemoModeHelper.str(this, if (isEnding) R.string.stamp_dir_out else R.string.stamp_dir_in)
        val actionTitle = DemoModeHelper.str(
            this,
            when {
                isPreviewOverlay -> R.string.qs_title_preview
                isEnding -> R.string.qs_title_clocking_out
                else -> R.string.qs_title_clocking_in
            }
        )""",
            ),
            (
                'subtitle = if (en) "$targetText • at $nowTime (Test – not saved)" else "$targetText • klo $nowTime (Testi – ei tallennettu)",',
                "subtitle = DemoModeHelper.str(this@QuickStampActivity, R.string.qs_sub_preview_done, targetText, nowTime),",
            ),
            (
                'statusText.text = if (en) "Test notification ($targetText)…" else "Testi-ilmoitus ($targetText)…"',
                "statusText.text = DemoModeHelper.str(this@QuickStampActivity, R.string.qs_status_test_running, targetText)",
            ),
            (
                'title = if (en) "Test notification ($targetText)" else "Testi-ilmoitus ($targetText)",',
                "title = DemoModeHelper.str(this@QuickStampActivity, R.string.qs_title_test_done, targetText),",
            ),
            (
                'subtitle = if (en) "$targetText • at $nowTime" else "$targetText • klo $nowTime",',
                "subtitle = DemoModeHelper.str(this@QuickStampActivity, R.string.qs_sub_time_done, targetText, nowTime),",
            ),
            (
                'subtitle = if (en) "Already clocked $targetText" else "Olet jo leimannut tilaan: $targetText",',
                "subtitle = DemoModeHelper.str(this@QuickStampActivity, R.string.stamp_already_dir, targetText),",
            ),
            (
                'subtitle = if (en) "Demo mode: Already clocked $targetText" else "Demotila: Olet jo tilassa $targetText",',
                "subtitle = DemoModeHelper.str(this@QuickStampActivity, R.string.qs_sub_demo_already, targetText),",
            ),
            (
                'statusText.text = if (en) "Sending stamp ($targetText)…" else "Lähetetään leimaus ($targetText)…"',
                "statusText.text = DemoModeHelper.str(this@QuickStampActivity, R.string.stamp_status_sending, targetText)",
            ),
        ],
    ),
    (
        "ScheduleShareHelper.kt",
        [
            (
                """    private fun buildPeriodTitle(periodStart: LocalDate, periodEnd: LocalDate, en: Boolean): Pair<String, String> {
        val label = "${periodStart.format(FMT_SHORT_DATE)}–${periodEnd.format(FMT_SHORT_DATE)}"
        val title = if (en) "Shift period $label" else "Työvuorolista $label"
        return label to title
    }""",
                """    private fun buildPeriodTitle(context: Context, periodStart: LocalDate, periodEnd: LocalDate): Pair<String, String> {
        val label = "${periodStart.format(FMT_SHORT_DATE)}–${periodEnd.format(FMT_SHORT_DATE)}"
        val title = DemoModeHelper.str(context, R.string.share_period_title, label)
        return label to title
    }""",
            ),
            (
                "val (periodLabel, periodTitle) = buildPeriodTitle(periodStart, periodEnd, en)",
                "val (periodLabel, periodTitle) = buildPeriodTitle(context, periodStart, periodEnd)",
            ),
            (
                'if (en) "Share 3-week period as image ($periodLabel)" else "Jaa 3 vko työvuorolista kuvana ($periodLabel)",',
                "DemoModeHelper.str(context, R.string.share_period_img, periodLabel),",
            ),
            (
                'if (en) "Share 3-week period as text ($periodLabel)" else "Jaa 3 vko työvuorolista tekstinä ($periodLabel)",',
                "DemoModeHelper.str(context, R.string.share_period_text, periodLabel),",
            ),
            (
                'if (en) "Share month as image ($monthTitle)" else "Jaa kuukausi kuvana ($monthTitle)",',
                "DemoModeHelper.str(context, R.string.share_month_img, monthTitle),",
            ),
            (
                'if (en) "Share month as text ($monthTitle)" else "Jaa kuukausi tekstinä ($monthTitle)",',
                "DemoModeHelper.str(context, R.string.share_month_text, monthTitle),",
            ),
            (
                "val (_, title) = buildPeriodTitle(periodStart, periodEnd, en)",
                "val (_, title) = buildPeriodTitle(context, periodStart, periodEnd)",
            ),
            (
                "val dows = if (en) ShiftDomainUtils.EN_WEEKDAYS else ShiftDomainUtils.FI_WEEKDAYS",
                "val dows = ShiftDomainUtils.getWeekdaysShort(context)",
            ),
            (
                "val holiday = if (showHolidays) FinnishHolidays.getHolidayName(d, en) else null",
                "val holiday = if (showHolidays) FinnishHolidays.getHolidayName(context, d) else null",
            ),
            (
                """            val word = if (en) (if (shiftCount == 1) "shift" else "shifts") else (if (shiftCount == 1) "vuoro" else "vuoroa")
            sb.append("────────────────────\\n")
            sb.append(if (en) "Total: $shiftCount $word • $hoursStr h" else "Yhteensä: $shiftCount $word • $hoursStr h")""",
                """            val word = DemoModeHelper.str(context, if (shiftCount == 1) R.string.shift_word_one else R.string.shift_word_many)
            sb.append("────────────────────\\n")
            sb.append(DemoModeHelper.str(context, R.string.share_total_line, shiftCount, word, hoursStr))""",
            ),
            (
                "val holidayName = if (showHolidays && inRange) FinnishHolidays.getHolidayName(date, en) else null",
                "val holidayName = if (showHolidays && inRange) FinnishHolidays.getHolidayName(context, date) else null",
            ),
            (
                """            val word = if (en) (if (shiftCount == 1) "shift" else "shifts") else (if (shiftCount == 1) "vuoro" else "vuoroa")
            val parts = mutableListOf<String>()
            if (morningCount > 0) parts.add(if (en) "$morningCount morn" else "$morningCount aamu")
            if (eveningCount > 0) parts.add(if (en) "$eveningCount eve" else "$eveningCount ilta")
            if (nightCount > 0) parts.add(if (en) "$nightCount night" else "$nightCount yö")""",
                """            val word = DemoModeHelper.str(context, if (shiftCount == 1) R.string.shift_word_one else R.string.shift_word_many)
            val parts = mutableListOf<String>()
            if (morningCount > 0) parts.add(DemoModeHelper.str(context, R.string.breakdown_morn, morningCount))
            if (eveningCount > 0) parts.add(DemoModeHelper.str(context, R.string.breakdown_eve, eveningCount))
            if (nightCount > 0) parts.add(DemoModeHelper.str(context, R.string.breakdown_night, nightCount))""",
            ),
        ],
    ),
    (
        "SettingsDialogComponents.kt",
        [
            (
                """                        updateBannerSubTv.text = if (en) {
                            "A newer version (build $availCode) is available on Google Play. Please update for the latest fixes."
                        } else {
                            "Uudempi versio (koontiversio $availCode) on saatavilla Google Playssa. Päivitä sovellus saadaksesi uusimmat korjaukset."
                        }
                        versionSubTv.text = if (en) "Outdated – update available (build $availCode)" else "Vanhentunut – uusi versio saatavilla (koontiversio $availCode)\"""",
                """                        updateBannerSubTv.text = DemoModeHelper.str(context, R.string.update_banner_sub, availCode)
                        versionSubTv.text = DemoModeHelper.str(context, R.string.update_version_outdated, availCode)""",
            ),
        ],
    ),
    (
        "SettingsDialogHelper.kt",
        [
            (
                "val localizedColors = SHIFT_COLOR_CHOICES.map { it.copy(isEnglish = en) }",
                """val colorNames = DemoModeHelper.strArray(context, R.array.shift_color_names)
        val localizedColors = SHIFT_COLOR_CHOICES.mapIndexed { idx, c ->
            val locName = colorNames.getOrNull(idx) ?: c.name
            c.copy(name = locName, enName = locName, isEnglish = false)
        }""",
            ),
        ],
    ),
    (
        "ShiftReminderReceiver.kt",
        [
            (
                'val msg = if (en) "Reverted $count calendar changes" else "Peruttu $count kalenterimuutosta"',
                "val msg = DemoModeHelper.str(appCtx, R.string.cal_chg_reverted_count, count)",
            ),
            (
                'val title = intent.getStringExtra("SHIFT_TITLE") ?: if (DemoModeHelper.isEnglish(appCtx)) "Work Shift" else "Työvuoro"',
                'val title = intent.getStringExtra("SHIFT_TITLE") ?: DemoModeHelper.str(appCtx, R.string.notif_default_shift_title)',
            ),
            (
                """        private fun ensureNotificationChannel(nm: NotificationManager, en: Boolean = false) {
            nm.createNotificationChannel(
                NotificationChannel(
                    CHANNEL_ID,
                    if (en) "Shift and calendar notifications" else "Työvuoro- ja kalenteri-ilmoitukset",
                    NotificationManager.IMPORTANCE_HIGH
                )
            )
        }

        private fun ensureLivePillNotificationChannel(nm: NotificationManager, en: Boolean) {
            nm.createNotificationChannel(
                NotificationChannel(
                    CHANNEL_ID_LIVE_PILL,
                    if (en) "Shift countdown pill (Live)" else "Työvuoron lähtölaskentapilleri (Live)",
                    NotificationManager.IMPORTANCE_DEFAULT
                )
            )
        }""",
                """        private fun ensureNotificationChannel(context: Context, nm: NotificationManager) {
            nm.createNotificationChannel(
                NotificationChannel(
                    CHANNEL_ID,
                    DemoModeHelper.str(context, R.string.notif_channel_main),
                    NotificationManager.IMPORTANCE_HIGH
                )
            )
        }

        private fun ensureLivePillNotificationChannel(context: Context, nm: NotificationManager) {
            nm.createNotificationChannel(
                NotificationChannel(
                    CHANNEL_ID_LIVE_PILL,
                    DemoModeHelper.str(context, R.string.notif_channel_live_pill),
                    NotificationManager.IMPORTANCE_DEFAULT
                )
            )
        }""",
            ),
            (
                "ensureNotificationChannel(nm, DemoModeHelper.isEnglish(context))",
                "ensureNotificationChannel(context, nm)",
            ),
            (
                "ensureNotificationChannel(nm, en)",
                "ensureNotificationChannel(context, nm)",
            ),
            (
                "ensureLivePillNotificationChannel(nm, DemoModeHelper.isEnglish(context))",
                "ensureLivePillNotificationChannel(context, nm)",
            ),
            (
                "ensureLivePillNotificationChannel(nm, en)",
                "ensureLivePillNotificationChannel(context, nm)",
            ),
            (
                """            val fullButtonLabel = if (isTest) {
                DemoModeHelper.str(context, R.string.ui_c9e0d372)
            } else if (en) {
                if (isEnding) "CLOCK OUT" else "CLOCK IN"
            } else {
                if (isEnding) "LEIMAA ULOS" else "LEIMAA SISÄÄN"
            }
            val shortButtonLabel = if (isTest) {
                DemoModeHelper.str(context, R.string.ui_0f646037)
            } else if (en) {
                if (isEnding) "OUT" else "IN"
            } else {
                if (isEnding) "ULOS" else "SISÄÄN"
            }
            val contentTitle = if (en) {
                if (isEnding) "Shift ends at $timeStr" else "Shift starts at $timeStr"
            } else {
                if (isEnding) "Vuoro päättyy klo $timeStr" else "Vuoro alkaa klo $timeStr"
            }

            val dirTag = if (en) {
                if (isEnding) "Out" else "In"
            } else {
                if (isEnding) "Ulos" else "Sisään"
            }
            val testSuffix = if (isTest) (DemoModeHelper.str(context, R.string.ui_572210b5)) else ""
            context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .putLong("last_reminder_sent_ms", System.currentTimeMillis())
                .putString("last_reminder_sent_label", "$dirTag – $shiftTitle$testSuffix")
                .apply()

            val fallbackChipText = if (en) {
                if (isEnding) "Out" else "In"
            } else {
                if (isEnding) "Ulos" else "Sisään"
            }""",
                """            val fullButtonLabel = if (isTest) {
                DemoModeHelper.str(context, R.string.ui_c9e0d372)
            } else {
                DemoModeHelper.str(context, if (isEnding) R.string.stamp_btn_out_caps else R.string.stamp_btn_in_caps)
            }
            val shortButtonLabel = if (isTest) {
                DemoModeHelper.str(context, R.string.ui_0f646037)
            } else {
                DemoModeHelper.str(context, if (isEnding) R.string.stamp_short_out_caps else R.string.stamp_short_in_caps)
            }
            val contentTitle = DemoModeHelper.str(
                context,
                if (isEnding) R.string.notif_shift_ends_at else R.string.notif_shift_starts_at,
                timeStr
            )

            val dirTag = DemoModeHelper.str(context, if (isEnding) R.string.stamp_dir_out else R.string.stamp_dir_in)
            val testSuffix = if (isTest) (DemoModeHelper.str(context, R.string.ui_572210b5)) else ""
            context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .putLong("last_reminder_sent_ms", System.currentTimeMillis())
                .putString("last_reminder_sent_label", "$dirTag – $shiftTitle$testSuffix")
                .apply()

            val fallbackChipText = dirTag""",
            ),
            (
                """            val contentTitle = if (en) {
                if (isEnding) "⚠ Forgot to clock out? ($timeStr)" else "⚠ Forgot to clock in? ($timeStr)"
            } else {
                if (isEnding) "⚠ Unohditko leimata ulos? ($timeStr)" else "⚠ Unohditko leimata sisään? ($timeStr)"
            }
            val subtitleText = if (en) {
                if (isEnding) "Still clocked in • $shiftTitle" else "Not clocked in yet • $shiftTitle"
            } else {
                if (isEnding) "Olet yhä leimattuna sisään • $shiftTitle" else "Sisäänleimaus puuttuu • $shiftTitle"
            }
            val fullButtonLabel = if (en) {
                if (isEnding) "CLOCK OUT NOW" else "CLOCK IN NOW"
            } else {
                if (isEnding) "LEIMAA ULOS NYT" else "LEIMAA SISÄÄN NYT"
            }
            val shortButtonLabel = if (en) {
                if (isEnding) "OUT" else "IN"
            } else {
                if (isEnding) "ULOS" else "SISÄÄN"
            }""",
                """            val contentTitle = DemoModeHelper.str(
                context,
                if (isEnding) R.string.notif_guard_title_out else R.string.notif_guard_title_in,
                timeStr
            )
            val subtitleText = DemoModeHelper.str(
                context,
                if (isEnding) R.string.notif_guard_sub_out else R.string.notif_guard_sub_in,
                shiftTitle
            )
            val fullButtonLabel = DemoModeHelper.str(
                context,
                if (isEnding) R.string.stamp_btn_out_now_caps else R.string.stamp_btn_in_now_caps
            )
            val shortButtonLabel = DemoModeHelper.str(
                context,
                if (isEnding) R.string.stamp_short_out_caps else R.string.stamp_short_in_caps
            )""",
            ),
            (
                "val summary = CalendarChangeTracker.formatSummary(changes, en)",
                "val summary = CalendarChangeTracker.formatSummary(context, changes)",
            ),
            (
                "val shownItems = changes.take(6).map { CalendarChangeTracker.formatNotificationLine(it, en) }.toMutableList()",
                "val shownItems = changes.take(6).map { CalendarChangeTracker.formatNotificationLine(context, it) }.toMutableList()",
            ),
            (
                'if (en) "...and ${changes.size - 6} more changes" else "...ja ${changes.size - 6} muuta muutosta"',
                "DemoModeHelper.str(context, R.string.notif_cal_more_changes, changes.size - 6)",
            ),
            (
                'if (en) "Google Calendar updated ($summary)" else "Google-kalenteria päivitetty ($summary)"',
                "DemoModeHelper.str(context, R.string.notif_cal_updated_title, summary)",
            ),
            (
                'if (en) "Request processed: ${item.statusDescription}" else "Toive käsitelty: ${item.statusDescription}",',
                "DemoModeHelper.str(context, R.string.notif_req_processed_title, item.statusDescription),",
            ),
        ],
    ),
    (
        "ShiftWidgetProvider.kt",
        [
            (
                """        private fun formatDurationShort(mins: Long, en: Boolean): String {
            val h = mins / 60L
            val m = mins % 60L
            return if (en) {
                if (h > 0L && m > 0L) "${h}h ${m}m" else if (h > 0L) "${h}h" else "${m}m"
            } else {
                if (h > 0L && m > 0L) "$h h $m min" else if (h > 0L) "$h h" else "$m min"
            }
        }""",
                """        private fun formatDurationShort(context: Context, mins: Long): String {
            val h = mins / 60L
            val m = mins % 60L
            return when {
                h > 0L && m > 0L -> DemoModeHelper.str(context, R.string.dur_hm, h, m)
                h > 0L -> DemoModeHelper.str(context, R.string.dur_h, h)
                else -> DemoModeHelper.str(context, R.string.dur_m, m)
            }
        }""",
            ),
            (
                """                        val remStr = formatDurationShort(remMins, en)
                        if (en) "● CLOCKED IN • $remStr left" else "● TÖISSÄ • Jäljellä $remStr\"""",
                """                        val remStr = formatDurationShort(context, remMins)
                        DemoModeHelper.str(context, R.string.widget_clocked_in_left, remStr)""",
            ),
            (
                """                        val overStr = formatDurationShort(-remMins, en)
                        if (en) "● CLOCKED IN • +$overStr" else "● TÖISSÄ • Ylitöillä +$overStr\"""",
                """                        val overStr = formatDurationShort(context, -remMins)
                        DemoModeHelper.str(context, R.string.widget_clocked_in_over, overStr)""",
            ),
            (
                "val dow = (if (en) ShiftDomainUtils.EN_WEEKDAYS else ShiftDomainUtils.FI_WEEKDAYS)[displayShift.start.dayOfWeek.value - 1]",
                "val dow = ShiftDomainUtils.getWeekdaysShort(context)[displayShift.start.dayOfWeek.value - 1]",
            ),
        ],
    ),
    (
        "UiStyleHelper.kt",
        [
            (
                """        return if (isCache) {
            if (en) "Cached $timePart" else "Välimuisti $timePart"
        } else {
            if (en) "Updated $timePart" else "Päivitetty $timePart"
        }""",
                """        return DemoModeHelper.str(
            context,
            if (isCache) R.string.status_cached_at else R.string.status_updated_at,
            timePart
        )""",
            ),
        ],
    ),
]


def patch_table_files(pkg: Path) -> int:
    changed = 0
    cleanup_imports_map = {
        "NativeShiftsDialogs.kt": [
            "import fi.numeron.vuorovahti.NativeShiftsView.Companion.EN_SHORT_MONTHS",
            "import fi.numeron.vuorovahti.NativeShiftsView.Companion.FI_SHORT_MONTHS",
            "import fi.numeron.vuorovahti.NativeShiftsView.Companion.EN_WEEKDAYS",
            "import fi.numeron.vuorovahti.NativeShiftsView.Companion.FI_WEEKDAYS",
        ],
        "NativeShiftsSearchSheet.kt": [
            "import fi.numeron.vuorovahti.NativeShiftsView.Companion.EN_WEEKDAYS",
            "import fi.numeron.vuorovahti.NativeShiftsView.Companion.FI_WEEKDAYS",
        ],
        "NativeShiftsWeekListSheet.kt": [
            "import fi.numeron.vuorovahti.NativeShiftsView.Companion.EN_WEEKDAYS",
            "import fi.numeron.vuorovahti.NativeShiftsView.Companion.FI_WEEKDAYS",
        ],
    }

    for fname, pairs in FILE_REPLACEMENTS:
        p = pkg / fname
        if not p.exists():
            print(f"  [VIRHE] Tiedostoa ei löytynyt: {fname}")
            return -1
        text, nl = read_text_keep_nl(p)
        orig = text
        for old_s, new_s in pairs:
            if old_s in text:
                text = text.replace(old_s, new_s)
        if fname in cleanup_imports_map:
            text = remove_unused_imports(text, cleanup_imports_map[fname])
        if text != orig:
            write_text_keep_nl(p, text, nl)
            print(f"  [PÄIVITETTY] {fname}")
            changed += 1
        else:
            print(f"  [OK - jo sovellettu] {fname}")
    return changed


def main() -> int:
    root = find_repo_root()
    if root is None:
        print("[VIRHE] Projektin juurihakemistoa ei löytynyt.")
        return 1

    pkg = root / "app/src/main/java/fi/numeron/vuorovahti"
    changed = 0

    changed += patch_strings_xml(root)

    for fname, fn in [
        ("DemoModeHelper.kt", patch_demo_mode_helper),
        ("FinnishHolidays.kt", patch_finnish_holidays),
        ("QuickStampGreetingHelper.kt", patch_quick_stamp_greeting_helper),
        ("ShiftDomainUtils.kt", patch_shift_domain_utils),
        ("CalendarChangeTracker.kt", patch_calendar_change_tracker),
    ]:
        p = pkg / fname
        if not p.exists():
            print(f"  [VIRHE] Tiedostoa ei löytynyt: {fname}")
            return 1
        print(f"Käsitellään: {p.relative_to(root)}")
        if fn(p):
            changed += 1

    t_changed = patch_table_files(pkg)
    if t_changed < 0:
        return 1
    changed += t_changed

    print(f"\nValmis! Muokattuja tiedostoja: {changed}.")
    print("Huom: app/build.gradle.kts-versiota ei korotettu, koska build.yml hoitaa versionkorotuksen.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
