"""Write the OpenAPI document to contract/openapi.json (ADR 4). CI fails when it is out of date.

Usage: uv run python scripts/export_openapi.py [--check]
"""

from __future__ import annotations

import json
import sys
from pathlib import Path

from mon_server.core.config import Settings
from mon_server.main import create_app

OUT = Path(__file__).resolve().parents[2] / "contract" / "openapi.json"


def render() -> str:
    def no_services(_: Settings):
        raise AssertionError("the export never starts the app")

    app = create_app(Settings(), no_services)
    return json.dumps(app.openapi(), indent=2, sort_keys=True, ensure_ascii=False) + "\n"


def main(argv: list[str]) -> None:
    text = render()
    if "--check" in argv:
        if not OUT.exists() or OUT.read_text("utf-8") != text:
            raise SystemExit(f"{OUT} is out of date: run scripts/export_openapi.py")
        print(f"{OUT}: up to date")
        return
    OUT.parent.mkdir(parents=True, exist_ok=True)
    OUT.write_text(text, "utf-8")
    print(f"wrote {OUT}")


if __name__ == "__main__":
    main(sys.argv[1:])
