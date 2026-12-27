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
vectors of 20 real artworks in Rome, but it recognizes nothing and does not check tokens. The app shows "EDGE FINTO"
when it uses it.

1. Start the mock on the computer:

   ```bash
   python3 tools/mock_edge.py
   ```

2. Connect the phone by USB and let it reach the computer, again every time the cable is connected:

   ```bash
   adb reverse tcp:8000 tcp:8000
   ```

3. In the app press "Aggiorna catalogo", then take a photo or choose some from the gallery. The mock can now be
   stopped: the catalogue stays on the phone.

`--status 503` and `--embedding-version other` make the mock answer with an error or with vectors of another model.

## How the catalogue works

- The app calls `GET /v1/artworks` and saves cards and vectors in a Room database.
- Each download replaces the saved catalogue in one transaction, so the artworks removed by the edge disappear. If the
  download fails, the old catalogue stays. Without network only the last downloaded area is available.
- If `embedding_version` is not the one of the app, the vectors are not saved and every photo must go to the edge.
- A wrong vector refuses the whole answer.

Still missing: GPS (the position is fixed, in the test screen), login, choice of the node, sending photos to the edge.

## How the camera works

- CameraX 1.7.0 shows the preview and takes a JPEG of about 1920x1440, a provisional size to be agreed with edge and
  cloud. The preview shows exactly what ends up in the photo.
- The camera screen stays in portrait and only the buttons turn. The photo is upright however the phone is held.
- The photo is not saved in the gallery and contains no position. CameraX writes a temporary file in the private folder
  of the app and deletes it right after the shot; then the photo is only in memory until the end of the recognition.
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
| `CatalogDatabaseTest` | Saving and replacing the catalogue | Phone or emulator |
| `SurfaceRotationTest` | Rotation of the photo from the position of the phone | Computer |
| `PhotoCaptureTest` | A shot is an upright JPEG and leaves no file | Emulator only, it takes a real photo |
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
| `app/src/main/.../camera` | Preview, permission and shot. It stays in the final app |
| `app/src/main/.../testscreen` | Temporary test screen |
| `app/src/androidTest/.../benchmark` | ORB and SIFT, kept only for the comparison. They are not in the app |
| `benchmark` | Results, labels and summary script |
| `tools` | Mock edge and its catalogue, download of the references, export of the model |
