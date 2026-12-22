package cloud.nalet.chino.mobile.data.addons

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/*
 * A contribution in its place (19.5 and 19.12): its content asked for when
 * the place opens, with the values the place hands over, and the state the
 * read is in - as chino-web's useContributionContent keeps it, apart from
 * the screen so commonTest drives it on a clock of its own.
 *
 * The read is the account's it was asked for: an answer that comes once
 * another account is signed in shows nowhere. A place that closed, or asks
 * again, settles nothing with what an earlier read answers; its timers are
 * stopped with it.
 *
 * A page that shows something on its way is read again while it is seen
 * (19.8, ContributionPace): the platform says when the app is in front and
 * when it is behind ([ContentPlace.seen]), and nothing else of the pace.
 */

/** The app's timers, on [scope]: each a coroutine that waits. */
class ScopeTimers(private val scope: CoroutineScope) : Timers {
    override fun after(ms: Long, run: () -> Unit): Any = scope.launch {
        delay(ms)
        run()
    }

    override fun cancel(handle: Any) {
        (handle as? Job)?.cancel()
    }
}

/**
 * What a place shows of a contribution, and its reads: [open] asks, [retry]
 * asks again ("try again"), [close] stops everything - the place went.
 * [account] is the account signed in now; [read] reads the content for an
 * account, with its bearer, or gives null where that account has none to
 * give (signed out meanwhile): then nothing is asked.
 *
 * A page reads again at the pace of what it shows ([readAgainIn]) while it
 * is [seen]: one read at a time, the next timed from the end of the one
 * before. What a read again changed is [told] to a screen reader, its
 * numbers, where it says any, in the form of [numbers].
 */
class ContentPlace(
    private val scope: CoroutineScope,
    private val timers: Timers,
    private val place: Place,
    private val addonTitle: String,
    private val account: () -> String?,
    private val numbers: () -> NumberForm = { NumberForm("") },
    private val read: suspend (account: String) -> ContentRead?,
) {
    private var contentRead: ContentRead = ContentRead.Loading
    private var waited = false
    /** Stops the read under way; null where none is. */
    private var stopRead: (() -> Unit)? = null
    private var stopBlocks: (() -> Unit)? = null
    /** Disarms the next read of the pace; null where none waits. */
    private var stopNext: (() -> Unit)? = null
    /** Whether the read under way is one of the pace's own. */
    private var paced = false
    /** Whether the app is in front, as the platform last said. */
    private var front = false

    private val _shown = MutableStateFlow<Shown>(Shown.Nothing)

    /** What the place shows now (19.12). */
    val shown: StateFlow<Shown> = _shown.asStateFlow()

    private val _told = MutableStateFlow<Told?>(null)

    /** What a screen reader is told of the last read again that changed a
     *  step or ended a progress; null before one did. */
    val told: StateFlow<Told?> = _told.asStateFlow()

    private fun show() {
        _shown.value = shownFor(place, contentRead, addonTitle, waited)
    }

    /** A page's content went from [before] to what it is now. */
    private fun tell(before: ContentRead) {
        val was = (before as? ContentRead.Answered)?.content ?: return
        val now = (contentRead as? ContentRead.Answered)?.content ?: return
        if (place != Place.Page) return
        val said = toldOnRead(thingsOf(was), thingsOf(now), numbers())
        if (said.isNotEmpty()) _told.value = Told(said.joinToString(". "), (_told.value?.at ?: 0) + 1)
    }

    /** Asks for the content: the place loads, a page's blocks after 0.4
     *  seconds, then what the read came to. */
    fun open() {
        close()
        contentRead = ContentRead.Loading
        waited = false
        show()
        val askedFor = account() ?: return
        stopBlocks = blocksAfter(timers, BLOCKS_AFTER_MS) {
            waited = true
            show()
        }
        ask(askedFor) { r ->
            // Answered: the blocks' timer has nothing left to do.
            stopBlocks?.invoke()
            stopBlocks = null
            contentRead = r
        }
    }

    /** "try again": asked once more. */
    fun retry() = open()

    /**
     * Asked again - after an action the addon took, or at the page's pace -
     * keeping what shows until the new answer is in: the new answer, or that
     * the contribution is gone, shows; a read that failed changes nothing
     * ([afterReread]). It takes the place of a read under way.
     */
    fun readAgain() {
        val askedFor = account() ?: return
        stopReading()
        ask(askedFor) { r -> contentRead = afterReread(contentRead, r) }
    }

    /**
     * The app is in front ([now]) or behind. Behind, nothing is read: the
     * pace stops, and a read of its own under way with it. In front again, a
     * page with something on its way is read at once.
     */
    fun seen(now: Boolean) {
        if (now == front) return
        front = now
        if (!now) {
            disarm()
            if (paced) stopReading()
        } else if (pace() != null && stopRead == null) {
            readAtPace()
        }
    }

    /** The place went, or asks for other values: nothing answered after it
     *  settles it, and its timers stop. */
    fun close() {
        stopReading()
        disarm()
        stopBlocks?.invoke()
        stopBlocks = null
    }

    /** One read for [askedFor]: what [take] makes of its answer shows, and
     *  the pace is timed from here. */
    private fun ask(askedFor: String, take: (ContentRead) -> Unit) {
        disarm()
        paced = false
        var settled = false
        val stop = askContent(scope, place, timers, read = { read(askedFor) ?: ContentRead.Loading }) { r ->
            settled = true
            stopRead = null
            // Another account signed in meanwhile: its answer shows nowhere.
            if (account() != askedFor) return@askContent
            val before = contentRead
            take(r)
            show()
            tell(before)
            arm()
        }
        // A read answered at once has nothing left to stop.
        if (!settled) stopRead = stop
    }

    private fun stopReading() {
        stopRead?.invoke()
        stopRead = null
        paced = false
    }

    /** How long after the last read the next is, of what shows; null for
     *  never - also anywhere but on a page. */
    private fun pace(): Long? =
        if (place != Place.Page) null else readAgainIn(thingsOf((contentRead as? ContentRead.Answered)?.content))

    private fun arm() {
        disarm()
        if (!front) return
        val ms = pace() ?: return
        stopNext = blocksAfter(timers, ms) {
            stopNext = null
            readAtPace()
        }
    }

    private fun disarm() {
        stopNext?.invoke()
        stopNext = null
    }

    private fun readAtPace() {
        readAgain()
        paced = stopRead != null
    }
}
