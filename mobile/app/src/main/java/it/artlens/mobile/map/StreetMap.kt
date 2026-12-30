package it.artlens.mobile.map

import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SmallFloatingActionButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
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
import it.artlens.mobile.ActionButton
import it.artlens.mobile.CompactText
import it.artlens.mobile.R
import it.artlens.mobile.catalog.PointDto
import it.artlens.mobile.location.Heading
import kotlin.math.max
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.delay
import org.maplibre.android.MapLibre
import org.maplibre.android.camera.CameraPosition
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLng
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
 * @param shown the artwork that the user is looking at. The map goes there, then back to where it was.
 * @param onTouch the touched artworks, none when the touch is on something else.
 */
@Composable
fun StreetMap(
    user: PointDto?,
    heading: Heading?,
    artworks: List<MapArtwork>,
    shown: MapArtwork?,
    onTouch: (artworkIds: List<String>) -> Unit,
    modifier: Modifier = Modifier,
) {
    val dark = isSystemInDarkTheme()
    val context = LocalContext.current
    val fontScale = LocalDensity.current.fontScale
    val language = LocalConfiguration.current.locales[0].language
    val density = LocalDensity.current.density
    val currentArtworks by rememberUpdatedState(artworks)
    val currentOnTouch by rememberUpdatedState(onTouch)
    var map by remember { mutableStateOf<MapLibreMap?>(null) }
    var style by remember { mutableStateOf<Style?>(null) }
    var failed by remember { mutableStateOf(false) }
    var attempt by remember { mutableIntStateOf(0) }
    var following by remember { mutableStateOf(true) }
    var centered by remember { mutableStateOf(false) }
    // Where the user had moved the map before looking at an artwork.
    var before by remember { mutableStateOf<CameraPosition?>(null) }

    LaunchedEffect(map, dark, attempt) {
        // The old style cannot be used while another one is loading.
        style = null
        map?.setStyle(Style.Builder().fromUri(if (dark) DARK_STYLE else LIGHT_STYLE)) {
            it.useLanguage(language)
            it.addUserLayers(context, artworks = { it.addArtworkLayer(context, dark, fontScale) })
            failed = false
            style = it
        }
        // Without network MapLibre says nothing: it waits, and loads the map when the network is back.
        delay(PATIENCE)
        failed = style == null
    }
    LaunchedEffect(style, user, heading) { style?.showUser(user, heading) }
    LaunchedEffect(style, artworks, shown) { style?.showArtworks(artworks, shown?.card?.artworkId) }
    val place = shown?.location
    // While an artwork is shown the user can still move the map: it must not go back there by itself.
    LaunchedEffect(map, place, user.takeIf { place == null }, following || place != null) {
        val ready = map ?: return@LaunchedEffect
        val update = when {
            place != null -> {
                if (!following && before == null) before = ready.cameraPosition
                CameraUpdateFactory.newLatLngZoom(LatLng(place.lat, place.lon), max(ready.cameraPosition.zoom, USER_ZOOM))
            }
            following && user != null -> CameraUpdateFactory.newLatLngZoom(LatLng(user.lat, user.lon), USER_ZOOM)
            else -> before?.let(CameraUpdateFactory::newCameraPosition)
        }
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
                    currentOnTouch(it.artworksAt(finger, currentArtworks, density))
                    true
                }
                map = it
            },
            onFailure = { failed = true },
        )
        if (failed) {
            NotLoaded(Modifier.align(Alignment.Center), onRetry = { failed = false; attempt++ })
        }
        if (user != null && shown == null) {
            SmallFloatingActionButton(
                onClick = { following = true },
                modifier = Modifier.align(Alignment.BottomEnd).padding(end = 12.dp, bottom = 32.dp),
                containerColor = MaterialTheme.colorScheme.surface,
                contentColor = MaterialTheme.colorScheme.primary,
            ) { Icon(painterResource(R.drawable.center), stringResource(R.string.map_center)) }
        }
        Credits(Modifier.align(Alignment.BottomStart))
    }
}

/** The view of MapLibre, which must be told when the screen appears and disappears. */
@Composable
private fun MapLibreView(onReady: (MapLibreMap) -> Unit, onFailure: () -> Unit) {
    val context = LocalContext.current
    val background = MaterialTheme.colorScheme.surfaceVariant.toArgb()
    val currentOnFailure by rememberUpdatedState(onFailure)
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

@Composable
private fun NotLoaded(modifier: Modifier, onRetry: () -> Unit) =
    Surface(modifier.padding(16.dp), shape = MaterialTheme.shapes.medium) {
        Column(Modifier.padding(16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Text(stringResource(R.string.map_not_loaded))
            ActionButton(stringResource(R.string.retry), onRetry, Modifier.padding(top = 8.dp))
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

/** Until the position is known. */
private val EUROPE = LatLng(45.0, 10.0)
private const val EUROPE_ZOOM = 3.0
