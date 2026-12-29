package cloud.nalet.chino.mobile.ui.theme

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import cloud.nalet.chino.mobile.data.AppContainer
import cloud.nalet.chino.mobile.data.api.readableRetryAfter
import cloud.nalet.chino.mobile.data.auth.streamTokenOf
import cloud.nalet.chino.mobile.data.auth.withStreamToken
import cloud.nalet.chino.mobile.data.auth.withoutStreamToken
import coil3.ImageLoader
import coil3.compose.setSingletonImageLoaderFactory
import coil3.intercept.Interceptor
import coil3.network.HttpException
import coil3.network.ktor3.KtorNetworkFetcherFactory
import coil3.request.ErrorResult
import coil3.request.ImageRequest
import coil3.request.ImageResult
import io.ktor.client.HttpClient
import kotlin.concurrent.Volatile

/**
 * The container whose stream token signs the app's images: the image loader
 * is the process's one and outlives a server change, the container does not.
 * [SignedAppImages] keeps it current.
 */
internal object ImageSigning {
    @Volatile
    var container: AppContainer? = null
}

/**
 * Re-signs the app's own images as they are fetched: an image of the server
 * the app is on, signed with a stream token (`?stream=`), goes out with the
 * one valid now ([cloud.nalet.chino.mobile.data.auth.StreamTokenManager.valid]),
 * whatever token its link was built with. Screens build their links once - a
 * grid when it loads, and the grid lives as long as the shell - and a token
 * lives 6 h: a link older than that answered 401. The disk cache keeps them
 * without the token, so after the token turns over an image is the one
 * already on disk, not a new download. A link signed with a play session's
 * pass keeps it. Links of other hosts, and links without a token, go out as
 * they are.
 */
internal class StreamTokenImageInterceptor(private val container: () -> AppContainer?) : Interceptor {
    override suspend fun intercept(chain: Interceptor.Chain): ImageResult {
        val c = container() ?: return chain.proceed()
        // The play session whose pass the link carries (a scrub preview's).
        val session = (chain.request.data as? String)?.let(::streamTokenOf)?.let(c.playSessions::holding)
        val signed = chain.request.signedForNow(c.config.apiBaseUrl, sessionsPass = session != null) {
            runCatching { c.streamTokenManager.valid() }.getOrNull()
        } ?: return chain.proceed()
        val result = chain.withRequest(signed).proceed()
        // Refused as its session's end: the session is asked.
        if (((result as? ErrorResult)?.throwable as? HttpException)?.response?.code == 410) session?.checkSoon()
        return result
    }
}

/**
 * The request as it goes out where it is an image of the server at [apiBase],
 * signed: kept without its token, and asked for with the one [token] gives -
 * or, signed with a [sessionsPass], with that pass, as it is. Null where it
 * goes out untouched.
 */
internal suspend fun ImageRequest.signedForNow(apiBase: String, sessionsPass: Boolean, token: suspend () -> String?): ImageRequest? {
    val url = data as? String ?: return null
    if (streamTokenOf(url) == null || !url.startsWith(apiBase.trimEnd('/'))) return null
    val link = if (sessionsPass) url else withStreamToken(url, token() ?: return null)
    return newBuilder()
        .data(link)
        .diskCacheKey(withoutStreamToken(url))
        .build()
}

/** The client the app's images are fetched with: the platform's engine, which
 *  reads any Retry-After ([readableRetryAfter]). */
private fun appImageClient(): HttpClient = HttpClient {
    engine { readableRetryAfter() }
}

/** The app's images through [StreamTokenImageInterceptor], signed by
 *  [container]'s stream token. App() calls it before anything draws one. */
@Composable
fun SignedAppImages(container: AppContainer) {
    remember(container) { ImageSigning.container = container }
    setSingletonImageLoaderFactory { context ->
        ImageLoader.Builder(context)
            .components {
                add(StreamTokenImageInterceptor { ImageSigning.container })
                add(KtorNetworkFetcherFactory(httpClient = { appImageClient() }))
            }
            .build()
    }
}
