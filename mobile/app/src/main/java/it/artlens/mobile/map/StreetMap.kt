package it.artlens.mobile.map

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SmallFloatingActionButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withLink
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import it.artlens.mobile.ActionButton
import it.artlens.mobile.BadgeColors
import it.artlens.mobile.CompactText
import it.artlens.mobile.R
import it.artlens.mobile.catalog.PointDto
import it.artlens.mobile.location.Heading
import it.artlens.mobile.network.hasNetwork
import it.artlens.mobile.network.networkPresence
import kotlin.math.max
import kotlin.math.min
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.transformLatest
import org.maplibre.android.MapLibre
import org.maplibre.android.camera.CameraPosition
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.geometry.LatLngBounds
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.MapLibreMap.OnCameraMoveStartedListener.REASON_API_GESTURE
import org.maplibre.android.maps.MapLibreMapOptions
import org.maplibre.android.maps.MapView
import org.maplibre.android.maps.Style

/**
 * Streets of OpenStreetMap, with the user on them. The north is always up. The map follows the user until it is moved by
 * hand, and not while it shows an artwork. MapLibre never reads the position of the phone: it would not know the fake one
 * of the tests.
 *
 * @param user null when the position is not known.
 * @param heading direction of the camera, null when it is not reliable.
 * @param shown the place that the user is looking at. The map goes there, then back to where it was.
 * @param overview true to show all the places at the beginning, also far from the user, who is not followed.
 * @param onTouch the touched places, none when the touch is on something else.
 * @param radar what is shown when the map cannot be loaded, null when the position is not known.
 */
@Composable
fun StreetMap(
    user: PointDto?,
    heading: Heading?,
    places: List<MapPlace>,
    shown: MapPlace?,
    overview: Boolean,
    onTouch: (ids: List<String>) -> Unit,
    radar: (@Composable (Modifier) -> Unit)?,
    modifier: Modifier = Modifier,
) {
    val dark = isSystemInDarkTheme()
    val context = LocalContext.current
    val fontScale = LocalDensity.current.fontScale
    val language = LocalConfiguration.current.locales[0].language
    val density = LocalDensity.current.density
    val currentPlaces by rememberUpdatedState(places)
    val currentOnTouch by rememberUpdatedState(onTouch)
    var map by remember { mutableStateOf<MapLibreMap?>(null) }
    var style by remember { mutableStateOf<Style?>(null) }
    var loading by remember { mutableStateOf(true) }
    var failed by remember { mutableStateOf(false) }
    var attempt by remember { mutableIntStateOf(0) }
    val offline by remember(context) { context.offlineForLong() }.collectAsStateWithLifecycle(!context.hasNetwork())
    var following by remember { mutableStateOf(!overview) }
    var toShowAll by remember { mutableStateOf(overview) }
    var centered by remember { mutableStateOf(false) }
    // Where the user had moved the map before looking at an artwork.
    var before by remember { mutableStateOf<CameraPosition?>(null) }

    LaunchedEffect(map, dark, attempt) {
        // The old style cannot be used while another one is loading.
        style = null
        loading = true
        map?.setStyle(Style.Builder().fromUri(if (dark) DARK_STYLE else LIGHT_STYLE)) {
            it.useLanguage(language)
            it.addUserLayers(context, artworks = { it.addArtworkLayer(context, dark, fontScale) })
            failed = false
            style = it
        }
        // Without network MapLibre says nothing: it waits, and loads the map when the network is back.
        delay(PATIENCE)
        failed = style == null
        loading = false
    }
    LaunchedEffect(style, user, heading) { style?.showUser(user, heading) }
    LaunchedEffect(style, places, shown) { style?.showPlaces(places, shown?.id) }
    val place = shown?.location
    // While an artwork is shown the user can still move the map: it must not go back there by itself.
    LaunchedEffect(map, place, user.takeIf { place == null }, following || place != null) {
        val ready = map ?: return@LaunchedEffect
        val update = when {
            place != null -> {
                if (!following && !toShowAll && before == null) before = ready.cameraPosition
                CameraUpdateFactory.newLatLngZoom(LatLng(place.lat, place.lon), max(ready.cameraPosition.zoom, USER_ZOOM))
            }
            following && user != null -> CameraUpdateFactory.newLatLngZoom(LatLng(user.lat, user.lon), USER_ZOOM)
            toShowAll -> ready.viewOf(places, density)?.let(CameraUpdateFactory::newCameraPosition)
            else -> before?.let(CameraUpdateFactory::newCameraPosition)
        }
        if (place == null) toShowAll = false
        if (place == null) before = null
        if (update == null) return@LaunchedEffect
        if (centered) ready.animateCamera(update) else ready.moveCamera(update)
        centered = true
    }

    Box(modifier) {
        MapLibreView(
            onReady = {
                it.addOnCameraMoveStartedListener { reason -> if (reason == REASON_API_GESTURE) following = false }
                it.addOnMapClickListener { finger ->
                    currentOnTouch(it.placesAt(finger, currentPlaces, density))
                    true
                }
                map = it
            },
            onFailure = { failed = true },
        )
        val withoutMap = offline || failed
        if (withoutMap) {
            // Over the map, which stays there: it is the one that knows when it is loaded.
            val onRetry: () -> Unit = { attempt++ }
            if (radar != null) {
                InsteadOfMap(offline, canRetry = !loading, onRetry, radar)
            } else {
                NotLoaded(Modifier.align(Alignment.Center), canRetry = !loading, onRetry)
            }
        }
        if (user != null && shown == null && !withoutMap) {
            SmallFloatingActionButton(
                onClick = { following = true },
                modifier = Modifier.align(Alignment.BottomEnd).padding(end = 12.dp, bottom = 32.dp),
                containerColor = MaterialTheme.colorScheme.surface,
                contentColor = MaterialTheme.colorScheme.primary,
            ) { Icon(painterResource(R.drawable.center), stringResource(R.string.map_center)) }
        }
        if (!withoutMap || radar == null) Credits(Modifier.align(Alignment.BottomStart))
    }
}

/** Null when there is nothing to show. */
private fun MapLibreMap.viewOf(places: List<MapPlace>, density: Float): CameraPosition? {
    if (places.isEmpty()) return null
    // At least two points are wanted.
    val points = (places + places).map { LatLng(it.location.lat, it.location.lon) }
    val margin = (ALL_MARGIN_DP * density).toInt()
    val view = getCameraForLatLngBounds(LatLngBounds.Builder().includes(points).build(), IntArray(4) { margin }) ?: return null
    return CameraPosition.Builder(view).zoom(min(view.zoom, USER_ZOOM)).build()
}

/** The view of MapLibre, which must be told when the screen appears and disappears. */
@Composable
private fun MapLibreView(onReady: (MapLibreMap) -> Unit, onFailure: () -> Unit) {
    val context = LocalContext.current
    val background = MaterialTheme.colorScheme.surfaceVariant.toArgb()
    val currentOnFailure by rememberUpdatedState(onFailure)
    val description = stringResource(R.string.map_description)
    val view = remember {
        MapLibre.getInstance(context)
        val options = MapLibreMapOptions.createFromAttributes(context)
            .camera(CameraPosition.Builder().target(EUROPE).zoom(EUROPE_ZOOM).build())
            .rotateGesturesEnabled(false)
            .tiltGesturesEnabled(false)
            .compassEnabled(false)
            // Credits has the same content, always visible.
            .attributionEnabled(false)
            .logoEnabled(false)
            .foregroundLoadColor(background)
            // Drawn together with the rest of the screen: the default one is a hole in it.
            .textureMode(true)
        MapView(context, options).apply {
            onCreate(null)
            // The one of MapLibre is only in English.
            contentDescription = description
            addOnDidFailLoadingMapListener { currentOnFailure() }
            getMapAsync(onReady)
        }
    }
    AndroidView({ view }, Modifier.fillMaxSize(), onRelease = MapView::onDestroy)
    LifecycleStartEffect(view) {
        view.onStart()
        onStopOrDispose { view.onStop() }
    }
    LifecycleResumeEffect(view) {
        view.onResume()
        onPauseOrDispose { view.onPause() }
    }
}

/**
 * MapLibre keeps the areas already seen, so without network it would show some streets and leave the others empty, without
 * saying it. A network that is missing for a moment, as in a tunnel, is not enough to change what the user sees.
 */
@OptIn(ExperimentalCoroutinesApi::class)
private fun Context.offlineForLong(): Flow<Boolean> = networkPresence().transformLatest { present ->
    if (!present) delay(PATIENCE)
    emit(!present)
}

/** When there is little room, over the card of an artwork or on a turned phone, the radar is worth more than the words. */
@Composable
private fun InsteadOfMap(offline: Boolean, canRetry: Boolean, onRetry: () -> Unit, radar: @Composable (Modifier) -> Unit) =
    Surface(Modifier.fillMaxSize()) {
        BoxWithConstraints {
            val roomy = maxHeight > 300.dp
            Column {
                if (roomy) WhyNoMap(offline, canRetry, onRetry)
                radar(Modifier.weight(1f).fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp))
            }
            if (!roomy) {
                val colors = BadgeColors.uncertain
                Surface(Modifier.padding(8.dp), CircleShape, colors.container, colors.content) {
                    val reason = stringResource(if (offline) R.string.radar_offline else R.string.radar_no_map)
                    Icon(painterResource(R.drawable.no_network), reason, Modifier.padding(8.dp))
                }
            }
        }
    }

/** The network comes back by itself. A map that does not arrive can also be asked again. */
@Composable
private fun WhyNoMap(offline: Boolean, canRetry: Boolean, onRetry: () -> Unit) {
    val colors = BadgeColors.uncertain
    Surface(Modifier.fillMaxWidth(), color = colors.container, contentColor = colors.content) {
        Row(
            Modifier.padding(horizontal = 16.dp, vertical = if (offline) 8.dp else 0.dp),
            Arrangement.spacedBy(12.dp),
            Alignment.CenterVertically,
        ) {
            if (offline) Icon(painterResource(R.drawable.no_network), contentDescription = null)
            Text(stringResource(if (offline) R.string.radar_offline else R.string.radar_no_map), Modifier.weight(1f))
            if (!offline) TextButton(onRetry, enabled = canRetry) { Text(stringResource(R.string.retry)) }
        }
    }
}

@Composable
private fun NotLoaded(modifier: Modifier, canRetry: Boolean, onRetry: () -> Unit) =
    Surface(modifier.padding(16.dp), shape = MaterialTheme.shapes.medium) {
        Column(Modifier.padding(16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Text(stringResource(R.string.map_not_loaded))
            ActionButton(stringResource(R.string.retry), onRetry, Modifier.padding(top = 8.dp), enabled = canRetry)
        }
    }

/** Wanted by the licences of the data. The words are the ones of OpenFreeMap. */
@Composable
private fun Credits(modifier: Modifier) = CompactText {
    val style = MaterialTheme.typography.labelSmall
    val link = TextLinkStyles(SpanStyle(textDecoration = TextDecoration.Underline))
    Text(
        buildAnnotatedString {
            withLink(LinkAnnotation.Url("https://openfreemap.org", link)) { append("OpenFreeMap") }
            append(" ")
            withLink(LinkAnnotation.Url("https://www.openmaptiles.org", link)) { append("© OpenMapTiles") }
            append(" Data from ")
            withLink(LinkAnnotation.Url("https://www.openstreetmap.org/copyright", link)) { append("OpenStreetMap") }
        },
        modifier.background(MaterialTheme.colorScheme.surface.copy(alpha = 0.8f)).padding(horizontal = 6.dp, vertical = 2.dp),
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        maxLines = 1,
        softWrap = false,
        style = style,
        autoSize = TextAutoSize.StepBased(minFontSize = 8.sp, maxFontSize = style.fontSize, stepSize = 0.5.sp),
    )
}

/** Without a key and without an account. The provider sees which area is on the screen, nothing else. */
private const val LIGHT_STYLE = "https://tiles.openfreemap.org/styles/positron"
private const val DARK_STYLE = "https://tiles.openfreemap.org/styles/fiord"

/** After this time the user is told that the map is missing. It can still arrive. */
private val PATIENCE = 5.seconds

/** A phone shows about 300 m on each side of the user, as the list of the nearby artworks. */
private const val USER_ZOOM = 15.0

/** Room for the pins, which are above their place. */
private const val ALL_MARGIN_DP = 48

/** Until the position is known. */
private val EUROPE = LatLng(45.0, 10.0)
private const val EUROPE_ZOOM = 3.0
