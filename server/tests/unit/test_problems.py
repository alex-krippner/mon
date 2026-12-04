"""Every error is `application/problem+json` with the same shape (core/problems.py)."""

from __future__ import annotations

from fastapi import FastAPI
from fastapi.testclient import TestClient
from pydantic import BaseModel

from mon_server.core import problems
from mon_server.core.problems import PROBLEM_JSON, Problem, ProblemException


class Body(BaseModel):
    text: str
    count: int


def make_client() -> TestClient:
    app = FastAPI()
    problems.install(app)

    @app.get("/teapot")
    def teapot() -> None:
        raise ProblemException(
            503, "not-ready", "Starting", detail="Loading", headers={"Retry-After": "5"}
        )

    @app.post("/echo")
    def echo(body: Body) -> Body:
        return body

    return TestClient(app)


def test_a_raised_problem_keeps_its_status_body_and_headers():
    response = make_client().get("/teapot")

    assert response.status_code == 503
    assert response.headers["content-type"].startswith(PROBLEM_JSON)
    assert response.headers["retry-after"] == "5"
    assert response.json() == {
        "type": "not-ready",
        "title": "Starting",
        "status": 503,
        "detail": "Loading",
    }


def test_a_problem_without_detail_leaves_the_field_out():
    body = Problem(type="x", title="X", status=400)

    assert problems.problem_response(body).body == b'{"type":"x","title":"X","status":400}'


def test_validation_errors_name_the_fields_but_never_their_values():
    secret = "the user's own text"

    response = make_client().post("/echo", json={"text": secret, "count": "not a number"})

    assert response.status_code == 422
    assert response.headers["content-type"].startswith(PROBLEM_JSON)
    assert response.json()["type"] == "invalid-request"
    assert "body.count" in response.json()["detail"]
    assert secret not in response.text
    assert "not a number" not in response.text


def test_framework_errors_become_problems_too():
    response = make_client().get("/missing")

    assert response.status_code == 404
    assert response.headers["content-type"].startswith(PROBLEM_JSON)
    assert response.json() == {"type": "http-error", "title": "Not found", "status": 404}


def test_openapi_lists_error_responses_as_problem_json():
    app = FastAPI()
    problems.install(app)

    @app.get("/x", responses=problems.problem_responses(404, 503))
    def x() -> None: ...

    responses = app.openapi()["paths"]["/x"]["get"]["responses"]

    assert PROBLEM_JSON in responses["404"]["content"]
    assert "application/json" not in responses["404"]["content"]
    assert PROBLEM_JSON in responses["503"]["content"]
