# Art Lens mobile

Android app, Kotlin and Jetpack Compose. It is at the start: it recognizes photos of the gallery with
**DINOv2 Small**, on the phone and without network. The group chose this method after a
[benchmark](benchmark/RESULTS.md) against ORB and SIFT.

## Setup

Two things are not in Git and must be created once:

1. The reference photos, 40 files from Wikimedia Commons:

   ```bash
   python3 tools/download_references.py
   ```

2. The model, 23 MB. The needed Python packages are in the first lines of the script:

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

## How the recognition works

1. The photo is reduced to fit a square of 224 pixels with a neutral border.
2. DINOv2 Small turns it into one vector of 384 numbers that describes the whole image.
3. The vector is compared with the ones of the reference images. An artwork has the score of its closest image.
4. The best artwork is accepted if its similarity is at least 0.75 and at least 0.05 more than the second one.
   Otherwise the photo must go to the edge. These thresholds are provisional.

For now the phone also computes the vectors of the reference photos, every time the app starts. In the final app
the edge computes them and the phone only downloads them.

The numbers are also in logcat, tag `RecognitionTest`. Photos are never logged or uploaded.

## Tests

| Test | What it checks | Where |
|---|---|---|
| `RecognitionDecisionTest`, `ArtworkRankingTest` | Ranking and acceptance rule | Computer, `./gradlew :app:testDebugUnitTest` |
| `ImageEmbedderTest` | Model and preprocessing, on synthetic images | Phone or emulator |
| `ReferenceCrossCheckTest` | No reference photo is taken for another artwork | Phone or emulator |
| `ExportSampleVectorTest` | Nothing: it writes the vector of `sample.jpg`, to compare phone and edge | Phone |
| `OrbPipelineTest` | ORB code of the benchmark, on synthetic images | Phone or emulator |
| `MethodBenchmarkTest` | Accuracy and time of the methods | Phone, see below |

`./gradlew :app:connectedDebugAndroidTest` runs all of them except the first row.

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
| `app/src/main/.../testscreen` | Temporary test screen and bundled references |
| `app/src/androidTest/.../benchmark` | ORB and SIFT, kept only for the comparison. They are not in the app |
| `benchmark` | Results, labels and summary script |
| `tools` | Download of the references, export of the model |
