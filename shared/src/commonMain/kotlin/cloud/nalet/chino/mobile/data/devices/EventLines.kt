package cloud.nalet.chino.mobile.data.devices

/** What the lines of a stream of server-sent events say, one line at a time.
 *  An event is whole only with the empty line after it: one a connection is
 *  cut in the middle of is never read. */
class EventLines {
    private var name = ""
    private val data = StringBuilder()
    private var has = false

    sealed interface Said {
        data class Event(val name: String, val data: String) : Said

        /** A comment, without its colon and the space after it. */
        data class Comment(val text: String) : Said
    }

    fun line(line: String): Said? {
        if (line.isEmpty()) {
            val event = if (has) Said.Event(name.ifEmpty { "message" }, data.toString()) else null
            name = ""
            data.clear()
            has = false
            return event
        }
        if (line.startsWith(":")) return Said.Comment(line.substring(1).removePrefix(" "))
        val colon = line.indexOf(':')
        val field = if (colon < 0) line else line.substring(0, colon)
        val value = if (colon < 0) "" else line.substring(colon + 1).removePrefix(" ")
        when (field) {
            "event" -> name = value
            "data" -> {
                if (has) data.append('\n')
                data.append(value)
                has = true
            }
        }
        return null
    }
}
