#!/usr/bin/env python3
# Numeron Vuorovahti - Numeronin tiedotteiden katselu ja palautus etusivulle asetuksista (patch.py)
#
# 1. NativeBulletinsSheet.kt:
#    - Lisää isBulletinHidden(), countHiddenBulletins(), unhideBulletin() ja unhideAllBulletins()
#    - Päivittää showBulletinDetailSheet()-kortin: jos tiedote on piilotettu, näyttää "Palauta etusivulle"
#      -painikkeen "Piilota"-painikkeen sijaan
#    - Lisää showManageBulletinsSheet()-näkymän, josta näkee kaikki Numeronin verkkosivun tiedotteet
#      (sekä etusivulla olevat että piilotetut), voi päivittää tiedotteet suoraan verkosta, lukea
#      tiedotteen koko sisällön ja palauttaa yksittäisen tai kaikki piilotetut tiedotteet etusivulle
# 2. SettingsDialogHelper.kt:
#    - Lisää "Numeronin tiedotteet" -kortin ja "Katso tiedotteet" -painikkeen Asetusten Yleiset-välilehdelle
#      (näyttää myös tiedotteiden ja piilotettujen määrän) sekä onBulletinsChanged-takaisinkutsun
# 3. NativeStampView.kt & MainActivity.kt:
#    - Lisää NativeStampView.refreshBulletinsDisplay()-metodin ja kytkee sen asetusten
#      onBulletinsChanged-kutsuun, jotta etusivun tiedotekortti päivittyy heti palautuksen/piilotuksen jälkeen
# 4. res/values/strings.xml & res/values-fi/strings.xml:
#    - Lisää FI/EN-lokalisoidut tekstit tiedotteiden hallintaan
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


def ensure_import_exact(text: str, import_line: str) -> str:
    if re.search(r"^" + re.escape(import_line) + r"\s*$", text, flags=re.MULTILINE):
        return text
    matches = list(re.finditer(r"^import [^\n]+$", text, flags=re.MULTILINE))
    if matches:
        last = matches[-1]
        return text[: last.end()] + "\n" + import_line + text[last.end() :]
    return import_line + "\n" + text


# 1. strings.xml & values-fi/strings.xml
def patch_strings_xml(root: Path) -> int:
    new_strings = [
        ("bulletins_section_title", "Numeron bulletins", "Numeronin tiedotteet"),
        (
            "bulletins_section_desc",
            "View bulletins from the Numeron website and restore hidden bulletins back to the home screen.",
            "Katso Numeronin verkkosivun tiedotteet ja palauta piilotetut tiedotteet takaisin etusivulle.",
        ),
        ("bulletins_open_btn", "View bulletins", "Katso tiedotteet"),
        ("bulletins_btn_with_count", "View bulletins (%1$d)", "Katso tiedotteet (%1$d)"),
        (
            "bulletins_btn_with_hidden",
            "View bulletins (%1$d • %2$d hidden)",
            "Katso tiedotteet (%1$d • %2$d piilotettu)",
        ),
        ("bulletins_status_home", "On home", "Etusivulla"),
        ("bulletins_status_hidden", "Hidden", "Piilotettu"),
        ("bulletins_restore_short", "Restore", "Palauta"),
        ("bulletins_restore_to_home", "Restore to home", "Palauta etusivulle"),
        ("bulletins_restored_toast", "Bulletin restored to home screen", "Tiedote palautettu etusivulle"),
        (
            "bulletins_restore_all",
            "Restore all hidden to home (%1$d)",
            "Palauta kaikki piilotetut etusivulle (%1$d)",
        ),
        (
            "bulletins_restored_all_toast",
            "All hidden bulletins restored to home screen",
            "Kaikki piilotetut tiedotteet palautettu etusivulle",
        ),
        ("bulletins_refresh_desc", "Refresh bulletins", "Päivitä tiedotteet"),
        ("bulletins_loading", "Loading bulletins from Numeron…", "Haetaan tiedotteita Numeronista…"),
        ("bulletins_updating", "Updating from Numeron…", "Päivitetään Numeronista…"),
        ("bulletins_empty", "No active bulletins on the Numeron website.", "Ei aktiivisia tiedotteita Numeronin verkkosivulla."),
        ("bulletins_fetch_failed", "Could not load bulletins from Numeron.", "Tiedotteiden haku Numeronista epäonnistui."),
        (
            "bulletins_cached_refresh_failed",
            "Showing saved bulletins (refresh failed)",
            "Näytetään tallennetut tiedotteet (päivitys epäonnistui)",
        ),
        ("bulletins_summary_counts", "%1$d on home • %2$d hidden", "%1$d etusivulla • %2$d piilotettu"),
        ("bulletins_summary_all_home", "%1$d bulletins on home screen", "%1$d tiedotetta etusivulla"),
    ]

    changed = 0
    for rel, is_fi in [
        ("app/src/main/res/values/strings.xml", False),
        ("app/src/main/res/values-fi/strings.xml", True),
    ]:
        p = root / rel
        if not p.exists():
            continue
        text, nl = read_text_keep_nl(p)
        orig = text
        add_lines = []
        for key, en_val, fi_val in new_strings:
            if f'name="{key}"' not in text:
                val = fi_val if is_fi else en_val
                add_lines.append(f'    <string name="{key}">{val}</string>')
        if add_lines and "</resources>" in text:
            insert_block = "\n".join(add_lines) + "\n"
            idx = text.rindex("</resources>")
            text = text[:idx] + insert_block + text[idx:]
        if text != orig:
            write_text_keep_nl(p, text, nl)
            print(f"  [PÄIVITETTY] {rel}: lisätty {len(add_lines)} tiedotetekstiä")
            changed += 1
        else:
            print(f"  [OK - jo sovellettu] {rel}")
    return changed


# 2. NativeBulletinsSheet.kt
def patch_native_bulletins_sheet(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    for imp in [
        "import android.content.res.ColorStateList",
        "import android.widget.ProgressBar",
        "import kotlinx.coroutines.CoroutineScope",
        "import kotlinx.coroutines.Dispatchers",
        "import kotlinx.coroutines.Job",
        "import kotlinx.coroutines.SupervisorJob",
        "import kotlinx.coroutines.cancel",
        "import kotlinx.coroutines.launch",
        "import kotlinx.coroutines.withContext",
    ]:
        text = ensure_import_exact(text, imp)

    # 2a. Add isBulletinHidden, countHiddenBulletins, unhideBulletin, unhideAllBulletins
    old_hide_fn = """    fun hideBulletin(context: Context, item: BulletinItem) {
        val fp = bulletinFingerprint(item)
        if (fp.isEmpty()) return
        if (DemoModeHelper.isDemoEnabled(context)) {
            synchronized(hiddenLock) {
                demoHiddenFingerprints.add(fp)
            }
            return
        }
        synchronized(hiddenLock) {
            val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            val updated = HashSet<String>(prefs.getStringSet(PREF_HIDDEN_BULLETINS, null).orEmpty())
            if (updated.add(fp)) {
                prefs.edit().putStringSet(PREF_HIDDEN_BULLETINS, updated).apply()
            }
        }
    }"""

    new_hide_fn = old_hide_fn + """

    fun isBulletinHidden(context: Context, item: BulletinItem): Boolean {
        val hidden = getHiddenFingerprints(context)
        if (hidden.isEmpty()) return false
        val fp = bulletinFingerprint(item)
        val legacy = legacyBulletinFingerprint(item)
        return (fp.isNotEmpty() && fp in hidden) || (legacy.isNotEmpty() && legacy in hidden)
    }

    fun countHiddenBulletins(context: Context, items: List<BulletinItem>): Int {
        if (items.isEmpty()) return 0
        val hidden = getHiddenFingerprints(context)
        if (hidden.isEmpty()) return 0
        var count = 0
        for (item in items) {
            val fp = bulletinFingerprint(item)
            val legacy = legacyBulletinFingerprint(item)
            if ((fp.isNotEmpty() && fp in hidden) || (legacy.isNotEmpty() && legacy in hidden)) {
                count++
            }
        }
        return count
    }

    fun unhideBulletin(context: Context, item: BulletinItem): Boolean {
        val fp = bulletinFingerprint(item)
        val legacy = legacyBulletinFingerprint(item)
        if (fp.isEmpty() && legacy.isEmpty()) return false
        if (DemoModeHelper.isDemoEnabled(context)) {
            return synchronized(hiddenLock) {
                var removed = false
                if (fp.isNotEmpty() && demoHiddenFingerprints.remove(fp)) removed = true
                if (legacy.isNotEmpty() && demoHiddenFingerprints.remove(legacy)) removed = true
                removed
            }
        }
        return synchronized(hiddenLock) {
            val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            val current = prefs.getStringSet(PREF_HIDDEN_BULLETINS, null) ?: return@synchronized false
            val updated = HashSet<String>(current)
            var removed = false
            if (fp.isNotEmpty() && updated.remove(fp)) removed = true
            if (legacy.isNotEmpty() && updated.remove(legacy)) removed = true
            if (removed) {
                val editor = prefs.edit()
                if (updated.isEmpty()) {
                    editor.remove(PREF_HIDDEN_BULLETINS)
                } else {
                    editor.putStringSet(PREF_HIDDEN_BULLETINS, updated)
                }
                editor.apply()
            }
            removed
        }
    }

    fun unhideAllBulletins(context: Context): Boolean {
        if (DemoModeHelper.isDemoEnabled(context)) {
            return synchronized(hiddenLock) {
                val hadAny = demoHiddenFingerprints.isNotEmpty()
                demoHiddenFingerprints.clear()
                hadAny
            }
        }
        return synchronized(hiddenLock) {
            val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            val current = prefs.getStringSet(PREF_HIDDEN_BULLETINS, null)
            val hadAny = !current.isNullOrEmpty()
            if (hadAny) {
                prefs.edit().remove(PREF_HIDDEN_BULLETINS).apply()
            }
            hadAny
        }
    }"""

    if "fun unhideBulletin(" not in text and old_hide_fn in text:
        text = text.replace(old_hide_fn, new_hide_fn, 1)

    # 2b. Make showBulletinDetailSheet show "Palauta etusivulle" when bulletin is currently hidden
    old_detail_btn = """        val btnHide = Button(context).apply {
            text = DemoModeHelper.str(context, R.string.ui_44ffe2dc)
            isAllCaps = false
            setTextColor(Color.parseColor(negFg))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            setTypeface(null, Typeface.BOLD)
            background = UiStyleHelper.rippleHairlineBg(context, negBg, 12f, "#33F87171", negBd)
            setOnClickListener {
                UiStyleHelper.performTickHaptic(it)
                hideBulletin(context, item)
                onSeenChanged?.invoke()
                Toast.makeText(
                    context,
                    DemoModeHelper.str(context, R.string.ui_4ecdda68),
                    Toast.LENGTH_SHORT
                ).show()
                dialog.dismiss()
            }
        }"""

    new_detail_btn = """        val isHiddenNow = isBulletinHidden(context, item)
        val (posBg, posBd, posFg) = UiStyleHelper.positiveColors(context)
        val btnHide = Button(context).apply {
            isAllCaps = false
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            setTypeface(null, Typeface.BOLD)
            if (isHiddenNow) {
                text = DemoModeHelper.str(context, R.string.bulletins_restore_to_home)
                setTextColor(Color.parseColor(posFg))
                background = UiStyleHelper.rippleHairlineBg(context, posBg, 12f, strokeHex = posBd)
                setOnClickListener {
                    UiStyleHelper.performTickHaptic(it)
                    unhideBulletin(context, item)
                    onSeenChanged?.invoke()
                    Toast.makeText(
                        context,
                        DemoModeHelper.str(context, R.string.bulletins_restored_toast),
                        Toast.LENGTH_SHORT
                    ).show()
                    dialog.dismiss()
                }
            } else {
                text = DemoModeHelper.str(context, R.string.ui_44ffe2dc)
                setTextColor(Color.parseColor(negFg))
                background = UiStyleHelper.rippleHairlineBg(context, negBg, 12f, "#33F87171", negBd)
                setOnClickListener {
                    UiStyleHelper.performTickHaptic(it)
                    hideBulletin(context, item)
                    onSeenChanged?.invoke()
                    Toast.makeText(
                        context,
                        DemoModeHelper.str(context, R.string.ui_4ecdda68),
                        Toast.LENGTH_SHORT
                    ).show()
                    dialog.dismiss()
                }
            }
        }"""

    if "val isHiddenNow = isBulletinHidden(context, item)" not in text and old_detail_btn in text:
        text = text.replace(old_detail_btn, new_detail_btn, 1)

    # 2c. Add showManageBulletinsSheet() at the end of NativeBulletinsSheet
    old_end = """        root.addView(btnClose, LayoutParams(LayoutParams.MATCH_PARENT, dp(44)))

        dialog.show()
    }
}"""

    new_end = """        root.addView(btnClose, LayoutParams(LayoutParams.MATCH_PARENT, dp(44)))

        dialog.show()
    }

    fun showManageBulletinsSheet(
        context: Context,
        onBulletinsChanged: (() -> Unit)? = null
    ) {
        val dp = { v: Int -> UiStyleHelper.dp(context, v) }
        val accentHex = UiStyleHelper.accentHex(context)
        val accentColor = Color.parseColor(accentHex)
        val strongColor = Color.parseColor(UiStyleHelper.textStrongHex(context))
        val secondaryColor = Color.parseColor(UiStyleHelper.textSecondaryHex(context))
        val mutedHex = UiStyleHelper.textMutedHex(context)
        val mutedColor = Color.parseColor(mutedHex)
        val cardAltHex = UiStyleHelper.cardAltHex(context)
        val btnBgHex = UiStyleHelper.headerCellHex(context)
        val (posBg, posBd, posFg) = UiStyleHelper.positiveColors(context)
        val (warnBg, warnBd, warnFg) = UiStyleHelper.warningColors(context)
        val (infoBg, infoBd, infoFg) = UiStyleHelper.infoColors(context)
        val (negBg, negBd, negFg) = UiStyleHelper.negativeColors(context)
        val posFgColor = Color.parseColor(posFg)
        val warnFgColor = Color.parseColor(warnFg)
        val infoFgColor = Color.parseColor(infoFg)
        val negFgColor = Color.parseColor(negFg)

        val root = LinearLayout(context).apply {
            orientation = VERTICAL
            setPadding(dp(20), dp(4), dp(20), dp(8))
        }

        val headerRow = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val titleCol = LinearLayout(context).apply {
            orientation = VERTICAL
        }
        titleCol.addView(
            TextView(context).apply {
                text = DemoModeHelper.str(context, R.string.ui_12952415)
                setTextColor(accentColor)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                setTypeface(null, Typeface.BOLD)
                letterSpacing = 0.08f
            },
            LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT)
        )
        titleCol.addView(
            TextView(context).apply {
                text = DemoModeHelper.str(context, R.string.bulletins_section_title)
                setTextColor(strongColor)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 18.5f)
                setTypeface(null, Typeface.BOLD)
                setPadding(0, dp(2), 0, 0)
            },
            LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT)
        )
        headerRow.addView(titleCol, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))

        val btnRefresh = ImageButton(context).apply {
            setImageDrawable(UiStyleHelper.tintedIconDrawable(context, R.drawable.ic_refresh, accentHex, 18))
            background = UiStyleHelper.rippleHairlineBg(context, btnBgHex, 99f)
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            contentDescription = DemoModeHelper.str(context, R.string.bulletins_refresh_desc)
        }
        headerRow.addView(btnRefresh, LayoutParams(dp(38), dp(38)).apply { marginStart = dp(8) })
        root.addView(headerRow, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

        val statusRow = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(6), 0, dp(10))
        }
        val statusSpinner = ProgressBar(context).apply {
            isIndeterminate = true
            indeterminateTintList = ColorStateList.valueOf(accentColor)
            visibility = View.GONE
        }
        statusRow.addView(statusSpinner, LayoutParams(dp(15), dp(15)).apply { marginEnd = dp(8) })
        val statusTv = TextView(context).apply {
            setTextColor(mutedColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            UiStyleHelper.applyTabularNums(this)
        }
        statusRow.addView(statusTv, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
        root.addView(statusRow, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

        val listHost = LinearLayout(context).apply {
            orientation = VERTICAL
        }
        root.addView(listHost, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

        val btnRestoreAll = Button(context).apply {
            isAllCaps = false
            setTextColor(infoFgColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            setTypeface(null, Typeface.BOLD)
            background = UiStyleHelper.rippleHairlineBg(context, infoBg, 12f, strokeHex = infoBd)
            visibility = View.GONE
        }
        root.addView(
            btnRestoreAll,
            LayoutParams(LayoutParams.MATCH_PARENT, dp(44)).apply { bottomMargin = dp(8) }
        )

        val btnClose = Button(context).apply {
            text = DemoModeHelper.str(context, R.string.ui_a4b30410)
            isAllCaps = false
            setTextColor(secondaryColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            setTypeface(null, Typeface.BOLD)
            background = UiStyleHelper.rippleHairlineBg(context, btnBgHex, 12f)
        }
        root.addView(btnClose, LayoutParams(LayoutParams.MATCH_PARENT, dp(44)))

        val dialog = UiStyleHelper.createBottomSheetDialog(context, root, accentHex = accentHex)
        val sheetScope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
        var fetchJob: Job? = null
        dialog.setOnDismissListener {
            fetchJob?.cancel()
            fetchJob = null
            sheetScope.cancel()
        }
        btnClose.setOnClickListener {
            UiStyleHelper.performTickHaptic(it)
            dialog.dismiss()
        }

        var currentItems: List<BulletinItem> = emptyList()
        var isFetching = false
        var fetchErrorText: String? = null

        fun renderList() {
            if (!dialog.isShowing) return
            listHost.removeAllViews()
            statusSpinner.visibility = if (isFetching) View.VISIBLE else View.GONE
            btnRefresh.isEnabled = !isFetching
            btnRefresh.alpha = if (isFetching) 0.45f else 1f

            val hiddenCount = countHiddenBulletins(context, currentItems)
            val visibleCount = (currentItems.size - hiddenCount).coerceAtLeast(0)

            statusTv.text = when {
                isFetching && currentItems.isEmpty() -> DemoModeHelper.str(context, R.string.bulletins_loading)
                isFetching -> DemoModeHelper.str(context, R.string.bulletins_updating)
                fetchErrorText != null -> fetchErrorText
                currentItems.isEmpty() -> DemoModeHelper.str(context, R.string.bulletins_empty)
                hiddenCount > 0 -> DemoModeHelper.str(context, R.string.bulletins_summary_counts, visibleCount, hiddenCount)
                else -> DemoModeHelper.str(context, R.string.bulletins_summary_all_home, visibleCount)
            }
            statusTv.setTextColor(if (!isFetching && fetchErrorText != null && currentItems.isEmpty()) negFgColor else mutedColor)

            if (hiddenCount > 0) {
                btnRestoreAll.text = DemoModeHelper.str(context, R.string.bulletins_restore_all, hiddenCount)
                btnRestoreAll.visibility = View.VISIBLE
            } else {
                btnRestoreAll.visibility = View.GONE
            }

            if (currentItems.isEmpty()) {
                if (isFetching) {
                    val spinWrap = LinearLayout(context).apply {
                        orientation = VERTICAL
                        gravity = Gravity.CENTER
                        setPadding(0, dp(22), 0, dp(26))
                    }
                    spinWrap.addView(
                        ProgressBar(context).apply {
                            isIndeterminate = true
                            indeterminateTintList = ColorStateList.valueOf(accentColor)
                        },
                        LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT)
                    )
                    listHost.addView(spinWrap, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
                } else if (fetchErrorText != null) {
                    listHost.addView(
                        TextView(context).apply {
                            text = fetchErrorText
                            setTextColor(negFgColor)
                            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
                            setTypeface(null, Typeface.BOLD)
                            background = UiStyleHelper.hairlineBg(context, negBg, 12f, negBd)
                            setPadding(dp(14), dp(12), dp(14), dp(12))
                        },
                        LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(12) }
                    )
                } else {
                    listHost.addView(
                        TextView(context).apply {
                            text = DemoModeHelper.str(context, R.string.bulletins_empty)
                            setTextColor(mutedColor)
                            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
                            background = UiStyleHelper.hairlineBg(context, cardAltHex, 12f)
                            setPadding(dp(14), dp(12), dp(14), dp(12))
                        },
                        LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(12) }
                    )
                }
                return
            }

            for (i in currentItems.indices) {
                val item = currentItems[i]
                val isHidden = isBulletinHidden(context, item)
                val preview = formatBulletinPreview(item.htmlBody)

                val row = LinearLayout(context).apply {
                    orientation = HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    background = UiStyleHelper.rippleHairlineBg(context, cardAltHex, 12f)
                    setPadding(dp(13), dp(11), dp(8), dp(11))
                    setOnClickListener {
                        UiStyleHelper.performTickHaptic(it)
                        showBulletinDetailSheet(
                            context = context,
                            item = item,
                            onDismissReturn = null,
                            onSeenChanged = {
                                onBulletinsChanged?.invoke()
                                renderList()
                            }
                        )
                    }
                }

                val textCol = LinearLayout(context).apply {
                    orientation = VERTICAL
                }
                textCol.addView(
                    TextView(context).apply {
                        text = item.title.ifBlank { DemoModeHelper.str(context, R.string.ui_37bb6ee3) }
                        setTextColor(if (isHidden) secondaryColor else strongColor)
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f)
                        setTypeface(null, Typeface.BOLD)
                        maxLines = 2
                        ellipsize = TextUtils.TruncateAt.END
                    },
                    LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT)
                )

                val metaRow = LinearLayout(context).apply {
                    orientation = HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(0, dp(4), 0, 0)
                }
                val badgeTv = TextView(context).apply {
                    text = if (isHidden) {
                        DemoModeHelper.str(context, R.string.bulletins_status_hidden)
                    } else {
                        DemoModeHelper.str(context, R.string.bulletins_status_home)
                    }
                    setTextColor(if (isHidden) warnFgColor else posFgColor)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
                    setTypeface(null, Typeface.BOLD)
                    background = UiStyleHelper.hairlineBg(
                        context,
                        if (isHidden) warnBg else posBg,
                        99f,
                        if (isHidden) warnBd else posBd
                    )
                    setPadding(dp(7), dp(2), dp(7), dp(2))
                }
                metaRow.addView(badgeTv, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT))
                if (item.dateText.isNotBlank()) {
                    metaRow.addView(
                        TextView(context).apply {
                            text = item.dateText
                            setTextColor(mutedColor)
                            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                            setPadding(dp(8), 0, 0, 0)
                            UiStyleHelper.applyTabularNums(this)
                        },
                        LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT)
                    )
                }
                textCol.addView(metaRow, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

                if (preview.isNotEmpty()) {
                    textCol.addView(
                        TextView(context).apply {
                            text = preview
                            setTextColor(if (isHidden) mutedColor else secondaryColor)
                            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                            maxLines = 2
                            ellipsize = TextUtils.TruncateAt.END
                            setPadding(0, dp(4), 0, 0)
                        },
                        LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT)
                    )
                }

                row.addView(textCol, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))

                if (isHidden) {
                    val btnRestore = Button(context).apply {
                        text = DemoModeHelper.str(context, R.string.bulletins_restore_short)
                        isAllCaps = false
                        setTextColor(posFgColor)
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                        setTypeface(null, Typeface.BOLD)
                        background = UiStyleHelper.rippleHairlineBg(context, posBg, 10f, strokeHex = posBd)
                        setPadding(dp(10), dp(4), dp(10), dp(4))
                        minWidth = 0
                        minimumWidth = 0
                        minHeight = 0
                        minimumHeight = dp(32)
                        setOnClickListener {
                            UiStyleHelper.performTickHaptic(it)
                            unhideBulletin(context, item)
                            onBulletinsChanged?.invoke()
                            Toast.makeText(
                                context,
                                DemoModeHelper.str(context, R.string.bulletins_restored_toast),
                                Toast.LENGTH_SHORT
                            ).show()
                            renderList()
                        }
                    }
                    row.addView(
                        btnRestore,
                        LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply {
                            marginStart = dp(8)
                        }
                    )
                } else {
                    row.addView(
                        ImageView(context).apply {
                            setImageDrawable(UiStyleHelper.tintedIconDrawable(context, R.drawable.ic_chevron_small, mutedHex))
                            scaleType = ImageView.ScaleType.CENTER_INSIDE
                        },
                        LayoutParams(dp(16), dp(16)).apply { marginStart = dp(6) }
                    )
                    row.addView(
                        ImageButton(context).apply {
                            setImageDrawable(UiStyleHelper.tintedIconDrawable(context, R.drawable.ic_nav_close, mutedHex, 15))
                            background = UiStyleHelper.rippleTransparentBg(context, 99f)
                            scaleType = ImageView.ScaleType.CENTER_INSIDE
                            contentDescription = DemoModeHelper.str(context, R.string.ui_d6f3ec95)
                            setOnClickListener {
                                UiStyleHelper.performTickHaptic(it)
                                hideBulletin(context, item)
                                onBulletinsChanged?.invoke()
                                Toast.makeText(
                                    context,
                                    DemoModeHelper.str(context, R.string.ui_4ecdda68),
                                    Toast.LENGTH_SHORT
                                ).show()
                                renderList()
                            }
                        },
                        LayoutParams(dp(34), dp(34)).apply { marginStart = dp(2) }
                    )
                }

                listHost.addView(
                    row,
                    LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                        bottomMargin = if (i < currentItems.lastIndex) dp(8) else dp(12)
                    }
                )
            }
        }

        fun loadBulletins(forceNetwork: Boolean) {
            fetchJob?.cancel()
            fetchErrorText = null
            if (DemoModeHelper.isDemoEnabled(context)) {
                currentItems = DemoModeHelper.generateDemoBulletins(context)
                isFetching = false
                renderList()
                return
            }
            if (UrlNormalizer.getSavedBaseUrl(context).isBlank()) {
                currentItems = emptyList()
                isFetching = false
                fetchErrorText = DemoModeHelper.str(context, R.string.ui_59bcb5b4)
                renderList()
                return
            }
            isFetching = true
            renderList()
            fetchJob = sheetScope.launch {
                if (!forceNetwork && currentItems.isEmpty()) {
                    val cached = withContext(Dispatchers.IO) {
                        NumeronCacheStore.loadCachedBulletins(context)
                    }
                    if (!dialog.isShowing) return@launch
                    if (!cached.isNullOrEmpty()) {
                        currentItems = cached
                        renderList()
                    }
                }
                val fetched = try {
                    NumeronBulletinsApi.fetchBulletins(context)
                } catch (_: Exception) {
                    null
                }
                if (!dialog.isShowing) return@launch
                isFetching = false
                if (fetched != null) {
                    currentItems = fetched
                    fetchErrorText = null
                    onBulletinsChanged?.invoke()
                } else {
                    fetchErrorText = if (currentItems.isNotEmpty()) {
                        DemoModeHelper.str(context, R.string.bulletins_cached_refresh_failed)
                    } else {
                        DemoModeHelper.str(context, R.string.bulletins_fetch_failed)
                    }
                }
                renderList()
            }
        }

        btnRestoreAll.setOnClickListener {
            UiStyleHelper.performTickHaptic(it)
            unhideAllBulletins(context)
            onBulletinsChanged?.invoke()
            Toast.makeText(
                context,
                DemoModeHelper.str(context, R.string.bulletins_restored_all_toast),
                Toast.LENGTH_SHORT
            ).show()
            renderList()
        }
        btnRefresh.setOnClickListener {
            UiStyleHelper.performTickHaptic(it)
            loadBulletins(forceNetwork = true)
        }

        dialog.show()
        loadBulletins(forceNetwork = false)
    }
}"""

    if "fun showManageBulletinsSheet(" not in text and old_end in text:
        text = text.replace(old_end, new_end, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] NativeBulletinsSheet.kt: lisätty unhide-metodit & showManageBulletinsSheet()")
        return True
    print("  [OK - jo sovellettu] NativeBulletinsSheet.kt")
    return False


# 3. SettingsDialogHelper.kt
def patch_settings_dialog_helper(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    old_sig = """    fun showSettingsDialog(
        context: Context,
        onManualSync: () -> Unit,
        onManageChanges: () -> Unit,
        onTestNotification: (Int) -> Unit,
        onSaved: () -> Unit
    ) {"""

    new_sig = """    fun showSettingsDialog(
        context: Context,
        onManualSync: () -> Unit,
        onManageChanges: () -> Unit,
        onTestNotification: (Int) -> Unit,
        onSaved: () -> Unit,
        onBulletinsChanged: () -> Unit = {}
    ) {"""

    if "onBulletinsChanged: () -> Unit = {}" not in text and old_sig in text:
        text = text.replace(old_sig, new_sig, 1)

    old_after_status = """        statusCard.getChildAt(statusCard.childCount - 1).setOnClickListener { SettingsSystemHelper.openBatteryOptimizationSettings(context) }

        // =====================================================================
        // OSIO 2: KALENTERI & ULKOASU (secCal)"""

    new_after_status = """        statusCard.getChildAt(statusCard.childCount - 1).setOnClickListener { SettingsSystemHelper.openBatteryOptimizationSettings(context) }

        val bulletinsSettingsCard = ui.createSectionCard(secConn, DemoModeHelper.str(context, R.string.bulletins_section_title))
        bulletinsSettingsCard.addView(
            TextView(context).apply {
                text = DemoModeHelper.str(context, R.string.bulletins_section_desc)
                setTextColor(mutedTextColor)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                setPadding(0, 0, 0, dp(10))
            }
        )
        val btnManageBulletins = Button(context).apply {
            text = DemoModeHelper.str(context, R.string.bulletins_open_btn)
            ui.styleButton(this, themeInfoBg, themeInfoBd, themeInfoFg)
        }
        bulletinsSettingsCard.addView(btnManageBulletins)

        fun updateBulletinsButtonLabel(items: List<BulletinItem>?) {
            val list = items.orEmpty()
            val hidden = NativeBulletinsSheet.countHiddenBulletins(context, list)
            btnManageBulletins.text = when {
                hidden > 0 -> DemoModeHelper.str(context, R.string.bulletins_btn_with_hidden, list.size, hidden)
                list.isNotEmpty() -> DemoModeHelper.str(context, R.string.bulletins_btn_with_count, list.size)
                else -> DemoModeHelper.str(context, R.string.bulletins_open_btn)
            }
        }

        // =====================================================================
        // OSIO 2: KALENTERI & ULKOASU (secCal)"""

    if "val btnManageBulletins =" not in text and old_after_status in text:
        text = text.replace(old_after_status, new_after_status, 1)

    old_async_io = """                val changesCount = CalendarChangeTracker.getLastChanges(context).size
                arrayOf<Any>(cals, u, p, blocked, changesCount)"""
    new_async_io = """                val changesCount = CalendarChangeTracker.getLastChanges(context).size
                val cachedBulletins = if (isDemoActive) {
                    DemoModeHelper.generateDemoBulletins(context)
                } else {
                    NumeronCacheStore.loadCachedBulletins(context).orEmpty()
                }
                arrayOf<Any>(cals, u, p, blocked, changesCount, cachedBulletins)"""
    if "val cachedBulletins = if (isDemoActive)" not in text and old_async_io in text:
        text = text.replace(old_async_io, new_async_io, 1)

    old_async_apply = """            val baseLabel = DemoModeHelper.str(context, R.string.ui_91c04807)
            btnChanges.text = if (pendingChangesCount > 0) "$baseLabel ($pendingChangesCount)" else baseLabel
        }"""
    new_async_apply = """            val baseLabel = DemoModeHelper.str(context, R.string.ui_91c04807)
            btnChanges.text = if (pendingChangesCount > 0) "$baseLabel ($pendingChangesCount)" else baseLabel
            @Suppress("UNCHECKED_CAST")
            val loadedBulletins = loadedData[5] as? List<BulletinItem>
            updateBulletinsButtonLabel(loadedBulletins)
        }"""
    if "updateBulletinsButtonLabel(loadedBulletins)" not in text and old_async_apply in text:
        text = text.replace(old_async_apply, new_async_apply, 1)

    old_clicks = """        btnChanges.setOnClickListener {
            handleRequestClose { onManageChanges() }
        }"""
    new_clicks = """        btnManageBulletins.setOnClickListener {
            UiStyleHelper.performTickHaptic(it)
            NativeBulletinsSheet.showManageBulletinsSheet(
                context = context,
                onBulletinsChanged = {
                    onBulletinsChanged()
                    if (!isDialogDismissed) {
                        val freshCached = if (DemoModeHelper.isDemoEnabled(context)) {
                            DemoModeHelper.generateDemoBulletins(context)
                        } else {
                            NumeronCacheStore.loadCachedBulletins(context)
                        }
                        updateBulletinsButtonLabel(freshCached)
                    }
                }
            )
        }
        btnChanges.setOnClickListener {
            handleRequestClose { onManageChanges() }
        }"""
    if "btnManageBulletins.setOnClickListener" not in text and old_clicks in text:
        text = text.replace(old_clicks, new_clicks, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] SettingsDialogHelper.kt: lisätty Numeronin tiedotteet -kortti & painike")
        return True
    print("  [OK - jo sovellettu] SettingsDialogHelper.kt")
    return False


# 4. NativeStampView.kt
def patch_native_stamp_view(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    old_fast_path = """            renderStateIfChanged(existing)
            loadBulletinsAsync(forceNetwork = false, epoch = epoch)"""
    new_fast_path = """            renderStateIfChanged(existing)
            renderBulletinsCard()
            loadBulletinsAsync(forceNetwork = false, epoch = epoch)"""
    if "renderStateIfChanged(existing)\n            renderBulletinsCard()" not in text and old_fast_path in text:
        text = text.replace(old_fast_path, new_fast_path, 1)

    old_render_bul = "    private fun renderBulletinsCard() {"
    new_render_bul = """    fun refreshBulletinsDisplay() {
        if (DemoModeHelper.isDemoEnabled(context)) {
            currentBulletins = DemoModeHelper.generateDemoBulletins(context)
            renderBulletinsCard()
            return
        }
        scope.launch {
            val cached = withContext(Dispatchers.IO) {
                NumeronCacheStore.loadCachedBulletins(context)
            }
            if (!isAttachedToWindow) return@launch
            if (cached != null) {
                currentBulletins = cached
            }
            renderBulletinsCard()
        }
    }

    private fun renderBulletinsCard() {"""
    if "fun refreshBulletinsDisplay()" not in text and old_render_bul in text:
        text = text.replace(old_render_bul, new_render_bul, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] NativeStampView.kt: lisätty refreshBulletinsDisplay() & etusivun tiedotepäivitys")
        return True
    print("  [OK - jo sovellettu] NativeStampView.kt")
    return False


# 5. MainActivity.kt
def patch_main_activity(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    old_call = """                onTestNotification = { mins -> triggerTestReminderNotification(mins) },
                onSaved = {"""
    new_call = """                onTestNotification = { mins -> triggerTestReminderNotification(mins) },
                onBulletinsChanged = { nativeStampView?.refreshBulletinsDisplay() },
                onSaved = {"""
    if "onBulletinsChanged = {" not in text and old_call in text:
        text = text.replace(old_call, new_call, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] MainActivity.kt: kytketty onBulletinsChanged -> nativeStampView?.refreshBulletinsDisplay()")
        return True
    print("  [OK - jo sovellettu] MainActivity.kt")
    return False


def main() -> int:
    root = find_repo_root()
    if root is None:
        print("[VIRHE] Projektin juurihakemistoa ei löytynyt.")
        return 1

    pkg = root / "app/src/main/java/fi/numeron/vuorovahti"
    changed = 0

    changed += patch_strings_xml(root)

    for fname, fn in [
        ("NativeBulletinsSheet.kt", patch_native_bulletins_sheet),
        ("SettingsDialogHelper.kt", patch_settings_dialog_helper),
        ("NativeStampView.kt", patch_native_stamp_view),
        ("MainActivity.kt", patch_main_activity),
    ]:
        p = pkg / fname
        if p.exists():
            print(f"Käsitellään: {p.relative_to(root)}")
            if fn(p):
                changed += 1
        else:
            print(f"  [VIRHE] Tiedostoa ei löytynyt: {fname}")
            return 1

    print(f"\nValmis! Muokattuja tiedostoja: {changed}.")
    print("Huom: app/build.gradle.kts-versiota ei korotettu, koska build.yml hoitaa versionkorotuksen.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
