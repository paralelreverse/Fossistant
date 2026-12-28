package org.fossistant.assistant.engine

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.AudioFormat
import android.media.ExifInterface
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.BufferedReader
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStreamReader
import java.nio.ByteOrder
import kotlin.math.max
import kotlin.math.min

/**
 * Memory-efficient streaming processor for large text documents, video files, and long audio clips.
 *
 * Designed specifically for 8GB RAM mobile devices:
 * - Never loads an entire multi-megabyte document or video into the Java heap at once.
 * - Uses sliding-window chunking + lightweight lexical BM25 scoring to select the most relevant
 *   chunks for Gemma 4 E2B's context window, or hierarchical map-reduce summarization.
 * - Uses hardware-accelerated sync-frame extraction (`OPTION_CLOSEST_SYNC`) and 512px downscaling
 *   for video frames passed to LiteRT-LM's GPU Vision backend.
 */
class MultimodalChunkProcessor(
    private val context: Context? = null,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO
) {
    companion object {
        const val DEFAULT_CHUNK_CHAR_SIZE = 3200
        const val DEFAULT_CHUNK_OVERLAP = 320
        // Each image costs roughly 256 tokens of the 4096-token context.
        const val MAX_VIDEO_KEYFRAMES = 4
        const val PHOTO_TARGET_MAX_DIM = 768
        const val VISION_TARGET_MAX_DIM = 512
        const val MAX_FALLBACK_IMAGE_BYTES = 8L * 1024 * 1024
        private val TOKEN_SPLIT_REGEX = Regex("[^\\p{L}\\p{N}]+")
    }

    /**
     * Splits a large text string or stream into overlapping semantic chunks without duplicating
     * the full string in memory more than necessary.
     */
    fun chunkLargeText(
        text: String,
        chunkSize: Int = DEFAULT_CHUNK_CHAR_SIZE,
        overlap: Int = DEFAULT_CHUNK_OVERLAP
    ): List<String> {
        if (text.isEmpty()) return emptyList()
        if (text.length <= chunkSize) return listOf(text)

        val safeChunkSize = max(chunkSize, 200)
        val safeOverlap = overlap.coerceIn(0, safeChunkSize / 2)
        val step = safeChunkSize - safeOverlap
        val chunks = ArrayList<String>((text.length / step) + 2)

        var start = 0
        while (start < text.length) {
            var end = min(start + safeChunkSize, text.length)
            // Prefer breaking at paragraph or sentence boundary
            if (end < text.length) {
                val lastParagraph = text.lastIndexOf('\n', end)
                val lastPeriod = text.lastIndexOf(". ", end)
                val boundary = max(lastParagraph, lastPeriod)
                if (boundary > start + (safeChunkSize / 2)) {
                    end = boundary + 1
                }
            }
            chunks.add(text.substring(start, end).trim())
            if (end >= text.length) break
            start = max(start + 1, end - safeOverlap)
        }
        return chunks.filter { it.isNotEmpty() }
    }

    /**
     * Ranks and selects the top-K most relevant text chunks for a user query so Gemma 4 E2B QAT
     * can answer questions over massive documents within a tight KV-cache RAM budget.
     */
    fun selectTopRelevantChunks(
        chunks: List<String>,
        query: String,
        topK: Int = 4
    ): List<String> {
        if (chunks.size <= topK) return chunks
        val queryTerms = query.lowercase()
            .split(TOKEN_SPLIT_REGEX)
            .filter { it.length > 2 }
            .toSet()

        if (queryTerms.isEmpty()) {
            // Evenly sample across beginning, middle, and end for general summarization
            val stride = max(1, chunks.size / topK)
            return (0 until topK).map { idx -> chunks[min(idx * stride, chunks.lastIndex)] }
        }

        return chunks
            .mapIndexed { index, chunk ->
                val lowerChunk = chunk.lowercase()
                var score = 0.0
                for (term in queryTerms) {
                    var pos = lowerChunk.indexOf(term)
                    var occurrences = 0
                    while (pos != -1 && occurrences < 10) {
                        occurrences++
                        pos = lowerChunk.indexOf(term, pos + term.length)
                    }
                    if (occurrences > 0) {
                        // Sublinear TF scaling (BM25-like saturation)
                        score += (1.0 + kotlin.math.ln(occurrences.toDouble()))
                    }
                }
                index to score
            }
            .sortedByDescending { it.second }
            .take(topK)
            .sortedBy { it.first } // Preserve original document reading order
            .map { chunks[it.first] }
    }

    /**
     * Streams a large text file from an Android Content [Uri] in 8KB buffer blocks.
     */
    suspend fun readAndChunkUriText(
        uri: Uri,
        maxTotalChars: Int = 250_000
    ): List<String> = withContext(ioDispatcher) {
        val ctx = context ?: return@withContext emptyList()
        val sb = StringBuilder()
        ctx.contentResolver.openInputStream(uri)?.use { input ->
            BufferedReader(InputStreamReader(input, Charsets.UTF_8), 8192).use { reader ->
                val buffer = CharArray(4096)
                var read: Int
                while (reader.read(buffer).also { read = it } != -1) {
                    val remaining = maxTotalChars - sb.length
                    if (remaining <= 0) break
                    sb.append(buffer, 0, min(read, remaining))
                }
            }
        }
        chunkLargeText(sb.toString())
    }

    /**
     * Extracts uniformly spaced, hardware-decoded, downscaled JPEG keyframes from a video [Uri]
     * for Gemma 4 E2B's Vision encoder without exhausting native heap.
     */
    suspend fun extractVideoKeyframesJpeg(
        videoUri: Uri,
        maxFrames: Int = MAX_VIDEO_KEYFRAMES
    ): List<ByteArray> = withContext(ioDispatcher) {
        val ctx = context ?: return@withContext emptyList()
        val retriever = MediaMetadataRetriever()
        val frames = mutableListOf<ByteArray>()
        try {
            retriever.setDataSource(ctx, videoUri)
            val durationMs = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                ?.toLongOrNull() ?: 0L
            val frameCount = maxFrames.coerceIn(1, 8)
            val intervalUs = if (durationMs > 0) (durationMs * 1000L) / frameCount else 1_000_000L

            for (i in 0 until frameCount) {
                val timeUs = i * intervalUs
                val rawBitmap = retriever.getScaledFrameAtTime(
                    timeUs,
                    MediaMetadataRetriever.OPTION_CLOSEST,
                    VISION_TARGET_MAX_DIM,
                    VISION_TARGET_MAX_DIM
                ) ?: retriever.getFrameAtTime(timeUs, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                    ?: continue
                val scaled = scaleDownBitmap(rawBitmap, VISION_TARGET_MAX_DIM)
                if (scaled !== rawBitmap) {
                    rawBitmap.recycle()
                }
                val bos = ByteArrayOutputStream(24_576)
                scaled.compress(Bitmap.CompressFormat.JPEG, 82, bos)
                scaled.recycle()
                frames.add(bos.toByteArray())
            }
        } catch (_: Throwable) {
            // Gracefully return any frames extracted so far
        } finally {
            try {
                retriever.release()
            } catch (_: Throwable) {}
        }
        frames
    }

    /**
     * Decodes a shared/attached audio file ([Uri] in OGG/Opus, M4A/AAC, MP3, or WAV format) into
     * 16 kHz mono PCM16 samples suitable for Whisper STT, capped at [maxSeconds].
     */
    suspend fun decodeAudioUriTo16kMonoPcm(uri: Uri, maxSeconds: Int = 240): ShortArray = withContext(ioDispatcher) {
        val ctx = context ?: return@withContext ShortArray(0)
        val extractor = MediaExtractor()
        var codec: MediaCodec? = null
        try {
            extractor.setDataSource(ctx, uri, null)
            var trackIndex = -1
            var trackFormat: MediaFormat? = null
            for (i in 0 until extractor.trackCount) {
                val fmt = extractor.getTrackFormat(i)
                val mime = fmt.getString(MediaFormat.KEY_MIME).orEmpty()
                if (mime.startsWith("audio/")) {
                    trackIndex = i
                    trackFormat = fmt
                    break
                }
            }
            if (trackIndex < 0 || trackFormat == null) return@withContext ShortArray(0)
            extractor.selectTrack(trackIndex)
            val mime = trackFormat.getString(MediaFormat.KEY_MIME) ?: return@withContext ShortArray(0)
            var sampleRate = trackFormat.getInteger(MediaFormat.KEY_SAMPLE_RATE).coerceAtLeast(8000)
            var channels = if (trackFormat.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) {
                trackFormat.getInteger(MediaFormat.KEY_CHANNEL_COUNT).coerceIn(1, 8)
            } else {
                1
            }

            codec = MediaCodec.createDecoderByType(mime).apply {
                configure(trackFormat, null, null, 0)
                start()
            }

            val maxOutSamples = (maxSeconds.coerceIn(1, 600)) * 16_000
            val out = SampleBuffer(minOf(maxOutSamples, 16_000 * 30))
            val info = MediaCodec.BufferInfo()
            var inputDone = false
            var outputDone = false
            var phase = 0.0

            while (!outputDone && out.size < maxOutSamples) {
                if (!inputDone) {
                    val inIdx = codec.dequeueInputBuffer(10_000L)
                    if (inIdx >= 0) {
                        val inBuf = codec.getInputBuffer(inIdx)
                        val read = if (inBuf != null) extractor.readSampleData(inBuf, 0) else -1
                        if (read < 0) {
                            codec.queueInputBuffer(inIdx, 0, 0, 0L, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            inputDone = true
                        } else {
                            codec.queueInputBuffer(inIdx, 0, read, extractor.sampleTime, 0)
                            extractor.advance()
                        }
                    }
                }
                val outIdx = codec.dequeueOutputBuffer(info, 10_000L)
                when {
                    outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        val outFmt = codec.outputFormat
                        if (outFmt.containsKey(MediaFormat.KEY_SAMPLE_RATE)) {
                            sampleRate = outFmt.getInteger(MediaFormat.KEY_SAMPLE_RATE).coerceAtLeast(8000)
                        }
                        if (outFmt.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) {
                            channels = outFmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT).coerceIn(1, 8)
                        }
                    }
                    outIdx >= 0 -> {
                        val buf = codec.getOutputBuffer(outIdx)
                        if (buf != null && info.size > 0) {
                            buf.position(info.offset)
                            buf.limit(info.offset + info.size)
                            val pcmEncoding = runCatching {
                                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N &&
                                    codec.outputFormat.containsKey(MediaFormat.KEY_PCM_ENCODING)
                                ) codec.outputFormat.getInteger(MediaFormat.KEY_PCM_ENCODING)
                                else AudioFormat.ENCODING_PCM_16BIT
                            }.getOrDefault(AudioFormat.ENCODING_PCM_16BIT)

                            val monoFrame = if (pcmEncoding == AudioFormat.ENCODING_PCM_FLOAT) {
                                val floats = FloatArray(info.size / 4)
                                buf.order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer().get(floats)
                                val frames = floats.size / channels
                                ShortArray(frames) { f ->
                                    var sum = 0f
                                    for (c in 0 until channels) sum += floats[f * channels + c]
                                    ((sum / channels).coerceIn(-1f, 1f) * 32767f).toInt().toShort()
                                }
                            } else {
                                val shorts = ShortArray(info.size / 2)
                                buf.order(ByteOrder.LITTLE_ENDIAN).asShortBuffer().get(shorts)
                                val frames = shorts.size / channels
                                if (channels == 1) shorts else ShortArray(frames) { f ->
                                    var sum = 0
                                    for (c in 0 until channels) sum += shorts[f * channels + c].toInt()
                                    (sum / channels).toShort()
                                }
                            }
                            if (sampleRate == 16_000) {
                                val takeCount = minOf(monoFrame.size, maxOutSamples - out.size)
                                for (idx in 0 until takeCount) out.add(monoFrame[idx])
                            } else if (monoFrame.isNotEmpty()) {
                                val step = sampleRate / 16_000.0
                                while (phase < monoFrame.size - 1 && out.size < maxOutSamples) {
                                    val i0 = phase.toInt()
                                    val frac = phase - i0
                                    val s = monoFrame[i0] + (monoFrame[i0 + 1] - monoFrame[i0]) * frac
                                    out.add(s.toInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort())
                                    phase += step
                                }
                                phase -= monoFrame.size
                                if (phase < 0.0) phase = 0.0
                            }
                        }
                        codec.releaseOutputBuffer(outIdx, false)
                        if ((info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) outputDone = true
                    }
                }
            }
            out.toShortArray()
        } catch (_: Throwable) {
            ShortArray(0)
        } finally {
            runCatching { codec?.stop() }
            runCatching { codec?.release() }
            runCatching { extractor.release() }
        }
    }

    /**
     * Subsamples and downscales an image straight from disk or a `content://` [Uri] without buffering
     * a multi-megabyte full-resolution original into Java heap first. Applies EXIF orientation so
     * vertical phone photos aren't fed sideways to Vision or image editing.
     */
    fun downscaleImagePathOrUriJpeg(pathOrUri: String, maxDimension: Int = PHOTO_TARGET_MAX_DIM): ByteArray? {
        return try {
            if (pathOrUri.startsWith("/")) {
                val file = File(pathOrUri)
                if (!file.exists()) return null
                val orientation = runCatching {
                    ExifInterface(pathOrUri).getAttributeInt(
                        ExifInterface.TAG_ORIENTATION,
                        ExifInterface.ORIENTATION_NORMAL
                    )
                }.getOrDefault(ExifInterface.ORIENTATION_NORMAL)
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeFile(pathOrUri, bounds)
                if (bounds.outWidth <= 0 || bounds.outHeight <= 0) {
                    return if (file.length() <= MAX_FALLBACK_IMAGE_BYTES) file.readBytes() else null
                }
                val isJpeg = bounds.outMimeType.equals("image/jpeg", ignoreCase = true)
                if (isJpeg &&
                    orientation == ExifInterface.ORIENTATION_NORMAL &&
                    bounds.outWidth <= maxDimension &&
                    bounds.outHeight <= maxDimension &&
                    file.length() <= MAX_FALLBACK_IMAGE_BYTES
                ) {
                    return file.readBytes()
                }
                var sample = 1
                while (bounds.outWidth / (sample * 2) >= maxDimension && bounds.outHeight / (sample * 2) >= maxDimension) sample *= 2
                val decoded = BitmapFactory.decodeFile(
                    pathOrUri,
                    BitmapFactory.Options().apply { inSampleSize = sample }
                ) ?: return if (file.length() <= MAX_FALLBACK_IMAGE_BYTES) file.readBytes() else null
                val rotated = applyExifOrientation(decoded, orientation)
                return encodeDownscaledJpeg(rotated, maxDimension)
            }
            val ctx = context ?: return null
            val uri = Uri.parse(pathOrUri)
            val orientation = runCatching {
                ctx.contentResolver.openInputStream(uri)?.use {
                    ExifInterface(it).getAttributeInt(
                        ExifInterface.TAG_ORIENTATION,
                        ExifInterface.ORIENTATION_NORMAL
                    )
                }
            }.getOrNull() ?: ExifInterface.ORIENTATION_NORMAL
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            ctx.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) } ?: return null
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) {
                return readCappedStream(ctx, uri, MAX_FALLBACK_IMAGE_BYTES)
            }
            val isJpeg = bounds.outMimeType.equals("image/jpeg", ignoreCase = true)
            if (isJpeg &&
                orientation == ExifInterface.ORIENTATION_NORMAL &&
                bounds.outWidth <= maxDimension &&
                bounds.outHeight <= maxDimension
            ) {
                return readCappedStream(ctx, uri, MAX_FALLBACK_IMAGE_BYTES)
            }
            var sample = 1
            while (bounds.outWidth / (sample * 2) >= maxDimension && bounds.outHeight / (sample * 2) >= maxDimension) sample *= 2
            val decoded = ctx.contentResolver.openInputStream(uri)?.use {
                BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample })
            } ?: return readCappedStream(ctx, uri, MAX_FALLBACK_IMAGE_BYTES)
            val rotated = applyExifOrientation(decoded, orientation)
            encodeDownscaledJpeg(rotated, maxDimension)
        } catch (_: Throwable) {
            null
        }
    }

    /** Growing 16-bit sample list: a boxed list needs about 80 MB for four minutes of audio, this one 8 MB. */
    private class SampleBuffer(capacity: Int) {
        private var data = ShortArray(capacity.coerceAtLeast(16))
        var size = 0
            private set

        fun add(sample: Short) {
            if (size == data.size) data = data.copyOf(size * 2)
            data[size++] = sample
        }

        fun toShortArray(): ShortArray = data.copyOf(size)
    }

    private fun readCappedStream(ctx: Context, uri: Uri, maxBytes: Long): ByteArray? =
        ctx.contentResolver.openInputStream(uri)?.use { input ->
            val out = ByteArrayOutputStream()
            val buf = ByteArray(16_384)
            var total = 0L
            while (true) {
                val n = input.read(buf)
                if (n <= 0) break
                total += n
                if (total > maxBytes) return@use null
                out.write(buf, 0, n)
            }
            out.toByteArray()
        }

    fun applyExifOrientation(bitmap: Bitmap, orientation: Int): Bitmap {
        val matrix = Matrix()
        when (orientation) {
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.postScale(-1f, 1f)
            ExifInterface.ORIENTATION_ROTATE_180 -> matrix.postRotate(180f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> { matrix.postRotate(180f); matrix.postScale(-1f, 1f) }
            ExifInterface.ORIENTATION_TRANSPOSE -> { matrix.postRotate(90f); matrix.postScale(-1f, 1f) }
            ExifInterface.ORIENTATION_ROTATE_90 -> matrix.postRotate(90f)
            ExifInterface.ORIENTATION_TRANSVERSE -> { matrix.postRotate(270f); matrix.postScale(-1f, 1f) }
            ExifInterface.ORIENTATION_ROTATE_270 -> matrix.postRotate(270f)
            else -> return bitmap
        }
        return try {
            val rotated = Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
            if (rotated !== bitmap) bitmap.recycle()
            rotated
        } catch (_: Throwable) {
            bitmap
        }
    }

    private fun encodeDownscaledJpeg(decoded: Bitmap, maxDimension: Int): ByteArray {
        val scaled = scaleDownBitmap(decoded, maxDimension)
        val out = ByteArrayOutputStream()
        try {
            scaled.compress(Bitmap.CompressFormat.JPEG, 85, out)
            return out.toByteArray()
        } finally {
            if (scaled !== decoded) scaled.recycle()
            decoded.recycle()
        }
    }

    /**
     * Re-encodes a photo so its longest side is at most [maxDimension] (full-resolution camera photos are
     * slow to encode and waste memory in the vision encoder). Returns the input if it can't be decoded.
     */
    fun downscaleImageJpeg(bytes: ByteArray, maxDimension: Int = PHOTO_TARGET_MAX_DIM): ByteArray {
        return try {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return bytes
            if (bounds.outWidth <= maxDimension && bounds.outHeight <= maxDimension) return bytes
            var sample = 1
            while (bounds.outWidth / (sample * 2) >= maxDimension && bounds.outHeight / (sample * 2) >= maxDimension) sample *= 2
            val decoded = BitmapFactory.decodeByteArray(
                bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample }
            ) ?: return bytes
            encodeDownscaledJpeg(decoded, maxDimension)
        } catch (_: Throwable) {
            bytes
        }
    }

    private fun scaleDownBitmap(src: Bitmap, maxDimension: Int): Bitmap {
        val w = src.width
        val h = src.height
        if (w <= maxDimension && h <= maxDimension) return src
        val ratio = min(maxDimension.toFloat() / w, maxDimension.toFloat() / h)
        val targetW = max(1, (w * ratio).toInt())
        val targetH = max(1, (h * ratio).toInt())
        return Bitmap.createScaledBitmap(src, targetW, targetH, true)
    }
}
