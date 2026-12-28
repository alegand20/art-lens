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
import androidx.compose.foundation.layout.wrapContentHeight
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
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalUriHandler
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

/**
 * Image from the web, always with author and license. Touching them opens the page of origin.
 *
 * @param refreshes when it changes, an image that did not arrive is asked again.
 */
@Composable
fun ArtworkImage(image: WebImageDto, refreshes: Int, modifier: Modifier = Modifier) {
    var failed by remember(image.url) { mutableStateOf(false) }
    var attempt by remember(image.url) { mutableIntStateOf(0) }
    LaunchedEffect(refreshes) {
        if (failed) {
            failed = false
            attempt++
        }
    }
    Column(modifier) {
        Box(
            Modifier.fillMaxWidth().aspectRatio(4f / 3).background(MaterialTheme.colorScheme.surfaceVariant),
            contentAlignment = Alignment.Center,
        ) {
            key(attempt) {
                AsyncImage(
                    model = image.url,
                    // The name of the artwork is written next to it.
                    contentDescription = null,
                    modifier = Modifier.fillMaxSize(),
                    onState = { failed = it is AsyncImagePainter.State.Error },
                    contentScale = ContentScale.Crop,
                )
            }
            if (failed) Text(stringResource(R.string.image_not_available), Modifier.padding(12.dp))
        }
        val author = image.author ?: stringResource(R.string.image_unknown_author)
        WebLink(
            stringResource(R.string.image_credit, author, image.license),
            image.sourceUrl,
            MaterialTheme.typography.bodySmall,
            Modifier.padding(horizontal = 12.dp),
        )
    }
}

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
