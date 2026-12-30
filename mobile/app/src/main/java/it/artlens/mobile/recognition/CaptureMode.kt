package it.artlens.mobile.recognition

/** Declared by the user, because a photo of a photo cannot be detected reliably. */
enum class CaptureMode(val contractName: String) {
    /** In front of the artwork: the position selects the candidates. */
    ON_SITE("on_site"),

    /** Photo of a picture, or no usable position. It always goes to the edge and it is not a visit. */
    IMAGE_ONLY("image_only"),
}
