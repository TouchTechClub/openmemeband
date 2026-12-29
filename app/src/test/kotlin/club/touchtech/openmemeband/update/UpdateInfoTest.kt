package club.touchtech.openmemeband.update

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class UpdateInfoTest {
    private fun build(code: Long) = UpdateInfo(code, "0.0.24-alpha$code", "https://example.com/$code.apk", "0".repeat(64), 1)

    @Test
    fun `an offer gives way only to a newer build`() {
        val offered = build(207)
        assertEquals(build(209), offered.orNewer(build(209)))
        assertEquals(offered, offered.orNewer(build(206)))
        assertEquals(offered, offered.orNewer(offered.copy(url = "https://example.com/other.apk")))
    }

    @Test
    fun `an offer stays when the check finds nothing`() {
        assertEquals(build(207), build(207).orNewer(null))
    }
}
