package it.artlens.mobile.profile

import androidx.annotation.StringRes
import it.artlens.mobile.R

/**
 * Something made by others that the app uses.
 *
 * @param license as its authors call it. Null for the images of the artworks, which have one each.
 * @param url page of the authors with the license or the terms.
 * @param packages the libraries of the app that it covers, by the start of their name. Only for the test.
 */
data class Credit(
    val name: String,
    @StringRes val use: Int,
    val license: String?,
    val url: String,
    val packages: List<String> = emptyList(),
)

val MAP_CREDITS = listOf(
    Credit("OpenStreetMap contributors", R.string.licenses_osm, "ODbL 1.0", "https://www.openstreetmap.org/copyright"),
    Credit(
        "OpenMapTiles",
        R.string.licenses_openmaptiles,
        "BSD 3-Clause, CC BY 4.0",
        "https://github.com/openmaptiles/openmaptiles/blob/master/LICENSE.md",
    ),
    Credit("OpenFreeMap", R.string.licenses_openfreemap, "MIT", "https://github.com/hyperknot/openfreemap/blob/main/LICENSE.md"),
    Credit("Noto Sans", R.string.licenses_noto, "SIL Open Font License 1.1", "https://openfontlicense.org/"),
)

val MODEL_CREDITS = listOf(
    // Changed by us: 8-bit weights, see tools/export_dinov2.py.
    Credit("DINOv2 Small, Meta", R.string.licenses_dinov2, "Apache 2.0", "https://github.com/facebookresearch/dinov2"),
    Credit("MegaLoc, G. Berton, C. Masone", R.string.licenses_megaloc, "MIT", "https://github.com/gmberton/MegaLoc"),
    Credit("Gemini, Google", R.string.licenses_gemini, "Google Cloud Terms of Service", "https://cloud.google.com/terms"),
)

val ARTWORK_CREDITS = listOf(
    Credit("Wikidata", R.string.licenses_wikidata, "CC0 1.0", "https://www.wikidata.org/wiki/Wikidata:Licensing"),
    Credit("Wikimedia Commons", R.string.licenses_commons, license = null, "https://commons.wikimedia.org/wiki/Commons:Licensing"),
)

/** The licenses are the ones written in the package of every library. */
val LIBRARY_CREDITS = listOf(
    Credit("AndroidX", R.string.licenses_androidx, "Apache 2.0", "https://developer.android.com/jetpack/androidx", listOf("androidx.")),
    Credit(
        "Kotlin, coroutines, serialization",
        R.string.licenses_kotlin,
        "Apache 2.0",
        "https://github.com/Kotlin/kotlinx.coroutines",
        listOf("org.jetbrains.kotlin"),
    ),
    Credit(
        "MapLibre Native",
        R.string.licenses_maplibre,
        "BSD 2-Clause",
        "https://github.com/maplibre/maplibre-native",
        listOf("org.maplibre."),
    ),
    Credit(
        "ONNX Runtime, Microsoft",
        R.string.licenses_onnx,
        "MIT",
        "https://github.com/microsoft/onnxruntime",
        listOf("com.microsoft.onnxruntime"),
    ),
    Credit("OpenCV", R.string.licenses_opencv, "Apache 2.0", "https://github.com/opencv/opencv", listOf("org.opencv")),
    Credit("OkHttp", R.string.licenses_okhttp, "Apache 2.0", "https://github.com/square/okhttp", listOf("com.squareup.okhttp3")),
    Credit("Coil", R.string.licenses_coil, "Apache 2.0", "https://github.com/coil-kt/coil", listOf("io.coil-kt.")),
    Credit(
        "Firebase Authentication, Google Play services",
        R.string.licenses_google,
        "Android SDK License",
        "https://developer.android.com/studio/terms.html",
        listOf("com.google.firebase", "com.google.android.gms"),
    ),
)
