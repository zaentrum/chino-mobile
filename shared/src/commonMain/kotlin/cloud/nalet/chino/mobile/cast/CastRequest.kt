package cloud.nalet.chino.mobile.cast

/*
 * The request a sender hands the TV (the specification, chino, section
 * 14.6.1; change 14.C7): the title by its id, a cast pass of its own, the
 * address of the server the phone talks to, the phone's own name and the
 * request's version, in Google Cast's load request. Sent only where the app is
 * built with the product's Cast application ([castRequestsOn]); without one
 * the phone casts to Google's default receiver as before. Pure, so commonTest
 * pins it; the Android side writes it into the Cast SDK's load request
 * (CastMediaInfo.kt).
 */

/** The request's version, `customData.v`. */
const val CAST_REQUEST_VERSION: Int = 1

/** The load request's `credentialsType` beside the cast pass. */
const val CAST_CREDENTIALS_TYPE: String = "chino-cast-pass"

/** The keys of the load request's custom data (section 14.6.1). */
object CastRequestKeys {
    const val SERVER = "server"
    const val DEVICE = "device"
    const val VERSION = "v"

    /** A refusal's reason, in the custom data of the load's error. */
    const val REASON = "reason"
}

/** The request for one title. */
data class CastRequest(
    /** The title's id as the server gives it: `media.contentId`. */
    val itemId: String,
    /** The cast pass the server gave for it: `credentials`. */
    val pass: String,
    /** The address of the server the phone talks to, with its https://:
     *  `customData.server`. */
    val server: String,
    /** The phone's own name, empty where it has none: `customData.device`. */
    val device: String,
    val version: Int = CAST_REQUEST_VERSION,
)

/** Where a request's values come from on the phone: a cast pass asked from
 *  the server right before the load (throws as the server's answer does),
 *  the server's address, the phone's name. */
internal class CastRequestSource(
    val pass: suspend (itemId: String) -> String,
    val server: () -> String,
    val device: () -> String,
)

/** Whether the app sends the request: it is built with a Cast application
 *  of the product's ([castApplicationId], empty by default). */
fun castRequestsOn(castApplicationId: String): Boolean = castApplicationId.isNotBlank()

/**
 * The server's address as the request names it: the address the app talks
 * to, the API base without its `/api` - "https://media.example.org" for
 * "https://media.example.org/api/". Its scheme stays as it is: the TV refuses
 * one its own setup wouldn't accept (`server`).
 */
fun castServerAddress(apiBase: String): String = apiBase.trim().trimEnd('/').removeSuffix("/api").trimEnd('/')

/** The name the phone sends: the one set in its settings, trimmed; empty
 *  where it has none. */
fun castSenderName(settingsName: String?): String = settingsName?.trim().orEmpty()

/**
 * A refusal, as the receiver answers the load (`customData.reason`): the
 * server's reason code and its HTTP status, or the receiver's own
 * ([CastRefusal.VERSION], [CastRefusal.INCOMPLETE], [CastRefusal.SERVER]).
 */
data class CastRefusal(val code: String, val status: Int? = null) {
    companion object {
        /** A version the receiver doesn't know. */
        const val VERSION = "version"

        /** A value missing. */
        const val INCOMPLETE = "incomplete"

        /** A server address the receiver doesn't accept. */
        const val SERVER = "server"
    }
}

/**
 * The refusal in a load's error: [reason] as `customData.reason` gives it -
 * the code, with the HTTP status after it where the server answered
 * ("cast_pass_used 409", also "cast_pass_used/409" or "cast_pass_used:409"),
 * or the receiver's own word - and [status], a status given beside it. Null
 * where the error carries no reason: the TV failed at something else.
 */
fun castRefusalOf(reason: String?, status: Int? = null): CastRefusal? {
    val text = reason?.trim()?.takeIf { it.isNotEmpty() } ?: return null
    val parts = text.split(' ', '/', ':').filter { it.isNotEmpty() }
    val code = parts.first()
    val said = parts.getOrNull(1)?.toIntOrNull()?.takeIf { it in 100..599 }
    return CastRefusal(code, said ?: status?.takeIf { it in 100..599 })
}

/** The codes of the server's refusals of a pass the TV brought that say the
 *  pass was used or is too old. */
private val PASS_SPENT = setOf("cast_pass_unknown", "cast_pass_used", "cast_pass_expired")

/**
 * The reason under details for [refusal] (the chapter's words): the TV's app
 * on [device] needing an update, a request that was incomplete, a server
 * address it can't use; the server no longer accepting this phone's sign-in,
 * not letting the account play it, the pass used or too old; else the
 * server's status in the design system's words, or the code itself.
 */
internal fun castRefusalDetails(refusal: CastRefusal, device: String?, thisDevice: String, host: String): String {
    val tv = castDeviceInLine(device)
    val status = refusal.status
    return when {
        refusal.code == CastRefusal.VERSION -> "the chino app on $tv needs an update (cast request version $CAST_REQUEST_VERSION)"
        refusal.code == CastRefusal.INCOMPLETE -> "the cast request was incomplete"
        refusal.code == CastRefusal.SERVER -> "$tv can't use this server's address"
        refusal.code == "account_deleted" -> "the server no longer accepts this $thisDevice's sign-in (HTTP ${status ?: 401})"
        refusal.code in PASS_SPENT -> "the TV's pass was used or is too old" + (status?.let { " (HTTP $it)" } ?: "")
        refusal.code == "title_not_allowed" || status == 403 -> "the server doesn't let this account play it (HTTP ${status ?: 403})"
        status != null -> "${castStatusCause(status, host)} (HTTP $status)"
        else -> "$tv refused the cast (${refusal.code})"
    }
}

/** The reason under details where an extra was to be cast with the request:
 *  a pass is for a title, and the request has no place for one of its
 *  extras. */
internal fun castExtraDetails(device: String?): String = "extras can't be cast to the chino app on ${castDeviceInLine(device)}"

/** How long the TV has to have played an episode before the phone goes on
 *  to the next one by itself (section 11.8.4). */
const val CAST_GO_ON_AFTER_MS: Long = 10_000L

/**
 * Whether the phone loads the next episode on the TV now that [finished]
 * ended there (section 14.6, the next episode): the TV played it with a
 * request of the phone's ([previous]), it is an episode, the phone's own
 * player would go on - Auto-play next episode on - and it played at least
 * [CAST_GO_ON_AFTER_MS] (its last confirmed position [confirmedMs] past where
 * it started), so a title that fails at once can't run through a season.
 */
fun castGoesOn(previous: CastMediaInput?, finished: String, autoPlayNext: Boolean, confirmedMs: Long?): Boolean {
    if (previous == null || previous.itemId != finished || previous.extraId != null || !autoPlayNext) return false
    val item = previous.item ?: return false
    if (item.parentId == null || !(item.kind.equals("episode", ignoreCase = true) || item.episodeNumber != null)) return false
    return (confirmedMs ?: 0L) - previous.startMs >= CAST_GO_ON_AFTER_MS
}

/**
 * The next episode, [next], as the phone loads it after [previous]: from its
 * start, playing, with the audio language and the subtitle the previous one
 * was asked with - a subtitle the phone picked by its sidecar matched by its
 * language, forced and SDH, as the TV lists its tracks.
 */
fun castNextEpisodeInput(previous: CastMediaInput, next: cloud.nalet.chino.mobile.data.model.Item): CastMediaInput =
    previous.copy(
        itemId = next.id,
        extraId = null,
        phoneMasterUrl = "",
        item = next,
        extraHeading = null,
        durationMs = next.durationMs,
        startMs = 0L,
        autoplay = true,
        sidecars = emptyList(),
        subtitleStart = when (val s = previous.subtitleStart) {
            is CastSubtitleStart.Sidecar -> s.copy(sidecarId = "")
            else -> s
        },
        writesProgress = true,
        restart = true,
    )

/**
 * The artwork at [url] - a bare address of the request's metadata - signed
 * with the phone's own stream pass [token] for the phone's bar, full controls
 * and notification, which load it on the phone: only an address on the
 * server the app talks to ([apiBase]) that carries no pass yet. Null where
 * it stays as it is.
 */
fun castArtworkForThePhone(url: String, apiBase: String, token: String?): String? {
    if (token.isNullOrBlank()) return null
    val server = castServerAddress(apiBase)
    if (server.isEmpty() || !(url == server || url.startsWith("$server/"))) return null
    if (cloud.nalet.chino.mobile.data.auth.streamTokenOf(url) != null) return null
    return cloud.nalet.chino.mobile.data.auth.withStreamToken(url, token)
}
