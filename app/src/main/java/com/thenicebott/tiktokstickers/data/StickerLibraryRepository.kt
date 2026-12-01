package com.thenicebott.tiktokstickers.data

import android.content.Context
import android.graphics.BitmapFactory
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.security.MessageDigest
import java.util.UUID

/**
 * Owns private original files and their Room catalog. Files are installed before their row is
 * committed; failed imports clean up only the file created by that import.
 */
class StickerLibraryRepository(
    context: Context,
    private val dao: LibraryStickerDao = StickerLibraryDatabase.get(context).stickerDao()
) {
    private val appContext = context.applicationContext
    private val root = File(appContext.filesDir, "sticker-library")
    private val originals = File(root, "originals")
    private val importMutex = Mutex()

    init {
        originals.mkdirs()
    }

    fun observeStickers(): Flow<List<LibrarySticker>> = dao.observeAll()

    suspend fun getAll(): List<LibrarySticker> = dao.getAll()

    suspend fun getById(id: String): LibrarySticker? = dao.getById(id)

    /** Returns the private original, or null if the catalog entry/file is missing. */
    fun fileFor(sticker: LibrarySticker): File? {
        val file = File(originals, sticker.fileName)
        val canonicalRoot = originals.canonicalFile
        val canonicalFile = file.canonicalFile
        return canonicalFile.takeIf {
            it.parentFile == canonicalRoot && it.isFile && it.length() > 0L
        }
    }

    suspend fun importSticker(
        sourceFile: File,
        animated: Boolean,
        name: String = "",
        tags: List<String> = emptyList(),
        durationMs: Long = 0L,
        source: String = "local"
    ): ImportStickerResult = importMutex.withLock {
        if (!sourceFile.isFile || sourceFile.length() <= 0L) {
            return@withLock ImportStickerResult.Failed("El archivo está vacío o no existe.")
        }
        if (sourceFile.length() > MAX_SOURCE_BYTES) {
            return@withLock ImportStickerResult.Failed("El sticker supera el límite de 50 MiB.")
        }
        if (!isWebp(sourceFile)) {
            return@withLock ImportStickerResult.Failed("El archivo no es un WebP válido.")
        }

        val hash = try {
            sha256(sourceFile)
        } catch (error: Exception) {
            return@withLock ImportStickerResult.Failed(error.message ?: "No se pudo leer el archivo.")
        }
        dao.getByHash(hash)?.let { existing ->
            if (fileFor(existing) != null) return@withLock ImportStickerResult.Duplicate(existing)
            // Repair an interrupted/externally damaged entry before attempting the same hash again.
            dao.deleteById(existing.id)
        }

        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(sourceFile.absolutePath, bounds)
        val id = UUID.randomUUID().toString()
        val fileName = "$id.webp"
        val destination = File(originals, fileName)
        val staging = File(originals, ".$id.part")
        try {
            sourceFile.inputStream().use { input ->
                FileOutputStream(staging).use { output -> input.copyTo(output); output.fd.sync() }
            }
            if (!staging.renameTo(destination)) throw IllegalStateException("No se pudo guardar el archivo local.")

            val sticker = LibrarySticker(
                id = id,
                contentHash = hash,
                fileName = fileName,
                animated = animated,
                width = bounds.outWidth.coerceAtLeast(0),
                height = bounds.outHeight.coerceAtLeast(0),
                durationMs = durationMs.coerceAtLeast(0),
                name = name.trim(),
                tags = tags.map(String::trim).filter(String::isNotEmpty).distinct(),
                createdAt = System.currentTimeMillis(),
                source = source.take(64)
            )
            dao.insert(sticker)
            ImportStickerResult.Saved(sticker)
        } catch (error: CancellationException) {
            staging.delete()
            destination.delete()
            throw error
        } catch (error: Exception) {
            staging.delete()
            destination.delete()
            // A simultaneous import can win the unique-hash race; report that as a duplicate.
            val existing = runCatching { dao.getByHash(hash) }.getOrNull()
            if (existing != null && fileFor(existing) != null) ImportStickerResult.Duplicate(existing)
            else ImportStickerResult.Failed(error.message ?: "No se pudo guardar el sticker.")
        }
    }

    suspend fun update(sticker: LibrarySticker): Boolean {
        if (dao.getById(sticker.id) == null) return false
        dao.update(sticker.copy(
            name = sticker.name.trim(),
            tags = sticker.tags.map(String::trim).filter(String::isNotEmpty).distinct()
        ))
        return true
    }

    suspend fun setFavorite(id: String, favorite: Boolean): Boolean {
        val sticker = dao.getById(id) ?: return false
        dao.update(sticker.copy(favorite = favorite))
        return true
    }

    /** Pass false when the sticker is referenced by an object that must be preserved. */
    suspend fun delete(id: String, allowDelete: (LibrarySticker) -> Boolean = { true }): Boolean {
        val sticker = dao.getById(id) ?: return false
        if (!allowDelete(sticker)) return false
        if (dao.deleteById(id) == 0) return false
        fileFor(sticker)?.delete()
        return true
    }

    /** Removes only unreferenced temporary/orphan files in this library's private directory. */
    suspend fun collectOrphanedFiles(): Int {
        val referenced = dao.getAll().mapTo(HashSet()) { it.fileName }
        var removed = 0
        originals.listFiles()?.forEach { file ->
            if (file.isFile && (file.name.endsWith(".part") || file.name.endsWith(".webp") && file.name !in referenced)) {
                if (file.delete()) removed++
            }
        }
        return removed
    }

    private fun isWebp(file: File): Boolean = try {
        FileInputStream(file).use { input ->
            val header = ByteArray(12)
            input.read(header) == 12 &&
                String(header, 0, 4, Charsets.US_ASCII) == "RIFF" &&
                String(header, 8, 4, Charsets.US_ASCII) == "WEBP"
        }
    } catch (_: Exception) {
        false
    }

    private fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                digest.update(buffer, 0, count)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    companion object {
        private const val MAX_SOURCE_BYTES = 50L * 1024L * 1024L
    }
}
