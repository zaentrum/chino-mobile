package cloud.nalet.chino.mobile.downloads

import cloud.nalet.chino.mobile.data.api.PictureArea
import cloud.nalet.chino.mobile.data.api.PlayInfo
import cloud.nalet.chino.mobile.data.downloads.BookChange
import cloud.nalet.chino.mobile.data.downloads.DownloadedTitle
import cloud.nalet.chino.mobile.data.downloads.OwnerClaim
import cloud.nalet.chino.mobile.data.model.Item
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Test
import java.io.File
import java.nio.file.Files
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The title files beside the media: in memory first, on the disk after,
 *  and a disk that cannot take a write never loses a title or crashes. */
class TitleFilesTest {
    private val root: File = Files.createTempDirectory("title-files").toFile()

    @After
    fun tearDown() {
        root.deleteRecursively()
    }

    private fun title(id: String) = DownloadedTitle(
        itemId = id,
        item = Item(id = id, title = id, kind = "movie"),
        quality = "720p",
        server = "https://media.example.com/api",
        owners = listOf(OwnerClaim("anna", addedAtMs = 1, checkedAtMs = 1)),
    )

    private fun fileOf(t: DownloadedTitle) = File(File(root, t.key), "title.json")

    @Test
    fun serverAddressCase69ADownloadMadeUnderCapitalsIsListedUnderTheLowercaseAddress() = runBlocking {
        val files = TitleFiles(root)
        files.awaitReady()
        val made = title("film").copy(server = "https://Media.Example.com/api")
        files.put(made)
        files.awaitWrites()

        // The app starts again and the server is the lowercase address.
        val reread = TitleFiles(root)
        reread.awaitReady()
        val lower = cloud.nalet.chino.mobile.data.downloads.Owner("https://media.example.com/api", "anna")
        val listed = reread.titles.value.values.filter { it.ownedBy(lower) }
        assertEquals(listOf("film"), listed.map { it.itemId })
        // Same folder: nothing was moved or copied.
        assertEquals(made.key, listed.single().key)
    }

    @Test
    fun aTitlesFolderIsMeasuredAsItIsWrittenAndForgottenAsItGoes() = runBlocking {
        val files = TitleFiles(root)
        files.awaitReady()
        val t = title("film")
        files.put(t)
        files.awaitWrites()
        val written = files.folderBytes.value.getValue(t.key)
        assertEquals(fileOf(t).length(), written)
        // Its poster beside it, as the download fetches it.
        File(files.dirOf(t.key), "poster.jpg").writeBytes(ByteArray(1_000))
        files.remeasure(t.key)
        files.awaitWrites()
        assertEquals(written + 1_000, files.folderBytes.value[t.key])
        // Gone: nothing of it counted.
        files.remove(t.key)
        files.awaitWrites()
        assertNull(files.folderBytes.value[t.key])
        // Read as the process starts: measured then.
        files.put(t)
        files.awaitWrites()
        val reread = TitleFiles(root)
        reread.awaitReady()
        assertEquals(fileOf(t).length(), reread.folderBytes.value[t.key])
    }

    @Test
    fun aWriteThatFailsKeepsTheTitleInMemoryAndIsWrittenOnceItCanBe() = runBlocking {
        val files = TitleFiles(root)
        files.awaitReady()
        val t = title("film")
        // The disk cannot take it: where the folder goes there is a file -
        // as a full disk fails the write.
        File(root, t.key).writeText("in the way")
        files.put(t)
        files.awaitWrites()
        // No crash; the title as it was put, in memory.
        assertEquals(t, files[t.key])
        assertFalse(fileOf(t).isFile)
        // Room again: the write that failed goes out.
        File(root, t.key).delete()
        files.retryFailed()
        files.awaitWrites()
        assertTrue(fileOf(t).isFile)
        // And a new process reads it back.
        val again = TitleFiles(root)
        again.awaitReady()
        assertEquals(t, again[t.key])
    }

    @Test
    fun changesReachTheDiskInTheirOrder() = runBlocking {
        val files = TitleFiles(root)
        files.awaitReady()
        val t = title("film")
        // The writer busy while the changes come: the first put's write is
        // still queued as the title goes and comes back.
        val hold = java.util.concurrent.CountDownLatch(1)
        files.onWriter { hold.await() }
        files.put(t)
        files.remove(t.key)
        files.put(t.copy(quality = "480p"))
        hold.countDown()
        files.awaitWrites()
        val again = TitleFiles(root)
        again.awaitReady()
        assertEquals("480p", again[t.key]?.quality)
        // A change of the book: what it removed has its folder deleted.
        files.change { BookChange(it - t.key, listOf(t.key)) }
        files.awaitWrites()
        assertFalse(File(root, t.key).exists())
        assertNull(files[t.key])
    }

    @Test
    fun aDownloadKeepsWhereItsPictureIsInTheFrameSoItFitsWithoutTheServer() = runBlocking {
        val files = TitleFiles(root)
        files.awaitReady()
        val area = PictureArea(0f, 0.1278f, 1f, 0.7444f)
        val t = title("film").copy(info = PlayInfo(mode = "packaged", pictureArea = area))
        files.put(t)
        files.awaitWrites()
        val again = TitleFiles(root)
        again.awaitReady()
        assertEquals(area, again[t.key]?.info?.pictureArea)
        // One downloaded before the server measured it reads as before: none.
        fileOf(t).writeText(fileOf(t).readText().replace(Regex(",?\"pictureArea\":\\{[^}]*\\}"), ""))
        val older = TitleFiles(root)
        older.awaitReady()
        assertEquals("packaged", older[t.key]?.info?.mode)
        assertNull(older[t.key]?.info?.pictureArea)
    }

    @Test
    fun aTitleThatDoesNotReadAnyMoreIsNamedNotHidden() = runBlocking {
        val bad = File(root, "broken~0000000000000000").apply { mkdirs() }
        File(bad, "title.json").writeText("{ not json")
        val files = TitleFiles(root)
        files.awaitReady()
        assertEquals(listOf("broken~0000000000000000"), files.unreadable)
        files.removeUnreadable("broken~0000000000000000")
        files.awaitWrites()
        assertFalse(bad.exists())
    }
}
