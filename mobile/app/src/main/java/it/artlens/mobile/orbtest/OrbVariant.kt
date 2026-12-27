package it.artlens.mobile.orbtest

/** Settings compared by the test on the same photo. Only `ORB_V1` is in the API contract. */
enum class OrbVariant(val label: String, val maxFeatures: Int) {
    ORB_V1("500 punti", 500),
    EXPERIMENT_1500("1500 punti", 1500),
}
