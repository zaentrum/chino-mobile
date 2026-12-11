package cloud.nalet.chino.mobile.data.api

import io.ktor.client.engine.HttpClientEngineConfig

/** AVPlayer fetches on its own stack: nothing to share with. */
internal actual fun HttpClientEngineConfig.shareConnections() {
}

/** Ktor's Darwin engine declines NSURLSession's own redirects and hands
 *  each to Ktor, which the client tells to follow none. */
internal actual fun HttpClientEngineConfig.followNoRedirects() {
}
