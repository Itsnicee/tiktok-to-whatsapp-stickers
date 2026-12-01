package com.thenicebott.tiktokstickers

import android.content.Context
import java.io.File

object StickerPackRepository {

    private val packs = mutableListOf<StickerPack>()
    private var isLoaded = false
    private val lock = Any()

    private fun isSafeIdentifier(identifier: String): Boolean =
        identifier.matches(Regex("[A-Za-z0-9_.-]{1,128}")) && identifier != "." && identifier != ".."

    fun getStickerPackDir(context: Context, identifier: String): File {
        require(isSafeIdentifier(identifier)) { "Invalid pack identifier" }
        val dir = File(context.filesDir, "stickerpacks/$identifier")
        if (!dir.exists()) dir.mkdirs()
        return dir
    }

    fun loadPacks(context: Context) {
        synchronized(lock) {
            if (isLoaded) return
            packs.clear()
            val packsDir = File(context.filesDir, "stickerpacks")
            if (packsDir.exists() && packsDir.isDirectory) {
                val root = packsDir.canonicalFile
                packsDir.listFiles()?.forEach { dir ->
                    if (dir.isDirectory && isSafeIdentifier(dir.name) && dir.canonicalFile.parentFile == root) {
                        val packFile = File(dir, "pack.json")
                        if (packFile.isFile && packFile.length() <= MAX_PACK_JSON_BYTES) {
                            try {
                                val pack = StickerPack.fromJson(packFile.readText())
                                if (pack.identifier == dir.name && isValidPack(pack)) packs.add(pack)
                            } catch (e: Exception) {
                                android.util.Log.e("TikTokStickers", "Error loading pack ${dir.name}", e)
                            }
                        }
                    }
                }
            }
            isLoaded = true
        }
    }

    fun setPack(context: Context, pack: StickerPack) {
        require(isValidPack(pack)) { "Invalid sticker pack" }
        loadPacks(context)
        synchronized(lock) {
            val exposedElsewhere = packs.count { it.exposedToWhatsApp && it.identifier != pack.identifier }
            require(!pack.exposedToWhatsApp || exposedElsewhere < MAX_EXPOSED_PACKS) {
                "WhatsApp permite hasta $MAX_EXPOSED_PACKS paquetes expuestos. Oculta uno antes de exponer otro."
            }
        }
        val dir = getStickerPackDir(context, pack.identifier)
        val packFile = File(dir, "pack.json")
        val temp = File(dir, "pack.json.tmp-${java.util.UUID.randomUUID()}")
        try {
            temp.writeText(pack.toJson().toString())
            if (!temp.renameTo(packFile)) {
                // On filesystems that do not replace atomically, keep the previous catalog intact.
                val replacement = File(dir, "pack.json.new-${java.util.UUID.randomUUID()}")
                temp.copyTo(replacement, overwrite = true)
                if (!replacement.renameTo(packFile)) {
                    replacement.delete()
                    throw java.io.IOException("Could not commit sticker pack metadata")
                }
            }
        } finally {
            temp.delete()
        }
        synchronized(lock) {
            val existingIndex = packs.indexOfFirst { it.identifier == pack.identifier }
            if (existingIndex >= 0) packs[existingIndex] = pack else packs.add(pack)
            isLoaded = true
        }
    }

    fun getPackByIdentifier(identifier: String): StickerPack? = synchronized(lock) {
        if (!isSafeIdentifier(identifier)) null else packs.find { it.identifier == identifier }
    }

    /** Removes a local pack after the UI confirms the user understands WhatsApp may still reference it. */
    fun removePack(context: Context, identifier: String): Boolean {
        if (!isSafeIdentifier(identifier)) return false
        loadPacks(context)
        val dir = File(context.filesDir, "stickerpacks/$identifier")
        if (!dir.isDirectory || !dir.deleteRecursively()) return false
        synchronized(lock) { packs.removeAll { it.identifier == identifier } }
        return true
    }

    fun getAllPacks(): List<StickerPack> = synchronized(lock) { packs.toList() }

    fun getExposedPackCount(): Int = synchronized(lock) { packs.count { it.exposedToWhatsApp } }

    /** Replaces the in-memory snapshot after a caller has atomically committed pack directories. */
    fun replacePackCache(snapshot: List<StickerPack>) {
        require(snapshot.map { it.identifier }.distinct().size == snapshot.size) { "Duplicate pack identifiers" }
        require(snapshot.all(::isValidPack)) { "Invalid pack snapshot" }
        require(snapshot.count { it.exposedToWhatsApp } <= MAX_EXPOSED_PACKS) { "Too many exposed packs" }
        synchronized(lock) {
            packs.clear()
            packs.addAll(snapshot)
            isLoaded = true
        }
    }

    fun clear(context: Context) {
        synchronized(lock) {
            packs.clear()
            File(context.filesDir, "stickerpacks").deleteRecursively()
            isLoaded = false
        }
    }

    private fun isValidPack(pack: StickerPack): Boolean =
        isSafeIdentifier(pack.identifier) &&
            pack.name.isNotBlank() && pack.name.length <= 128 &&
            pack.publisher.length <= 128 &&
            pack.stickers.size in 3..30 &&
            pack.stickers.map { it.imageFileName }.distinct().size == pack.stickers.size &&
            pack.stickers.all { isSafeAssetName(it.imageFileName) } &&
            isSafeAssetName(pack.trayImageFile) && pack.trayImageFile.endsWith(".png", ignoreCase = true)

    fun isSafeAssetName(name: String): Boolean =
        name.length in 1..128 && name.matches(Regex("[A-Za-z0-9_.-]+")) &&
            name != "." && name != ".." && !name.contains("..")

    private const val MAX_PACK_JSON_BYTES = 1024L * 1024L
    private const val MAX_EXPOSED_PACKS = 10
}
