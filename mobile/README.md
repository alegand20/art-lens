# Art Lens mobile

Android app, Kotlin and Jetpack Compose. It is at the start: it recognizes photos of the gallery with
**DINOv2 Small**, on the phone and without network. The group chose this method after a
[benchmark](benchmark/RESULTS.md) against ORB and SIFT.

## Setup

The model, 23 MB, is not in Git and must be created once. The needed Python packages are in the first lines of the
script:

```bash
python3 tools/export_dinov2.py app/src/main/assets/models
rm app/src/main/assets/models/dinov2s_224.onnx
```

The second command removes the full-precision copy, which the app does not use.

Then open this folder in Android Studio, choose the phone and press Run. From the terminal, Gradle needs the Java of
Android Studio:

```bash
export JAVA_HOME="/Applications/Android Studio.app/Contents/jbr/Contents/Home"
./gradlew :app:installDebug
```

## Try the app with the mock edge

The real edge is not ready yet. `tools/mock_edge.py` is a **mock**: it answers like the API contract, with the
vectors of 20 real artworks in Rome, but it never looks at the photos and does not check tokens. Its answers to the
photos are invented ("Opera inventata 1"). The app shows "EDGE FINTO" when it uses it.

1. Start the mock on the computer:

   ```bash
   python3 tools/mock_edge.py
   ```

2. Connect the phone by USB and let it reach the computer, again every time the cable is connected:

   ```bash
   adb reverse tcp:8000 tcp:8000
   ```

3. In the app turn on "Posizione finta" and choose a place: it downloads the artworks around it. Then take a photo or
   choose some from the gallery. If the mock is stopped, the catalogue stays on the
   phone and the photos that need the edge show "Riprova".

`--status 503` and `--embedding-version other` make the mock answer with an error or with vectors of another model.
`--photo CASE` changes only the answer to the photos: `recognized` (default), `uncertain`, `unknown`, `processing`,
`unauthorized`, `too_large`, `busy`, `unavailable`, `cloud_unavailable`, `cloud_timeout`, `other_request`, `not_json`.
`--photo-delay 10` waits 10 seconds before it.

## How the catalogue works

- The app calls `GET /v1/artworks` and saves cards and vectors in a Room database.
- Each download replaces the saved catalogue in one transaction, so the artworks removed by the edge disappear. If the
  download fails, the old catalogue stays. Without network only the last downloaded area is available.
- If `embedding_version` is not the one of the app, the vectors are not saved and every photo must go to the edge.
- A wrong vector refuses the whole answer.

Still missing: compass, login, choice of the node, direct calls to the cloud, history.

## How a photo is sent to the edge

The phone tries first. The photo is sent, without asking, only if the phone is not sure or cannot compare. Phone and edge
never search at the same time: the phone usually needs less than a second, so little time would be saved.

1. The photo becomes an upright JPEG, longest side 1920 pixels, at most 5 MB. It is written again from the pixels, so the
   position and the other hidden data of a gallery photo are removed.
2. `POST /v1/recognize` sends it with the position, only for `on_site`, and the 5 best local candidates as a hint.
3. The app waits up to 50 seconds. "Annulla" closes the connection, so the edge can avoid calling the cloud.

| Case | What the app does |
|---|---|
| `recognized` | Shows the card. An answer without a verified card is refused |
| `uncertain` | "Forse è…", never as certain |
| `unknown` | "Opera non trovata" |
| Edge off, busy, slow, token refused, cloud not reached, wrong answer | "Ricerca non completata" and "Riprova" with the same `request_id` |
| `cloud_timeout` or `processing` | The photo is not sent again. Asking the cloud for the outcome needs the login |
| 400 or 413 | No "Riprova": the same photo would be refused again |
| "Non è quest'opera" | New request that excludes the artwork, also when the phone recognized it |
| "Era la foto di un'immagine" | New `image_only` request without position |
| New photo while waiting | The old search is closed |

More photos are sent one at a time. A photo is never saved: if the app is closed while waiting, it must be taken again.
For gallery photos `captured_at` is the moment in which they are chosen, because the app does not read their date.

## How the position works

The position only selects the artworks to compare. It never proves which artwork it is, so the thresholds do not change.

| Case | What the app does |
|---|---|
| In front of the artwork (`on_site`) | Compares the saved artworks within 300 m plus the estimated error |
| "Dal vivo" turned off, or gallery (`image_only`) | No comparison on the phone: the photo goes to the edge |
| No permission, position off, only approximate, error over 100 m | As `image_only`, and it says why |
| Position still being searched | Waits up to 3 seconds after the shot |
| Old position | The error grows by 1.5 m every second, a provisional value |
| Moved by more than 100 m, or app just opened | Downloads the catalogue again. After an error it waits 60 seconds |
| No artwork nearby, or without network far from the saved area | The photo goes to the edge |

The app cannot detect a photo of a photo: the user declares it with the switch, which is on every time the camera opens.

The position comes from the Google location services, only while the app is open. It is kept in memory, sent only to the
edge to ask for the nearby artworks, and never saved nor logged.

"Posizione finta" is **only for tests**. Screen and log declare it, and the gallery photos are compared as if they were
taken there. The radius is the real one, 300 m, plus an invented error of 10 m:

| Place | Artworks nearby in the mock catalogue |
|---|---|
| Pantheon | 1, so there is no second artwork to compare |
| Colosseo | 2 |
| San Pietro in Vincoli | 2 in the same place |
| Santa Maria degli Angeli | 4 |
| Tutta Roma | 20, radius 10 km |

To try the app around Rome without a computer, choose "Tutta Roma", stop the mock, then turn "Posizione finta" off: the
automatic download fails and the 20 saved artworks stay.

## How the camera works

- CameraX 1.7.0 shows the preview and takes a JPEG of about 1920x1440, a provisional size to be agreed with edge and
  cloud. The preview shows exactly what ends up in the photo.
- The camera screen stays in portrait and only the buttons turn. The photo is upright however the phone is held.
- The photo is not saved in the gallery and contains no position. CameraX writes a temporary file in the private folder
  of the app and deletes it right after the shot; then the photo is only in memory until the next
  one, because the user can search again.
- The camera permission is asked when the camera is opened. Without it the gallery still works.

## How the recognition works

1. The photo is reduced to fit a square of 224 pixels with a neutral border.
2. DINOv2 Small turns it into one vector of 384 numbers that describes the whole image.
3. The vector is compared with all the ones of the catalogue. An artwork has the score of its closest image.
4. The best artwork is accepted if its similarity is at least 0.75 and at least 0.05 more than the second one.
   Otherwise the photo must go to the edge. These thresholds are provisional.

The numbers are also in logcat, tag `RecognitionTest`. Photos and positions are never logged.

## Tests

| Test | What it checks | Where |
|---|---|---|
| `RecognitionDecisionTest`, `ArtworkRankingTest` | Ranking and acceptance rule | Computer, `./gradlew :app:testDebugUnitTest` |
| `CatalogRowsTest`, `EmbeddingCodecTest`, `EdgeApiTest` | Example of the API contract, wrong data, network errors | Computer |
| `SearchRequestTest`, `RecognizeTest` | Request, answers, errors, timeout and cancelling, with the examples of the contract | Computer |
| `UploadPhotoTest` | Position removed, rotation, size limit, on synthetic images | Phone or emulator |
| `CatalogDatabaseTest` | Saving and replacing the catalogue | Phone or emulator |
| `SearchAreaTest`, `PositionTrackerTest` | Distances, radius, old or missing position | Computer |
| `SurfaceRotationTest` | Rotation of the photo from the position of the phone | Computer |
| `PhotoCaptureTest` | A shot is an upright JPEG and leaves no file | Emulator only, it takes a real photo |
| `ScaledSideTest` | Rounding of the reduced photo, same cases as the edge | Computer |
| `ImageEmbedderTest` | Model and preprocessing, on synthetic images | Phone or emulator |
| `ReferenceCrossCheckTest` | No reference photo is taken for another artwork | Phone or emulator |
| `ExportSampleVectorTest` | Nothing: it writes the vector of `sample.jpg`, to compare phone and edge | Phone |
| `OrbPipelineTest` | ORB code of the benchmark, on synthetic images | Phone or emulator |
| `MethodBenchmarkTest` | Accuracy and time of the methods | Phone, see below |

`./gradlew :app:connectedDebugAndroidTest` runs the ones for phone or emulator.
`ReferenceCrossCheckTest` and `MethodBenchmarkTest` need the reference photos, 40 files from Wikimedia Commons that are
not in Git: `python3 tools/download_references.py`.

## Repeat the benchmark

1. Run `MethodBenchmarkTest` once: it is skipped, but Android creates the folder
   `Android/data/it.artlens.mobile/files` on the phone.
2. With `adb push`, copy the photos into `test-photos` inside that folder.
3. Run the test again with the phone unlocked. It writes `benchmark.csv` in the same folder.

Times measured on the emulator are not results.

## Code

| Folder | Content |
|---|---|
| `app/src/main/.../recognition` | Model, ranking and acceptance rule. It stays in the final app |
| `app/src/main/.../catalog` | Client of the edge and saved catalogue. It stays in the final app |
| `app/src/main/.../location` | Position of the phone and nearby artworks. It stays in the final app |
| `app/src/main/.../camera` | Preview, permission and shot. It stays in the final app |
| `app/src/main/.../testscreen` | Temporary test screen |
| `app/src/androidTest/.../benchmark` | ORB and SIFT, kept only for the comparison. They are not in the app |
| `benchmark` | Results, labels and summary script |
| `tools` | Mock edge and its catalogue, download of the references, export of the model |
