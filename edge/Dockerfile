# The digest covers amd64 and arm64.
FROM python:3.12-slim@sha256:df5f432ededef71dda688441d1e57f631b2427541ac6cce5cf65da41745d3f76 AS base
ENV PYTHONUNBUFFERED=1 PYTHONDONTWRITEBYTECODE=1 PYTHONPATH=/app/src \
    PIP_DISABLE_PIP_VERSION_CHECK=1 PIP_ROOT_USER_ACTION=ignore
WORKDIR /app
COPY requirements.txt ./
# The cache keeps the packages on this computer: a new build does not download them again.
RUN --mount=type=cache,target=/root/.cache/pip pip install -r requirements.txt
COPY src ./src

FROM base AS test
COPY requirements-dev.txt pyproject.toml ./
RUN --mount=type=cache,target=/root/.cache/pip pip install -r requirements-dev.txt
COPY mock_cloud ./mock_cloud
COPY tests ./tests
CMD ["python", "-m", "pytest"]

# Development only: stands in for the cloud.
FROM base AS mock-cloud
COPY mock_cloud ./mock_cloud
USER nobody
EXPOSE 9000
CMD ["python", "-m", "mock_cloud"]

FROM base AS runtime
# A new volume mounted on /data gets this owner.
RUN useradd --system --uid 10001 --no-create-home edge && install -d -o edge /data
USER edge
EXPOSE 8000
HEALTHCHECK --interval=30s --timeout=3s --start-period=10s \
    CMD ["python", "-c", "import urllib.request; urllib.request.urlopen('http://127.0.0.1:8000/v1/health', timeout=2)"]
CMD ["python", "-m", "artlens_edge"]
