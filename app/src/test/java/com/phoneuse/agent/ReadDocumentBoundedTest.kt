package com.phoneuse.agent

import com.phoneuse.files.ExifInfo
import com.phoneuse.files.ExifReader
import com.phoneuse.files.FileTools
import com.phoneuse.model.ToolResult
import com.phoneuse.screen.CompressedScreen
import java.io.ByteArrayInputStream
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ReadDocumentBoundedTest {
    @get:Rule val tmp = TemporaryFolder()

    private val context = object : ToolContext {
        override val screen: CompressedScreen? = null
        override suspend fun settled(head: String, afterTool: String?, launched: String?) = ToolResult(head, null, null, null)
    }

    @Test fun oversizedOfficeEntryReturnsToolErrorInsteadOfEscapingRun() = runBlocking {
        val root = tmp.newFolder("root")
        val file = File(root, "large.docx")
        writeDocx(file, "x".repeat(8 * 1024 * 1024 + 1))
        val module = ReadDocumentModule(fileTools(root))
        val result = module.run("read_document", args(file), context)
        assertTrue(result.output, result.output.startsWith("ERROR:"))
    }

    @Test fun officeEntryBelowCapStillReadsText() = runBlocking {
        val root = tmp.newFolder("root")
        val file = File(root, "small.docx")
        writeDocx(file, "Hello bounded reader" + "x".repeat(8 * 1024 * 1024 - 1024))
        val result = ReadDocumentModule(fileTools(root)).run("read_document", args(file), context)
        assertTrue(result.output, !result.output.startsWith("ERROR:"))
        assertTrue(result.output, result.output.contains("Hello bounded reader"))
        assertTrue(result.output, result.output.contains("[truncated]"))
    }

    @Test fun boundedStreamRejectsOverflowAndReturnsOnlyActualBytesWhenWithinLimit() {
        val tooLarge = ByteArrayInputStream(ByteArray(1025))
        try {
            BoundedBytes.readLimited(tooLarge, 1024)
            throw AssertionError("expected DocumentException")
        } catch (_: DocumentException) {
            // The helper must stop at the configured cap rather than materializing the full stream.
        }
        val data = ByteArray(127) { it.toByte() }
        val result = BoundedBytes.readLimited(ByteArrayInputStream(data), 1024)
        assertEquals(data.size, result.size)
    }

    private fun fileTools(root: File) = FileTools(
        root,
        object : ExifReader { override fun read(file: File): ExifInfo? = null },
        storagePrefix = root.absolutePath,
    )

    private fun args(file: File) = Json.parseToJsonElement("""{"path":"${file.absolutePath}"}""").jsonObject

    private fun writeDocx(file: File, text: String) {
        ZipOutputStream(file.outputStream()).use { zip ->
            zip.putNextEntry(ZipEntry("word/document.xml"))
            zip.write("<w:document xmlns:w=\"urn:w\"><w:p><w:t>".toByteArray())
            zip.write(text.toByteArray())
            zip.write("</w:t></w:p></w:document>".toByteArray())
            zip.closeEntry()
        }
    }
}
