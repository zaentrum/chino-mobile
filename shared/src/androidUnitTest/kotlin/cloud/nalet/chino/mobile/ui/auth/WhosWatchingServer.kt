package cloud.nalet.chino.mobile.ui.auth

import android.app.Application
import cloud.nalet.chino.mobile.AppConfig
import cloud.nalet.chino.mobile.data.AppContainer
import cloud.nalet.chino.mobile.data.PlatformServerConfigStoreFactory
import cloud.nalet.chino.mobile.data.PlatformSettingsStoreFactory
import cloud.nalet.chino.mobile.data.ServerConfig
import cloud.nalet.chino.mobile.data.addons.CONTRIBUTIONS_PATH
import cloud.nalet.chino.mobile.data.auth.Account
import cloud.nalet.chino.mobile.data.auth.PlatformAccountStoreFactory
import cloud.nalet.chino.mobile.data.auth.PlatformTokenStoreFactory
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import java.util.concurrent.CopyOnWriteArrayList

/**
 * chino-api for the tests of who's watching and the account lock: a
 * MockWebServer that answers `/api/config`, `GET /api/v1/me` for each
 * account by its bearer (`tok-<id>`), and the lock's routes as the test
 * says ([check], [change]), an addon's content and actions with an empty
 * one; everything else 404. Every lock request is kept
 * in [lockRequests], its body with it. The accounts are invented.
 */
class WhosWatchingServer {
    /** Whether each account has a code, by its id. */
    @Volatile var codes: Map<String, Boolean> = emptyMap()

    /** The accounts with a rating cap. */
    @Volatile var capped: Set<String> = emptySet()

    /** What `GET /api/v1/me` answers for an account, where the test says
     *  otherwise than [codes] and [capped] would. */
    @Volatile var me: ((id: String) -> MockResponse?)? = null

    /** What `POST /api/v1/me/lock/check` answers, by the account's id and
     *  the code sent. */
    @Volatile var check: (id: String, code: String) -> MockResponse = { _, _ -> MockResponse().setResponseCode(204) }

    /** What `PUT /api/v1/me/lock` answers, by the account's id and the body. */
    @Volatile var change: (id: String, body: String) -> MockResponse = { _, _ -> MockResponse().setResponseCode(204) }

    /** What the sign-in service's token endpoint answers a renewal; 404 where
     *  the test says nothing. */
    @Volatile var renewal: (() -> MockResponse)? = null

    /** The lock's requests: the account's id by its bearer, the path, the
     *  body. */
    val lockRequests = CopyOnWriteArrayList<Triple<String?, String, String>>()

    /** The accounts `GET /api/v1/me` was asked as. */
    val meAsked = CopyOnWriteArrayList<String?>()

    /** The server can't be reached: every request is cut off before it is
     *  answered, as a phone without a connection finds it. */
    @Volatile var down: Boolean = false

    /** The server answers its addons' routes alone (under
     *  [CONTRIBUTIONS_PATH]): every other request is cut off, as with [down]. */
    @Volatile var addonsOnly: Boolean = false

    /** How often `/api/config` was asked for while the server was down. */
    val askedWhileDown = java.util.concurrent.atomic.AtomicInteger()

    /** How many answers with a 2xx the server sent. */
    val answeredOk = java.util.concurrent.atomic.AtomicInteger()

    /** How many requests the server is answering now: each is counted as
     *  it comes in, before the server looks whether it is [down], so that
     *  one let through just before the cut is seen ([answersHad]). */
    val answering = java.util.concurrent.atomic.AtomicInteger()

    /** Whether [c] had every answer the server sent, and none is being
     *  answered now: none is still on its way to the app. */
    fun answersHad(c: AppContainer): Boolean = answering.get() == 0 && c.serverReach.answers.value >= answeredOk.get()

    val web = MockWebServer().apply {
        dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                answering.incrementAndGet()
                try {
                    return answerOrCut(request)
                } finally {
                    answering.decrementAndGet()
                }
            }

            private fun answerOrCut(request: RecordedRequest): MockResponse {
                val path = request.path.orEmpty()
                val id = request.getHeader("Authorization")?.removePrefix("Bearer tok-")
                if (down || (addonsOnly && !path.startsWith("$CONTRIBUTIONS_PATH/"))) {
                    if (path == "/api/config") askedWhileDown.incrementAndGet()
                    // Cut off once the request is read: a custom dispatcher's
                    // answer is read after the connection opened, so a cut
                    // at its start would be a 200 without a body.
                    return MockResponse().setSocketPolicy(okhttp3.mockwebserver.SocketPolicy.DISCONNECT_AFTER_REQUEST)
                }
                return answer(path, id, request).also { if (it.status.split(' ').getOrNull(1)?.startsWith("2") == true) answeredOk.incrementAndGet() }
            }

            private fun answer(path: String, id: String?, request: RecordedRequest): MockResponse {
                return when {
                    path == "/api/config" -> json("""{"product":"chino","features":{}}""")
                    path == "/auth/protocol/openid-connect/token" -> renewal?.invoke() ?: MockResponse().setResponseCode(404)
                    // The sign-in service's userinfo, by the bearer: who a
                    // sign-in came back as.
                    path == "/auth/protocol/openid-connect/userinfo" ->
                        if (id == null) MockResponse().setResponseCode(401) else json("""{"sub":"$id","name":"$id"}""")
                    path == "/api/v1/me" -> {
                        meAsked += id
                        if (id == null) return MockResponse().setResponseCode(401)
                        me?.invoke(id) ?: json(
                            """{"sub":"$id","name":"$id","rights":{"libraries":null,"maxRating":${if (id in capped) "12" else "null"},""" +
                                """"downloads":true,"maxHeight":null,"maxStreams":null},"lock":{"set":${codes[id] == true}}}""",
                        )
                    }
                    path == "/api/v1/me/lock/check" && request.method == "POST" -> {
                        val body = request.body.readUtf8()
                        lockRequests += Triple(id, path, body)
                        check(id.orEmpty(), Regex(""""code"\s*:\s*"(\d*)"""").find(body)?.groupValues?.get(1).orEmpty())
                    }
                    path == "/api/v1/me/lock" && request.method == "PUT" -> {
                        val body = request.body.readUtf8()
                        lockRequests += Triple(id, path, body)
                        change(id.orEmpty(), body)
                    }
                    // An addon's content, and its actions: an empty one.
                    path.startsWith("$CONTRIBUTIONS_PATH/") -> json("{}")
                    else -> MockResponse().setResponseCode(404)
                }
            }
        }
        start()
    }

    /** Every phone's app this server's test made ([phone], [again]). */
    private val made = CopyOnWriteArrayList<AppContainer>()

    /** The server stopped, and every app the test made closed with it: none
     *  of their work runs on into the next test, over the storage the tests
     *  share. */
    fun shutdown() {
        made.forEach { it.close() }
        web.shutdown()
    }

    /** A phone connected to this server with [ids] on it, the most recent
     *  first, [open] the active one where given. [disk]: the store its
     *  accounts are kept in, where the test fills its storage up. */
    internal fun phone(app: Application, vararg ids: String, open: String? = ids.firstOrNull(), downloads: Boolean = false, disk: DiskStore? = null): AppContainer {
        runBlocking {
            PlatformServerConfigStoreFactory(app).create().save(
                ServerConfig(baseUrl = web.url("/api/").toString(), issuer = web.url("/auth").toString(), clientId = "chino"),
            )
        }
        val c = again(app, downloads, disk)
        runBlocking {
            c.accountStore.snapshotBlocking().accounts.forEach { c.accountStore.remove(it.id) }
            ids.forEachIndexed { i, id -> c.accountStore.addOrUpdate(account(id, lastUsedAt = (ids.size - i).toLong())) }
            open?.let { c.accountStore.setActive(it) }
        }
        return c
    }

    /** The phone as a new process finds it: its storage as it was left.
     *  [downloads]: it keeps downloads, as Android does - and opens on them
     *  where the server can't be reached. */
    internal fun again(app: Application, downloads: Boolean = false, disk: DiskStore? = null): AppContainer =
        AppContainer(
            buildConfig = AppConfig(flavor = AppConfig.Flavor.PROD, apiBaseUrl = "", oidcIssuer = "", oidcClientId = "chino", displayName = "Chino"),
            accountStoreFactory = disk?.let { kept -> PlatformAccountStoreFactory { kept } } ?: PlatformAccountStoreFactory(app),
            tokenStoreFactory = PlatformTokenStoreFactory(app),
            settingsStoreFactory = PlatformSettingsStoreFactory(app),
            serverConfigStoreFactory = PlatformServerConfigStoreFactory(app),
            deviceStaticContext = emptyMap(),
            downloadsPlatform = if (downloads) cloud.nalet.chino.mobile.downloads.AndroidDownloadsPlatform(app) else null,
        ).also { made += it }

    companion object {
        fun json(body: String, status: Int = 200): MockResponse =
            MockResponse().setResponseCode(status).setHeader("Content-Type", "application/json").setBody(body)

        fun account(id: String, lastUsedAt: Long = 0) = Account(
            id = id, displayName = id.replaceFirstChar { it.uppercase() }, email = "", accessToken = "tok-$id",
            refreshToken = null, expiresAtEpochMillis = Long.MAX_VALUE, lastUsedAt = lastUsedAt,
        )
    }
}
