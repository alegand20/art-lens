package it.artlens.mobile

enum class Screen {
    MAP,

    /** One artwork, with the map above. */
    ARTWORK,
    ITINERARIES,

    /** The stops of one itinerary. */
    ITINERARY,

    /** The active itinerary, on the map. */
    VISIT,
    HISTORY,
    CAMERA,
    RESULT,
    PROFILE,
    LICENSES,
    TEST_TOOLS,
}

/** The open screens, one over the other. The last one is visible. They are few, so no navigation library is needed. */
typealias Screens = List<Screen>

val FIRST_SCREEN: Screens = listOf(Screen.MAP)

/** A screen is never open twice: the one already open comes back, without what was over it. */
fun Screens.open(screen: Screen): Screens = takeWhile { it != screen } + screen

/** From the bar at the bottom: whatever was open is closed. */
fun openTab(tab: Screen): Screens = FIRST_SCREEN.open(tab)

/** The first screen stays: there Android closes the app. */
fun Screens.back(): Screens = if (size > 1) dropLast(1) else this

/** The itinerary has started: there is no way back to the choice of its stops. */
fun Screens.visitStarted(): Screens = (this - Screen.ITINERARY).open(Screen.VISIT)

/** After a photo there is no way back to the camera, only to the screen where it was opened. */
fun Screens.photoTaken(): Screens = (this - setOf(Screen.CAMERA, Screen.RESULT)) + Screen.RESULT
