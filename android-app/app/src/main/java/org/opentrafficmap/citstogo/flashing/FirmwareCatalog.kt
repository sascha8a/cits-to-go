package org.opentrafficmap.citstogo.flashing

import org.json.JSONException
import org.json.JSONObject

/** A board a release can be flashed to. The app cannot detect it, so the user picks it. */
data class FirmwareBoard(
    val id: String,
    val name: String,
    val note: String = "",
    val experimental: Boolean = false,
)

/** One flashable image: a firmware built for one board. */
data class FirmwareImage(
    val firmwareId: String,
    val firmwareName: String,
    val description: String,
    val boardId: String,
    val fileName: String,
    val url: String,
    val size: Long,
    /** From the manifest. Null for releases that predate it, which are verified through [checksumsUrl]. */
    val sha256: String?,
    val checksumsUrl: String? = null,
)

/** What one release offers, as read from its `firmware-manifest.json` or synthesized for older releases. */
data class FirmwareCatalog(val boards: List<FirmwareBoard>, val images: List<FirmwareImage>) {
    fun imagesFor(boardId: String): List<FirmwareImage> = images.filter { it.boardId == boardId }
}

class FirmwareCatalogException(message: String) : Exception(message)

object FirmwareCatalogs {
    const val MANIFEST_NAME = "firmware-manifest.json"
    const val SUPPORTED_SCHEMA = 1
    const val SUPPORTED_CHIP = "esp32c5"
    const val LEGACY_BOARD_ID = "xiao-esp32c5"
    private const val LEGACY_FIRMWARE_ID = "cits-to-go"

    /**
     * Download URLs come only from the release's own assets, matched by file name, never from the manifest, so a
     * manifest cannot point the flasher outside the release.
     */
    fun fromManifest(release: FirmwareRelease, json: String): FirmwareCatalog {
        val root = try {
            JSONObject(json)
        } catch (error: JSONException) {
            throw FirmwareCatalogException("The release's firmware manifest is not valid")
        }
        if (root.optInt("schema", -1) != SUPPORTED_SCHEMA) {
            throw FirmwareCatalogException("This release needs a newer version of the app to flash")
        }
        val boards = buildList {
            val array = root.optJSONArray("boards")
            for (index in 0 until (array?.length() ?: 0)) {
                val board = array!!.optJSONObject(index) ?: continue
                val id = board.optString("id").takeIf { it.isNotBlank() } ?: continue
                add(FirmwareBoard(id, board.optString("name", id).ifBlank { id }, board.optString("note"), board.optBoolean("experimental")))
            }
        }
        val images = buildList {
            val array = root.optJSONArray("images")
            for (index in 0 until (array?.length() ?: 0)) {
                val entry = array!!.optJSONObject(index) ?: continue
                if (entry.optString("chip") != SUPPORTED_CHIP) continue
                val boardId = entry.optString("board")
                val asset = release.assets[entry.optString("file")] ?: continue
                val sha256 = entry.optString("sha256").lowercase().takeIf { it.matches(SHA256) } ?: continue
                if (boards.none { it.id == boardId } || asset.size <= 0) continue
                val firmwareId = entry.optString("firmware").ifBlank { continue }
                add(
                    FirmwareImage(
                        firmwareId = firmwareId,
                        firmwareName = entry.optString("name", firmwareId).ifBlank { firmwareId },
                        description = entry.optString("description"),
                        boardId = boardId,
                        fileName = asset.name,
                        url = asset.url,
                        size = asset.size,
                        sha256 = sha256,
                    ),
                )
            }
        }
        if (images.isEmpty()) throw FirmwareCatalogException("This release has no firmware for the ESP32-C5")
        val usedBoards = boards.filter { board -> images.any { it.boardId == board.id } }
        return FirmwareCatalog(usedBoards, images)
    }

    /** Releases before the manifest carry one XIAO image and a `SHA256sum.txt`. */
    fun legacy(release: FirmwareRelease): FirmwareCatalog {
        val firmware = release.legacyFirmware
        val checksums = release.checksums
        if (firmware == null || checksums == null) {
            throw FirmwareCatalogException("This release has no downloadable firmware")
        }
        return FirmwareCatalog(
            boards = listOf(FirmwareBoard(LEGACY_BOARD_ID, "Seeed Studio XIAO ESP32-C5")),
            images = listOf(
                FirmwareImage(
                    firmwareId = LEGACY_FIRMWARE_ID,
                    firmwareName = "CITS-to-go",
                    description = "",
                    boardId = LEGACY_BOARD_ID,
                    fileName = firmware.name,
                    url = firmware.url,
                    size = firmware.size,
                    sha256 = null,
                    checksumsUrl = checksums.url,
                ),
            ),
        )
    }

    private val SHA256 = Regex("[0-9a-f]{64}")
}
