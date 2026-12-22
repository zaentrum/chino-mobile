package cloud.nalet.chino.mobile.ui.player

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** The words at the limit of streams and of a stopped stream, as the
 *  specification writes them (chino 17.10.1). */
class PlaySessionWordsTest {
    @Test
    fun howManyDevicesPlay() {
        assertEquals("This account plays on 1 device at a time, and it is playing.", elsewhereSentence(1))
        assertEquals("This account plays on 2 devices at once, and both are playing.", elsewhereSentence(2))
        assertEquals("This account plays on 3 devices at once, and all 3 are playing.", elsewhereSentence(3))
    }

    @Test
    fun sinceWhenByThePhonesClock() {
        val plusOne = { _: Long -> 3_600_000L }
        assertEquals("since 18:42", sinceWords("2026-12-22T17:42:05.123456789Z", "playing", plusOne))
        assertEquals("paused since 00:05", sinceWords("2026-12-22T23:05:00Z", "paused", plusOne))
        assertEquals("since 17:42", sinceWords("2026-12-22T17:42:00Z", null) { 0L })
        assertNull(sinceWords("", "playing", plusOne))
        assertNull(sinceWords(null, "paused", plusOne))
    }

    @Test
    fun whoStoppedIt() {
        assertEquals("Alex Urban, an admin of this server, stopped it.", stoppedSentence("admin", "Alex Urban"))
        assertEquals("An admin of this server stopped it.", stoppedSentence("admin", null))
        assertEquals("It was stopped from another device of this account.", stoppedSentence("self", null))
    }
}
