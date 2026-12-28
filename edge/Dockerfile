# cpu: any PC or Mac. gpu: computers with an NVIDIA card. compose.gpu.yaml changes it.
ARG VARIANT=cpu

# The digest covers amd64 and arm64.
FROM python:3.12-slim@sha256:df5f432ededef71dda688441d1e57f631b2427541ac6cce5cf65da41745d3f76 AS packages
# A small file can declare a huge picture: OPENCV_... is the limit in pixels.
# ONNX Runtime sends usage data to Microsoft, unless ORT_DISABLE_TELEMETRY is set.
ENV PYTHONUNBUFFERED=1 PYTHONDONTWRITEBYTECODE=1 PYTHONPATH=/app/src \
    PIP_DISABLE_PIP_VERSION_CHECK=1 PIP_ROOT_USER_ACTION=ignore \
    OPENCV_IO_MAX_IMAGE_PIXELS=100000000 ORT_DISABLE_TELEMETRY=1
WORKDIR /app
COPY requirements.txt ./
# The cache keeps the packages on this computer: a new build does not download them again.
RUN --mount=type=cache,target=/root/.cache/pip pip install -r requirements.txt

# PyTorch for the processor only: about 230 MB to download the first time.
# The code comes after, so that a change does not install everything again.
FROM packages AS cpu-packages
COPY requirements-cpu.txt ./
RUN --mount=type=cache,target=/root/.cache/pip pip install -r requirements-cpu.txt

# PyTorch with the NVIDIA libraries: about 3.2 GB.
FROM packages AS gpu-packages
COPY requirements-gpu.txt ./
RUN --mount=type=cache,target=/root/.cache/pip pip install -r requirements-gpu.txt

# With the NVIDIA libraries on every computer: they are needed to test LightGlue.
FROM gpu-packages AS test
COPY requirements-dev.txt pyproject.toml ./
RUN --mount=type=cache,target=/root/.cache/pip pip install -r requirements-dev.txt
COPY src ./src
COPY mock_cloud ./mock_cloud
COPY tests ./tests
CMD ["python", "-m", "pytest"]

# Without PyTorch: enough to download the weights.
FROM packages AS base
COPY src ./src

# Development only: stands in for the cloud.
FROM base AS mock-cloud
COPY mock_cloud ./mock_cloud
USER nobody
EXPOSE 9000
CMD ["python", "-m", "mock_cloud"]

FROM ${VARIANT}-packages AS runtime
COPY src ./src
# A new volume mounted on /data gets this owner.
RUN useradd --system --uid 10001 --no-create-home edge && install -d -o edge /data
USER edge
EXPOSE 8000
HEALTHCHECK --interval=30s --timeout=3s --start-period=60s \
    CMD ["python", "-c", "import urllib.request; urllib.request.urlopen('http://127.0.0.1:8000/v1/health', timeout=2)"]
CMD ["python", "-m", "artlens_edge"]
