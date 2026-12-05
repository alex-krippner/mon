"""The composition root: the only module that knows every concrete class.

It builds the driven adapters from the settings, hands them to the services, and mounts the driving
adapters (HTTP routers) and the core plumbing. Run it with

    uvicorn --factory mon_server.main:create_app
"""

from __future__ import annotations

import asyncio
import logging
import os
import sys
import time
from collections.abc import AsyncIterator, Callable
from contextlib import asynccontextmanager
from dataclasses import dataclass

from fastapi import FastAPI
from fastapi.middleware.gzip import GZipMiddleware

from mon_server.core import health, metrics, problems
from mon_server.core import logging as json_logging
from mon_server.core.config import Settings
from mon_server.core.health import Lifecycle
from mon_server.core.limits import BodySizeLimit, InFlightLimit, RateLimit, RateLimiter
from mon_server.core.metrics import Metrics
from mon_server.core.packs import installed_pack, installed_packs
from mon_server.dictionary.adapters import http as dictionary_http
from mon_server.dictionary.adapters.catalog import StaticDictionaryCatalog
from mon_server.dictionary.adapters.sqlite_jmdict import FORMAT as JMDICT_FORMAT
from mon_server.dictionary.adapters.sqlite_jmdict import SqliteJmdictRepository
from mon_server.dictionary.domain import Source
from mon_server.dictionary.ports import DictionaryRepository
from mon_server.dictionary.service import LookupService
from mon_server.tokenize.adapters import http as tokenize_http
from mon_server.tokenize.adapters.catalog import StaticCatalog
from mon_server.tokenize.adapters.spacy import SpacyTokenizer
from mon_server.tokenize.adapters.sudachi import SudachiTokenizer
from mon_server.tokenize.ports import Tokenizer
from mon_server.tokenize.service import TokenizeService

log = logging.getLogger("mon_server")


def build_tokenizers(settings: Settings) -> list[Tokenizer]:
    """The tokenizer plug-ins. Adding a language is one line here (and its adapter class)."""
    sudachi = installed_pack(settings.data_dir, "sudachi-core")
    return [
        SudachiTokenizer(sudachi.file, sudachi.version),
        SpacyTokenizer("de", "de_core_news_sm"),
    ]


def build_dictionaries(settings: Settings) -> list[DictionaryRepository]:
    """Every jmdict-sqlite pack in the data folder (data.lock.json decides which)."""
    return [
        SqliteJmdictRepository(
            pack.file,
            Source(pack.id, pack.name, pack.version, pack.attribution),
            pack.source_language,
            pack.gloss_language,
        )
        for pack in installed_packs(settings.data_dir, JMDICT_FORMAT)
    ]


@dataclass(frozen=True)
class Services:
    tokenize: TokenizeService
    lookup: LookupService


def build_services(settings: Settings) -> Services:
    return Services(
        tokenize=TokenizeService(StaticCatalog(build_tokenizers(settings))),
        lookup=LookupService(StaticDictionaryCatalog(build_dictionaries(settings))),
    )


def create_app(
    settings: Settings | None = None,
    services: Callable[[Settings], Services] = build_services,
) -> FastAPI:
    """A new app with its own state. `services` is replaced in tests with fakes."""
    settings = settings or Settings()
    json_logging.configure(settings.log_level)
    lifecycle = Lifecycle()
    app_metrics = Metrics()

    async def load(app: FastAPI) -> None:
        start = time.perf_counter()
        try:
            # Off the event loop, so /health answers while the models load.
            built = await asyncio.to_thread(services, settings)
        except Exception as error:
            # The type only: the message of a library error may quote its input.
            log.error("startup failed", extra={"fields": {"error": type(error).__name__}})
            lifecycle.failure = type(error).__name__
            if settings.exit_on_startup_failure:
                logging.shutdown()
                sys.stdout.flush()
                os._exit(3)  # Not SystemExit: that would only end this task.
            return
        app.state.tokenize_service = built.tokenize
        app.state.lookup_service = built.lookup
        seconds = time.perf_counter() - start
        app_metrics.startup_seconds.set(seconds)
        app_metrics.ready.set(1)
        lifecycle.ready = True
        log.info("ready", extra={"fields": {"startupSeconds": round(seconds, 2)}})

    @asynccontextmanager
    async def lifespan(app: FastAPI) -> AsyncIterator[None]:
        task = asyncio.create_task(load(app))
        try:
            yield
        finally:
            task.cancel()

    app = FastAPI(
        title="Mon API",
        version="1",
        summary="Tokenizing and dictionary lookups for language learners",
        lifespan=lifespan,
        docs_url="/docs",
        redoc_url=None,
    )
    app.state.settings = settings
    app.state.lifecycle = lifecycle
    app.state.metrics = app_metrics

    problems.install(app)
    app.include_router(health.router)
    app.include_router(metrics.router)
    app.include_router(tokenize_http.router)
    app.include_router(dictionary_http.router)

    # Added inside out: the last one added is the outermost. The request log sees everything, also
    # what the limits reject. The rate limit comes before the body cap, so a request too large is
    # counted too; gzip is the innermost.
    app.add_middleware(GZipMiddleware, minimum_size=1024)
    app.add_middleware(InFlightLimit, max_in_flight=settings.max_in_flight, metrics=app_metrics)
    app.add_middleware(BodySizeLimit, max_bytes=settings.max_body_bytes, metrics=app_metrics)
    app.add_middleware(
        RateLimit,
        limiter=RateLimiter(settings.rate_limit_per_minute),
        metrics=app_metrics,
        proxy_hops=settings.trusted_proxy_hops,
    )
    app.add_middleware(json_logging.ObserveRequests, metrics=app_metrics)
    return app
