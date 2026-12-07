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
from datetime import timedelta

from fastapi import FastAPI, Request
from fastapi.middleware.gzip import GZipMiddleware
from fastapi.responses import JSONResponse
from sqlalchemy import Engine
from sqlalchemy import exc as sqlalchemy_errors

from mon_server.accounts.adapters import http as accounts_http
from mon_server.accounts.adapters.dev import DevIdentityVerifier
from mon_server.accounts.adapters.google import GoogleIdTokenVerifier
from mon_server.accounts.adapters.postgres import PostgresAccounts, PostgresRefreshTokens
from mon_server.accounts.adapters.tokens import JwtAccessTokens
from mon_server.accounts.domain import InvalidAccessToken
from mon_server.accounts.ports import IdentityVerifier
from mon_server.accounts.service import AccountService
from mon_server.core import health, metrics, problems
from mon_server.core import logging as json_logging
from mon_server.core.auth import Authenticator, Unauthenticated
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
from mon_server.postgres.engine import create_database_engine
from mon_server.sync.adapters import http as sync_http
from mon_server.sync.adapters.postgres import PostgresSyncRepository
from mon_server.sync.service import SyncService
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


def build_account_service(settings: Settings, engine: Engine) -> AccountService:
    if not settings.jwt_secret:
        raise ValueError("MON_JWT_SECRET is required when MON_DATABASE_URL is set")
    verifiers: list[IdentityVerifier] = []
    if settings.google_client_ids:
        verifiers.append(GoogleIdTokenVerifier(settings.google_client_ids))
    if settings.dev_sign_in:
        log.warning("dev sign-in is on: anyone can sign in as any name; never deploy like this")
        verifiers.append(DevIdentityVerifier())
    return AccountService(
        verifiers=verifiers,
        accounts=PostgresAccounts(engine),
        refresh_tokens=PostgresRefreshTokens(engine),
        access_tokens=JwtAccessTokens(
            settings.jwt_secret,
            settings.jwt_previous_secrets,
            timedelta(minutes=settings.access_token_minutes),
        ),
        refresh_lifetime=timedelta(days=settings.refresh_token_days),
    )


def _noop() -> None:
    pass


@dataclass(frozen=True)
class Services:
    tokenize: TokenizeService
    lookup: LookupService
    # None without a database: their routes answer 503 not-configured (ADR 6).
    accounts: AccountService | None = None
    sync: SyncService | None = None
    close: Callable[[], None] = _noop


def build_services(settings: Settings) -> Services:
    accounts = sync = None
    close = _noop
    if settings.database_url:
        # Lazy: no connection is made here, so a database outage never delays readiness.
        engine = create_database_engine(settings.database_url, settings.database_pool_size)
        accounts = build_account_service(settings, engine)
        sync = SyncService(PostgresSyncRepository(engine))
        close = engine.dispose
    return Services(
        tokenize=TokenizeService(StaticCatalog(build_tokenizers(settings))),
        lookup=LookupService(StaticDictionaryCatalog(build_dictionaries(settings))),
        accounts=accounts,
        sync=sync,
        close=close,
    )


def authenticator(accounts: AccountService) -> Authenticator:
    def authenticate(token: str) -> str:
        try:
            return accounts.authenticate(token)
        except InvalidAccessToken:
            raise Unauthenticated from None

    return authenticate


# A database that can't be reached (down, restarting, pool exhausted) means "try again later" for
# accounts and sync; nothing else touches it.
DATABASE_UNAVAILABLE: tuple[type[Exception], ...] = (
    sqlalchemy_errors.OperationalError,
    sqlalchemy_errors.InterfaceError,
    sqlalchemy_errors.TimeoutError,
)


async def _database_unavailable(_: Request, error: Exception) -> JSONResponse:
    log.warning("database unavailable", extra={"fields": {"error": type(error).__name__}})
    return problems.problem_response(
        problems.Problem(type="database-unavailable", title="Try again later", status=503),
        {"Retry-After": "30"},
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
        app.state.account_service = built.accounts
        app.state.sync_service = built.sync
        if built.accounts is not None:
            app.state.authenticate = authenticator(built.accounts)
        app.state.close_services = built.close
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
            getattr(app.state, "close_services", _noop)()

    app = FastAPI(
        title="Mon API",
        version="1",
        summary="Tokenizing, dictionary lookups and sync for language learners",
        lifespan=lifespan,
        docs_url="/docs",
        redoc_url=None,
    )
    app.state.settings = settings
    app.state.lifecycle = lifecycle
    app.state.metrics = app_metrics

    problems.install(app)
    for error in DATABASE_UNAVAILABLE:
        app.add_exception_handler(error, _database_unavailable)
    app.include_router(health.router)
    app.include_router(metrics.router)
    app.include_router(tokenize_http.router)
    app.include_router(dictionary_http.router)
    app.include_router(accounts_http.router)
    app.include_router(sync_http.router)

    # Added inside out: the last one added is the outermost. The request log sees everything, also
    # what the limits reject. The rate limit comes before the body cap, so a request too large is
    # counted too; gzip is the innermost.
    app.add_middleware(GZipMiddleware, minimum_size=1024)
    app.add_middleware(InFlightLimit, max_in_flight=settings.max_in_flight, metrics=app_metrics)
    app.add_middleware(
        BodySizeLimit,
        max_bytes=settings.max_body_bytes,
        metrics=app_metrics,
        per_path={"/v1/sync": settings.max_sync_body_bytes},
    )
    app.add_middleware(
        RateLimit,
        limiter=RateLimiter(settings.rate_limit_per_minute),
        metrics=app_metrics,
        proxy_hops=settings.trusted_proxy_hops,
    )
    app.add_middleware(json_logging.ObserveRequests, metrics=app_metrics)
    return app
