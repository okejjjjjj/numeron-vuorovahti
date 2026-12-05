import zipfile
from pathlib import Path

for zp in sorted(Path(".").glob("vuorovahti-launcher-icons*.zip")):
    with zipfile.ZipFile(zp, "r") as zf:
        for name in zf.namelist():
            if name.startswith("app/") and not name.endswith("/"):
                target = Path(name)
                target.parent.mkdir(parents=True, exist_ok=True)
                target.write_bytes(zf.read(name))
    zp.unlink()
    print(f"Purettu ja poistettu: {zp.name}")
