#!/usr/bin/env python3
# Numeron Vuorovahti - Leimaussivun visuaaliset parannukset (patch.py)
#
# 1. res/drawable/ic_bulletin_megaphone.xml:
#    - Lisää megafoni-vektorikuvakkeen tiedotekortille
# 2. NativeStampView.kt:
#    - Päivityspainike (btnRefresh): ohut reunus
#    - Seuraava vuoro (txtNextShift): kalenteri-ikoni vasemmalle, vaaleampi pohja ja selkeämpi reunus
#    - LEIMAUS-otsikko (txtStampCaption): pieni kellokuvake tekstin eteen
#    - Leimaa sisään/ulos -nappi (btnPunch): oikea suuntaikoni tekstin eteen tilanteen mukaan
#    - Syykoodivalitsin (btnOptionsToggle & btnReasonSelector): vaaleampi pohja ja selkeämpi reunus
#    - Näytä lisää (btnShowMore): ohut vaakasuora erotinviiva yläpuolelle ja nuoli (→) oikeaan reunaan
#    - Tiedotekortti: pyöristetty megafoni-ikoni vasemmalle sekä ×- ja >-kuvakkeiden järjestyksen vaihto
# 3. NativeStampShiftLogic.kt:
#    - Leimausrivien väliin selkeät ohuet vaakasuorat erotinviivat
#    - Sisään- ja Ulos-pillereihin suuntaikonit, terävämmät reunukset ja vaaleampi pohja
#
# Huom: app/build.gradle.kts-versiota ei koroteta, koska .github/workflows/build.yml hoitaa versionkorotuksen.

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


def ensure_imports(text: str, imports: list[str]) -> str:
    missing = [imp for imp in imports if f"import {imp}" not in text]
    if not missing:
        return text
    lines = text.splitlines()
    last_imp_idx = -1
    for idx, line in enumerate(lines):
        if line.startswith("import "):
            last_imp_idx = idx
    if last_imp_idx >= 0:
        ins = [f"import {imp}" for imp in missing]
        lines = lines[: last_imp_idx + 1] + ins + lines[last_imp_idx + 1 :]
        return "\n".join(lines) + ("\n" if text.endswith("\n") else "")
    return text


MEGAPHONE_XML = """<?xml version="1.0" encoding="utf-8"?>
<vector xmlns:android="http://schemas.android.com/apk/res/android"
    android:width="24dp"
    android:height="24dp"
    android:viewportWidth="24"
    android:viewportHeight="24">
    <path
        android:fillColor="#FFFFFFFF"
        android:pathData="M18,11v2h4v-2h-4zM16,17.61c0.96,0.71 2.21,1.65 3.2,2.39 0.4,-0.53 0.8,-1.07 1.2,-1.6 -0.99,-0.74 -2.24,-1.68 -3.2,-2.4 -0.4,0.54 -0.8,1.08 -1.2,1.61zM20.4,5.6c-0.4,-0.53 -0.8,-1.07 -1.2,-1.6 -0.99,0.74 -2.24,1.68 -3.2,2.4 0.4,0.53 0.8,1.07 1.2,1.6 0.96,-0.72 2.21,-1.65 3.2,-2.4zM4,9c-1.1,0 -2,0.9 -2,2v2c0,1.1 0.9,2 2,2h1v4h2v-4h1l5,3V6L8,9H4zM15.5,12c0,-1.33 -0.58,-2.53 -1.5,-3.35v6.69c0.92,-0.81 1.5,-2.01 1.5,-3.34z" />
</vector>
"""


def patch_megaphone_drawable(path: Path) -> bool:
    if path.exists() and path.read_text(encoding="utf-8").strip() == MEGAPHONE_XML.strip():
        print("  [OK - jo sovellettu] ic_bulletin_megaphone.xml")
        return False
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_text(MEGAPHONE_XML, encoding="utf-8", newline="\n")
    print("  [PÄIVITETTY] ic_bulletin_megaphone.xml")
    return True


def patch_native_stamp_view(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    text = ensure_imports(
        text,
        [
            "android.text.Spannable",
            "android.text.SpannableStringBuilder",
            "android.text.style.ImageSpan",
        ],
    )

    # 1. Fields: imgBulletinIcon & showMoreDivider
    old_field_chevron = "    private val imgBulletinChevron: ImageView"
    new_field_chevron = (
        "    private val imgBulletinIcon: ImageView\n"
        "    private val imgBulletinChevron: ImageView"
    )
    if "private val imgBulletinIcon: ImageView" not in text and old_field_chevron in text:
        text = text.replace(old_field_chevron, new_field_chevron, 1)

    old_field_show_more = "    private val btnShowMore: Button"
    new_field_show_more = (
        "    private val showMoreDivider: View\n"
        "    private val btnShowMore: Button"
    )
    if "private val showMoreDivider: View" not in text and old_field_show_more in text:
        text = text.replace(old_field_show_more, new_field_show_more, 1)

    # 2. txtNextShift: compoundDrawablePadding & gravity
    old_next_shift = """        txtNextShift = TextView(context).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            setPadding(dp(12), dp(9), dp(12), dp(9))
            visibility = View.GONE
            UiStyleHelper.applyTabularNums(this)
        }"""
    new_next_shift = """        txtNextShift = TextView(context).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            gravity = Gravity.CENTER_VERTICAL
            compoundDrawablePadding = dp(8)
            setPadding(dp(12), dp(9), dp(12), dp(9))
            visibility = View.GONE
            UiStyleHelper.applyTabularNums(this)
        }"""
    if "compoundDrawablePadding = dp(8)" not in text and old_next_shift in text:
        text = text.replace(old_next_shift, new_next_shift, 1)

    # 3. txtStampCaption: gravity & compoundDrawablePadding
    old_stamp_cap = """        txtStampCaption = TextView(context).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            setTypeface(null, Typeface.BOLD)
            letterSpacing = 0.08f
            setPadding(0, 0, 0, dp(10))
        }"""
    new_stamp_cap = """        txtStampCaption = TextView(context).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            setTypeface(null, Typeface.BOLD)
            letterSpacing = 0.08f
            gravity = Gravity.CENTER_VERTICAL
            compoundDrawablePadding = dp(6)
            setPadding(0, 0, 0, dp(10))
        }"""
    if "compoundDrawablePadding = dp(6)\n            setPadding(0, 0, 0, dp(10))" not in text and old_stamp_cap in text:
        text = text.replace(old_stamp_cap, new_stamp_cap, 1)

    # 4. btnShowMore: divider above + MATCH_PARENT + right arrow
    old_show_more = """        btnShowMore = Button(context).apply {
            isAllCaps = false
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            setTypeface(null, Typeface.BOLD)
            background = UiStyleHelper.rippleTransparentBg(context, 10f)
            gravity = Gravity.START or Gravity.CENTER_VERTICAL
            setPadding(dp(4), dp(8), dp(10), dp(4))
            minHeight = 0
            minimumHeight = dp(38)
            visibility = View.GONE
            setOnClickListener { loadMoreStamps() }
        }
        historyCard.addView(btnShowMore, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT))"""

    new_show_more = """        showMoreDivider = View(context).apply {
            visibility = View.GONE
        }
        historyCard.addView(
            showMoreDivider,
            LayoutParams(LayoutParams.MATCH_PARENT, dp(1)).apply {
                topMargin = dp(2)
            }
        )

        btnShowMore = Button(context).apply {
            isAllCaps = false
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            setTypeface(null, Typeface.BOLD)
            background = UiStyleHelper.rippleTransparentBg(context, 10f)
            gravity = Gravity.START or Gravity.CENTER_VERTICAL
            setPadding(dp(4), dp(10), dp(4), dp(4))
            minHeight = 0
            minimumHeight = dp(40)
            visibility = View.GONE
            setOnClickListener { loadMoreStamps() }
        }
        historyCard.addView(btnShowMore, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))"""

    if "showMoreDivider = View(context).apply" not in text and old_show_more in text:
        text = text.replace(old_show_more, new_show_more, 1)

    # 5. bulletinLatestRow: megaphone icon on left + swap × and > order on right
    old_bul_row = """        val bulletinTextCol = LinearLayout(context).apply {
            orientation = VERTICAL
        }
        txtBulletinLatestTitle = TextView(context).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f)
            setTypeface(null, Typeface.BOLD)
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
        }
        bulletinTextCol.addView(txtBulletinLatestTitle, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

        txtBulletinLatestMeta = TextView(context).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setPadding(0, dp(3), 0, 0)
            UiStyleHelper.applyTabularNums(this)
        }
        bulletinTextCol.addView(txtBulletinLatestMeta, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

        bulletinLatestRow.addView(bulletinTextCol, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))

        imgBulletinChevron = ImageView(context).apply {
            scaleType = ImageView.ScaleType.CENTER_INSIDE
        }
        bulletinLatestRow.addView(
            imgBulletinChevron,
            LayoutParams(dp(18), dp(18)).apply {
                marginStart = dp(6)
            }
        )

        btnDismissLatestBulletin = ImageButton(context).apply {
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            setOnClickListener {
                val latest = NativeBulletinsSheet.filterVisibleBulletins(context, currentBulletins).firstOrNull()
                    ?: return@setOnClickListener
                UiStyleHelper.performTickHaptic(it)
                NativeBulletinsSheet.hideBulletin(context, latest)
                renderBulletinsCard()
                Toast.makeText(
                    context,
                    DemoModeHelper.str(context, R.string.ui_4ecdda68),
                    Toast.LENGTH_SHORT
                ).show()
            }
        }
        bulletinLatestRow.addView(
            btnDismissLatestBulletin,
            LayoutParams(dp(34), dp(34)).apply {
                marginStart = dp(4)
            }
        )"""

    new_bul_row = """        imgBulletinIcon = ImageView(context).apply {
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            setPadding(dp(8), dp(8), dp(8), dp(8))
        }
        bulletinLatestRow.addView(
            imgBulletinIcon,
            LayoutParams(dp(38), dp(38)).apply {
                marginEnd = dp(12)
            }
        )

        val bulletinTextCol = LinearLayout(context).apply {
            orientation = VERTICAL
        }
        txtBulletinLatestTitle = TextView(context).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f)
            setTypeface(null, Typeface.BOLD)
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
        }
        bulletinTextCol.addView(txtBulletinLatestTitle, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

        txtBulletinLatestMeta = TextView(context).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setPadding(0, dp(3), 0, 0)
            UiStyleHelper.applyTabularNums(this)
        }
        bulletinTextCol.addView(txtBulletinLatestMeta, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

        bulletinLatestRow.addView(bulletinTextCol, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))

        btnDismissLatestBulletin = ImageButton(context).apply {
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            setOnClickListener {
                val latest = NativeBulletinsSheet.filterVisibleBulletins(context, currentBulletins).firstOrNull()
                    ?: return@setOnClickListener
                UiStyleHelper.performTickHaptic(it)
                NativeBulletinsSheet.hideBulletin(context, latest)
                renderBulletinsCard()
                Toast.makeText(
                    context,
                    DemoModeHelper.str(context, R.string.ui_4ecdda68),
                    Toast.LENGTH_SHORT
                ).show()
            }
        }
        bulletinLatestRow.addView(
            btnDismissLatestBulletin,
            LayoutParams(dp(34), dp(34)).apply {
                marginStart = dp(6)
            }
        )

        imgBulletinChevron = ImageView(context).apply {
            scaleType = ImageView.ScaleType.CENTER_INSIDE
        }
        bulletinLatestRow.addView(
            imgBulletinChevron,
            LayoutParams(dp(18), dp(18)).apply {
                marginStart = dp(2)
            }
        )"""

    if "imgBulletinIcon = ImageView(context).apply" not in text and old_bul_row in text:
        text = text.replace(old_bul_row, new_bul_row, 1)

    # 6. applyThemeColors updates
    old_theme_block = """        txtLatestCaption.setTextColor(mutedColor)
        btnShowMore.setTextColor(accentColor)
        txtBulletinsCaption.setTextColor(mutedColor)
        btnAllBulletins.setTextColor(accentColor)
        txtBulletinLatestTitle.setTextColor(strongColor)
        txtBulletinLatestMeta.setTextColor(mutedColor)
        bulletinUnreadDot.background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(accentColor)
        }
        imgBulletinChevron.setImageDrawable(
            UiStyleHelper.tintedIconDrawable(context, R.drawable.ic_chevron_small, UiStyleHelper.textMutedHex(context))
        )
        btnDismissLatestBulletin.setImageDrawable(
            UiStyleHelper.tintedIconDrawable(context, R.drawable.ic_nav_close, UiStyleHelper.textMutedHex(context), 15)
        )
        btnDismissLatestBulletin.background = UiStyleHelper.rippleTransparentBg(context, 99f)

        btnRefresh.setImageDrawable(UiStyleHelper.tintedIconDrawable(context, R.drawable.ic_refresh, accent))
        btnRefresh.background = UiStyleHelper.rippleHairlineBg(context, headerBtn, 99f, strokeHex = null)
        txtNextShift.background = UiStyleHelper.hairlineBg(context, cardAlt, 12f, strokeHex = null)
        btnOptionsToggle.background = UiStyleHelper.rippleHairlineBg(context, cardAlt, 12f, strokeHex = null)
        btnReasonSelector.background = UiStyleHelper.rippleHairlineBg(context, cardAlt, 12f)
        editComment.background = UiStyleHelper.hairlineBg(context, cardAlt, 12f)"""

    new_theme_block = """        val borderHex = UiStyleHelper.borderHex(context)
        val mutedHex = UiStyleHelper.textMutedHex(context)
        val (infoBgHex, infoBdHex, infoFgHex) = UiStyleHelper.infoColors(context)

        txtStampCaption.setCompoundDrawables(
            UiStyleHelper.tintedIconDrawable(context, R.drawable.ic_nav_stamp, mutedHex, 13),
            null,
            null,
            null
        )
        txtNextShift.setCompoundDrawables(
            UiStyleHelper.tintedIconDrawable(context, R.drawable.ic_nav_shifts, mutedHex, 15),
            null,
            null,
            null
        )

        txtLatestCaption.setTextColor(mutedColor)
        showMoreDivider.setBackgroundColor(UiStyleHelper.parseColorCached(UiStyleHelper.gridDividerHex(context)))
        btnShowMore.setTextColor(accentColor)
        btnShowMore.setCompoundDrawables(
            null,
            null,
            UiStyleHelper.tintedIconDrawable(context, R.drawable.ic_chevron_right, mutedHex, 16),
            null
        )
        txtBulletinsCaption.setTextColor(mutedColor)
        btnAllBulletins.setTextColor(accentColor)
        txtBulletinLatestTitle.setTextColor(strongColor)
        txtBulletinLatestMeta.setTextColor(mutedColor)
        bulletinUnreadDot.background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(accentColor)
        }
        imgBulletinIcon.setImageDrawable(
            UiStyleHelper.tintedIconDrawable(context, R.drawable.ic_bulletin_megaphone, infoFgHex, 20)
        )
        imgBulletinIcon.background = UiStyleHelper.hairlineBg(context, infoBgHex, 10f, infoBdHex)
        imgBulletinChevron.setImageDrawable(
            UiStyleHelper.tintedIconDrawable(context, R.drawable.ic_chevron_small, mutedHex)
        )
        btnDismissLatestBulletin.setImageDrawable(
            UiStyleHelper.tintedIconDrawable(context, R.drawable.ic_nav_close, mutedHex, 15)
        )
        btnDismissLatestBulletin.background = UiStyleHelper.rippleTransparentBg(context, 99f)

        btnRefresh.setImageDrawable(UiStyleHelper.tintedIconDrawable(context, R.drawable.ic_refresh, accent))
        btnRefresh.background = UiStyleHelper.rippleHairlineBg(context, headerBtn, 99f, strokeHex = borderHex)
        txtNextShift.background = UiStyleHelper.hairlineBg(context, headerBtn, 12f, strokeHex = borderHex)
        btnOptionsToggle.background = UiStyleHelper.rippleHairlineBg(context, headerBtn, 12f, strokeHex = borderHex)
        btnReasonSelector.background = UiStyleHelper.rippleHairlineBg(context, headerBtn, 12f, strokeHex = borderHex)
        editComment.background = UiStyleHelper.hairlineBg(context, cardAlt, 12f)"""

    if "imgBulletinIcon.setImageDrawable(" not in text and old_theme_block in text:
        text = text.replace(old_theme_block, new_theme_block, 1)

    # 7. btnPunch icon in front of text depending on direction
    old_punch_text = """        val isOutNext = state.nextDirection.equals("OUT", ignoreCase = true)
        btnPunch.isEnabled = !isSubmitting && (state.nextDirection == "IN" || state.nextDirection == "OUT")
        btnPunch.text = if (state.nextDirection == "IN" || state.nextDirection == "OUT") {
            DemoModeHelper.str(context, if (isOutNext) R.string.stamp_btn_clock_out else R.string.stamp_btn_clock_in)
        } else {
            state.punchButtonText.ifEmpty {
                DemoModeHelper.str(context, if (isOutNext) R.string.stamp_btn_clock_out else R.string.stamp_btn_clock_in)
            }
        }"""

    new_punch_text = """        val isOutNext = state.nextDirection.equals("OUT", ignoreCase = true)
        btnPunch.isEnabled = !isSubmitting && (state.nextDirection == "IN" || state.nextDirection == "OUT")
        val punchLabel = if (state.nextDirection == "IN" || state.nextDirection == "OUT") {
            DemoModeHelper.str(context, if (isOutNext) R.string.stamp_btn_clock_out else R.string.stamp_btn_clock_in)
        } else {
            state.punchButtonText.ifEmpty {
                DemoModeHelper.str(context, if (isOutNext) R.string.stamp_btn_clock_out else R.string.stamp_btn_clock_in)
            }
        }
        val punchIconRes = if (isOutNext) R.drawable.ic_notif_stamp_out else R.drawable.ic_notif_stamp_in
        val punchIconHex = if (isOutNext || completed == null) "#FFFFFF" else UiStyleHelper.textSecondaryHex(context)
        val punchIcon = UiStyleHelper.tintedIconDrawable(context, punchIconRes, punchIconHex, 19)
        if (punchIcon != null) {
            val ssb = SpannableStringBuilder("  ").append(punchLabel)
            val align = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) ImageSpan.ALIGN_CENTER else ImageSpan.ALIGN_BOTTOM
            ssb.setSpan(ImageSpan(punchIcon, align), 0, 1, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
            btnPunch.text = ssb
        } else {
            btnPunch.text = punchLabel
        }"""

    if "val punchIconRes = if (isOutNext)" not in text and old_punch_text in text:
        text = text.replace(old_punch_text, new_punch_text, 1)

    # 8. showMoreDivider follows btnShowMore visibility
    old_vis = "        btnShowMore.visibility = if (hasMoreToReveal) View.VISIBLE else View.GONE"
    new_vis = (
        "        showMoreDivider.visibility = if (hasMoreToReveal) View.VISIBLE else View.GONE\n"
        "        btnShowMore.visibility = if (hasMoreToReveal) View.VISIBLE else View.GONE"
    )
    if "showMoreDivider.visibility = if (hasMoreToReveal)" not in text and old_vis in text:
        text = text.replace(old_vis, new_vis, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] NativeStampView.kt")
        return True
    print("  [OK - jo sovellettu] NativeStampView.kt")
    return False


def patch_native_stamp_shift_logic(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    # 1. Clearer 1dp divider between stamp rows
    old_div = "            stampsListContainer.addView(divider, LayoutParams(LayoutParams.MATCH_PARENT, 1))"
    new_div = "            stampsListContainer.addView(divider, LayoutParams(LayoutParams.MATCH_PARENT, dp(1)))"
    if old_div in text:
        text = text.replace(old_div, new_div, 1)

    # 2. Direction icons, sharper borders & lighter background for Sisään / Ulos pills
    old_badge = """        val (badgeBg, badgeBorder, badgeFgColor) = if (row.isIn) {
            Triple(posColors.first, posColors.second, posFgColor)
        } else {
            Triple(negColors.first, negColors.second, negFgColor)
        }
        val dirBadge = TextView(context).apply {
            text = DemoModeHelper.str(context, if (row.isIn) R.string.stamp_dir_in else R.string.stamp_dir_out)
            setTextColor(badgeFgColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            setTypeface(null, Typeface.BOLD)
            background = UiStyleHelper.hairlineBg(context, badgeBg, 99f, badgeBorder)
            setPadding(dp(10), dp(4), dp(10), dp(4))
        }"""

    new_badge = """        val isLight = UiStyleHelper.isLight(context)
        val badgeBg = if (row.isIn) {
            if (isLight) "#DCFCE7" else "#15382B"
        } else {
            if (isLight) "#FEE2E2" else "#3B1B22"
        }
        val badgeBorder = if (row.isIn) {
            if (isLight) "#4ADE80" else "#34D399"
        } else {
            if (isLight) "#F87171" else "#F87171"
        }
        val badgeFgHex = if (row.isIn) posColors.third else negColors.third
        val badgeFgColor = if (row.isIn) posFgColor else negFgColor
        val dirIconRes = if (row.isIn) R.drawable.ic_notif_stamp_in else R.drawable.ic_notif_stamp_out
        val dirBadge = TextView(context).apply {
            text = DemoModeHelper.str(context, if (row.isIn) R.string.stamp_dir_in else R.string.stamp_dir_out)
            setTextColor(badgeFgColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            setTypeface(null, Typeface.BOLD)
            gravity = Gravity.CENTER_VERTICAL
            compoundDrawablePadding = dp(5)
            setCompoundDrawables(
                UiStyleHelper.tintedIconDrawable(context, dirIconRes, badgeFgHex, 13),
                null,
                null,
                null
            )
            background = UiStyleHelper.hairlineBg(context, badgeBg, 9f, badgeBorder)
            setPadding(dp(9), dp(4), dp(10), dp(4))
        }"""

    if "val dirIconRes = if (row.isIn)" not in text and old_badge in text:
        text = text.replace(old_badge, new_badge, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] NativeStampShiftLogic.kt")
        return True
    print("  [OK - jo sovellettu] NativeStampShiftLogic.kt")
    return False


def main() -> int:
    root = find_repo_root()
    if root is None:
        print("[VIRHE] Projektin juurihakemistoa ei löytynyt.")
        return 1

    pkg = root / "app/src/main/java/fi/numeron/vuorovahti"
    drawable_dir = root / "app/src/main/res/drawable"
    changed = 0

    if patch_megaphone_drawable(drawable_dir / "ic_bulletin_megaphone.xml"):
        changed += 1

    for fname, fn in [
        ("NativeStampView.kt", patch_native_stamp_view),
        ("NativeStampShiftLogic.kt", patch_native_stamp_shift_logic),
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
