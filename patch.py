#!/usr/bin/env python3
"""
Numeron Vuorovahti – Idempotentti patch.py:
1) Keskitää toivevälimuistin (active + old) latauksen NativeShiftsView.kt-tiedostossa
   yhteen apumetodiin (loadCachedUserRequestsDistinct) päällekkäisen koodin vähentämiseksi
2) Poistaa päällekkäisen toisen versionCode-commit-vaiheen .github/workflows/build.yml-tiedostosta
   (patch.py hoitaa versionkorotuksen ja commitin kerralla)
3) Nostaa versionCode +1 ja versionName +1 app/build.gradle.kts-tiedostossa vain muutosten yhteydessä
"""

import re
import sys
from pathlib import Path

OLD_WEEK_REQ_BLOCK = '        if (!DemoModeHelper.isDemoEnabled(context)) {\n            val cachedReqs = try {\n                NumeronApiClient.loadCachedRequests(context, "active").orEmpty() +\n                    NumeronApiClient.loadCachedRequests(context, "old").orEmpty()\n            } catch (_: Exception) {\n                emptyList()\n            }\n            if (cachedReqs.any { item ->\n                    val fromD = item.dateFrom ?: return@any false\n                    val toD = item.dateTo ?: fromD\n                    !toD.isBefore(monday) && !fromD.isAfter(sunday)\n                }\n            ) {\n                return true\n            }\n        }'
NEW_WEEK_REQ_BLOCK = '        if (!DemoModeHelper.isDemoEnabled(context)) {\n            val cachedReqs = loadCachedUserRequestsDistinct()\n            if (cachedReqs.any { item ->\n                    val fromD = item.dateFrom ?: return@any false\n                    val toD = item.dateTo ?: fromD\n                    !toD.isBefore(monday) && !fromD.isAfter(sunday)\n                }\n            ) {\n                return true\n            }\n        }'

OLD_SUMMARY_REQ_BLOCK = '        if (DemoModeHelper.isDemoEnabled(context)) return null\n        val cachedReqs = try {\n            (NumeronApiClient.loadCachedRequests(context, "active").orEmpty() +\n                NumeronApiClient.loadCachedRequests(context, "old").orEmpty())\n                .distinctBy { it.id }\n        } catch (_: Exception) {\n            emptyList()\n        }'
NEW_SUMMARY_REQ_BLOCK = '        if (DemoModeHelper.isDemoEnabled(context)) return null\n        val cachedReqs = loadCachedUserRequestsDistinct()'

HELPER_ANCHOR = '    private fun resolveRequestStatusLabel(item: PersonRequestItem?, en: Boolean): String {'
HELPER_NEW = '    private fun loadCachedUserRequestsDistinct(): List<PersonRequestItem> {\n        if (DemoModeHelper.isDemoEnabled(context)) return emptyList()\n        return try {\n            (NumeronApiClient.loadCachedRequests(context, "active").orEmpty() +\n                NumeronApiClient.loadCachedRequests(context, "old").orEmpty())\n                .distinctBy { it.id }\n        } catch (_: Exception) {\n            emptyList()\n        }\n    }\n\n    private fun resolveRequestStatusLabel(item: PersonRequestItem?, en: Boolean): String {'

OLD_YML_STEP = '      - name: Commit and push version bump\n        run: |\n          git config --global user.name \'GitHub Action\'\n          git config --global user.email \'action@github.com\'\n          git add app/build.gradle.kts\n          git commit -m "Auto-update versionCode" || echo "No changes to commit"\n          git push\n\n'
NEW_YML_STEP = ''


def find_file(filename: str) -> Path | None:
    candidates = [
        Path("app/src/main/java/fi/numeron/vuorovahti") / filename,
        Path("src/main/java/fi/numeron/vuorovahti") / filename,
        Path(".github/workflows") / filename,
        Path("app") / filename,
        Path(filename),
    ]
    for c in candidates:
        if c.exists():
            return c
    for p in Path(".").rglob(filename):
        if ".git" not in p.parts and "build" not in p.parts:
            return p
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


def replace_once(text: str, old: str, new: str, label: str) -> str:
    if old and new and old in new:
        if new in text:
            print(f"  [OK - jo sovellettu] {label}")
            return text
        if old in text:
            print(f"  [PÄIVITETTY] {label}")
            return text.replace(old, new, 1)
    else:
        if old in text:
            print(f"  [PÄIVITETTY] {label}")
            return text.replace(old, new, 1)
        if new and new in text:
            print(f"  [OK - jo sovellettu] {label}")
            return text
    print(f"  [VAROITUS - kohdetta ei löytynyt] {label}")
    return text


def patch_native_shifts_view(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    text = replace_once(text, HELPER_ANCHOR, HELPER_NEW, "NativeShiftsView: lisätty loadCachedUserRequestsDistinct-apumetodi")
    text = replace_once(text, OLD_WEEK_REQ_BLOCK, NEW_WEEK_REQ_BLOCK, "NativeShiftsView: keskitetty välimuistitoiveiden luku viikkotarkistuksessa")
    text = replace_once(text, OLD_SUMMARY_REQ_BLOCK, NEW_SUMMARY_REQ_BLOCK, "NativeShiftsView: keskitetty välimuistitoiveiden luku toivekoosteessa")

    if text != orig:
        write_text_keep_nl(path, text, nl)
        return True
    return False


def patch_workflow(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    if OLD_YML_STEP in text:
        updated = text.replace(OLD_YML_STEP, NEW_YML_STEP, 1)
        write_text_keep_nl(path, updated, nl)
        print("  [PÄIVITETTY] build.yml: poistettu päällekkäinen versionCode-commit-vaihe")
        return True
    print("  [OK - jo sovellettu] build.yml: päällekkäinen versionCode-commit-vaihe")
    return False


def patch_build_gradle(path: Path, should_bump: bool) -> bool:
    if not should_bump:
        print("  [OK] Ei muutoksia, versiota ei koroteta")
        return False
    text, nl = read_text_keep_nl(path)
    orig = text

    m_code = re.search(r"versionCode\s*=\s*(\d+)", text)
    if m_code:
        old_v = int(m_code.group(1))
        text = text[:m_code.start()] + f"versionCode = {old_v + 1}" + text[m_code.end():]
        print(f"  [PÄIVITETTY] versionCode {old_v} -> {old_v + 1}")

    m_name = re.search(r'versionName\s*=\s*"(\d+)\.(\d+)\.(\d+)"', text)
    if m_name:
        maj, minor, patch_n = int(m_name.group(1)), int(m_name.group(2)), int(m_name.group(3))
        text = text[:m_name.start()] + f'versionName = "{maj}.{minor}.{patch_n + 1}"' + text[m_name.end():]
        print(f'  [PÄIVITETTY] versionName "{maj}.{minor}.{patch_n}" -> "{maj}.{minor}.{patch_n + 1}"')

    if text != orig:
        write_text_keep_nl(path, text, nl)
        return True
    return False


def main() -> int:
    changed = 0
    nsv_path = find_file("NativeShiftsView.kt")
    if nsv_path is not None:
        print(f"Käsitellään: {nsv_path}")
        if patch_native_shifts_view(nsv_path):
            changed += 1

    yml_path = find_file("build.yml")
    if yml_path is not None:
        print(f"Käsitellään: {yml_path}")
        if patch_workflow(yml_path):
            changed += 1

    gr_path = find_file("build.gradle.kts")
    if gr_path is not None:
        print(f"Käsitellään: {gr_path}")
        if patch_build_gradle(gr_path, should_bump=(changed > 0)):
            changed += 1

    print(f"\nValmis! Muokattuja tiedostoja: {changed}.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
