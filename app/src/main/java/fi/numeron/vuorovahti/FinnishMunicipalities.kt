package fi.numeron.vuorovahti

object FinnishMunicipalities {
    // Suomen kunnat (308 kuntaa) aakkosjärjestyksessä
    val ALL: Set<String> = setOf(
        "Akaa", "Alajärvi", "Alavieska", "Alavus", "Asikkala", "Askola", "Aura",
        "Brändö",
        "Eckerö", "Enonkoski", "Enontekiö", "Espoo", "Eura", "Eurajoki", "Evijärvi",
        "Finström", "Forssa", "Föglö",
        "Geta",
        "Haapajärvi", "Haapavesi", "Hailuoto", "Halsua", "Hamina", "Hammarland", "Hankasalmi",
        "Hanko", "Harjavalta", "Hartola", "Hattula", "Hausjärvi", "Heinola", "Heinävesi",
        "Helsinki", "Hirvensalmi", "Hollola", "Huittinen", "Humppila", "Hyrynsalmi", "Hyvinkää",
        "Hämeenkyrö", "Hämeenlinna",
        "Ii", "Iisalmi", "Iitti", "Ikaalinen", "Ilmajoki", "Ilomantsi", "Imatra", "Inari",
        "Inkoo", "Isojoki", "Isokyrö",
        "Janakkala", "Joensuu", "Jokioinen", "Jomala", "Joroinen", "Joutsa", "Juuka",
        "Juupajoki", "Juva", "Jyväskylä", "Jämijärvi", "Jämsä", "Järvenpää",
        "Kaarina", "Kaavi", "Kajaani", "Kalajoki", "Kangasala", "Kangasniemi", "Kankaanpää",
        "Kannonkoski", "Kannus", "Karijoki", "Karkkila", "Karstula", "Karvia", "Kaskinen",
        "Kauhajoki", "Kauhava", "Kauniainen", "Kaustinen", "Keitele", "Kemi", "Kemijärvi",
        "Keminmaa", "Kemiönsaari", "Kempele", "Kerava", "Keuruu", "Kihniö", "Kinnula",
        "Kirkkonummi", "Kitee", "Kittilä", "Kiuruvesi", "Kivijärvi", "Kokemäki", "Kokkola",
        "Kolari", "Konnevesi", "Kontiolahti", "Korsnäs", "Koski Tl", "Kotka", "Kouvola",
        "Kristiinankaupunki", "Kruunupyy", "Kuhmo", "Kuhmoinen", "Kumlinge", "Kuopio",
        "Kuortane", "Kurikka", "Kustavi", "Kuusamo", "Kyyjärvi", "Kärkölä", "Kärsämäki",
        "Kökar",
        "Lahti", "Laihia", "Laitila", "Lapinjärvi", "Lapinlahti", "Lappajärvi", "Lappeenranta",
        "Lapua", "Laukaa", "Lemi", "Lemland", "Lempäälä", "Leppävirta", "Lestijärvi",
        "Lieksa", "Lieto", "Liminka", "Liperi", "Lohja", "Loimaa", "Loppi", "Loviisa",
        "Luhanka", "Lumijoki", "Lumparland", "Luoto", "Luumäki",
        "Maalahti", "Maarianhamina", "Marttila", "Masku", "Merijärvi", "Merikarvia",
        "Miehikkälä", "Mikkeli", "Muhos", "Multia", "Muonio", "Mustasaari", "Muurame",
        "Mynämäki", "Myrskylä", "Mäntsälä", "Mänttä-Vilppula", "Mäntyharju",
        "Naantali", "Nakkila", "Nivala", "Nokia", "Nousiainen", "Nurmes", "Nurmijärvi",
        "Närpiö",
        "Orimattila", "Oripää", "Orivesi", "Oulainen", "Oulu", "Outokumpu",
        "Padasjoki", "Paimio", "Paltamo", "Parainen", "Parikkala", "Parkano", "Pedersören kunta",
        "Pelkosenniemi", "Pello", "Perho", "Petäjävesi", "Pieksämäki", "Pielavesi",
        "Pietarsaari", "Pihtipudas", "Pirkkala", "Polvijärvi", "Pomarkku", "Pori", "Pornainen",
        "Porvoo", "Posio", "Pudasjärvi", "Pukkila", "Punkalaidun", "Puolanka", "Puumala",
        "Pyhtää", "Pyhäjoki", "Pyhäjärvi", "Pyhäntä", "Pyhäranta", "Pälkäne", "Pöytyä",
        "Raahe", "Raasepori", "Raisio", "Rantasalmi", "Ranua", "Rauma", "Rautalampi",
        "Rautavaara", "Rautjärvi", "Reisjärvi", "Riihimäki", "Ristijärvi", "Rovaniemi",
        "Ruokolahti", "Ruovesi", "Rusko", "Rääkkylä",
        "Saarijärvi", "Salla", "Salo", "Saltvik", "Sastamala", "Sauvo", "Savitaipale",
        "Savonlinna", "Savukoski", "Seinäjoki", "Sievi", "Siikainen", "Siikajoki",
        "Siikalatva", "Siilinjärvi", "Simo", "Sipoo", "Siuntio", "Sodankylä", "Soini",
        "Somero", "Sonkajärvi", "Sotkamo", "Sottunga", "Sulkava", "Sund", "Suomussalmi",
        "Suonenjoki", "Sysmä", "Säkylä",
        "Taipalsaari", "Taivalkoski", "Taivassalo", "Tammela", "Tampere", "Tervo", "Tervola",
        "Teuva", "Tohmajärvi", "Toholampi", "Toivakka", "Tornio", "Turku", "Tuusniemi",
        "Tuusula", "Tyrnävä",
        "Ulvila", "Urjala", "Utajärvi", "Utsjoki", "Uurainen", "Uusikaarlepyy", "Uusikaupunki",
        "Vaala", "Vaasa", "Valkeakoski", "Vantaa", "Varkaus", "Vehmaa", "Vesanto", "Vesilahti",
        "Veteli", "Vieremä", "Vihti", "Viitasaari", "Vimpeli", "Virolahti", "Virrat", "Vårdö",
        "Vöyri",
        "Ylitornio", "Ylivieska", "Ylöjärvi", "Ypäjä",
        "Ähtäri", "Äänekoski"
    )

    private val LOWER_SET: Set<String> = ALL.map { it.lowercase() }.toSet()
    private val MULTI_WORD_LOWER: List<String> = LOWER_SET
        .filter { it.contains(" ") }
        .sortedByDescending { it.length }
    private val WORD_SPLIT_REGEX = Regex("[^\\p{L}\\p{N}-]+")
    private val LEADING_SEP_REGEX = Regex("^[\\s,;:|/–—-]+")
    private val TRAILING_SEP_REGEX = Regex("[\\s,;:|/–—-]+$")
    private val MULTI_SPACE_REGEX = Regex("\\s{2,}")

    fun isMunicipality(text: String): Boolean {
        val norm = text.trim().lowercase()
        return norm.isNotEmpty() && norm in LOWER_SET
    }

    fun extractMunicipalities(text: String): Set<String> {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return emptySet()
        val lower = trimmed.lowercase()
        val found = LinkedHashSet<String>()

        for (mw in MULTI_WORD_LOWER) {
            if (Regex("(?<![\\p{L}\\p{N}])${Regex.escape(mw)}(?![\\p{L}\\p{N}])").containsMatchIn(lower)) {
                found.add(mw)
            }
        }
        for (token in lower.split(WORD_SPLIT_REGEX)) {
            if (token.length >= 2 && token in LOWER_SET) {
                found.add(token)
            }
        }
        return found
    }

    fun stripMunicipalities(locationRaw: String, municipalitiesToStrip: Set<String>): String {
        val trimmed = locationRaw.trim()
        if (trimmed.isEmpty() || municipalitiesToStrip.isEmpty()) return trimmed

        var result = trimmed
        for (m in municipalitiesToStrip.sortedByDescending { it.length }) {
            val re = Regex(
                "(?i)(?<![\\p{L}\\p{N}])${Regex.escape(m)}(?![\\p{L}\\p{N}])"
            )
            result = re.replace(result, " ")
        }
        result = result
            .replace(MULTI_SPACE_REGEX, " ")
            .replace(LEADING_SEP_REGEX, "")
            .replace(TRAILING_SEP_REGEX, "")
            .trim()

        return result.ifEmpty { trimmed }
    }
}
