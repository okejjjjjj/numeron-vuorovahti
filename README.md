<img width="30%" alt="ce6afa41-f027-45d4-b00d-bf38bf814866-1_all_7070" src="https://github.com/user-attachments/assets/afea843b-0c23-4729-9201-29de75a930a2" />
<img width="30%" alt="ce6afa41-f027-45d4-b00d-bf38bf814866-1_all_7072" src="https://github.com/user-attachments/assets/14d7f51d-3556-4ad8-802c-7c8f3040380e" />
<img width="30%" alt="ce6afa41-f027-45d4-b00d-bf38bf814866-1_all_7071" src="https://github.com/user-attachments/assets/65fd8a3f-0224-4684-9fbb-6d8088a13d16" />

# Numeron Vuorovahti

Moderni ja kevyt Android-sovellus Numeron WFM -työaikaseurantaan. Numeron Vuorovahti nopeuttaa työaikaleimauksia, synkronoi työvuorot ja lomat Google Kalenteriin sekä kokoaa työvuorot, saldot, lisät, toiveet ja vuositilastot selkeään natiivikäyttöliittymään.

**Saatavilla Google Playssa:** [Numeron Vuorovahti Google Play -kaupassa](https://play.google.com/store/apps/details?id=com.numeron_vuorovahti)

## Tärkeimmät ominaisuudet

* **Dynaaminen organisaatiotuki ja demotila:** Toimii millä tahansa Numeron WFM -alustalla syöttämällä organisaation osoite tai tunnus asetuksista (esim. `demo` tai `https://demo.numeronwfm.com`). Sisäänrakennetulla demotilalla sovellusta voi kokeilla ilman oikeita tunnuksia.
* **Natiivi työaikaleimaus:** Leimaa sisään ja ulos, valitse syykoodi, lisää lisätieto, muokkaa leimauksia tai lisää puuttuvia leimauksia suoraan sovelluksesta. Sisältää suojat vahinkotuplaleimauksia ja ennenaikaista leimausta vastaan, pystyaikajanan viimeisimmille leimauksille sekä ulosleimausnapin rauhoittavan harmaannuksen 1,5 h saakka ennen vuoron loppua.
* **Työvuorokalenteri, jaksot, kuormitus ja saldoseuranta:** Kuukausi- ja viikkonäkymä, 3 viikon jaksot, jakson kuormitusmittari, tuntisaldon vertailu julkaistuun jaksoon (ml. hyvitetty sairausloma `+SL`), SOTE-TES-haittatyölisät ja todellinen keskituntiansio (KTA), Suomen arkipyhät, lyhyen lepoajan (< 11 h) varoitus, muun yksikön vuorojen korostus, pikahakusuodattimet (vapaat viikonloput, 3+ pv vapaat, yöputket, vapaat pyhät) sekä jakson tai kuukauden jakaminen kuvana (PNG) tai tekstinä.
* **Toiveet, muiden toiveet ja tiedotteet:** Selaa, lisää, muokkaa ja poista työvuoro- ja lomatoiveita kuukausiryhmittelyllä ja osumaprosentilla, näe muiden jättämät toiveet julkaisemattomilla jaksoilla ruuhkakorostuksineen sekä lue Numeronin tiedotteet automaattisella toiveiden jättöajan tunnistuksella.
* **Vuosikooste, Hall of Fame ja mitalit:** Pysyvä paikallinen vuosiarkisto, 24 tunnin vuorokello, 52 viikon vuoden värikartta, listojen elämisindeksi, työmatkojen OmaVero-yhteenveto ja Suomen matkakartta, pyhä- ja saavutusmitalit kunnianauhoineen, kaikkien aikojen Hall of Fame sekä CSV-, PDF- ja anonyymi "Vuosi kuvana" PNG-vienti.
* **Automaattinen kalenterisynkronointi:** Vie tulevat työvuorot ja monipäiväiset lomat valittuun Google Kalenteriin. Tukee jaettujen kalenterien henkilötunnistetta sekä synkronoitujen muutosten tarkastelua, muokkausta ja perumista.
* **Älykkäät muistutukset, turvavahti ja pikaleimaus:** Ennakkomuistutukset ennen vuoron alkua ja loppua, *"Unohditko leimata?"* -turvavahti, pikaleimaus suoraan ilmoituksesta, aloitusnäytön widget, pika-asetusten ruutu (Quick Settings Tile) sekä Android 16+ Live Updates -lähtölaskentailmoitus.
* **Teemat, kielet ja paikallinen varmuuskopiointi:** Järjestelmä-, Vaalea-, Tumma- ja AMOLED-teemat, valittavat vuorovärit ja sävytetyt/täytetyt vuoropalkit, suomen- ja englanninkielinen käyttöliittymä sekä asetusten, muistiinpanojen, saldopohjien ja vuosiarkiston paikallinen JSON-varmuuskopiointi.
* **Tietoturva ja yksityisyys:** Kirjautumistiedot ja istuntoevästeet tallennetaan vain käyttäjän omalle laitteelle laitteistopohjaisella Android Keystore AES-256-GCM -salauksella, ja pilvivarmuuskopiointi on estetty.

## Teknologiat ja vaatimukset

* **Android:** Android 8.0 (API 26) tai uudempi (kohde-SDK Android 16 / API 36)
* **Kieli:** Kotlin & Kotlin Coroutines
* **Käyttöliittymä:** Natiivit Android-näkymät (`AndroidX AppCompat`, `Core KTX`, `SwipeRefreshLayout`)
* **Taustatehtävät & verkko:** `AndroidX WorkManager`, `Jsoup`, HTTPS-istunnot
* **Tietoturva:** Natiivi `Android Keystore` (`AES-256-GCM`)
* **Google Play -integraatiot:** Google Play In-App Updates & vapaaehtoinen kertaluonteinen kehitystuki (Google Play Billing)

## Tietosuoja ja vastuuvapauslauseke

Katso yksityiskohtainen tietosuojaseloste: [privacy.md](privacy.md).

Numeron Vuorovahti on itsenäinen, epävirallinen kolmannen osapuolen asiakassovellus. Sovellus ei ole millään tavalla sidoksissa Vismaan, Numeroniin tai muihin tahoihin, eikä se kerää tai välitä käyttäjätietoja kehittäjälle tai kolmansille osapuolille.
