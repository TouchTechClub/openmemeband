package club.touchtech.openmemeband.ui.alerts

import androidx.compose.runtime.saveable.SaverScope
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

class PermissionFlowTest {
    @Test
    fun `a rotation keeps which permission the system prompt is about`() {
        val flow = PermissionFlow().apply { pending = Perm.CALENDAR }
        val saved = with(PermissionFlow.Saver) { SaverScope { true }.save(flow) }
        assertEquals(Perm.CALENDAR, PermissionFlow.Saver.restore(assertNotNull(saved))?.pending)
    }
}
