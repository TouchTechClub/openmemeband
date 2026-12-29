package club.touchtech.openmemeband.protocol.features

import club.touchtech.openmemeband.protocol.features.InstallCheck.Verdict
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class InstallCheckTest {
    private fun face(id: String) = WatchFace(id, "", false, true)
    private val old = listOf(face("1"))
    private val withNew = listOf(face("1"), face("42"))

    @Test
    fun `a face result that names the face decides, and only a current list can take a success back`() {
        assertEquals(Verdict.INSTALLED, InstallCheck.face("42", Incoming.FaceInstalled("42", 3), old, null), "no current list: the result stands")
        assertEquals(Verdict.INSTALLED, InstallCheck.face("42", Incoming.FaceInstalled("42", 2), null, withNew))
        assertEquals(Verdict.NOT_KEPT, InstallCheck.face("42", Incoming.FaceInstalled("42", 2), old, old))
        assertEquals(Verdict.REFUSED, InstallCheck.face("42", Incoming.FaceInstalled("42", 1), old, withNew), "a failure for this face stands")
    }

    @Test
    fun `a face result that names no face confirms nothing on its own`() {
        // It may be a late result of another install.
        assertEquals(Verdict.UNCONFIRMED, InstallCheck.face("42", Incoming.FaceInstalled("", 2), old, null))
        assertEquals(Verdict.UNCONFIRMED, InstallCheck.face("42", Incoming.FaceInstalled("", 1), old, null))
        // The list shows the face is new: that confirms it, whatever the anonymous code.
        assertEquals(Verdict.INSTALLED, InstallCheck.face("42", Incoming.FaceInstalled("", 2), old, withNew))
        assertEquals(Verdict.INSTALLED, InstallCheck.face("42", Incoming.FaceInstalled("", 1), old, withNew))
        // The list shows it isn't there: a failure code says why.
        assertEquals(Verdict.REFUSED, InstallCheck.face("42", Incoming.FaceInstalled("", 1), old, old))
        assertEquals(Verdict.NOT_KEPT, InstallCheck.face("42", Incoming.FaceInstalled("", 2), old, old))
    }

    @Test
    fun `without a face result only a change from a known list counts`() {
        assertEquals(Verdict.INSTALLED, InstallCheck.face("42", null, old, withNew))
        assertEquals(Verdict.UNCONFIRMED, InstallCheck.face("42", null, null, withNew), "no list before: no change shown")
        assertEquals(Verdict.UNCONFIRMED, InstallCheck.face("42", null, withNew, withNew), "it was there already")
        assertEquals(Verdict.UNCONFIRMED, InstallCheck.face("42", null, old, null))
        assertEquals(Verdict.NOT_KEPT, InstallCheck.face("42", null, old, old))
    }

    @Test
    fun `a face is current when the list read after the switch says so, or without one when the band does`() {
        val switched = listOf(face("1"), face("42").copy(current = true))
        assertTrue(InstallCheck.isCurrent("42", confirmed = false, after = switched), "the list decides over a lost answer")
        assertFalse(InstallCheck.isCurrent("42", confirmed = true, after = withNew), "and over the band's yes")
        assertFalse(InstallCheck.isCurrent("1", confirmed = true, after = switched))
        assertTrue(InstallCheck.isCurrent("42", confirmed = true, after = null))
        assertFalse(InstallCheck.isCurrent("42", confirmed = false, after = null))
    }

    private fun app(version: Int?) = BandApp("com.example.timer", "Timer", version, true, null)
    private fun check(code: Int?, before: List<BandApp>?, after: List<BandApp>?, sent: Int = 2) =
        InstallCheck.app("com.example.timer", sent, code, before, after)

    @Test
    fun `a same-version reinstall without a result is unconfirmed`() {
        // The old copy in the list looks just like the new one.
        assertEquals(Verdict.UNCONFIRMED, check(null, listOf(app(2)), listOf(app(2))))
        // Nor does a list without versions show anything.
        assertEquals(Verdict.UNCONFIRMED, check(null, listOf(app(1)), listOf(app(null))))
        assertEquals(Verdict.UNCONFIRMED, check(null, listOf(app(null)), listOf(app(2))))
        // No list before the install: no change to see.
        assertEquals(Verdict.UNCONFIRMED, check(null, null, listOf(app(2))))
        // No list after it either.
        assertEquals(Verdict.UNCONFIRMED, check(null, listOf(app(1)), null))
    }

    @Test
    fun `a failure result stands, even when the first list only comes after it`() {
        assertEquals(Verdict.REFUSED, check(QuickApps.INSTALL_SIGNATURE_FAILED, null, listOf(app(2))))
        assertEquals(Verdict.REFUSED, check(QuickApps.INSTALL_FAILED, listOf(app(1)), listOf(app(2))))
        assertEquals(Verdict.REFUSED, check(QuickApps.INSTALL_FAILED, emptyList(), listOf(app(2))))
    }

    @Test
    fun `a v1 to v2 update is confirmed by the result or by the change`() {
        assertEquals(Verdict.INSTALLED, check(QuickApps.INSTALL_OK, listOf(app(1)), listOf(app(2))))
        assertEquals(Verdict.INSTALLED, check(null, listOf(app(1)), listOf(app(2))), "no result, but the list changed to the version sent")
        assertEquals(Verdict.INSTALLED, check(null, emptyList(), listOf(app(2))), "a new app")
        assertEquals(Verdict.INSTALLED, check(QuickApps.INSTALL_OK, listOf(app(1)), null), "no current list: the result stands")
        assertEquals(Verdict.INSTALLED, check(QuickApps.INSTALL_OK, null, listOf(app(null))), "a list without versions can't contradict it")
        // A current list can take a success back.
        assertEquals(Verdict.OTHER_VERSION, check(QuickApps.INSTALL_OK, listOf(app(1)), listOf(app(1))))
        assertEquals(Verdict.NOT_KEPT, check(QuickApps.INSTALL_OK, listOf(app(1)), emptyList()))
        assertEquals(Verdict.OTHER_VERSION, check(null, listOf(app(1)), listOf(app(1))))
    }
}
