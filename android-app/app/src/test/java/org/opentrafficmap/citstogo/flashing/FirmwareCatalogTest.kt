package org.opentrafficmap.citstogo.flashing

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class FirmwareCatalogTest {
    private val sha = "a".repeat(64)

    private fun asset(name: String, size: Long = 1000) =
        name to ReleaseAsset(name, "https://codeberg.org/dl/$name", size)

    private val release = FirmwareRelease(
        "v3.0.0",
        mapOf(
            asset("CITS-to-go-firmware-v3.0.0.bin"),
            asset("CITS-to-go-firmware-waveshare-c5-zero-v3.0.0.bin", 500),
            asset("SHA256sum.txt"),
            asset("firmware-manifest.json"),
        ),
    )

    private fun manifest(schema: Int = 1, images: String) = """
        {"schema":$schema,
         "boards":[{"id":"xiao-esp32c5","name":"XIAO"},{"id":"waveshare-c5-zero","name":"Waveshare","note":"n","experimental":true},{"id":"unused","name":"Unused"}],
         "images":[$images]}
    """.trimIndent()

    private fun image(board: String, file: String, sha256: String = sha, chip: String = "esp32c5") =
        """{"firmware":"cits-to-go","name":"CITS-to-go","description":"d","board":"$board","chip":"$chip","file":"$file","size":1,"sha256":"$sha256"}"""

    @Test
    fun readsBoardsAndImagesAndUsesTheReleaseAssetForTheDownload() {
        val catalog = FirmwareCatalogs.fromManifest(
            release,
            manifest(
                images = image("xiao-esp32c5", "CITS-to-go-firmware-v3.0.0.bin") + "," +
                    image("waveshare-c5-zero", "CITS-to-go-firmware-waveshare-c5-zero-v3.0.0.bin"),
            ),
        )

        assertEquals(listOf("xiao-esp32c5", "waveshare-c5-zero"), catalog.boards.map { it.id })
        assertTrue(catalog.boards[1].experimental)
        val waveshare = catalog.imagesFor("waveshare-c5-zero").single()
        assertEquals("https://codeberg.org/dl/CITS-to-go-firmware-waveshare-c5-zero-v3.0.0.bin", waveshare.url)
        assertEquals(500L, waveshare.size)
        assertEquals(sha, waveshare.sha256)
    }

    @Test
    fun skipsImagesThatCannotBeFlashedSafely() {
        val catalog = FirmwareCatalogs.fromManifest(
            release,
            manifest(
                images = listOf(
                    image("xiao-esp32c5", "CITS-to-go-firmware-v3.0.0.bin"),
                    image("xiao-esp32c5", "missing.bin"),
                    image("xiao-esp32c5", "CITS-to-go-firmware-v3.0.0.bin", chip = "esp32s3"),
                    image("xiao-esp32c5", "CITS-to-go-firmware-v3.0.0.bin", sha256 = "short"),
                    image("ghost", "CITS-to-go-firmware-v3.0.0.bin"),
                ).joinToString(","),
            ),
        )

        assertEquals(1, catalog.images.size)
        assertEquals(listOf("xiao-esp32c5"), catalog.boards.map { it.id })
    }

    @Test
    fun rejectsANewerSchemaWithAnUpdateHint() {
        val error = assertThrows(FirmwareCatalogException::class.java) {
            FirmwareCatalogs.fromManifest(release, manifest(schema = 2, images = image("xiao-esp32c5", "CITS-to-go-firmware-v3.0.0.bin")))
        }
        assertTrue(error.message!!.contains("newer version"))
    }

    @Test
    fun rejectsManifestsWithoutUsableImagesAndInvalidJson() {
        assertThrows(FirmwareCatalogException::class.java) { FirmwareCatalogs.fromManifest(release, manifest(images = "")) }
        assertThrows(FirmwareCatalogException::class.java) { FirmwareCatalogs.fromManifest(release, "not json") }
    }

    @Test
    fun olderReleasesBecomeASingleXiaoImageVerifiedByTheChecksumFile() {
        val catalog = FirmwareCatalogs.legacy(release)

        val image = catalog.images.single()
        assertEquals(FirmwareCatalogs.LEGACY_BOARD_ID, image.boardId)
        assertNull(image.sha256)
        assertEquals("https://codeberg.org/dl/SHA256sum.txt", image.checksumsUrl)
    }
}
