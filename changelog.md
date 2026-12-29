# Muutosloki – Numeron Vuorovahti

Tähän tiedostoon kootaan sovelluksen keskeisimmät uudistukset Google Play -kaupan *Uutta tässä versiossa* -tekstejä varten (enintään 500 merkkiä / kieli). Uusin julkaisu pidetään aina ylimpänä.

---

## Versio 3.2.645

### Google Play – Suomi (485 merkkiä)

```text
• Nettoarviot: valinnainen veroprosentti, lakisääteiset sivukulut ja AY-/kassamaksu (% tai €/kk).
• Palkanmaksupäivä ja lisien maksuaikataulu (ml. jaksopoikkeukset) sekä arvioitu tili ja KTA.
• Vuosikoosteeseen arvio pidätyksistä ja netosta huomautuksineen myös PDF-vientiin.
• Sujuvampi käyttöönotto: Jatka testaa tunnukset, hakee toiveet valmiiksi ja tiivistää palkkavaiheen.
• Palkka ja lisät päävalikkoon ja Yleiset-välilehdelle, kuluvan vuoden huvirahalaskuri sekä bugikorjauksia.
```

### Google Play – English (459 characters)

```text
• Net estimates: optional tax rate, statutory deductions & union/fund fee (% or €/mo).
• Payday & allowance payout schedule (incl. period overrides) with estimated payout & hourly average.
• Yearly report gains estimated deductions & net with caveats, also in PDF export.
• Smoother setup: Next verifies login, prefetches requests & folds advanced salary options.
• Salary settings moved to main menu & General tab, current-year fun money counter & bug fixes.
```

### Tarkempi muutoslista

* **Nettoarviot ja pidätykset:** Valinnainen veroprosentti, lakisääteiset sivukulut (TyEL, työttömyysvakuutus, päivärahamaksu) sekä AY- tai kassamaksu prosenttina (`%`) tai kiinteänä kuukausimaksuna (`€/kk`).
* **Palkanmaksupäivä ja lisien maksuaikataulu:** Valitse palkanmaksupäivä (`15. pv`, `Kuun loppu` tai oma päivä) ja 3 viikon jaksojen maksuaikataulu (kolme sääntöä + jaksokohtaiset poikkeukset esim. vuodenvaihteen erillisajoihin). Viikonlopulle tai arkipyhälle osuva maksupäivä siirtyy edeltävälle pankkipäivälle.
* **Selkeämpi kuukausi- ja palkanmaksukortti:** Kuukauden yläkortti näyttää pelkät lisät nettoineen ja arvioidun maksuajankohdan; *Arvioitu palkanmaksu* -kortti näyttää maksuvuorossa olevat jaksot, todellisen KTA:n, perustuntipalkkaperusteen ja palkkaperustehuomautuksen.
* **Vuosikoosteen pidätykset ja netto:** Erillinen *Arvioidut pidätykset ja netto* -kortti myös PDF-vientiin huomautuksilla mahdollisesti vaihdelleista prosenteista ja puuttuvista palkkalaskelman eristä.
* **Huvirahalaskuri (kuluva vuosi):** Absurdeissa uratilastoissa koko uran laatat pysyvät ilman rahasummia; palkka-arvion ollessa päällä alle tulee vain kuluvan vuoden huvirahalaskuri (kahvit, pizzat, verokarhun lounaat, AY-/kassamaksu tai sivukulut).
* **Sujuvampi käyttöönotto ja asetukset:** *Jatka*-nappi testaa tunnukset automaattisesti (erillinen testinappi poistettu), esihakee aktiiviset toiveet ja lomakepohjan taustalla, tiivistää vaiheen 5 tarkemmat palkkasäädöt avattavaan osioon ja suojaa käyttöönoton demotilan esitäytöiltä. *Palkka ja lisät* siirretty päävalikon (`≡`) pikavalinnaksi ja *Yleiset*-välilehdelle.
* **Varmuuskopiointi, korjaukset ja siivous:** JSON-varmuuskopiolle 10 Mt kokoraja, sovellus- ja versiotarkistus sekä kalenterikytkimien automaattinen nollaus ilman laitekohtaisia kalenteri-ID:itä; lisäksi PDF-huomautusten rivitys, kuukausien lataustilan korjaus, kuolleen koodin poisto ja useita rajatapauskorjauksia.

---

## Versio 3.2.636 (Edellinen Google Play -julkaisu)

### Google Play – Suomi (418 merkkiä)

```text
Numeron Vuorovahti 3.2.636 tuo kattavan käyttöönottoapurin, keskitetyn palkka-, lisä-, ylityö- ja loma-arvioiden hallinnan (ml. osa-aikainen työaikaprosentti ja tuntipoikkeamahuomautukset), peräkkäisten vuoronpätkien yhdistämisen, työpisteiden automaattisen rikastuksen vuosikoosteisiin sekä uusia saavutusmitaleja ja 7 päivän viikkowidgetin. Lisäksi varmuuskopion parannuksia, bugikorjauksia ja teknisiä optimointeja.
```

### Keskeiset uudistukset

* **Käyttöönottoapuri:** Kattava vaiheittainen opastus sovelluksen alkuasetusten läpikäyntiin.
* **Palkka-, lisä-, ylityö- ja loma-arviot:** Keskitetty hallinta asetuksissa, tuki osa-aikaiselle työaikaprosentille ja automaattiset huomautukset jaksotuntien poikkeamista.
* **Työvuorot ja vuosikooste:** Peräkkäisten vuoronpätkien yhdistäminen ja työpisteiden automaattinen rikastus vuosikoosteisiin.
* **Mitalit ja widgetit:** Uusia saavutusmitaleja sekä 7 päivän viikkowidget.
* **Laatu ja luotettavuus:** Varmuuskopioinnin parannuksia, bugikorjauksia ja teknisiä optimointeja.
