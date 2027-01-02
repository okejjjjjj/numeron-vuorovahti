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

* **Vaiheittainen käyttöönottoapuri ja demotila:** Ensikäynnistyksellä avautuva 6-vaiheinen käyttöönottoapuri (aloitusruudun lisäksi) opastaa läpi teeman ja kielen valinnan, organisaatioyhteyden automaattisen vahvistuksen (*Jatka*-napilla), valinnaisen vuorohistorian (oletuksena kuluva vuosi + 2 edellistä vuotta) ja toiveiden taustahaun, kalenteriasetusten (automaattisilla kotiyksikköehdotuksilla), ilmoitusten sekä valinnaisen palkka-, työkokemus-, netto- ja palkanmaksuarvion (tarkemmat säädöt avattavan osion takana). Sisältää varmennettujen Numeron WFM -organisaatioiden pikavalitsimen (*LUVN, Mehiläinen, Oma Häme, Pirha, Päijät-Häme, Siun sote, Treili* + *Muu organisaatio*), toimii millä tahansa Numeron WFM -alustalla, sisältää sisäänrakennetun demotilan ilman oikeita tunnuksia sekä lyhennetyn 4-vaiheisen palautuspolun paikalliselle JSON-varmuuskopiolle heti aloitusruudusta.
* **Natiivi työaikaleimaus:** Leimaa sisään ja ulos, valitse syykoodi, lisää lisätieto, muokkaa leimauksia tai lisää puuttuvia leimauksia suoraan sovelluksesta. Sisältää suojat vahinkotuplaleimauksia ja ennenaikaista leimausta vastaan, päivän omat muistiinpanot, kertakorvaukset ja Numeron-kommentit suoraan vuorokortissa sekä pystyaikajanan viimeisimmille leimauksille.
* **Työvuorokalenteri, jaksot, kuormitus ja saldoseuranta:** Kuukausi-, viikko- ja kaksipaneelinen vaakanäkymä, ylärivin *Tänään*-paluupilleri, päiväsolun pitkän painalluksen pikavalikko (muistiinpano, korvaus, toive), 3 viikon jaksot merkittyinä ja pyyhkäistävällä jaksokortilla, peräkkäisten vuoronpätkien yhdistäminen ja todellisten yksiköiden automaattinen rikastus, jakson kuormitusmittari, hyväksyttyjen leimausten tuntisaldon vertailu julkaistuun alkuperäiseen jaksoon, päiväkohtaiset muistiinpanot ja kertakorvaukset, Suomen arkipyhät, lyhyen lepoajan (< 11 h) varoitus, tilipäivämerkinnät kalenterissa (`€` ja tilipäivämerkintä), muun yksikön vuorojen korostus (huomioi yhdistetyt vanhat yksikkönimet kaikissa näkymissä), pikahakusuodattimet (vapaat viikonloput, 3+ pv vapaat, yöputket, vapaat pyhät) sekä jakson tai kuukauden jakaminen kuvana (PNG) tai tekstinä.
* **Palkka-, netto-, palkanmaksu-, ylityö- ja loma-arviot (valinnainen):** Selkeisiin kortteihin jäsennetyt palkka-asetukset (*Peruspalkka ja työaika*, *Työehtosopimus ja lisät*, *Verotus ja pidätykset*, *Palkanmaksu ja lisät*, *Palvelusaika ja lomaraha*, *Työsuhde-edut*). Valittavat työehtosopimukset (**SOTE-TES / HYVTES / KVTES**, **SOSTES**, **TPTES**) sekä muokattavat **Omat lisät** (`%` tuntipalkasta tai kiinteä `€/h` omilla kellonajoilla ja aattolisällä), todellinen keskituntiansio (KTA), aiempien vuosien palkkahistoria ja useiden palkankorotusten hallinta (kesken kuun alkavien korotusten päiväsuhteutuksella), vuosikohtainen veroprosenttihistoria (menneillä vuosilla nettoarvio näytetään vain yli 45 % kattavuudella), seuraavan vuoden verokortin ennakkosyöttö marras–joulukuussa ja joulukuun muistutus, valinnainen verokortin vuositulorajan seuranta ylitysennusteineen (myös PDF-koosteessa), lakisääteiset sivukulut, AY-/kassamaksu (`%` tai `€/kk`) ja valinnaiset työsuhde-edut (esim. työsuhdepyörä, puhelin-, lataus-, matkalippu-, auto- tai lounasetu voimassaoloaikoineen), muokattava palkanmaksupäivä ja 3 viikon jaksojen maksuaikataulu (ml. jaksokohtainen maksupäivävalitsin lisäkortissa), osa-aikainen työaikaprosentti, lisätyö- ja ylityöarvio, palvelusaika-asetus (alkupäivä tai kertynyt aika haluttuna päivänä), automaattinen lomarahaporras, valinnainen työkokemuslisän laskenta peruspalkkaan (tuntipalkkaesikatselulla lisän kanssa) sekä lomapalkan lisäys. Palkka-asetuksiin pääsee kohdasta *Asetukset → Yleiset → Palkka ja lisät* sekä suoraan kuukausi- ja jaksokorttien *Muokkaa palkkaa* -painikkeesta.
* **Toiveet, muiden toiveet ja tiedotteet:** Selaa, lisää, muokkaa ja poista työvuoro- ja lomatoiveita kuukausiryhmittelyllä, 2-palstaisella ja päiväkohtaisesti suodatetulla toivetyypin valitsimella, osumaprosentilla ja tallennettavilla toivepohjilla, näe muiden esittämien toiveiden määrä julkaisemattomilla jaksoilla ruuhkakorostuksineen sekä lue Numeronin tiedotteet automaattisella toiveiden jättöajan tunnistuksella.
* **Vuosikooste, Urakooste, huvirahalaskuri ja mitalit:** Pysyvä paikallinen vuosi- ja leimausarkisto, vaakapyyhkäisy vuosien vaihtoon, 12 teemasävytettyä vuoden ja koko uran profiilikorttia animoiduilla maskoteilla sekä alkuvuoden mysteerikortti, 24 tunnin vuorokello, 52 viikon vuoden värikartta, vahvin ja kevyin 3 viikon jakso, vuoden pisimmät aamu-, ilta- ja yövuoroputket, leimaustarkkuus (±5 min, näytetään vähintään 15 vuoron otannalla), listojen elämisindeksi, työmatkojen OmaVero-yhteenveto, yksiköiden yhdistäminen ja 3-tasoinen työmatkakartta (Suomi / Eurooppa / Maailma) dynaamisella lähtökaupungilla ja kokonaiskilometreillä, erillinen *Arvioidut pidätykset ja netto* -kortti verokortin tulorajan seurannalla, pyhä- ja saavutusmitalit, koko uran Urakooste (vaihdettava vuosikaavion mittari: *Työtunnit* / *Lisätunnit* / *Sairauspäivät* / *Tulot (€)*, koko uran arvioidut palkkatulot ja samojen kuukausien euromääräinen vuosivertailu (`+ / − €`), koko uran lisät ja euroarviot palkkahistorian tai alku- ja nykypalkan vuotuisen korotusarvion perusteella, laajennetut putki- ja jaksoennätykset sekä valinnainen *Palkkakehitys*-kaavio keskimääräisellä vuosikasvulla) sekä kuluvan vuoden huvirahalaskuri. Tukee PDF-vientiä ja anonyymiä "Vuosi kuvana" PNG-vientiä.
* **Automaattinen kalenterisynkronointi ja omien menojen tarkistus:** Vie tulevat työvuorot ja monipäiväiset lomat valittuun Google-kalenteriin, ja tukee jaettujen kalenterien henkilötunnistetta sekä synkronoitujen muutosten tarkastelua, muokkausta ja perumista. Erikseen käyttöönotettavalla *Omat menot toiveiden tukena* -toiminnolla sovellus tarkistaa valitsemistasi kalentereista (pelkällä lukuoikeudella) päällekkäiset menot tiedotteisiin ja lukkiutuville jaksoille.
* **Älykkäät muistutukset, vahti ja pikaleimaus:** Ennakkomuistutukset ennen vuoron alkua ja loppua, unohtuneen leimauksen vahti, ilmoitusasetusten liikennevalokortti (*Korjaa nyt* -painikkeella), pikaleimaus suoraan ilmoituksesta, joulukuun kertaluonteinen verokorttimuistutus, kaksi aloitusnäytön widgettiä (seuraava vuoro + pikaleimaus ja 7 päivän viikkonauha, lisättävissä suoraan asetuksista yhdellä napautuksella), pika-asetusten ruutu (Quick Settings Tile) sekä Android 16+ Live Updates -lähtölaskentailmoitus.
* **Teemat, kielet, 2-palstaiset vaaka-asetukset ja paikallinen varmuuskopiointi:** Auto-, Vaalea-, Tumma- ja AMOLED-teemat, vaakatasossa kahteen palstaan jakautuvat asetukset, valittavat vuorovärit sekä pehmeät ja täytetyt vuoropalkit, suomen- ja englanninkielinen käyttöliittymä sekä asetusten, TES- ja omien lisien, palkka-, vero-, tuloraja-, maksupäivä- ja työaikaprosenttihistorian, jaksopoikkeusten, toivepohjien, yksikköyhdistämisten, muistiinpanojen, saldopohjien sekä vuosi- ja leimausarkiston paikallinen JSON-varmuuskopiointi (enintään 10 Mt, sovellus- ja versiotarkistuksella sekä automaattisella kalenterisynkronoinnin suojauksella laitetta vaihtaessa).
* **Tietoturva ja yksityisyys:** Kirjautumistiedot ja istuntoevästeet tallennetaan vain käyttäjän omalle laitteelle laitteistopohjaisella Android Keystore AES-256-GCM -salauksella, ja pilvivarmuuskopiointi on estetty.
<img width="49%" alt="13468" src="https://github.com/user-attachments/assets/88f6fb73-559f-4528-acbc-d99c38c44230" />
<img width="49%" alt="13469" src="https://github.com/user-attachments/assets/cdae339e-fa57-48ff-868c-67446c24b2a7" />


## Teknologiat ja vaatimukset

* **Android:** Android 8.0 (API 26) tai uudempi (kohde-SDK Android 16 / API 36, reunasta reunaan -tuki)
* **Kieli:** Kotlin & Kotlin Coroutines
* **Käyttöliittymä:** Natiivit Android-näkymät (`AndroidX AppCompat`, `Activity KTX`, `Core KTX`, `SwipeRefreshLayout`)
* **Taustatehtävät & verkko:** `AndroidX WorkManager`, `OkHttp` (HTTP/2 & yhteyspooli), `Jsoup`, HTTPS-istunnot
* **Tietoturva:** Natiivi `Android Keystore` (`AES-256-GCM`)
* **Google Play -integraatiot:** Google Play In-App Updates & vapaaehtoinen kertaluonteinen kehitystuki (Google Play Billing)

## Muut projektit

* **[Kaunokki](https://github.com/okejjjjjj/Kaunokki):** Paikallisesti toimiva Daisy Family -client lapsiperheiden ja vuorotyöläisten arkeen – helpottaa päiväkodin hoitoaikojen suunnittelua ja varaamista, tuo kuntien Aromi-ruokalistat suoraan puhelimeen ja tukee vuorotyön arjen hallintaa samaan yksityisyys edellä -henkeen kuin Numeron Vuorovahti.

## Tietosuoja ja vastuuvapauslauseke

Katso yksityiskohtainen tietosuojaseloste: [PRIVACY.md](PRIVACY.md).

Numeron Vuorovahti on itsenäinen, epävirallinen kolmannen osapuolen asiakassovellus. Sovellus ei ole sidoksissa Vismaan, Numeroniin tai muihin järjestelmäntoimittajiin, eikä se kerää tai välitä käyttäjätietoja kehittäjälle tai kolmansille osapuolille.
