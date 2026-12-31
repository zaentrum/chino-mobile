package cloud.nalet.chino.mobile.ui.detail

import cafe.adriel.voyager.core.model.ScreenModel
import cafe.adriel.voyager.core.model.screenModelScope
import cloud.nalet.chino.mobile.data.AppContainer
import cloud.nalet.chino.mobile.timeZoneId
import cloud.nalet.chino.mobile.data.api.ApiStatusException
import cloud.nalet.chino.mobile.data.api.ContinueWatchingItem
import cloud.nalet.chino.mobile.data.api.callsOf
import cloud.nalet.chino.mobile.data.api.LoadFailure
import cloud.nalet.chino.mobile.data.api.loadDetails
import cloud.nalet.chino.mobile.data.api.loadFailure
import cloud.nalet.chino.mobile.data.api.watchlistRefusal
import cloud.nalet.chino.mobile.data.downloads.DownloadStatus
import cloud.nalet.chino.mobile.data.model.Item
import cloud.nalet.chino.mobile.data.model.TitleViewings
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

sealed interface DetailUiState {
    data object Loading : DetailUiState
    data class Ready(
        val item: Item,
        val resumePositionSec: Int,
        val baseUrl: String,
        val streamToken: String,
        /** Series only: seasons + episodes for the "Episodes" accordion.
         *  Empty for movies. */
        val seasons: List<cloud.nalet.chino.mobile.data.api.Season> = emptyList(),
        /** "More like this" — empty when chino-api can't find similars
         *  or the source item is unknown. */
        val similar: List<Item> = emptyList(),
        /** When the detail target was an EPISODE, the page redirects to its
         *  parent SERIES and stamps the episode id here so the episodes
         *  accordion auto-expands that season, scrolls the row into view, and
         *  highlights it. Null for a series/movie opened directly. */
        val focusEpisodeId: String? = null,
        /** Series only: episodeId -> in-progress resume state derived from the
         *  continue-watching feed. Rows absent here have nothing to resume. */
        val episodeResume: Map<String, EpisodeResume> = emptyMap(),
        /** The page built from what is on the phone, while the server cannot
         *  be reached; null for the server's page. */
        val offline: OfflineDetail? = null,
        /** Series only: what the row's first button plays - "play S01E01",
         *  "resume S01E03" ([seriesPlayTarget]); null for a movie, a series
         *  without episodes, and the page from the phone. */
        val seriesPlay: SeriesPlayTarget? = null,
    ) : DetailUiState {
        /** The play button: what the player will do with [resumePositionSec]. */
        val playAction: PlayAction get() = playAction(resumePositionSec, (item.durationMs ?: 0L) / 1000.0)
    }
    /** It couldn't load, and why: the design system's case ([failure], by
     *  the answer's status) and what separates it ([details]). */
    data class Error(val failure: LoadFailure, val details: String) : DetailUiState
}

/**
 * A title's page from what the phone keeps of it (the downloads), for when
 * the server cannot be reached: its artwork from the phone, where it resumes
 * as played here or as saved when it was downloaded, the episodes on the
 * phone by season. What needs the server - watchlist, lists, the watched
 * toggle, the trailer, the people - is not there.
 */
data class OfflineDetail(
    val posterUrl: String?,
    val backdropUrl: String?,
    /** Each episode's still, from the phone. */
    val stills: Map<String, String?> = emptyMap(),
    /** The titles that wait for their check with the server: they do not
     *  play until it can be reached. The screen fills it as it stands. */
    val waitingForCheck: Set<String> = emptySet(),
)

/** One episode row's in-progress state (from /me/continue-watching): where
 *  the player resumes it ([resumesAt]), not an up-next substitution. */
data class EpisodeResume(val positionSec: Int, val durationSec: Int)

class DetailScreenModel(
    private val container: AppContainer,
    private val itemId: String,
) : ScreenModel {
    private val _state = MutableStateFlow<DetailUiState>(DetailUiState.Loading)
    val state: StateFlow<DetailUiState> = _state.asStateFlow()

    /** The id the page actually renders detail for. Normally the constructor
     *  [itemId]; when [itemId] resolves to an EPISODE the page redirects to its
     *  parent SERIES, so this becomes the series id and drives the action-row
     *  watchlist / watched / list-membership toggles (which are series-level).
     *  Per-episode toggles still target their own episode ids explicitly. */
    private var displayItemId: String = itemId

    /** Optimistic local override for the detail item's own watched flag.
     *  null = follow the server-stamped `item.watchedAt`; non-null = the
     *  user has tapped the toggle this session. Mirrors chino-web's
     *  EpisodeRow `watchedOverride` pattern, lifted up to drive the
     *  Eye/Check toggle in the action row. */
    private val _watchedOverride = MutableStateFlow<Boolean?>(null)
    val watchedOverride: StateFlow<Boolean?> = _watchedOverride.asStateFlow()

    /** Per-episode optimistic overrides keyed by episode id. Seeded empty;
     *  each entry wins over the episode payload's `watched_at`. */
    private val _episodeWatched = MutableStateFlow<Map<String, Boolean>>(emptyMap())
    val episodeWatched: StateFlow<Map<String, Boolean>> = _episodeWatched.asStateFlow()

    /** The viewings of the title the page shows, and of a show's episodes
     *  (6.C27); null until chino-api has said, and where it has no answer. */
    private val _viewings = MutableStateFlow<TitleViewings?>(null)
    val viewings: StateFlow<TitleViewings?> = _viewings.asStateFlow()
    private var viewingsJob: Job? = null

    /** Surfaces a "create list from the add-to-list sheet" failure (duplicate
     *  name / too many lists) to the sheet. null while idle. */
    private val _addToListError = MutableStateFlow<String?>(null)
    val addToListError: StateFlow<String?> = _addToListError.asStateFlow()

    init {
        // Warm UserFlags cache so watchlist + likes toggles render with the
        // right initial state without each Detail visit re-fetching.
        screenModelScope.launch { container.userFlags.warm() }
        // Warm the lists overview + this item's memberships so the add-to-list
        // picker seeds its checkmarks and the watchlist icon reflects
        // "in >=1 list" without the user opening the sheet first.
        screenModelScope.launch { container.watchlists.warmLists() }
        screenModelScope.launch { container.watchlists.warmMemberships(listOf(itemId)) }
        // Whether the server keeps dated viewings, asked where it hasn't said:
        // "mark again" is offered only once it did.
        screenModelScope.launch { container.datedViewings.check() }
        load()
    }

    /** Single-tap default: add the item to the DEFAULT list when it isn't in
     *  it, else remove it. Goes through the back-compat /me/watchlist route
     *  (UserFlagsRepository), keeping Zap + the card badge in sync. Mirrors
     *  chino-web's plain-tap behaviour. */
    fun toggleDefaultWatchlist() {
        val inDefault = displayItemId in container.userFlags.watchlist.value
        container.userFlags.setWatchlist(displayItemId, !inDefault)
    }

    /** Toggles [targetId]'s membership in a specific [listId] from the picker.
     *  The target is the displayed item when the picker was opened from the
     *  action row, or an EPISODE id when opened from an episode row's "+". */
    fun toggleListMembership(targetId: String, listId: String, checked: Boolean) {
        container.watchlists.setMembership(targetId, listId, checked)
    }

    /** Creates a list from the picker's inline field and adds [targetId] to
     *  it. On a server rejection the error is surfaced via [addToListError]. */
    fun createListAndAdd(targetId: String, name: String) {
        screenModelScope.launch {
            runCatching { container.watchlists.create(name) }
                .onSuccess { created ->
                    _addToListError.value = null
                    container.watchlists.setMembership(targetId, created.id, true)
                }
                .onFailure { _addToListError.value = friendlyListError(it) }
        }
    }

    /** Best-effort membership warm for an episode row's add-to-list picker,
     *  so the sheet's checkmarks seed correctly on first open (only the
     *  displayed item's memberships are warmed at load time). */
    fun warmMemberships(id: String) {
        screenModelScope.launch { runCatching { container.watchlists.warmMemberships(listOf(id)) } }
    }

    fun clearAddToListError() { _addToListError.value = null }

    /** chino-api's reason for refusing the list, else a plain retry hint. */
    private fun friendlyListError(t: Throwable): String =
        t.watchlistRefusal() ?: "Couldn't create the list. Try again."

    /** The mark as watched the page is asking the day of (16.C30), until it is
     *  sent or cancelled; null when no question is open. */
    data class MarkAsk(
        val itemId: String,
        /** chino-api refused the day: later than today. The question stays. */
        val refused: Boolean = false,
        /** The mark is on its way. */
        val busy: Boolean = false,
    )

    private val _markAsk = MutableStateFlow<MarkAsk?>(null)
    val markAsk: StateFlow<MarkAsk?> = _markAsk.asStateFlow()

    /** Real watched TOGGLE for the detail item. Mirrors chino-web's
     *  useWatchedToggle: DELETE to un-mark; marking asks the day first where
     *  the server keeps one ([markAsWatched]). Flips the local override
     *  optimistically so the Eye/Check button reflects the tap immediately; a
     *  write that fails is taken back ([writeMark]). */
    fun toggleWatched(currentlyWatched: Boolean) {
        if (!currentlyWatched) {
            markAsWatched(displayItemId)
            return
        }
        val id = displayItemId
        writeMark(id, watched = false, write = { container.chinoApi.deleteWatched(id) }) { result ->
            if (result.isSuccess) marked(id, watched = false)
        }
    }

    /** "mark again" on the marked title: the same question as a first mark. */
    fun markAgain() = askAgain(displayItemId)

    /** "mark again" on a marked episode row. */
    fun markEpisodeAgain(episodeId: String) = askAgain(episodeId)

    /** A server without dated viewings replaces the date of a title marked
     *  again: nothing is asked of it, nor of one that hasn't said. */
    private fun askAgain(id: String) {
        if (container.datedViewings.kept.value == true) _markAsk.value = MarkAsk(id)
    }

    /** Per-episode watched toggle for the series episode list. Same
     *  contract as [toggleWatched]; optimistic per-episode override, taken
     *  back on failure. Mirrors chino-web's EpisodeRow. */
    fun toggleEpisodeWatched(episodeId: String, currentlyWatched: Boolean) {
        if (!currentlyWatched) {
            markAsWatched(episodeId)
            return
        }
        writeMark(episodeId, watched = false, write = { container.chinoApi.deleteWatched(episodeId) }) { result ->
            if (result.isSuccess) loadViewings()
        }
    }

    /** The titles pressed to be marked while the server was being asked. */
    private val deciding = mutableSetOf<String>()

    /** The page is shown again: a server that had no dated viewings may have
     *  been updated since ([cloud.nalet.chino.mobile.data.DatedViewings]). */
    fun shownAgain() {
        screenModelScope.launch { container.datedViewings.check() }
    }

    /**
     * [id] pressed to be marked as watched. A server with dated viewings asks
     * the day (16.C30). One without them would record today whatever day was
     * chosen, so the mark goes at once, with no day. Where the server has said
     * nothing yet, it is waited for a moment
     * ([cloud.nalet.chino.mobile.data.PRESS_WAIT_MS]), then the mark is
     * today's. For the account that pressed.
     */
    private fun markAsWatched(id: String) {
        when (container.datedViewings.kept.value) {
            true -> _markAsk.value = MarkAsk(id)
            false -> markToday(id)
            null -> askThenMark(id)
        }
    }

    private fun markToday(id: String, scope: CoroutineScope = screenModelScope) {
        writeMark(id, watched = true, write = { container.chinoApi.postWatched(id) }, scope = scope) { result ->
            if (result.isSuccess) marked(id, watched = true)
        }
    }

    private fun askThenMark(id: String) {
        if (!deciding.add(id)) return
        val account = container.accountNow()
        // A press is kept though the page is left while the server is asked.
        screenModelScope.launch(start = CoroutineStart.UNDISPATCHED) {
            val kept = withContext(NonCancellable + callsOf(account)) { container.datedViewings.checkForAPress() }
            // The earliest press still waiting is the one the question is for.
            val first = deciding.first() == id
            deciding.remove(id)
            if (container.accountNow() != account) return@launch
            when {
                // No day to ask of a server not known to keep one, and nobody
                // to ask on a page that was left: today.
                kept != true || !isActive -> markToday(id, scope = this)
                // Else this press marks nothing: one question at a time.
                first && _markAsk.value == null -> _markAsk.value = MarkAsk(id)
            }
        }
    }

    /** The answer to the question of [markAsk]: [watchedOn] is the day
     *  (YYYY-MM-DD), null for today - sent as a mark has always been, with no
     *  day. A day chino-api refuses as later than today leaves the question
     *  open, saying so; any other failure rolls the mark back. */
    fun markWatched(watchedOn: String?) {
        val ask = _markAsk.value?.takeIf { !it.busy } ?: return
        val id = ask.itemId
        _markAsk.value = ask.copy(busy = true, refused = false)
        writeMark(
            id,
            watched = true,
            write = { container.chinoApi.postWatched(id, watchedOn = watchedOn, tz = watchedOn?.let { timeZoneId() }) },
        ) { result ->
            val failure = result.exceptionOrNull()
            when {
                failure == null -> {
                    _markAsk.value = null
                    marked(id, watched = true)
                }
                failure is CancellationException -> throw failure
                failure.refusesTheDay() -> _markAsk.value = ask.copy(refused = true)
                else -> _markAsk.value = null
            }
        }
    }

    /**
     * Shows [id] as [watched] at once and sends [write] in its turn
     * ([cloud.nalet.chino.mobile.data.MarkOrder]), for the account signed in
     * as it is pressed; then [answered]. Once no write for [id] is left, it
     * shows what the server has: a write that failed is taken back. A press
     * is sent though the screen is left while it waits; [answered] is not
     * called then. [scope] is the page's, or that of a press that outlived it.
     */
    private fun writeMark(
        id: String,
        watched: Boolean,
        write: suspend () -> Unit,
        scope: CoroutineScope = screenModelScope,
        answered: (Result<Unit>) -> Unit,
    ) {
        val page = _state.value as? DetailUiState.Ready
        val isTitle = id == displayItemId
        val shown = if (isTitle) {
            _watchedOverride.value ?: page?.item?.let { it.watchedAt != null }
        } else {
            _episodeWatched.value[id]
                ?: page?.seasons?.flatMap { it.episodes }?.firstOrNull { it.id == id }?.let { it.watchedAt != null }
        }
        val turn = container.markOrder.take(id, watched, shown, show = if (isTitle) page?.item?.parentId else displayItemId)
        setWatched(id, watched)
        val account = container.accountNow()
        // Started at once, so the turn taken is always run.
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            val result = withContext(NonCancellable + callsOf(account)) { turn.run(write) }
            ensureActive()
            answered(result)
            setWatched(id, turn.settledMark())
        }
    }

    /** "cancel" on the question: nothing is marked. */
    fun cancelMark() {
        if (_markAsk.value?.busy == false) _markAsk.value = null
    }

    /**
     * chino-api has written a mark, or taken one off, for [id]. A show's is
     * its episodes' too (6.C28) where the server keeps dated viewings: their
     * rows take it at once. A server without them marks the show alone, and
     * the rows stay. The page is asked for again, for the checks, where the
     * rows and the first button resume, and the viewings. A refresh already
     * under way may have been answered before the write, so it is dropped.
     */
    private fun marked(id: String, watched: Boolean) {
        loadViewings()
        val shown = _state.value as? DetailUiState.Ready ?: return
        if (id != displayItemId || shown.item.kind != "series") return
        if (container.datedViewings.kept.value == true) {
            // A row with a write on its way keeps its press.
            _episodeWatched.value = _episodeWatched.value + shown.seasons.flatMap { it.episodes }
                .filterNot { container.markOrder.isOut(it.id) }
                .associate { it.id to watched }
        }
        refreshJob?.cancel()
        refreshJob = null
        refresh()
    }

    private fun setWatched(id: String, watched: Boolean) {
        if (id == displayItemId) _watchedOverride.value = watched
        else _episodeWatched.value = _episodeWatched.value + (id to watched)
    }

    private fun Throwable.refusesTheDay(): Boolean =
        this is ApiStatusException && status == 400 && serverMessage == "watched_on_in_future"

    private fun load() {
        screenModelScope.launch {
            val asked = container.markOrder.stamp()
            _state.value = try {
                fetch()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val failure = e.loadFailure(singleThing = true)
                // No answer: the whole app hears the server can't be reached
                // (the downloads waiting for their check say so). For a title
                // on the phone, its page from what is kept of it; the
                // couldn't-load screen only for one that is not.
                if (failure == LoadFailure.NoAnswer) container.serverReach.report(answered = false)
                (if (failure == LoadFailure.NoAnswer) offlinePage() else null)
                    ?: DetailUiState.Error(failure, e.loadDetails())
            }
            // The page from the phone asks the server for nothing.
            val shown = _state.value
            if (shown is DetailUiState.Ready && shown.offline == null) {
                showTakenSince(asked, shown)
                loadViewings()
            }
        }
    }

    /**
     * The page from what is on the phone ([OfflineDetail]) - a film or an
     * episode the account downloaded, or a series some of whose episodes it
     * did (an episode opens its series, as with the server); null for a title
     * that is not on the phone, or not all of it yet.
     */
    private suspend fun offlinePage(): DetailUiState.Ready? {
        val downloads = container.downloads ?: return null
        // Only what plays from the phone: one still on its way is not there.
        val entries = downloads.entries.value.filter {
            it.status is DownloadStatus.Downloaded || it.status is DownloadStatus.CheckNeeded
        }
        val mine = entries.firstOrNull { it.itemId == itemId }
        val seriesId = when {
            mine != null && mine.title.isEpisode -> mine.title.item.parentId
            mine == null -> itemId.takeIf { id -> entries.any { it.title.item.parentId == id } }
            else -> null
        }
        val episodes = seriesId?.let { id -> entries.filter { it.title.isEpisode && it.title.item.parentId == id } }.orEmpty()
        // A series by its name as the download kept it; where none was kept,
        // the episode's own page - never a page without a title.
        val seriesName = episodes.firstNotNullOfOrNull { e -> e.title.seriesTitle?.takeIf { it.isNotBlank() } }
        if (seriesId != null && episodes.isNotEmpty() && seriesName != null) {
            val first = episodes.first().title
            val seasons = episodes
                .groupBy { it.title.item.seasonNumber ?: 0 }
                .entries
                .sortedBy { it.key }
                .map { (season, eps) ->
                    cloud.nalet.chino.mobile.data.api.Season(
                        season = season,
                        episodes = eps.sortedBy { it.title.item.episodeNumber ?: 0 }.map { it.title.asEpisode() },
                    )
                }
            val resume = buildMap {
                for (e in episodes) {
                    val at = container.progressSync.lastPlayedSec(e.itemId) ?: e.claim.savedPositionSec ?: 0
                    val durationSec = ((e.title.info?.durationMs ?: e.title.item.durationMs ?: 0L) / 1000L).toInt()
                    if (resumesAt(at, durationSec.toDouble())) put(e.itemId, EpisodeResume(at, durationSec))
                }
            }
            return DetailUiState.Ready(
                item = Item(id = seriesId, title = seriesName, kind = "series"),
                resumePositionSec = 0,
                baseUrl = container.serverBase,
                streamToken = "",
                seasons = seasons,
                focusEpisodeId = itemId.takeIf { mine != null },
                episodeResume = resume,
                offline = OfflineDetail(
                    posterUrl = downloads.fileUrl(first.itemId, first.poster),
                    backdropUrl = downloads.fileUrl(first.itemId, first.backdrop ?: first.poster),
                    stills = episodes.associate { it.itemId to downloads.fileUrl(it.itemId, it.title.backdrop) },
                ),
            )
        }
        val t = (mine ?: episodes.firstOrNull())?.title ?: return null
        val claim = (mine ?: episodes.firstOrNull())?.claim ?: return null
        return DetailUiState.Ready(
            item = t.item,
            resumePositionSec = container.progressSync.lastPlayedSec(t.itemId) ?: claim.savedPositionSec ?: 0,
            baseUrl = container.serverBase,
            streamToken = "",
            offline = OfflineDetail(
                posterUrl = downloads.fileUrl(t.itemId, t.poster),
                backdropUrl = downloads.fileUrl(t.itemId, t.backdrop ?: t.poster),
            ),
        )
    }

    /** "try again" on the page that couldn't load: loads it again. */
    fun retry() {
        _state.value = DetailUiState.Loading
        load()
    }

    /** The quiet refresh under way; one at a time. */
    private var refreshJob: Job? = null

    /**
     * The page again, quietly — back on it from the player, which may have
     * marked the title or an episode watched or moved where it resumes. The
     * first load's requests, without its spinner: the page stays as it is,
     * expanded seasons and scroll and all, until the answer lands, and as it
     * was when it fails. "More like this" is kept, not asked for again. The
     * watched marks the viewer flipped before the refresh began are the
     * server's now, so its answer shows; one flipped while it runs stays.
     * Nothing before the first load has landed.
     */
    fun refresh() {
        val shown = _state.value as? DetailUiState.Ready ?: return
        if (refreshJob?.isActive == true) return
        val watchedBefore = _watchedOverride.value
        val episodesBefore = _episodeWatched.value
        val asked = container.markOrder.stamp()
        refreshJob = screenModelScope.launch {
            val fresh = try {
                fetch(similar = shown.similar, keptSeasons = shown.seasons)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                return@launch
            }
            _state.value = fresh
            loadViewings()
            // What a write still out goes back to is what was just read.
            val order = container.markOrder
            order.read(fresh.item.id, fresh.item.watchedAt != null, asked)
            if (!order.isOut(displayItemId) && _watchedOverride.value == watchedBefore) _watchedOverride.value = null
            // Where the episodes couldn't be read, the rows kept are the old
            // answer's: the marks made here stay on them.
            if (fresh.seasons !== shown.seasons) {
                fresh.seasons.flatMap { it.episodes }.forEach { order.read(it.id, it.watchedAt != null, asked) }
                _episodeWatched.value = _episodeWatched.value.filter { (id, watched) ->
                    order.isOut(id) || episodesBefore[id] != watched
                }
            }
            showTakenSince(asked, fresh)
        }
    }

    /** A write taken since [page] was asked for is newer than what it says:
     *  its mark shows. A title with a write still out shows that press. */
    private fun showTakenSince(asked: Int, page: DetailUiState.Ready) {
        val order = container.markOrder
        (listOf(page.item.id) + page.seasons.flatMap { it.episodes }.map { it.id })
            .filterNot(order::isOut)
            .forEach { id -> order.takenSince(id, asked)?.let { setWatched(id, it) } }
    }

    /** Asks chino-api for the shown title's viewings, one request for the
     *  page; the answer to an earlier one is dropped. A server without the
     *  route (404) leaves the page without; any other failure leaves what it
     *  shows. */
    private fun loadViewings() {
        viewingsJob?.cancel()
        viewingsJob = screenModelScope.launch {
            try {
                _viewings.value = container.chinoApi.titleViewings(displayItemId, timeZoneId())
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (e is ApiStatusException && e.status == 404) _viewings.value = null
            }
        }
    }

    /** A title, and what it says of the account's "wrong" word on it
     *  ([cloud.nalet.chino.mobile.data.WrongTitles]). */
    private suspend fun readTitle(id: String): Item =
        container.wrongTitles.reading({ item: Item -> listOf(item.id to item.wrong) }) { container.chinoApi.getItem(id) }

    /** A show's seasons, and the same of each episode. */
    private suspend fun readEpisodes(id: String): List<cloud.nalet.chino.mobile.data.api.Season> =
        container.wrongTitles.reading({ seasons: List<cloud.nalet.chino.mobile.data.api.Season> ->
            seasons.flatMap { it.episodes }.map { it.id to it.wrong }
        }) { container.chinoApi.seriesEpisodes(id).seasons }

    /** The page's detail as the server has it now. [similar]: the titles
     *  "More like this" shows already, kept rather than asked for again.
     *  [keptSeasons]: the episodes it shows, kept where they can't be read. */
    private suspend fun fetch(
        similar: List<Item>? = null,
        keptSeasons: List<cloud.nalet.chino.mobile.data.api.Season> = emptyList(),
    ): DetailUiState.Ready = coroutineScope {
        val tokenDef = async { container.streamTokenManager.valid() }
        val requested = readTitle(itemId)
        // Episode redirect: if the target is an episode, render the
        // PARENT SERIES detail instead of a standalone episode page,
        // and remember the requested episode so the accordion
        // expands + scrolls + highlights it. Falls back to showing
        // the episode itself if the parent can't be resolved.
        val isEpisode = requested.kind == "episode" ||
            (requested.kind != "series" && requested.parentId != null)
        val parent = if (isEpisode) {
            requested.parentId?.let { pid ->
                runCatching { readTitle(pid) }.getOrNull()
            }
        } else null
        val focusEpisodeId = if (parent != null) requested.id else null
        val item = parent ?: requested
        // Point the action-row toggles at whatever the page now
        // renders (the series when redirected). Re-warm the flag /
        // membership caches for that id so the icons seed correctly.
        if (item.id != displayItemId) {
            displayItemId = item.id
            launch { runCatching { container.watchlists.warmMemberships(listOf(item.id)) } }
        }
        val progressDef = async {
            runCatching { container.chinoApi.getProgress(item.id).positionSec }.getOrDefault(0)
        }
        val similarDef = async {
            similar ?: runCatching { container.chinoApi.similar(item.id).items }.getOrDefault(emptyList())
        }
        // Per-episode resume state (series only, best-effort):
        // the episodes payload carries no progress fields, but the
        // continue-watching feed stamps position/duration on its
        // in-progress rows — episodes included. Keyed by episode
        // id, so lookups only ever hit this series' own rows.
        val continueDef = async {
            if (item.kind != "series") return@async emptyList<ContinueWatchingItem>()
            runCatching { container.chinoApi.continueWatching().items }.getOrDefault(emptyList())
        }
        val seasons = if (item.kind == "series") {
            runCatching { readEpisodes(item.id) }.getOrDefault(keptSeasons)
        } else emptyList()
        // A row shows "Resume" where the player resumes it
        // (resumesAt): barely started and finished rows have
        // nothing to resume, nor have up-next substitutions
        // (position 0). The feed's duration, else the episode's
        // catalogue runtime — what the row draws its bar against
        // (web parity: a row the feed stamps duration<=0 stays).
        val runtimeSec = seasons.flatMap { it.episodes }
            .associate { it.id to (it.durationMs ?: 0L) / 1000L }
        val continueWatching = continueDef.await()
        val episodeResume = continueWatching
            .filter {
                val durationSec = if (it.durationSec > 0) it.durationSec.toLong() else runtimeSec[it.id] ?: 0L
                !it.upNext && resumesAt(it.positionSec, durationSec.toDouble())
            }
            .associate { it.id to EpisodeResume(it.positionSec, it.durationSec) }
        DetailUiState.Ready(
            item = item,
            resumePositionSec = progressDef.await(),
            baseUrl = container.config.apiBaseUrl.trimEnd('/'),
            streamToken = tokenDef.await(),
            seasons = seasons,
            similar = similarDef.await(),
            focusEpisodeId = focusEpisodeId,
            episodeResume = episodeResume,
            seriesPlay = if (item.kind == "series") seriesPlayTarget(item.id, continueWatching, seasons) else null,
        )
    }
}

/** A downloaded episode as the episodes list draws one. */
private fun cloud.nalet.chino.mobile.data.downloads.DownloadedTitle.asEpisode() = cloud.nalet.chino.mobile.data.api.Episode(
    id = itemId,
    title = item.title,
    seasonNumber = item.seasonNumber,
    episodeNumber = item.episodeNumber,
    parentId = item.parentId,
    overview = item.overview,
    // The runtime as the server's page says it - the catalog's - and only
    // without it the length of what was downloaded.
    durationMs = item.durationMs ?: info?.durationMs,
    year = item.year,
    episodeEnd = item.episodeEnd,
)
