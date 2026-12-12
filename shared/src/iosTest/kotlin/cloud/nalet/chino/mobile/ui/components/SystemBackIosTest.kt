package cloud.nalet.chino.mobile.ui.components

import kotlin.test.Test
import kotlin.test.assertFalse

/** iOS has no Back of its own: zap draws its way back there (change 10.C1). */
class SystemBackIosTest {
    @Test
    fun change10_C1_iosHasNoSystemBack() {
        assertFalse(platformHasSystemBack)
    }
}
