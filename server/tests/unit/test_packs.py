"""Finding the packs that scripts/fetch_packs.py baked in."""

from __future__ import annotations

import json
from pathlib import Path

import pytest

from mon_server.core.packs import installed_pack, installed_packs


def write_pack(data_dir: Path, pack_id: str, format: str = "jmdict-sqlite", **overrides) -> None:
    folder = data_dir / pack_id
    folder.mkdir(parents=True)
    (folder / "pack.dat").write_bytes(b"data")
    meta = {
        "id": pack_id,
        "name": f"Pack {pack_id}",
        "sourceLanguage": "ja",
        "glossLanguage": "en",
        "format": format,
        "schema": 1,
        "version": "2026-11-09",
        "attribution": f"Attribution of {pack_id}",
    } | overrides
    (folder / "pack.json").write_text(json.dumps(meta), "utf-8")


def test_a_pack_carries_its_catalog_entry_and_the_path_of_its_file(tmp_path):
    write_pack(tmp_path, "jmdict-ger", glossLanguage="de")

    pack = installed_pack(tmp_path, "jmdict-ger")

    assert pack.file == tmp_path / "jmdict-ger" / "pack.dat"
    assert pack.id == "jmdict-ger"
    assert pack.name == "Pack jmdict-ger"
    assert pack.version == "2026-11-09"
    assert pack.format == "jmdict-sqlite"
    assert pack.source_language == "ja"
    assert pack.gloss_language == "de"
    assert pack.attribution == "Attribution of jmdict-ger"


def test_a_missing_pack_says_how_to_get_it(tmp_path):
    with pytest.raises(FileNotFoundError, match=r"sudachi-core.*fetch_packs\.py"):
        installed_pack(tmp_path, "sudachi-core")


def test_a_folder_without_pack_json_is_not_installed(tmp_path):
    (tmp_path / "half-done").mkdir()
    (tmp_path / "half-done" / "pack.dat").write_bytes(b"data")

    with pytest.raises(FileNotFoundError):
        installed_pack(tmp_path, "half-done")
    assert installed_packs(tmp_path, "jmdict-sqlite") == []


def test_packs_of_a_format_come_back_by_id_and_other_formats_stay_out(tmp_path):
    write_pack(tmp_path, "jmdict-eng")
    write_pack(tmp_path, "jmdict-ger")
    write_pack(tmp_path, "sudachi-core", format="sudachi-system")

    found = installed_packs(tmp_path, "jmdict-sqlite")

    assert [pack.id for pack in found] == ["jmdict-eng", "jmdict-ger"]


def test_a_data_folder_that_does_not_exist_holds_no_packs(tmp_path):
    assert installed_packs(tmp_path / "nowhere", "jmdict-sqlite") == []
