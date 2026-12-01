package com.thenicebott.tiktokstickers

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import com.aureusapps.android.webpandroid.decoder.WebPDecoder
import com.aureusapps.android.webpandroid.decoder.WebPDecodeListener
import com.aureusapps.android.webpandroid.decoder.WebPInfo
import com.aureusapps.android.webpandroid.encoder.WebPAnimEncoder
import com.aureusapps.android.webpandroid.encoder.WebPAnimEncoderOptions
import com.aureusapps.android.webpandroid.encoder.WebPConfig
import com.aureusapps.android.webpandroid.encoder.WebPEncoder
import com.aureusapps.android.webpandroid.encoder.WebPMuxAnimParams
import com.aureusapps.android.webpandroid.encoder.WebPPreset
import com.thenicebott.tiktokstickers.media.FrameTimeline
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.io.File
import java.io.FileOutputStream
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

object StickerProcessor {

    private const val TARGET_SIZE = 512
    private const val MAX_STATIC_BYTES = 100 * 1024
    private const val MAX_ANIMATED_BYTES = 500 * 1024
    private const val MAX_ANIMATED_DURATION_MS = 10_000L
    private const val MAX_INPUT_BYTES = 15 * 1024 * 1024
    private const val MAX_INPUT_FRAMES = 500
    private const val MAX_OUTPUT_FRAMES = 40
    private const val MAX_INPUT_PIXELS = 8_000_000L

    data class ProcessResult(val file: File, val isAnimated: Boolean)

    suspend fun processStickerUrl(context: Context, url: String, outputFile: File): ProcessResult {
        val rawBytes = downloadBytes(url)
        return processStickerBytes(context, rawBytes, outputFile)
    }

    /** Downloads the captured WebP unchanged so the private library can preserve source bytes. */
    suspend fun downloadOriginalSticker(url: String, outputFile: File): Boolean {
        val rawBytes = downloadBytes(url)
        require(rawBytes.size >= 12 && rawBytes.copyOfRange(0, 4).contentEquals("RIFF".toByteArray()) &&
            rawBytes.copyOfRange(8, 12).contentEquals("WEBP".toByteArray())) {
            "TikTok no entregó un archivo WebP válido."
        }
        outputFile.parentFile?.mkdirs()
        val staging = File(outputFile.parentFile, ".${outputFile.name}.${java.util.UUID.randomUUID()}.part")
        try {
            FileOutputStream(staging).use { stream -> stream.write(rawBytes); stream.fd.sync() }
            if (!staging.renameTo(outputFile)) staging.copyTo(outputFile, overwrite = true)
            require(outputFile.isFile && outputFile.length() == rawBytes.size.toLong()) {
                "No se pudo confirmar el archivo original."
            }
            return containsAnimationChunk(rawBytes)
        } finally {
            staging.delete()
        }
    }

    /** Normalizes one saved library WebP into a WhatsApp-ready 512px asset. */
    suspend fun processStickerFile(context: Context, inputFile: File, outputFile: File): ProcessResult {
        require(inputFile.isFile && inputFile.length() in 1..MAX_INPUT_BYTES.toLong()) {
            "El original del sticker no existe o supera el límite de procesamiento."
        }
        return processStickerBytes(context, inputFile.readBytes(), outputFile)
    }

    private fun downloadBytes(url: String): ByteArray {
        val initialValidation = TikTokStickerUrlPolicy.validate(url)
        require(initialValidation.allowed) { "Sticker URL rejected (${initialValidation.reason?.id ?: "unknown"})." }
        val parsed = URL(url)
        val connection = parsed.openConnection() as HttpURLConnection
        connection.connectTimeout = 15_000
        connection.readTimeout = 20_000
        connection.instanceFollowRedirects = true
        connection.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 10) AppleWebKit/537.36 Chrome/120 Mobile Safari/537.36")
        try {
            connection.connect()
            require(connection.responseCode in 200..299) { "No se pudo descargar el sticker (HTTP ${connection.responseCode})" }
            val redirectValidation = TikTokStickerUrlPolicy.validate(connection.url.toExternalForm())
            require(redirectValidation.allowed) {
                "Sticker redirect rejected (${redirectValidation.reason?.id ?: "unknown"})."
            }
            val contentLength = connection.contentLengthLong
            require(contentLength < 0 || contentLength <= MAX_INPUT_BYTES) { "El sticker excede el tamaño máximo de descarga" }
            return connection.inputStream.use { input ->
                val initialSize = if (contentLength < 0) 0 else minOf(contentLength.toInt(), MAX_INPUT_BYTES)
                val output = ByteArrayOutputStream(initialSize)
                val buffer = ByteArray(16 * 1024)
                var total = 0
                while (true) {
                    val read = input.read(buffer)
                    if (read < 0) break
                    total += read
                    require(total <= MAX_INPUT_BYTES) { "El sticker excede el tamaño máximo de descarga" }
                    output.write(buffer, 0, read)
                }
                output.toByteArray()
            }
        } finally {
            connection.disconnect()
        }
    }

    private suspend fun processStickerBytes(context: Context, rawBytes: ByteArray, outputFile: File): ProcessResult {
        require(rawBytes.isNotEmpty() && rawBytes.size <= MAX_INPUT_BYTES) { "El archivo del sticker está vacío o excede el límite" }
        val tempInputFile = File(context.cacheDir, "raw_${java.util.UUID.randomUUID()}.webp")
        tempInputFile.writeBytes(rawBytes)

        return try {
            val frames = decodeAllFrames(context, tempInputFile)
            try {
                val isAnimated = frames.size > 1
                val file = if (!isAnimated) {
                    encodeStatic(context, frames.first().bitmap, outputFile)
                } else {
                    encodeAnimated(context, frames, outputFile)
                }
                ProcessResult(file, isAnimated)
            } finally {
                frames.forEach { if (!it.bitmap.isRecycled) it.bitmap.recycle() }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            android.util.Log.e("TikTokStickers", "Error decodificando frames con libwebp", e)
            if (containsAnimationChunk(rawBytes)) throw e
            
            val fallbackBitmap = android.graphics.BitmapFactory.decodeByteArray(rawBytes, 0, rawBytes.size)
                ?: throw Exception("No es un WebP válido y tampoco se pudo decodificar como imagen estándar: ${e.message}")
            
            val file = encodeStatic(context, fallbackBitmap, outputFile)
            ProcessResult(file, false)
        } finally {
            tempInputFile.delete()
        }
    }

    private fun containsAnimationChunk(bytes: ByteArray): Boolean {
        // WebP animated containers contain ANIM and/or ANMF chunks; never silently treat these
        // as still images if the native decoder fails.
        fun hasAsciiChunk(chunk: String): Boolean {
            val target = chunk.toByteArray(Charsets.US_ASCII)
            return bytes.indices.any { start ->
                start + target.size <= bytes.size && target.indices.all { bytes[start + it] == target[it] }
            }
        }
        return hasAsciiChunk("ANIM") || hasAsciiChunk("ANMF")
    }

    private data class DecodedFrame(val bitmap: Bitmap, val timestampMs: Long)

    /**
     * Experimental code-only fallback for mixed packs while the dependency has no exposed mux
     * binding. It fails closed unless the generated file decodes as two identical frames.
     */
    suspend fun wrapStillAsAnimated(context: Context, stillFile: File, outputFile: File): File {
        val decoded = android.graphics.BitmapFactory.decodeFile(stillFile.absolutePath)
            ?: throw IllegalArgumentException("No se pudo decodificar el sticker fijo")
        val frame = if (decoded.width == TARGET_SIZE && decoded.height == TARGET_SIZE) decoded
            else resizeToStickerCanvas(decoded)
        if (frame !== decoded) decoded.recycle()

        val candidate = File(outputFile.parentFile, "${outputFile.nameWithoutExtension}_${java.util.UUID.randomUUID()}_mux_candidate.webp")
        val encoder = WebPAnimEncoder(
            context = context,
            width = frame.width,
            height = frame.height,
            options = WebPAnimEncoderOptions(
                minimizeSize = false,
                animParams = WebPMuxAnimParams(backgroundColor = Color.TRANSPARENT, loopCount = 0)
            )
        )
        try {
            encoder.configure(
                config = WebPConfig(lossless = WebPConfig.COMPRESSION_LOSSLESS, quality = 100f),
                preset = WebPPreset.WEBP_PRESET_PICTURE
            )
            encoder.addFrame(0L, frame)
            encoder.addFrame(500L, frame)
            encoder.assemble(1_000L, Uri.fromFile(candidate))
        } catch (e: CancellationException) {
            throw e
        } finally {
            encoder.release()
            if (!frame.isRecycled) frame.recycle()
        }

        try {
            require(candidate.isFile && candidate.length() in 1..MAX_ANIMATED_BYTES.toLong()) {
                "La versión animada del sticker fijo supera el límite permitido"
            }
            val verification = WebPDecoder(context)
            try {
                verification.setDataSource(Uri.fromFile(candidate))
                val info = verification.decodeInfo()
                require(info.hasAnimation && info.frameCount == 2) {
                    "El codificador no conservó los dos cuadros idénticos"
                }
                val actualFrames = mutableListOf<Bitmap>()
                while (verification.hasNextFrame() && actualFrames.size < 3) {
                    verification.decodeNextFrame().frame?.let { actualFrames += it.copy(Bitmap.Config.ARGB_8888, false) }
                }
                require(actualFrames.size == 2 && actualFrames[0].sameAs(actualFrames[1])) {
                    "Los cuadros de la versión animada difieren"
                }
                actualFrames.forEach { it.recycle() }
            } finally {
                verification.release()
            }
            if (!candidate.renameTo(outputFile)) candidate.copyTo(outputFile, overwrite = true)
            return outputFile
        } finally {
            candidate.delete()
        }
    }

    private suspend fun decodeAllFrames(context: Context, file: File): List<DecodedFrame> {
        val frames = mutableListOf<DecodedFrame>()
        val decoder = WebPDecoder(context)

        try {
            decoder.setDataSource(Uri.fromFile(file))
            val info = decoder.decodeInfo()
            android.util.Log.i("TikTokStickers", "WebPInfo frameCount: ${info.frameCount}, hasAnimation: ${info.hasAnimation}")
            require(info.frameCount in 1..MAX_INPUT_FRAMES) { "La animación excede el máximo de cuadros admitido" }
            
            val selectedFrameIndices = FrameTimeline.sampleIndices(info.frameCount, MAX_OUTPUT_FRAMES).toHashSet()
            var frameIndex = 0
            while (decoder.hasNextFrame()) {
                currentCoroutineContext().ensureActive()
                val frameResult = decoder.decodeNextFrame()
                val bitmap = frameResult.frame
                if (bitmap != null) {
                    require(bitmap.width > 0 && bitmap.height > 0 && bitmap.width.toLong() * bitmap.height <= MAX_INPUT_PIXELS) {
                        "Frame dimensions exceed the supported memory budget."
                    }
                    if (frameIndex in selectedFrameIndices) {
                        frames.add(DecodedFrame(resizeToStickerCanvas(bitmap), frameResult.timestamp.toLong()))
                    }
                    frameIndex++
                }
            }
            
            android.util.Log.i("TikTokStickers", "Decoded ${frames.size} frames")
            
            decoder.release()
            if (frames.isEmpty()) {
                throw IllegalStateException("No se pudo decodificar ningún frame del sticker")
            }
            return frames
        } catch (e: Exception) {
            decoder.release()
            throw e
        }
    }

    private fun resizeToStickerCanvas(source: Bitmap): Bitmap {
        val canvas = Bitmap.createBitmap(TARGET_SIZE, TARGET_SIZE, Bitmap.Config.ARGB_8888)
        val androidCanvas = android.graphics.Canvas(canvas)
        androidCanvas.drawColor(Color.TRANSPARENT)

        val scale = minOf(
            TARGET_SIZE.toFloat() / source.width,
            TARGET_SIZE.toFloat() / source.height
        )
        val scaledWidth = (source.width * scale).toInt()
        val scaledHeight = (source.height * scale).toInt()
        val scaled = Bitmap.createScaledBitmap(source, scaledWidth, scaledHeight, true)

        val left = (TARGET_SIZE - scaledWidth) / 2f
        val top = (TARGET_SIZE - scaledHeight) / 2f
        androidCanvas.drawBitmap(scaled, left, top, null)

        if (scaled !== source) scaled.recycle()
        return canvas
    }

    private suspend fun encodeStatic(context: Context, sourceBitmap: Bitmap, outputFile: File): File {
        val resized = resizeToStickerCanvas(sourceBitmap)

        val qualitySteps = listOf(80f, 65f, 50f, 35f, 20f)

        for (quality in qualitySteps) {
            val candidate = File(outputFile.parentFile, "${outputFile.nameWithoutExtension}_${java.util.UUID.randomUUID()}_tmp.webp")
            encodeStaticAtQuality(context, resized, candidate, quality)
            if (candidate.length() <= MAX_STATIC_BYTES) {
                candidate.copyTo(outputFile, overwrite = true)
                candidate.delete()
                resized.recycle()
                return outputFile
            }
            candidate.delete()
        }

        resized.recycle()
        throw IllegalStateException("El sticker fijo excede el límite de tamaño de WhatsApp")
    }

    private suspend fun encodeStaticAtQuality(context: Context, bitmap: Bitmap, outputFile: File, quality: Float) =
        suspendCancellableCoroutine<Unit> { cont ->
            val encoder = WebPEncoder(context, bitmap.width, bitmap.height)
            encoder.configure(
                config = WebPConfig(
                    lossless = WebPConfig.COMPRESSION_LOSSY,
                    quality = quality
                ),
                preset = WebPPreset.WEBP_PRESET_PICTURE
            )
            try {
                encoder.encode(bitmap, Uri.fromFile(outputFile))
                encoder.release()
                cont.resume(Unit)
            } catch (e: Exception) {
                encoder.release()
                cont.resumeWithException(e)
            }
        }

    private suspend fun encodeAnimated(context: Context, frames: List<DecodedFrame>, outputFile: File): File {
        require(frames.size >= 2) { "La animación necesita al menos dos cuadros." }
        val encodeFrames = normalizeFrameTimestamps(frames, MAX_ANIMATED_DURATION_MS)
        val qualitySteps = listOf(75f, 50f, 30f, 15f, 5f)

        try {
            for (quality in qualitySteps) {
                val candidate = File(outputFile.parentFile, "${outputFile.nameWithoutExtension}_${java.util.UUID.randomUUID()}_tmp.webp")
                try {
                    encodeAnimatedAtQuality(context, encodeFrames, candidate, quality)
                    if (candidate.length() <= MAX_ANIMATED_BYTES) {
                        validateAnimatedOutput(context, candidate)
                        candidate.copyTo(outputFile, overwrite = true)
                        return outputFile
                    }
                } finally {
                    candidate.delete()
                }
            }
            throw Exception("El sticker animado es demasiado pesado para WhatsApp incluso con máxima compresión.")
        } finally {
            encodeFrames.forEach { if (!it.bitmap.isRecycled) it.bitmap.recycle() }
        }
    }

    /** Keeps every sampled frame and normalizes decoder timestamps into a valid 10-second window. */
    private fun normalizeFrameTimestamps(frames: List<DecodedFrame>, maxDurationMs: Long): List<DecodedFrame> {
        if (frames.size < 2) return frames
        val normalized = FrameTimeline.normalize(frames.map { it.timestampMs }, maxDurationMs)
        return frames.zip(normalized).map { (frame, timestamp) -> frame.copy(timestampMs = timestamp) }
    }

    private suspend fun validateAnimatedOutput(context: Context, file: File) {
        require(file.isFile && file.length() in 1..MAX_ANIMATED_BYTES.toLong()) { "El archivo animado final no es válido." }
        val decoder = WebPDecoder(context)
        try {
            decoder.setDataSource(Uri.fromFile(file))
            val info = decoder.decodeInfo()
            require(info.hasAnimation && info.frameCount in 2..MAX_OUTPUT_FRAMES) {
                "El archivo generado no conserva una animación con varios cuadros."
            }
            var decodedFrames = 0
            while (decoder.hasNextFrame()) {
                currentCoroutineContext().ensureActive()
                decoder.decodeNextFrame()
                decodedFrames++
                require(decodedFrames <= MAX_OUTPUT_FRAMES) { "El archivo generado excede el máximo de cuadros." }
            }
            require(decodedFrames >= 2) { "No se pudieron decodificar los cuadros de la animación." }
        } finally {
            decoder.release()
        }
    }

    private suspend fun encodeAnimatedAtQuality(
        context: Context,
        frames: List<DecodedFrame>,
        outputFile: File,
        quality: Float
    ) = suspendCancellableCoroutine<Unit> { cont ->
        val first = frames.first()
        val encoder = WebPAnimEncoder(
            context = context,
            width = first.bitmap.width,
            height = first.bitmap.height,
            options = WebPAnimEncoderOptions(
                minimizeSize = false,
                animParams = WebPMuxAnimParams(
                    backgroundColor = Color.TRANSPARENT,
                    loopCount = 0 
                )
            )
        )
        encoder.configure(
            config = WebPConfig(
                lossless = WebPConfig.COMPRESSION_LOSSY,
                quality = quality
            ),
            preset = WebPPreset.WEBP_PRESET_PICTURE
        )

        try {
            val baseTimestamp = first.timestampMs
            for (frame in frames) {
                encoder.addFrame(frame.timestampMs - baseTimestamp, frame.bitmap)
            }
            val lastFrame = frames.last()
            
            val elapsed = (lastFrame.timestampMs - baseTimestamp).coerceAtLeast(0L)
            val previousFrameDuration = if (frames.size > 1) {
                (lastFrame.timestampMs - frames[frames.size - 2].timestampMs).coerceAtLeast(1L)
            } else 33L
            val finalFrameDuration = minOf(previousFrameDuration, MAX_ANIMATED_DURATION_MS - elapsed)
            require(finalFrameDuration > 0L) { "There is no time left for the final animation frame." }
            val totalDuration = elapsed + finalFrameDuration
            require(totalDuration in 1..MAX_ANIMATED_DURATION_MS) { "Animation exceeds the 10 second limit." }
            encoder.assemble(totalDuration, Uri.fromFile(outputFile))
            encoder.release()
            cont.resume(Unit)
        } catch (e: Exception) {
            encoder.release()
            cont.resumeWithException(e)
        }
    }
}
