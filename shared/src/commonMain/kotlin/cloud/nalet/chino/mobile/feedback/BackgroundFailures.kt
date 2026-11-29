package cloud.nalet.chino.mobile.feedback

import io.ktor.client.network.sockets.ConnectTimeoutException
import io.ktor.client.network.sockets.SocketTimeoutException
import io.ktor.client.plugins.HttpRequestTimeoutException
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.io.IOException

/**
 * Whether what was thrown is a call that got no answer: an I/O failure - no
 * network, a connection that broke - or one of Ktor's timeouts, itself or as
 * a cause of it. Ktor's timeouts are I/O failures today; they are named so
 * that they stay no answer whatever they extend.
 */
internal val Throwable.gotNoAnswer: Boolean
    get() = generateSequence(this) { it.cause }.take(MAX_CAUSES).any {
        it is IOException || it is HttpRequestTimeoutException || it is ConnectTimeoutException || it is SocketTimeoutException
    }

/** How far down its causes an exception is read: more is a loop of them. */
private const val MAX_CAUSES = 8

/**
 * What a scope that lives as long as the app does with an exception none of
 * its jobs caught. Without a handler every such exception ended the process:
 * a sign-in renewal the sign-in service did not answer, thrown on by a job
 * in the background, closed the app.
 *
 * A call that got no answer ([gotNoAnswer]) is no reason to: the job that
 * failed runs again at its next turn, and the account stays signed in. It is
 * reported as the app's automatic reports are, as often as [BugReporter]
 * lets them ([reporter]; null where there is none to report to), and the
 * process keeps running.
 *
 * Anything else is an error in the app, and fares as it did without a
 * handler: thrown on from here it goes to the thread's uncaught-exception
 * handler - kotlinx.coroutines hands that one what a handler throws - which
 * records the crash and ends the process.
 *
 * [scope] names the scope in the report: a timeout's stack names the request
 * that waited, not the job that asked for it.
 */
internal fun backgroundFailures(scope: String, reporter: () -> BugReporter?): CoroutineExceptionHandler =
    CoroutineExceptionHandler { _, e ->
        if (!e.gotNoAnswer) throw e
        // A report that can't be made is no reason to close the app either.
        runCatching { reporter()?.reportBackgroundFailure(scope, e) }
    }
