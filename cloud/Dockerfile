# Build from repository root with -f cloud/Dockerfile
FROM python:3.11-slim
ENV PYTHONDONTWRITEBYTECODE=1 PYTHONUNBUFFERED=1
WORKDIR /app/cloud
COPY cloud/requirements.txt .
RUN pip install --no-cache-dir -r requirements.txt
COPY contracts/openapi.yaml /app/contracts/openapi.yaml
COPY cloud/lens/__init__.py cloud/lens/api.py cloud/lens/itineraries.py cloud/lens/itineraries.json cloud/lens/core.py cloud/lens/runtime.py cloud/lens/gemini.py cloud/lens/sources.py cloud/lens/location.py cloud/lens/populate.py cloud/lens/jobs.py ./lens/
USER 65532:65532
CMD ["uvicorn","lens.runtime:production","--factory","--host","0.0.0.0","--port","8080","--no-access-log"]
