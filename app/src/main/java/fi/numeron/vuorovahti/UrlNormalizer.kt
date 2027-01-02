package fi.numeron.vuorovahti

import android.content.Context

data class KnownOrganization(
    val displayName: String,
    val slug: String,
    val subtitle: String = ""
)

object UrlNormalizer {

    val KNOWN_ORGANIZATIONS: List<KnownOrganization> = listOf(
        KnownOrganization("LUVN", "luvn", "Länsi-Uudenmaan hyvinvointialue"),
        KnownOrganization("Mehiläinen", "mehilainen", "mehilainen.numeronwfm.com"),
        KnownOrganization("Oma Häme", "omahame", "Kanta-Hämeen hyvinvointialue"),
        KnownOrganization("Pirha", "pirha", "Pirkanmaan hyvinvointialue"),
        KnownOrganization("Päijät-Häme", "paijatha", "Päijät-Hämeen hyvinvointialue"),
        KnownOrganization("Siun sote", "siunsote", "Pohjois-Karjalan hyvinvointialue"),
        KnownOrganization("Treili", "treili", "treili.numeronwfm.com")
    )

    fun findKnownOrganization(rawInput: String?): KnownOrganization? {
        val norm = normalizeOrgUrl(rawInput)
        if (norm.isBlank() || norm == "demo") return null
        return KNOWN_ORGANIZATIONS.firstOrNull { org ->
            norm.equals("https://${org.slug}.numeronwfm.com", ignoreCase = true)
        }
    }

    private val WHITESPACE_REGEX = ShiftDomainUtils.MULTI_SPACE_REGEX
    private val NON_SLUG_REGEX = Regex("[^a-z0-9-]")

    fun isDemoInput(rawInput: String?): Boolean {
        val clean = rawInput?.trim()?.trimEnd('/') ?: return false
        return clean.equals("demo", ignoreCase = true) ||
            clean.equals("demo.numeronwfm.com", ignoreCase = true) ||
            clean.equals("https://demo.numeronwfm.com", ignoreCase = true) ||
            clean.equals("http://demo.numeronwfm.com", ignoreCase = true)
    }

    /**
     * Muuntaa käyttäjän syötteen aina validiksi Numeron WFM -perusosoitteeksi.
     * Esimerkit:
     * - "demo" -> "demo"
     * - "Hyvinvointialue Demo" -> "https://hyvinvointialuedemo.numeronwfm.com"
     * - "demo.numeronwfm.com/Login" -> "https://demo.numeronwfm.com"
     * - "https://oma.yritys.fi/wfm" -> "https://oma.yritys.fi/wfm" (jos oma domain)
     */
    fun normalizeOrgUrl(rawInput: String?): String {
        val trimmed = rawInput?.trim() ?: ""
        if (trimmed.isEmpty()) return ""
        if (trimmed.equals("demo", ignoreCase = true)) return "demo"

        val lower = trimmed.lowercase()
        val isNumeronHost = lower.contains("numeronwfm.com") || lower.contains("numeronwfm.fi")

        // Jos käyttäjä syötti oman custom-domainin protokollalla, säilytetään polun kirjainkoko
        if ((lower.startsWith("http://") || lower.startsWith("https://")) && !isNumeronHost) {
            val cleanCustom = trimmed.substringBefore("?").substringBefore("#").trimEnd('/')
            val afterScheme = cleanCustom.substringAfter("://")
            val hostPart = afterScheme.substringBefore("/")
            if (hostPart.isBlank() || !hostPart.contains(".")) return ""
            return "https://$afterScheme"
        }

        // Jos käyttäjä syötti oman domainin ilman protokollaa (esim. wfm.yritys.fi)
        if (!isNumeronHost && !trimmed.contains(" ") && trimmed.substringBefore("/").contains(".")) {
            val cleanCustom = trimmed.substringBefore("?").substringBefore("#").trimEnd('/')
            val hostPart = cleanCustom.substringBefore("/")
            if (hostPart.startsWith(".") || hostPart.endsWith(".")) return ""
            return "https://$cleanCustom"
        }

        // Poistetaan protokolla, polut ja pääteosa, jotta jäljelle jää pelkkä organisaatiotunnus
        val orgSlug = lower
            .removePrefix("https://")
            .removePrefix("http://")
            .substringBefore("/")
            .substringBefore("?")
            .substringBefore("#")
            .removeSuffix(".numeronwfm.com")
            .removeSuffix(".numeronwfm.fi")
            .replace(WHITESPACE_REGEX, "")
            .replace(NON_SLUG_REGEX, "")

        if (orgSlug.isEmpty()) return ""

        return "https://$orgSlug.numeronwfm.com"
    }

    fun getSavedBaseUrl(context: Context): String {
        val prefs = context.numeronPrefs()
        val serverUrl = (prefs.getString(PrefKeys.SERVER_URL, "") ?: "").trim()
        val rawOrg = (prefs.getString(PrefKeys.ORG_RAW_INPUT, "") ?: "").trim()
        val candidate = serverUrl.ifEmpty { rawOrg }
        if (isDemoInput(candidate)) return ""
        val normalized = normalizeOrgUrl(candidate)
        return if (isDemoInput(normalized)) "" else normalized
    }
}
