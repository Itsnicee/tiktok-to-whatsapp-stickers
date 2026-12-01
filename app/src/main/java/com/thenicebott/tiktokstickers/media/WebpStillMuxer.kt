package com.thenicebott.tiktokstickers.media

import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.nio.charset.StandardCharsets

/** Wraps a supported still WebP bitstream in a two-frame animated RIFF container, unchanged. */
object WebpStillMuxer {
    private const val MAX_INPUT_BYTES = 100 * 1024
    private const val MAX_OUTPUT_BYTES = 500 * 1024
    private const val FRAME_DURATION_MS = 500

    data class Result(val file: File, val width: Int, val height: Int, val hasAlpha: Boolean, val frameCount: Int)
    private data class Chunk(val fourCc: String, val data: ByteArray, val fullBytes: ByteArray)
    private data class Still(val width: Int, val height: Int, val alpha: Boolean, val iccp: ByteArray?, val frameData: ByteArray)

    @Throws(IOException::class)
    fun wrapTwice(input: File, output: File): Result {
        require(input.isFile && input.length() in 12..MAX_INPUT_BYTES.toLong()) { "El WebP fijo excede el tamaño admitido" }
        val bytes = input.readBytes()
        val still = parseStill(bytes)
        val resultBytes = buildAnimated(still)
        require(resultBytes.size <= MAX_OUTPUT_BYTES) { "El sticker animado excede el límite permitido" }
        validateContainer(resultBytes, still)

        output.parentFile?.mkdirs()
        val temp = File(output.parentFile, "${output.name}.${java.util.UUID.randomUUID()}.tmp")
        try {
            FileOutputStream(temp).use { it.write(resultBytes); it.fd.sync() }
            if (!temp.renameTo(output)) {
                // Copy only after the complete candidate has been written and validated.
                temp.copyTo(output, overwrite = true)
            }
            require(output.isFile && output.length() == resultBytes.size.toLong()) { "No se pudo guardar el WebP animado" }
            return Result(output, still.width, still.height, still.alpha, 2)
        } finally {
            temp.delete()
        }
    }

    private fun parseStill(bytes: ByteArray): Still {
        require(bytes.size in 12..MAX_INPUT_BYTES && ascii(bytes, 0, 4) == "RIFF" && ascii(bytes, 8, 4) == "WEBP") {
            "Contenedor WebP no válido"
        }
        require(readU32(bytes, 4) == bytes.size - 8L) { "Tamaño RIFF no coincide con el archivo" }
        val chunks = readChunks(bytes, 12, bytes.size)
        require(chunks.isNotEmpty()) { "El WebP no contiene datos de imagen" }
        val vp8x = chunks.filter { it.fourCc == "VP8X" }
        val alphaChunks = chunks.filter { it.fourCc == "ALPH" }
        val bitstreams = chunks.filter { it.fourCc == "VP8 " || it.fourCc == "VP8L" }
        val profiles = chunks.filter { it.fourCc == "ICCP" }
        require(vp8x.size <= 1 && alphaChunks.size <= 1 && bitstreams.size == 1 && profiles.size <= 1) {
            "WebP fijo con estructura ambigua o no soportada"
        }
        require(chunks.none { it.fourCc !in setOf("VP8X", "ICCP", "ALPH", "VP8 ", "VP8L") }) {
            "El WebP contiene metadatos o chunks no admitidos para este mux"
        }
        require(chunks.none { it.fourCc == "ANIM" || it.fourCc == "ANMF" }) { "El archivo de origen ya está animado" }

        val bitstream = bitstreams.single()
        val bitstreamSize = imageSize(bitstream)
        val ext = vp8x.singleOrNull()
        val width = ext?.let { readU24(it.data, 4) + 1 } ?: bitstreamSize.first
        val height = ext?.let { readU24(it.data, 7) + 1 } ?: bitstreamSize.second
        require(width == bitstreamSize.first && height == bitstreamSize.second && width in 1..512 && height in 1..512) {
            "Dimensiones del WebP no válidas o incompatibles"
        }
        if (ext != null) {
            require(ext.data.size == 10 && ext.data[0].toInt() and 0x02 == 0) { "El WebP extendido ya declara animación o no es válido" }
            val hasIccFlag = ext.data[0].toInt() and 0x20 != 0
            val hasAlphaFlag = ext.data[0].toInt() and 0x10 != 0
            require(hasIccFlag == profiles.isNotEmpty()) { "Indicador ICCP inconsistente" }
            require(!hasAlphaFlag || alphaChunks.isNotEmpty() || bitstream.fourCc == "VP8L" && bitstreamSize.third) {
                "Indicador de transparencia sin datos alpha"
            }
        }
        require(alphaChunks.isEmpty() || bitstream.fourCc == "VP8 " && ext != null) {
            "Chunk ALPH solo se admite junto con VP8 extendido"
        }
        val hasAlpha = alphaChunks.isNotEmpty() || bitstream.fourCc == "VP8L" && bitstreamSize.third ||
            ((ext?.data?.get(0)?.toInt() ?: 0) and 0x10) != 0

        val frameDataOut = ByteArrayOutputStream()
        alphaChunks.forEach { frameDataOut.write(it.fullBytes) }
        frameDataOut.write(bitstream.fullBytes)
        return Still(width, height, hasAlpha, profiles.singleOrNull()?.fullBytes, frameDataOut.toByteArray())
    }

    private fun imageSize(chunk: Chunk): Triple<Int, Int, Boolean> = when (chunk.fourCc) {
        "VP8 " -> {
            require(chunk.data.size >= 10 && chunk.data[3] == 0x9d.toByte() && chunk.data[4] == 0x01.toByte() && chunk.data[5] == 0x2a.toByte()) {
                "Cabecera VP8 no válida"
            }
            val width = readU16(chunk.data, 6) and 0x3fff
            val height = readU16(chunk.data, 8) and 0x3fff
            Triple(width, height, false)
        }
        "VP8L" -> {
            require(chunk.data.size >= 5 && chunk.data[0] == 0x2f.toByte()) { "Cabecera VP8L no válida" }
            val bits = readU32(chunk.data, 1).toInt()
            Triple((bits and 0x3fff) + 1, ((bits ushr 14) and 0x3fff) + 1, bits and (1 shl 28) != 0)
        }
        else -> error("Bitstream no compatible")
    }

    private fun buildAnimated(still: Still): ByteArray {
        val chunks = ByteArrayOutputStream()
        val flags = (if (still.alpha) 0x10 else 0) or (if (still.iccp != null) 0x20 else 0) or 0x02
        val vp8x = ByteArray(10)
        vp8x[0] = flags.toByte()
        writeU24(vp8x, 4, still.width - 1)
        writeU24(vp8x, 7, still.height - 1)
        writeChunk(chunks, "VP8X", vp8x)
        still.iccp?.let { chunks.write(it) }
        writeChunk(chunks, "ANIM", byteArrayOf(0, 0, 0, 0, 0, 0)) // transparent BG, infinite loop
        repeat(2) {
            val frame = ByteArrayOutputStream()
            val header = ByteArray(16)
            writeU24(header, 0, 0) // frame X * 2
            writeU24(header, 3, 0) // frame Y * 2
            writeU24(header, 6, still.width - 1)
            writeU24(header, 9, still.height - 1)
            writeU24(header, 12, FRAME_DURATION_MS)
            header[15] = 0x02 // replace canvas, do not alpha blend with prior frame
            frame.write(header)
            frame.write(still.frameData)
            writeChunk(chunks, "ANMF", frame.toByteArray())
        }
        val payload = chunks.toByteArray()
        val output = ByteArrayOutputStream(12 + payload.size)
        output.write("RIFF".toByteArray(StandardCharsets.US_ASCII))
        writeU32(output, payload.size + 4L)
        output.write("WEBP".toByteArray(StandardCharsets.US_ASCII))
        output.write(payload)
        return output.toByteArray()
    }

    private fun validateContainer(bytes: ByteArray, expected: Still) {
        require(ascii(bytes, 0, 4) == "RIFF" && ascii(bytes, 8, 4) == "WEBP" && readU32(bytes, 4) == bytes.size - 8L)
        val chunks = readChunks(bytes, 12, bytes.size)
        require(chunks.count { it.fourCc == "ANMF" } == 2 && chunks.count { it.fourCc == "ANIM" } == 1)
        require(chunks.firstOrNull()?.fourCc == "VP8X" && chunks.first().data[0].toInt() and 0x02 != 0)
        val frames = chunks.filter { it.fourCc == "ANMF" }
        frames.forEach { frame ->
            require(frame.data.size >= 16 && readU24(frame.data, 12) == FRAME_DURATION_MS)
            require(frame.data.copyOfRange(16, frame.data.size).contentEquals(expected.frameData))
        }
    }

    private fun readChunks(bytes: ByteArray, start: Int, end: Int): List<Chunk> {
        val chunks = mutableListOf<Chunk>()
        var offset = start
        while (offset < end) {
            require(offset + 8 <= end) { "Chunk WebP incompleto" }
            val name = ascii(bytes, offset, 4)
            val sizeLong = readU32(bytes, offset + 4)
            require(sizeLong <= Int.MAX_VALUE && offset + 8L + sizeLong <= end) { "Tamaño de chunk inválido" }
            val size = sizeLong.toInt()
            val paddedSize = size + (size and 1)
            require(offset + 8 + paddedSize <= end) { "Padding de chunk incompleto" }
            if (size and 1 == 1) require(bytes[offset + 8 + size] == 0.toByte()) { "Padding RIFF no válido" }
            chunks += Chunk(name, bytes.copyOfRange(offset + 8, offset + 8 + size), bytes.copyOfRange(offset, offset + 8 + paddedSize))
            offset += 8 + paddedSize
        }
        require(offset == end)
        return chunks
    }

    private fun writeChunk(out: ByteArrayOutputStream, fourCc: String, data: ByteArray) {
        require(fourCc.length == 4)
        out.write(fourCc.toByteArray(StandardCharsets.US_ASCII))
        writeU32(out, data.size.toLong())
        out.write(data)
        if (data.size and 1 == 1) out.write(0)
    }

    private fun ascii(bytes: ByteArray, offset: Int, length: Int) =
        String(bytes, offset, length, StandardCharsets.US_ASCII)

    private fun readU16(bytes: ByteArray, offset: Int) =
        (bytes[offset].toInt() and 0xff) or ((bytes[offset + 1].toInt() and 0xff) shl 8)

    private fun readU24(bytes: ByteArray, offset: Int) =
        (bytes[offset].toInt() and 0xff) or ((bytes[offset + 1].toInt() and 0xff) shl 8) or ((bytes[offset + 2].toInt() and 0xff) shl 16)

    private fun readU32(bytes: ByteArray, offset: Int): Long =
        (bytes[offset].toLong() and 0xff) or ((bytes[offset + 1].toLong() and 0xff) shl 8) or
            ((bytes[offset + 2].toLong() and 0xff) shl 16) or ((bytes[offset + 3].toLong() and 0xff) shl 24)

    private fun writeU24(bytes: ByteArray, offset: Int, value: Int) {
        require(value in 0..0xffffff)
        bytes[offset] = value.toByte(); bytes[offset + 1] = (value ushr 8).toByte(); bytes[offset + 2] = (value ushr 16).toByte()
    }

    private fun writeU32(out: ByteArrayOutputStream, value: Long) {
        require(value in 0..0xffffffffL)
        out.write(value.toInt() and 0xff); out.write((value ushr 8).toInt() and 0xff)
        out.write((value ushr 16).toInt() and 0xff); out.write((value ushr 24).toInt() and 0xff)
    }
}
