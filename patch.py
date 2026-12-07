#!/usr/bin/env python3
# Numeron Vuorovahti - Toiveet-näkymän Lisää-FAB alaoikealle (patch.py)
#
# - Siirtää + Lisää -painikkeen otsikkoriviltä pyöreäksi, korkeakontrastiseksi
#   kelluvaksi toimintopainikkeeksi (FAB) alaoikealle (56dp, elevation 8dp,
#   selkeä reunus + syvä tausta, jotta erottuu myös pitkän toivelistan päällä)
# - Lisää listan alareunaan riittävän alapaddingin (dp(88)), jotta viimeinenkin
#   toivekortti mahtuu rullaamaan FAB-napin yläpuolelle eikä jää sen alle piiloon
# - Säilyttää päivitysnapin (↻) yläoikealla otsikkorivillä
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


def strip_comments_keep_tpl(code: str) -> str:
    out = []
    i = 0
    n = len(code)
    in_s = in_t = in_lc = in_bc = False
    while i < n:
        if in_lc:
            if code[i] == "\n":
                in_lc = False
                out.append("\n")
            i += 1
            continue
        if in_bc:
            if code[i : i + 2] == "*/":
                in_bc = False
                i += 2
                continue
            if code[i] == "\n":
                out.append("\n")
            i += 1
            continue
        if in_t:
            if code[i : i + 3] == '"""':
                in_t = False
                i += 3
                out.append(" ")
                continue
            if code[i] == "$":
                if i + 1 < n and code[i + 1] == "{":
                    depth = 1
                    j = i + 2
                    while j < n and depth > 0:
                        if code[j] == "{":
                            depth += 1
                        elif code[j] == "}":
                            depth -= 1
                        j += 1
                    out.append(" " + code[i + 2 : j - 1] + " ")
                    i = j
                    continue
                m = re.match(r"\$([A-Za-z_][A-Za-z0-9_]*)", code[i:])
                if m:
                    out.append(" " + m.group(1) + " ")
                    i += len(m.group(0))
                    continue
            if code[i] == "\n":
                out.append("\n")
            i += 1
            continue
        if in_s:
            if code[i] == "\\" and i + 1 < n:
                i += 2
                continue
            if code[i] == '"':
                in_s = False
                i += 1
                out.append(" ")
                continue
            if code[i] == "$":
                if i + 1 < n and code[i + 1] == "{":
                    depth = 1
                    j = i + 2
                    while j < n and depth > 0:
                        if code[j] == "{":
                            depth += 1
                        elif code[j] == "}":
                            depth -= 1
                        j += 1
                    out.append(" " + code[i + 2 : j - 1] + " ")
                    i = j
                    continue
                m = re.match(r"\$([A-Za-z_][A-Za-z0-9_]*)", code[i:])
                if m:
                    out.append(" " + m.group(1) + " ")
                    i += len(m.group(0))
                    continue
            i += 1
            continue
        if code[i : i + 2] == "//":
            in_lc = True
            i += 2
            continue
        if code[i : i + 2] == "/*":
            in_bc = True
            i += 2
            continue
        if code[i : i + 3] == '"""':
            in_t = True
            i += 3
            continue
        if code[i] == '"':
            in_s = True
            i += 1
            continue
        out.append(code[i])
        i += 1
    return "".join(out)


def remove_unused_imports_in_text(text: str) -> str:
    body = strip_comments_keep_tpl(
        "\n".join(
            l for l in text.splitlines()
            if not l.strip().startswith(("import ", "package "))
        )
    )
    out_lines = []
    for l in text.splitlines(keepends=True):
        ls = l.strip()
        if ls.startswith("import ") and not ls.endswith(".*"):
            sym = ls.split(".")[-1].strip()
            if " as " in sym:
                sym = sym.split(" as ")[-1].strip()
            if not re.search(r"\b" + re.escape(sym) + r"\b", body):
                continue
        out_lines.append(l)
    return "".join(out_lines)


def patch_native_requests_view(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    text = ensure_import_exact(text, "import android.view.ViewOutlineProvider")

    old_fields = """    private val txtTitle: TextView
    private val btnAdd: Button
    private val btnRefresh: ImageButton"""
    new_fields = """    private val txtTitle: TextView
    private val btnAdd: ImageButton
    private val btnRefresh: ImageButton"""
    if old_fields in text:
        text = text.replace(old_fields, new_fields, 1)

    old_refresh_add = """        titleRow.addView(
            btnRefresh,
            LayoutParams(dp(38), dp(38)).apply {
                marginEnd = dp(8)
            }
        )"""
    new_refresh_add = """        titleRow.addView(
            btnRefresh,
            LayoutParams(dp(38), dp(38))
        )"""
    if old_refresh_add in text:
        text = text.replace(old_refresh_add, new_refresh_add, 1)

    old_btn_add_and_host = """        btnAdd = Button(context).apply {
            isAllCaps = false
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            setTypeface(null, Typeface.BOLD)
            background = UiStyleHelper.rippleGradientRoundedBg(context, "#2090D8", "#1675B5", 99f)
            setPadding(dp(14), dp(4), dp(16), dp(4))
            minHeight = 0
            minimumHeight = dp(38)
            compoundDrawablePadding = dp(4)
            setCompoundDrawables(
                UiStyleHelper.tintedIconDrawable(context, R.drawable.ic_plus, "#FFFFFF", 15),
                null,
                null,
                null
            )
            UiStyleHelper.attachPressScale(this)
            setOnClickListener { openNewRequest() }
        }
        titleRow.addView(btnAdd, LayoutParams(LayoutParams.WRAP_CONTENT, dp(38)))
        headerArea.addView(titleRow, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

        // Yhtenäinen segmenttipalkki liukuvalla valintapillerillä
        filterSegmentBar = UiStyleHelper.SlidingSegmentBar(context, paddingDp = 4)

        btnFilterActive = makeFilterButton("active")
        btnFilterOld = makeFilterButton("old")
        btnFilterRemoved = makeFilterButton("removed")

        filterSegmentBar.addSegmentButton(btnFilterActive, heightDp = 34)
        filterSegmentBar.addSegmentButton(btnFilterOld, heightDp = 34)
        filterSegmentBar.addSegmentButton(btnFilterRemoved, heightDp = 34)
        headerArea.addView(
            filterSegmentBar,
            LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(10)
            }
        )

        txtStatus = TextView(context).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            setPadding(dp(2), dp(8), 0, 0)
            UiStyleHelper.applyTabularNums(this)
        }
        headerArea.addView(txtStatus, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

        addView(headerArea, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

        swipeRefresh = SwipeRefreshLayout(context).apply {
            setOnRefreshListener { loadRequests(forceNetwork = true, fromSwipe = true) }
        }

        val scroll = ScrollView(context).apply {
            isFillViewport = true
        }
        listContainer = LinearLayout(context).apply {
            orientation = VERTICAL
            setPadding(dp(14), dp(2), dp(14), dp(14))
        }
        scroll.addView(listContainer, FrameLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        swipeRefresh.addView(scroll)
        addView(swipeRefresh, LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f))"""

    new_btn_add_and_host = """        headerArea.addView(titleRow, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

        // Yhtenäinen segmenttipalkki liukuvalla valintapillerillä
        filterSegmentBar = UiStyleHelper.SlidingSegmentBar(context, paddingDp = 4)

        btnFilterActive = makeFilterButton("active")
        btnFilterOld = makeFilterButton("old")
        btnFilterRemoved = makeFilterButton("removed")

        filterSegmentBar.addSegmentButton(btnFilterActive, heightDp = 34)
        filterSegmentBar.addSegmentButton(btnFilterOld, heightDp = 34)
        filterSegmentBar.addSegmentButton(btnFilterRemoved, heightDp = 34)
        headerArea.addView(
            filterSegmentBar,
            LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(10)
            }
        )

        txtStatus = TextView(context).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            setPadding(dp(2), dp(8), 0, 0)
            UiStyleHelper.applyTabularNums(this)
        }
        headerArea.addView(txtStatus, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

        addView(headerArea, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

        val listHost = FrameLayout(context)

        swipeRefresh = SwipeRefreshLayout(context).apply {
            setOnRefreshListener { loadRequests(forceNetwork = true, fromSwipe = true) }
        }

        val scroll = ScrollView(context).apply {
            isFillViewport = true
            clipToPadding = false
        }
        listContainer = LinearLayout(context).apply {
            orientation = VERTICAL
            setPadding(dp(14), dp(2), dp(14), dp(88))
        }
        scroll.addView(listContainer, FrameLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        swipeRefresh.addView(scroll)
        listHost.addView(
            swipeRefresh,
            FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT)
        )

        btnAdd = ImageButton(context).apply {
            scaleType = ImageView.ScaleType.CENTER
            contentDescription = DemoModeHelper.str(context, R.string.ui_fb0e4405)
            setImageDrawable(UiStyleHelper.tintedIconDrawable(context, R.drawable.ic_plus, "#FFFFFF", 22))
            background = UiStyleHelper.rippleGradientRoundedBg(context, "#259CE8", "#1368A3", 99f)
            elevation = dp(8).toFloat()
            outlineProvider = ViewOutlineProvider.BACKGROUND
            clipToOutline = true
            UiStyleHelper.attachPressScale(this)
            setOnClickListener { openNewRequest() }
        }
        listHost.addView(
            btnAdd,
            FrameLayout.LayoutParams(dp(56), dp(56), Gravity.BOTTOM or Gravity.END).apply {
                marginEnd = dp(16)
                bottomMargin = dp(16)
            }
        )

        addView(listHost, LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f))"""

    if old_btn_add_and_host in text:
        text = text.replace(old_btn_add_and_host, new_btn_add_and_host, 1)

    text = text.replace("        btnAdd.text = DemoModeHelper.str(context, R.string.ui_fb0e4405)\n", "")

    text = remove_unused_imports_in_text(text)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] NativeRequestsView.kt: + Lisää siirretty pyöreäksi FAB-napiksi alaoikealle")
        return True
    print("  [OK - jo sovellettu] NativeRequestsView.kt")
    return False


def main() -> int:
    root = find_repo_root()
    if root is None:
        print("[VIRHE] Projektin juurihakemistoa ei löytynyt.")
        return 1

    pkg = root / "app/src/main/java/fi/numeron/vuorovahti/NativeRequestsView.kt"
    if not pkg.exists():
        print("[VIRHE] Tiedostoa ei löytynyt: NativeRequestsView.kt")
        return 1

    changed = 1 if patch_native_requests_view(pkg) else 0
    print(f"\nValmis! Muokattuja tiedostoja: {changed}.")
    print("Huom: app/build.gradle.kts-versiota ei korotettu, koska build.yml hoitaa versionkorotuksen.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
