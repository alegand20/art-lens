# Art Lens — edge node

The edge node keeps the catalogue of one area and recognizes the photos that the phone cannot solve alone.
The API is described in [`contracts/openapi.yaml`](../contracts/openapi.yaml).

**Status:** the node registers itself in the cloud and keeps its catalogue up to date. The only endpoint for
the app is still `GET /v1/health`.

## Start

Docker is the only requirement. From this folder:

```sh
cp .env.example .env        # then change the values
docker compose --profile mock up --build
```

`--profile mock` also starts a mock of the cloud. Leave it out when `CLOUD_URL` is the real cloud.

Check it: <http://localhost:8000/v1/health> answers `{"status":"ok","api_version":"v1"}`.

If a value is missing or wrong, the node stops and says which one.

## Catalogue

At every start the node sends its area and address to the cloud, then asks for news every `SYNC_INTERVAL_S`
seconds. The cloud decides which artworks belong to the node: nothing is added by hand here.

- Only new or changed images are downloaded, and their hash is checked.
- A new version replaces the old one all at once, when everything is ready. If something fails, the old one
  stays in use and the node tries again after 2, 4, 8... seconds, up to `SYNC_INTERVAL_S`.
- The catalogue is in the Docker volume `data`, so after a restart the node works also without the cloud.
  `docker compose --profile mock down --volumes` deletes it.
- With another `NODE_ID` or `CLOUD_URL` the node starts again from an empty catalogue.

In the logs: `node_registered`, `catalog_applied`, `sync_failed`, `sync_recovered`.

## Mock cloud

It implements registration, synchronization and images as in the contract, and forgets everything when it
restarts. Its page <http://localhost:9000/docs> can be used to try these requests:

| Request | Effect |
|---|---|
| `GET /mock/state` | Nodes, artworks and faults |
| `DELETE /mock/artworks/{artwork_id}` | Remove an artwork |
| `PUT /mock/artworks/{artwork_id}` | Put it back |
| `PUT /mock/faults` | Simulate problems, for example `{"asset_status": 503}` or `{"interrupted_images": true}`; `{}` removes them |

The artworks come from [`mock_cloud/sample`](mock_cloud/sample): drawings made for the tests, not real works.
To use others, set `MOCK_CATALOG` to a folder with a similar `artworks.json` and its images.

## Configuration

Everything comes from `.env`: nothing about a node is written in the code. [`.env.example`](.env.example)
explains every value. `.env` contains the secret of the node and is never committed.

By default only this computer can reach the node (`EDGE_BIND=127.0.0.1`).

`AUTH_MODE=test` accepts tokens such as `test-alice` without any check. Use it only for development.

## Tests

```sh
docker compose run --rm --build test
```

The tests compare the answers with the contract. Those of the synchronization use the mock cloud on a real
local port, including interrupted downloads and a cloud that is switched off.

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
| `src/artlens_edge/catalog/` | Cards, storage on disk, synchronization |
| `src/artlens_edge/cloud/` | Requests to the cloud |
| `mock_cloud/` | Mock of the cloud, only for development |
| `tests/` | Automatic tests |

`requirements.txt` and `requirements-dev.txt` pin every package.
