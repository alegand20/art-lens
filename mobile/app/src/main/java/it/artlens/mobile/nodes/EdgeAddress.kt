package it.artlens.mobile.nodes

import it.artlens.mobile.catalog.PointDto
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/**
 * Address of an edge written by the user, also without `https://` or copied together with a path such as `/v1/health`.
 *
 * @return null when it cannot be used. The photo and the token need `https`; plain `http` is only for this phone, which
 * reaches a computer with "adb reverse".
 */
fun parseEdgeAddress(text: String): HttpUrl? {
    val written = text.trim()
    val url = (if ("://" in written) written else "https://$written").toHttpUrlOrNull() ?: return null
    if (!url.isHttps && url.host != "localhost") return null
    return url.newBuilder().username("").password("").encodedPath("/").query(null).fragment(null).build()
}

/** Nobody told us its area, so it is good everywhere. It has the name of its address. */
fun manualNode(url: HttpUrl) = EdgeNode(url.host, PointDto(0.0, 0.0), Double.POSITIVE_INFINITY, url)
