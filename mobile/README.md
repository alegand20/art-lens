# Art Lens mobile

Android app, Kotlin and Jetpack Compose. It is at the start: it contains the test screen of the first recognition
method, ORB, and the benchmark that led the group to choose **DINOv2 Small** instead.

ORB is still here because the API contract describes it. When the app and the contract move to DINOv2, ORB
remains only as a baseline of the benchmark.

## Setup

1. Download the reference photos, 40 files from Wikimedia Commons that are not in Git:

   ```bash
   python3 tools/download_references.py
   ```

2. Open this folder in Android Studio, choose the phone and press Run.

From the terminal, Gradle needs the Java of Android Studio:

```bash
export JAVA_HOME="/Applications/Android Studio.app/Contents/jbr/Contents/Home"
./gradlew :app:installDebug
```

The screen compares photos of the gallery with the references, using ORB with 500 points (`orb-v1`) and 1500
points (an experiment). The numbers are also in logcat, tag `OrbTest`. Photos are never logged or uploaded.

## Tests

| Test | What it checks | Where |
|---|---|---|
| `RecognitionDecisionTest` | Acceptance rule | Computer, `./gradlew :app:testDebugUnitTest` |
| `OrbPipelineTest` | ORB code, on synthetic images | Phone or emulator |
| `ReferenceCrossCheckTest` | No reference photo is taken for another artwork | Emulator, slow on a phone |
| `MethodBenchmarkTest` | Accuracy and time of the methods | Phone, see below |

`./gradlew :app:connectedDebugAndroidTest` runs the last three. The tests without their files are skipped.

## Benchmark

Method, results and limitations are in [benchmark/RESULTS.md](benchmark/RESULTS.md). To repeat it:

1. Create the model with `python3 tools/export_dinov2.py OUTPUT_FOLDER`; the needed packages are in the script.
2. Run `MethodBenchmarkTest` once: it is skipped, but Android creates the folder
   `Android/data/it.artlens.mobile/files` on the phone.
3. With `adb push`, copy `dinov2s_224_int8.onnx` into `models` and the photos into `test-photos`, both inside
   that folder.
4. Run the test again with the phone unlocked. It writes `benchmark.csv` in the same folder.

Times measured on the emulator are not results.

## Code

| Folder | Content |
|---|---|
| `app/src/main/.../orb` | ORB features, matching and acceptance rule |
| `app/src/main/.../orbtest` | Temporary test screen and bundled references |
| `app/src/androidTest/.../benchmark` | SIFT, DINOv2 Small and the comparison |
| `benchmark` | Results, labels and summary script |
| `tools` | Download of the references, export of the model |

OpenCV must have the same version on the phone and on the edge.
