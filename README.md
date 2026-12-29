<img width="100%" alt="Numeron Vuorovahti" src="https://github.com/user-attachments/assets/0fb4241d-4230-47a7-a9f4-98699f899602" />

# Numeron Vuorovahti

> **Huom:** Itsenäinen, epävirallinen kolmannen osapuolen asiakassovellus. Sovellus ei ole sidoksissa Vismaan, Numeroniin tai muihin järjestelmäntoimittajiin, eikä se kerää tai välitä käyttäjätietoja kehittäjälle tai kolmansille osapuolille.

Moderni ja kevyt Android-sovellus Numeron WFM -työaikaseurantaan. Numeron Vuorovahti nopeuttaa työaikaleimauksia, synkronoi työvuorot ja lomat Google-kalenteriin sekä kokoaa työvuorot, saldot, lisät, nettoarviot, palkanmaksun ennakkoarviot, työaikaprosentit, toiveet ja vuositilastot selkeään natiivikäyttöliittymään.

**Saatavilla Google Playssa:** [Numeron Vuorovahti Google Play -kaupassa](https://play.google.com/store/apps/details?id=com.numeron_vuorovahti)  
**Julkaisuhistoria:** [changelog.md](changelog.md)

<p align="center">
  <img width="32%" alt="Leimausnäkymä" src="https://github.com/user-attachments/assets/b327387d-3718-429e-bf74-d58c7daef513" />
  <img width="32%" alt="Työvuorokalenteri" src="https://github.com/user-attachments/assets/8d14330b-7ff0-49c1-acd0-70434eeccd72" />
  <img width="32%" alt="Toiveet-näkymä" src="https://github.com/user-attachments/assets/d6aa7845-9409-40f0-8bd8-910008f5e809" />
</p>

## Tärkeimmät ominaisuudet

* **Vaiheittainen käyttöönottoapuri ja demotila:** Ensikäynnistyksellä avautuva 7-vaiheinen käyttöönottoapuri opastaa läpi teeman ja kielen valinnan, organisaatioyhteyden automaattisen vahvistuksen (*Jatka*-napilla), valinnaisen vuorohistorian ja toiveiden taustahaun, kalenteriasetusten (automaattisilla kotiyksikköehdotuksilla), ilmoitusten sekä valinnaisen palkka-, netto- ja palkanmaksuarvion (tarkemmat säädöt avattavan osion takana). Toimii millä tahansa Numeron WFM -alustalla (esim. `omaorganisaatio` tai `https://oma.numeronwfm.com`), sisältää sisäänrakennetun demotilan ilman oikeita tunnuksia sekä mahdollisuuden palauttaa paikallinen JSON-varmuuskopio heti aloitusruudusta.
* **Natiivi työaikaleimaus:** Leimaa sisään ja ulos, valitse syykoodi, lisää lisätieto, muokkaa leimauksia tai lisää puuttuvia leimauksia suoraan sovelluksesta. Sisältää suojat vahinkotuplaleimauksia ja ennenaikaista leimausta vastaan sekä pystyaikajanan viimeisimmille leimauksille.
* **Työvuorokalenteri, jaksot, kuormitus ja saldoseuranta:** Kuukausi-, viikko- ja kaksipaneelinen vaakanäkymä, 3 viikon jaksot merkittyinä, peräkkäisten vuoronpätkien yhdistäminen ja todellisten työpisteiden automaattinen rikastus, jakson kuormitusmittari, hyväksyttyjen leimausten tuntisaldon vertailu julkaistuun alkuperäiseen jaksoon, päiväkohtaiset muistiinpanot ja kertakorvaukset, Suomen arkipyhät, lyhyen lepoajan (< 11 h) varoitus, muun yksikön vuorojen korostus, pikahakusuodattimet (vapaat viikonloput, 3+ pv vapaat, yöputket, vapaat pyhät) sekä jakson tai kuukauden jakaminen kuvana (PNG) tai tekstinä.
* **Palkka-, netto-, palkanmaksu-, ylityö- ja loma-arviot (valinnainen):** SOTE-TES/HYVTES-haittatyölisät, todellinen keskituntiansio (KTA), palkkahistoria kesken vuoden voimaan tuleville palkankorotuksille sekä vanhojen laskelmien palkkaperustehuomautus, valinnainen veroprosentti, lakisääteiset sivukulut (TyEL, työttömyysvakuutus, päivärahamaksu) ja AY-/kassamaksu (`%` tai kiinteä `€/kk`) nettoarvioita varten, muokattava palkanmaksupäivä ja lisien maksuaikataulu (ml. jaksokohtaiset maksupäiväpoikkeukset) arvioidulle tilille (kuukauden yläkortti näyttää lisät ja arvioidun maksuajankohdan, palkanmaksukortti näyttää tilin, KTA:n ja palkkaperusteen), osa-aikainen työaikaprosentti ja jaksokohtainen tai toistaiseksi voimaan tuleva muutos (automaattisella julkaistun jakson tuntipoikkeaman huomautuksella), lisätyö- ja ylityöarvio, lomapalkan lisäys sekä lomaraha-arvio maksukuukausibannereineen. Palkka-asetuksiin pääsee suoraan päävalikosta (`≡`) sekä *Asetukset → Yleiset* -välilehdeltä.
* **Toiveet, muiden toiveet ja tiedotteet:** Selaa, lisää, muokkaa ja poista työvuoro- ja lomatoiveita kuukausiryhmittelyllä ja osumaprosentilla, näe muiden esittämien toiveiden määrä julkaisemattomilla jaksoilla ruuhkakorostuksineen sekä lue Numeronin tiedotteet automaattisella toiveiden jättöajan tunnistuksella.
* **Vuosikooste, Hall of Fame, huvirahalaskuri ja mitalit:** Pysyvä paikallinen vuosiarkisto, 24 tunnin vuorokello, 52 viikon vuoden värikartta, listojen elämisindeksi, työmatkojen OmaVero-yhteenveto, osastojen yhdistäminen ja Suomen matkakartta, erillinen *Arvioidut pidätykset ja netto* -kortti (vero, sivukulut, AY-/kassamaksu ja vuosinetto huomautuksineen), pyhä- ja saavutusmitalit, kaikkien aikojen Hall of Fame (ilman rahasummia) sekä kuluvan vuoden huvirahalaskuri (kahvit, pizzat, verokarhun lounaat, AY-/kassamaksu tai sivukulut). Tukee PDF-vientiä (rivitettyine huomautuksineen) ja anonyymiä "Vuosi kuvana" PNG-vientiä.
* **Automaattinen kalenterisynkronointi ja omien menojen tarkistus:** Vie tulevat työvuorot ja monipäiväiset lomat valittuun Google-kalenteriin, ja tukee jaettujen kalenterien henkilötunnistetta sekä synkronoitujen muutosten tarkastelua, muokkausta ja perumista. Erikseen käyttöönotettavalla *Omat menot toiveiden tukena* -toiminnolla sovellus tarkistaa valitsemistasi kalentereista (pelkällä lukuoikeudella) päällekkäiset menot tiedotteisiin ja lukittautuville jaksoille.
* **Älykkäät muistutukset, vahti ja pikaleimaus:** Ennakkomuistutukset ennen vuoron alkua ja loppua, unohtuneen leimauksen vahti, pikaleimaus suoraan ilmoituksesta, kaksi aloitusnäytön widgetiä (seuraava vuoro + pikaleimaus ja 7 päivän viikkonauha), pika-asetusten ruutu (Quick Settings Tile) sekä Android 16+ Live Updates -lähtölaskentailmoitus.
* **Teemat, kielet ja paikallinen varmuuskopiointi:** Auto-, Vaalea-, Tumma- ja AMOLED-teemat, valittavat vuorovärit sekä pehmeät ja täytetyt vuoropalkit, suomen- ja englanninkielinen käyttöliittymä sekä asetusten, palkka-, vero-, maksupäivä- ja työaikaprosenttihistorian, jaksopoikkeusten, yksikköyhdistämisten, muistiinpanojen, saldopohjien ja vuosiarkiston paikallinen JSON-varmuuskopiointi (enintään 10 Mt, sovellus- ja versiotarkistuksella sekä automaattisella kalenterisynkronoinnin suojauksella laitetta vaihtaessa).
* **Tietoturva ja yksityisyys:** Kirjautumistiedot ja istuntoevästeet tallennetaan vain käyttäjän omalle laitteelle laitteistopohjaisella Android Keystore AES-256-GCM -salauksella, ja pilvivarmuuskopiointi on estetty.
<img width="49%" alt="13468" src="https://github.com/user-attachments/assets/88f6fb73-559f-4528-acbc-d99c38c44230" />
<img width="49%" alt="13469" src="https://github.com/user-attachments/assets/cdae339e-fa57-48ff-868c-67446c24b2a7" />


## Teknologiat ja vaatimukset

* **Android:** Android 8.0 (API 26) tai uudempi (kohde-SDK Android 16 / API 36, reunasta reunaan -tuki)
* **Kieli:** Kotlin & Kotlin Coroutines
* **Käyttöliittymä:** Natiivit Android-näkymät (`AndroidX AppCompat`, `Activity KTX`, `Core KTX`, `SwipeRefreshLayout`)
* **Taustatehtävät & verkko:** `AndroidX WorkManager`, `Jsoup`, HTTPS-istunnot
* **Tietoturva:** Natiivi `Android Keystore` (`AES-256-GCM`)
* **Google Play -integraatiot:** Google Play In-App Updates & vapaaehtoinen kertaluonteinen kehitystuki (Google Play Billing)

## Tietosuoja ja vastuuvapauslauseke

Katso yksityiskohtainen tietosuojaseloste: [PRIVACY.md](PRIVACY.md).

Numeron Vuorovahti on itsenäinen, epävirallinen kolmannen osapuolen asiakassovellus. Sovellus ei ole sidoksissa Vismaan, Numeroniin tai muihin järjestelmäntoimittajiin, eikä se kerää tai välitä käyttäjätietoja kehittäjälle tai kolmansille osapuolille.
