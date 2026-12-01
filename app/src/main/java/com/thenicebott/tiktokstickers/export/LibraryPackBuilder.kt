package com.thenicebott.tiktokstickers.export

import android.content.Context
import android.util.Log
import com.thenicebott.tiktokstickers.R
import com.thenicebott.tiktokstickers.StickerInPack
import com.thenicebott.tiktokstickers.StickerPack
import com.thenicebott.tiktokstickers.StickerPackRepository
import com.thenicebott.tiktokstickers.StickerProcessor
import com.thenicebott.tiktokstickers.TrayIconGenerator
import com.thenicebott.tiktokstickers.data.LibrarySticker
import com.thenicebott.tiktokstickers.data.StickerLibraryRepository
import com.thenicebott.tiktokstickers.media.WebpStillMuxer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID

sealed class LibraryPackBuildResult {
    data class Ready(val packs: List<StickerPack>) : LibraryPackBuildResult()
    data class Draft(val stickerCount: Int) : LibraryPackBuildResult()
}

/** Builds WhatsApp-ready packs from saved library items without changing their originals. */
object LibraryPackBuilder {
    private const val MIN_PACK_SIZE = 3
    private const val MAX_PACK_SIZE = 30
    private const val MAX_STATIC_BYTES = 100 * 1024L
    private const val MAX_ANIMATED_BYTES = 500 * 1024L
    private const val TAG = "StickerPackBuild"

    suspend fun build(
        context: Context,
        library: StickerLibraryRepository,
        selected: List<LibrarySticker>,
        baseName: String = "Mis Stickers TikTok",
        publisherName: String = context.getString(R.string.sticker_pack_publisher),
        onProgress: suspend (completed: Int, total: Int, stickerName: String) -> Unit = { _, _, _ -> }
    ): LibraryPackBuildResult = withContext(Dispatchers.IO) {
        require(selected.map { it.id }.distinct().size == selected.size) { "La selección contiene stickers repetidos." }
        if (selected.size < MIN_PACK_SIZE) return@withContext LibraryPackBuildResult.Draft(selected.size)

        val plan = PackPlanner.plan(selected.map { it.id })
        check(plan.isLossless && plan.draftStickerIds.isEmpty() && plan.packs.flatten().toSet() == selected.map { it.id }.toSet()) {
            "El plan de paquetes no conserva toda la selección."
        }

        StickerPackRepository.loadPacks(context)
        val currentExposedCount = StickerPackRepository.getExposedPackCount()
        val selectedById = selected.associateBy { it.id }
        val created = mutableListOf<StickerPack>()
        val createdDirectories = mutableListOf<File>()
        Log.i(TAG, "Inicio: ${selected.size} stickers en ${plan.packs.size} paquete(s)")
        var completed = 0
        try {
            plan.packs.forEachIndexed { packIndex, stickerIds ->
                val packItems = stickerIds.map { selectedById.getValue(it) }
                val identifier = "library_${UUID.randomUUID().toString().replace("-", "")}"
                val directory = StickerPackRepository.getStickerPackDir(context, identifier)
                createdDirectories += directory
                val entries = mutableListOf<StickerInPack>()
                val normalized = mutableListOf<Pair<LibrarySticker, StickerProcessor.ProcessResult>>()

                packItems.forEachIndexed { itemIndex, sticker ->
                    val source = library.fileFor(sticker)
                        ?: throw IllegalStateException("Falta el archivo de ${sticker.name.ifBlank { "un sticker" }}.")
                    val prepared = File(directory, ".normalized_${UUID.randomUUID()}.webp")
                    val label = sticker.name.ifBlank { "Sticker ${itemIndex + 1}" }
                    onProgress(completed, selected.size, "Procesando ${completed + 1}: $label")
                    Log.i(TAG, "Procesando ${completed + 1}/${selected.size}: $label")
                    normalized += sticker to StickerProcessor.processStickerFile(context, source, prepared)
                    completed++
                    onProgress(completed, selected.size, "Listo: $label")
                    Log.i(TAG, "Procesado $completed/${selected.size}: $label")
                }
                val isAnimated = normalized.any { it.second.isAnimated }

                normalized.forEachIndexed { itemIndex, (sticker, processed) ->
                    val imageName = "sticker_$itemIndex.webp"
                    val target = File(directory, imageName)
                    val staging = File(directory, ".$imageName.${UUID.randomUUID()}.tmp")
                    try {
                        if (isAnimated && !processed.isAnimated) WebpStillMuxer.wrapTwice(processed.file, staging)
                        else processed.file.copyTo(staging, overwrite = true)

                        val maxBytes = if (isAnimated) MAX_ANIMATED_BYTES else MAX_STATIC_BYTES
                        require(staging.isFile && staging.length() in 1..maxBytes) {
                            "${sticker.name.ifBlank { "Un sticker" }} supera el límite de tamaño de WhatsApp."
                        }
                        require(staging.renameTo(target)) { "No se pudo confirmar el archivo preparado." }
                        entries += StickerInPack(imageFileName = imageName)
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } finally {
                        staging.delete()
                        processed.file.delete()
                    }
                }

                val tray = File(directory, "tray_icon.png")
                TrayIconGenerator.generateFromWebp(context, File(directory, entries.first().imageFileName), tray)
                require(tray.isFile && tray.length() <= 50 * 1024L) { "El icono excede el límite de WhatsApp." }

                val packName = if (plan.packs.size == 1) baseName else "$baseName ${packIndex + 1}"
                created += StickerPack(
                    identifier = identifier,
                    name = packName.take(128),
                    publisher = publisherName.trim().take(128),
                    trayImageFile = tray.name,
                    stickers = entries,
                    animatedStickerPack = isAnimated,
                    imageDataVersion = 1,
                    exposedToWhatsApp = currentExposedCount + packIndex < 10
                )
            }

            created.forEach { StickerPackRepository.setPack(context, it) }
            Log.i(TAG, "Completado: ${selected.size} stickers; ${created.size} paquete(s)")
            LibraryPackBuildResult.Ready(created)
        } catch (cancelled: CancellationException) {
            created.forEach { StickerPackRepository.removePack(context, it.identifier) }
            createdDirectories.forEach { it.deleteRecursively() }
            throw cancelled
        } catch (error: Exception) {
            Log.e(TAG, "Falló la creación con ${selected.size} stickers", error)
            created.forEach { StickerPackRepository.removePack(context, it.identifier) }
            createdDirectories.forEach { it.deleteRecursively() }
            throw error
        }
    }
}
