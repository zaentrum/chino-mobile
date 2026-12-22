package cloud.nalet.chino.mobile.data.play

/** What signs a link: a session's pass, or the stream token. */
private val SIGNATURE = Regex("([?&]stream=)[^&\\s\"'\\\\)\\]<>#]+")

/** A play session's id in a request's address: whoever has it can beat and
 *  end that stream. */
private val SESSION_ID = Regex("(/play/sessions/)[^/?&#\\s\"'\\\\)\\]<>…]+")

/** [text] with the `?stream=` of every link in it, and each session's id in an
 *  address, left out: none of them is in a log or a report. */
internal fun withoutPasses(text: String): String =
    SESSION_ID.replace(SIGNATURE.replace(text) { it.groupValues[1] + "…" }) { it.groupValues[1] + "…" }
