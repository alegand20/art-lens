package it.artlens.mobile.map

import android.content.Context
import android.graphics.Color
import com.google.gson.JsonObject
import it.artlens.mobile.R
import it.artlens.mobile.itinerary.MAX_STOPS
import kotlin.math.hypot
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.Style
import org.maplibre.android.style.expressions.Expression.coalesce
import org.maplibre.android.style.expressions.Expression.get
import org.maplibre.android.style.layers.Property.ICON_ANCHOR_BOTTOM
import org.maplibre.android.style.layers.Property.TEXT_ANCHOR_LEFT
import org.maplibre.android.style.layers.Property.TEXT_ANCHOR_RIGHT
import org.maplibre.android.style.layers.Property.TEXT_ANCHOR_TOP
import org.maplibre.android.style.layers.Property.TEXT_JUSTIFY_AUTO
import org.maplibre.android.style.layers.PropertyFactory.iconAllowOverlap
import org.maplibre.android.style.layers.PropertyFactory.iconAnchor
import org.maplibre.android.style.layers.PropertyFactory.iconImage
import org.maplibre.android.style.layers.PropertyFactory.iconSize
import org.maplibre.android.style.layers.PropertyFactory.symbolSortKey
import org.maplibre.android.style.layers.PropertyFactory.textColor
import org.maplibre.android.style.layers.PropertyFactory.textField
import org.maplibre.android.style.layers.PropertyFactory.textFont
import org.maplibre.android.style.layers.PropertyFactory.textHaloColor
import org.maplibre.android.style.layers.PropertyFactory.textHaloWidth
import org.maplibre.android.style.layers.PropertyFactory.textJustify
import org.maplibre.android.style.layers.PropertyFactory.textMaxWidth
import org.maplibre.android.style.layers.PropertyFactory.textOptional
import org.maplibre.android.style.layers.PropertyFactory.textRadialOffset
import org.maplibre.android.style.layers.PropertyFactory.textSize
import org.maplibre.android.style.layers.PropertyFactory.textVariableAnchor
import org.maplibre.android.style.layers.SymbolLayer
import org.maplibre.android.style.sources.GeoJsonSource
import org.maplibre.geojson.Feature
import org.maplibre.geojson.FeatureCollection
import org.maplibre.geojson.Point

/**
 * The artworks, always all visible. Their names are written where there is room, the closest ones first. Empty until
 * [showArtworks].
 *
 * @param fontScale of the phone settings.
 */
fun Style.addArtworkLayer(context: Context, dark: Boolean, fontScale: Float) {
    addImage(FOUND, context.getDrawable(R.drawable.pin_found)!!)
    addImage(TO_FIND, context.getDrawable(R.drawable.pin_to_find)!!)
    for (number in 1..MAX_STOPS) addImage("$STOP$number", context.numberedPin(number))
    addSource(GeoJsonSource(ARTWORKS))
    addLayer(
        SymbolLayer(ARTWORKS, ARTWORKS).withProperties(
            iconImage(get(SIGN)),
            iconSize(get(SIZE)),
            iconAnchor(ICON_ANCHOR_BOTTOM),
            iconAllowOverlap(true),
            symbolSortKey(get(ORDER)),
            textField(get(NAME)),
            // One of the fonts of the two styles.
            textFont(arrayOf("Noto Sans Regular")),
            textSize(NAME_SIZE * fontScale),
            textMaxWidth(8f),
            textOptional(true),
            textVariableAnchor(arrayOf(TEXT_ANCHOR_LEFT, TEXT_ANCHOR_RIGHT, TEXT_ANCHOR_TOP)),
            textRadialOffset(1.1f / fontScale),
            textJustify(TEXT_JUSTIFY_AUTO),
            textColor(if (dark) Color.WHITE else Color.BLACK),
            textHaloColor(if (dark) Color.BLACK else Color.WHITE),
            textHaloWidth(1.5f),
        ),
    )
}

/** @param shownId the one that the user is looking at, which is bigger. */
fun Style.showPlaces(places: List<MapPlace>, shownId: String?) {
    val features = places.mapIndexed { order, place -> placeFeature(order, place, shown = place.id == shownId) }
    getSourceAs<GeoJsonSource>(ARTWORKS)?.setGeoJson(FeatureCollection.fromFeatures(features))
}

/** @param order the first ones get the room for their name. */
internal fun placeFeature(order: Int, place: MapPlace, shown: Boolean): Feature {
    val properties = JsonObject()
    properties.addProperty(ID, place.id)
    properties.addProperty(NAME, place.name)
    val sign = when {
        place.found -> FOUND
        place.number != null -> "$STOP${place.number}"
        else -> TO_FIND
    }
    properties.addProperty(SIGN, sign)
    properties.addProperty(ORDER, order)
    properties.addProperty(SIZE, if (shown) SHOWN_SCALE else 1f)
    return Feature.fromGeometry(Point.fromLngLat(place.location.lon, place.location.lat), properties)
}

/** Places under a finger, the closest to it first: more than one when they are almost in the same place. */
fun MapLibreMap.placesAt(finger: LatLng, places: List<MapPlace>, density: Float): List<String> {
    val reachPx = TOUCH_REACH_DP * density
    val point = projection.toScreenLocation(finger)
    val signs = places.map {
        val tip = projection.toScreenLocation(LatLng(it.location.lat, it.location.lon))
        it.id to (tip.x to tip.y - PIN_MIDDLE_DP * density)
    }
    return within(reachPx, point.x to point.y, signs)
        // A name is far from its sign.
        .ifEmpty { queryRenderedFeatures(point, ARTWORKS).map { it.getStringProperty(ID) }.distinct() }
}

/** Points of the screen, as x and y: the ones of Android do not work in the tests on the computer. */
internal fun within(reachPx: Float, finger: Pair<Float, Float>, signs: List<Pair<String, Pair<Float, Float>>>): List<String> =
    signs.map { (id, sign) -> id to hypot(sign.first - finger.first, sign.second - finger.second) }
        .filter { (_, distance) -> distance <= reachPx }
        .sortedBy { (_, distance) -> distance }
        .map { (id, _) -> id }

/** The styles prefer the English names, such as "Fountain of Neptune". Without a translation the local name is left. */
fun Style.useLanguage(language: String) {
    val name = coalesce(get("name:$language"), get("name:latin"), get("name"))
    layers.filterIsInstance<SymbolLayer>()
        .filter { it.textField.isExpression && "name_en" in it.textField.expression.toString() }
        .forEach { it.setProperties(textField(name)) }
}

private const val ARTWORKS = "artworks"
private const val FOUND = "artwork-found"
private const val TO_FIND = "artwork-to-find"

/** Followed by its number. */
private const val STOP = "stop-"
internal const val ID = "id"
internal const val NAME = "name"
internal const val SIGN = "sign"
internal const val ORDER = "order"
internal const val SIZE = "size"

/** Half of the 48 dp that a finger needs. */
internal const val TOUCH_REACH_DP = 24f

/** Height of the pin above its place, up to the middle. */
private const val PIN_MIDDLE_DP = 18f

/** A bit bigger than the names of the streets. */
internal const val NAME_SIZE = 13f

/** The sign of the artwork that the user is looking at is bigger. */
internal const val SHOWN_SCALE = 1.4f
