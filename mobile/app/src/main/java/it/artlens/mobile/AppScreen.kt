package it.artlens.mobile

import android.content.res.Configuration
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import it.artlens.mobile.camera.CameraScreen
import it.artlens.mobile.catalog.ArtworkCardDto
import it.artlens.mobile.history.HistoryScreen
import it.artlens.mobile.itinerary.ItinerariesScreen
import it.artlens.mobile.itinerary.ItineraryScreen
import it.artlens.mobile.itinerary.VisitScreen
import it.artlens.mobile.itinerary.VisitViewModel
import it.artlens.mobile.map.MapScreen
import it.artlens.mobile.nearby.NearbyState
import it.artlens.mobile.network.contractJson
import it.artlens.mobile.nodes.isMockCloud
import it.artlens.mobile.photo.PhotoViewModel
import it.artlens.mobile.photo.ResultScreen
import it.artlens.mobile.profile.LicensesScreen
import it.artlens.mobile.profile.ProfileScreen
import it.artlens.mobile.testtools.TestToolsScreen
import okhttp3.HttpUrl.Companion.toHttpUrl

/** Everything after the sign in: the open screen, with the warnings of the tests above and the four buttons below. */
@Composable
fun AppScreen(viewModel: PhotoViewModel = viewModel(), visits: VisitViewModel = viewModel()) {
    val photos by viewModel.state.collectAsStateWithLifecycle()
    val nearby by viewModel.nearby.state.collectAsStateWithLifecycle()
    val itineraries by viewModel.itineraries.state.collectAsStateWithLifecycle()
    val visit by visits.state.collectAsStateWithLifecycle()
    val user by viewModel.user.collectAsStateWithLifecycle()
    var screens by rememberSaveable { mutableStateOf(FIRST_SCREEN) }
    val screen = screens.last()
    val open = { next: Screen -> screens = screens.open(next) }
    val back = { screens = screens.back() }
    var artwork by rememberSaveable(stateSaver = CARD_SAVER) { mutableStateOf<ArtworkCardDto?>(null) }
    val showArtwork = { card: ArtworkCardDto ->
        artwork = card
        open(Screen.ARTWORK)
    }
    var itineraryId by rememberSaveable { mutableStateOf("") }
    // What the user had opened and scrolled is there again when they come back, until the screen is closed.
    val saved = rememberSaveableStateHolder()
    LaunchedEffect(screens) { (Screen.entries - screens.toSet()).forEach(saved::removeState) }

    LifecycleStartEffect(viewModel) {
        viewModel.startFollowing()
        onStopOrDispose { viewModel.nearby.stopFollowing() }
    }
    BackHandler(enabled = screens.size > 1, onBack = back)

    Surface(Modifier.fillMaxSize()) {
        Column {
            val mockData = nearby.catalog?.isMock == true || nearby.mapCards?.isMock == true || itineraries.isMock ||
                visit.active?.mock == true || BuildConfig.CLOUD_URL.toHttpUrl().isMockCloud
            val warnings = testWarnings(nearby, mockData)
            val hasBar = screen != Screen.CAMERA
            if (warnings.isNotEmpty()) TestWarnings(warnings)
            StatusBarSymbols(white = warnings.isNotEmpty() || !hasBar)
            // The warnings and the bar already leave the space for the ones of the phone.
            val above = if (warnings.isEmpty()) NO_INSETS else WindowInsets.statusBars
            val below = if (hasBar) WindowInsets.navigationBars else NO_INSETS
            Box(Modifier.weight(1f).consumeWindowInsets(above).consumeWindowInsets(below)) {
                // The card of an artwork is over the same map, which must not start again.
                saved.SaveableStateProvider(if (screen == Screen.ARTWORK) Screen.MAP else screen) {
                    when (screen) {
                        Screen.MAP, Screen.ARTWORK -> MapScreen(
                            nearby,
                            photos,
                            mockData,
                            shownCard = artwork.takeIf { screen == Screen.ARTWORK },
                            onArtwork = showArtwork,
                            onBack = back,
                            onCamera = { open(Screen.CAMERA) },
                            onPermission = viewModel::startFollowing,
                            onRefresh = viewModel.nearby::refreshCatalog,
                            onLastPhoto = { open(Screen.RESULT) },
                            onProfile = { open(Screen.PROFILE) },
                        )
                        Screen.ITINERARIES -> ItinerariesScreen(
                            itineraries,
                            user = nearby.area?.center,
                            visit.active,
                            onRefresh = viewModel.itineraries::refresh,
                            onContinue = { open(Screen.VISIT) },
                            onOpen = { chosen ->
                                itineraryId = chosen.itineraryId
                                open(Screen.ITINERARY)
                            },
                        )
                        // Another itinerary does not start from where the previous one was scrolled.
                        Screen.ITINERARY -> key(itineraryId) {
                            ItineraryScreen(
                                itineraryId,
                                itineraries,
                                user = nearby.area?.center,
                                visit,
                                onOpen = { viewModel.itineraries.open(itineraryId) },
                                onStart = { chosen ->
                                    visits.start(chosen, nearby.area?.center)
                                    screens = screens.visitStarted()
                                },
                                onContinue = { open(Screen.VISIT) },
                                onRemove = viewModel.itineraries::remove,
                                onRestore = viewModel.itineraries::restore,
                                onBack = back,
                            )
                        }
                        Screen.VISIT -> VisitScreen(
                            visit.active,
                            nearby,
                            mockData,
                            canTakePhotos = photos.canTakePhotos,
                            actions = visits,
                            onPermission = viewModel::startFollowing,
                            onCamera = { open(Screen.CAMERA) },
                            onBack = back,
                            // What was seen is now there.
                            onClosed = { seen -> screens = openTab(if (seen) Screen.HISTORY else Screen.ITINERARIES) },
                        )
                        Screen.HISTORY -> HistoryScreen(onShowOnMap = showArtwork)
                        Screen.CAMERA -> CameraScreen(
                            ready = photos.canTakePhotos,
                            direction = viewModel.nearby::cameraDirection,
                            onPhoto = { shot ->
                                screens = screens.photoTaken()
                                viewModel.analyzeShot(shot)
                            },
                            onGallery = { chosen ->
                                screens = screens.photoTaken()
                                viewModel.analyzeGallery(listOf(chosen))
                            },
                            onClose = back,
                        )
                        Screen.RESULT -> ResultScreen(
                            viewModel,
                            onRetake = { open(Screen.CAMERA) },
                            onShowOnMap = showArtwork,
                            onBack = back,
                        )
                        Screen.PROFILE -> ProfileScreen(
                            email = user?.email.orEmpty(),
                            onSignOut = viewModel::signOut,
                            onLicenses = { open(Screen.LICENSES) },
                            onTestTools = { open(Screen.TEST_TOOLS) },
                            onBack = back,
                        )
                        Screen.LICENSES -> LicensesScreen(onBack = back)
                        Screen.TEST_TOOLS -> TestToolsScreen(
                            viewModel.nearby,
                            photos,
                            onPermission = viewModel::startFollowing,
                            onPhotos = { chosen ->
                                screens = screens.photoTaken()
                                viewModel.analyzeGallery(chosen)
                            },
                            onBack = back,
                        )
                    }
                }
            }
            if (hasBar) {
                MainBar(
                    screen,
                    canTakePhotos = photos.canTakePhotos,
                    onCamera = { open(Screen.CAMERA) },
                    onTab = { screens = openTab(it) },
                )
            }
        }
    }
}

@Composable
private fun MainBar(screen: Screen, canTakePhotos: Boolean, onCamera: () -> Unit, onTab: (Screen) -> Unit) = NavigationBar {
    @Composable
    fun Item(@DrawableRes icon: Int, @StringRes label: Int, selected: Boolean, enabled: Boolean = true, onClick: () -> Unit) =
        NavigationBarItem(
            selected,
            onClick,
            icon = { Icon(painterResource(icon), contentDescription = null) },
            enabled = enabled,
            label = { TabLabel(stringResource(label)) },
        )
    Item(R.drawable.place, R.string.map_title, screen == Screen.MAP || screen == Screen.ARTWORK) { onTab(Screen.MAP) }
    Item(R.drawable.camera, R.string.camera_open, screen == Screen.RESULT, canTakePhotos, onCamera)
    val itineraries = screen in setOf(Screen.ITINERARIES, Screen.ITINERARY, Screen.VISIT)
    Item(R.drawable.itinerary, R.string.itineraries_title, itineraries) { onTab(Screen.ITINERARIES) }
    Item(R.drawable.clock, R.string.history_title, screen == Screen.HISTORY) { onTab(Screen.HISTORY) }
}

/** Whole on one line also with the largest text of the phone settings: it gets smaller only when it does not fit. */
@Composable
private fun TabLabel(text: String) {
    val style = LocalTextStyle.current
    Text(
        text,
        maxLines = 1,
        softWrap = false,
        autoSize = TextAutoSize.StepBased(minFontSize = 8.sp, maxFontSize = style.fontSize, stepSize = 0.5.sp),
    )
}

/** Invented positions, data and accounts must be recognizable on every screen, also during the demo. */
@Composable
private fun testWarnings(nearby: NearbyState, mockData: Boolean): List<String> = buildList {
    if (nearby.testPlace != null) {
        add(stringResource(R.string.warning_fake_position))
    } else if (nearby.area?.simulated == true) {
        add(stringResource(R.string.warning_simulated_position))
    }
    if (mockData) add(stringResource(R.string.warning_mock_data))
    if (BuildConfig.SIMULATED_ACCOUNTS) add(stringResource(R.string.warning_simulated_accounts))
}

/** All on one line: it is on every screen, and must leave the space to the app. */
@Composable
private fun TestWarnings(warnings: List<String>) = Surface(color = WARNING_RED, contentColor = Color.White) {
    CompactText {
        val style = MaterialTheme.typography.labelMedium
        Text(
            stringResource(R.string.warning, warnings.joinToString()),
            Modifier.fillMaxWidth().statusBarsPadding().padding(horizontal = 16.dp, vertical = 2.dp),
            textAlign = TextAlign.Center,
            maxLines = 1,
            softWrap = false,
            style = style,
            autoSize = TextAutoSize.StepBased(minFontSize = 8.sp, maxFontSize = style.fontSize, stepSize = 0.5.sp),
        )
    }
}

/** Time and battery of the phone: the warnings and the camera are dark also in the light theme. */
@Composable
private fun StatusBarSymbols(white: Boolean) {
    val window = LocalActivity.current?.window ?: return
    val dark = isSystemInDarkTheme()
    DisposableEffect(window, white, dark) {
        val bars = WindowCompat.getInsetsController(window, window.decorView)
        bars.isAppearanceLightStatusBars = !white && !dark
        onDispose { bars.isAppearanceLightStatusBars = !dark }
    }
}

/** The title of a screen. It stays in its place while the content scrolls. */
@Composable
fun ScreenTitle(text: String, onBack: (() -> Unit)? = null, action: @Composable () -> Unit = {}) = Row(
    Modifier.statusBarsPadding().padding(start = if (onBack == null) 16.dp else 4.dp, end = 4.dp, top = 8.dp),
    verticalAlignment = Alignment.CenterVertically,
) {
    if (onBack != null) IconButton(onBack) { Icon(painterResource(R.drawable.arrow_back), stringResource(R.string.back)) }
    Text(text, Modifier.weight(1f), style = MaterialTheme.typography.headlineSmall)
    action()
}

@Composable
fun isLandscape() = LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE

private val CARD_SAVER = Saver<ArtworkCardDto?, String>(
    save = { card -> card?.let { contractJson.encodeToString(it) } },
    restore = { contractJson.decodeFromString<ArtworkCardDto>(it) },
)

/** The same in both themes. */
private val WARNING_RED = Color(0xFFA32D2D)

private val NO_INSETS = WindowInsets(0, 0, 0, 0)
