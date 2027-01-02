# Tietosuojaseloste – Numeron Vuorovahti

*Päivitetty: 1.1.2027*  
*English version below — [Privacy Policy](#privacy-policy--numeron-vuorovahti)*

Numeron Vuorovahti on itsenäinen, epävirallinen kolmannen osapuolen asiakassovellus. Sovellus ei kerää, tallenna omille palvelimille tai luovuta käyttäjien henkilökohtaisia tietoja kehittäjälle tai kolmansille osapuolille.

## Käsiteltävät tiedot ja paikallinen tallennus

* **Kirjautumistiedot ja istuntoevästeet:** Käyttäjätunnus, salasana ja kirjautumisistunto tallennetaan ainoastaan käyttäjän omalle laitteelle laitteistopohjaisella `Android Keystore` -salauksella (AES-256-GCM). Sovelluksen pilvivarmuuskopiointi ja laitesiirto on estetty (`allowBackup="false"`), eikä tietoihin ole pääsyä sovelluksen ulkopuolelta.
* **Paikallinen välimuisti, vuosiarkisto ja asetukset:** Työvuorot (mukaan lukien monivuoropäivien yksikkötiedot), leimaushistoria, toiveet, omat toivepohjat, tiedotteet, 3 viikon jaksojen saldovertailut, omat muistiinpanot ja kertakorvaukset, pysyvä vuosiarkisto (`vv_yearly_archive.json`), pysyvä leimausarkisto (`vv_stamp_archive.json`), vuosikohtainen listamuutosloki, työmatkakilometrit (työmatkakartan lähtökaupunki päätellään paikallisesti organisaation osoitteesta tai yksikkönimestä ilman sijaintilupaa), yksikköyhdistämiset, valinnaiset palkkahistoria-, palvelusaika-, työkokemuslisä-, työehtosopimusprofiili-, omien lisien ja työsuhde-etujen asetukset, vuosikohtaiset veroprosenttihistoria- ja vuosituloraja-asetukset, sivukulu-, AY-/kassamaksu-, palkanmaksupäivä-, maksuaikataulu-, työaikaprosentti- ja jaksopoikkeusasetukset, verokorttimuistutuksen ja historiahakukehotteen tila sekä käyttöönottoapurin tila tallennetaan vain laitteen yksityiseen sovellusmuistiin. Kaikki palkka-, pidätys-, tuloraja- ja nettoarviot (mukaan lukien vuosikoosteen pidätys- ja nettokortti, menneiden vuosien 45 % verokattavuusraja sekä kuluvan vuoden huvirahalaskuri) lasketaan kokonaan paikallisesti laitteella; Urakoosteen valinnaiset koko uran euroarviot ja palkkakehitys lasketaan vain käyttäjän itse syöttämän palkkahistorian (tai alku- ja nykypalkan välisen vuotuisen korotusarvion) perusteella.
* **Paikallinen varmuuskopiointi, leikepöytä ja viennit:** Käyttäjä voi halutessaan viedä asetuksensa (mukaan lukien palkka-, vero- ja työaikaprosenttihistorian, työehtosopimus- ja omien lisien asetukset, vuosikohtaiset tulorajat, sivukulu-, AY-/kassamaksu- ja palkanmaksupäiväasetukset, jaksopoikkeukset, toivepohjat ja yksikköyhdistämiset), muistiinpanonsa, saldopohjansa sekä vuosi- ja leimausarkistonsa paikallisena JSON-varmuuskopiona – tiedosto ei koskaan sisällä salasanoja, käyttäjätunnuksia tai istuntoevästeitä – ja tarkastella varmuuskopion sisältöä ennen palautusta. Tuonnissa tiedoston koko (enintään 10 Mt), sovellustunniste ja formaattiversio tarkistetaan paikallisesti, ja kalenterisynkronointi sekä omien menojen tarkistus pidetään pois päältä, jos laitekohtaisia kalenteri-ID:itä ei vielä ole valittu. Käyttäjä voi myös kopioida OmaVero-matkakuluyhteenvedon laitteen leikepöydälle tai jakaa työvuoro- ja vuosikoosteita PDF- tai PNG-muodossa. Väliaikaiset jakotiedostot luodaan sovelluksen omaan välimuistiin (`FileProvider`), jaetaan vain käyttäjän valitsemalle kohteelle ja vanhat jakotiedostot siivotaan automaattisesti.

## Käyttöoikeudet

* **Kalenteri (`READ_CALENDAR`, `WRITE_CALENDAR`):** Valinnainen lupa kahdelle toisistaan riippumattomalle toiminnolle. Työvuorosynkronoinnissa sovellus lukee ja kirjoittaa merkintöjä vain käyttäjän valitsemaan kohdekalenteriin työvuorojen ja lomien vientiä sekä muutosten perumista varten. Erikseen käyttöönotettavassa *Omat menot toiveiden tukena* -toiminnossa sovellus lukee paikallisesti (pelkällä `READ_CALENDAR`-luvalla) vain käyttäjän valitsemien kalenterien tapahtumia näyttääkseen tiedotteissa ja lukkiutuvilla jaksoilla mahdolliset päällekkäiset menot; näitä kalenterimerkintöjä ei tallenneta sovellukseen eikä välitetä ulkopuolelle.
* **Ilmoitukset ja hälytykset (`POST_NOTIFICATIONS`, `SCHEDULE_EXACT_ALARM`, `POST_PROMOTED_NOTIFICATIONS`, `RECEIVE_BOOT_COMPLETED`, `VIBRATE`):** Käytetään paikallisesti työvuorojen leimausmuistutuksiin, unohtuneen leimauksen vahtiin, toiveiden käsittelyilmoituksiin, kalenterimuutosilmoituksiin, vuosittaisiin verokorttimuistutuksiin sekä Android 16+ Live Updates -lähtölaskentailmoituksiin.
* **Verkkoyhteys (`INTERNET`):** Sovellus (mukaan lukien käyttöönottoapurin automaattinen yhteystesti, vuorohistorian, aktiivisten toiveiden ja lomakepohjan taustaesihaku sekä monivuoropäivien yksikköhaku) kommunikoi suoraan käyttäjän oman organisaation Numeron WFM -järjestelmän kanssa yksinomaan salatun HTTPS-yhteyden yli (`usesCleartextTraffic="false"`) ilman välikäsiä tai kehittäjän omia palvelimia.

## Google Play -palvelut

Sovellus voi tarkistaa saatavilla olevat sovelluspäivitykset Google Playsta (Google Play In-App Updates) ja tarjoaa halukkaille vapaaehtoisen kertaluonteisen kehitystuen Google Play Billing -laskutuksen kautta. Mahdolliset vapaaehtoiset tukimaksut käsittelee Google Play oman tietosuojakäytäntönsä mukaisesti, eikä kehittäjä saa käyttäjän maksutietoja.

Sovellus ei sisällä mainoksia eikä käytä analytiikka-, telemetria- tai seurantatyökaluja. Sovellus on tarkoitettu työikäisille käyttäjille, eikä sitä ole suunnattu lapsille.

## Tietojen poistaminen

Käyttäjä voi poistaa kaikki laitteelle tallennetut tiedot, välimuistit, vuosi- ja leimausarkistot, saldohistorian ja kirjautumistiedot milloin tahansa:

1. Sovelluksen sisältä: **Asetukset → Yleiset → Poista kaikki tietoni sovelluksesta** (samalla voi halutessaan poistaa sovelluksen Google-kalenteriin lisäämät tulevat merkinnät).
2. Laitteen asetuksista tyhjentämällä sovelluksen tiedot tai poistamalla sovelluksen laitteesta.

## Yhteystiedot

* **Sovellus:** Numeron Vuorovahti (`com.numeron_vuorovahti`)
* **Kehittäjä:** Musju
* **Sähköposti:** jukka.mustonen[at]gmail.com
* **Päivitetty:** 1.1.2027

---

# Privacy Policy – Numeron Vuorovahti

*Last updated: January 1, 2027*

Numeron Vuorovahti is an independent, unofficial third-party client application. The app does not collect, store on developer servers, or share users' personal data with the developer or third parties.

## Data Processed & Local Storage

* **Login credentials and session cookies:** Your username, password, and session data are stored exclusively on your own device encrypted with hardware-backed `Android Keystore` (AES-256-GCM). Cloud backups and device-to-device data transfers are disabled (`allowBackup="false"`), and this data cannot be accessed from outside the app.
* **Local cache, yearly archive, and settings:** Work shifts (including unit details for multi-shift days), stamp history, shift requests, saved request templates, bulletins, 3-week period balance baselines, personal day notes and compensations, the persistent yearly shift archive (`vv_yearly_archive.json`), the persistent local stamp archive (`vv_stamp_archive.json`), yearly schedule change log, commute distances (the commute map's starting city is inferred locally from your organization address or unit names without location permissions), unit merges, optional salary history, service time, experience bonus, collective agreement profile, custom allowance rules, fringe benefits, per-year tax rate history and annual tax income limits, statutory deduction, union/fund fee, payday and payout schedule, work-time percentage history and period overrides, tax card reminder state, career history prompt dismissal state, and setup wizard state are stored solely in the app's private on-device storage. All salary, deduction, income limit, and net estimates — including the yearly report's deductions & net card, the 45% past-year tax coverage threshold, and the current-year fun money counter — are computed strictly on-device; optional Career summary lifetime euro estimates and salary progression are computed solely from the user's own entered salary history (or an annual raise interpolation between starting and latest salary).
* **Local backups, clipboard, and exports:** You may optionally export your settings (including salary, tax, collective agreement and custom allowance settings, annual tax income limits, statutory deduction, union/fund fee, payday, payout schedule, and work-time percentage history, period overrides, request templates, and unit merges), notes, balance baselines, and yearly and stamp archives as a local JSON backup — never including passwords, usernames, or session cookies — and preview its contents before restoring. Imports enforce a 10 MB size bound, app identifier, and format version check locally, and keep calendar sync and conflict checking disabled until device-specific calendar IDs are chosen on the device. You may also copy a tax commute summary to the device clipboard or export shift schedules and yearly reports as PDF or PNG files. Temporary share files are created in the app's private cache (`FileProvider`), shared only with the target you choose, and cleaned up automatically.

## Permissions

* **Calendar (`READ_CALENDAR`, `WRITE_CALENDAR`):** Optional permission for two independent features. When shift sync is enabled, the app reads and writes entries solely in the user's chosen target calendar to synchronize work shifts and leave and to manage or revert synced changes. When the separate *Personal events for requests* option is explicitly enabled, the app locally reads (`READ_CALENDAR` only) events from the user's selected calendar(s) to display scheduling conflicts in bulletins and upcoming locking periods; those calendar events are never stored by the app or transmitted externally.
* **Notifications and alarms (`POST_NOTIFICATIONS`, `SCHEDULE_EXACT_ALARM`, `POST_PROMOTED_NOTIFICATIONS`, `RECEIVE_BOOT_COMPLETED`, `VIBRATE`):** Used locally for shift stamp reminders, the forgot-to-stamp safety check, processed request alerts, calendar change alerts, annual tax card update reminders, and Android 16+ Live Updates countdown notifications.
* **Network access (`INTERNET`):** The app — including the setup wizard's automatic connection test, background shift history, active requests and form template prefetch, and unit enrichment for multi-shift days — communicates directly with your organization's Numeron WFM system strictly over encrypted HTTPS (`usesCleartextTraffic="false"`), with no intermediaries or developer-operated servers.

## Google Play Services

The app may check for available app updates via Google Play (In-App Updates) and offers optional, voluntary one-time support tips processed via Google Play Billing. Any voluntary payments are handled solely by Google Play under its privacy policy, and the developer does not receive your payment details.

The app contains no advertisements and does not use analytics, telemetry, or tracking tools. The app is intended for working-age users and is not directed at children.

## Data Deletion

You can delete all locally stored data, caches, yearly and stamp archives, balance history, and login credentials at any time:

1. Inside the app: **Settings → General → Delete all my data from the app** (with an option to also remove upcoming events synced to Google Calendar).
2. Via Android device settings by clearing app storage or uninstalling the application.

## Contact Information

* **Application:** Numeron Vuorovahti (`com.numeron_vuorovahti`)
* **Developer:** Musju
* **Email:** jukka.mustonen[at]gmail.com
* **Last updated:** January 1, 2027
