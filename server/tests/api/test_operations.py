"""The operational design, with fake tokenizers: limits, readiness, errors, statelessness."""

from __future__ import annotations

import threading

import pytest
from fastapi.testclient import TestClient

from mon_server.core.config import Settings
from mon_server.core.limits import RateLimiter
from mon_server.dictionary.adapters.catalog import StaticDictionaryCatalog
from mon_server.dictionary.service import LookupService
from mon_server.main import Services, create_app
from mon_server.tokenize.adapters.catalog import StaticCatalog
from mon_server.tokenize.service import TokenizeService
from tests.conftest import wait_ready
from tests.fakes import FakeTokenizer


def fake_services(*tokenizers, dictionaries=()):
    def build(_: Settings) -> Services:
        return Services(
            tokenize=TokenizeService(StaticCatalog(tokenizers or [FakeTokenizer("de")])),
            lookup=LookupService(StaticDictionaryCatalog(dictionaries)),
        )

    return build


def client_for(services=None, **settings) -> TestClient:
    settings.setdefault("exit_on_startup_failure", False)
    app = create_app(Settings(**settings), services or fake_services())
    return TestClient(app)


@pytest.fixture
def client():
    with client_for() as client:
        yield wait_ready(client)


def test_tokenize_answers_camel_case(client):
    response = client.post("/v1/tokenize", json={"language": "de", "text": "Das Haus"})

    assert response.status_code == 200
    body = response.json()
    assert body["tokenizerId"] == "fake@1"
    assert body["tokens"][0] == {
        "surface": "Das",
        "dictionaryForm": "das",
        "pronunciation": None,
        "partOfSpeech": ["X"],
    }


def test_lists_tokenizers(client):
    assert client.get("/v1/tokenizers").json() == {
        "tokenizers": [{"language": "de", "id": "fake@1"}]
    }


def test_unsupported_language_is_400_problem(client):
    response = client.post("/v1/tokenize", json={"language": "fr", "text": "Bonjour"})

    assert response.status_code == 400
    assert response.headers["content-type"] == "application/problem+json"
    assert response.json()["type"] == "unsupported-language"


@pytest.mark.parametrize(
    "body",
    [
        {"language": "de"},
        {"language": "DE!", "text": "x"},
        {"language": "de", "text": "x", "extra": 1},
        {"language": "de", "text": "x" * 50_001},
    ],
)
def test_invalid_request_is_422_problem_without_the_text(client, body):
    response = client.post("/v1/tokenize", json=body)

    assert response.status_code == 422
    assert response.headers["content-type"] == "application/problem+json"
    assert "xxxx" not in response.text


def test_body_above_the_cap_is_413():
    with client_for(max_body_bytes=100) as client:
        wait_ready(client)
        response = client.post("/v1/tokenize", json={"language": "de", "text": "x" * 200})

    assert response.status_code == 413
    assert response.json()["type"] == "request-too-large"


def test_body_above_the_cap_without_content_length_is_413():
    def chunks():
        yield b'{"language": "de", "text": "'
        yield b"x" * 200
        yield b'"}'

    with client_for(max_body_bytes=100) as client:
        wait_ready(client)
        response = client.post(
            "/v1/tokenize", content=chunks(), headers={"content-type": "application/json"}
        )

    assert response.status_code == 413


class BlockingTokenizer(FakeTokenizer):
    def __init__(self) -> None:
        super().__init__("de")
        self.entered = threading.Event()
        self.release = threading.Event()

    def tokenize(self, text):
        self.entered.set()
        assert self.release.wait(10)
        return super().tokenize(text)


def test_requests_over_the_in_flight_cap_get_503_with_retry_after():
    blocking = BlockingTokenizer()
    with client_for(fake_services(blocking), max_in_flight=1) as client:
        wait_ready(client)
        first = threading.Thread(
            target=client.post,
            args=("/v1/tokenize",),
            kwargs={"json": {"language": "de", "text": "a"}},
        )
        first.start()
        assert blocking.entered.wait(10)

        second = client.post("/v1/tokenize", json={"language": "de", "text": "b"})
        health = client.get("/health")

        blocking.release.set()
        first.join(10)

    assert second.status_code == 503
    assert second.headers["retry-after"] == "1"
    assert second.json()["type"] == "over-capacity"
    assert health.status_code == 200  # Operations routes are never limited.


def test_rate_limit_is_429_with_retry_after():
    with client_for(rate_limit_per_minute=2) as client:
        wait_ready(client)
        statuses = [client.get("/v1/tokenizers").status_code for _ in range(3)]
        limited = client.get("/v1/tokenizers")
        assert client.get("/ready").status_code == 200

    assert statuses == [200, 200, 429]
    assert int(limited.headers["retry-after"]) >= 1


def test_rate_limiter_forgets_after_a_minute():
    now = [0.0]
    limiter = RateLimiter(1, clock=lambda: now[0])

    assert limiter.check("a") is None
    assert limiter.check("a") == 60
    assert limiter.check("b") is None
    now[0] = 61
    assert limiter.check("a") is None


def test_not_ready_until_the_services_are_loaded():
    loaded = threading.Event()

    def slow(settings):
        assert loaded.wait(10)
        return fake_services()(settings)

    with client_for(slow) as client:
        health = client.get("/health")
        ready = client.get("/ready")
        api = client.post("/v1/tokenize", json={"language": "de", "text": "a"})
        loaded.set()
        wait_ready(client)

    assert health.status_code == 200
    assert ready.status_code == 503
    assert api.status_code == 503
    assert api.json()["type"] == "not-ready"
    assert "retry-after" in api.headers


def test_failed_startup_fails_health():
    def broken(_):
        raise FileNotFoundError("no packs")

    with client_for(broken) as client:
        for _ in range(500):
            if client.get("/health").status_code == 503:
                break
            threading.Event().wait(0.01)
        assert client.get("/health").status_code == 503
        assert client.get("/ready").status_code == 503


def test_metrics_count_requests_and_rejections():
    with client_for(rate_limit_per_minute=1) as client:
        wait_ready(client)
        client.get("/v1/tokenizers")
        client.get("/v1/tokenizers")
        text = client.get("/metrics").text

    assert 'mon_requests_rejected_total{reason="rate_limited"} 1.0' in text
    assert 'route="/v1/tokenizers"' in text
    assert "mon_ready 1.0" in text


def test_two_instances_answer_the_same():
    """Statelessness: any instance answers any request the same way."""
    requests = [("de", "Das Haus"), ("de", "  zwei  Leerzeichen\n"), ("fr", "x")]
    answers = []
    for _ in range(2):
        with client_for() as client:
            wait_ready(client)
            answers.append(
                [
                    client.post("/v1/tokenize", json={"language": lang, "text": text}).json()
                    for lang, text in requests
                ]
            )
    assert answers[0] == answers[1]


def test_large_responses_are_gzipped(client):
    response = client.post(
        "/v1/tokenize",
        json={"language": "de", "text": "Wort " * 500},
        headers={"accept-encoding": "gzip"},
    )
    assert response.headers.get("content-encoding") == "gzip"


def test_rate_limit_keys_on_the_address_the_proxy_saw():
    with client_for(rate_limit_per_minute=1, trusted_proxy_hops=1) as client:
        wait_ready(client)
        # The client forges the left part; the proxy appended the real address on the right.
        first = client.get("/v1/tokenizers", headers={"x-forwarded-for": "1.1.1.1, 9.9.9.9"})
        forged = client.get("/v1/tokenizers", headers={"x-forwarded-for": "2.2.2.2, 9.9.9.9"})
        other = client.get("/v1/tokenizers", headers={"x-forwarded-for": "8.8.8.8"})

    assert [first.status_code, forged.status_code, other.status_code] == [200, 429, 200]


def test_metrics_are_not_served_through_the_public_proxy():
    with client_for(trusted_proxy_hops=1) as client:
        wait_ready(client)
        public = client.get("/metrics", headers={"x-forwarded-for": "1.2.3.4"})
        scraper = client.get("/metrics")

    assert public.status_code == 404
    assert scraper.status_code == 200
