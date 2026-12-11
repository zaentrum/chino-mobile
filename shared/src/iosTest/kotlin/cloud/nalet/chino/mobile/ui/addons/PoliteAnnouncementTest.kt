package cloud.nalet.chino.mobile.ui.addons

import platform.Foundation.NSAttributedString
import platform.Foundation.NSNumber
import platform.Foundation.attribute
import platform.UIKit.UIAccessibilitySpeechAttributeQueueAnnouncement
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** 19.C15: on iOS, what search says politely is posted to VoiceOver as a
 *  queued announcement - Compose posts none for a live region. */
class PoliteAnnouncementTest {
    private val before = postAnnouncement

    @AfterTest
    fun tearDown() {
        postAnnouncement = before
    }

    @Test
    fun whatIsSaidPolitelyIsQueuedForVoiceOver() {
        val posted = mutableListOf<NSAttributedString>()
        postAnnouncement = { posted += it }
        announcePolitely("Sample addon · open titles, 3 results")
        assertEquals(1, posted.size)
        assertEquals("Sample addon · open titles, 3 results", posted[0].string)
        val queued = posted[0].attribute(UIAccessibilitySpeechAttributeQueueAnnouncement!!, atIndex = 0u, effectiveRange = null)
        assertTrue((queued as? NSNumber)?.boolValue == true, "queued: $queued")
    }

    @Test
    fun nothingSaidIsNothingPosted() {
        val posted = mutableListOf<NSAttributedString>()
        postAnnouncement = { posted += it }
        announcePolitely("")
        assertTrue(posted.isEmpty())
    }
}
