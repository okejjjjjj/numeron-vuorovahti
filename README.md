<img width="100%" alt="13470" src="https://github.com/user-attachments/assets/0fb4241d-4230-47a7-a9f4-98699f899602" />


# Numeron Vuorovahti

`Itsenäinen, epävirallinen kolmannen osapuolen asiakassovellus. Sovellus ei ole millään tavalla sidoksissa Vismaan, Numeroniin tai muihin tahoihin, eikä se kerää tai välitä käyttäjätietoja kehittäjälle tai kolmansille osapuolille.`


Moderni ja kevyt Android-sovellus Numeron WFM -työaikaseurantaan. Numeron Vuorovahti nopeuttaa työaikaleimauksia, synkronoi työvuorot ja lomat Google Kalenteriin sekä kokoaa työvuorot, saldot, lisät, toiveet ja vuositilastot selkeään natiivikäyttöliittymään.

**Saatavilla Google Playssa:** [Numeron Vuorovahti Google Play -kaupassa](https://play.google.com/store/apps/details?id=com.numeron_vuorovahti)

<img width="1080" height="1920" alt="13465" src="https://github.com/user-attachments/assets/b327387d-3718-429e-bf74-d58c7daef513" />

## Tärkeimmät ominaisuudet

* **Dynaaminen organisaatiotuki ja demotila:** Toimii millä tahansa Numeron WFM -alustalla syöttämällä organisaation osoite tai tunnus asetuksista (esim. `demo` tai `https://demo.numeronwfm.com`). Sisäänrakennetulla demotilalla sovellusta voi kokeilla ilman oikeita tunnuksia.
* **Natiivi työaikaleimaus:** Leimaa sisään ja ulos, valitse syykoodi, lisää lisätieto, muokkaa leimauksia tai lisää puuttuvia leimauksia suoraan sovelluksesta. Sisältää suojat vahinkotuplaleimauksia ja ennenaikaista leimausta vastaan sekä pystyaikajanan viimeisimmille leimauksille.
* **Työvuorokalenteri, jaksot, kuormitus ja saldoseuranta:** Kuukausi- ja viikkonäkymä, 3 viikon jaksot merkittyinä, jakson kuormitusmittari, hyväksyttyjen leimausten tuntisaldon vertailu julkaistuun alkuperäiseen jaksoon, SOTE-TES-haittatyölisät ja todellinen keskituntiansio (KTA), Suomen arkipyhät, lyhyen lepoajan (< 11 h) varoitus, muun yksikön vuorojen korostus, pikahakusuodattimet (vapaat viikonloput, 3+ pv vapaat, yöputket, vapaat pyhät) sekä jakson tai kuukauden jakaminen kuvana (PNG) tai tekstinä.

<img width="1080" height="1920" alt="13464" src="https://github.com/user-attachments/assets/8d14330b-7ff0-49c1-acd0-70434eeccd72" />


* **Toiveet, muiden toiveet ja tiedotteet:** Selaa, lisää, muokkaa ja poista työvuoro- ja lomatoiveita kuukausiryhmittelyllä ja osumaprosentilla, näe muiden esittämien toiveiden määrä julkaisemattomilla jaksoilla ruuhkakorostuksineen sekä lue Numeronin tiedotteet automaattisella seuraavien toiveiden jättöajan tunnistuksella.

<img width="1080" height="1920" alt="13466" src="https://github.com/user-attachments/assets/d6aa7845-9409-40f0-8bd8-910008f5e809" />


* **Vuosikooste, Hall of Fame ja mitalit:** Pysyvä paikallinen vuosiarkisto, 24 tunnin vuorokello, 52 viikon vuoden värikartta, listojen elämisindeksi, työmatkojen OmaVero-yhteenveto ja Suomen matkakartta, pyhä- ja saavutusmitalit, kaikkien aikojen Hall of Fame sekä CSV-, PDF- ja anonyymi "Vuosi kuvana" PNG-vienti.
* **Automaattinen kalenterisynkronointi:** Vie tulevat työvuorot ja monipäiväiset lomat valittuun Google Kalenteriin. Tukee jaettujen kalenterien henkilötunnistetta sekä synkronoitujen muutosten tarkastelua, muokkausta ja perumista.
* **Älykkäät muistutukset, turvavahti ja pikaleimaus:** Ennakkomuistutukset ennen vuoron alkua ja loppua, *"Unohditko leimata?"* -turvavahti, pikaleimaus suoraan ilmoituksesta, aloitusnäytön widget, pika-asetusten ruutu (Quick Settings Tile) sekä Android 16+ Live Updates -lähtölaskentailmoitus.
* **Teemat, kielet ja paikallinen varmuuskopiointi:** Järjestelmä-, Vaalea-, Tumma- ja AMOLED-teemat, valittavat vuorovärit ja sävytetyt/täytetyt vuoropalkit, suomen- ja englanninkielinen käyttöliittymä sekä asetusten, muistiinpanojen, saldopohjien ja vuosiarkiston paikallinen JSON-varmuuskopiointi halutessa.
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
