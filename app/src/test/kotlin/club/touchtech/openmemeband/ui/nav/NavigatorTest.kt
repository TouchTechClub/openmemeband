package club.touchtech.openmemeband.ui.nav

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class NavigatorTest {
    @Test
    fun `a new navigator opens setup when it's needed`() {
        assertTrue(Navigator().apply { start(onSetup = true) }.setupRoot)
    }

    @Test
    fun `a rotation doesn't bring setup back`() {
        val navigator = Navigator()
        navigator.start(onSetup = true)
        navigator.finishSetup()
        navigator.start(onSetup = true)
        assertFalse(navigator.setupRoot)
    }
}
