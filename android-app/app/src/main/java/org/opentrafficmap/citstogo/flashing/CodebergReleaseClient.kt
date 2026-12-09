package org.opentrafficmap.citstogo.flashing

import org.json.JSONArray
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import java.nio.charset.StandardCharsets
import java.security.MessageDigest

data class ReleaseAsset(val name: String, val url: String, val size: Long)

/** A published release with the assets that can be downloaded from codeberg.org. */
data class FirmwareRelease(val tag: String, val assets: Map<String, ReleaseAsset>) {
    val manifest: ReleaseAsset? get() = assets[FirmwareCatalogs.MANIFEST_NAME]
    val checksums: ReleaseAsset? get() = assets[CHECKSUMS_NAME]
    val legacyFirmware: ReleaseAsset? get() = assets["CITS-to-go-firmware-v${tag.removePrefix("v")}.bin"]

    companion object {
        const val CHECKSUMS_NAME = "SHA256sum.txt"
    }
}

object CodebergReleaseParser {
    /** Releases that offer a firmware manifest, or the older firmware and checksum file pair. */
    fun parseReleases(json: String): List<FirmwareRelease> {
        val releases = JSONArray(json)
        val result = mutableListOf<FirmwareRelease>()
        for (index in 0 until releases.length()) {
            val release = releases.getJSONObject(index)
            if (release.optBoolean("draft") || release.optBoolean("prerelease")) continue
            buildRelease(release)?.let(result::add)
        }
        return result
    }

    fun findForVersion(json: String, version: String): FirmwareRelease? =
        parseReleases(json).firstOrNull { it.tag.removePrefix("v") == version }

    fun findLatest(json: String): FirmwareRelease? = parseReleases(json).firstOrNull()

    private fun buildRelease(release: org.json.JSONObject): FirmwareRelease? {
        val tag = release.optString("tag_name")
        if (tag.isBlank()) return null
        val assetArray = release.optJSONArray("assets") ?: return null
        val assets = buildMap {
            for (assetIndex in 0 until assetArray.length()) {
                val asset = assetArray.getJSONObject(assetIndex)
                val name = asset.optString("name")
                val url = asset.optString("browser_download_url")
                if (name.isNotBlank() && isTrustedCodebergDownload(url)) {
                    put(name, ReleaseAsset(name, url, asset.optLong("size", -1L)))
                }
            }
        }
        val parsed = FirmwareRelease(tag, assets)
        val flashable = parsed.manifest != null || (parsed.legacyFirmware != null && parsed.checksums != null)
        return parsed.takeIf { flashable }
    }

    fun expectedSha256(manifest: String, firmwareName: String): String? =
        manifest.lineSequence().map { it.trim() }.firstNotNullOfOrNull { line ->
            val parts = line.split(Regex("\\s+"), limit = 2)
            val name = parts.getOrNull(1)?.removePrefix("*")
            parts.getOrNull(0)?.lowercase()?.takeIf {
                name == firmwareName && it.matches(Regex("[0-9a-f]{64}"))
            }
        }

    private fun isTrustedCodebergDownload(value: String): Boolean = runCatching {
        val uri = URI(value)
        uri.scheme == "https" && uri.host == "codeberg.org"
    }.getOrDefault(false)
}

class CodebergReleaseClient {
    fun listReleases(onStatus: (String) -> Unit = {}): List<FirmwareRelease> {
        onStatus("Requesting the Codeberg release list…")
        val json = download(
            RELEASES_URL,
            MAX_RELEASE_JSON_BYTES,
        ).toString(StandardCharsets.UTF_8)
        val releases = CodebergReleaseParser.parseReleases(json)
        if (releases.isEmpty()) throw IOException("No downloadable firmware releases were found")
        onStatus("Loaded ${releases.size} firmware release${if (releases.size == 1) "" else "s"}.")
        return releases
    }

    /** The images a release offers. Only the selected release's manifest is fetched. */
    fun loadCatalog(release: FirmwareRelease): FirmwareCatalog {
        val manifest = release.manifest ?: return FirmwareCatalogs.legacy(release)
        val json = download(manifest.url, MAX_MANIFEST_BYTES).toString(StandardCharsets.UTF_8)
        return FirmwareCatalogs.fromManifest(release, json)
    }

    fun downloadAndVerify(
        image: FirmwareImage,
        onProgress: (Float) -> Unit = {},
        onStatus: (String) -> Unit = {},
    ): ByteArray {
        if (image.size !in 1..MAX_FIRMWARE_BYTES) {
            throw IOException("Firmware artifact has an invalid size")
        }
        val expected = image.sha256 ?: run {
            onStatus("Downloading ${FirmwareRelease.CHECKSUMS_NAME}…")
            val checksums = image.checksumsUrl ?: throw IOException("The release has no checksum for ${image.fileName}")
            val text = download(checksums, MAX_CHECKSUM_BYTES).toString(StandardCharsets.UTF_8)
            CodebergReleaseParser.expectedSha256(text, image.fileName)
                ?: throw IOException("${FirmwareRelease.CHECKSUMS_NAME} does not contain ${image.fileName}")
        }
        onStatus("Downloading ${image.fileName} (${formatFirmwareSize(image.size)})…")
        val firmware = download(image.url, MAX_FIRMWARE_BYTES, onProgress)
        if (firmware.size.toLong() != image.size) {
            throw IOException("Firmware download size does not match the release")
        }
        onStatus("Verifying SHA-256 checksum…")
        val actual = MessageDigest.getInstance("SHA-256").digest(firmware).toHex()
        if (!actual.equals(expected, ignoreCase = true)) {
            throw IOException("Firmware SHA-256 verification failed")
        }
        onStatus("Checksum verified.")
        return firmware
    }

    private fun download(
        url: String,
        maximumBytes: Long,
        onProgress: (Float) -> Unit = {},
    ): ByteArray {
        requireTrustedUrl(url)
        val connection = URL(url).openConnection() as HttpURLConnection
        connection.instanceFollowRedirects = false
        connection.connectTimeout = 15_000
        connection.readTimeout = 30_000
        connection.setRequestProperty("Accept", "application/json, application/octet-stream, text/plain")
        connection.setRequestProperty("User-Agent", "CITS-to-go-Android")
        try {
            val status = connection.responseCode
            if (status in 300..399) {
                val redirect = connection.getHeaderField("Location") ?: throw IOException("Invalid download redirect")
                return download(resolveRedirect(url, redirect), maximumBytes, onProgress)
            }
            if (status !in 200..299) throw IOException("Codeberg returned HTTP $status")
            val declaredLength = connection.contentLengthLong
            if (declaredLength > maximumBytes) throw IOException("Download is too large")
            val output = ByteArrayOutputStream()
            connection.inputStream.use { input ->
                val buffer = ByteArray(16 * 1024)
                var total = 0L
                while (true) {
                    val read = input.read(buffer)
                    if (read < 0) break
                    total += read
                    if (total > maximumBytes) throw IOException("Download is too large")
                    output.write(buffer, 0, read)
                    if (declaredLength > 0) onProgress((total.toFloat() / declaredLength).coerceIn(0f, 1f))
                }
            }
            return output.toByteArray()
        } finally {
            connection.disconnect()
        }
    }

    private fun resolveRedirect(source: String, redirect: String): String =
        URI(source).resolve(redirect).toString().also(::requireTrustedUrl)

    private fun requireTrustedUrl(value: String) {
        val uri = runCatching { URI(value) }.getOrNull()
        if (uri?.scheme != "https" || uri.host != "codeberg.org") {
            throw IOException("Refusing a download outside codeberg.org")
        }
    }

    companion object {
        const val RELEASES_URL = "https://codeberg.org/api/v1/repos/sascha8a/cits-to-go/releases?limit=50"
        const val MAX_FIRMWARE_BYTES = 16L * 1024L * 1024L
        private const val MAX_RELEASE_JSON_BYTES = 2L * 1024L * 1024L
        private const val MAX_CHECKSUM_BYTES = 64L * 1024L
        private const val MAX_MANIFEST_BYTES = 256L * 1024L
    }
}

private fun ByteArray.toHex(): String = joinToString("") { "%02x".format(it.toInt() and 0xff) }
