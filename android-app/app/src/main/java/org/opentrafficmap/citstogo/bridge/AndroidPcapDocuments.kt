package org.opentrafficmap.citstogo.bridge

import android.content.ContentResolver
import android.net.Uri
import android.provider.DocumentsContract
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.logging.Level
import java.util.logging.Logger

/** Provider calls are blocking and are invoked only by the replay/recording workers. */
internal class AndroidPcapDocuments(private val resolver: ContentResolver) {
    private val logger = Logger.getLogger(javaClass.name)

    fun openReplay(uri: String): InputStream =
        requireNotNull(resolver.openInputStream(Uri.parse(uri))) { "Could not open PCAP" }

    fun openRecording(uri: String): OutputStream = openOutput(Uri.parse(uri))

    fun createRecording(treeUri: String, fileName: String): OutputStream {
        val tree = Uri.parse(treeUri)
        val parent = DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))
        val document = create(parent, fileName, AutoRecording.MIME_TYPE)
            ?: create(parent, fileName, "application/octet-stream")
            ?: throw IOException("Could not create auto PCAP in ${AutoRecording.folderLabel(treeUri)}")
        return openOutput(document)
    }

    private fun create(parent: Uri, name: String, mimeType: String): Uri? =
        runCatching { DocumentsContract.createDocument(resolver, parent, mimeType, name) }
            .onFailure { logger.log(Level.WARNING, "Auto PCAP create failed", it) }
            .getOrNull()

    private fun openOutput(uri: Uri): OutputStream =
        requireNotNull(resolver.openOutputStream(uri, "w")) { "Could not open output stream" }
}
