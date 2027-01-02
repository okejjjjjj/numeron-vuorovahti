# Muutosloki – Numeron Vuorovahti

Tähän tiedostoon kootaan sovelluksen keskeisimmät uudistukset ja korjaukset.

---

## Versio 3.2.697

* **Työehtosopimukset, työkokemus ja omat lisät:** Valitse haittatyölisien laskentaan **SOTE-TES / HYVTES / KVTES**, **SOSTES**, **TPTES** tai muokattavat **Omat lisät** (`%` tuntipalkasta tai kiinteä `€/h`; toimii myös pelkille lisätunneille ilman euroarvioita). Syötä **palvelusaika** (käyttöönotossa täysinä vuosina, palkka-asetuksissa päivälleen) automaattista lomarahaporrasta ja valinnaista peruspalkkaan lisättävää työkokemuslisää varten reaaliaikaisella tuntipalkkaesikatselulla.
* **Palkka- ja verohistoria sekä tuloraja:** Aiempien vuosien palkkojen ja korotusten hallinta, vuosikohtainen veroprosenttihistoria, verokortin vuositulorajan seuranta ylitysennusteineen (myös PDF:ssä) sekä seuraavan vuoden verokortin ennakkosyöttö marras–joulukuussa, joulukuun muistutus sekä **työsuhde-edut** (esim. työsuhdepyörä, puhelin-, lataus- ja lounasetu voimassaoloaikoineen netto- ja tulorajalaskentaan).
* **Toivepohjat ja nopeampi kalenteri:** Tallennettavat toivepohjat yhden napautuksen täyttöön, toivelomakkeen tilapalkista suora kalenterilinkitys korostuksella, ylärivin *Tänään*-paluupilleri, päiväsolun pitkä painallus pikatoiminnoille sekä vaakapyyhkäisy ja nuoliselaus kuukausi- ja jaksokortissa sekä vuosikoosteessa.
* **Tilipäivämerkinnät ja yksiköiden yhdistäminen:** `€`-merkki maksupäiviin ja tilipäivämerkintä viikkonäkymään; yhdistetyt vanhat yksikkönimet toimivat nyt kaikissa näkymissä.
* **Vuoden ja koko uran profiilikortit:** Profiilikortti nostettu vuosikoosteen kärkeen teemasävytetyllä taustalla ja animoiduilla maskoteilla, 12 tasapainotettua profiilia erottuvuuspisteytyksellä ja toistovähennyksellä (mukana pyhäpäivien ja viikonloppujen kokonaismäärät, urakoosteen varianssitasapainotus sekä *Absurdien uratilastojen* arkkityyppien tasapainotus) ja alkuvuoden mysteerikortti, joka paljastuu maaliskuusta alkaen vähintään 25 vuorolla.
* **3-tasoinen työmatkakartta ja dynaaminen lähtöpiste:** Vuosi- ja Urakoosteen sekä jaettavan vuosikuvan työmatkakartta päättelee lähtökaupungin paikallisesti organisaation tai yksikkönimien kuntatunnistuksen perusteella (oletuksena Helsinki) ja laajenee automaattisesti kotimaasta Euroopan ja maailman kartalle maapallon kierroksineen.
* **Vuosikooste, Urakooste ja leimaustarkkuus:** Alkuvuoden *Työn alla* -tila pikasiirtymällä edelliseen vuoteen, historiahakukehote (*Olen uusi / piilota* -ohituksella) Urakoosteessa ja Absurdeissa uratilastoissa, pysyvä paikallinen leimausarkisto (`vv_stamp_archive.json`) ja leimaustarkkuus (±5 min, näytetään vähintään 15 vuoron ja 24 leimauksen otannalla), vahvin ja kevyin 3 viikon jakso, palkkakehityskaavio (ml. keskimääräinen vuosikasvu `%/v`), koko uran euroarviot ja palkkatulot samojen kuukausien vuosivertailulla (`+ / − €`), vaihdettava vuosikaavion mittari (*Työtunnit* / *Lisätunnit* / *Sairauspäivät* / *Tulot €*) sekä työmatkakartan kokonaiskilometrit.
* **Nopeampi kirjautuminen, pikaleimaus ja HTTP/2-verkkoyhteys:** Verkkoliikenne siirretty OkHttp:lle (HTTP/2, yhteyspooli ja keep-alive), kirjautumisen ylimääräinen kielipyyntö ja raskas HTML-jäsennys karsittu, pikaleimaus hyödyntää esilämmitettyä istuntoa ja kuittaa leimauksen heti ilman historiarivien odotusta, ja etusivu hakee tiedotteet rinnakkain.
* **Helppokäyttöisyys, varmuuskopiointi ja toivevalitsin:** Varmennettujen Numeron WFM -organisaatioiden alasvetovalikko (*LUVN, Mehiläinen, Oma Häme, Pirha, Päijät-Häme, Siun sote, Treili* + *Muu organisaatio*) käyttöönottoon ja asetuksiin, pysyvä leimausarkisto (`vv_stamp_archive.json`) mukaan JSON-varmuuskopioon, lyhennetty 4-vaiheinen käyttöönotto varmuuskopion palautuksessa (ensikertalaisen vinkit kuitataan automaattisesti nähdyiksi), ilmoitusten liikennevalokortti (*Korjaa nyt* -painikkeella), aloitusnäytön widgettien yhden napautuksen lisäyskortti, 2-palstainen vaakanäkymä asetuksiin, viikkonäkymän *Lisää toive* siirretty `+`-valikkoon sekä 2-palstainen, arkipäivinä viikonlopputoiveet suodattava toivetyypin valitsin.
* **Selkeämpi valikko, asetukset, kielihuolto ja ulkoasu:** Päävalikkoa tiivistetty (*Palkka ja lisät* löytyy yhtenäisenä sisäkorttina kohdasta *Asetukset → Yleiset*, varmuuskopiointi siirretty *Yleiset*-välilehdelle ja kalenteriasetusten järjestys selkeytetty), koko sovelluksen kielihuolto ja yhtenäinen *yksikkö*-terminologia (FI/EN), leimauskortin kommentit koko kortin leveydellä, korttikulmat ja -välit yhtenäistetty kautta sovelluksen, sulavammat siirtymäanimaatiot sekä käyttöönoton laajennettu vuorohistorian haku (kuluva vuosi + 2 edellistä).

---

## Versio 3.2.645

* **Nettoarviot ja pidätykset:** Valinnainen veroprosentti, lakisääteiset sivukulut (TyEL, työttömyysvakuutus, päivärahamaksu) sekä AY- tai kassamaksu prosenttina (`%`) tai kiinteänä kuukausimaksuna (`€/kk`).
* **Palkanmaksupäivä ja lisien maksuaikataulu:** Valitse palkanmaksupäivä (`15. pv`, `Kuun loppu` tai oma päivä) ja 3 viikon jaksojen maksuaikataulu (kolme sääntöä + jaksokohtaiset poikkeukset esim. vuodenvaihteen erillisajoihin). Viikonlopulle tai arkipyhälle osuva maksupäivä siirtyy edeltävälle pankkipäivälle.
* **Selkeämpi kuukausi- ja palkanmaksukortti:** Kuukauden yläkortti näyttää pelkät lisät nettoineen ja arvioidun maksuajankohdan; *Arvioitu palkanmaksu* -kortti näyttää maksuvuorossa olevat jaksot, todellisen KTA:n, perustuntipalkkaperusteen ja palkkaperustehuomautuksen.
* **Vuosikoosteen pidätykset ja netto:** Erillinen *Arvioidut pidätykset ja netto* -kortti myös PDF-vientiin huomautuksilla mahdollisesti vaihdelleista prosenteista ja puuttuvista palkkalaskelman eristä.
* **Huvirahalaskuri (kuluva vuosi):** Absurdeissa uratilastoissa koko uran laatat pysyvät ilman rahasummia; palkka-arvion ollessa päällä alle tulee vain kuluvan vuoden huvirahalaskuri (kahvit, pizzat, verokarhun lounaat, AY-/kassamaksu tai sivukulut).
* **Sujuvampi käyttöönotto ja asetukset:** *Jatka*-nappi testaa tunnukset automaattisesti (erillinen testinappi poistettu), esihakee aktiiviset toiveet ja lomakepohjan taustalla, tiivistää vaiheen 5 tarkemmat palkkasäädöt avattavaan osioon ja suojaa käyttöönoton demotilan esitäytöiltä. *Palkka ja lisät* siirretty päävalikon (`≡`) pikavalinnaksi ja *Yleiset*-välilehdelle.
* **Varmuuskopiointi, korjaukset ja siivous:** JSON-varmuuskopiolle 10 Mt kokoraja, sovellus- ja versiotarkistus sekä kalenterikytkimien automaattinen nollaus ilman laitekohtaisia kalenteri-ID:itä; lisäksi PDF-huomautusten rivitys, kuukausien lataustilan korjaus, kuolleen koodin poisto ja useita rajatapauskorjauksia.

---

## Versio 3.2.636

* **Käyttöönottoapuri:** Kattava vaiheittainen opastus sovelluksen alkuasetusten läpikäyntiin.
* **Palkka-, lisä-, ylityö- ja loma-arviot:** Keskitetty hallinta asetuksissa, tuki osa-aikaiselle työaikaprosentille ja automaattiset huomautukset jaksotuntien poikkeamista.
* **Työvuorot ja vuosikooste:** Peräkkäisten vuoronpätkien yhdistäminen ja työpisteiden automaattinen rikastus vuosikoosteisiin.
* **Mitalit ja widgetit:** Uusia saavutusmitaleja sekä 7 päivän viikkowidget.
* **Laatu ja luotettavuus:** Varmuuskopioinnin parannuksia, bugikorjauksia ja teknisiä optimointeja.
