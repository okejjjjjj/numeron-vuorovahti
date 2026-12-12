#!/usr/bin/env python3
# Numeron Vuorovahti - Kehitysaikaisen testivalikon muokkaus: mitali-, nauha- ja profiiligalleria (patch.py)
#
# Käyttö:
#   python3 patch.py                    -> korvaa alkuperäisen tiedotetestivalikon visuaalisella galleriakortilla
#   python3 patch.py --remove-test-menu -> poistaa piilotetun testitoiminnon ja sen merkkijonot kokonaan
#
# Muutokset:
# 1. AppAnnouncementsHelper.kt:
#    - Poistaa alkuperäisen tiedotetestitoiminnon (`PREF_DEBUG_FORCE_ALL`, `isDebugForceAllEnabled`,
#      `setDebugForceAllEnabled`, `resetAllAnnouncementStates`, `forceAll`-pakotuksen).
#    - Kytkee `ENABLE_TEST_MENU = true` ja korvaa `showDebugTestSheet`-kortin alhaalta nousevalla
#      vieritettävällä bottom sheet -gallerialla (pitkä painallus Asetukset -> Tietoja -> Versio):
#      * Kaikki 6 vuoden profiilikorttia animoituine maskotteineen (täsmälleen kuten vuosiraportissa).
#      * Kaikki 16 mitalityyppiä kaikilla voimassa olevilla tasoilla (42 mitalia: Kulta/Hopea/Pronssi)
#        sekä kunnianauharivistö (`HonorRibbonRackView`) ja tasosuodatin (Kaikki / Kulta / Hopea / Pronssi).
# 2. YearlyFunStatsHelper.kt:
#    - Eriyttää profiilikortin rakentamisen apumetodiin `createProfileCardView` ja lisää
#      `appendAllProfilesPreview`-metodin, jotta galleria käyttää 100 % samaa UI:ta kuin vuosiraportti.
# 3. HolidayMedalHelper.kt:
#    - Lisää `buildAllPreviewMedals(tierFilter)`-metodin kaikkien mitalien ja tasojen esikatselua varten.
# 4. UiStyleHelper.kt:
#    - Varmistaa, että keskitetty `areAnimationsEnabled(context)` on olemassa.
# 5. values/strings.xml & values-fi/strings.xml:
#    - Poistaa vanhat tiedotetestin merkkijonot ja lisää gallerian otsikot (FI/EN).
#
# Huom: app/build.gradle.kts-versiota ei koroteta, koska .github/workflows/build.yml hoitaa versionkorotuksen.

import re
import sys
from pathlib import Path


def find_repo_root() -> Path | None:
    for c in [Path("."), Path("numeron-vuorovahti-2-with-light-theme")]:
        if (c / "app/src/main/java/fi/numeron/vuorovahti").is_dir():
            return c
    for p in Path(".").rglob("MainActivity.kt"):
        if ".git" not in p.parts and "build" not in p.parts:
            for parent in p.parents:
                if (parent / "app/src/main/AndroidManifest.xml").exists():
                    return parent
    return None


def read_text_keep_nl(path: Path) -> tuple[str, str]:
    raw = path.read_bytes().decode("utf-8")
    nl = "\r\n" if "\r\n" in raw else "\n"
    return raw.replace("\r\n", "\n"), nl


def write_text_keep_nl(path: Path, content: str, nl: str) -> None:
    out = content.replace("\r\n", "\n")
    if nl == "\r\n":
        out = out.replace("\n", "\r\n")
    path.write_bytes(out.encode("utf-8"))


OBSOLETE_TEST_STRING_KEYS = [
    "app_ann_test_status",
    "app_ann_test_state_on",
    "app_ann_test_state_off",
    "app_ann_test_enable_btn",
    "app_ann_test_disable_btn",
    "app_ann_test_reset_btn",
    "app_ann_test_toast_on",
    "app_ann_test_toast_off",
    "app_ann_test_toast_reset",
]

GALLERY_TEST_STRING_KEYS = [
    "app_ann_test_kicker",
    "app_ann_test_title",
    "dev_gallery_profiles_header",
    "dev_gallery_medals_header",
]

EN_STRINGS = [
    ("app_ann_test_kicker", "DEV GALLERY"),
    ("app_ann_test_title", "Medals, ribbons &amp; year profiles"),
    ("dev_gallery_profiles_header", "YEAR PROFILES (%1$d)"),
    ("dev_gallery_medals_header", "MEDALS &amp; HONOR RIBBONS"),
]

FI_STRINGS = [
    ("app_ann_test_kicker", "KEHITYSGALLERIA"),
    ("app_ann_test_title", "Mitalit, nauhat ja profiilit"),
    ("dev_gallery_profiles_header", "VUODEN PROFIILIT (%1$d)"),
    ("dev_gallery_medals_header", "MITALIT &amp; KUNNIANAUHAT"),
]


def patch_strings_xml(path: Path, entries: list[tuple[str, str]], label: str) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    for old_k in OBSOLETE_TEST_STRING_KEYS:
        pat_old = re.compile(rf'^[ \t]*<string name="{re.escape(old_k)}"[^>]*>.*?</string>[ \t]*\n?', re.MULTILINE | re.DOTALL)
        text = pat_old.sub("", text)

    to_append = []
    for k, v in entries:
        line = f'    <string name="{k}">{v}</string>'
        pat = re.compile(rf'^[ \t]*<string name="{re.escape(k)}"[^>]*>.*?</string>[ \t]*$', re.MULTILINE | re.DOTALL)
        if pat.search(text):
            text = pat.sub(lambda _m, rep=line: rep, text, count=1)
        else:
            to_append.append(line + "\n")
    if to_append:
        if "</resources>" not in text:
            print(f"  [VIRHE] </resources> ei löytynyt: {label}")
            return False
        text = text.replace("</resources>", "".join(to_append) + "</resources>", 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print(f"  [PÄIVITETTY] {label}")
        return True
    print(f"  [OK - jo sovellettu] {label}")
    return False


def patch_ui_style_helper(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text
    if "fun areAnimationsEnabled(context: Context): Boolean" in text:
        print("  [OK - jo sovellettu] UiStyleHelper.kt")
        return False

    if "import android.provider.Settings" not in text:
        a_imp = "import android.content.Context\n"
        if a_imp not in text:
            print("  [VIRHE] import android.content.Context puuttuu: UiStyleHelper.kt")
            return False
        text = text.replace(a_imp, a_imp + "import android.provider.Settings\n", 1)

    a_end = "\n}\n\ninternal fun Context.dp("
    if a_end not in text:
        print("  [VIRHE] UiStyleHelper loppuankkuri puuttuu")
        return False
    anim_fn = """
    fun areAnimationsEnabled(context: Context): Boolean {
        return try {
            Settings.Global.getFloat(
                context.contentResolver,
                Settings.Global.ANIMATOR_DURATION_SCALE,
                1f
            ) > 0f
        } catch (_: Exception) {
            true
        }
    }
"""
    text = text.replace(a_end, anim_fn + a_end, 1)
    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] UiStyleHelper.kt")
        return True
    return False


def patch_yearly_fun_stats_helper(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text
    if "internal fun createProfileCardView(" in text and "internal fun appendAllProfilesPreview(" in text:
        print("  [OK - jo sovellettu] YearlyFunStatsHelper.kt")
        return False

    old_profile_block = """        // 1. Vuoden profiilikortti + kevyesti animoitu vektorimaskotti
        val (profileAccentHex, profileTitleRes, profileSubText) = when (stats.profileKind) {
            ProfileKind.NIGHT_OWL -> Triple(
                UiStyleHelper.requestColors(context).third,
                R.string.yearly_profile_night_owl,
                DemoModeHelper.str(context, R.string.yearly_profile_night_owl_sub, stats.profileMetric1, stats.profileMetric2)
            )
            ProfileKind.HOLIDAY_HERO -> Triple(
                UiStyleHelper.warningIconHex(context),
                R.string.yearly_profile_holiday_hero,
                DemoModeHelper.str(context, R.string.yearly_profile_holiday_hero_sub, stats.profileMetric1)
            )
            ProfileKind.UNIT_EXPLORER -> Triple(
                UiStyleHelper.positiveTextHex(context),
                R.string.yearly_profile_unit_explorer,
                DemoModeHelper.str(context, R.string.yearly_profile_unit_explorer_sub, stats.profileMetric1)
            )
            ProfileKind.EVENING_FOX -> Triple(
                UiStyleHelper.accentAltHex(context),
                R.string.yearly_profile_evening_fox,
                DemoModeHelper.str(context, R.string.yearly_profile_evening_fox_sub, stats.profileMetric1)
            )
            ProfileKind.EARLY_BIRD -> Triple(
                UiStyleHelper.positiveTextHex(context),
                R.string.yearly_profile_early_bird,
                DemoModeHelper.str(context, R.string.yearly_profile_early_bird_sub, stats.profileMetric1)
            )
            ProfileKind.STEADY_ANCHOR -> Triple(
                accentHex,
                R.string.yearly_profile_steady,
                DemoModeHelper.str(context, R.string.yearly_profile_steady_sub, stats.profileMetric1)
            )
        }

        val profileCard = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = UiStyleHelper.cardCornerAccentBg(
                context = context,
                fillHex = altBg,
                radiusDp = 12f,
                accentHex = profileAccentHex,
                strong = false
            )
            setPadding(dp(12), dp(10), dp(12), dp(10))
        }
        val mascotView = ProfileMascotView(context, stats.profileKind, profileAccentHex, animEnabled)
        profileCard.addView(
            mascotView,
            LayoutParams(dp(50), dp(50)).apply { marginEnd = dp(12) }
        )

        val profileTextCol = LinearLayout(context).apply { orientation = VERTICAL }
        profileTextCol.addView(
            TextView(context).apply {
                text = DemoModeHelper.str(context, R.string.yearly_profile_kicker)
                setTextColor(UiStyleHelper.parseColorCached(profileAccentHex))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
                setTypeface(typeface, Typeface.BOLD)
                isAllCaps = true
                letterSpacing = 0.06f
            }
        )
        profileTextCol.addView(
            TextView(context).apply {
                text = DemoModeHelper.str(context, profileTitleRes)
                setTextColor(primaryColor)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 15.5f)
                setTypeface(typeface, Typeface.BOLD)
                setPadding(0, dp(1), 0, dp(2))
            }
        )
        profileTextCol.addView(
            TextView(context).apply {
                text = profileSubText
                setTextColor(secondaryColor)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                UiStyleHelper.applyTabularNums(this)
            }
        )
        profileCard.addView(profileTextCol, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
        parent.addView(profileCard, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(8) })
        animateReveal(profileCard, delayMs = 20L, enabled = animEnabled)"""

    new_profile_call = """        // 1. Vuoden profiilikortti + kevyesti animoitu vektorimaskotti
        val profileCard = createProfileCardView(
            context = context,
            kind = stats.profileKind,
            metric1 = stats.profileMetric1,
            metric2 = stats.profileMetric2,
            animEnabled = animEnabled
        )
        parent.addView(profileCard, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(8) })
        animateReveal(profileCard, delayMs = 20L, enabled = animEnabled)"""

    if old_profile_block not in text:
        print("  [VIRHE] profileCard-lohkoa ei löytynyt: YearlyFunStatsHelper.kt")
        return False
    text = text.replace(old_profile_block, new_profile_call, 1)

    helper_methods = """    internal fun createProfileCardView(
        context: Context,
        kind: ProfileKind,
        metric1: Int,
        metric2: Int = 0,
        animEnabled: Boolean
    ): LinearLayout {
        fun dp(v: Int): Int = context.dp(v)
        val altBg = UiStyleHelper.cardAltHex(context)
        val accentHex = UiStyleHelper.accentHex(context)
        val primaryColor = UiStyleHelper.parseColorCached(UiStyleHelper.textPrimaryHex(context))
        val secondaryColor = UiStyleHelper.parseColorCached(UiStyleHelper.textSecondaryHex(context))

        val (profileAccentHex, profileTitleRes, profileSubText) = when (kind) {
            ProfileKind.NIGHT_OWL -> Triple(
                UiStyleHelper.requestColors(context).third,
                R.string.yearly_profile_night_owl,
                DemoModeHelper.str(context, R.string.yearly_profile_night_owl_sub, metric1, metric2)
            )
            ProfileKind.HOLIDAY_HERO -> Triple(
                UiStyleHelper.warningIconHex(context),
                R.string.yearly_profile_holiday_hero,
                DemoModeHelper.str(context, R.string.yearly_profile_holiday_hero_sub, metric1)
            )
            ProfileKind.UNIT_EXPLORER -> Triple(
                UiStyleHelper.positiveTextHex(context),
                R.string.yearly_profile_unit_explorer,
                DemoModeHelper.str(context, R.string.yearly_profile_unit_explorer_sub, metric1)
            )
            ProfileKind.EVENING_FOX -> Triple(
                UiStyleHelper.accentAltHex(context),
                R.string.yearly_profile_evening_fox,
                DemoModeHelper.str(context, R.string.yearly_profile_evening_fox_sub, metric1)
            )
            ProfileKind.EARLY_BIRD -> Triple(
                UiStyleHelper.positiveTextHex(context),
                R.string.yearly_profile_early_bird,
                DemoModeHelper.str(context, R.string.yearly_profile_early_bird_sub, metric1)
            )
            ProfileKind.STEADY_ANCHOR -> Triple(
                accentHex,
                R.string.yearly_profile_steady,
                DemoModeHelper.str(context, R.string.yearly_profile_steady_sub, metric1)
            )
        }

        val profileCard = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = UiStyleHelper.cardCornerAccentBg(
                context = context,
                fillHex = altBg,
                radiusDp = 12f,
                accentHex = profileAccentHex,
                strong = false
            )
            setPadding(dp(12), dp(10), dp(12), dp(10))
        }
        val mascotView = ProfileMascotView(context, kind, profileAccentHex, animEnabled)
        profileCard.addView(
            mascotView,
            LayoutParams(dp(50), dp(50)).apply { marginEnd = dp(12) }
        )

        val profileTextCol = LinearLayout(context).apply { orientation = VERTICAL }
        profileTextCol.addView(
            TextView(context).apply {
                text = DemoModeHelper.str(context, R.string.yearly_profile_kicker)
                setTextColor(UiStyleHelper.parseColorCached(profileAccentHex))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
                setTypeface(typeface, Typeface.BOLD)
                isAllCaps = true
                letterSpacing = 0.06f
            }
        )
        profileTextCol.addView(
            TextView(context).apply {
                text = DemoModeHelper.str(context, profileTitleRes)
                setTextColor(primaryColor)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 15.5f)
                setTypeface(typeface, Typeface.BOLD)
                setPadding(0, dp(1), 0, dp(2))
            }
        )
        profileTextCol.addView(
            TextView(context).apply {
                text = profileSubText
                setTextColor(secondaryColor)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                UiStyleHelper.applyTabularNums(this)
            }
        )
        profileCard.addView(profileTextCol, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
        return profileCard
    }

    internal fun appendAllProfilesPreview(
        context: Context,
        parent: LinearLayout,
        animEnabled: Boolean
    ) {
        val samples = listOf(
            Triple(ProfileKind.NIGHT_OWL, 54, 28),
            Triple(ProfileKind.HOLIDAY_HERO, 11, 0),
            Triple(ProfileKind.UNIT_EXPLORER, 5, 0),
            Triple(ProfileKind.EVENING_FOX, 46, 0),
            Triple(ProfileKind.EARLY_BIRD, 52, 0),
            Triple(ProfileKind.STEADY_ANCHOR, 210, 0)
        )
        samples.forEachIndexed { idx, (kind, m1, m2) ->
            val card = createProfileCardView(context, kind, m1, m2, animEnabled)
            parent.addView(
                card,
                LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                    bottomMargin = context.dp(8)
                }
            )
            animateReveal(card, delayMs = (idx * 25L), enabled = animEnabled)
        }
    }

"""
    anchor_append = "    fun appendFunStatsSection("
    if anchor_append not in text:
        print("  [VIRHE] appendFunStatsSection-ankkuri puuttuu: YearlyFunStatsHelper.kt")
        return False
    text = text.replace(anchor_append, helper_methods + anchor_append, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] YearlyFunStatsHelper.kt")
        return True
    return False


def patch_holiday_medal_helper(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text
    if "internal fun buildAllPreviewMedals(" in text:
        print("  [OK - jo sovellettu] HolidayMedalHelper.kt")
        return False

    preview_method = """    /**
     * Muodostaa kaikki mitalityypit ja -tasot kehitysgalleriaa varten täsmälleen
     * samoilla tietorakenteilla ja esitystavoilla kuin vuosikoosteessa.
     */
    internal fun buildAllPreviewMedals(
        tierFilter: MedalTier? = null,
        year: Int = LocalDate.now().year
    ): List<HolidayMedal> {
        val tiers = if (tierFilter != null) {
            listOf(tierFilter)
        } else {
            listOf(MedalTier.GOLD, MedalTier.SILVER, MedalTier.BRONZE)
        }
        val leapYear = generateSequence(year) { it - 1 }.first { LocalDate.of(it, 1, 1).isLeapYear }
        val result = ArrayList<HolidayMedal>(42)

        for (tier in tiers) {
            val holidayStreak = when (tier) {
                MedalTier.GOLD -> 4
                MedalTier.SILVER -> 3
                MedalTier.BRONZE -> 2
            }
            for (kind in HolidayKind.values()) {
                when (kind) {
                    HolidayKind.LEAP_DAY -> if (tier == MedalTier.GOLD) {
                        result.add(HolidayMedal(kind, MedalTier.GOLD, leapYear, streakYears = 1, startYear = leapYear))
                    }
                    HolidayKind.GRAND_SLAM -> if (tier == MedalTier.GOLD) {
                        result.add(HolidayMedal(kind, MedalTier.GOLD, year, streakYears = 4, startYear = year))
                    }
                    HolidayKind.IRON_HEALTH -> if (tier == MedalTier.GOLD) {
                        result.add(HolidayMedal(kind, MedalTier.GOLD, year, streakYears = 0, startYear = year, metricValue = 12))
                    }
                    HolidayKind.CHRISTMAS,
                    HolidayKind.MIDSUMMER,
                    HolidayKind.NEW_YEAR,
                    HolidayKind.EASTER,
                    HolidayKind.MAY_DAY,
                    HolidayKind.INDEPENDENCE -> {
                        result.add(
                            HolidayMedal(
                                kind = kind,
                                tier = tier,
                                year = year,
                                streakYears = holidayStreak,
                                startYear = year - holidayStreak + 1
                            )
                        )
                    }
                    HolidayKind.DOUBLE -> {
                        val dblStreak = when (tier) {
                            MedalTier.GOLD -> 3
                            MedalTier.SILVER -> 2
                            MedalTier.BRONZE -> 1
                        }
                        result.add(
                            HolidayMedal(
                                kind = kind,
                                tier = tier,
                                year = year,
                                streakYears = dblStreak,
                                startYear = year - dblStreak + 1
                            )
                        )
                    }
                    HolidayKind.NIGHT_VETERAN -> {
                        val v = when (tier) { MedalTier.GOLD -> 60; MedalTier.SILVER -> 40; MedalTier.BRONZE -> 20 }
                        result.add(HolidayMedal(kind, tier, year, streakYears = 0, startYear = year, metricValue = v))
                    }
                    HolidayKind.MARATHON_STREAK -> {
                        val v = when (tier) { MedalTier.GOLD -> 8; MedalTier.SILVER -> 7; MedalTier.BRONZE -> 6 }
                        result.add(HolidayMedal(kind, tier, year, streakYears = 0, startYear = year, metricValue = v))
                    }
                    HolidayKind.QUICK_TURNAROUND -> {
                        val v = when (tier) { MedalTier.GOLD -> 15; MedalTier.SILVER -> 10; MedalTier.BRONZE -> 5 }
                        result.add(HolidayMedal(kind, tier, year, streakYears = 0, startYear = year, metricValue = v))
                    }
                    HolidayKind.UNIT_NOMAD -> {
                        val v = when (tier) { MedalTier.GOLD -> 7; MedalTier.SILVER -> 5; MedalTier.BRONZE -> 3 }
                        result.add(HolidayMedal(kind, tier, year, streakYears = 0, startYear = year, metricValue = v))
                    }
                    HolidayKind.RESCUE_ANGEL -> {
                        val v = when (tier) { MedalTier.GOLD -> 10; MedalTier.SILVER -> 6; MedalTier.BRONZE -> 3 }
                        result.add(HolidayMedal(kind, tier, year, streakYears = 0, startYear = year, metricValue = v))
                    }
                    HolidayKind.ROAD_RUNNER -> {
                        val v = when (tier) { MedalTier.GOLD -> 10000; MedalTier.SILVER -> 5000; MedalTier.BRONZE -> 2500 }
                        result.add(HolidayMedal(kind, tier, year, streakYears = 0, startYear = year, metricValue = v))
                    }
                }
            }
        }
        return result.sortedWith(
            compareByDescending<HolidayMedal> { it.tier.level }
                .thenBy { it.kind.ordinal }
        )
    }

"""
    anchor = "    fun appendYearMedalsCard("
    if anchor not in text:
        print("  [VIRHE] appendYearMedalsCard-ankkuri puuttuu: HolidayMedalHelper.kt")
        return False
    text = text.replace(anchor, preview_method + anchor, 1)
    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] HolidayMedalHelper.kt")
        return True
    return False


NEW_GALLERY_TEST_CODE = """    // [ANNOUNCEMENT_TEST_CODE_START]
    fun showDebugTestSheet(
        context: Context,
        @Suppress("UNUSED_PARAMETER") onStateChanged: (() -> Unit)? = null
    ) {
        if (!ENABLE_TEST_MENU) return
        val dp = { v: Int -> UiStyleHelper.dp(context, v) }
        val accentHex = UiStyleHelper.accentHex(context)
        val accentColor = UiStyleHelper.parseColorCached(accentHex)
        val goldHex = UiStyleHelper.medalMetalHex(context, 3)
        val goldColor = UiStyleHelper.parseColorCached(goldHex)
        val strongColor = UiStyleHelper.parseColorCached(UiStyleHelper.textStrongHex(context))
        val mutedColor = UiStyleHelper.parseColorCached(UiStyleHelper.textMutedHex(context))
        val cardAltHex = UiStyleHelper.cardAltHex(context)
        val animEnabled = UiStyleHelper.areAnimationsEnabled(context)

        val root = LinearLayout(context).apply {
            orientation = VERTICAL
            setPadding(dp(20), dp(4), dp(20), dp(8))
        }

        root.addView(
            TextView(context).apply {
                text = DemoModeHelper.str(context, R.string.app_ann_test_kicker)
                setTextColor(goldColor)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                setTypeface(typeface, Typeface.BOLD)
                isAllCaps = true
                letterSpacing = 0.08f
            },
            LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT)
        )
        root.addView(
            TextView(context).apply {
                text = DemoModeHelper.str(context, R.string.app_ann_test_title)
                setTextColor(strongColor)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 18f)
                setTypeface(typeface, Typeface.BOLD)
                setPadding(0, dp(2), 0, dp(10))
            },
            LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT)
        )

        val contentHost = LinearLayout(context).apply { orientation = VERTICAL }

        // 1. Kaikki 6 vuoden profiilikorttia maskotteineen (täsmälleen kuten vuosiraportissa)
        contentHost.addView(
            TextView(context).apply {
                text = DemoModeHelper.str(
                    context,
                    R.string.dev_gallery_profiles_header,
                    YearlyFunStatsHelper.ProfileKind.values().size
                )
                setTextColor(accentColor)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                setTypeface(typeface, Typeface.BOLD)
                isAllCaps = true
                letterSpacing = 0.05f
                setPadding(0, dp(2), 0, dp(6))
            },
            LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT)
        )
        YearlyFunStatsHelper.appendAllProfilesPreview(context, contentHost, animEnabled)

        // 2. Kaikki mitalit & kunnianauhat + tasosuodatin (Kaikki / Kulta / Hopea / Pronssi)
        contentHost.addView(
            TextView(context).apply {
                text = DemoModeHelper.str(context, R.string.dev_gallery_medals_header)
                setTextColor(accentColor)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                setTypeface(typeface, Typeface.BOLD)
                isAllCaps = true
                letterSpacing = 0.05f
                setPadding(0, dp(6), 0, dp(6))
            },
            LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT)
        )

        val tierBar = UiStyleHelper.SlidingSegmentBar(context, paddingDp = 3).apply {
            applyTheme(cardAltHex)
        }
        val medalsHost = LinearLayout(context).apply { orientation = VERTICAL }

        val tierOptions: List<Pair<Int, HolidayMedalHelper.MedalTier?>> = listOf(
            R.string.req_filter_all to null,
            R.string.medal_tier_gold to HolidayMedalHelper.MedalTier.GOLD,
            R.string.medal_tier_silver to HolidayMedalHelper.MedalTier.SILVER,
            R.string.medal_tier_bronze to HolidayMedalHelper.MedalTier.BRONZE
        )
        var selectedTierIdx = 0

        fun renderMedalsForTier(tier: HolidayMedalHelper.MedalTier?) {
            medalsHost.removeAllViews()
            val previewMedals = HolidayMedalHelper.buildAllPreviewMedals(tierFilter = tier)
            HolidayMedalHelper.appendYearMedalsCard(
                context = context,
                parent = medalsHost,
                medals = previewMedals,
                animateEnabled = animEnabled
            )
        }

        tierOptions.forEachIndexed { idx, (labelRes, tier) ->
            val segBtn = Button(context).apply {
                text = DemoModeHelper.str(context, labelRes)
                isAllCaps = false
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                setPadding(dp(4), 0, dp(4), 0)
                minWidth = 0
                minimumWidth = 0
                minHeight = 0
                minimumHeight = dp(32)
                setOnClickListener {
                    if (selectedTierIdx != idx) {
                        UiStyleHelper.performTickHaptic(it)
                        selectedTierIdx = idx
                        tierBar.selectIndex(idx, animate = true)
                        renderMedalsForTier(tier)
                    }
                }
            }
            tierBar.addSegmentButton(segBtn, heightDp = 32)
        }
        tierBar.selectIndex(0, animate = false)
        renderMedalsForTier(null)

        contentHost.addView(
            tierBar,
            LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(8)
            }
        )
        contentHost.addView(medalsHost, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

        val maxScrollH = (context.resources.displayMetrics.heightPixels * 0.68f)
            .toInt()
            .coerceAtLeast(dp(340))
        val scroll = object : ScrollView(context) {
            override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
                super.onMeasure(widthMeasureSpec, MeasureSpec.makeMeasureSpec(maxScrollH, MeasureSpec.AT_MOST))
            }
        }.apply {
            overScrollMode = View.OVER_SCROLL_IF_CONTENT_SCROLLS
            addView(contentHost)
        }
        root.addView(scroll, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

        val dialog = UiStyleHelper.createBottomSheetDialog(
            context = context,
            contentView = root,
            wrapInScrollView = false,
            dragHeaderExtraPx = dp(64),
            canChildScrollUp = { scroll.scrollY > 0 || scroll.canScrollVertically(-1) },
            accentHex = goldHex
        )

        val btnClose = Button(context).apply {
            text = DemoModeHelper.str(context, R.string.ui_a4b30410)
            isAllCaps = false
            setTextColor(mutedColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            setTypeface(typeface, Typeface.BOLD)
            background = UiStyleHelper.rippleTransparentBg(context, 12f)
            setOnClickListener {
                UiStyleHelper.performTickHaptic(it)
                dialog.dismiss()
            }
        }
        root.addView(btnClose, LayoutParams(LayoutParams.MATCH_PARENT, dp(40)).apply { topMargin = dp(6) })

        dialog.show()
    }
    // [ANNOUNCEMENT_TEST_CODE_END]"""


def patch_app_announcements_helper(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text
    if (
        "const val ENABLE_TEST_MENU = true" in text
        and "YearlyFunStatsHelper.appendAllProfilesPreview(" in text
        and "HolidayMedalHelper.buildAllPreviewMedals(" in text
        and "PREF_DEBUG_FORCE_ALL" not in text
    ):
        print("  [OK - jo sovellettu] AppAnnouncementsHelper.kt")
        return False

    # 1. Tarvittavat importit (View & ScrollView)
    if "import android.view.View" not in text:
        text = text.replace("import android.view.Gravity\n", "import android.view.Gravity\nimport android.view.View\n", 1)
    if "import android.widget.ScrollView" not in text:
        text = text.replace("import android.widget.TextView\n", "import android.widget.ScrollView\nimport android.widget.TextView\n", 1)

    # 2. Kytke kehitysgalleria päälle (vaikka auditointipatchi olisi asettanut sen falseksi)
    text = text.replace("const val ENABLE_TEST_MENU = false", "const val ENABLE_TEST_MENU = true", 1)

    # 3. Poista PREF_DEBUG_FORCE_ALL ja forceAll-pakotus getActiveAnnouncements-metodista
    text = re.sub(r'^[ \t]*private const val PREF_DEBUG_FORCE_ALL = [^\n]+\n', "", text, flags=re.MULTILINE)
    text = text.replace("        val forceAll = ENABLE_TEST_MENU && isDebugForceAllEnabled(context)\n", "", 1)
    text = text.replace("        val forceAll = false\n", "", 1)
    text = text.replace("if (forceAll || isYearlyWindow)", "if (isYearlyWindow)", 1)
    text = text.replace(
        "        val showPastFetchTip = forceAll || (\n"
        "            !isDemo &&\n"
        "                realDays >= PAST_FETCH_TIP_MIN_DAYS &&\n"
        "                countPastCachedMonths(context, today) < PAST_FETCH_TIP_MAX_EXISTING_MONTHS\n"
        "            )",
        "        val showPastFetchTip = !isDemo &&\n"
        "            realDays >= PAST_FETCH_TIP_MIN_DAYS &&\n"
        "            countPastCachedMonths(context, today) < PAST_FETCH_TIP_MAX_EXISTING_MONTHS",
        1,
    )
    text = text.replace(
        "val showFeedbackTip = forceAll || (!isDemo && realDays >= FEEDBACK_TIP_MIN_DAYS)",
        "val showFeedbackTip = !isDemo && realDays >= FEEDBACK_TIP_MIN_DAYS",
        1,
    )

    # 4. Korvaa [ANNOUNCEMENT_TEST_CODE_START]..[ANNOUNCEMENT_TEST_CODE_END] uudella galleriakortilla
    pat_test_block = re.compile(
        r'[ \t]*// \[ANNOUNCEMENT_TEST_CODE_START\][\s\S]*?// \[ANNOUNCEMENT_TEST_CODE_END\]'
    )
    if pat_test_block.search(text):
        text = pat_test_block.sub(lambda _m: NEW_GALLERY_TEST_CODE, text, count=1)
    else:
        anchor_active = "    /**\n     * Palauttaa tällä hetkellä ajankohtaiset Vuorovahdin omat tiedotteet"
        if anchor_active not in text:
            print("  [VIRHE] Testikoodilohkon ankkuria ei löytynyt: AppAnnouncementsHelper.kt")
            return False
        text = text.replace(anchor_active, NEW_GALLERY_TEST_CODE + "\n\n" + anchor_active, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] AppAnnouncementsHelper.kt")
        return True
    return False


def remove_test_menu(root: Path) -> int:
    pkg = root / "app/src/main/java/fi/numeron/vuorovahti"
    res = root / "app/src/main/res"
    changed = 0

    about_p = pkg / "SettingsAboutTabBuilder.kt"
    if about_p.exists():
        text, nl = read_text_keep_nl(about_p)
        orig = text
        text = re.sub(
            r'\n[ \t]*// \[ANNOUNCEMENT_TEST_TRIGGER_START\][\s\S]*?// \[ANNOUNCEMENT_TEST_TRIGGER_END\]',
            "",
            text,
        )
        if text != orig:
            write_text_keep_nl(about_p, text, nl)
            print("  [POISTETTU TESTIVALIKKO] SettingsAboutTabBuilder.kt")
            changed += 1
        else:
            print("  [OK - jo poistettu] SettingsAboutTabBuilder.kt")

    ann_p = pkg / "AppAnnouncementsHelper.kt"
    if ann_p.exists():
        text, nl = read_text_keep_nl(ann_p)
        orig = text
        text = text.replace("const val ENABLE_TEST_MENU = true", "const val ENABLE_TEST_MENU = false")
        text = re.sub(
            r'\n[ \t]*// \[ANNOUNCEMENT_TEST_CODE_START\][\s\S]*?// \[ANNOUNCEMENT_TEST_CODE_END\]\n?',
            "\n",
            text,
        )
        body_no_imp = "\n".join(l for l in text.splitlines() if not l.startswith("import "))
        if not re.search(r"\bScrollView\b", body_no_imp):
            text = text.replace("import android.widget.ScrollView\n", "", 1)
        if not re.search(r"\bView\b", body_no_imp):
            text = text.replace("import android.view.View\n", "", 1)
        if text != orig:
            write_text_keep_nl(ann_p, text, nl)
            print("  [POISTETTU TESTIVALIKKO] AppAnnouncementsHelper.kt")
            changed += 1
        else:
            print("  [OK - jo poistettu] AppAnnouncementsHelper.kt")

    for rel in ["values/strings.xml", "values-fi/strings.xml"]:
        p = res / rel
        if not p.exists():
            continue
        text, nl = read_text_keep_nl(p)
        orig = text
        for k in OBSOLETE_TEST_STRING_KEYS + GALLERY_TEST_STRING_KEYS:
            pat = re.compile(rf'^[ \t]*<string name="{re.escape(k)}"[^>]*>.*?</string>[ \t]*\n?', re.MULTILINE | re.DOTALL)
            text = pat.sub("", text)
        if text != orig:
            write_text_keep_nl(p, text, nl)
            print(f"  [POISTETTU TESTITEKSTIT] {rel}")
            changed += 1
        else:
            print(f"  [OK - jo poistettu] {rel}")

    print(f"\nTestitoiminnon poisto valmis! Muokattuja tiedostoja: {changed}.")
    return 0


def main() -> int:
    root = find_repo_root()
    if root is None:
        print("[VIRHE] Projektin juurihakemistoa ei löytynyt.")
        return 1

    if "--remove-test-menu" in sys.argv[1:]:
        return remove_test_menu(root)

    pkg = root / "app/src/main/java/fi/numeron/vuorovahti"
    res = root / "app/src/main/res"
    changed = 0

    for rel, entries in [
        ("values/strings.xml", EN_STRINGS),
        ("values-fi/strings.xml", FI_STRINGS),
    ]:
        p = res / rel
        if not p.exists():
            print(f"[VIRHE] Tiedostoa ei löytynyt: {rel}")
            return 1
        if patch_strings_xml(p, entries, rel):
            changed += 1

    for fname, fn in [
        ("UiStyleHelper.kt", patch_ui_style_helper),
        ("YearlyFunStatsHelper.kt", patch_yearly_fun_stats_helper),
        ("HolidayMedalHelper.kt", patch_holiday_medal_helper),
        ("AppAnnouncementsHelper.kt", patch_app_announcements_helper),
    ]:
        p = pkg / fname
        if not p.exists():
            print(f"[VIRHE] Tiedostoa ei löytynyt: {fname}")
            return 1
        if fn(p):
            changed += 1

    print(f"\nValmis! Muokattuja tiedostoja: {changed}.")
    print("Huom: app/build.gradle.kts-versiota ei korotettu, koska build.yml hoitaa versionkorotuksen.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
