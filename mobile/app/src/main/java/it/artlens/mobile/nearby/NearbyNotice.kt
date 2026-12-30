package it.artlens.mobile.nearby

/** What the user must know about the list of the nearby artworks. */
enum class NearbyNotice {
    NO_POSITION,
    LOADING,

    /** The catalogue has nothing here. It does not mean that there are no artworks. */
    NOTHING_HERE,

    /** Nothing to show because the last download failed. */
    NOT_DOWNLOADED,

    /** The last download failed, but the saved artworks of this area are shown. */
    SAVED_LIST,
}

/** Null when the list needs no explanation. */
val NearbyState.notice: NearbyNotice?
    get() = when {
        area == null -> NearbyNotice.NO_POSITION
        problem != null -> if (artworks.isNullOrEmpty()) NearbyNotice.NOT_DOWNLOADED else NearbyNotice.SAVED_LIST
        artworks == null -> NearbyNotice.LOADING
        artworks.isEmpty() -> if (downloading) NearbyNotice.LOADING else NearbyNotice.NOTHING_HERE
        else -> null
    }
