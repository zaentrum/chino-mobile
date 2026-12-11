package cloud.nalet.chino.mobile.data.addons

import cloud.nalet.chino.mobile.data.absoluteUrl
import io.ktor.client.HttpClient
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.contentType
import kotlinx.io.IOException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject

/*
 * The app's calls to portal-api's contribution routes (19.4.1), on the
 * connected server's own origin and nowhere else: the list, and a
 * contribution's content. Each carries the person's bearer, given by the
 * caller for the account it is asked for, never in the address; and the
 * person's languages, which portal-api passes on to the addon.
 *
 * The client follows no redirect: a 3xx is an answer like any other refusal,
 * so the bearer never goes to an address the app didn't build
 * (HttpClientFactory.createContributions).
 */

private val answerJson = Json { ignoreUnknownKeys = true }

/** A body as the JSON object every answer of these routes is; null where
 *  it is none - kotlinx would read a bare word as a value. */
internal fun jsonOf(text: String): JsonObject? = try {
    answerJson.parseToJsonElement(text) as? JsonObject
} catch (e: Exception) {
    null
}

/** Where the server's portal-api answers: the origin of [apiBaseUrl],
 *  "https://media.example.org" for "https://media.example.org/api"; null for
 *  an address that is none. */
internal fun serverOrigin(apiBaseUrl: String): String? = absoluteUrl(apiBaseUrl.trim())?.origin?.toString()

/** A character a path of the contribution routes is written in: what
 *  contentPath and the seals write, and nothing that could lead elsewhere. */
private fun pathCharacter(c: Char): Boolean =
    c in 'a'..'z' || c in 'A'..'Z' || c in '0'..'9' || c == '/' || c == '-' || c == '_' || c == '.'

/** A character of a query as contentPath writes it ([formEncode]). */
private fun queryCharacter(c: Char): Boolean =
    c in 'a'..'z' || c in 'A'..'Z' || c in '0'..'9' || c in "*-._+%=&"

/**
 * Whether [path] is one of portal-api's contribution routes - the list, a
 * content, a picture - written as the app writes them: under
 * [CONTRIBUTIONS_PATH], with no empty or dot segment, nothing but letters,
 * digits and "/-_." before its query, and a query as a form writes one. The
 * bearer goes to no other.
 */
internal fun isContributionRoute(path: String): Boolean {
    val p = path.substringBefore('?')
    val query = path.substringAfter('?', "")
    if (p != CONTRIBUTIONS_PATH && !p.startsWith("$CONTRIBUTIONS_PATH/")) return false
    if (!p.all(::pathCharacter) || !query.all(::queryCharacter)) return false
    return p.removePrefix("/").split('/').none { it.isEmpty() || it == "." || it == ".." }
}

class ContributionsHttp(
    private val http: HttpClient,
    apiBaseUrl: String,
    /** The person's languages, as an Accept-Language; "" for none. */
    private val languages: () -> String,
) {
    private val origin: String? = serverOrigin(apiBaseUrl)

    /** The address of [path], one of portal-api's contribution routes, on the
     *  server's own origin; a path of anything else is refused. */
    internal fun addressOf(path: String): String {
        val o = origin ?: throw IOException("no server")
        require(isContributionRoute(path)) { "not a contribution route" }
        return o + path
    }

    /** The headers every call has: JSON, the bearer, and the languages. */
    private fun io.ktor.client.request.HttpRequestBuilder.person(bearer: String) {
        header(HttpHeaders.Accept, "application/json")
        header(HttpHeaders.Authorization, "Bearer $bearer")
        languages().takeIf { it.isNotEmpty() }?.let { header(HttpHeaders.AcceptLanguage, it) }
    }

    /** GET the list, with the highest schema the app knows, naming the copy's
     *  [tag] so an unchanged list is a 304. Throws where nothing answered. */
    suspend fun list(bearer: String, tag: String?): ListAnswer {
        val response = http.get(addressOf("$CONTRIBUTIONS_PATH?schema=$CONTRIBUTIONS_SCHEMA")) {
            person(bearer)
            if (!tag.isNullOrEmpty()) header(HttpHeaders.IfNoneMatch, tag)
        }
        val status = response.status.value
        if (status != 200) return ListAnswer(status)
        // An answer that couldn't be read is a read that failed.
        val body = jsonOf(response.bodyAsText()) ?: return ListAnswer(0)
        return ListAnswer(200, response.headers[HttpHeaders.ETag].orEmpty(), body)
    }

    /** POST an action at [path] ([actionPath]) with its values as [body]:
     *  the status, and for a 2xx its body - null where it couldn't be read.
     *  Throws where nothing answered. */
    suspend fun action(path: String, body: String, bearer: String): ContentAnswer {
        val response = http.post(addressOf(path)) {
            person(bearer)
            contentType(ContentType.Application.Json)
            setBody(body)
        }
        val status = response.status.value
        if (status !in 200..299) return ContentAnswer(status, null)
        return ContentAnswer(status, jsonOf(runCatching { response.bodyAsText() }.getOrDefault("")))
    }

    /** GET a contribution's content at [path] ([contentPath]). Throws where
     *  nothing answered. */
    suspend fun content(path: String, bearer: String): ContentAnswer {
        val response = http.get(addressOf(path)) { person(bearer) }
        val status = response.status.value
        if (status != 200) return ContentAnswer(status, null)
        return ContentAnswer(200, jsonOf(response.bodyAsText()))
    }
}
