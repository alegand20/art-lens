# Art Lens — edge node

The edge node keeps the catalogue of one area and recognizes the photos that the phone cannot solve alone.
The API is described in [`contracts/openapi.yaml`](../contracts/openapi.yaml).

**Status:** the node registers itself in the cloud, keeps its catalogue up to date and gives the phone the nearby
artworks with their embeddings. It recognizes the photos of the artworks in its catalogue and sends the others to the
cloud, and accepts only the users of the app. It also gives the phone the itineraries of its area: so far they have been
tried only with the mock cloud.

## Start

Docker is the only requirement. From this folder:

```sh
cp .env.example .env        # then change the values
docker compose run --rm --build get-models
docker compose --profile mock up --build
```

`get-models` downloads the weights of the recognition models (969 MB) into `models/`, once for every computer. The
first build downloads about 300 MB of libraries. This version works on any PC and on Macs, without a graphics card.

On a computer with an NVIDIA card and a recent driver, also remove the `#` from the two `COMPOSE_` lines of `.env`: the
build then downloads the libraries for the card too, about 3.2 GB.

`--profile mock` also starts a mock of the cloud. Leave it out when `CLOUD_URL` is the real cloud.

Check it: <http://localhost:8000/v1/health> answers `{"status":"ok","api_version":"v1"}`.

If a value is missing or wrong, the node stops and says which one.

## Endpoints

| Request | Answer |
|---|---|
| `GET /v1/health` | The node is ready; 503 while the models are loading or without the keys of Google. The only one without a user token |
| `POST /v1/recognize` | The artwork in a photo |
| `GET /v1/artworks?lat=..&lon=..` | Nearby artworks from the closest, with the embeddings for the phone |
| `GET /v1/references/{image_id}/thumbnail` | Small JPEG preview |
| `GET /v1/itineraries?lat=..&lon=..` | Short list of the [itineraries](#itineraries), 50 at most: from the closest, or by title without `lat` and `lon` |
| `GET /v1/itineraries/{itinerary_id}` | One itinerary, with all its stops and the cards of its artworks |

```sh
curl -H "Authorization: Bearer test-alice" "http://localhost:8000/v1/artworks?lat=41.8902&lon=12.4922"
```

The embeddings follow the recipe `dinov2s-224-v1` of the contract, with the same model file as the app. The node
computes them on the processor when an image arrives, before the new catalogue is in use, and saves them.
`tests/data/phone_sample.json` comes from a real phone: a test checks that this computer gets the same result
(similarity of at least 0.99). Run the tests once on every computer that hosts a node.

## Recognition

1. The node reads the JPEG photo (at most 5 MB) and its metadata. The photo stays in memory and is never saved.
2. It chooses the candidates. With `on_site` they are the artworks within 1000 m (`SEARCH_RADIUS_M`) plus the error of
   the GPS, up to 100 m more; with `image_only`, or without a position, the whole catalogue. The artworks in
   `excluded_ids` are out. The compass is not used: near a monument it is often wrong by tens of degrees.
3. [MegaLoc](https://github.com/gmberton/MegaLoc) turns the photo into 8448 numbers, which are compared with those of
   every reference image. For every artwork the most similar image counts.
4. The similarity becomes a score, `(similarity - SIMILARITY_MEAN) / SIMILARITY_DEVIATION`.
5. The 5 best artworks get a second look: how many points of the photo are found in their images too, with the same
   arrangement? The score grows by `log2(1 + points)`. With the graphics card the points come from
   [LightGlue](https://github.com/cvg/LightGlue) with DISK, otherwise from SIFT, which needs no neural network.
   `DETAILS` forces the method or switches this step off.
6. If the best score reaches the threshold, that artwork is the answer. The score is not a probability.

There is one threshold for each method: `MIN_SCORE_LIGHTGLUE`, `MIN_SCORE_SIFT`, and `MIN_SCORE` without the second
look. They come from 1,721 photos of statues, paintings and monuments: about 5 wrong answers out of 100 when the
artwork is not in the catalogue. Then they were tried on 110 new photos taken by us or with Android phones, almost all
of monuments and statues: no wrong answer, and with LightGlue 37 of the 58 photos of artworks in the catalogue were
recognized. The other photos go to the cloud. All these values must be the same on every node.

One photo at a time is analysed. When `MAX_PENDING` photos are already waiting the node answers 429 `busy` at once,
and the app tries another node.

At start the node tries the graphics card for real: the same image must give the same result as on the processor. If
not, or if less than `GPU_MIN_FREE_MB` of its memory is free, it uses the processor and writes `gpu_not_used` in the
logs. If only LightGlue does not work, it uses SIFT and writes `lightglue_not_used`. `DEVICE=cpu` or `DEVICE=gpu`
forces the choice. MegaLoc gives the same result on both, while LightGlue recognizes some more photos than SIFT. On our
PC an answer takes about 0.2 seconds with an RTX 4070 SUPER and LightGlue, 0.4 with the processor only and SIFT. On a
Mac with an M4 Pro one photo took 0.7 seconds, and the node used at most 1.9 GB of memory. The memory of the graphics
card is needed most while new artworks are prepared: at most 4.5 GB with the RTX 4070 SUPER.

```sh
curl -H "Authorization: Bearer test-alice" -F "image=@photo.jpg;type=image/jpeg" \
  -F 'metadata={"request_id":"550e8400-e29b-41d4-a716-446655440000","captured_at":"2026-12-28T10:00:00Z","mode":"image_only"}' \
  http://localhost:8000/v1/recognize
```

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

## Itineraries

After every successful synchronization of the artworks, the node asks the cloud for the itineraries that are completely
inside its area. They are saved next to the catalogue, so they survive a restart without the cloud.

- A new version replaces the old one all at once. If one itinerary is not valid, the whole update is refused.
- They are separate from the catalogue: a problem here never stops the artworks, and the recognition does not use them.
  An artwork of an itinerary can be missing from the catalogue, if it has no reference images yet.
- A cloud that does not know the itineraries answers 404: the node keeps what it has and asks again the next time. If it
  never had any, it gives the phone an empty list, and the app asks the cloud.
- The phone gets them from the copy of the node, also when the cloud is off. The order of the stops has no meaning: the
  phone computes the tour.

In the logs: `itineraries_applied`, `itineraries_sync_failed`, `itineraries_sync_recovered`. A problem that repeats is
written only once.

## Photos for the cloud

When no artwork is similar enough, the node sends the cloud the same photo, the same metadata and the token of the
user. In `candidate_ids` it puts first the artworks that look most similar. The answer of the cloud reaches the app as
it is, with the time spent on the edge in `edge_ms`.

If the phone has closed the connection in the meantime, nothing is sent. Without an outcome the node never answers
`unknown`, but 503:

| Code | When |
|---|---|
| `cloud_unavailable` | The cloud cannot be reached, or it answers with an error |
| `cloud_timeout` | The cloud has the photo, but does not answer within `CLOUD_TIMEOUT_S` (60 seconds) |

Only a 401 of the cloud stays a 401. In the logs: `cloud_answer`, `cloud_unavailable`, `cloud_timeout`,
`client_disconnected`.

## Mock cloud

It implements registration, list of the nodes, synchronization of artworks and itineraries, images, recognition and
history as in the contract, and forgets everything when it restarts. It gives the itineraries only to the nodes. It
accepts any token. It does not look at the photos: it gives all of them the chosen answer, at the beginning `unknown`.
Its page <http://localhost:9000/docs> can be used to try these requests:

| Request | Effect |
|---|---|
| `GET /mock/state` | Nodes, with their artworks and itineraries, and faults |
| `DELETE /mock/artworks/{artwork_id}` | Remove an artwork |
| `PUT /mock/artworks/{artwork_id}` | Put it back |
| `PUT /mock/recognition` | Choose the answer for the photos, for example `{"status": "recognized", "artwork_id": "..."}` |
| `PUT /mock/faults` | Simulate problems, for example `{"asset_status": 503}`, `{"interrupted_images": true}`, `{"recognize_delay_s": 45}`, `{"itineraries_status": 404}` or `{"invalid_itinerary": true}`; `{}` removes them |

A recognized artwork enters the catalogue: after the next synchronization the edge recognizes it alone.

The artworks come from [`mock_cloud/sample`](mock_cloud/sample): drawings made for the tests, not real works.
To use others, set `MOCK_CATALOG` to a folder with a similar `artworks.json` and its images. `itineraries.json` is
optional: its stops contain the identifiers of the artworks, also of those without reference images. The mock numbers its
versions from 1 at every start, so give the node an empty catalogue too: `docker compose rm -sf edge`, then
`docker volume rm artlens-rome_data` with the `NODE_ID` of the node.

## Configuration

Everything comes from `.env`: nothing about a node is written in the code. [`.env.example`](.env.example)
explains the usual ones; [`config.py`](src/artlens_edge/config.py) has them all. `.env` contains the secret of the node and is never committed.

By default only this computer can reach the node (`EDGE_BIND=127.0.0.1`). The app finds the node at `NODE_BASE_URL`,
which must be an address that the phone can open: from the Android emulator this computer is `http://10.0.2.2:8000`.

**A node that is far away.** On one computer, or in the same city, all the nodes answer equally fast. With
`SIMULATED_DELAY_MS`, from 0 to 1000, a node adds the same wait to every answer, `/v1/health` included. It is off by
default and must stay off when something is measured. The log says it at the start (`simulated_delay_enabled`) and in
every `request`: `simulated_delay_ms` is a part of `duration_ms`, while `edge_ms` in the answer to the app does not
include it.

## More nodes

The number of nodes is not written anywhere: each one registers itself in the cloud, and they do not talk to each
other. Their areas can overlap. Then the cloud gives the same artworks to both, and when one is off or busy the app
asks the other.

**On another computer:** repeat the steps of [Start](#start), with another `NODE_ID`, its area, its `NODE_BASE_URL` and
its `NODE_TOKEN`.

**On the same computer**, for example to try two nodes: write only the values that change in a second file, such as
`.env.rome-2`. All the others come from `.env`.

```sh
NODE_ID=rome-2
NODE_BASE_URL=http://localhost:8001
EDGE_PORT=8001
# Only for the mock cloud, which runs next to the first node.
CLOUD_URL=http://host.docker.internal:9000
```

```sh
docker compose --profile mock up -d
docker compose --env-file .env --env-file .env.rome-2 up -d
```

With [Tailscale](#tailscale) the second file also needs `COMPOSE_PROFILES=tailscale`: only the first node starts the
mock cloud.

The second file can change `EDGE_PORT`, `EDGE_BIND`, `CLOUD_URL`, `DEVICE` and the values that begin with `NODE_`; the
node ignores the others. Each node has its own containers and catalogue, named after its `NODE_ID`: with the same two
files, `logs`, `stop` or `down --volumes` concern only the second node.

## Tailscale

Phones reach the node through [Tailscale](https://tailscale.com), a private network, without opening ports of the
router. A container next to the node joins the network and gives it a fixed HTTPS address. Nothing is installed on the
computer, and a Tailscale that is already there is not touched. It is off by default.

Once for the whole network, in its admin console: switch on MagicDNS and the HTTPS certificates (page DNS), and create
a key (Settings, Keys). Then in the `.env` of every node:

```sh
# With the mock cloud: tailscale,mock
COMPOSE_PROFILES=tailscale
TS_AUTHKEY=tskey-auth-...
# artlens-NODE_ID, then the name of the network
NODE_BASE_URL=https://artlens-rome.NAME.ts.net
```

```sh
docker compose up -d --build
```

- The phone needs the Tailscale app, connected to the same network. Nobody else can open the address, but the names of
  the nodes are public, because every HTTPS certificate is in a public list.
- The first request after joining the network can take half a minute, while the certificate is created. Open
  `https://artlens-rome.NAME.ts.net/v1/health` once before using the app.
- The key is needed only the first time: then the identity of the node is in the volume `tailscale`.
- `down --volumes` deletes that identity too. Before joining again, remove the old device from the page Machines:
  otherwise the new one is called `artlens-rome-1` and the address changes.
- `--profile` on the command line replaces `COMPOSE_PROFILES`.
- If only the node is off, its address answers 502 at once. If the whole computer is off, the connection fails.

**Nodes on different computers with one mock cloud.** The computer with the mock also publishes it, at the address of
its node with the port 8443: it is the address of the cloud for the app too. On the other computers, in `.env`:

```sh
NODE_ID=rome-2
NODE_BASE_URL=https://artlens-rome-2.NAME.ts.net
COMPOSE_PROFILES=tailscale
CLOUD_URL=https://artlens-rome.NAME.ts.net:8443
# The way out of the node to the private network. Not needed with the real cloud, which is on the Internet.
HTTPS_PROXY=http://tailscale:1055
```

## Users

With `AUTH_MODE=firebase` the node accepts only the tokens that the app gets from Firebase after the sign-in. It needs
`FIREBASE_PROJECT_ID`, the `project_id` in the `google-services.json` of the app, and no secret.

- The signature must be of Google; the token must be of that project and not expired. Otherwise the answer is 401, and
  `token_refused` in the logs says why, without the token.
- The public keys of Google are downloaded at the start, and again when they expire. If Internet is missing the old ones
  stay in use. Without any key the node cannot check anybody: it answers 503, and the app tries another node.
- The clock of the computer can be wrong by one minute at most.

In the logs: `user_keys_updated`, `user_keys_failed`, `token_refused`.

`AUTH_MODE=test` accepts tokens such as `test-alice` without any check. Use it only for development, as in the examples
of this page: at the start the logs say `test_authentication_enabled`.

## Tests

```sh
docker compose run --rm --build test
```

The image of the tests always has the libraries for the card, about 3.2 GB. The tests of the real model are skipped if
its weights are missing, and those of the graphics card if there is no card.
The tests compare the answers with the contract. Those of the synchronization and of the photos for the cloud use the
mock cloud on a real local port, including interrupted downloads, a slow cloud and a cloud that is switched off. Those of
the user tokens sign them with their own keys, so they need neither Internet nor a real user.

## Logs

One JSON object per line, with `node_id`, `request_id`, status and `duration_ms`. Photos, tokens and
positions are never logged. For every photo, `recognition` has the two best artworks with their scores, the number of
candidates, the points that agree, the time in the queue (`wait_ms`), of the model (`model_ms`) and of the second look
(`details_ms`).

To follow the calls while they arrive, in a readable form, with the outcome of every photo:

```sh
python watch.py
```

It shows together all the nodes of this computer, and needs only Python 3.11 or later.

## Code

| Path | Content |
|---|---|
| `src/artlens_edge/config.py` | Configuration of the node |
| `src/artlens_edge/logs.py` | Structured logs |
| `src/artlens_edge/api/` | Endpoints, error format, request log |
| `src/artlens_edge/auth/` | User tokens |
| `src/artlens_edge/recognition/` | Candidates, score, second look and queue |
| `src/artlens_edge/catalog/` | Cards, storage on disk, synchronization |
| `src/artlens_edge/itineraries/` | The same for the itineraries |
| `src/artlens_edge/cloud/` | Requests to the cloud |
| `src/artlens_edge/vision/` | Images and embeddings |
| `watch.py` | Live view of the calls, for people |
| `models/` | Model files |
| `mock_cloud/` | Mock of the cloud, only for development |
| `tests/` | Automatic tests |

`requirements.txt`, `requirements-cpu.txt` or `requirements-gpu.txt` (PyTorch) and `requirements-dev.txt` (tests) pin
every package.
