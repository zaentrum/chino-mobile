package cloud.nalet.chino.mobile.ui.addons

/**
 * [said] told to the screen reader politely - after what it says now - where
 * the platform doesn't follow a polite live region by itself. Android's
 * TalkBack does ([SaidPolitely]'s semantics): nothing more. Compose
 * Multiplatform 1.7.3 on iOS posts VoiceOver no announcement for a live
 * region (only layout, screen and page-scrolled changes): there it is posted
 * as a queued announcement.
 */
internal expect fun announcePolitely(said: String)
