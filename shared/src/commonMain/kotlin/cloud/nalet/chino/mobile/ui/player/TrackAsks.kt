package cloud.nalet.chino.mobile.ui.player

/** A subtitle the server or the file has, by the name every player of the
 *  title knows it by: a sidecar by the server's id, a stream of the file
 *  ([EMBEDDED_SUBTITLE_PREFIX]) as "emb:4". */
internal fun sidecarSubtitleName(id: String): String =
    if (id.startsWith(EMBEDDED_SUBTITLE_PREFIX)) "emb:" + id.removePrefix(EMBEDDED_SUBTITLE_PREFIX) else id

/** The audio choice an ask for [track] means, for a player that knows its
 *  tracks' folders from /play/info: the one played from that folder
 *  ([rendition]), else the one whose 5.1 companion lies there ([surround]). */
internal fun <T> askedAudio(
    choices: List<T>,
    track: String,
    rendition: (T) -> String?,
    surround: (T) -> String?,
): T? = choices.firstOrNull { rendition(it) == track } ?: choices.firstOrNull { surround(it) == track }
