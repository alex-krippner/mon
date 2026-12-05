"""Finding the packs that scripts/fetch_packs.py baked in. Knows the folder layout, no format."""

from __future__ import annotations

import json
from dataclasses import dataclass
from pathlib import Path


@dataclass(frozen=True)
class InstalledPack:
    """A pack folder: `pack.dat` plus `pack.json`, the catalog entry it was fetched from."""

    file: Path
    id: str
    name: str
    version: str
    format: str
    source_language: str
    gloss_language: str
    attribution: str


def installed_pack(data_dir: Path, pack_id: str) -> InstalledPack:
    folder = data_dir / pack_id
    try:
        meta = json.loads((folder / "pack.json").read_text("utf-8"))
    except FileNotFoundError:
        raise FileNotFoundError(
            f"Pack {pack_id!r} is missing in {data_dir}; run scripts/fetch_packs.py"
        ) from None
    return InstalledPack(
        file=folder / "pack.dat",
        id=meta["id"],
        name=meta["name"],
        version=meta["version"],
        format=meta["format"],
        source_language=meta["sourceLanguage"],
        gloss_language=meta["glossLanguage"],
        attribution=meta["attribution"],
    )


def installed_packs(data_dir: Path, format: str) -> list[InstalledPack]:
    """Every pack of `format` in `data_dir`, by id."""
    found = [
        installed_pack(data_dir, meta.parent.name) for meta in sorted(data_dir.glob("*/pack.json"))
    ]
    return [pack for pack in found if pack.format == format]
