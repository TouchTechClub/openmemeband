package club.touchtech.openmemeband.protocol.features

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull

class FaceStoreTest {
    private val host = "store.omb.touchtech.club"
    private val sha = "AB".repeat(32)

    private fun request(
        bandId: String = "\"712345678\"",
        file: String = "\"https://$host/f/ver_1/face.face\"",
        sha256: String = "\"$sha\"",
    ) = """{"slug":"glacier","versionId":"ver_1","bandId":$bandId,"previousBandIds":["712345001","bad","712345678"],
        "file":$file,"sha256":$sha256,"name":"Glacier","preview":null}"""

    @Test
    fun `parses an install request`() {
        val r = FaceStore.parseInstall(request(), host)!!
        assertEquals("glacier", r.slug)
        assertEquals("ver_1", r.versionId)
        assertEquals("712345678", r.bandId)
        assertEquals(listOf("712345001"), r.previousBandIds)
        assertEquals(sha.lowercase(), r.sha256)
        assertEquals("Glacier", r.name)
    }

    @Test
    fun `reads the face build, taking a missing one as the Band 10 build`() {
        val old = FaceStore.parseInstall(request(), host)!!
        assertNull(old.target)
        assertEquals(FaceStore.DEFAULT_TARGET, old.build)
        val watch = FaceStore.parseInstall(request().replace("\"preview\":null", "\"preview\":null,\"target\":\"watch-432x514\""), host)!!
        assertEquals("watch-432x514", watch.build)
        assertNull(FaceStore.parseInstall(request().replace("\"preview\":null", "\"preview\":null,\"target\":\"../x\""), host))
        assertNull(FaceStore.parseInstall(request().replace("\"preview\":null", "\"preview\":null,\"target\":7"), host))
    }

    @Test
    fun `a missing sha is refused`() {
        assertNull(FaceStore.parseInstall(request(sha256 = "null"), host))
        val noSha = request().replace(Regex(""""sha256":"[0-9a-fA-F]+","""), "")
        assertFalse(noSha.contains("sha256"))
        assertNull(FaceStore.parseInstall(noSha, host))
    }

    @Test
    fun `rejects unsafe requests`() {
        assertNull(FaceStore.parseInstall(request(bandId = "\"12345\""), host))
        assertNull(FaceStore.parseInstall(request(file = "\"http://$host/f/face.face\""), host))
        assertNull(FaceStore.parseInstall(request(file = "\"https://$host.evil.com/f/face.face\""), host))
        assertNull(FaceStore.parseInstall(request(sha256 = "\"abc\""), host))
        assertNull(FaceStore.parseInstall("not json", host))
    }

    @Test
    fun `old versions to remove are only removable, not current`() {
        val band = listOf(
            WatchFace("712345678", "new", current = true, canRemove = true),
            WatchFace("712345001", "v1", current = false, canRemove = true),
            WatchFace("712345002", "v2", current = true, canRemove = true),
            WatchFace("712345003", "v3", current = false, canRemove = false),
            WatchFace("999999999", "other", current = false, canRemove = true),
        )
        assertEquals(listOf("712345001"), FaceStore.oldVersionsToRemove(listOf("712345001", "712345002", "712345003"), band))
    }

    @Test
    fun `store pages open from the app link and the deep link`() {
        assertEquals("/", FaceStore.storePage("https://$host", host))
        assertEquals("/", FaceStore.storePage("https://$host/", host))
        assertEquals("/", FaceStore.storePage("openmemeband://store", host))
        assertEquals("/faces/glacier", FaceStore.storePage("https://$host/faces/glacier", host))
        assertEquals("/faces/glacier", FaceStore.storePage("https://$host:443/faces/glacier#top", host))
        assertEquals("/u/ana?tab=faces", FaceStore.storePage("  openmemeband://store/u/ana?tab=faces ", host))
        assertEquals("/faces/caf%C3%A9", FaceStore.storePage("https://$host/faces/caf%C3%A9", host))
    }

    @Test
    fun `other store paths are not pages`() {
        assertNull(FaceStore.storePage("https://$host/claim", host))
        assertNull(FaceStore.storePage("https://$host/faces", host))
        assertNull(FaceStore.storePage("https://$host/files/ver_1/face.face", host))
        assertNull(FaceStore.storePage("openmemeband://elsewhere/faces/glacier", host))
    }

    @Test
    fun `parent and empty segments are refused however they are written`() {
        for (path in listOf(
            "/faces/../claim",
            "/faces/%2e%2e/claim",
            "/faces/%2E%2E/claim",
            "/faces/.%2e/claim",
            "/faces/%2e./claim",
            "/faces/./glacier",
            "/faces/%2e/glacier",
            "/faces//glacier",
            "/faces/a%2fb",
            "/faces/a%5Cb",
            "/faces/a%00b",
            "/faces/a%0Ab",
            "/faces/%zz",
            "/u/..",
        )) {
            assertNull(FaceStore.storePage("https://$host$path", host), path)
            assertNull(FaceStore.storePage("openmemeband://store$path", host), path)
        }
    }

    @Test
    fun `other hosts, ports and schemes are not the store`() {
        assertNull(FaceStore.storePage("https://$host:8443/faces/glacier", host))
        assertNull(FaceStore.storePage("http://$host/faces/glacier", host))
        assertNull(FaceStore.storePage("https://evil.example/faces/glacier", host))
        assertNull(FaceStore.storePage("https://$host.evil.example/faces/glacier", host))
        assertNull(FaceStore.storePage("https://user@$host/faces/glacier", host))
        assertNull(FaceStore.storePage("openmemeband://store:1/faces/glacier", host))
        assertNull(FaceStore.storePage("not a link", host))
        assertNull(FaceStore.storePage("https://$host/faces/a b", host))
    }
}
