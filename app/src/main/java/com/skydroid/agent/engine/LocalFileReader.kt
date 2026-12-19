package com.skydroid.agent.engine

import android.content.ContentUris
import android.content.Context
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.util.zip.Inflater

/**
 * Reads local TXT, CSV, and PDF documents directly via ContentResolver without scrolling
 * through viewer UIs. Enforces strict content:// URI scoping and a 64 KB output ceiling
 * to preserve the <80 MB RAM budget.
 */
class LocalFileReader(private val context: Context) {

    fun readLocalFile(uriOrQuery: String): JSONObject {
        val trimmed = uriOrQuery.trim()
        if (trimmed.isBlank()) {
            return error("Provide a content:// URI or a filename query.")
        }

        val targetUri: Uri? = if (trimmed.startsWith("content://", ignoreCase = true)) {
            Uri.parse(trimmed)
        } else {
            findDocumentInMediaStore(trimmed)
        }

        if (targetUri == null) {
            return error("No matching readable document found for '$trimmed'. You can also attach a file from the Control Deck.")
        }

        val mimeType = context.contentResolver.getType(targetUri).orEmpty().lowercase()
        val lowerRef = targetUri.toString().lowercase()
        val isPdf = mimeType.contains("pdf") || lowerRef.endsWith(".pdf")

        return try {
            if (isPdf) {
                readPdfContent(targetUri)
            } else {
                readPlainTextContent(targetUri)
            }
        } catch (e: SecurityException) {
            error("Permission denied reading URI. Ask user to pick the document via Android file picker.")
        } catch (e: Exception) {
            error("Failed reading document: ${e.message}")
        }
    }

    private fun readPlainTextContent(uri: Uri): JSONObject {
        val text = context.contentResolver.openInputStream(uri)?.use { stream ->
            readBoundedBytes(stream, MAX_TEXT_BYTES).toString(Charsets.UTF_8)
        } ?: return error("Unable to open stream for document.")

        return JSONObject()
            .put("ok", true)
            .put("uri", uri.toString())
            .put("char_count", text.length)
            .put("content", text.take(MAX_RETURN_CHARS))
    }

    private fun readPdfContent(uri: Uri): JSONObject {
        val rawBytes = context.contentResolver.openInputStream(uri)?.use { stream ->
            readBoundedBytes(stream, MAX_PDF_BYTES)
        } ?: return error("Unable to open PDF stream.")

        val extractedText = extractTextFromPdfBytes(rawBytes)
        val pageCount = countPdfPages(uri)

        return if (extractedText.isNotBlank()) {
            JSONObject()
                .put("ok", true)
                .put("uri", uri.toString())
                .put("pages", pageCount)
                .put("content", extractedText.take(MAX_RETURN_CHARS))
        } else {
            JSONObject()
                .put("ok", true)
                .put("uri", uri.toString())
                .put("pages", pageCount)
                .put(
                    "content",
                    "PDF opened ($pageCount pages), but no embedded text stream was detected (likely scanned image PDF)."
                )
        }
    }

    private fun countPdfPages(uri: Uri): Int {
        return try {
            context.contentResolver.openFileDescriptor(uri, "r")?.use { pfd ->
                PdfRenderer(pfd).use { renderer -> renderer.pageCount }
            } ?: 0
        } catch (_: Exception) {
            0
        }
    }

    /**
     * Lightweight pure-Kotlin PDF text extractor supporting uncompressed and FlateDecode streams.
     * Avoids bundling heavy 15+ MB PDF libraries while keeping RAM minimal.
     */
    private fun extractTextFromPdfBytes(bytes: ByteArray): String {
        val latin = String(bytes, Charsets.ISO_8859_1)
        val output = StringBuilder()

        // Extract plain text operators directly
        collectPdfTextOperators(latin, output)

        // Decompress FlateDecode streams and extract text operators
        val streamRegex = Regex("stream\\r?\\n([\\s\\S]*?)\\r?\\nendstream")
        streamRegex.findAll(latin).take(40).forEach { match ->
            if (output.length >= MAX_RETURN_CHARS) return@forEach
            val streamBytes = match.groupValues[1].toByteArray(Charsets.ISO_8859_1)
            val inflated = tryInflate(streamBytes) ?: return@forEach
            collectPdfTextOperators(String(inflated, Charsets.ISO_8859_1), output)
        }

        return output.toString().replace(Regex("\\s+"), " ").trim()
    }

    private fun collectPdfTextOperators(content: String, out: StringBuilder) {
        val btEtRegex = Regex("BT([\\s\\S]*?)ET")
        val parenTextRegex = Regex("\\(([^()\\\\]*(?:\\\\.[^()\\\\]*)*)\\)")
        btEtRegex.findAll(content).forEach { block ->
            if (out.length >= MAX_RETURN_CHARS) return
            parenTextRegex.findAll(block.groupValues[1]).forEach { token ->
                val raw = token.groupValues[1]
                    .replace("\\n", "\n")
                    .replace("\\r", " ")
                    .replace("\\(", "(")
                    .replace("\\)", ")")
                    .replace("\\\\", "\\")
                if (raw.isNotBlank()) {
                    out.append(raw).append(' ')
                }
            }
        }
    }

    private fun tryInflate(data: ByteArray): ByteArray? {
        val inflater = Inflater()
        return try {
            inflater.setInput(data)
            val baos = ByteArrayOutputStream(minOf(data.size * 3, 65_536))
            val buffer = ByteArray(4096)
            var total = 0
            while (!inflater.finished() && total < 128 * 1024) {
                val count = inflater.inflate(buffer)
                if (count <= 0) break
                baos.write(buffer, 0, count)
                total += count
            }
            if (total > 0) baos.toByteArray() else null
        } catch (_: Exception) {
            null
        } finally {
            inflater.end()
        }
    }

    private fun findDocumentInMediaStore(query: String): Uri? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return null
        val collection = MediaStore.Downloads.EXTERNAL_CONTENT_URI
        val projection = arrayOf(
            MediaStore.Downloads._ID,
            MediaStore.Downloads.DISPLAY_NAME
        )
        val selection = "${MediaStore.Downloads.DISPLAY_NAME} LIKE ?"
        val selectionArgs = arrayOf("%$query%")
        return try {
            context.contentResolver.query(
                collection,
                projection,
                selection,
                selectionArgs,
                "${MediaStore.Downloads.DATE_MODIFIED} DESC"
            )?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val id = cursor.getLong(0)
                    ContentUris.withAppendedId(collection, id)
                } else {
                    null
                }
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun readBoundedBytes(stream: InputStream, limit: Int): ByteArray {
        val baos = ByteArrayOutputStream()
        val buf = ByteArray(4096)
        var total = 0
        while (total < limit) {
            val read = stream.read(buf, 0, minOf(buf.size, limit - total))
            if (read <= 0) break
            baos.write(buf, 0, read)
            total += read
        }
        return baos.toByteArray()
    }

    private fun error(message: String): JSONObject =
        JSONObject().put("ok", false).put("error", message)

    companion object {
        private const val MAX_TEXT_BYTES = 64 * 1024
        private const val MAX_PDF_BYTES = 2 * 1024 * 1024
        private const val MAX_RETURN_CHARS = 12_000
    }
}
