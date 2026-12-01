# The server image. Host-neutral (ADR 5, ADR 7): the same image runs on Hetzner, in CI or on a laptop.
# Build from server/:  docker build -t mon-server .
# Run:                 docker run -p 8080:8080 mon-server

FROM python:3.12-slim-bookworm AS build
COPY --from=ghcr.io/astral-sh/uv:0.13.10 /uv /usr/local/bin/uv
ENV UV_COMPILE_BYTECODE=1 UV_LINK_MODE=copy UV_PYTHON_DOWNLOADS=0
WORKDIR /app

# Dependencies first: this layer changes only with uv.lock.
COPY pyproject.toml uv.lock .python-version ./
RUN --mount=type=cache,target=/root/.cache/uv \
    uv sync --frozen --no-dev --no-install-project

# Packs: this layer changes only with data.lock.json (ADR 3). Nothing is downloaded at runtime.
COPY data.lock.json ./
COPY scripts/fetch_packs.py scripts/
RUN python scripts/fetch_packs.py --lock data.lock.json --out /app/data

COPY src ./src
RUN --mount=type=cache,target=/root/.cache/uv \
    uv sync --frozen --no-dev --no-editable


FROM python:3.12-slim-bookworm
RUN useradd --system --uid 10001 --no-create-home mon
WORKDIR /app
COPY --from=build --chown=mon /app/.venv /app/.venv
COPY --from=build --chown=mon /app/data /app/data
USER mon
ENV PATH=/app/.venv/bin:$PATH \
    PYTHONUNBUFFERED=1 \
    MON_DATA_DIR=/app/data
EXPOSE 8080

HEALTHCHECK --interval=15s --timeout=3s --start-period=30s \
    CMD ["python", "-c", "import urllib.request; urllib.request.urlopen('http://127.0.0.1:8080/health', timeout=2)"]

# One worker per vCPU: tokenizing is CPU-bound (ADR 2). Scale by adding machines.
# Behind a load balancer, set MON_TRUSTED_PROXY_HOPS=1 so the rate limit sees the client's address.
CMD ["uvicorn", "--factory", "mon_server.main:create_app", \
     "--host", "0.0.0.0", "--port", "8080", "--workers", "1", \
     "--no-access-log", "--timeout-graceful-shutdown", "20"]
