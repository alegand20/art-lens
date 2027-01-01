package it.artlens.mobile.network

import it.artlens.mobile.catalog.PointDto
import okhttp3.HttpUrl
import java.math.BigDecimal
import java.math.RoundingMode

/** With an error of about 100 m: enough to choose or to sort, without telling where the user exactly is. */
fun HttpUrl.Builder.addRoundedPosition(position: PointDto): HttpUrl.Builder =
    addQueryParameter("lat", position.lat.rounded()).addQueryParameter("lon", position.lon.rounded())

private fun Double.rounded(): String = BigDecimal(this).setScale(3, RoundingMode.HALF_UP).toPlainString()
