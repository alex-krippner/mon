"""Write contract/fixtures/tokenize/*.json: sample texts and the server's answer, as on the wire.

The fixtures are the expected output. Review the diff by hand whenever this script changes them:
a change means clients will see different tokens (a new dictionary, model or library version).
Pytest checks the server against them; the app's Kotlin tests check RemoteTokenizer and, when the
pack is installed, the app's own Sudachi against the Japanese ones.

Usage: uv run python scripts/make_fixtures.py   (needs the packs: scripts/fetch_packs.py)
"""

from __future__ import annotations

import json
import time
from pathlib import Path

from fastapi.testclient import TestClient

from mon_server.core.config import Settings
from mon_server.main import create_app

SERVER_DIR = Path(__file__).resolve().parent.parent
OUT = SERVER_DIR.parent / "contract" / "fixtures" / "tokenize"

SAMPLES: dict[str, tuple[str, str]] = {
    "ja-basic": ("ja", "今日は良い天気ですね。猫が庭で遊んでいた。"),
    "ja-multiline": (
        "ja",
        "吾輩は猫である。名前はまだ無い。\n\n"
        "どこで生れたかとんと見当がつかぬ。\r\n"
        "「本当？」　と彼は言った。",
    ),
    "ja-mixed": ("ja", "ＡＩとPythonで3,000件のデータを処理した。ｶﾀｶﾅもOK！"),
    "de-basic": ("de", "Die Kinder spielten gestern im Garten."),
    "de-punctuation": ("de", "Er sagte:  „Ja!“\n\nDann ging er – leise – nach Hause.\r\n"),
}


def write(path: Path, data: dict) -> None:
    path.write_text(json.dumps(data, indent=2, ensure_ascii=False) + "\n", "utf-8")


def main() -> None:
    OUT.mkdir(parents=True, exist_ok=True)
    with TestClient(create_app(Settings(data_dir=SERVER_DIR / "data"))) as client:
        while client.get("/ready").status_code != 200:
            if client.get("/health").status_code != 200:
                raise SystemExit("startup failed")
            time.sleep(0.05)
        for name, (language, text) in SAMPLES.items():
            response = client.post("/v1/tokenize", json={"language": language, "text": text})
            response.raise_for_status()
            write(OUT / f"{name}.json", {"language": language, "text": text, **response.json()})
            print(f"wrote {name}.json")


if __name__ == "__main__":
    main()
