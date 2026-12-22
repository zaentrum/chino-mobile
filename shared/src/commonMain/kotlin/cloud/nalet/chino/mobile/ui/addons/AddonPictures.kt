package cloud.nalet.chino.mobile.ui.addons

import coil3.ImageLoader
import coil3.PlatformContext
import coil3.network.ktor3.KtorNetworkFetcherFactory
import coil3.request.CachePolicy
import coil3.request.ImageRequest
import coil3.serviceLoaderEnabled
import cloud.nalet.chino.mobile.data.api.keepNothingOnDisk
import cloud.nalet.chino.mobile.data.api.readableRetryAfter
import io.ktor.client.HttpClient

/*
 * An addon's pictures on a phone (docs/chino, addons in the apps, 19.4.6):
 * portal-api serves each one sealed for the person, for 24 hours, at an
 * address of the server's own origin. The app shows it while its screen
 * shows and keeps nothing of it on the phone (19.8): not in the app's image
 * cache on disk - which keeps the library's posters - and not in the
 * platform's HTTP cache. It goes without the person's bearer and without a
 * stream token: a loader of its own, beside the app's, which signs nothing.
 */

/** The client an addon's pictures are fetched with: the platform's engine,
 *  with no HTTP cache under it. */
internal fun addonPictureClient(): HttpClient = HttpClient {
    engine {
        keepNothingOnDisk()
        readableRetryAfter()
    }
}

/** The loader of an addon's pictures: no disk cache, and only the fetcher
 *  of [addonPictureClient]. One for the process. */
internal object AddonPictures {
    private var loader: ImageLoader? = null

    fun loader(context: PlatformContext): ImageLoader = loader ?: ImageLoader.Builder(context)
        .components { add(KtorNetworkFetcherFactory(httpClient = { addonPictureClient() })) }
        .serviceLoaderEnabled(false)
        .diskCache(null)
        .diskCachePolicy(CachePolicy.DISABLED)
        .build()
        .also { loader = it }

    /** The request for the picture at [url]: read, drawn, and not kept on
     *  disk. */
    fun request(context: PlatformContext, url: String): ImageRequest = ImageRequest.Builder(context)
        .data(url)
        .diskCachePolicy(CachePolicy.DISABLED)
        .build()
}
