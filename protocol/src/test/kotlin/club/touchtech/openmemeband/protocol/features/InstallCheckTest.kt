package club.touchtech.openmemeband.protocol.features

import club.touchtech.openmemeband.protocol.features.InstallCheck.Verdict
import kotlin.test.Test
import kotlin.test.assertEquals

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
}
