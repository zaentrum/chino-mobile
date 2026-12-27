package cloud.nalet.chino.mobile.ui.player

import androidx.media3.common.TrackSelectionParameters

/** Asks the player for the audio [choice] wants: the language set, or for
 *  Original that of the track the play info marks. Original with none marked
 *  asks for nothing, so the stream's default plays. */
internal fun TrackSelectionParameters.Builder.preferAudioOf(choice: PlayChoice): TrackSelectionParameters.Builder = apply {
    val wanted = choice.wanted().orEmpty()
    if (wanted.isNotBlank() && !wanted.equals("orig", ignoreCase = true)) setPreferredAudioLanguage(wanted)
}
