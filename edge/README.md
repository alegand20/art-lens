# Art Lens — edge node

The edge node keeps the catalogue of one area and recognizes the photos that the phone cannot solve alone.
The API is described in [`contracts/openapi.yaml`](../contracts/openapi.yaml).

**Status:** the node registers itself in the cloud, keeps its catalogue up to date and gives the phone the nearby
artworks with their embeddings. The recognition on the edge is not available yet.

## Start

Docker is the only requirement. From this folder:

```sh
cp .env.example .env        # then change the values
docker compose --profile mock up --build
```

`--profile mock` also starts a mock of the cloud. Leave it out when `CLOUD_URL` is the real cloud.

Check it: <http://localhost:8000/v1/health> answers `{"status":"ok","api_version":"v1"}`.

If a value is missing or wrong, the node stops and says which one.

## Endpoints

| Request | Answer |
|---|---|
| `GET /v1/health` | The node is up. The only one without a user token |
| `GET /v1/artworks?lat=..&lon=..` | Nearby artworks from the closest, with the embeddings for the phone |
| `GET /v1/references/{image_id}/thumbnail` | Small JPEG preview |

```sh
curl -H "Authorization: Bearer test-alice" "http://localhost:8000/v1/artworks?lat=41.8902&lon=12.4922"
```

The embeddings follow the recipe `dinov2s-224-v1` of the contract, with the same model file as the app. The node
computes them on the processor when an image arrives, before the new catalogue is in use, and saves them.
`tests/data/phone_sample.json` comes from a real phone: a test checks that this computer gets the same result
(similarity of at least 0.99). Run the tests once on every computer that hosts a node.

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
| `src/artlens_edge/vision/` | Images and embeddings |
| `models/` | Model files |
| `mock_cloud/` | Mock of the cloud, only for development |
| `tests/` | Automatic tests |

`requirements.txt` and `requirements-dev.txt` pin every package.
