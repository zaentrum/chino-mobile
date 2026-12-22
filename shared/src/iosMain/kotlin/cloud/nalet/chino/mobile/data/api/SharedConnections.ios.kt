package cloud.nalet.chino.mobile.data.api

import io.ktor.client.engine.HttpClientEngineConfig
import io.ktor.client.engine.darwin.DarwinClientEngineConfig
import platform.Foundation.NSURLRequestReloadIgnoringLocalCacheData

/** AVPlayer fetches on its own stack: nothing to share with. */
internal actual fun HttpClientEngineConfig.shareConnections() {
}

/** NSURLSession reads any Retry-After without ending the app. */
internal actual fun HttpClientEngineConfig.readableRetryAfter() {
}

/** Ktor's Darwin engine declines NSURLSession's own redirects and hands
 *  each to Ktor, which the client tells to follow none. */
internal actual fun HttpClientEngineConfig.followNoRedirects() {
}

/** NSURLSession keeps answers in the shared NSURLCache, on disk: this
 *  engine's session has none, and asks past any. */
internal actual fun HttpClientEngineConfig.keepNothingOnDisk() {
    (this as? DarwinClientEngineConfig)?.configureSession {
        setURLCache(null)
        setRequestCachePolicy(NSURLRequestReloadIgnoringLocalCacheData)
    }
}
