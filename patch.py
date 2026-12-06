#!/usr/bin/env python3
# Numeron Vuorovahti - Termistön ja kieliasun yhtenäistäminen (FI & EN) (patch.py)
#
# Päivittää res/values/strings.xml (EN) ja res/values-fi/strings.xml (FI):
# 1. Tiedotteen piilotus: "Poista" -> "Piilota" (ui_44ffe2dc)
# 2. Leimaaminen: "Leimaa Sisään/Ulos" -> "Leimaa sisään/ulos", "Clock In/Out" -> "Clock in/out",
#    "Stamping tab" -> "Stamp tab", "clock-in/out reminders" -> "stamp reminders",
#    "shift and calendar alerts" -> "stamp and calendar notifications",
#    "time stamping" / "Validation failed" yhtenäistetty
# 3. Kotiyksikkö / muu yksikkö: korvaa kirjavat osasto/toimipiste/kustannuspaikka/kohde/main unit/ward/location
#    yhtenäisillä termeillä "kotiyksikkö" / "muu yksikkö" (EN: "home unit" / "other unit(s)")
# 4. Lisätieto / Note vs. vuorokommentti: kaikki käyttäjän syötteet yhtenäisesti "Lisätieto" / "Note"
#    (pois "selite", "Comment", "Info / Note"); vuorokommentin etuliite "Kommentti: " / "Comment: "
# 5. 3 viikon jakso: yhtenäistää "jakso" / "period" (pois sekava "lista" / "schedule" / "list")
# 6. Henkilötunniste: "käyttäjätunniste" / "user tag" -> "henkilötunniste" / "person tag"
# 7. Android 16 Live Updates: "Live Alerts" -> "Live Updates", "Live-pillerinä" -> "Live-ilmoituksena"
# 8. Muutoksen peruminen: "Undo" -> "Revert", "kumota" -> "perua"
# 9. Viikon lyhenne suomeksi: "Vk %1$d" -> "Vko %1$d"
# 10. Demotilan toisteisuus pois suomesta ("Demotila: ... ei ole käytössä" ilman "... demossa")
# 11. Ellipsit: "..." -> "…" (4 avainta)
# 12. Sovelluksen nimi: aina "Numeron Vuorovahti" isolla V:llä molemmilla kielillä
# 13. Englannin Sentence case & loma/pyhä-erottelu: "Open settings", "Work shift", "Morning shift",
#     "Annual leave", "Sick leave", "Leave" (ei "Leaves"), "vacation" lomille ja "holiday" arkipyhille
#
# Koskee vain olemassa olevia avaimia (ei luo käyttämättömiä avaimia).
# Huom: app/build.gradle.kts-versiota ei koroteta, koska .github/workflows/build.yml hoitaa versionkorotuksen.

import re
import sys
from pathlib import Path


def find_repo_root() -> Path | None:
    for c in [Path("."), Path("numeron-vuorovahti-2-with-light-theme")]:
        if (c / "app/src/main/res/values/strings.xml").exists():
            return c
    for p in Path(".").rglob("MainActivity.kt"):
        if ".git" not in p.parts and "build" not in p.parts:
            for parent in p.parents:
                if (parent / "app/src/main/res/values/strings.xml").exists():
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


# (key, en_xml_inner_or_None, fi_xml_inner_or_None)
# Arvot ovat valmiiksi Android XML -muodossa (esim. \' apostrofille, &lt; HTML:lle, "..." välilyönnin säilytykseen).
STRING_UPDATES: list[tuple[str, str | None, str | None]] = [
    # 1. Tiedotteen piilotus
    ("ui_44ffe2dc", "Hide", "Piilota"),

    # 2. Leimaaminen (Stamp / Clock in & out)
    ("stamp_btn_clock_in", "Clock in", "Leimaa sisään"),
    ("stamp_btn_clock_out", "Clock out", "Leimaa ulos"),
    (
        "ui_e910d5f3",
        "&lt;p&gt;If you forget to clock in or out, you can add a missing stamp directly from the &lt;b&gt;Stamp&lt;/b&gt; tab.&lt;/p&gt;",
        None,
    ),
    ("ui_976dec01", "Prevents Android from delaying stamp reminders", None),
    ("ui_3c08321a", "Required for stamp and calendar notifications", None),
    ("ui_7c5837bf", "Could not load stamping page", None),
    ("ui_ead027e5", "Stamp validation failed", None),

    # 3. Kotiyksikkö / muu yksikkö
    ("ui_8339744f", "Highlight shifts in other units", "Korosta vuorot muussa yksikössä"),
    (
        "ui_617d1ac6",
        "Highlights shifts outside your home unit in the calendar and list",
        "Korostaa muut kuin kotiyksikön työvuorot kalenterissa ja listassa",
    ),
    ("ui_c31d1f3f", "Home unit (separate multiple with commas)", "Kotiyksikkö (useampi pilkulla erotettuna)"),
    (
        "settings_home_unit_missing_warn",
        "Enter your home unit name (at least 2 characters) to enable highlighting.",
        "Syötä kotiyksikkösi nimi (väh. 2 merkkiä), jotta korostus aktivoituu.",
    ),
    ("ui_d38cd966", "Other unit", "Muu yksikkö"),

    # 4. Lisätieto / Note & vuorokommentti
    ("ui_07970f68", "Note", "Lisätieto"),
    ("ui_963e71f9", "Note", "Lisätieto"),
    ("ui_c0692987", "Note (required for edit/delete)", "Lisätieto (pakollinen muokattaessa/poistettaessa)"),
    ("ui_0cffc1ba", "Please enter a note before deleting.", "Kirjoita lisätieto ennen leimauksen poistoa."),
    ("ui_81196800", "Please enter a note when editing a stamp.", "Kirjoita lisätieto leimausta muokattaessa."),
    ("ui_168fad48", "Write a note if needed", "Kirjoita lisätieto tarvittaessa"),
    ("ui_949c0083", "Write a note", "Kirjoita lisätieto"),
    ("ui_ab145813", '"Comment: "', '"Kommentti: "'),
    (
        "demo_bulletin_req_html",
        None,
        "&lt;p&gt;Jakson (%1$s) työvuorotoiveet tulee jättää &lt;b&gt;%2$s&lt;/b&gt; mennessä.&lt;/p&gt;&lt;p&gt;Lisääthän lisätiedon koulutuspäiviin ja osapäivätoiveisiin.&lt;/p&gt;",
    ),

    # 5. 3 viikon jakso (Period / Jakso)
    ("ui_e0b683d4", "Show 3-week shift periods", "Näytä 3 viikon jaksot"),
    ("ui_cdaa07cb", "Marks 3-week period boundaries in the Shifts calendar", "Näyttää 3 viikon jaksojen rajat Vuorot-kalenterissa"),
    ("ui_e706a128", "Track period hour balance", "Seuraa jakson tuntisaldoa"),
    (
        "ui_7d97999e",
        "Compares worked hours against the published period. Automatic tracking starts from the next new period.",
        "Vertaa toteutuneita tunteja julkaistuun jaksoon. Automaattinen seuranta alkaa seuraavasta uudesta jaksosta.",
    ),
    (
        "ui_37c91299",
        "Comparison hours will be saved automatically once the period\\'s shifts are loaded.",
        "Vertailutunnit tallentuvat automaattisesti, kun jakson vuorot on ladattu.",
    ),
    (
        "ui_5a92e504",
        "Overwrites saved comparison hours for this period with the currently loaded hours and resets the balance difference to ±0.",
        "Korvaa tämän jakson tallennetut vertailutunnit nyt näkyvillä tunneilla ja nollaa saldon erotuksen (±0).",
    ),
    (
        "ui_63619efe",
        "No original comparison hours are saved for this period. Tracking starts automatically from the next new period.",
        "Tälle jaksolle ei ole tallennettu alkuperäisiä vertailutunteja. Seuranta alkaa automaattisesti seuraavasta uudesta jaksosta.",
    ),
    (
        "ui_949e0355",
        "Removes saved comparison hours and balance tracking for this period only. Shifts and hours in the calendar remain unchanged.",
        "Poistaa tallennetut vertailutunnit ja saldoseurannan vain tästä jaksosta. Kalenterin vuorot ja tunnit säilyvät ennallaan.",
    ),
    ("ui_8e6557bb", "3-WEEK SHIFT PERIOD", "3 VIIKON JAKSO"),
    (
        "settings_reset_balance_msg",
        "This clears saved original shift baselines used for period balance comparisons. Future periods will be tracked automatically.",
        "Tämä poistaa saldoseurantaan tallennetut alkuperäiset jaksovertailut. Tulevien jaksojen seuranta alkaa automaattisesti uudelleen.",
    ),
    ("list_period_header", "Period %1$d/%2$d (%3$s)", "Jakso %1$d/%2$d (%3$s)"),
    ("req_block_past_list", "You cannot submit requests for a past period", "Et voi esittää toiveita menneelle jaksolle"),
    ("req_block_current_list", "You cannot submit requests for the current period", "Et voi esittää toiveita meneillään olevalle jaksolle"),
    (
        "period_balance_detail",
        "Published period: %1$s h  •  Credited total: %2$s h%3$s",
        "Julkaistu jakso: %1$s h  •  Hyväksiluettu: %2$s h%3$s",
    ),

    # 6. Yhteiskalenterin henkilötunniste
    ("settings_tag_changed_title", "Delete events with previous person tag?", "Poistetaanko vanhan henkilötunnisteen merkinnät?"),
    (
        "settings_tag_changed_msg",
        "Calendar person tag was changed. Do you want to delete upcoming events synced with the previous tag (%1$d events) to avoid duplicates?",
        "Kalenterin henkilötunniste muutettiin. Haluatko poistaa vanhalla tunnisteella synkronoidut tulevat merkinnät (%1$d kpl), jotta kalenteriin ei jää tuplamerkintöjä?",
    ),

    # 7. Android 16 Live Updates
    (
        "ui_e8a198c1",
        "Shows a live countdown to shift start/end via Android 16 Live Updates",
        "Näyttää vuoron lähtölaskennan yläpalkin Live-ilmoituksena (Android 16+)",
    ),

    # 8. Muutoksen peruminen (Revert / Peru)
    ("ui_18bbaf38", "Edit / Revert", None),
    ("ui_7c373b8f", "Revert all", None),
    ("ui_957dc1cb", "Tap to edit or revert individual changes", None),
    (
        "ui_af7df873",
        "Revert individual changes, edit event details, or revert all at once:",
        "Voit perua yksittäisiä muutoksia, muokata niiden tietoja tai perua kaikki kerralla:",
    ),

    # 9. Viikon lyhenne suomeksi
    ("week_prefix_short", None, "Vko %1$d"),

    # 10. Demotilan toisteisuus pois suomesta
    ("ui_1d904340", None, "Demotila: Toiveen muokkaus ei ole käytössä"),
    ("ui_53ac5bd8", None, "Demotila: Puuttuvan leimauksen lisäys ei ole käytössä"),
    ("ui_62f690b8", None, "Demotila: Leimauksen muokkaus ei ole käytössä"),
    ("ui_68f7d08c", None, "Demotila: Toiveen lisäys ei ole käytössä"),
    ("ui_f64895e6", None, "Demotila: Muokkaus ei ole käytössä"),

    # 11. Ellipsit ("..." -> "…")
    ("ui_46e569ad", "Fetching support options from Google Play…", "Haetaan tukivaihtoehtoja Google Playsta…"),
    ("ui_adb78804", "Checking for updates…", "Tarkistetaan päivityksiä…"),
    ("ui_b4842432", "Connecting to Google Play…", "Yhdistetään Google Playhin…"),
    ("ui_c126832a", "Syncing shifts…", "Synkronoidaan työvuoroja…"),

    # 12. Sovelluksen nimi (Numeron Vuorovahti)
    ("ui_08228954", "Numeron Vuorovahti", "Numeron Vuorovahti"),
    (
        "ui_5a9bf8c6",
        "This is an independent, unofficial third-party client application. Numeron Vuorovahti is not affiliated with Visma, Numeron, or any other entity.",
        "Tämä on itsenäinen, epävirallinen kolmannen osapuolen asiakassovellus. Numeron Vuorovahti ei ole millään tavalla sidoksissa Vismaan, Numeroniin tai muihin mahdollisiin tahoihin.",
    ),

    # 13. Englannin Sentence case & loma/pyhä-erottelu
    ("ui_698c8260", "Open settings", None),
    ("ui_8ea76a21", "Work shift", None),
    ("notif_default_shift_title", "Work shift", None),
    ("ui_f80c1cf5", "Morning shift (test notification)", None),
    ("ui_6f95e6ef", "Sick leave (Demo)", None),
    ("ui_7682b2ff", "Annual leave (Demo)", None),
    ("ui_e4be8b72", "Leave", None),
    ("ui_790e5d4c", "Automatically export work shifts and leave to the selected calendar", None),
]

EN_ARRAY_ITEM_REPLACEMENTS: list[tuple[str, str]] = [
    (
        "<item>Have a wonderful, relaxing holiday!</item>",
        "<item>Have a wonderful, relaxing vacation!</item>",
    ),
    (
        "<item>Holiday mode starts now — enjoy every day!</item>",
        "<item>Vacation mode starts now — enjoy every day!</item>",
    ),
    (
        "<item>Last shift before holiday — you\\'ve got this!</item>",
        "<item>Last shift before vacation — you\\'ve got this!</item>",
    ),
]


def patch_strings_file(path: Path, is_fi: bool) -> int:
    text, nl = read_text_keep_nl(path)
    orig = text
    updated_count = 0

    for key, en_val, fi_val in STRING_UPDATES:
        target = fi_val if is_fi else en_val
        if target is None:
            continue
        pattern = re.compile(rf'(<string\s+name="{re.escape(key)}"[^>]*>)(.*?)(</string>)', flags=re.DOTALL)
        m = pattern.search(text)
        if m and m.group(2) != target:
            text = text[: m.start(2)] + target + text[m.end(2) :]
            updated_count += 1

    if not is_fi:
        for old_item, new_item in EN_ARRAY_ITEM_REPLACEMENTS:
            if old_item in text:
                text = text.replace(old_item, new_item)
                updated_count += 1

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print(f"  [PÄIVITETTY] {path}: päivitetty {updated_count} käännöstä")
        return 1
    print(f"  [OK - jo sovellettu] {path}")
    return 0


def main() -> int:
    root = find_repo_root()
    if root is None:
        print("[VIRHE] Projektin juurihakemistoa ei löytynyt.")
        return 1

    changed = 0
    for rel, is_fi in [
        ("app/src/main/res/values/strings.xml", False),
        ("app/src/main/res/values-fi/strings.xml", True),
    ]:
        p = root / rel
        if not p.exists():
            print(f"[VIRHE] Tiedostoa ei löytynyt: {rel}")
            return 1
        changed += patch_strings_file(p, is_fi)

    print(f"\nValmis! Muokattuja tiedostoja: {changed}.")
    print("Huom: app/build.gradle.kts-versiota ei korotettu, koska build.yml hoitaa versionkorotuksen.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
