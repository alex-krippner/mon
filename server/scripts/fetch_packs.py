"""Download the packs pinned in data.lock.json into data/<id>/ (ADR 3).

The same steps as the app's PackInstaller: https only, a safe id, SHA-256 of the .gz, gunzip, then
commit. pack.json (the pinned catalog entry) is written last, so a half-finished pack never counts
as fetched. A pack whose pack.json already matches the lock entry is skipped.

Usage: uv run python scripts/fetch_packs.py [--lock data.lock.json] [--out data]
"""

from __future__ import annotations

import argparse
import gzip
import hashlib
import json
import re
import shutil
import sys
import tempfile
import urllib.request
from pathlib import Path

SERVER_DIR = Path(__file__).resolve().parent.parent
PACK_ID = re.compile(r"^[a-z0-9-]+$")
CHUNK = 1 << 20


def fetch(pack: dict, out: Path) -> None:
    pack_id = pack["id"]
    if not PACK_ID.match(pack_id):
        raise SystemExit(f"invalid pack id: {pack_id!r}")
    if not pack["url"].startswith("https://"):
        raise SystemExit(f"{pack_id}: only https URLs are allowed")

    target = out / pack_id
    meta = target / "pack.json"
    if meta.exists() and json.loads(meta.read_text("utf-8")) == pack:
        print(f"{pack_id}@{pack['version']}: up to date")  # TODO: Use a logger
        return

    out.mkdir(parents=True, exist_ok=True)
    with tempfile.TemporaryDirectory(dir=out) as tmp:
        archive = Path(tmp) / "pack.gz"
        print(f"{pack_id}@{pack['version']}: downloading {pack['url']}")
        digest = hashlib.sha256()
        with urllib.request.urlopen(pack["url"]) as response, archive.open("wb") as file:
            while chunk := response.read(CHUNK):
                digest.update(chunk)
                file.write(chunk)
        if digest.hexdigest() != pack["sha256"]:
            raise SystemExit(f"{pack_id}: sha256 mismatch ({digest.hexdigest()})")

        unpacked = Path(tmp) / "pack.dat"
        with gzip.open(archive, "rb") as source, unpacked.open("wb") as sink:
            shutil.copyfileobj(source, sink, CHUNK)

        # Commit: the old pack.json goes first, pack.json comes last
        meta.unlink(missing_ok=True)
        target.mkdir(exist_ok=True)
        unpacked.replace(target / "pack.dat")
        meta.write_text(json.dumps(pack, indent=2, ensure_ascii=False) + "\n", "utf-8")
    print(f"{pack_id}@{pack['version']}: ok")


def main(argv: list[str]) -> None:
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument("--lock", type=Path, default=SERVER_DIR / "data.lock.json")
    parser.add_argument("--out", type=Path, default=SERVER_DIR / "data")
    args = parser.parse_args(argv)
    for pack in json.loads(args.lock.read_text("utf-8"))["packs"]:
        fetch(pack, args.out)


if __name__ == "__main__":
    main(sys.argv[1:])
