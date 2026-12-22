package cloud.nalet.chino.mobile.data.play

/** What signs a link: a session's pass, or the stream token. */
private val SIGNATURE = Regex("([?&]stream=)[^&\\s\"'\\\\)\\]<>#]+")

/** [text] with the `?stream=` of every link in it left out: a session's pass,
 *  or the stream token, is in no log and no report. */
internal fun withoutPasses(text: String): String = SIGNATURE.replace(text) { it.groupValues[1] + "…" }
