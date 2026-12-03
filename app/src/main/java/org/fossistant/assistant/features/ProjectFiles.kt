package org.fossistant.assistant.features

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.Build
import android.provider.OpenableColumns
import org.jsoup.Jsoup
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.util.zip.Inflater
import java.util.zip.ZipInputStream
import kotlin.math.ln

/**
 * Project files: text extraction (plain text, Markdown, CSV, HTML, Word .docx, and PDF on Android 10–15),
 * chunking, and BM25 keyword search to pick the excerpts that go with each question. Keyword search needs no
 * embedding model, so nothing extra is downloaded or bundled.
 */
object ProjectFiles {

    private const val MAX_FILE_CHARS = 400_000
    private const val CHUNK_CHARS = 900
    private const val MAX_DOCX_ENTRIES = 500
    private const val MAX_PDF_BYTES = 16 * 1024 * 1024
    private val PDF_STREAM_REGEX = Regex("stream\\r?\\n([\\s\\S]*?)\\r?\\n?endstream")
    private val PDF_TEXT_OBJECT_REGEX = Regex("\\bBT\\b([\\s\\S]*?)\\bET\\b")
    private val PDF_LITERAL_REGEX = Regex("\\(((?:[^()\\\\]|\\\\.)*)\\)")

    /** Reads [uri] into a [ProjectFile], or returns an error message. */
    fun import(context: Context, uri: Uri): Result<ProjectFile> = runCatching {
        val resolver = context.contentResolver
        var name = uri.lastPathSegment ?: "file"
        resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) cursor.getString(0)?.let { name = it }
        }
        val mime = resolver.getType(uri).orEmpty()
        val lower = name.lowercase()
        val text = when {
            mime == "application/pdf" || lower.endsWith(".pdf") -> readPdf(context, uri)
            lower.endsWith(".docx") || mime.contains("wordprocessingml") -> readDocx(context, uri)
            mime.contains("html") || lower.endsWith(".html") || lower.endsWith(".htm") ->
                Jsoup.parse(readText(context, uri)).text()
            else -> readText(context, uri)
        }.take(MAX_FILE_CHARS)
        require(text.isNotBlank()) { "No text found in $name." }
        ProjectFile(name = name, chunks = chunk(text))
    }

    private fun readText(context: Context, uri: Uri): String =
        context.contentResolver.openInputStream(uri)?.use { readBoundedText(it, MAX_FILE_CHARS) }
            ?: error("Couldn't open the file.")

    private fun readBoundedText(input: java.io.InputStream, maxChars: Int): String {
        val reader = input.bufferedReader()
        val sb = StringBuilder(minOf(maxChars, 16_384))
        val buf = CharArray(8_192)
        while (sb.length < maxChars) {
            val read = reader.read(buf, 0, minOf(buf.size, maxChars - sb.length))
            if (read <= 0) break
            sb.append(buf, 0, read)
        }
        return sb.toString()
    }

    private fun readPdf(context: Context, uri: Uri): String {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.VANILLA_ICE_CREAM) {
            val pfd = context.contentResolver.openFileDescriptor(uri, "r") ?: error("Couldn't open the PDF.")
            val api35Text = pfd.use { descriptor ->
                PdfRenderer(descriptor).use { renderer ->
                    buildString {
                        for (index in 0 until renderer.pageCount) {
                            renderer.openPage(index).use { page ->
                                page.textContents.forEach { content -> appendLine(content.text) }
                            }
                            appendLine()
                            if (length > MAX_FILE_CHARS) break
                        }
                    }
                }
            }.trim()
            if (api35Text.isNotBlank()) return api35Text
        }
        val bytes = context.contentResolver.openInputStream(uri)?.use { input ->
            readBoundedBytes(input, MAX_PDF_BYTES)
        } ?: error("Couldn't open the PDF.")
        val extracted = extractPdfTextFallback(bytes, MAX_FILE_CHARS)
        require(extracted.isNotBlank()) { "No selectable text found in PDF." }
        return extracted
    }

    private fun readBoundedBytes(input: java.io.InputStream, maxBytes: Int): ByteArray {
        val out = ByteArrayOutputStream()
        val buf = ByteArray(16_384)
        var total = 0
        while (total < maxBytes) {
            val read = input.read(buf, 0, minOf(buf.size, maxBytes - total))
            if (read <= 0) break
            out.write(buf, 0, read)
            total += read
        }
        return out.toByteArray()
    }

    /**
     * Lightweight Android 10–14 PDF text extractor: reads literal/hex text operands inside `BT ... ET`
     * content blocks across raw and `/FlateDecode` PDF streams.
     */
    internal fun extractPdfTextFallback(pdfBytes: ByteArray, maxChars: Int = MAX_FILE_CHARS): String {
        val rawLatin = String(pdfBytes, Charsets.ISO_8859_1)
        val out = StringBuilder()

        fun collectFromContent(content: String) {
            for (btMatch in PDF_TEXT_OBJECT_REGEX.findAll(content)) {
                if (out.length >= maxChars) break
                val block = btMatch.groupValues[1]
                for (litMatch in PDF_LITERAL_REGEX.findAll(block)) {
                    if (out.length >= maxChars) break
                    val unescaped = unescapePdfLiteral(litMatch.groupValues[1])
                    if (unescaped.any { !it.isWhitespace() && it.code in 32..126 || it.code > 159 }) {
                        out.append(unescaped)
                    }
                }
                if (out.isNotEmpty() && !out.endsWith("\n")) out.append('\n')
            }
        }

        collectFromContent(rawLatin)

        for (streamMatch in PDF_STREAM_REGEX.findAll(rawLatin)) {
            if (out.length >= maxChars) break
            val streamText = streamMatch.groupValues[1]
            val streamBytes = streamText.toByteArray(Charsets.ISO_8859_1)
            val decoded = inflateZlibBounded(streamBytes, maxOutBytes = 2 * 1024 * 1024)
            if (decoded != null) {
                collectFromContent(String(decoded, Charsets.ISO_8859_1))
            }
        }
        return out.toString().replace(Regex("[ \t]+"), " ").replace(Regex("\n{3,}"), "\n\n").trim().take(maxChars)
    }

    private fun unescapePdfLiteral(raw: String): String {
        val sb = StringBuilder(raw.length)
        var i = 0
        while (i < raw.length) {
            val c = raw[i]
            if (c == '\\' && i + 1 < raw.length) {
                when (val next = raw[++i]) {
                    'n' -> sb.append('\n')
                    'r' -> sb.append('\r')
                    't' -> sb.append('\t')
                    'b' -> sb.append('\b')
                    'f' -> sb.append('\u000C')
                    '(', ')', '\\' -> sb.append(next)
                    '\r', '\n' -> Unit
                    in '0'..'7' -> {
                        val octEnd = minOf(raw.length, i + 3)
                        val oct = raw.substring(i, octEnd).takeWhile { it in '0'..'7' }
                        i += oct.length - 1
                        oct.toIntOrNull(8)?.let { sb.append(it.toChar()) }
                    }
                    else -> sb.append(next)
                }
            } else {
                sb.append(c)
            }
            i++
        }
        return sb.toString()
    }

    private fun inflateZlibBounded(data: ByteArray, maxOutBytes: Int): ByteArray? {
        if (data.size < 4 || (data[0].toInt() and 0x0F) != 8) return null
        val inflater = Inflater()
        return try {
            inflater.setInput(data)
            val out = ByteArrayOutputStream()
            val buf = ByteArray(8192)
            var total = 0
            while (!inflater.finished() && total < maxOutBytes) {
                val count = inflater.inflate(buf, 0, minOf(buf.size, maxOutBytes - total))
                if (count == 0) {
                    if (inflater.needsInput() || inflater.needsDictionary()) break
                } else {
                    out.write(buf, 0, count)
                    total += count
                }
            }
            out.toByteArray().takeIf { it.isNotEmpty() }
        } catch (_: Throwable) {
            null
        } finally {
            inflater.end()
        }
    }

    /** Renders the first [maxPages] PDF pages as downscaled JPEGs so Gemma Vision can read scanned PDFs on API 29+. */
    fun renderPdfPagesToJpegFiles(
        context: Context,
        uri: Uri,
        maxPages: Int = 3,
        maxDimension: Int = 1024
    ): List<File> {
        val outDir = File(context.cacheDir, "pdf_pages").apply { mkdirs() }
        outDir.listFiles()?.sortedByDescending { it.lastModified() }?.drop(12)?.forEach { it.delete() }
        val pfd = context.contentResolver.openFileDescriptor(uri, "r") ?: return emptyList()
        return pfd.use { descriptor ->
            PdfRenderer(descriptor).use { renderer ->
                val count = minOf(renderer.pageCount, maxPages)
                buildList {
                    for (index in 0 until count) {
                        renderer.openPage(index).use { page ->
                            val scale = minOf(2f, maxDimension.toFloat() / maxOf(page.width, page.height).coerceAtLeast(1))
                            val w = (page.width * scale).toInt().coerceAtLeast(64)
                            val h = (page.height * scale).toInt().coerceAtLeast(64)
                            val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                            try {
                                Canvas(bitmap).drawColor(Color.WHITE)
                                page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                                val outFile = File(outDir, "pdf_${System.currentTimeMillis()}_p${index + 1}.jpg")
                                FileOutputStream(outFile).use { fos ->
                                    bitmap.compress(Bitmap.CompressFormat.JPEG, 85, fos)
                                }
                                add(outFile)
                            } finally {
                                bitmap.recycle()
                            }
                        }
                    }
                }
            }
        }
    }

    /** Word documents are zip files; the text is in word/document.xml. */
    private fun readDocx(context: Context, uri: Uri): String {
        context.contentResolver.openInputStream(uri)?.use { input ->
            ZipInputStream(input).use { zip ->
                var entries = 0
                while (true) {
                    val entry = zip.nextEntry ?: break
                    entries++
                    require(entries <= MAX_DOCX_ENTRIES) { "Document archive has too many entries." }
                    if (entry.name == "word/document.xml") {
                        val xml = readBoundedText(zip, MAX_FILE_CHARS * 4)
                        return xml
                            .replace(Regex("</w:p>"), "\n")
                            .replace(Regex("<w:tab/>"), "\t")
                            .replace(Regex("<[^>]+>"), "")
                            .replace("&amp;", "&").replace("&lt;", "<").replace("&gt;", ">")
                            .replace("&quot;", "\"").replace("&apos;", "'")
                    }
                }
            }
        }
        error("That doesn't look like a Word document.")
    }

    /** Splits text at paragraph or sentence boundaries into ~900-character chunks. */
    internal fun chunk(text: String): List<String> {
        val chunks = mutableListOf<String>()
        val current = StringBuilder()
        val pieces = text.replace("\r", "").split(Regex("\n\\s*\n")).flatMap { paragraph ->
            if (paragraph.length <= CHUNK_CHARS) listOf(paragraph) else paragraph.split(Regex("(?<=[.!?])\\s+"))
        }
        for (piece in pieces) {
            val clean = piece.replace(Regex("[ \t]+"), " ").trim()
            if (clean.isEmpty()) continue
            if (current.length + clean.length + 1 > CHUNK_CHARS && current.isNotEmpty()) {
                chunks.add(current.toString().trim())
                current.clear()
            }
            if (clean.length > CHUNK_CHARS) {
                clean.chunked(CHUNK_CHARS).forEach { chunks.add(it) }
            } else {
                current.append(clean).append('\n')
            }
        }
        if (current.isNotBlank()) chunks.add(current.toString().trim())
        return chunks
    }

    private val STOPWORDS = setOf(
        "the", "and", "for", "that", "this", "with", "from", "are", "was", "were", "have", "has",
        "had", "not", "but", "what", "when", "where", "which", "who", "how", "why", "into", "about"
    )

    private fun tokens(text: String): List<String> =
        Regex("[\\p{L}\\p{N}]{2,}").findAll(text.lowercase()).map { it.value }.toList()

    /** The excerpts most relevant to [query] (BM25 + prefix match), up to [maxChars], in original reading order. */
    internal fun search(project: Project, query: String, maxChars: Int = 2400): List<Pair<String, String>> {
        val docs = project.files.flatMap { file -> file.chunks.map { file.name to it } }
        if (docs.isEmpty()) return emptyList()
        val rawTerms = tokens(query).distinct()
        val filtered = rawTerms.filterNot { it in STOPWORDS }
        val queryTerms = filtered.ifEmpty { rawTerms }
        val docTokens = docs.map { tokens(it.second) }
        val avgLen = docTokens.map { it.size }.average().coerceAtLeast(1.0)
        val docFreq = HashMap<String, Int>()
        docTokens.forEach { list -> list.toSet().forEach { docFreq[it] = (docFreq[it] ?: 0) + 1 } }
        val k1 = 1.2
        val b = 0.75
        val scored = docs.indices.map { i ->
            val counts = docTokens[i].groupingBy { it }.eachCount()
            val len = docTokens[i].size
            val score = queryTerms.sumOf { term ->
                val exactTf = counts[term] ?: 0
                val tf = if (exactTf > 0 || term.length < 4) {
                    exactTf.toDouble()
                } else {
                    val stem = term.take(4)
                    counts.entries.sumOf { (k, v) -> if (k.startsWith(stem)) v else 0 } * 0.65
                }
                if (tf <= 0.0) return@sumOf 0.0
                val df = docFreq[term] ?: 1
                val idf = ln(1 + (docs.size - df + 0.5) / (df + 0.5))
                idf * tf * (k1 + 1) / (tf + k1 * (1 - b + b * len / avgLen))
            }
            i to score
        }
        // Small projects: with no keyword overlap, the start of the files is still the best context.
        val ranked = scored.sortedByDescending { it.second }.let { list ->
            if (list.first().second <= 0.0) docs.indices.map { it to 0.0 } else list.filter { it.second > 0.0 }
        }
        val selectedIndices = mutableListOf<Int>()
        var used = 0
        for ((index, _) in ranked) {
            val doc = docs[index]
            if (used + doc.second.length > maxChars) {
                if (selectedIndices.isEmpty()) {
                    return listOf(doc.first to doc.second.take(maxChars))
                }
                break
            }
            selectedIndices.add(index)
            used += doc.second.length
        }
        return selectedIndices.sorted().map { docs[it] }
    }

    /** The per-turn context for a chat inside [project]. */
    fun turnContext(project: Project, query: String): String = buildString {
        append("You're working in the project \"${project.name}\".")
        if (project.instructions.isNotBlank()) append(" Project instructions: ").append(project.instructions.trim())
        val excerpts = search(project, query)
        if (excerpts.isNotEmpty()) {
            append("\nExcerpts from the project files (mention the file name when you use them):")
            excerpts.forEach { (file, text) -> append("\n[").append(file).append("] ").append(text) }
        }
    }
}
