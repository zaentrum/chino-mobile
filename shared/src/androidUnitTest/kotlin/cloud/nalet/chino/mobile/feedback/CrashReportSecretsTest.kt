package cloud.nalet.chino.mobile.feedback

import cloud.nalet.chino.mobile.data.api.StreamTokenResponse
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** A crash report is written to disk without the answer a decoder's words
 *  quote in it. */
class CrashReportSecretsTest {
    @get:Rule val folder = TemporaryFolder()

    private val pass = "the-pass"

    @Test
    fun aCrashReportIsKeptWithoutTheQuotedAnswer() = runBlocking {
        val e = try {
            Json.decodeFromString(StreamTokenResponse.serializer(), """{"stream_token":"$pass","expires_at":12}""")
            throw AssertionError("the answer was read")
        } catch (e: SerializationException) {
            e
        }
        assertTrue("the decoder quotes nothing", pass in e.message.orEmpty())
        val store = FilePendingReportStore(folder.root)

        store.writeCrashSync(
            IllegalStateException("crashed", e).stackTraceToString(),
            "f".repeat(64),
            mapOf("last" to e.message.orEmpty()),
        )

        val kept = store.list().single().content
        assertFalse("a token is in the report as it is kept", pass in kept)
        assertTrue("the stack after the quoted answer is gone", "Caused by" in kept && "CrashReportSecretsTest" in kept)
    }
}
