package cloud.nalet.chino.mobile.ui.addons

import platform.Foundation.NSAttributedString
import platform.Foundation.create
import platform.UIKit.UIAccessibilityAnnouncementNotification
import platform.UIKit.UIAccessibilityPostNotification
import platform.UIKit.UIAccessibilitySpeechAttributeQueueAnnouncement

/** Where an announcement goes: VoiceOver; a test listens instead. */
internal var postAnnouncement: (NSAttributedString) -> Unit = { UIAccessibilityPostNotification(UIAccessibilityAnnouncementNotification, it) }

/** Posted queued, as a polite live region is said: after what VoiceOver
 *  says now, not over it. */
internal actual fun announcePolitely(said: String) {
    if (said.isEmpty()) return
    postAnnouncement(
        NSAttributedString.create(string = said, attributes = mapOf<Any?, Any?>(UIAccessibilitySpeechAttributeQueueAnnouncement to true)),
    )
}
