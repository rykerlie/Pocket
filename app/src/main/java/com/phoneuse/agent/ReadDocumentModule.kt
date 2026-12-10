package com.phoneuse.agent

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import com.google.android.gms.tasks.Tasks
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import com.phoneuse.model.ToolSpec
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import org.xmlpull.v1.XmlPullParser
import org.xmlpull.v1.XmlPullParserFactory
import java.io.ByteArrayInputStream
import java.io.File
import java.util.zip.ZipInputStream

/**
 * Reads the text inside a document file directly through the file system — no screen, no app launch.
 * Plain text formats, Office Open XML (docx/xlsx/pptx via their zip XML, exact text), and PDFs with a
 * simple text layer (best-effort extraction), with on-device OCR fallback for scanned/image PDFs. Added by our fork; MIT license retained.
 */
internal class ReadDocumentModule(private val appContext: Context?) : ToolModule {
    override val specs: List<ToolSpec> = listOf(
        ToolSpec(
            "read_document",
            "Read the text inside a document file directly, without opening it and without using the " +
                "screen: plain text (txt, md, csv, json, log, xml, html, code), Word (.docx), Excel " +
                "(.xlsx), PowerPoint (.pptx), and PDFs (including scanned PDFs via on-device OCR). Returns extracted text, capped. " +
                "Prefer this over opening a document in an app to read it.",
            schema(listOf("path"), mapOf("path" to prop("string", "Absolute path of the document"))),
        ),
    )

    private val maxBytes = 15L * 1024 * 1024
    private val maxChars = 24_000

    override suspend fun run(name: String, args: JsonObject, context: ToolContext): ToolResult {
        if (name != "read_document") return ToolResult("ERROR: unknown tool $name", null, null, null)
        val raw = args["path"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
        if (raw.isEmpty()) return ToolResult("ERROR: missing path", null, null, null)
        if (!raw.startsWith("/") || raw.contains("..")) {
            return ToolResult("ERROR: give an absolute path without ..", null, null, null)
        }
        return withContext(Dispatchers.IO) { read(File(raw)) }
    }

    private fun read(file: File): ToolResult {
        if (!file.exists()) return ToolResult("ERROR: no such file: ${file.path}", null, null, null)
        if (file.isDirectory) return ToolResult("ERROR: that is a folder; list_dir lists folders", null, null, null)
        if (file.length() > maxBytes) {
            return ToolResult("ERROR: file is too large to read (over 15 MB)", null, null, null)
        }
        val bytes = try {
            file.readBytes()
        } catch (e: Exception) {
            return ToolResult("ERROR: cannot read ${file.path}: ${e.message}", null, null, null)
        }
        val name = file.name.lowercase()
        val body = try {
            when {
                name.endsWith(".docx") -> officeXml(bytes, "word/document.xml", "w:p", "w:t")
                name.endsWith(".pptx") -> pptxText(bytes)
                name.endsWith(".xlsx") -> xlsxText(bytes)
                name.endsWith(".pdf") -> pdfText(bytes, file)
                else -> plainText(bytes)
            }
        } catch (e: DocumentException) {
            return ToolResult("ERROR: ${e.message}", null, null, null)
        } catch (e: Exception) {
            return ToolResult("ERROR: could not read ${file.name}: ${e.message}", null, null, null)
        }
        val cleaned = body.replace("\u0000", "").trim()
        if (cleaned.isEmpty()) return ToolResult("ERROR: no readable text in ${file.name}", null, null, null)
        val shown = if (cleaned.length > maxChars) cleaned.take(maxChars) + "\n…[truncated]" else cleaned
        return ToolResult("${file.path}\n\n$shown", null, null, null)
    }

    private class DocumentException(message: String) : Exception(message)

    private fun plainText(bytes: ByteArray): String {
        var text = String(bytes, Charsets.UTF_8)
        val replacement = text.count { it == '\uFFFD' }
        if (replacement > 0 && replacement * 20 > text.length) {
            text = String(bytes, Charsets.ISO_8859_1) // not UTF-8; show bytes as latin1 rather than nothing
        }
        return text
    }

    /** Collects the text of every [tag] element of one part inside an OOXML zip, splitting on [paragraph]. */
    private fun officeXml(zipBytes: ByteArray, part: String, paragraph: String, tag: String): String {
        val xml = zipEntry(zipBytes, part) ?: throw DocumentException("file is not a valid $part document")
        return xmlText(xml, paragraph, tag)
    }

    private fun pptxText(bytes: ByteArray): String {
        val slides = zipEntries(bytes).filter { it.startsWith("ppt/slides/slide") && it.endsWith(".xml") }
            .sortedWith(compareBy { it.substringAfterLast("slide").substringBefore(".xml").toIntOrNull() ?: 0 })
        if (slides.isEmpty()) throw DocumentException("no slides found")
        return slides.joinToString("\n\n") { slide ->
            val xml = zipEntry(bytes, slide) ?: ""
            xmlText(xml, "a:p", "a:t")
        }
    }

    private fun xlsxText(bytes: ByteArray): String {
        val shared = zipEntry(bytes, "xl/sharedStrings.xml")?.let { xml ->
            val out = StringBuilder()
            val parser = newParser(xml)
            var inSi = false
            while (parser.eventType != XmlPullParser.END_DOCUMENT) {
                when (parser.eventType) {
                    XmlPullParser.START_TAG -> when (parser.name) {
                        "si" -> inSi = true
                        "t" -> if (inSi) out.append(parser.nextText())
                    }
                    XmlPullParser.END_TAG -> if (parser.name == "si") { out.append('\n'); inSi = false }
                }
                parser.next()
            }
            out.toString().split('\n').filter { it.isNotEmpty() }
        } ?: emptyList()
        val sheets = zipEntries(bytes).filter { it.startsWith("xl/worksheets/sheet") && it.endsWith(".xml") }.sorted()
        if (sheets.isEmpty()) throw DocumentException("no sheets found")
        return sheets.joinToString("\n\n") { sheet ->
            val xml = zipEntry(bytes, sheet) ?: ""
            val parser = newParser(xml)
            val row = StringBuilder()
            var cellType = ""
            var value = ""
            var inV = false
            while (parser.eventType != XmlPullParser.END_DOCUMENT) {
                when (parser.eventType) {
                    XmlPullParser.START_TAG -> when (parser.name) {
                        "c" -> { cellType = parser.getAttributeValue(null, "t") ?: ""; value = "" }
                        "v" -> { inV = true; value = parser.nextText(); inV = false }
                        "is" -> {
                            // inline string cell
                            val texts = StringBuilder()
                            while (parser.next() != XmlPullParser.END_TAG || parser.name != "is") {
                                if (parser.eventType == XmlPullParser.START_TAG && parser.name == "t") {
                                    texts.append(parser.nextText())
                                }
                            }
                            value = texts.toString()
                        }
                    }
                    XmlPullParser.END_TAG -> when (parser.name) {
                        "c" -> {
                            val text = when (cellType) {
                                "s" -> shared.getOrNull(value.toIntOrNull() ?: -1) ?: value
                                "inlineStr" -> value
                                else -> value
                            }
                            if (text.isNotEmpty()) row.append(text).append('\t')
                            cellType = ""
                        }
                        "row" -> row.append('\n')
                    }
                }
                parser.next()
            }
            row.toString().trimEnd('\n', '\t')
        }
    }

    private fun newParser(xml: String): XmlPullParser =
        XmlPullParserFactory.newInstance().newPullParser().apply { setInput(ByteArrayInputStream(xml.toByteArray(Charsets.UTF_8)), null) }

    private fun xmlText(xml: String, paragraph: String?, tag: String): String {
        val parser = newParser(xml)
        val out = StringBuilder()
        while (parser.eventType != XmlPullParser.END_DOCUMENT) {
            if (parser.eventType == XmlPullParser.START_TAG && parser.name == tag) {
                out.append(parser.nextText()) // runs concatenate; paragraphs add the break
            } else if (parser.eventType == XmlPullParser.START_TAG && paragraph != null &&
                (parser.name == "w:br" || parser.name == "w:cr")
            ) {
                out.append('\n')
            } else if (parser.eventType == XmlPullParser.START_TAG && paragraph != null && parser.name == "w:tab") {
                out.append('\t')
            } else if (paragraph != null && parser.eventType == XmlPullParser.END_TAG && parser.name == paragraph) {
                if (out.isNotEmpty() && out.last() != '\n') out.append('\n')
            }
            parser.next()
        }
        return out.toString()
    }

    private fun zipEntries(bytes: ByteArray): List<String> {
        val names = ArrayList<String>()
        val zip = ZipInputStream(ByteArrayInputStream(bytes))
        while (true) {
            val entry = zip.nextEntry ?: break
            names += entry.name
            zip.closeEntry()
        }
        return names
    }

    private fun zipEntry(bytes: ByteArray, name: String): String? {
        val zip = ZipInputStream(ByteArrayInputStream(bytes))
        while (true) {
            val entry = zip.nextEntry ?: return null
            if (entry.name == name) {
                val data = zip.readBytes()
                zip.closeEntry()
                return String(data, Charsets.UTF_8)
            }
            zip.closeEntry()
        }
    }

    // ---- PDF best-effort text ----

    private fun pdfText(bytes: ByteArray, file: File): String {
        val embeddedText = runCatching { extractPdfTextLayer(bytes) }.getOrNull()
        if (!embeddedText.isNullOrBlank()) return embeddedText
        return recognizePdfPages(file)
    }

    /** Best-effort extraction for PDFs with simple, uncompressed or Flate-compressed content streams. */
    private fun extractPdfTextLayer(bytes: ByteArray): String {
        val source = String(bytes, Charsets.ISO_8859_1) // byte-preserving scan
        val events = ArrayList<Pair<Int, String>>()
        var from = 0
        while (true) {
            val s = source.indexOf("stream", from)
            if (s < 0) break
            var dataStart = s + 6
            if (source.startsWith("\r\n", dataStart)) dataStart += 2
            else if (source[dataStart] == '\n' || source[dataStart] == '\r') dataStart += 1
            val e = source.indexOf("endstream", dataStart)
            if (e < 0) break
            from = e + 9
            val raw = source.substring(dataStart, e).toByteArray(Charsets.ISO_8859_1)
            val text = inflate(raw) ?: continue
            collectPdfOps(String(text, Charsets.ISO_8859_1), events)
        }
        if (events.isEmpty()) throw DocumentException("PDF text layer unavailable")
        events.sortBy { it.first }
        val result = events.joinToString("") { it.second }.replace("\r", "\n").trim()
        val printable = result.count { it.isLetterOrDigit() || it.isWhitespace() || it in ".,;:!?()[]{}\"'@#&%*+=/|-_<>" }
        if (result.isEmpty() || printable * 5 < result.length * 3) throw DocumentException("PDF text layer unreadable")
        return result
    }

    /** Render local PDF pages and run bundled on-device Latin OCR; never uploads document contents. */
    private fun recognizePdfPages(file: File): String {
        if (appContext == null) throw DocumentException("PDF has no readable text layer; OCR is unavailable")
        val descriptor = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
        val recognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
        try {
            PdfRenderer(descriptor).use { renderer ->
                if (renderer.pageCount == 0) throw DocumentException("PDF contains no pages")
                val pageLimit = minOf(renderer.pageCount, 40)
                val output = StringBuilder()
                for (index in 0 until pageLimit) {
                    val page = renderer.openPage(index)
                    try {
                        // Bound bitmap size to limit memory use on lower-end phones.
                        val scale = minOf(2.0f, 1800f / page.width)
                        val width = (page.width * scale).toInt().coerceAtLeast(1)
                        val height = (page.height * scale).toInt().coerceAtLeast(1)
                        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
                        try {
                            bitmap.eraseColor(Color.WHITE)
                            page.render(bitmap, null, Matrix().apply { setScale(scale, scale) }, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                            val text = Tasks.await(recognizer.process(InputImage.fromBitmap(bitmap, 0))).text.trim()
                            if (text.isNotEmpty()) output.append("\nPage ").append(index + 1).append("\n").append(text).append('\n')
                        } finally {
                            bitmap.recycle()
                        }
                    } finally {
                        page.close()
                    }
                    if (output.length >= maxChars) break
                }
                if (renderer.pageCount > pageLimit) output.append("\n[OCR stopped after ").append(pageLimit).append(" of ").append(renderer.pageCount).append(" pages]")
                if (output.isBlank()) throw DocumentException("OCR found no readable text in this PDF")
                return output.toString().trim()
            }
        } catch (e: DocumentException) {
            throw e
        } catch (e: Exception) {
            throw DocumentException("Could not OCR this PDF: ${e.message ?: "PDF rendering failed"}")
        } finally {
            recognizer.close()
            descriptor.close()
        }
    }

    private fun inflate(raw: ByteArray): ByteArray? {
        for (nowrap in booleanArrayOf(false, true)) {
            try {
                val inflater = java.util.zip.Inflater(nowrap)
                inflater.setInput(raw)
                val out = java.io.ByteArrayOutputStream(raw.size * 3)
                val buf = ByteArray(8192)
                while (!inflater.finished()) {
                    val n = inflater.inflate(buf)
                    if (n == 0 && inflater.needsInput()) break
                    out.write(buf, 0, n)
                }
                inflater.end()
                if (out.size() > 0) return out.toByteArray()
            } catch (_: Exception) {
            }
        }
        // uncompressed content stream?
        val head = String(raw, 0, minOf(raw.size, 64), Charsets.ISO_8859_1)
        return if (head.contains("Tj") || head.contains("BT")) raw else null
    }

    /** Text-showing operators with positions: literal strings before Tj/TJ, newlines on T-star, Td, TD, ET. */
    private fun collectPdfOps(content: String, events: MutableList<Pair<Int, String>>) {
        var i = 0
        val n = content.length
        while (i < n) {
            val c = content[i]
            if (c == '(') {
                val start = i
                val literal = scanLiteral(content, i) ?: break
                i = literal.second
                var j = i
                while (j < n && content[j].isWhitespace()) j++
                val after = content.substring(j, minOf(n, j + 4))
                if (after.startsWith("Tj") || after.startsWith("'") || after.startsWith("\"")) {
                    events += start to literal.first
                } else if (after.startsWith("TJ") || after.startsWith("Tj")) {
                    events += start to literal.first
                }
                continue
            }
            if (c == '[') {
                // TJ array: gather literals until ']'
                val start = i
                val texts = StringBuilder()
                var k = i + 1
                while (k < n && content[k] != ']') {
                    if (content[k] == '(') {
                        val lit = scanLiteral(content, k) ?: break
                        texts.append(lit.first)
                        k = lit.second
                    } else k++
                }
                var j = k + 1
                while (j < n && content[j].isWhitespace()) j++
                if (content.startsWith("TJ", j) && texts.isNotEmpty()) events += start to texts.toString()
                i = k + 1
                continue
            }
            if ((c == 'T' || c == 'E') && i + 1 < n) {
                val op = content.substring(i, minOf(n, i + 2))
                if (op == "T*" || op == "Td" || op == "TD" || op == "ET") {
                    events += i to "\n"
                }
            }
            i++
        }
    }

    /** Scans a PDF literal string starting at '('; returns decoded text and the index after ')'. */
    private fun scanLiteral(s: String, start: Int): Pair<String, Int>? {
        val out = StringBuilder()
        var depth = 0
        var i = start
        while (i < s.length) {
            val c = s[i]
            when {
                c == '\\' -> {
                    i++
                    if (i >= s.length) break
                    when (val e = s[i]) {
                        'n' -> out.append('\n'); 'r' -> out.append('\r'); 't' -> out.append('\t')
                        'b' -> out.append('\u0008'); 'f' -> out.append('\u000C')
                        '(' -> out.append('('); ')' -> out.append(')'); '\\' -> out.append('\\')
                        '\n', '\r' -> { /* line continuation */ }
                        in '0'..'7' -> {
                            var oct = e.toString(); i++
                            while (i < s.length && oct.length < 3 && s[i] in '0'..'7') { oct += s[i]; i++ }
                            out.append(oct.toInt(8).toChar())
                            continue
                        }
                        else -> out.append(e)
                    }
                }
                c == '(' -> { depth++; if (depth > 1) out.append(c) }
                c == ')' -> {
                    depth--
                    if (depth == 0) return out.toString() to (i + 1)
                    out.append(c)
                }
                else -> out.append(c)
            }
            i++
        }
        return null
    }
}
