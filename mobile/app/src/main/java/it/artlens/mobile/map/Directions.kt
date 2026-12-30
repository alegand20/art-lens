package it.artlens.mobile.map

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.widget.Toast
import androidx.core.net.toUri
import it.artlens.mobile.R
import it.artlens.mobile.catalog.PointDto
import java.net.URLEncoder
import java.util.Locale

/** Opens the map app chosen by the user, which knows the way. It receives the artwork, never the position of the user. */
fun Context.openDirections(place: PointDto, name: String) {
    try {
        startActivity(Intent(Intent.ACTION_VIEW, directionsAddress(place, name).toUri()))
    } catch (_: ActivityNotFoundException) {
        Toast.makeText(this, R.string.artwork_no_maps, Toast.LENGTH_LONG).show()
    }
}

/** The point is written twice: the first one alone would be shown without a sign and without a name. */
internal fun directionsAddress(place: PointDto, name: String): String {
    // Never with the comma of the Italian numbers.
    val point = "%.6f,%.6f".format(Locale.ROOT, place.lat, place.lon)
    return "geo:$point?q=$point(${URLEncoder.encode(name, "UTF-8").replace("+", "%20")})"
}
