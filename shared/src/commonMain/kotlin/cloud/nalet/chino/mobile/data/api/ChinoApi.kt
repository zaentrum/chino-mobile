package cloud.nalet.chino.mobile.data.api

import cloud.nalet.chino.mobile.data.model.FileMember
import cloud.nalet.chino.mobile.data.model.Item
import cloud.nalet.chino.mobile.data.model.ItemsPage
import cloud.nalet.chino.mobile.data.model.Me
import cloud.nalet.chino.mobile.data.model.TitleViewings
import cloud.nalet.chino.mobile.data.model.ViewingMonths
import cloud.nalet.chino.mobile.data.model.ViewingsPage
import cloud.nalet.chino.mobile.data.model.WrongState
import cloud.nalet.chino.mobile.data.play.OpenPlaySession
import cloud.nalet.chino.mobile.data.play.OpenedPlaySession
import cloud.nalet.chino.mobile.data.play.PlayBeat
import cloud.nalet.chino.mobile.data.play.TakePlaySession
import cloud.nalet.chino.mobile.data.play.TookPlaySession
import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.plugins.timeout
import io.ktor.client.request.delete
import io.ktor.client.request.forms.MultiPartFormDataContent
import io.ktor.client.request.forms.formData
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.parameter
import io.ktor.client.request.patch
import io.ktor.client.request.post
import io.ktor.client.request.put
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.Headers
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.KSerializer
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.descriptors.nullable
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonDecoder
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.floatOrNull

/** How long a press on "wrong movie" waits for its answer before it counts
 *  as not sent. */
internal const val WRONG_ANSWER_MS = 15_000L

/**
 * Mirrors chino-api/internal/http/router.go and chino-androidtv's ChinoApi
 * interface field-for-field. If chino-api gets codegen later, drop this in
 * favour of the generated client.
 *
 * Every call throws [ApiStatusException] for a non-2xx answer, with the
 * server's message: the client checks every answer ([chinoApiClient]), after
 * a renewed token's retry.
 */
class ChinoApi(private val http: HttpClient) {
    /** GET /v1/items. chino-api pages with `limit` (default 50) + `offset`
     *  and answers `{ items }` — no cursor, no total; a page shorter than
     *  [limit] is the last one ([cloud.nalet.chino.mobile.data.paging.Paged]).
     *  An [offset] of 0 is left off, as chino-web leaves it.
     *
     *  chino-api answers 502 `{ error }` when the catalog fails: decoded as a
     *  page, that error would read as an empty — so final — page; it is an
     *  [ApiStatusException]. */
    suspend fun listItems(
        limit: Int? = null,
        offset: Int? = null,
        q: String? = null,
        type: String? = null,
        genre: String? = null,
        yearMin: Int? = null,
        yearMax: Int? = null,
        ratingMin: Double? = null,
        sort: String? = null,
        unwatched: Boolean = false,
    ): ItemsPage = http.get("v1/items") {
        limit?.let { parameter("limit", it) }
        offset?.takeIf { it > 0 }?.let { parameter("offset", it) }
        q?.let { parameter("q", it) }
        type?.let { parameter("type", it) }
        genre?.let { parameter("genre", it) }
        yearMin?.let { parameter("year_min", it) }
        yearMax?.let { parameter("year_max", it) }
        ratingMin?.let { parameter("rating_min", it) }
        sort?.let { parameter("sort", it) }
        // #189: Home rails/hero request unwatched=true so finished titles drop
        // out and the rail backfills from later pages. Browse + Search leave
        // this false so watched titles stay findable for a rewatch.
        if (unwatched) parameter("unwatched", "true")
    }.body()

    suspend fun listGenres(): GenresResponse = http.get("v1/genres").body()

    suspend fun getItem(id: String, bearer: String? = null): Item = http.get("v1/items/$id") { bearer?.let { asAccount(it) } }.body()

    /** PUT /v1/items/{id}/wrong: the account's word that the title is the
     *  wrong one (6.C31). The state the server answers; null for an answer
     *  that isn't a 200 with `reported` or `null` in it. Any other status
     *  throws, as with every call. */
    suspend fun putWrong(id: String): WrongState? =
        wrongAnswer(http.put("v1/items/$id/wrong") { timeout { socketTimeoutMillis = WRONG_ANSWER_MS } })

    /** DELETE /v1/items/{id}/wrong: takes that word back; as [putWrong]. */
    suspend fun deleteWrong(id: String): WrongState? =
        wrongAnswer(http.delete("v1/items/$id/wrong") { timeout { socketTimeoutMillis = WRONG_ANSWER_MS } })

    private suspend fun wrongAnswer(response: HttpResponse): WrongState? {
        if (response.status != HttpStatusCode.OK) return null
        val text = response.bodyAsText()
        val state = runCatching { ChinoJson.parseToJsonElement(text) as? JsonObject }.getOrNull()?.get("state")
        return when {
            state == JsonNull -> WrongState.None
            state is JsonPrimitive && state.isString && state.content == WrongState.Reported.word -> WrongState.Reported
            else -> null
        }
    }

    /** GET /v1/search?q=&types=&limit=&people=: one search of the catalogue,
     *  in the order to show it. The titles of [types] (sent comma separated)
     *  come ranked together by how they match [q], best first, at most
     *  [limit] (the server takes up to 100), each with [Item.match]; the
     *  people whose names match [q] come ranked apart, at most [people] (up
     *  to 50). A server older than the search answers 404, an
     *  [ApiStatusException] like any other refusal; the search then asks as
     *  before ([cloud.nalet.chino.mobile.ui.search.searchCatalogue]). */
    suspend fun search(q: String, types: List<String>, limit: Int, people: Int): SearchResponse =
        http.get("v1/search") {
            parameter("q", q)
            parameter("types", types.joinToString(","))
            parameter("limit", limit)
            parameter("people", people)
        }.body()

    /** People (cast & crew) name search. Accent/case-insensitive on the
     *  server; the client renders the server order as-is (no re-ranking).
     *  Mirrors chino-web's usePeople — GET /v1/people?q=&limit=. The search
     *  asks it only of a server without [search]. */
    suspend fun searchPeople(q: String, limit: Int? = null): PeopleResponse =
        http.get("v1/people") {
            parameter("q", q)
            limit?.let { parameter("limit", it) }
        }.body()

    /** A person, their details and their filmography (items carry the
     *  standard poster/backdrop + watched_at, and the person's roles), or null
     *  for a 404 — no such person. GET /v1/people/{id}?limit= (default 100,
     *  max 200). [acceptLanguage] picks the biography's language: chino-api
     *  passes the header on to the catalog, which falls back to English.
     *  Any other non-2xx throws [ApiStatusException]. */
    suspend fun getPerson(id: String, limit: Int? = null, acceptLanguage: String? = null): PersonDetail? = try {
        http.get("v1/people/$id") {
            limit?.let { parameter("limit", it) }
            acceptLanguage?.takeIf { it.isNotBlank() }?.let { header(HttpHeaders.AcceptLanguage, it) }
        }.body()
    } catch (e: ApiStatusException) {
        if (e.status != HttpStatusCode.NotFound.value) throw e
        null
    }

    /** Full Item objects the current user has watched end-to-end (each carries
     *  watched_at). Zap dedups its candidate pool against these ids. Mirrors
     *  chino-web GET /v1/me/watched ({ items: [Item] }); reuses ItemsPage. */
    suspend fun watched(limit: Int? = null): ItemsPage =
        http.get("v1/me/watched") {
            limit?.let { parameter("limit", it) }
        }.body()

    /** GET /v1/me/viewings/months?kind=all|movies|shows&tz= (16.C29): the
     *  months of the watch history in the zone [tz] (an IANA zone id), newest
     *  first, each with its number of viewings under [kind]; months with none
     *  are left out. */
    suspend fun viewingMonths(kind: String, tz: String): ViewingMonths =
        http.get("v1/me/viewings/months") {
            parameter("kind", kind)
            parameter("tz", tz)
        }.body()

    /** GET /v1/me/viewings?month=&kind=&tz=&limit=&offset= (16.C29): one
     *  month's viewings, newest first, one row for each viewing, [limit] 1 to
     *  200 of them from [offset]. */
    suspend fun viewings(month: String, kind: String, tz: String, limit: Int, offset: Int): ViewingsPage =
        http.get("v1/me/viewings") {
            parameter("month", month)
            parameter("kind", kind)
            parameter("tz", tz)
            parameter("limit", limit)
            parameter("offset", offset)
        }.body()

    /** GET /v1/me/viewings/most-watched?period=this_year|last_year|all_time&
     *  kind=&tz=&limit=&offset= (16.C32): the titles the account watched in
     *  the period, each once, the most watched first; [ViewingsPage.count] is
     *  how many there are across all pages. Only where the server says
     *  features.history_most_watched. */
    suspend fun mostWatchedHistory(period: String, kind: String, tz: String, limit: Int, offset: Int): ViewingsPage =
        http.get("v1/me/viewings/most-watched") {
            parameter("period", period)
            parameter("kind", kind)
            parameter("tz", tz)
            parameter("limit", limit)
            parameter("offset", offset)
        }.body()

    /** GET /v1/me/items/{id}/viewings?tz= (6.C27): how many times the account
     *  watched the title and on which days in the zone [tz]; a show's full
     *  run-throughs and its episodes' viewings. 404 from a server without it. */
    suspend fun titleViewings(id: String, tz: String): TitleViewings =
        http.get("v1/me/items/$id/viewings") { parameter("tz", tz) }.body()

    /** PATCH /v1/me/viewings/{viewing_id}?tz= (16.C31): moves one viewing of the
     *  watch history to the day [watchedOn] (YYYY-MM-DD, the viewer's, today or
     *  earlier) in the zone [tz]. 400 `watched_on_in_future` for a later day;
     *  404 for a viewing the account doesn't have (any more). */
    suspend fun changeViewingDay(viewingId: Long, watchedOn: String, tz: String) {
        http.patch("v1/me/viewings/$viewingId") {
            parameter("tz", tz)
            contentType(ContentType.Application.Json)
            setBody(WatchedOnBody(watchedOn))
        }
    }

    /** DELETE /v1/me/viewings/{viewing_id} (16.C31): takes one viewing off the
     *  watch history. 404 for a viewing the account doesn't have (any more). */
    suspend fun deleteViewing(viewingId: Long) {
        http.delete("v1/me/viewings/$viewingId")
    }

    /** Ids of items with a finished CMAF package (instant first segment, no
     *  cold transcode). Zap filters its candidate pool to these so the muted
     *  channel-surf teaser never stalls on a 0:00 ffmpeg cold-start. chino-api
     *  proxies this to chino-stream (router.go GET /v1/play/packaged-ids). */
    suspend fun packagedIds(): PackagedIdsResponse =
        http.get("v1/play/packaged-ids").body()

    /** Fire-and-forget warm of the next Zap card's transcode pipeline. chino-
     *  stream returns 202 immediately and warms window 0 on its warm-only
     *  ffmpeg pool. Mirrors chino-web's ZapSection prewarm POST; best-effort —
     *  a 404 (older chino-stream without the endpoint) is swallowed by the
     *  caller. caps + q must match the card's actual play URL so the warm
     *  primes the right rung. */
    suspend fun prewarm(id: String, caps: String? = null, quality: String? = null, seekSec: Int? = null) {
        http.post("v1/items/$id/play/prewarm") {
            caps?.let { parameter("caps", it) }
            quality?.let { parameter("q", it) }
            // Seek hint so chino-stream warms the segment the player will
            // actually start on (Zap seeks to a random mid-scene point), not
            // just segment 0.
            seekSec?.takeIf { it > 0 }?.let { parameter("t", it.toString()) }
        }
    }

    /** GET /v1/me: who the account is, what it may do, and whether it has a
     *  code - asked as [bearer], an account's own, where given; else as the
     *  account signed in. */
    suspend fun me(bearer: String? = null): Me = http.get("v1/me") { bearer?.let { asAccount(it) } }.body()

    /** POST /v1/me/lock/check: whether [code] is the code of the account
     *  [bearer] is - the one being chosen, never the one signed in - counted
     *  as a try from [device] (the app's installation id). The code goes in
     *  the body alone ([lockAnswer]). */
    suspend fun checkLock(bearer: String, code: String, device: String): LockAnswer = lockAnswer {
        http.post("v1/me/lock/check") {
            contentType(ContentType.Application.Json)
            setBody(kotlinx.serialization.json.buildJsonObject {
                put("code", kotlinx.serialization.json.JsonPrimitive(code))
                put("device", kotlinx.serialization.json.JsonPrimitive(device))
            })
            asAccount(bearer)
        }
    }

    /** PUT /v1/me/lock: sets [code] as the code of the account [bearer] is,
     *  or removes it where [code] is null; [current], the code set now, where
     *  one is set (a sign-in at most 5 minutes old stands in for it). `code`
     *  is always named, null too: a body without it changes nothing. */
    suspend fun changeLock(bearer: String, code: String?, current: String?, device: String): LockAnswer = lockAnswer {
        http.put("v1/me/lock") {
            contentType(ContentType.Application.Json)
            setBody(kotlinx.serialization.json.buildJsonObject {
                put("code", code?.let { kotlinx.serialization.json.JsonPrimitive(it) } ?: kotlinx.serialization.json.JsonNull)
                current?.let { put("current", kotlinx.serialization.json.JsonPrimitive(it)) }
                put("device", kotlinx.serialization.json.JsonPrimitive(device))
            })
            asAccount(bearer)
        }
    }

    /** GET /v1/me/settings: what the account keeps on the server, the same
     *  on every device it signs in on (change 16.C25 of the specification),
     *  read with [bearer] - the account's own, so the answer is that
     *  account's whoever is signed in by then. */
    suspend fun accountSettings(bearer: String): AccountSettingsResponse =
        http.get("v1/me/settings") { asAccount(bearer) }.body()

    /** PATCH /v1/me/settings: sets the fields [change] names for the account
     *  [bearer] is, and answers the settings as kept. A refusal (400 with a
     *  code) changes nothing and is an [ApiStatusException] like any other;
     *  the app reads it by its status, never by its code. */
    suspend fun changeAccountSettings(change: AccountSettingsChange, bearer: String): AccountSettingsResponse =
        http.patch("v1/me/settings") {
            contentType(ContentType.Application.Json)
            setBody(change)
            asAccount(bearer)
        }.body()

    /** GET /v1/me/settings as it came, with [bearer]: the playback settings
     *  are read from it field by field, so that a field a server doesn't
     *  name is told from one nobody chose (null). */
    suspend fun playbackSettings(bearer: String): JsonObject =
        http.get("v1/me/settings") { asAccount(bearer) }.body()

    /** PATCH /v1/me/settings with [change], the fields it names alone. */
    suspend fun changePlaybackSettings(change: JsonObject, bearer: String): JsonObject =
        http.patch("v1/me/settings") {
            contentType(ContentType.Application.Json)
            setBody(change)
            asAccount(bearer)
        }.body()

    /** DELETE /v1/me: deletes the signed-in person's data and their account
     *  — the app stores ask every app that makes accounts to offer it. The
     *  bearer rides in the Authorization header, as on every call (chino-api
     *  refuses one in the URL). Returns the status of a 2xx answer (200:
     *  deleted); any other throws [ApiStatusException], its
     *  [ApiStatusException.personMessage] what chino-api wrote for the
     *  person. [cloud.nalet.chino.mobile.data.account.deleteAccount] reads
     *  both.
     *
     *  [bearer] is the account's own token: the deletion goes for that
     *  account, never for the one the client holds a token of, whoever is
     *  signed in by the time it is sent. */
    suspend fun deleteMe(bearer: String): Int =
        http.delete("v1/me") { asAccount(bearer) }.status.value

    /** Mints a 6-hour HMAC-signed token used as `?stream=<token>` on playback
     *  URLs. The OIDC bearer rotates on silent renew; the stream token
     *  doesn't, so the master URL stays stable across renews. */
    suspend fun mintStreamToken(): StreamTokenResponse =
        http.post("v1/me/stream-token").body()

    // ---- Play sessions ------------------------------------------------------
    // What a player opens before it asks for a stream (the specification's "A
    // play session"). [bearer]: the opener's own, where another account is
    // signed in by now.

    /** POST /v1/play/sessions. A server without sessions answers 404. */
    suspend fun openPlaySession(body: OpenPlaySession, bearer: String? = null): OpenedPlaySession =
        http.post("v1/play/sessions") {
            contentType(ContentType.Application.Json)
            setBody(body)
            bearer?.let { asAccount(it) }
        }.body()

    /** POST /v1/play/sessions/{id}/beat; 410 once the session has ended. */
    suspend fun beatPlaySession(id: String, body: PlayBeat, bearer: String? = null) {
        http.post("v1/play/sessions/$id/beat") {
            contentType(ContentType.Application.Json)
            setBody(body)
            bearer?.let { asAccount(it) }
        }
    }

    /** DELETE /v1/play/sessions/{id}: an own one, or another of the same
     *  person. */
    suspend fun endPlaySession(id: String, bearer: String? = null) {
        http.delete("v1/play/sessions/$id") { bearer?.let { asAccount(it) } }
    }

    /** POST /v1/play/sessions/{old}/take: [session], opened to do so, takes
     *  [old] over. The server asks the device that plays it first, so the
     *  answer may take seconds. */
    suspend fun takePlaySession(old: String, session: String, bearer: String? = null): TookPlaySession =
        http.post("v1/play/sessions/$old/take") {
            contentType(ContentType.Application.Json)
            setBody(TakePlaySession(session))
            bearer?.let { asAccount(it) }
        }.body()

    /** Returns `{ position_sec }`, 0 if never watched. */
    suspend fun getProgress(id: String): ProgressResponse =
        http.get("v1/items/$id/progress").body()

    suspend fun continueWatching(): ContinueWatchingResponse =
        http.get("v1/me/continue-watching").body()

    /** Upserts resume position. Called every ~10s + once on player dispose.
     *  [bearer]: the account's own, for a position it played and the phone
     *  sends later - not whoever is signed in by then. */
    suspend fun postProgress(id: String, body: ProgressBody, bearer: String? = null) {
        http.post("v1/items/$id/progress") {
            contentType(ContentType.Application.Json)
            setBody(body)
            bearer?.let { asAccount(it) }
        }
    }

    /** POST /v1/me/available: which of [ids] the account signed in now -
     *  the one [bearer] is, where given - may watch now, in one request: the
     *  phone deletes its downloads of the others. With an answer that leaves
     *  out every id asked, the server says how many titles of the library
     *  the account may watch ([AvailableIds.titles]). Throws for any answer
     *  that is no 2xx, a server without the route among them: no answer
     *  decides nothing. */
    suspend fun available(ids: List<String>, bearer: String? = null): AvailableIds =
        http.post("v1/me/available") {
            contentType(ContentType.Application.Json)
            setBody(AvailableIds(ids))
            bearer?.let { asAccount(it) }
        }.body<AvailableIds>()

    /** Marks the item as fully watched — drives the green "watched" badge on
     *  posters + lets continue-watching substitute the next episode. Mirrors
     *  chino-web's useWatchedToggle POST branch. */
    suspend fun postWatched(id: String, bearer: String? = null, playedMsAgo: Long? = null, watchedOn: String? = null, tz: String? = null) {
        http.post("v1/me/items/$id/watched") {
            bearer?.let { asAccount(it) }
            // A mark by hand given the day it was watched (YYYY-MM-DD, the
            // viewer's): chino-api records it at noon of that day in the
            // zone [tz] names, which it requires with the day.
            if (watchedOn != null) {
                tz?.let { parameter("tz", it) }
                contentType(ContentType.Application.Json)
                setBody(WatchedOnBody(watchedOn))
            }
            // A mark the phone kept while it had no connection: with its age,
            // so the server writes it as finished then (chino-api's
            // played_ms_ago), never over a later watch.
            playedMsAgo?.let {
                contentType(ContentType.Application.Json)
                setBody(WatchedBody(it))
            }
        }
    }

    /** Clears the fully-watched flag (un-watch). Mirrors chino-web's
     *  useWatchedToggle DELETE branch — the detail "watched" toggle and the
     *  per-episode pip both flip back through here. */
    suspend fun deleteWatched(id: String) {
        http.delete("v1/me/items/$id/watched")
    }

    /** Batched playback telemetry — chino-api logs each event for observability. */
    suspend fun postTelemetry(body: TelemetryBatch) {
        http.post("v1/play/events") {
            contentType(ContentType.Application.Json)
            setBody(body)
        }
    }

    suspend fun getWatchlist(): UserFlagList = http.get("v1/me/watchlist").body()

    // The writes a press makes (the watchlist flag, likes, the lists and
    // what they hold) take [bearer], the token of the account the press was
    // made for (data/UserFlagsRepository, data/WatchlistsRepository): sent
    // for that account, never for whoever is signed in by then. Null: as the
    // account signed in now.
    suspend fun addToWatchlist(id: String, bearer: String? = null) {
        http.put("v1/me/watchlist/$id") { bearer?.let { asAccount(it) } }
    }

    suspend fun removeFromWatchlist(id: String, bearer: String? = null) {
        http.delete("v1/me/watchlist/$id") { bearer?.let { asAccount(it) } }
    }

    // ---- Multiple named watchlists ----------------------------------------
    // The default list ("Watchlist", isDefault=true) is created lazily by the
    // server on first access and always sorts FIRST in the lists response. The
    // getWatchlist()/addToWatchlist()/removeFromWatchlist() calls above are the
    // back-compat default-list routes (unchanged); the calls below drive the
    // lists-aware surface + the add-to-list picker. Mirrors the frozen contract
    // shared with chino-web/chino-androidtv field-for-field.

    /** Default list first, then the rest by createdAt asc. */
    suspend fun listWatchlists(): WatchlistsResponse = http.get("v1/me/watchlists").body()

    /** 201 + the created list. Server validates: trim, 1..60 chars, max 50
     *  lists/user (409 "too many lists"), case-insensitive duplicate name
     *  (409 "name exists"), empty (400). A refusal is an [ApiStatusException]
     *  with that reason ([watchlistRefusal]); the dialog stays open. */
    suspend fun createWatchlist(name: String, bearer: String? = null): Watchlist =
        http.post("v1/me/watchlists") {
            contentType(ContentType.Application.Json)
            setBody(WatchlistNameBody(name))
            bearer?.let { asAccount(it) }
        }.body()

    /** Rename; same validation as create. Renaming the default keeps
     *  isDefault=true. 404 when not the caller's list. */
    suspend fun renameWatchlist(listId: String, name: String, bearer: String? = null): Watchlist =
        http.patch("v1/me/watchlists/$listId") {
            contentType(ContentType.Application.Json)
            setBody(WatchlistNameBody(name))
            bearer?.let { asAccount(it) }
        }.body()

    /** Cascades its items. Deleting the default list -> 409 "cannot delete
     *  default"; 404 when not the caller's. */
    suspend fun deleteWatchlist(listId: String, bearer: String? = null) {
        http.delete("v1/me/watchlists/$listId") { bearer?.let { asAccount(it) } }
    }

    /** A single list's header + its item ids (newest-added first). */
    suspend fun getWatchlist(listId: String): WatchlistDetail =
        http.get("v1/me/watchlists/$listId").body()

    /** GET /v1/me/watchlists/{listId}?kind=: the list's titles of one
     *  [kind], in the list's order - `movie` its movies, `series` everything
     *  else it holds: its shows, its episodes, any other kind (section 8.8.1
     *  of the specification). Only where /api/config says
     *  `features.watchlist_kinds`; asked with [bearer], the account's own,
     *  for the account the list is split for. */
    suspend fun getWatchlistOfKind(listId: String, kind: String, bearer: String): WatchlistDetail =
        http.get("v1/me/watchlists/$listId") {
            parameter("kind", kind)
            asAccount(bearer)
        }.body()

    /** Idempotent add. 404 when the list isn't the caller's. */
    suspend fun addItemToList(listId: String, itemId: String, bearer: String? = null) {
        http.put("v1/me/watchlists/$listId/items/$itemId") { bearer?.let { asAccount(it) } }
    }

    /** Idempotent remove. */
    suspend fun removeItemFromList(listId: String, itemId: String, bearer: String? = null) {
        http.delete("v1/me/watchlists/$listId/items/$itemId") { bearer?.let { asAccount(it) } }
    }

    /** Which of the caller's lists each requested item belongs to. Powers the
     *  add-to-list picker checkmarks + the "saved" badge on cards. Items in no
     *  list may be omitted from the map (or map to []). */
    suspend fun getMemberships(ids: List<String>): MembershipsResponse {
        if (ids.isEmpty()) return MembershipsResponse()
        return http.get("v1/me/watchlists/memberships") {
            parameter("ids", ids.joinToString(","))
        }.body()
    }

    suspend fun getLikes(): UserFlagList = http.get("v1/me/likes").body()
    suspend fun addLike(id: String, bearer: String? = null) { http.put("v1/me/likes/$id") { bearer?.let { asAccount(it) } } }
    suspend fun removeLike(id: String, bearer: String? = null) { http.delete("v1/me/likes/$id") { bearer?.let { asAccount(it) } } }

    suspend fun seriesEpisodes(id: String): SeriesEpisodes =
        http.get("v1/series/$id/episodes").body()

    /** The episode after [after] (or after the caller's latest-watched one,
     *  else the first). `next` is null at the end of the series. */
    suspend fun nextEpisode(id: String, after: String? = null): NextEpisodeResponse =
        http.get("v1/series/$id/next-episode") {
            after?.let { parameter("after", it) }
        }.body()

    /** "More like this" — chino-api proxies katalog's similarity search.
     *  Empty list when chino-api can't find recommendations. */
    suspend fun similar(id: String, limit: Int = 12): ItemsPage =
        http.get("v1/items/$id/similar") {
            parameter("limit", limit)
        }.body()

    suspend fun itemSegments(id: String): SegmentsResponse =
        http.get("v1/items/$id/segments").body()

    suspend fun itemSubtitles(id: String): SubtitlesResponse =
        http.get("v1/items/$id/subtitles").body()

    /** The subtitle languages the server is set up for (BCP 47 tags, in its
     *  setting's order; empty where none is set) - the subtitles menu's top
     *  level after the viewer's own. A server from before the route answers
     *  404: an [ApiStatusException]. */
    suspend fun subtitleLanguages(): SubtitleLanguagesResponse =
        http.get("v1/subtitles/languages").body()

    /** Pre-playback probe: chino-stream's transcode decision + container/codec
     *  metadata + the ladder of qualities the server can serve. */
    suspend fun playInfo(id: String, caps: String? = null, timeoutMs: Long = PLAY_INFO_TIMEOUT_MS): PlayInfo =
        http.get("v1/items/$id/play/info") {
            caps?.let { parameter("caps", it) }
            // The player's start waits for it: [PLAY_INFO_TIMEOUT_MS] in all,
            // a slow trickle of an answer included, then it starts without
            // it, in Auto (qualityLadder). A download, which starts nothing
            // on the screen, waits longer ([timeoutMs]).
            timeout {
                requestTimeoutMillis = timeoutMs
                socketTimeoutMillis = timeoutMs
            }
        }.body()

    /** Raw WebVTT trickplay (scrub-preview thumbnail) cue file for a
     *  packaged item. chino-api proxies this through chino-stream
     *  (router.go GET /items/{id}/play/trickplay/thumbnails.vtt), which
     *  authenticates via the same `?stream=<token>` the master.m3u8 uses.
     *  Returns the body verbatim (no JSON decode) so [parseTrickplayVtt]
     *  can run on it; the caller swallows a 404 (non-packaged items have
     *  no sprites) and degrades to time-only scrubbing. The sprite JPGs
     *  the cues reference live at the sibling
     *  `…/play/trickplay/{sprite}?stream=<token>` path, loaded by Coil. */
    suspend fun trickplayVtt(id: String, streamToken: String): String =
        http.get("v1/items/$id/play/trickplay/thumbnails.vtt") {
            parameter("stream", streamToken)
        }.bodyAsText()

    /** An HLS master as this device is served it, verbatim: an extra's, at
     *  [url] — its play_path with the stream token and the caps
     *  ([cloud.nalet.chino.mobile.ui.player.extraMasterUrl]), the URL the
     *  player loads. chino-api has no /play/info for an extra, so the player
     *  reads its rungs and tracks off this ([cloud.nalet.chino.mobile.ui.player.extraPlayInfo]). */
    suspend fun hlsMaster(url: String): String = http.get(url).bodyAsText()

    // ---- What addons add ----------------------------------------------------
    // Two seams an addon plugs into with its own words: slot rows (buttons a
    // client draws in a named place) and notices (what an addon told the
    // signed-in person). chino-api reads both from portal-api with the
    // viewer's bearer, best effort, and keeps nothing; the app reads what it
    // is given field by field (data/slots, data/notices).

    /** GET /v1/extensions?slot=: the rows addons contribute to [slot], as
     *  chino-api serves them — an array, empty when none does or portal-api
     *  does not answer. Raw JSON: [cloud.nalet.chino.mobile.data.slots.slotButtons]
     *  reads each row on its own, so one it cannot use costs only itself. */
    suspend fun extensions(slot: String): JsonElement =
        http.get("v1/extensions") { parameter("slot", slot) }.body()

    /** POSTs a slot action to [href], which
     *  [cloud.nalet.chino.mobile.data.slots.slotActionUrl] checked: the
     *  portal's app proxy on this server. With the bearer, as every call, and
     *  no body. The client follows no redirect of a POST, so the bearer goes
     *  nowhere the check did not see; anything but a 2xx throws. */
    suspend fun sendSlotAction(href: String) {
        http.post(href)
    }

    /** GET /v1/notices: `{notices, unread, available}`, a 200 whether or not
     *  portal-api answered — [cloud.nalet.chino.mobile.data.notices.noticesAnswer]
     *  reads it. What a person was told is theirs: the list is that of the
     *  account the call is made for. */
    suspend fun notices(): JsonElement = http.get("v1/notices").body()

    /** POST /v1/notices/{id}/read: one of the person's notices, read. */
    suspend fun readNotice(id: String) {
        http.post("v1/notices/${noticeSegment(id)}/read")
    }

    /** POST /v1/notices/read-all: every notice of the person, read. */
    suspend fun readAllNotices() {
        http.post("v1/notices/read-all")
    }

    /** DELETE /v1/notices/{id}: one of the person's notices, deleted. */
    suspend fun deleteNotice(id: String) {
        http.delete("v1/notices/${noticeSegment(id)}")
    }

    /** Files a bug report — chino-api opens (or dedup-appends to) a
     *  ticket on the connected server's issue system and answers 201 (new) / 200 (duplicate, comment
     *  appended). Multipart: "report" JSON part + optional "screenshot"
     *  image part (server rejects > 3 MB). Non-2xx surfaces as
     *  [ApiStatusException] so BugReporter can swallow auto-report
     *  failures silently while the manual dialog maps 429/503 onto
     *  plain-language errors. */
    suspend fun submitFeedback(
        report: FeedbackReport,
        screenshot: ByteArray? = null,
        screenshotMime: String = "image/jpeg",
    ): FeedbackResponse =
        http.post("v1/feedback") {
            setBody(
                MultiPartFormDataContent(
                    formData {
                        append(
                            "report",
                            feedbackJson.encodeToString(FeedbackReport.serializer(), report),
                            Headers.build {
                                append(HttpHeaders.ContentType, ContentType.Application.Json.toString())
                            },
                        )
                        if (screenshot != null) {
                            val ext = if (screenshotMime == "image/png") "png" else "jpg"
                            append(
                                "screenshot",
                                screenshot,
                                Headers.build {
                                    append(HttpHeaders.ContentType, screenshotMime)
                                    append(HttpHeaders.ContentDisposition, "filename=\"screenshot.$ext\"")
                                },
                            )
                        }
                    },
                ),
            )
        }.body()
}

/** Serializes the feedback "report" part by hand (it's a multipart part, not
 *  a request body, so ContentNegotiation doesn't apply). explicitNulls=false
 *  omits the optional title/fingerprint instead of sending JSON nulls. */
private val feedbackJson = Json { explicitNulls = false }

/** A notice's id as a path segment: letters, digits and dashes, as chino-api
 *  takes them (portal-api's are UUIDs). Anything else — which could read as
 *  more than one segment — is not sent at all. */
private fun noticeSegment(id: String): String {
    require(NOTICE_ID.matches(id)) { "not a notice id" }
    return id
}

private val NOTICE_ID = Regex("^[A-Za-z0-9-]{1,64}$")

@Serializable
data class Episode(
    override val id: String,
    val title: String,
    @SerialName("season_number") val seasonNumber: Int? = null,
    @SerialName("episode_number") override val episodeNumber: Int? = null,
    @SerialName("parent_id") val parentId: String? = null,
    // RFC3339; non-null when the current user has watched this episode
    // end-to-end. Drives the green watched-pip in EpisodesList.
    @SerialName("watched_at") val watchedAt: String? = null,
    // katalog emits the synopsis as `description` (matching the main Item
    // model); a bare `overview` here never bound and left every episode
    // blank. duration_ms feeds the right-aligned runtime, same as web.
    @SerialName("description") val overview: String? = null,
    @SerialName("duration_ms") val durationMs: Long? = null,
    val year: Int? = null,
    // One file that holds several episodes ([FileMember]): chino-api's names.
    @SerialName("coveredBy") override val coveredBy: String? = null,
    override val covers: List<String> = emptyList(),
    @SerialName("episodeEnd") override val episodeEnd: Int? = null,
    /** On a holder: how long its file is, as measured — the length of the
     *  one thing that plays, not of any one episode it holds. */
    @SerialName("file_duration_ms") val fileDurationMs: Long? = null,
    /** The account's word that the episode is the wrong one. */
    val wrong: WrongState = WrongState.Unsaid,
) : FileMember

@Serializable
data class Season(
    val season: Int,
    val episodes: List<Episode> = emptyList(),
)

@Serializable
data class SeriesEpisodes(
    val seasons: List<Season> = emptyList(),
)

/** GET /v1/series/{id}/next-episode: `{ next, anchor }`, or `{ next: null,
 *  reason: "end_of_series" }`. The episode is a full catalogue item under
 *  `next`, not spread over the top level. */
@Serializable
data class NextEpisodeResponse(
    val next: Item? = null,
    /** The episode `next` follows, when there was one to follow. */
    val anchor: String? = null,
    /** Why there is no `next` ("end_of_series"). */
    val reason: String? = null,
)

@Serializable
data class Segment(
    val kind: String,
    @SerialName("start_ms") val startMs: Long,
    @SerialName("end_ms") val endMs: Long,
    val label: String? = null,
)

@Serializable
data class SegmentsResponse(
    val segments: List<Segment> = emptyList(),
)

@Serializable
data class SidecarSubtitle(
    val id: String,
    // chino-api omits an empty label (`label,omitempty`). Required here, one
    // unlabelled file failed the whole /subtitles response, and the player
    // then mounted none of the item's sidecar subtitles.
    val label: String? = null,
    val lang: String,
    val url: String,
    val default: Boolean? = null,
    // `format` selects the renderer. `webvtt`/`srt` flow through the
    // native text-track pipeline; `pgs`/`vobsub`/`dvb` bind a Media3
    // image-subtitle decoder (on Android a .sup file's SupParser for
    // `pgs`; Media3 has none for `vobsub`). Optional for
    // backward compatibility with older manager-api builds that
    // didn't emit the field — those rows are assumed webvtt.
    val format: String? = null,
    /** A forced track: the lines a film shows in another language than its
     *  audio's (katalog's isforced, passed on by chino-api; an older server
     *  leaves it out, and only a label that says so tells then). */
    val forced: Boolean = false,
)

@Serializable
data class SubtitlesResponse(
    val subtitles: List<SidecarSubtitle> = emptyList(),
)

/** POST /me/items/{id}/watched's body, for a mark sent late: its age. */
@Serializable
data class WatchedBody(@SerialName("played_ms_ago") val playedMsAgo: Long)

/** POST /me/items/{id}/watched's body for a mark by hand given its day. */
@Serializable
data class WatchedOnBody(@SerialName("watched_on") val watchedOn: String)

/** GET /subtitles/languages: the server's subtitle languages. */
@Serializable
data class SubtitleLanguagesResponse(
    val languages: List<String> = emptyList(),
)

@Serializable
data class QualityRung(
    /** "high" / "medium" / "low" — matches chino-stream's ?q= parameter. */
    val name: String,
    val label: String,
)

/** One rendition of a packaged title's ladder, as /play/info lists it under
 *  `rungs`: its id is the `?q=` that asks for it alone (`q=auto` leaves the
 *  pick to the player). Every field but the id is optional. */
@Serializable
data class PlaybackRung(
    val id: String,
    val height: Int? = null,
    val codec: String? = null,
    val bitrate: Long? = null,
    val label: String? = null,
)

/** Per-stream metadata for embedded audio/subtitle tracks. Shape mirrors
 *  chino-stream/internal/play/ffprobe.go `TrackInfo`. */
@Serializable
data class TrackInfo(
    // Nullable: a packaged title's subtitle_tracks rows (its manifest's) carry
    // no stream index — such a track cannot be addressed by
    // /play/subtitles/{index}.vtt, and a missing required field would abort
    // the whole PlayInfo deserialization.
    val index: Int? = null,
    val codec: String? = null,
    val language: String? = null,
    val title: String? = null,
    /** What the track is called: its rendition's NAME in the master, which
     *  chino-stream gives every track it lists, unique in its group. */
    val name: String? = null,
    val default: Boolean = false,
    val forced: Boolean = false,
    /** An audio track in the title's original language (change 12.C10). */
    val original: Boolean = false,
    val channels: Int? = null,
    /** The audio group the track is in (its GROUP-ID), for a client served
     *  the 5.1 companions next to the stereo tracks (`eac3` in its caps): the
     *  master's one group, listed in its order. */
    val group: String? = null,
    /** The folder of the track's playlist beside the master ("a1"), by which
     *  every player of the title knows it. */
    val rendition: String? = null,
    /** For a native player (`native` in its caps): the 5.1 companion that
     *  plays this track where the player picks the 5.1 group; null where
     *  none does. The player lists the track once, whichever group plays. */
    val surround: SurroundRendition? = null,
)

/** The rendition of a native player's 5.1 group that plays a track: that
 *  group, its rendition ("a1"), codec ("ec-3") and channels. */
@Serializable
data class SurroundRendition(
    val group: String? = null,
    val rendition: String? = null,
    val codec: String? = null,
    val channels: Int? = null,
)

@Serializable
data class PlayInfo(
    val filename: String? = null,
    val container: String? = null,
    @SerialName("video_codec") val videoCodec: String? = null,
    @SerialName("audio_codec") val audioCodec: String? = null,
    val width: Int? = null,
    val height: Int? = null,
    /** ffprobe-derived authoritative duration. */
    @SerialName("duration_ms") val durationMs: Long? = null,
    /** "passthrough" / "remux" / "transcode" / "packaged". */
    val mode: String? = null,
    val reason: String? = null,
    /** "libx264" / "h264_nvenc" when mode=transcode; null otherwise. */
    val encoder: String? = null,
    val qualities: List<QualityRung> = emptyList(),
    @SerialName("default_quality") val defaultQuality: String? = null,
    /** A packaged title's renditions, when the server lists them; empty for
     *  the on-the-fly ladder ([qualities]) and for servers that do not. */
    val rungs: List<PlaybackRung> = emptyList(),
    /** Embedded audio tracks (drives the language chip in the player
     *  chrome). chino-api emits as `audio_tracks`. */
    @SerialName("audio_tracks") val audioTracks: List<TrackInfo> = emptyList(),
    /** Embedded subtitle tracks (drives the captions menu). */
    @SerialName("subtitle_tracks") val subtitleTracks: List<TrackInfo> = emptyList(),
    /** The part of the frame the title's picture takes, where the frame
     *  keeps black bars around it; null where the server doesn't know it or
     *  it is the whole frame. Kept with a download (title.json), so the
     *  picture fits the same without the server. */
    @Serializable(with = LenientPictureArea::class)
    val pictureArea: PictureArea? = null,
)

/**
 * The part of a title's coded frame its picture takes - /play/info's
 * `pictureArea`: its left and top edges, width and height as fractions (0-1)
 * of the frame, so the same for every rendition. Outside it, over the whole
 * title, there is only black: bars the file keeps around its picture, as a
 * 2.39:1 film in a 16:9 frame has above and below it. The player fits it to
 * the screen, not the frame ([cloud.nalet.chino.mobile.ui.player.PictureFit]).
 */
@Serializable
data class PictureArea(
    val left: Float,
    val top: Float,
    val width: Float,
    val height: Float,
)

/**
 * [PlayInfo.pictureArea] read so that it never costs the play info: one
 * that is not an object of four numbers - a string, a part missing - is no
 * picture area, and the rest of the answer reads as before. Written as it is.
 */
internal object LenientPictureArea : KSerializer<PictureArea?> {
    private val plain = PictureArea.serializer()

    @OptIn(ExperimentalSerializationApi::class)
    override val descriptor: SerialDescriptor = plain.descriptor.nullable

    @OptIn(ExperimentalSerializationApi::class)
    override fun serialize(encoder: Encoder, value: PictureArea?) {
        if (value == null) encoder.encodeNull() else encoder.encodeSerializableValue(plain, value)
    }

    override fun deserialize(decoder: Decoder): PictureArea? {
        val json = decoder as? JsonDecoder ?: return decoder.decodeSerializableValue(plain)
        val area = json.decodeJsonElement() as? JsonObject ?: return null
        fun number(name: String): Float? = (area[name] as? JsonPrimitive)?.takeIf { !it.isString }?.floatOrNull
        return PictureArea(
            left = number("left") ?: return null,
            top = number("top") ?: return null,
            width = number("width") ?: return null,
            height = number("height") ?: return null,
        )
    }
}

/** One row of the People (cast & crew) search results, from /v1/people and
 *  /v1/search alike. `credits` is the number of titles this person is
 *  credited on — rendered as "· N titles" (chino-api leaves it out when 0).
 *  Mirrors chino-web's PersonSummary field-for-field. */
@Serializable
data class Person(
    val id: String,
    val name: String,
    val credits: Int = 0,
    /** The catalog holds a portrait of them, at [profileUrl]. */
    @SerialName("has_profile") val hasProfile: Boolean = false,
    /** chino-api's portrait proxy, "/api/v1/people/{id}/profile" — set only
     *  with [hasProfile]; loads like a poster ([artworkUrl]). */
    @SerialName("profile_url") val profileUrl: String? = null,
    /** On /v1/search only: how the name matched the query — exact, prefix,
     *  words, alternative (another name they are known by) or similar.
     *  Nothing shows it. */
    val match: String? = null,
)

@Serializable
data class PeopleResponse(
    val people: List<Person> = emptyList(),
    val total: Int = 0,
)

/** GET /v1/search: [items] in the order to show them, best first — films and
 *  series ranked together, each as the lists send it, with [Item.match] — and
 *  [people] ranked apart, as /v1/people sends them, with [Person.match]. */
@Serializable
data class SearchResponse(
    val items: List<Item> = emptyList(),
    val people: List<Person> = emptyList(),
)

/**
 * GET /v1/people/{id}: a person, what the catalog knows about them (every
 * optional field is omitted when unknown) and their filmography — one card
 * per title, newest first, each with the person's [Item.roles] on it.
 * Mirrors chino-web's PersonDetail and chino-api's katalog.PersonDetail.
 */
@Serializable
data class PersonDetail(
    val id: String,
    val name: String,
    @SerialName("has_profile") val hasProfile: Boolean = false,
    @SerialName("profile_url") val profileUrl: String? = null,
    @SerialName("sort_name") val sortName: String? = null,
    @SerialName("also_known_as") val alsoKnownAs: List<String> = emptyList(),
    /** YYYY-MM-DD ([parseCatalogDate]). */
    @SerialName("birth_date") val birthDate: String? = null,
    @SerialName("death_date") val deathDate: String? = null,
    val birthplace: String? = null,
    /** "Acting", "Directing", … as the catalog names it. */
    @SerialName("known_for_department") val knownForDepartment: String? = null,
    /** One text, in [biographyLang]: the first of the request's
     *  Accept-Language the catalog has it in, else English, else any. */
    val biography: String? = null,
    /** A primary language subtag ("en"). */
    @SerialName("biography_lang") val biographyLang: String? = null,
    @SerialName("tmdb_person_id") val tmdbPersonId: String? = null,
    @SerialName("imdb_id") val imdbId: String? = null,
    val items: List<Item> = emptyList(),
)

@Serializable
data class UserFlagList(val items: List<String> = emptyList())

/** A named watchlist header. The default list is named "Watchlist" with
 *  isDefault=true and always exists (created lazily server-side). */
@Serializable
data class Watchlist(
    val id: String,
    val name: String,
    val itemCount: Int = 0,
    val isDefault: Boolean = false,
    val createdAt: String? = null,
)

@Serializable
data class WatchlistsResponse(val lists: List<Watchlist> = emptyList())

/** GET /me/watchlists/{listId}: the list header + its item ids (newest-added
 *  first). itemCount isn't echoed here — the caller derives it from items. */
@Serializable
data class WatchlistDetail(
    val id: String,
    val name: String,
    val isDefault: Boolean = false,
    val items: List<String> = emptyList(),
)

@Serializable
private data class WatchlistNameBody(val name: String)

/** GET and PATCH /v1/me/settings: what the account keeps. */
@Serializable
data class AccountSettingsResponse(
    /** Every list shows its movies and its shows apart; false while nothing
     *  is set. */
    @SerialName("watchlist_by_kind") val watchlistByKind: Boolean = false,
    /** The ids of the rows of home the account switched off (change 16.C28);
     *  empty while none is. */
    @SerialName("home_rows_hidden") val homeRowsHidden: List<String> = emptyList(),
)

/** The rows of home a device changed, and no others (change 16.C28): the
 *  ids switched off ([add]) and the ids switched on again ([remove]); both
 *  always written out. */
@Serializable
data class HomeRowsChange(val add: List<String>, val remove: List<String>)

/** PATCH /v1/me/settings's body: the fields a switch sets - only those that
 *  are not null are written out. */
@Serializable
data class AccountSettingsChange(
    @SerialName("watchlist_by_kind") val watchlistByKind: Boolean? = null,
    @SerialName("home_rows_hidden") val homeRowsHidden: HomeRowsChange? = null,
)

/** GET /me/watchlists/memberships: itemId -> [listId, ...] for the caller's
 *  lists only. Items in no list may be omitted. */
@Serializable
data class MembershipsResponse(
    val memberships: Map<String, List<String>> = emptyMap(),
)

@Serializable
data class PackagedIdsResponse(val ids: List<String> = emptyList())

@Serializable
data class GenresResponse(val genres: List<String> = emptyList())

/** How long the player's start waits for /play/info, all of it: chino-stream
 *  held a title's for 21 s on the demo while its storage stalled. */
const val PLAY_INFO_TIMEOUT_MS = 8_000L

@Serializable
data class StreamTokenResponse(
    @SerialName("stream_token") val token: String,
    @SerialName("expires_at") val expiresAt: String? = null,
)

@Serializable
data class ProgressResponse(
    @SerialName("position_sec") val positionSec: Int = 0,
    /** The viewer finished the title (chino-api's rule: its last 5 % or 2
     *  minutes): no resume point, position_sec 0. An older chino-api leaves
     *  it out. */
    val finished: Boolean = false,
)

@Serializable
data class ProgressBody(
    @SerialName("position_sec") val positionSec: Int,
    @SerialName("duration_sec") val durationSec: Int,
    /** Taking the title off Continue Watching: saved at its end, but not
     *  marked watched - chino-api marks a title saved there watched
     *  otherwise. Sent only when true (ChinoJson leaves defaults out). */
    val dismiss: Boolean = false,
    /** A position the phone kept while it had no connection: how long ago
     *  it was played, as the phone sends it. chino-api writes it only over
     *  an older one. Left out for a position played now. */
    @SerialName("played_ms_ago") val playedMsAgo: Long? = null,
    /** The play session it was played in: the server writes no place of one
     *  another device took over (410, moved). */
    val session: String? = null,
)

/** POST /v1/me/available's body and answer: `{"ids": [...]}`; an answer
 *  that leaves out every id asked also says how many titles of the library
 *  the account may watch, `"titles"` - null where the server does not say
 *  (one from before it). Never sent in a body. */
@Serializable
data class AvailableIds(
    val ids: List<String> = emptyList(),
    val titles: Int? = null,
)

/** This request with [bearer] - an account's own - whoever it is made for:
 *  the client leaves it be, and a 401 for it is the answer, no renewal. */
internal fun io.ktor.client.request.HttpRequestBuilder.asAccount(bearer: String) {
    attributes.put(AccountBearer, bearer)
    headers[io.ktor.http.HttpHeaders.Authorization] = "Bearer $bearer"
}

@Serializable
data class TelemetryEvent(
    val ts: Long,
    val kind: String,
    val itemId: String? = null,
    val payload: Map<String, String> = emptyMap(),
)

@Serializable
data class TelemetryBatch(
    val sessionId: String,
    val events: List<TelemetryEvent>,
)

@Serializable
data class ContinueWatchingItem(
    val id: String,
    val title: String,
    @SerialName("position_sec") val positionSec: Int = 0,
    @SerialName("duration_sec") val durationSec: Int = 0,
    /** True when chino-api substituted the next episode after one finished. */
    @SerialName("up_next") val upNext: Boolean = false,
    @SerialName("series_title") val seriesTitle: String? = null,
    @SerialName("season_number") val seasonNumber: Int? = null,
    @SerialName("episode_number") val episodeNumber: Int? = null,
    /** The last episode number of a file that holds several: the card is
     *  the file's, under its first episode (S03E18–21). */
    @SerialName("episodeEnd") val episodeEnd: Int? = null,
    val type: String? = null,
    /** The series an episode belongs to: what Play on a series finds its
     *  episode by (episodeToPlay). */
    @SerialName("parent_id") val parentId: String? = null,
    // The CW feed embeds the full catalogue item, so year/rating are
    // already on the wire; parsed for the movie meta line ("year • rating")
    // to match chino-web's CW cards.
    val year: Int? = null,
    val rating: Double? = null,
    // RFC3339; non-null once the user has finished this item end-to-end.
    // The CW feed only returns in-progress rows so this is normally null,
    // but it's stamped on the payload (matching chino-web's
    // ContinueWatchingEntry) so the model stays field-for-field with the
    // catalogue Item / Episode shapes.
    @SerialName("watched_at") val watchedAt: String? = null,
)

@Serializable
data class ContinueWatchingResponse(
    val items: List<ContinueWatchingItem> = emptyList(),
)

/** The "report" JSON part of POST /v1/feedback. Shape matches the contract
 *  shared with chino-web/chino-androidtv field-for-field: source is
 *  "mobile" here, kind is "manual" | "error" | "crash" | "player",
 *  fingerprint is the lowercase sha-256 of the normalized error signature
 *  (omitted for manual reports), context is a flat string map. */
@Serializable
data class FeedbackReport(
    val source: String,
    val kind: String,
    val title: String? = null,
    val description: String,
    val fingerprint: String? = null,
    val context: Map<String, String> = emptyMap(),
)

@Serializable
data class FeedbackResponse(
    /** Server-side bug ticket id. */
    val id: Long,
    /** The ticket's page, when the server names it: absent or empty when its
     *  tracker is not to be named to the app. Read it through [link]. */
    val url: String? = null,
    /** True when the server deduplicated onto an existing ticket (HTTP 200)
     *  instead of opening a new one (HTTP 201). */
    val duplicate: Boolean = false,
) {
    /** The ticket's page to show, or null: none where [url] is absent or blank. */
    val link: String? get() = url?.takeIf { it.isNotBlank() }
}
