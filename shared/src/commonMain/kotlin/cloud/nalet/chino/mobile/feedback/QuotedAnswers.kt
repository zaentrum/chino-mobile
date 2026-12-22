package cloud.nalet.chino.mobile.feedback

/** What the JSON decoder's words say before the answer they quote. */
private const val QUOTES = "JSON input: "

/** A stack's next line, on the JVM and natively. */
private val FRAME = Regex("\n\\s*at ")

/**
 * [text] without any answer the JSON decoder's words quote in it, where it
 * could not read one - a token among the rest: up to the stack's next line or
 * the end. All of it: the decoder cuts a long one anywhere, in the middle of a
 * token too, so its field's name need not be there.
 */
internal fun withoutQuotedAnswers(text: String): String = buildString {
    var done = 0
    var at = text.indexOf(QUOTES)
    while (at >= 0) {
        val quoted = at + QUOTES.length
        appendRange(text, done, quoted)
        append('…')
        done = FRAME.find(text, quoted)?.range?.first ?: text.length
        at = text.indexOf(QUOTES, done)
    }
    appendRange(text, done, text.length)
}
