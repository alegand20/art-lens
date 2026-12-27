# Art Lens — edge node

The edge node keeps the catalogue of one area and recognizes the photos that the phone cannot solve alone.
The API is described in [`contracts/openapi.yaml`](../contracts/openapi.yaml).

**Status:** service skeleton. Only `GET /v1/health` is available.

## Start

Docker is the only requirement. From this folder:

```sh
cp .env.example .env        # then change the values
docker compose up --build
```

Check it: <http://localhost:8000/v1/health> answers `{"status":"ok","api_version":"v1"}`.

If a value is missing or wrong, the node stops and says which one.

## Configuration

Everything comes from `.env`: nothing about a node is written in the code. [`.env.example`](.env.example)
explains every value. `.env` contains the secret of the node and is never committed.

By default only this computer can reach the node (`EDGE_BIND=127.0.0.1`).

`AUTH_MODE=test` accepts tokens such as `test-alice` without any check. Use it only for development.

## Tests

```sh
docker compose run --rm --build test
```

The tests compare the answers with the contract.

## Logs

One JSON object per line, with `node_id`, `request_id`, status and `duration_ms`. Photos, tokens and
positions are never logged.

## Code

| Path | Content |
|---|---|
| `src/artlens_edge/config.py` | Configuration of the node |
| `src/artlens_edge/logs.py` | Structured logs |
| `src/artlens_edge/api/` | Endpoints, error format, request log |
| `src/artlens_edge/auth/` | User tokens |
| `tests/` | Automatic tests |

`requirements.txt` and `requirements-dev.txt` pin every package.
