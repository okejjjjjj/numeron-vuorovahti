# Tietosuojaseloste – Numeron Vuorovahti

*Päivitetty: 6.12.2026*  
*English version below — [Privacy Policy](#privacy-policy--numeron-vuorovahti)*

Numeron Vuorovahti on itsenäinen kolmannen osapuolen asiakassovellus. Sovellus ei kerää, tallenna omille palvelimille tai luovuta käyttäjien henkilökohtaisia tietoja kehittäjälle tai kolmansille osapuolille.

## Käsiteltävät tiedot ja paikallinen tallennus

* **Kirjautumistiedot ja istuntoevästeet:** Käyttäjätunnus, salasana ja kirjautumisistunto tallennetaan ainoastaan käyttäjän omalle laitteelle salatussa muodossa (`Android Keystore` / `EncryptedSharedPreferences`, AES-256). Sovelluksen pilvivarmuuskopiointi ja laitesiirto on estetty (`allowBackup="false"`), eikä tietoihin ole pääsyä sovelluksen ulkopuolelta.
* **Paikallinen välimuisti ja asetukset:** Työvuorot, leimaushistoria, toiveet, tiedotteet, 3 viikon jaksojen saldovertailut sekä sovelluksen asetukset tallennetaan vain laitteen yksityiseen sovellusmuistiin käyttökokemuksen ja muistutusten toiminnan varmistamiseksi.
* **Jaettavat työvuorolistat:** Jos käyttäjä jakaa työvuorolistansa kuvana (PNG), väliaikainen kuvatiedosto luodaan sovelluksen omaan välimuistiin (`FileProvider`) ja jaetaan vain käyttäjän valitsemalle kohteelle. Vanhat väliaikaiset jakokuvat poistetaan automaattisesti.

## Käyttöoikeudet

* **Kalenteri (`READ_CALENDAR`, `WRITE_CALENDAR`):** Valinnainen lupa. Sovellus lukee ja kirjoittaa merkintöjä vain käyttäjän valitsemaan kalenteriin työvuorojen ja lomien synkronointia sekä muutosten hallintaa ja perumista varten.
* **Ilmoitukset ja hälytykset (`POST_NOTIFICATIONS`, `SCHEDULE_EXACT_ALARM`, `POST_PROMOTED_NOTIFICATIONS`, `RECEIVE_BOOT_COMPLETED`, `VIBRATE`):** Käytetään paikallisesti työvuorojen leimausmuistutuksiin, *"Unohditko leimata?"* -turvavahtiin, toiveiden käsittelyilmoituksiin, kalenterimuutosilmoituksiin sekä Android 16+ Live Updates -lähtölaskentailmoituksiin.
* **Verkkoyhteys (`INTERNET`):** Sovellus kommunikoi suoraan käyttäjän organisaation Numeron WFM -järjestelmän kanssa yksinomaan salatun HTTPS-yhteyden yli (`usesCleartextTraffic="false"`) ilman välikäsiä tai kehittäjän omia palvelimia.

## Google Play -palvelut

Sovellus voi tarkistaa saatavilla olevat sovelluspäivitykset Google Playsta (Google Play In-App Updates) ja tarjoaa halukkaille vapaaehtoisen kertaluonteisen kehitystuen Google Play Billing -laskutuksen kautta. Mahdolliset vapaaehtoiset tukimaksut käsittelee Google Play oman tietosuojakäytäntönsä mukaisesti, eikä kehittäjä saa käyttäjän maksutietoja.

Sovellus ei sisällä mainoksia eikä käytä analytiikka-, telemetria- tai seurantatyökaluja. Sovellus on tarkoitettu työikäisille käyttäjille, eikä sitä ole suunnattu lapsille.

## Tietojen poistaminen

Käyttäjä voi poistaa kaikki laitteelle tallennetut tiedot, välimuistit, saldohistorian ja kirjautumistiedot milloin tahansa:

1. Sovelluksen sisältä: **Asetukset → Yleiset → Poista kaikki tietoni sovelluksesta** (samalla voi halutessaan poistaa sovelluksen Google Kalenteriin lisäämät tulevat merkinnät).
2. Laitteen asetuksista tyhjentämällä sovelluksen tiedot tai poistamalla sovelluksen laitteesta.

## Yhteystiedot

* **Sovellus:** Numeron Vuorovahti (`com.numeron_vuorovahti`)
* **Kehittäjä:** Musju
* **Sähköposti:** jukka.mustonen[at]gmail.com
* **Päivitetty:** 6.12.2026

---

# Privacy Policy – Numeron Vuorovahti

*Last updated: December 6, 2026*

Numeron Vuorovahti is an independent third-party client application. The app does not collect, store on developer servers, or share users' personal data with the developer or third parties.

## Data Processed & Local Storage

* **Login credentials and session cookies:** Your username, password, and session data are stored exclusively on your own device in encrypted form (`Android Keystore` / `EncryptedSharedPreferences`, AES-256). Cloud backups and device-to-device data transfers are disabled (`allowBackup="false"`), and this data cannot be accessed from outside the app.
* **Local cache and settings:** Work shifts, stamp history, shift requests, bulletins, 3-week period balance baselines, and app preferences are stored solely in the app's private on-device storage to provide fast loading and local reminders.
* **Shared schedules:** When you choose to share a schedule as an image (PNG), a temporary file is generated in the app's private cache (`FileProvider`) and shared only with the target you select. Old temporary share images are cleaned up automatically.

## Permissions

* **Calendar (`READ_CALENDAR`, `WRITE_CALENDAR`):** Optional permission. The app reads and writes entries solely in the calendar selected by the user to synchronize work shifts and leave, and to manage or revert synced changes.
* **Notifications and alarms (`POST_NOTIFICATIONS`, `SCHEDULE_EXACT_ALARM`, `POST_PROMOTED_NOTIFICATIONS`, `RECEIVE_BOOT_COMPLETED`, `VIBRATE`):** Used locally for shift stamp reminders, the forgot-to-stamp safety check, processed request alerts, calendar change alerts, and Android 16+ Live Updates countdown notifications.
* **Network access (`INTERNET`):** The app communicates directly with your organization's Numeron WFM system strictly over encrypted HTTPS (`usesCleartextTraffic="false"`), with no intermediaries or developer-operated servers.

## Google Play Services

The app may check for available app updates via Google Play (In-App Updates) and offers optional, voluntary one-time support tips processed via Google Play Billing. Any voluntary payments are handled solely by Google Play under its privacy policy, and the developer does not receive your payment details.

The app contains no advertisements and does not use analytics, telemetry, or tracking tools. The app is intended for working-age users and is not directed at children.

## Data Deletion

You can delete all locally stored data, caches, balance history, and login credentials at any time:

1. Inside the app: **Settings → General → Delete all my data from the app** (with an option to also remove upcoming events synced to Google Calendar).
2. Via Android device settings by clearing app storage or uninstalling the application.

## Contact Information

* **Application:** Numeron Vuorovahti (`com.numeron_vuorovahti`)
* **Developer:** Musju
* **Email:** jukka.mustonen[at]gmail.com
* **Last updated:** December 6, 2026
