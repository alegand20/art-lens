package it.artlens.mobile.map

import android.content.res.Resources
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Shader
import androidx.core.graphics.createBitmap
import com.google.gson.JsonObject
import it.artlens.mobile.catalog.PointDto
import it.artlens.mobile.location.Heading
import org.maplibre.android.maps.Style
import org.maplibre.android.style.expressions.Expression.get
import org.maplibre.android.style.expressions.Expression.has
import org.maplibre.android.style.layers.CircleLayer
import org.maplibre.android.style.layers.Property.ICON_ROTATION_ALIGNMENT_MAP
import org.maplibre.android.style.layers.PropertyFactory.circleColor
import org.maplibre.android.style.layers.PropertyFactory.circleRadius
import org.maplibre.android.style.layers.PropertyFactory.circleStrokeColor
import org.maplibre.android.style.layers.PropertyFactory.circleStrokeWidth
import org.maplibre.android.style.layers.PropertyFactory.iconAllowOverlap
import org.maplibre.android.style.layers.PropertyFactory.iconIgnorePlacement
import org.maplibre.android.style.layers.PropertyFactory.iconImage
import org.maplibre.android.style.layers.PropertyFactory.iconRotate
import org.maplibre.android.style.layers.PropertyFactory.iconRotationAlignment
import org.maplibre.android.style.layers.SymbolLayer
import org.maplibre.android.style.sources.GeoJsonSource
import org.maplibre.geojson.Feature
import org.maplibre.geojson.FeatureCollection
import org.maplibre.geojson.Point

/** The blue dot of the user, over the cone of the camera. Empty until [showUser]. */
fun Style.addUserLayers() {
    addImage(CONE, coneBitmap())
    addSource(GeoJsonSource(USER))
    addLayer(
        SymbolLayer("$USER-cone", USER)
            .withProperties(
                iconImage(CONE),
                iconRotate(get(HEADING)),
                iconRotationAlignment(ICON_ROTATION_ALIGNMENT_MAP),
                // The names of the streets must not hide it.
                iconAllowOverlap(true),
                iconIgnorePlacement(true),
            )
            .withFilter(has(HEADING)),
    )
    addLayer(
        CircleLayer("$USER-dot", USER)
            .withProperties(circleRadius(7f), circleColor(BLUE), circleStrokeWidth(3f), circleStrokeColor(Color.WHITE)),
    )
}

fun Style.showUser(point: PointDto?, heading: Heading?) {
    val features = listOfNotNull(point?.let { userFeature(it, heading) })
    getSourceAs<GeoJsonSource>(USER)?.setGeoJson(FeatureCollection.fromFeatures(features))
}

/** Without a reliable direction there is no [HEADING], and no cone. */
internal fun userFeature(point: PointDto, heading: Heading?): Feature {
    val properties = JsonObject()
    heading?.let { properties.addProperty(HEADING, it.degrees) }
    return Feature.fromGeometry(Point.fromLngLat(point.lon, point.lat), properties)
}

/** It points up. The user is in the middle of the image. */
private fun coneBitmap(): Bitmap {
    val screen = Resources.getSystem().displayMetrics
    val radius = CONE_LENGTH_DP * screen.density
    val bitmap = createBitmap((2 * radius).toInt(), (2 * radius).toInt())
    bitmap.density = screen.densityDpi
    val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    paint.shader = RadialGradient(radius, radius, radius, BLUE and 0x99FFFFFF.toInt(), BLUE and 0x00FFFFFF, Shader.TileMode.CLAMP)
    Canvas(bitmap).drawArc(0f, 0f, 2 * radius, 2 * radius, -90f - CONE_DEG / 2, CONE_DEG, true, paint)
    return bitmap
}

internal const val HEADING = "heading"
private const val USER = "user"
private const val CONE = "cone"

/** The same in both themes. */
private const val BLUE = 0xFF2F80DC.toInt()
private const val CONE_LENGTH_DP = 72f

/** What is in the cone is "in front of you" in the list, see [it.artlens.mobile.nearby.Side]. The compass is not more precise. */
private const val CONE_DEG = 90f
