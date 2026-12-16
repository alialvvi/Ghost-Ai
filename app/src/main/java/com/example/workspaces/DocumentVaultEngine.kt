package com.example.workspaces

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Paint
import android.graphics.pdf.PdfDocument
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.provider.OpenableColumns
import org.xmlpull.v1.XmlPullParser
import org.xmlpull.v1.XmlPullParserFactory
import java.io.ByteArrayInputStream
import java.io.InputStreamReader
import java.util.zip.ZipInputStream

data class ImportedDocument(
    val fileName: String,
    val mimeType: String,
    val extractedText: String,
    val pdfPreviewBitmap: Bitmap? = null,
    val pageCount: Int = 1
)

object DocumentVaultEngine {

    fun inspectDocument(context: Context, uri: Uri): ImportedDocument {
        val resolver = context.contentResolver
        val mime = resolver.getType(uri).orEmpty()
        val name = resolveFileName(context, uri)
        val lower = name.lowercase()

        return when {
            mime.contains("pdf") || lower.endsWith(".pdf") -> inspectPdf(context, uri, name, mime)
            lower.endsWith(".docx") || mime.contains("wordprocessingml") -> {
                val text = extractDocxText(context, uri)
                ImportedDocument(name, mime, text.ifBlank { "No readable text found inside DOCX." })
            }
            lower.endsWith(".xlsx") || mime.contains("spreadsheetml") -> {
                val text = extractXlsxText(context, uri)
                ImportedDocument(name, mime, text.ifBlank { "No readable cells found inside XLSX." })
            }
            else -> {
                val text = resolver.openInputStream(uri)?.use { stream ->
                    stream.bufferedReader().readText().take(25_000)
                }.orEmpty()
                ImportedDocument(name, mime, text.ifBlank { "Document is empty or uses a binary format." })
            }
        }
    }

    private fun inspectPdf(context: Context, uri: Uri, name: String, mime: String): ImportedDocument {
        var preview: Bitmap? = null
        var pages = 0
        context.contentResolver.openFileDescriptor(uri, "r")?.use { pfd ->
            PdfRenderer(pfd).use { renderer ->
                pages = renderer.pageCount
                if (pages > 0) {
                    renderer.openPage(0).use { page ->
                        val bmp = Bitmap.createBitmap(
                            (page.width * 2).coerceAtMost(1400),
                            (page.height * 2).coerceAtMost(2000),
                            Bitmap.Config.ARGB_8888
                        )
                        bmp.eraseColor(Color.WHITE)
                        page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                        preview = bmp
                    }
                }
            }
        }
        return ImportedDocument(
            fileName = name,
            mimeType = mime,
            extractedText = "PDF Document loaded ($pages page${if (pages == 1) "" else "s"}). Page 1 rendered for AI vision extraction & summary.",
            pdfPreviewBitmap = preview,
            pageCount = pages
        )
    }

    fun writePdfToUri(context: Context, uri: Uri, title: String, body: String): Boolean {
        val doc = PdfDocument()
        return try {
            val pageInfo = PdfDocument.PageInfo.Builder(595, 842, 1).create()
            val page = doc.startPage(pageInfo)
            val canvas = page.canvas

            val titlePaint = Paint().apply {
                color = Color.BLACK
                textSize = 18f
                isFakeBoldText = true
            }
            val bodyPaint = Paint().apply {
                color = Color.DKGRAY
                textSize = 12f
            }

            canvas.drawText(title.take(70), 40f, 56f, titlePaint)

            var y = 92f
            val lines = body.lines().flatMap { line ->
                line.chunked(78).ifEmpty { listOf("") }
            }
            for (line in lines.take(46)) {
                canvas.drawText(line, 40f, y, bodyPaint)
                y += 16f
            }

            doc.finishPage(page)
            context.contentResolver.openOutputStream(uri)?.use { out ->
                doc.writeTo(out)
            }
            true
        } catch (_: Exception) {
            false
        } finally {
            doc.close()
        }
    }

    private fun extractDocxText(context: Context, uri: Uri): String {
        val sb = StringBuilder()
        context.contentResolver.openInputStream(uri)?.use { raw ->
            ZipInputStream(raw).use { zip ->
                var entry = zip.nextEntry
                while (entry != null) {
                    if (entry.name == "word/document.xml") {
                        val bytes = zip.readBytes()
                        val parser = XmlPullParserFactory.newInstance().newPullParser()
                        parser.setInput(InputStreamReader(ByteArrayInputStream(bytes)))
                        var event = parser.eventType
                        while (event != XmlPullParser.END_DOCUMENT) {
                            if (event == XmlPullParser.TEXT) {
                                sb.append(parser.text)
                            } else if (event == XmlPullParser.END_TAG && parser.name == "p") {
                                sb.append('\n')
                            }
                            event = parser.next()
                        }
                        break
                    }
                    entry = zip.nextEntry
                }
            }
        }
        return sb.toString().trim().take(25_000)
    }

    private fun extractXlsxText(context: Context, uri: Uri): String {
        val sharedStrings = mutableListOf<String>()
        var sheetXml: ByteArray? = null

        context.contentResolver.openInputStream(uri)?.use { raw ->
            ZipInputStream(raw).use { zip ->
                var entry = zip.nextEntry
                while (entry != null) {
                    when (entry.name) {
                        "xl/sharedStrings.xml" -> {
                            val bytes = zip.readBytes()
                            val parser = XmlPullParserFactory.newInstance().newPullParser()
                            parser.setInput(InputStreamReader(ByteArrayInputStream(bytes)))
                            var event = parser.eventType
                            val cellBuf = StringBuilder()
                            while (event != XmlPullParser.END_DOCUMENT) {
                                when (event) {
                                    XmlPullParser.START_TAG -> if (parser.name == "si") cellBuf.clear()
                                    XmlPullParser.TEXT -> cellBuf.append(parser.text)
                                    XmlPullParser.END_TAG -> if (parser.name == "si") sharedStrings.add(cellBuf.toString())
                                }
                                event = parser.next()
                            }
                        }
                        "xl/worksheets/sheet1.xml" -> {
                            sheetXml = zip.readBytes()
                        }
                    }
                    entry = zip.nextEntry
                }
            }
        }

        val bytes = sheetXml ?: return ""
        val out = StringBuilder()
        val parser = XmlPullParserFactory.newInstance().newPullParser()
        parser.setInput(InputStreamReader(ByteArrayInputStream(bytes)))
        var event = parser.eventType
        var isShared = false
        var currentVal = ""
        while (event != XmlPullParser.END_DOCUMENT) {
            when (event) {
                XmlPullParser.START_TAG -> {
                    if (parser.name == "c") {
                        isShared = parser.getAttributeValue(null, "t") == "s"
                    } else if (parser.name == "row") {
                        if (out.isNotEmpty()) out.append('\n')
                    }
                }
                XmlPullParser.TEXT -> currentVal = parser.text.orEmpty()
                XmlPullParser.END_TAG -> {
                    if (parser.name == "v") {
                        val resolved = if (isShared) {
                            currentVal.toIntOrNull()?.let { sharedStrings.getOrNull(it) } ?: currentVal
                        } else currentVal
                        out.append(resolved).append(" | ")
                    }
                }
            }
            event = parser.next()
        }
        return out.toString().trim().take(25_000)
    }

    private fun resolveFileName(context: Context, uri: Uri): String {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) {
                return c.getString(0).orEmpty().ifBlank { "document" }
            }
        }
        return uri.lastPathSegment ?: "document"
    }
}
