package club.touchtech.openmemeband.protocol.features

import club.touchtech.openmemeband.protocol.mifitness.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class FaceStoreTest {
    private val sha = "ab".repeat(32)

    private fun face(slug: String, extra: String = "", bandId: String = "712345678"): String = """
        {"slug":"$slug","name":"Face $slug","description":"A face","author":{"id":"pub_1","name":"Ana"},
         "tags":["minimal","Nature"],"license":"CC-BY-4.0","featured":false,"version":"1.0.0","versionId":"ver_$slug",
         "bandId":"$bandId","previousBandIds":["712345001","bad"],"styles":["Blue","Ember"],"hasAod":true,
         "size":2712345,"sha256":"$sha","file":"https://store.omb.touchtech.club/f/ver_$slug/face.face",
         "previews":["https://store.omb.touchtech.club/f/ver_$slug/preview-0.png","http://insecure/preview.png"],
         "aodPreview":null,"publishedAt":"2026-12-01T10:00:00Z","updatedAt":"2026-12-02T10:00:00Z"$extra}
    """.trimIndent()

    private fun index(vararg faces: String) = """{"formatVersion":1,"generatedAt":"2026-12-06T12:00:00Z","faces":[${faces.joinToString(",")}]}"""

    @Test
    fun `parses the index`() {
        val catalog = FaceStore.parseIndex(index(face("glacier")))!!
        assertEquals("2026-12-06T12:00:00Z", catalog.generatedAt)
        val f = catalog.faces.single()
        assertEquals("glacier", f.slug)
        assertEquals("Ana", f.authorName)
        assertEquals(listOf("Blue", "Ember"), f.styles)
        assertEquals(listOf("712345001"), f.previousBandIds)
        assertEquals(1, f.previews.size, "plain http previews are dropped")
        assertNull(f.aodPreview)
        assertEquals(2712345L, f.size)
        assertTrue(f.hasAod)
    }

    @Test
    fun `rejects newer formats and junk`() {
        assertNull(FaceStore.parseIndex("""{"formatVersion":2,"faces":[]}"""))
        assertNull(FaceStore.parseIndex("not json"))
        assertNull(FaceStore.parseIndex("""{"faces":[]}"""))
        assertEquals(0, FaceStore.parseIndex(index())!!.faces.size)
    }

    @Test
    fun `skips unsafe or incomplete faces`() {
        val badId = face("a", bandId = "12345")
        val badFile = face("b").replace("https://store.omb.touchtech.club/f/ver_b/face.face", "http://evil/face.face")
        val badSha = face("c").replace(sha, "1234")
        val tooBig = face("d").replace("2712345", "99999999999")
        val good = face("e")
        val dupe = face("e")
        val faces = FaceStore.parseIndex(index(badId, badFile, badSha, tooBig, good, dupe))!!.faces
        assertEquals(listOf("e"), faces.map { it.slug })
    }

    @Test
    fun `featured first, then newest`() {
        val old = face("old").replace("2026-12-02T10", "2026-11-01T10")
        val new = face("new").replace("2026-12-02T10", "2026-12-05T10")
        val feat = face("feat", extra = "").replace("\"featured\":false", "\"featured\":true").replace("2026-12-02T10", "2026-10-01T10")
        val sorted = FaceStore.sorted(FaceStore.parseIndex(index(old, new, feat))!!.faces)
        assertEquals(listOf("feat", "new", "old"), sorted.map { it.slug })
    }

    @Test
    fun `install state follows the band`() {
        val f = FaceStore.parseIndex(index(face("g")))!!.faces.single()
        assertEquals(StoreInstallState.NOT_INSTALLED, FaceStore.state(f, emptyList()))
        assertEquals(StoreInstallState.INSTALLED, FaceStore.state(f, listOf("712345678", "712345001")))
        assertEquals(StoreInstallState.UPDATE, FaceStore.state(f, listOf("712345001")))
    }

    @Test
    fun `old versions to remove are only removable, not current`() {
        val f = FaceStore.parseIndex(index(face("g").replace("\"712345001\",\"bad\"", "\"712345001\",\"712345002\",\"712345003\"")))!!.faces.single()
        val band = listOf(
            WatchFace("712345678", "new", current = true, canRemove = true),
            WatchFace("712345001", "v1", current = false, canRemove = true),
            WatchFace("712345002", "v2", current = true, canRemove = true),
            WatchFace("712345003", "v3", current = false, canRemove = false),
            WatchFace("999999999", "other", current = false, canRemove = true),
        )
        assertEquals(listOf("712345001"), FaceStore.oldVersionsToRemove(f.previousBandIds, band))
    }

    @Test
    fun `search and tags`() {
        val faces = FaceStore.parseIndex(index(face("a"), face("b").replace("\"minimal\",", "")))!!.faces
        assertTrue(FaceStore.matches(faces[0], "ana", null))
        assertTrue(FaceStore.matches(faces[0], "", "MINIMAL"))
        assertFalse(FaceStore.matches(faces[1], "", "minimal"))
        assertFalse(FaceStore.matches(faces[0], "zzz", null))
        assertEquals(listOf("nature", "minimal"), FaceStore.topTags(faces))
    }

    @Test
    fun `report body is valid JSON`() {
        val body = FaceStore.reportBody("ver_1", StoreReportReason.IP_BRAND, " says \"hi\"\n" + "x".repeat(600))
        val o = Json.obj(body)!!
        assertEquals("ver_1", o["versionId"])
        assertEquals("ip_brand", o["reason"])
        assertEquals(FaceStore.NOTE_MAX, (o["note"] as String).length)
        assertFalse("note" in Json.obj(FaceStore.reportBody("v", StoreReportReason.OTHER, "  "))!!)
    }
}
