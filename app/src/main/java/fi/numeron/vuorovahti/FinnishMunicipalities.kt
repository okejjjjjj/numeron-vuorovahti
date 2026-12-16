package fi.numeron.vuorovahti

import java.util.concurrent.ConcurrentHashMap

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
    private val MULTI_WORD_REGEXES: List<Pair<String, Regex>> by lazy {
        LOWER_SET
            .filter { it.contains(" ") }
            .sortedByDescending { it.length }
            .map { mw ->
                mw to Regex("(?<![\\p{L}\\p{N}])${Regex.escape(mw)}(?![\\p{L}\\p{N}])")
            }
    }
    private val WORD_SPLIT_REGEX = Regex("[^\\p{L}\\p{N}-]+")
    private val LEADING_SEP_REGEX = Regex("^[\\s,;:|/–—-]+")
    private val TRAILING_SEP_REGEX = Regex("[\\s,;:|/–—-]+$")
    private val MULTI_SPACE_REGEX = Regex("\\s{2,}")

    private val CASE_SUFFIXES_BACK = listOf("n", "ssa", "sta", "lla", "lta", "lle")
    private val CASE_SUFFIXES_FRONT = listOf("n", "ssä", "stä", "llä", "ltä", "lle")
    private val BACK_VOWELS = setOf('a', 'o', 'u')

    private val SPECIAL_STEMS: Map<String, List<String>> = mapOf(
        "tampere" to listOf("tamperee"),
        "turku" to listOf("turu"),
        "juuka" to listOf("juua"),
        "nurmes" to listOf("nurmekse"),
        "varkaus" to listOf("varkaude"),
        "uusikaupunki" to listOf("uudenkaupungi"),
        "kristiinankaupunki" to listOf("kristiinankaupungi"),
        "hanko" to listOf("hango"),
        "helsinki" to listOf("helsingi"),
        "espoo" to listOf("espoo"),
        "porvoo" to listOf("porvoo"),
        "kitee" to listOf("kitee"),
        "kerava" to listOf("kerava"),
        "imatra" to listOf("imatra"),
        "kajaani" to listOf("kajaani")
    )

    private fun buildStems(base: String): List<String> {
        val stems = LinkedHashSet<String>()
        stems.add(base)
        SPECIAL_STEMS[base]?.let { stems.addAll(it) }

        when {
            base.endsWith("järvi") -> stems.add(base.dropLast(1) + "e")
            base.endsWith("lahti") -> stems.add(base.dropLast(2) + "de")
            base.endsWith("koski") -> stems.add(base.dropLast(1) + "e")
            base.endsWith("joki") -> stems.add(base.dropLast(2) + "e")
            base.endsWith("mäki") -> stems.add(base.dropLast(2) + "e")
            base.endsWith("niemi") -> stems.add(base.dropLast(1) + "e")
            base.endsWith("salmi") -> stems.add(base.dropLast(1) + "e")
            base.endsWith("saari") -> stems.add(base.dropLast(1) + "e")
            base.endsWith("vesi") -> stems.add(base.dropLast(2) + "de")
            base.endsWith("nummi") -> stems.add(base.dropLast(1) + "e")
            base.endsWith("lampi") -> {
                stems.add(base.dropLast(2) + "mi")
                stems.add(base.dropLast(1) + "e")
            }
            base.endsWith("kumpu") -> stems.add(base.dropLast(2) + "mu")
            base.endsWith("ranta") -> stems.add(base.dropLast(2) + "na")
            base.endsWith("linna") -> stems.add(base)
            base.endsWith("nen") && base.length >= 6 -> stems.add(base.dropLast(3) + "se")
            base.endsWith("kki") && base.length >= 5 -> stems.add(base.dropLast(2) + "i")
            base.endsWith("kka") && base.length >= 5 -> stems.add(base.dropLast(2) + "a")
            base.endsWith("kkä") && base.length >= 5 -> stems.add(base.dropLast(2) + "ä")
            base.endsWith("ppi") && base.length >= 5 -> stems.add(base.dropLast(2) + "i")
            base.endsWith("tta") && base.length >= 5 -> stems.add(base.dropLast(2) + "a")
            base.endsWith("ttä") && base.length >= 5 -> stems.add(base.dropLast(2) + "ä")
            base.endsWith("nki") && base.length >= 5 -> stems.add(base.dropLast(2) + "gi")
        }
        return stems.toList()
    }

    private val INFLECTED_TO_BASE: Map<String, String> by lazy {
        val map = HashMap<String, String>(LOWER_SET.size * 8)
        for (base in LOWER_SET) {
            map[base] = base
            if (base.contains(" ") || base.length < 3) continue
            val suffixes = if (base.any { it in BACK_VOWELS }) CASE_SUFFIXES_BACK else CASE_SUFFIXES_FRONT
            for (stem in buildStems(base)) {
                for (suf in suffixes) {
                    val form = stem + suf
                    if (form.length >= 4 && !map.containsKey(form)) {
                        map[form] = base
                    }
                }
            }
        }
        map
    }

    private val BASE_TO_FORMS: Map<String, List<String>> by lazy {
        val grouped = HashMap<String, MutableList<String>>(LOWER_SET.size)
        for ((form, base) in INFLECTED_TO_BASE) {
            grouped.getOrPut(base) { ArrayList() }.add(form)
        }
        grouped.mapValues { (_, list) -> list.sortedByDescending { it.length } }
    }

    private val stripRegexCache = ConcurrentHashMap<String, Regex>()

    private fun stripRegexFor(municipality: String): Regex {
        val key = municipality.lowercase()
        return stripRegexCache.computeIfAbsent(key) { k ->
            val forms = BASE_TO_FORMS[k] ?: listOf(k)
            val pattern = forms.joinToString("|") { Regex.escape(it) }
            Regex("(?i)(?<![\\p{L}\\p{N}])(?:$pattern)(?![\\p{L}\\p{N}])")
        }
    }

    fun isMunicipality(text: String): Boolean {
        val norm = text.trim().lowercase()
        return norm.isNotEmpty() && norm in INFLECTED_TO_BASE
    }

    fun extractMunicipalities(text: String): Set<String> {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return emptySet()
        val lower = trimmed.lowercase()
        val found = LinkedHashSet<String>()

        for ((mw, re) in MULTI_WORD_REGEXES) {
            if (re.containsMatchIn(lower)) {
                found.add(mw)
            }
        }
        for (token in lower.split(WORD_SPLIT_REGEX)) {
            if (token.length >= 2) {
                val base = INFLECTED_TO_BASE[token]
                if (base != null) {
                    found.add(base)
                }
            }
        }
        return found
    }

    fun stripMunicipalities(locationRaw: String, municipalitiesToStrip: Set<String>): String {
        val trimmed = locationRaw.trim()
        if (trimmed.isEmpty() || municipalitiesToStrip.isEmpty()) return trimmed

        var result = trimmed
        for (m in municipalitiesToStrip.sortedByDescending { it.length }) {
            result = stripRegexFor(m).replace(result, " ")
        }
        result = result
            .replace(MULTI_SPACE_REGEX, " ")
            .replace(LEADING_SEP_REGEX, "")
            .replace(TRAILING_SEP_REGEX, "")
            .trim()

        return result.ifEmpty { trimmed }
    }
}
