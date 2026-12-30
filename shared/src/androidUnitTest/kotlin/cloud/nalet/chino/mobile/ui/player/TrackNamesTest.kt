package cloud.nalet.chino.mobile.ui.player

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** A rendition's name: the folder of its playlist beside the master. */
class TrackNamesTest {
    private val master = "https://media.example.com/api/v1/items/film/play/master.m3u8?stream=p&q=auto"

    private fun beside(playlist: String) = folderBeside(master, "https://media.example.com/api/v1/items/film/play/$playlist")

    @Test
    fun theFolderIsReadAsTheMasterAddressesIt() {
        assertEquals("a0", beside("a0/index.m3u8?stream=p"))
        assertEquals("audio/1", beside("audio/1/index.m3u8"))
        assertEquals("audiocopy1", beside("audiocopy1/index.m3u8"))
    }

    @Test
    fun oneWithoutAFolderThereHasNoName() {
        assertNull(beside("audio.m3u8"))
        assertNull(folderBeside(master, "https://media.example.com/api/v1/items/other/play/a0/index.m3u8"))
        assertNull(folderBeside(master, "not an address at all"))
    }
}
