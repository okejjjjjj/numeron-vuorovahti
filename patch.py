#!/usr/bin/env python3
# Numeron Vuorovahti - Demotilan testausvinkit tiedotteisiin (patch.py)
#
# 1. DemoModeHelper.kt:
#    - Säilyttää 1. tiedotteen (dynaaminen toiveiden määräaikatiedote)
#    - Korvaa 2. ja 3. demotiedotteen sovelluksen testausvinkeillä
#      (leimaukset, toiveet + 30 s ilmoitus, kalenteri, haku, vieras osasto, asetukset & teemat)
# 2. values-fi/strings.xml & values/strings.xml:
#    - Lisää/päivittää demo_bulletin_tips_1_* ja demo_bulletin_tips_2_* merkkijonot (FI & EN)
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


def upsert_string(text: str, key: str, value: str) -> str:
    pattern = rf'(<string name="{re.escape(key)}">)[^<]*(</string>)'
    if re.search(pattern, text):
        return re.sub(pattern, lambda m: f"{m.group(1)}{value}{m.group(2)}", text, count=1)
    if "</resources>" in text:
        return text.replace("</resources>", f'    <string name="{key}">{value}</string>\n</resources>', 1)
    return text


def patch_demo_mode_helper(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    old_b2 = """            BulletinItem(
                title = str(context, R.string.ui_e97111fd),
                dateText = today.minusDays(6).format(FMT_FULL_DATE),
                htmlBody = str(context, R.string.ui_e910d5f3)
            ),
            BulletinItem(
                title = str(context, R.string.ui_6b731233),
                dateText = today.minusDays(14).format(FMT_FULL_DATE),
                htmlBody = str(context, R.string.ui_1caa24d7)
            )"""

    new_b2 = """            BulletinItem(
                title = str(context, R.string.demo_bulletin_tips_1_title),
                dateText = today.minusDays(2).format(FMT_FULL_DATE),
                htmlBody = str(context, R.string.demo_bulletin_tips_1_html)
            ),
            BulletinItem(
                title = str(context, R.string.demo_bulletin_tips_2_title),
                dateText = today.minusDays(4).format(FMT_FULL_DATE),
                htmlBody = str(context, R.string.demo_bulletin_tips_2_html)
            )"""

    if old_b2 in text:
        text = text.replace(old_b2, new_b2, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] DemoModeHelper.kt: demotiedotteet 2 ja 3 korvattu testausvinkeillä")
        return True
    print("  [OK - jo sovellettu] DemoModeHelper.kt")
    return False


STRINGS_FI = [
    (
        "demo_bulletin_tips_1_title",
        "Demotilan testausvinkit: leimaukset ja toiveet",
    ),
    (
        "demo_bulletin_tips_1_html",
        "&lt;p&gt;&lt;b&gt;Leimaukset:&lt;/b&gt; Kokeile etusivun leimausnappia, &lt;i&gt;Lisää puuttuva leimaus&lt;/i&gt; -lomaketta sekä yksittäisen leimauksen muokkausta ja poistoa historiasta.&lt;/p&gt;"
        "&lt;p&gt;&lt;b&gt;Toiveet ja vuoromuutokset:&lt;/b&gt; Lisää uusi toive &lt;i&gt;Toiveet&lt;/i&gt;-välilehdellä. Demotilassa toive käsitellään 30 sekunnin sisällä ilmoituksen kera (ei vastaa oikeaa tilannetta), ja hyväksytty toive mukauttaa kalenterin vuoroja muutosmerkintöineen.&lt;/p&gt;",
    ),
    (
        "demo_bulletin_tips_2_title",
        "Vinkit kalenteriin, hakuun ja asetuksiin",
    ),
    (
        "demo_bulletin_tips_2_html",
        "&lt;p&gt;&lt;b&gt;Kalenteri ja haku:&lt;/b&gt; Vieraan osaston korostus (↗, Hoivakoti Mäntylä) on demossa valmiina päällä. Kokeile yläpalkin hakua (vapaat viikonloput, aamut, illat, yöt, lomat, toiveet), viikkoluetteloa sekä vuorolistan jakamista kuvana tai tekstinä.&lt;/p&gt;"
        "&lt;p&gt;&lt;b&gt;Asetukset ja teemat:&lt;/b&gt; Testaa asetuksista vaaleaa, tummaa ja AMOLED-teemaa, vuorojen värejä, kielen vaihtoa (FI/EN) sekä Live-leimausilmoitusta. Kaikki demotiedot ovat keksittyjä ja poistuvat automaattisesti demotilasta poistuttaessa.&lt;/p&gt;",
    ),
]

STRINGS_EN = [
    (
        "demo_bulletin_tips_1_title",
        "Demo tips: time stamps and requests",
    ),
    (
        "demo_bulletin_tips_1_html",
        "&lt;p&gt;&lt;b&gt;Time stamps:&lt;/b&gt; Try the main clock-in/out button, the &lt;i&gt;Add missing stamp&lt;/i&gt; form, and editing or deleting individual stamps from the history list.&lt;/p&gt;"
        "&lt;p&gt;&lt;b&gt;Requests and shift changes:&lt;/b&gt; Add a new request on the &lt;i&gt;Requests&lt;/i&gt; tab. In demo mode it is processed within 30 seconds with a notification (does not reflect real-life processing), and approved requests update the calendar with change highlights.&lt;/p&gt;",
    ),
    (
        "demo_bulletin_tips_2_title",
        "Tips for calendar, search and settings",
    ),
    (
        "demo_bulletin_tips_2_html",
        "&lt;p&gt;&lt;b&gt;Calendar and search:&lt;/b&gt; Other-location highlighting (↗, Care Home Mäntylä) is enabled by default in demo mode. Try the top-bar search (free weekends, mornings, evenings, nights, leaves, requests), the week list, and sharing shifts as an image or text.&lt;/p&gt;"
        "&lt;p&gt;&lt;b&gt;Settings and themes:&lt;/b&gt; Try Light, Dark, and AMOLED themes, custom shift colors, language switching (FI/EN), and the Live stamp notification in Settings. All demo data is fictional and cleared automatically when exiting demo mode.&lt;/p&gt;",
    ),
]


def patch_strings(path: Path, is_fi: bool) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    pairs = STRINGS_FI if is_fi else STRINGS_EN
    for key, val in pairs:
        text = upsert_string(text, key, val)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print(f"  [PÄIVITETTY] {path.parent.name}/{path.name}")
        return True
    print(f"  [OK - jo sovellettu] {path.parent.name}/{path.name}")
    return False


def main() -> int:
    root = find_repo_root()
    if root is None:
        print("[VIRHE] Projektin juurihakemistoa ei löytynyt.")
        return 1

    dmh = root / "app/src/main/java/fi/numeron/vuorovahti/DemoModeHelper.kt"
    if not dmh.exists():
        print("[VIRHE] Tiedostoa ei löytynyt: DemoModeHelper.kt")
        return 1

    changed = 0
    if patch_demo_mode_helper(dmh):
        changed += 1

    for rel, is_fi in [
        ("app/src/main/res/values-fi/strings.xml", True),
        ("app/src/main/res/values/strings.xml", False),
    ]:
        sp = root / rel
        if not sp.exists():
            print(f"[VIRHE] Tiedostoa ei löytynyt: {rel}")
            return 1
        if patch_strings(sp, is_fi):
            changed += 1

    print(f"\nValmis! Muokattuja tiedostoja: {changed}.")
    print("Huom: app/build.gradle.kts-versiota ei korotettu, koska build.yml hoitaa versionkorotuksen.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
