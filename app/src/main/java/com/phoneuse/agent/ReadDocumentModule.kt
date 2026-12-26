package com.phoneuse.agent

import android.graphics.Bitmap
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import android.util.Base64
import com.phoneuse.files.FileToolException
import com.phoneuse.files.FileTools
import com.phoneuse.model.InputItem
import com.phoneuse.model.ToolSpec
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.intOrNull
import org.xmlpull.v1.XmlPullParser
import org.xmlpull.v1.XmlPullParserFactory
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.util.zip.ZipInputStream

/** Raised when a document reader encounters malformed data or exceeds a defensive size limit. */
internal class DocumentException(message: String) : Exception(message)

/** Bounded stream reads shared by archive and decompression readers. */
internal object BoundedBytes {
    /** Reads [input] fully, throwing [DocumentException] once more than [limit] bytes arrive. */
    fun readLimited(input: InputStream, limit: Long): ByteArray {
        val out = ByteArrayOutputStream(limit.coerceAtMost(64L * 1024).toInt())
        val buffer = ByteArray(8 * 1024)
        var total = 0L
        while (true) {
            val count = input.read(buffer)
            if (count < 0) break
            total += count
            if (total > limit) throw DocumentException("document entry exceeds its safe size limit")
            out.write(buffer, 0, count)
        }
        return out.toByteArray()
    }
}

/**
 * Reads document text and bounded PDF page images directly from files confined by [FileTools].
 * Office archives are read with per-entry and cumulative expansion limits.
 */
internal class ReadDocumentModule(private val files: FileTools?) : ToolModule {
    override val specs: List<ToolSpec> = listOf(
        ToolSpec(
            "read_document",
            "Read the text inside a document file directly, without opening it and without using the " +
                "screen: plain text (txt, md, csv, json, log, xml, html, code), Word (.docx), Excel " +
                "(.xlsx), PowerPoint (.pptx), and PDFs. PDF pages are rendered and sent to the vision model as images. " +
                "Read up to five pages per call; use start_page to continue. Prefer this over opening a document in an app.",
            schema(listOf("path"), mapOf("path" to prop("string", "Absolute path of the document"), "start_page" to prop("integer", "1-based first PDF page to render; defaults to 1"))),
        ),
    )

    private val maxBytes = 15L * 1024 * 1024
    private val maxChars = 24_000

    override suspend fun run(name: String, args: JsonObject, context: ToolContext): ToolResult {
        if (name != "read_document") return ToolResult("ERROR: unknown tool $name", null, null, null)
        val raw = args["path"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
        if (raw.isEmpty()) return ToolResult("ERROR: missing path", null, null, null)
        val fileTools = files ?: return ToolResult("ERROR: 모든 파일 접근 권한이 필요해요", null, null, null)
        val file = try {
            fileTools.fileForRead(raw)
        } catch (e: FileToolException) {
            return ToolResult("ERROR: ${e.message}", null, null, null)
        }
        return withContext(Dispatchers.IO) { read(file, args) }
    }

    private fun read(file: File, args: JsonObject): ToolResult {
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
        if (name.endsWith(".pdf")) {
            val startPage = args["start_page"]?.jsonPrimitive?.intOrNull ?: 1
            return renderPdf(file, bytes, startPage)
        }
        val body = try {
            when {
                name.endsWith(".docx") -> officeXml(bytes, "word/document.xml", "w:p", "w:t")
                name.endsWith(".pptx") -> pptxText(bytes)
                name.endsWith(".xlsx") -> xlsxText(bytes)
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
        val budget = ZipReadBudget()
        val xml = zipEntry(zipBytes, part, budget) ?: throw DocumentException("file is not a valid $part document")
        return xmlText(xml, paragraph, tag)
    }

    private fun pptxText(bytes: ByteArray): String {
        val budget = ZipReadBudget()
        val slides = zipEntries(bytes, budget).filter { it.startsWith("ppt/slides/slide") && it.endsWith(".xml") }
            .sortedWith(compareBy { it.substringAfterLast("slide").substringBefore(".xml").toIntOrNull() ?: 0 })
        if (slides.isEmpty()) throw DocumentException("no slides found")
        return slides.joinToString("\n\n") { slide ->
            val xml = zipEntry(bytes, slide, budget) ?: ""
            xmlText(xml, "a:p", "a:t")
        }
    }

    private fun xlsxText(bytes: ByteArray): String {
        val budget = ZipReadBudget()
        val shared = zipEntry(bytes, "xl/sharedStrings.xml", budget)?.let { xml ->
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
        val sheets = zipEntries(bytes, budget).filter { it.startsWith("xl/worksheets/sheet") && it.endsWith(".xml") }.sorted()
        if (sheets.isEmpty()) throw DocumentException("no sheets found")
        return sheets.joinToString("\n\n") { sheet ->
            val xml = zipEntry(bytes, sheet, budget) ?: ""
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

    private fun zipEntries(bytes: ByteArray, budget: ZipReadBudget): List<String> {
        val names = ArrayList<String>()
        val zip = ZipInputStream(ByteArrayInputStream(bytes))
        while (true) {
            val entry = zip.nextEntry ?: break
            names += entry.name
            budget.discard(zip)
            zip.closeEntry()
        }
        return names
    }

    private fun zipEntry(bytes: ByteArray, name: String, budget: ZipReadBudget): String? {
        val zip = ZipInputStream(ByteArrayInputStream(bytes))
        while (true) {
            val entry = zip.nextEntry ?: return null
            if (entry.name == name) {
                val limit = minOf(MAX_ENTRY_BYTES, budget.remainingBytes())
                val data = BoundedBytes.readLimited(zip, limit)
                budget.add(data.size.toLong())
                zip.closeEntry()
                return String(data, Charsets.UTF_8)
            }
            budget.discard(zip)
            zip.closeEntry()
        }
    }

    // ---- PDF best-effort text ----

    /** Render a bounded page window as image parts so the selected model can inspect diagrams and visual content. */
    private fun renderPdf(file: File, bytes: ByteArray, startPage: Int): ToolResult {
        if (startPage < 1) return ToolResult("ERROR: start_page must be 1 or greater", null, null, null)
        val descriptor = try { ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY) }
        catch (e: Exception) { return ToolResult("ERROR: cannot open PDF: ${e.message}", null, null, null) }
        try {
            PdfRenderer(descriptor).use { renderer ->
                if (startPage > renderer.pageCount) return ToolResult("ERROR: PDF has only ${renderer.pageCount} pages", null, null, null)
                val lastPage = minOf(renderer.pageCount, startPage + PAGE_WINDOW - 1)
                val images = ArrayList<InputItem.UserImage>(lastPage - startPage + 1)
                for (pageNumber in startPage..lastPage) {
                    val page = renderer.openPage(pageNumber - 1)
                    try {
                        val scale = minOf(1.8f, 1500f / page.width)
                        val width = (page.width * scale).toInt().coerceAtLeast(1)
                        val height = (page.height * scale).toInt().coerceAtLeast(1)
                        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
                        try {
                            bitmap.eraseColor(android.graphics.Color.WHITE)
                            page.render(bitmap, null, android.graphics.Matrix().apply { setScale(scale, scale) }, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                            val encoded = ByteArrayOutputStream().use { out ->
                                bitmap.compress(Bitmap.CompressFormat.JPEG, 76, out)
                                out.toByteArray()
                            }
                            images += InputItem.UserImage(Base64.encodeToString(encoded, Base64.NO_WRAP), "image/jpeg")
                        } finally { bitmap.recycle() }
                    } finally { page.close() }
                }
                val embedded = runCatching { extractPdfTextLayer(bytes) }.getOrNull()
                val header = "${file.path}\nRendered PDF pages $startPage-$lastPage of ${renderer.pageCount} and sent them as images for visual inspection."
                val next = if (lastPage < renderer.pageCount) "\nTo continue, read the same file with start_page=${lastPage + 1}." else "\nThis is the final page window."
                val text = embedded?.takeIf { it.isNotBlank() }?.let { "\n\nEmbedded text (best effort):\n${it.take(maxChars)}" }.orEmpty()
                return ToolResult(header + next + text, null, null, null, modelImages = images)
            }
        } catch (e: Exception) {
            return ToolResult("ERROR: could not render PDF pages: ${e.message}", null, null, null)
        } finally { descriptor.close() }
    }

    /** Tracks cumulative archive data consumed by one Office document extraction. */
    private class ZipReadBudget {
        private var usedBytes = 0L

        fun remainingBytes(): Long = MAX_TOTAL_BYTES - usedBytes

        fun discard(input: InputStream) {
            val buffer = ByteArray(8 * 1024)
            var entryBytes = 0L
            while (true) {
                val count = input.read(buffer)
                if (count < 0) {
                    usedBytes += entryBytes
                    return
                }
                entryBytes += count
                if (entryBytes > MAX_ENTRY_BYTES || usedBytes + entryBytes > MAX_TOTAL_BYTES) {
                    throw DocumentException("document archive exceeds its safe size limit")
                }
            }
        }

        fun add(count: Long) {
            usedBytes += count
            if (usedBytes > MAX_TOTAL_BYTES) throw DocumentException("document contains too much compressed content to read safely")
        }
    }

    private companion object {
        const val PAGE_WINDOW = 5
        /** Maximum uncompressed size accepted for any one document archive entry. */
        const val MAX_ENTRY_BYTES = 8L * 1024 * 1024
        /** Maximum combined uncompressed archive data read while extracting one document. */
        const val MAX_TOTAL_BYTES = 32L * 1024 * 1024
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

    private fun inflate(raw: ByteArray): ByteArray? {
        for (nowrap in booleanArrayOf(false, true)) {
            val inflater = java.util.zip.Inflater(nowrap)
            try {
                inflater.setInput(raw)
                val out = ByteArrayOutputStream(minOf(raw.size.toLong() * 3, 64L * 1024).toInt())
                val buf = ByteArray(8192)
                while (!inflater.finished()) {
                    val n = inflater.inflate(buf)
                    if (n == 0) break
                    if (out.size().toLong() + n > MAX_ENTRY_BYTES) return null
                    out.write(buf, 0, n)
                }
                if (out.size() > 0) return out.toByteArray()
            } catch (_: Exception) {
                // Try the alternate zlib wrapper; malformed streams also fall through to the uncompressed fallback.
            } finally {
                inflater.end()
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
