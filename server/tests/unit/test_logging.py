"""Logs and metrics name the route template, never the path: the path can hold the user's text."""

from __future__ import annotations

import json
import logging

from fastapi import FastAPI
from fastapi.testclient import TestClient

from mon_server.core.logging import JsonFormatter, ObserveRequests
from mon_server.core.metrics import Metrics

WORD = "ひみつの言葉"


def make_app() -> tuple[TestClient, Metrics]:
    metrics = Metrics()
    app = FastAPI()

    @app.get("/v1/dictionary/{term}")
    def lookup(term: str) -> dict[str, str]:
        return {"term": term}

    @app.get("/health")
    def health() -> dict[str, str]:
        return {"status": "ok"}

    app.add_middleware(ObserveRequests, metrics=metrics)
    return TestClient(app), metrics


def request_records(caplog) -> list[logging.LogRecord]:
    return [record for record in caplog.records if record.getMessage() == "request"]


def test_a_request_logs_the_route_template_and_not_the_path(caplog):
    caplog.set_level(logging.INFO, logger="mon_server")
    client, _ = make_app()

    client.get(f"/v1/dictionary/{WORD}?q=geheim")

    (record,) = request_records(caplog)
    assert record.fields["route"] == "/v1/dictionary/{term}"
    assert record.fields["method"] == "GET"
    assert record.fields["status"] == 200
    assert isinstance(record.fields["durationMs"], float)
    everything = JsonFormatter().format(record)
    assert WORD not in everything
    assert "geheim" not in everything


def test_probes_are_measured_but_not_logged(caplog):
    caplog.set_level(logging.INFO, logger="mon_server")
    client, metrics = make_app()

    client.get("/health")

    assert request_records(caplog) == []
    sample = metrics.registry.get_sample_value(
        "mon_request_duration_seconds_count",
        {"route": "/health", "method": "GET", "status": "200"},
    )
    assert sample == 1


def test_latency_is_labelled_by_template_so_labels_stay_bounded():
    client, metrics = make_app()

    client.get("/v1/dictionary/eins")
    client.get("/v1/dictionary/zwei")

    sample = metrics.registry.get_sample_value(
        "mon_request_duration_seconds_count",
        {"route": "/v1/dictionary/{term}", "method": "GET", "status": "200"},
    )
    assert sample == 2


def test_an_invented_http_method_is_one_label_not_a_new_series(caplog):
    caplog.set_level(logging.INFO, logger="mon_server")
    client, metrics = make_app()

    client.request("FOO1", "/v1/dictionary/eins")
    client.request("FOO2", "/v1/dictionary/eins")

    sample = metrics.registry.get_sample_value(
        "mon_request_duration_seconds_count",
        {"route": "/v1/dictionary/{term}", "method": "OTHER", "status": "405"},
    )
    assert sample == 2
    assert {record.fields["method"] for record in request_records(caplog)} == {"OTHER"}


def test_an_unmatched_path_is_one_label_not_the_path():
    client, metrics = make_app()

    client.get(f"/{WORD}")

    sample = metrics.registry.get_sample_value(
        "mon_request_duration_seconds_count",
        {"route": "unmatched", "method": "GET", "status": "404"},
    )
    assert sample == 1


def test_the_formatter_writes_one_json_object_with_the_extra_fields():
    record = logging.LogRecord("mon_server", logging.INFO, __file__, 1, "ready", None, None)
    record.fields = {"startupSeconds": 1.5}

    entry = json.loads(JsonFormatter().format(record))

    assert entry["level"] == "INFO"
    assert entry["logger"] == "mon_server"
    assert entry["message"] == "ready"
    assert entry["startupSeconds"] == 1.5
    assert "time" in entry
