package it.artlens.mobile

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import coil3.ImageLoader
import coil3.compose.AsyncImage
import coil3.compose.AsyncImagePainter
import coil3.network.okhttp.OkHttpNetworkFetcherFactory
import it.artlens.mobile.catalog.WebImageDto
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient

/**
 * Downloads the web images and keeps them in the cache of the app, so they are visible also without network.
 * They come from other sites, so the token of the user is never sent.
 */
fun webImageLoader(context: Context): ImageLoader {
    // Wikimedia Commons refuses the default name of OkHttp with 403.
    val client = OkHttpClient.Builder().addInterceptor { chain ->
        chain.proceed(chain.request().newBuilder().header("User-Agent", "ArtLens/${BuildConfig.VERSION_NAME} (Android)").build())
    }.build()
    return ImageLoader.Builder(context).components { add(OkHttpNetworkFetcherFactory(callFactory = { client })) }.build()
}

val IMAGE_SHAPE = RoundedCornerShape(12.dp)

/**
 * Image from the web, always with author and license. Touching them opens the page of origin.
 *
 * @param refreshes when it changes, an image that did not arrive is asked again.
 * @param fallback shown in place of an image that did not arrive, without its credits.
 */
@Composable
fun ArtworkImage(image: WebImageDto, refreshes: Int, modifier: Modifier = Modifier, fallback: (@Composable () -> Unit)? = null) {
    var failed by remember(image.url) { mutableStateOf(false) }
    if (failed && fallback != null) {
        fallback()
        return
    }
    Column(modifier) {
        Box(
            Modifier.fillMaxWidth().aspectRatio(imageRatio()).clip(IMAGE_SHAPE).background(MaterialTheme.colorScheme.surfaceVariant),
            contentAlignment = Alignment.Center,
        ) {
            WebPicture(image.url, refreshes, Modifier.fillMaxSize(), onFailed = { failed = it })
            if (failed) Text(stringResource(R.string.image_not_available), Modifier.padding(12.dp))
        }
        val author = image.author ?: stringResource(R.string.image_unknown_author)
        WebLink(stringResource(R.string.image_credit, author, image.license), image.sourceUrl, MaterialTheme.typography.bodySmall)
    }
}

/** Only the picture: author and license must be shown by who uses it, see [ArtworkImage]. */
@Composable
fun WebPicture(url: String, refreshes: Int, modifier: Modifier = Modifier, onFailed: (Boolean) -> Unit = {}) {
    var failed by remember(url) { mutableStateOf(false) }
    var attempt by remember(url) { mutableIntStateOf(0) }
    LaunchedEffect(refreshes) { if (failed) attempt++ }
    key(attempt) {
        AsyncImage(
            model = url,
            // The name of the artwork is written next to it.
            contentDescription = null,
            modifier = modifier,
            onState = {
                failed = it is AsyncImagePainter.State.Error
                onFailed(failed)
            },
            contentScale = ContentScale.Crop,
        )
    }
}

/** Without author and license because of its size: they must be under the large image, see [ArtworkImage]. */
@Composable
fun Thumbnail(image: WebImageDto?, refreshes: Int) = Box(
    Modifier.size(72.dp).clip(IMAGE_SHAPE).background(MaterialTheme.colorScheme.surfaceVariant),
    contentAlignment = Alignment.Center,
) {
    // It remains visible when there is no image, or when it does not arrive.
    Icon(painterResource(R.drawable.gallery), contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
    image?.let { WebPicture(it.url, refreshes, Modifier.fillMaxSize()) }
}

/** With a large text the image is lower, to leave space for the name of the artwork. */
@Composable
fun imageRatio(): Float = if (LocalDensity.current.fontScale > 1.3f) 16f / 9 else 4f / 3

/** Opens the browser. An address that is not of a web page remains simple text. */
@Composable
fun WebLink(text: String, url: String, style: TextStyle, modifier: Modifier = Modifier) {
    val browser = LocalUriHandler.current
    if (!isWebPage(url)) {
        Text(text, modifier.padding(vertical = 4.dp), style = style)
        return
    }
    Text(
        text,
        modifier
            .clickable(role = Role.Button) {
                try {
                    browser.openUri(url)
                } catch (_: IllegalArgumentException) {
                    // The phone has no browser.
                }
            }
            .heightIn(min = 48.dp)
            .wrapContentHeight(),
        color = MaterialTheme.colorScheme.primary,
        textDecoration = TextDecoration.Underline,
        style = style,
    )
}

/** The addresses come from the web: other kinds could open another app. */
internal fun isWebPage(url: String): Boolean = url.toHttpUrlOrNull() != null
