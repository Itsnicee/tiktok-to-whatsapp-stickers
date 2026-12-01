package com.thenicebott.tiktokstickers.data

import android.content.Context
import com.thenicebott.tiktokstickers.StickerPack
import com.thenicebott.tiktokstickers.StickerPackRepository
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.security.MessageDigest
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import androidx.room.withTransaction
import org.json.JSONArray
import org.json.JSONObject

/**
 * Streams a versioned ZIP archive containing only the local sticker library originals and local
 * WhatsApp pack metadata/assets. Archive layout:
 *
 * - `manifest.json`: format/version, library records (`sticker` plus `library/<uuid>.webp`), and
 *   pack records (`metadata` plus referenced `packs/<identifier>/<asset>` paths).
 * - `library/<uuid>.webp`: original WebP bytes.
 * - `packs/<identifier>/<asset>`: only files referenced by that pack's JSON metadata.
 *
 * No WebView state, cookies, credentials, messages, or browser cache are read or written. Restore
 * validates every path, hash, type, declared size, and reference before it changes local state.
 * Data is extracted to a private staging directory first. Sticker rows are merged by content hash;
 * an existing pack identifier is replaced only after its full replacement directory is staged.
 */
class LibraryBackupManager(private val context: Context) {
    private val appContext = context.applicationContext
    private val database = StickerLibraryDatabase.get(appContext)
    private val dao = database.stickerDao()
    private val libraryRepository = StickerLibraryRepository(appContext, dao)
    private val operationMutex = Mutex()
    private val libraryFiles = File(appContext.filesDir, "sticker-library/originals")
    private val packsRoot = File(appContext.filesDir, "stickerpacks")

    suspend fun export(destination: File): BackupResult = operationMutex.withLock {
        withContext(Dispatchers.IO) { exportBlocking(destination) }
    }

    suspend fun restore(archive: File): BackupResult = operationMutex.withLock {
        withContext(Dispatchers.IO) { restoreBlocking(archive) }
    }

    private suspend fun exportBlocking(destination: File): BackupResult {
        val parent = destination.absoluteFile.parentFile ?: return BackupResult.Failed("Destino de respaldo inválido.")
        if (!parent.exists() && !parent.mkdirs()) return BackupResult.Failed("No se pudo crear la carpeta de destino.")
        if (!parent.isDirectory) return BackupResult.Failed("El destino no es una carpeta.")

        val temp = File(parent, ".${destination.name}.${UUID.randomUUID()}.part")
        try {
            StickerPackRepository.loadPacks(appContext)
            val stickers = dao.getAll()
            val packs = StickerPackRepository.getAllPacks()
            val manifest = JSONObject().apply {
                put("format", FORMAT)
                put("version", VERSION)
                put("createdAt", System.currentTimeMillis())
                put("stickers", JSONArray().apply {
                    stickers.forEach { sticker ->
                        val file = libraryRepository.fileFor(sticker)
                            ?: throw IOException("Falta el archivo de biblioteca ${sticker.id}.")
                        val assetPath = "library/${sticker.id}.webp"
                        put(JSONObject().apply {
                            put("sticker", sticker.toJson())
                            put("asset", assetPath)
                        })
                    }
                })
                put("packs", JSONArray().apply {
                    packs.forEach { pack ->
                        validatePackMetadata(pack)
                        val assetPaths = JSONArray()
                        (pack.stickers.map { it.imageFileName } + pack.trayImageFile).distinct().forEach { name ->
                            val source = safePackFile(pack.identifier, name)
                                ?: throw IOException("Falta un archivo del paquete ${pack.identifier}.")
                            if (source.length() > MAX_ENTRY_BYTES) throw IOException("Un activo de paquete supera el límite permitido.")
                            assetPaths.put("packs/${pack.identifier}/$name")
                        }
                        put(JSONObject().apply {
                            put("metadata", pack.toJson())
                            put("assets", assetPaths)
                        })
                    }
                })
            }

            var totalBytes = 0L
            ZipOutputStream(BufferedOutputStream(FileOutputStream(temp))).use { zip ->
                writeZipEntry(zip, MANIFEST_PATH, manifest.toString().toByteArray(Charsets.UTF_8), MAX_MANIFEST_BYTES)
                stickers.forEach { sticker ->
                    val file = libraryRepository.fileFor(sticker) ?: throw IOException("Falta el original ${sticker.id}.")
                    totalBytes += addFile(zip, "library/${sticker.id}.webp", file, MAX_ENTRY_BYTES)
                    if (totalBytes > MAX_ARCHIVE_UNCOMPRESSED_BYTES) throw IOException("El respaldo supera el tamaño máximo.")
                }
                packs.forEach { pack ->
                    (pack.stickers.map { it.imageFileName } + pack.trayImageFile).distinct().forEach { name ->
                        val file = safePackFile(pack.identifier, name) ?: throw IOException("Falta el archivo $name.")
                        totalBytes += addFile(zip, "packs/${pack.identifier}/$name", file, MAX_ENTRY_BYTES)
                        if (totalBytes > MAX_ARCHIVE_UNCOMPRESSED_BYTES) throw IOException("El respaldo supera el tamaño máximo.")
                    }
                }
            }
            if (!commitFile(temp, destination)) throw IOException("No se pudo finalizar el archivo de respaldo.")
            return BackupResult.Completed(stickers.size, packs.size)
        } catch (error: CancellationException) {
            temp.delete()
            throw error
        } catch (error: Exception) {
            temp.delete()
            return BackupResult.Failed(error.message ?: "No se pudo crear el respaldo.")
        }
    }

    private suspend fun restoreBlocking(archive: File): BackupResult {
        if (!archive.isFile || archive.length() <= 0L) return BackupResult.Failed("El archivo de respaldo no existe o está vacío.")
        if (archive.length() > MAX_ARCHIVE_COMPRESSED_BYTES) return BackupResult.Failed("El archivo de respaldo supera el límite de 1 GiB.")

        val stagingRoot = File(appContext.cacheDir, "sticker-restore-${UUID.randomUUID()}")
        val extractedRoot = File(stagingRoot, "entries")
        val stagedPacksRoot = File(stagingRoot, "prepared-packs")
        val stagedOriginalsRoot = File(stagingRoot, "prepared-originals")
        val packMoves = mutableListOf<PackMove>()
        val installedOriginals = mutableListOf<File>()
        var roomCommitted = false
        try {
            if (!extractedRoot.mkdirs()) throw IOException("No se pudo crear el área temporal de restauración.")
            extractArchive(archive, extractedRoot)
            val manifestFile = File(extractedRoot, MANIFEST_PATH)
            if (!manifestFile.isFile || manifestFile.length() > MAX_MANIFEST_BYTES) throw IOException("Falta el manifiesto del respaldo.")
            val manifest = JSONObject(manifestFile.readText())
            if (manifest.optString("format") != FORMAT || manifest.optInt("version", -1) != VERSION) {
                throw IOException("Formato o versión de respaldo no compatible.")
            }
            val stickers = parseStickerRecords(manifest.optJSONArray("stickers") ?: JSONArray(), extractedRoot)
            val packs = parsePackRecords(manifest.optJSONArray("packs") ?: JSONArray(), extractedRoot)
            val expectedEntries = expectedArchiveEntries(stickers, packs)
            val actualEntries = extractedFiles(extractedRoot).toSet()
            if (actualEntries != expectedEntries + MANIFEST_PATH) throw IOException("El ZIP contiene archivos ausentes o no declarados.")

            StickerPackRepository.loadPacks(appContext)
            val currentPacks = StickerPackRepository.getAllPacks()
            val restoredIds = packs.map { it.pack.identifier }.toSet()
            val retainedExposedCount = currentPacks.count { it.exposedToWhatsApp && it.identifier !in restoredIds }
            val restoredExposedCount = packs.count { it.pack.exposedToWhatsApp }
            if (retainedExposedCount + restoredExposedCount > MAX_EXPOSED_PACKS) {
                throw IOException("La restauración excede el límite de 10 paquetes expuestos. Oculta paquetes antes de restaurar.")
            }

            if (!libraryFiles.exists() && !libraryFiles.mkdirs()) throw IOException("No se pudo crear la biblioteca local.")
            if (!stagedOriginalsRoot.mkdirs() && !stagedOriginalsRoot.isDirectory) throw IOException("No se pudo preparar la restauración de stickers.")
            val inserts = mutableListOf<LibrarySticker>()
            stickers.forEach { record ->
                val existingByHash = dao.getByHash(record.sticker.contentHash)
                if (existingByHash != null && libraryRepository.fileFor(existingByHash) != null) return@forEach
                if (existingByHash != null) throw IOException("La biblioteca tiene una entrada dañada para ${record.sticker.id}; conserva los datos y repárala antes de restaurar.")

                val restoredId = if (dao.getById(record.sticker.id) == null) record.sticker.id else UUID.randomUUID().toString()
                val fileName = "$restoredId.webp"
                val row = record.sticker.copy(id = restoredId, fileName = fileName)
                val stageFile = File(stagedOriginalsRoot, fileName)
                copyAndSync(record.file, stageFile, MAX_ENTRY_BYTES)
                val destination = File(libraryFiles, fileName)
                val pending = File(libraryFiles, ".$restoredId.restore-part")
                copyAndSync(stageFile, pending, MAX_ENTRY_BYTES)
                if (!pending.renameTo(destination)) throw IOException("No se pudo preparar un original restaurado.")
                installedOriginals.add(destination)
                inserts.add(row)
            }

            preparePackDirectories(packs, stagedPacksRoot, extractedRoot)
            val plannedMoves = packs.filter { stagedPack ->
                val existing = StickerPackRepository.getPackByIdentifier(stagedPack.pack.identifier)
                existing == null || existing.toJson().toString() != stagedPack.pack.toJson().toString()
            }
            if (!packsRoot.isDirectory && !packsRoot.mkdirs()) throw IOException("No se pudo crear la carpeta de paquetes.")
            commitPackDirectories(plannedMoves, stagedPacksRoot, stagingRoot, packMoves)

            database.withTransaction { inserts.forEach { dao.insert(it) } }
            roomCommitted = true

            // Update the in-process cache after the on-disk directories and Room rows are committed.
            val finalPackCache = (currentPacks.associateBy { it.identifier } + packs.associate { it.pack.identifier to it.pack }).values.toList()
            StickerPackRepository.replacePackCache(finalPackCache)
            packMoves.forEach { it.backup?.deleteRecursively() }
            return BackupResult.Completed(inserts.size, packs.size, demotedPacks = 0)
        } catch (error: CancellationException) {
            if (!roomCommitted) {
                rollbackPackMoves(packMoves)
                installedOriginals.forEach { it.delete() }
            }
            throw error
        } catch (error: Exception) {
            if (!roomCommitted) {
                rollbackPackMoves(packMoves)
                installedOriginals.forEach { it.delete() }
            }
            return BackupResult.Failed(error.message ?: "No se pudo restaurar el respaldo.")
        } finally {
            stagingRoot.deleteRecursively()
        }
    }

    private fun parseStickerRecords(array: JSONArray, extracted: File): List<StickerRecord> {
        if (array.length() > MAX_STICKERS) throw IOException("El respaldo contiene demasiados stickers.")
        val seenIds = HashSet<String>()
        val seenHashes = HashSet<String>()
        return (0 until array.length()).map { index ->
            val item = array.getJSONObject(index)
            val sticker = LibrarySticker.fromJson(item.getJSONObject("sticker"))
            if (!sticker.id.matches(Regex("[A-Za-z0-9_-]{1,128}"))) throw IOException("Identificador de sticker inválido.")
            if (!sticker.contentHash.matches(Regex("[0-9a-f]{64}"))) throw IOException("Hash de sticker inválido.")
            if (!seenIds.add(sticker.id) || !seenHashes.add(sticker.contentHash)) throw IOException("El manifiesto contiene duplicados.")
            val asset = item.getString("asset")
            if (asset != "library/${sticker.id}.webp") throw IOException("Ruta de biblioteca inválida.")
            val file = safeExtractedFile(extracted, asset)
            if (!file.isFile || file.length() > MAX_ENTRY_BYTES || !isWebp(file)) throw IOException("Original WebP inválido: ${sticker.id}.")
            if (sha256(file) != sticker.contentHash) throw IOException("El hash del original no coincide: ${sticker.id}.")
            StickerRecord(sticker, file, asset)
        }
    }

    private fun parsePackRecords(array: JSONArray, extracted: File): List<PackRecord> {
        if (array.length() > MAX_PACKS) throw IOException("El respaldo contiene demasiados paquetes.")
        val ids = HashSet<String>()
        return (0 until array.length()).map { index ->
            val item = array.getJSONObject(index)
            val pack = StickerPack.fromJson(item.getJSONObject("metadata").toString())
            validatePackMetadata(pack)
            if (!ids.add(pack.identifier)) throw IOException("El manifiesto repite un paquete.")
            val expectedNames = (pack.stickers.map { it.imageFileName } + pack.trayImageFile).distinct()
            val assets = item.optJSONArray("assets") ?: JSONArray()
            val paths = (0 until assets.length()).map { assets.getString(it) }
            val expected = expectedNames.map { "packs/${pack.identifier}/$it" }.toSet()
            if (paths.toSet() != expected || paths.size != expected.size) throw IOException("La lista de activos del paquete no coincide.")
            paths.forEach { path ->
                val file = safeExtractedFile(extracted, path)
                if (!file.isFile || file.length() > MAX_ENTRY_BYTES) throw IOException("Falta un activo de ${pack.name}.")
                val assetName = path.substringAfterLast('/')
                if (assetName == pack.trayImageFile) {
                    if (!isPng(file)) throw IOException("El icono del paquete no es PNG.")
                } else if (!isWebp(file)) throw IOException("Un sticker del paquete no es WebP.")
            }
            PackRecord(pack, paths)
        }
    }

    private fun preparePackDirectories(packs: List<PackRecord>, preparedRoot: File, extractedRoot: File) {
        if (!preparedRoot.mkdirs() && !preparedRoot.isDirectory) throw IOException("No se pudo preparar la restauración de paquetes.")
        packs.forEach { record ->
            val dir = File(preparedRoot, record.pack.identifier)
            if (!dir.mkdirs()) throw IOException("No se pudo preparar el paquete ${record.pack.name}.")
            File(dir, PACK_METADATA).writeText(record.pack.toJson().toString())
            record.assets.forEach { path ->
                val name = path.substringAfterLast('/')
                val source = safeExtractedFile(extractedRoot, path)
                copyAndSync(source, File(dir, name), MAX_ENTRY_BYTES)
            }
        }
    }

    private fun commitPackDirectories(
        packs: List<PackRecord>,
        preparedRoot: File,
        stagingRoot: File,
        moves: MutableList<PackMove>
    ) {
        packs.forEach { record ->
            val id = record.pack.identifier
            val destination = File(packsRoot, id)
            val prepared = File(preparedRoot, id)
            val backup = if (destination.exists()) File(stagingRoot, "old-pack-$id") else null
            if (backup != null && !destination.renameTo(backup)) throw IOException("No se pudo conservar el paquete anterior.")
            if (!prepared.renameTo(destination)) {
                if (backup != null) backup.renameTo(destination)
                throw IOException("No se pudo instalar el paquete ${record.pack.name}.")
            }
            moves.add(PackMove(destination, backup))
        }
    }

    private fun rollbackPackMoves(moves: MutableList<PackMove>) {
        moves.asReversed().forEach { move ->
            move.destination.deleteRecursively()
            move.backup?.renameTo(move.destination)
        }
        moves.clear()
    }

    private fun extractArchive(archive: File, outputRoot: File) {
        var total = 0L
        var count = 0
        val names = HashSet<String>()
        ZipInputStream(BufferedInputStream(FileInputStream(archive))).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                if (entry.isDirectory) throw IOException("No se permiten carpetas explícitas en el ZIP.")
                count++
                if (count > MAX_ENTRIES) throw IOException("El ZIP tiene demasiados elementos.")
                validateArchivePath(entry.name)
                if (!names.add(entry.name)) throw IOException("El ZIP repite una ruta.")
                if (entry.size > MAX_ENTRY_BYTES) throw IOException("Un elemento del ZIP excede 50 MiB.")
                val target = safeExtractedFile(outputRoot, entry.name)
                target.parentFile?.mkdirs()
                var written = 0L
                FileOutputStream(target).use { output ->
                    val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                    while (true) {
                        val read = zip.read(buffer)
                        if (read < 0) break
                        written += read
                        total += read
                        if (written > MAX_ENTRY_BYTES || total > MAX_ARCHIVE_UNCOMPRESSED_BYTES) {
                            throw IOException("El contenido descomprimido supera los límites permitidos.")
                        }
                        output.write(buffer, 0, read)
                    }
                    output.fd.sync()
                }
                if (entry.size >= 0 && entry.size != written) throw IOException("Tamaño inconsistente en ${entry.name}.")
                zip.closeEntry()
            }
        }
        if (MANIFEST_PATH !in names) throw IOException("Falta el manifiesto del respaldo.")
    }

    private fun validateArchivePath(path: String) {
        if (path.length !in 1..256 || path.startsWith('/') || path.contains('\\') || path.split('/').any { it.isBlank() || it == "." || it == ".." }) {
            throw IOException("Ruta no permitida en el ZIP.")
        }
        val valid = path == MANIFEST_PATH ||
            path.matches(Regex("library/[A-Za-z0-9_.-]{1,128}\\.webp")) ||
            path.matches(Regex("packs/[A-Za-z0-9_.-]{1,128}/[A-Za-z0-9_.-]{1,128}"))
        if (!valid) throw IOException("Ruta no reconocida en el ZIP: $path")
    }

    private fun safeExtractedFile(root: File, relative: String): File {
        validateArchivePath(relative)
        val canonicalRoot = root.canonicalFile
        val file = File(root, relative).canonicalFile
        if (file != canonicalRoot && !file.path.startsWith(canonicalRoot.path + File.separator)) {
            throw IOException("Ruta fuera del área temporal.")
        }
        return file
    }

    private fun expectedArchiveEntries(stickers: List<StickerRecord>, packs: List<PackRecord>): Set<String> = buildSet {
        addAll(stickers.map { it.asset })
        packs.forEach { addAll(it.assets) }
    }

    private fun extractedFiles(root: File): Set<String> {
        val rootCanonical = root.canonicalFile
        val files = linkedSetOf<String>()
        root.walkTopDown().filter { it.isFile }.forEach { file ->
            val canonical = file.canonicalFile
            if (!canonical.path.startsWith(rootCanonical.path + File.separator)) throw IOException("Archivo fuera del área temporal.")
            files.add(canonical.relativeTo(rootCanonical).invariantSeparatorsPath)
        }
        return files
    }

    private fun safePackFile(identifier: String, name: String): File? {
        if (!identifier.matches(Regex("[A-Za-z0-9_.-]{1,128}")) || !StickerPackRepository.isSafeAssetName(name)) return null
        val root = File(packsRoot, identifier).canonicalFile
        val file = File(root, name).canonicalFile
        return file.takeIf { it.parentFile == root && it.isFile }
    }

    private fun validatePackMetadata(pack: StickerPack) {
        if (!pack.identifier.matches(Regex("[A-Za-z0-9_.-]{1,128}")) || pack.identifier == "." || pack.identifier == "..") {
            throw IOException("Identificador de paquete inválido.")
        }
            if (pack.name.isBlank() || pack.name.length > 128 || pack.publisher.length > 128 || pack.stickers.size !in 3..30 ||
            !StickerPackRepository.isSafeAssetName(pack.trayImageFile) || !pack.trayImageFile.endsWith(".png", true) ||
            pack.stickers.any { !StickerPackRepository.isSafeAssetName(it.imageFileName) || !it.imageFileName.endsWith(".webp", true) } ||
            pack.stickers.map { it.imageFileName }.distinct().size != pack.stickers.size
        ) throw IOException("Metadatos inválidos para el paquete ${pack.name}.")
    }

    private fun addFile(zip: ZipOutputStream, path: String, file: File, maxBytes: Long): Long {
        if (!file.isFile || file.length() > maxBytes) throw IOException("Archivo ausente o demasiado grande: $path")
        zip.putNextEntry(ZipEntry(path))
        var total = 0L
        FileInputStream(file).use { input ->
            val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                total += read
                if (total > maxBytes) throw IOException("Archivo demasiado grande: $path")
                zip.write(buffer, 0, read)
            }
        }
        zip.closeEntry()
        return total
    }

    private fun writeZipEntry(zip: ZipOutputStream, path: String, bytes: ByteArray, maxBytes: Long) {
        if (bytes.size > maxBytes) throw IOException("El manifiesto es demasiado grande.")
        zip.putNextEntry(ZipEntry(path))
        zip.write(bytes)
        zip.closeEntry()
    }

    private fun copyAndSync(source: File, destination: File, maxBytes: Long) {
        destination.parentFile?.mkdirs()
        var copied = 0L
        FileInputStream(source).use { input ->
            FileOutputStream(destination).use { output ->
                val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                while (true) {
                    val read = input.read(buffer)
                    if (read < 0) break
                    copied += read
                    if (copied > maxBytes) throw IOException("Un archivo restaurado supera el límite.")
                    output.write(buffer, 0, read)
                }
                output.fd.sync()
            }
        }
    }

    private fun commitFile(temp: File, destination: File): Boolean {
        if (!destination.exists()) return temp.renameTo(destination)
        val backup = File(destination.parentFile, ".${destination.name}.${UUID.randomUUID()}.old")
        if (!destination.renameTo(backup)) return false
        if (temp.renameTo(destination)) {
            backup.delete()
            return true
        }
        backup.renameTo(destination)
        return false
    }

    private fun isWebp(file: File): Boolean = hasHeader(file, "RIFF", 0) && hasHeader(file, "WEBP", 8)

    private fun isPng(file: File): Boolean = try {
        FileInputStream(file).use { input ->
            val header = ByteArray(8)
            input.read(header) == 8 && header.contentEquals(byteArrayOf(0x89.toByte(), 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a))
        }
    } catch (_: Exception) { false }

    private fun hasHeader(file: File, expected: String, offset: Int): Boolean = try {
        FileInputStream(file).use { input ->
            if (offset > 0 && input.skip(offset.toLong()) != offset.toLong()) return@use false
            val bytes = ByteArray(expected.length)
            input.read(bytes) == bytes.size && String(bytes, Charsets.US_ASCII) == expected
        }
    } catch (_: Exception) { false }

    private fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        FileInputStream(file).use { input ->
            val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                digest.update(buffer, 0, read)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    private data class StickerRecord(val sticker: LibrarySticker, val file: File, val asset: String)
    private data class PackRecord(val pack: StickerPack, val assets: List<String>)
    private data class PackMove(val destination: File, val backup: File?)

    sealed class BackupResult {
        data class Completed(val stickers: Int, val packs: Int, val demotedPacks: Int = 0) : BackupResult()
        data class Failed(val reason: String) : BackupResult()
    }

    companion object {
        private const val FORMAT = "tiktok-stickers-library-backup"
        private const val VERSION = 1
        private const val MANIFEST_PATH = "manifest.json"
        private const val PACK_METADATA = "pack.json"
        private const val MAX_ENTRY_BYTES = 50L * 1024L * 1024L
        private const val MAX_ARCHIVE_UNCOMPRESSED_BYTES = 1024L * 1024L * 1024L
        private const val MAX_ARCHIVE_COMPRESSED_BYTES = 1024L * 1024L * 1024L
        private const val MAX_MANIFEST_BYTES = 16L * 1024L * 1024L
        private const val MAX_ENTRIES = 20_000
        private const val MAX_STICKERS = 10_000
        private const val MAX_PACKS = 10_000
        private const val MAX_EXPOSED_PACKS = 10
    }
}
