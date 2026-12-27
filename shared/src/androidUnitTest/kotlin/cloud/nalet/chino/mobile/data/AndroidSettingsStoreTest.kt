package cloud.nalet.chino.mobile.data

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** The phone's own settings on Android, over a store of the test's own. */
class AndroidSettingsStoreTest {
    @get:Rule
    val folder = TemporaryFolder()

    @Test
    fun change16_C4_anEmptyStoreReadsACountdownOf3AndAStored5Stays5() = runBlocking {
        val file = File(folder.root, "settings.preferences_pb")
        val store = AndroidSettingsStore(PreferenceDataStoreFactory.create { file })

        assertEquals(3, store.flow.first().countdownSec)
        assertNull(store.chosen.first().countdown)

        store.setCountdownSec(5)
        assertEquals(5, store.flow.first().countdownSec)
        assertEquals(5, store.chosen.first().countdown)
    }
}
