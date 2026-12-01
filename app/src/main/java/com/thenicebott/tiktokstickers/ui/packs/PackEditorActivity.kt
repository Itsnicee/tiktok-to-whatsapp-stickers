package com.thenicebott.tiktokstickers.ui.packs

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.graphics.BitmapFactory
import android.os.Bundle
import android.view.Gravity
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView
import com.google.android.material.textfield.TextInputEditText
import com.google.android.material.textfield.TextInputLayout
import com.thenicebott.tiktokstickers.R
import com.thenicebott.tiktokstickers.StickerInPack
import com.thenicebott.tiktokstickers.StickerPack
import com.thenicebott.tiktokstickers.StickerPackRepository
import com.thenicebott.tiktokstickers.StickerProcessor
import com.thenicebott.tiktokstickers.data.LibrarySticker
import com.thenicebott.tiktokstickers.data.StickerLibraryRepository
import com.thenicebott.tiktokstickers.media.WebpStillMuxer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID

/** Editor for package name and sticker order. Binary filenames remain untouched. */
class PackEditorActivity : ComponentActivity() {
    private lateinit var pack: StickerPack
    private lateinit var nameField: TextInputEditText
    private lateinit var publisherField: TextInputEditText
    private lateinit var countLabel: TextView
    private lateinit var addButton: MaterialButton
    private lateinit var cancelButton: MaterialButton
    private lateinit var stickerList: MutableList<StickerInPack>
    private lateinit var rowsContainer: LinearLayout
    private val library by lazy { StickerLibraryRepository(applicationContext) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        StickerPackRepository.loadPacks(this)
        val identifier = intent.getStringExtra(EXTRA_PACK_IDENTIFIER)
        pack = identifier?.let(StickerPackRepository::getPackByIdentifier) ?: run {
            Toast.makeText(this, "No se encontró el paquete.", Toast.LENGTH_LONG).show()
            setResult(Activity.RESULT_CANCELED)
            finish()
            return
        }
        stickerList = pack.stickers.toMutableList()
        renderEditor()
    }

    private fun renderEditor() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(ContextCompat.getColor(this@PackEditorActivity, R.color.ui_background))
        }
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(16), dp(20), dp(12))
        }
        header.addView(TextView(this).apply {
            text = "Editar paquete"
            setTextAppearance(com.google.android.material.R.style.TextAppearance_Material3_HeadlineSmall)
            setTextColor(ContextCompat.getColor(this@PackEditorActivity, R.color.ui_on_surface))
            contentDescription = "Editar el nombre y el orden de los stickers"
        })
        header.addView(TextView(this).apply {
            text = "${stickerList.size} stickers · edita nombre, creador y contenido"
            setTextAppearance(com.google.android.material.R.style.TextAppearance_Material3_BodyMedium)
            setTextColor(ContextCompat.getColor(this@PackEditorActivity, R.color.ui_on_surface_variant))
            setPadding(0, dp(4), 0, 0)
        })
        root.addView(header, matchWidthWrap())

        val nameLayout = TextInputLayout(this).apply {
            hint = "Nombre del paquete"
            boxBackgroundMode = TextInputLayout.BOX_BACKGROUND_OUTLINE
            setBoxCornerRadii(dp(16).toFloat(), dp(16).toFloat(), dp(16).toFloat(), dp(16).toFloat())
            setPadding(dp(20), 0, dp(20), dp(8))
        }
        nameField = TextInputEditText(nameLayout.context).apply {
            setSingleLine(true)
            setText(pack.name)
            contentDescription = "Nombre del paquete"
            maxLines = 1
        }
        nameLayout.addView(nameField)
        root.addView(nameLayout, matchWidthWrap())

        val publisherLayout = TextInputLayout(this).apply {
            hint = "Creador / publisher"
            boxBackgroundMode = TextInputLayout.BOX_BACKGROUND_OUTLINE
            setBoxCornerRadii(dp(16).toFloat(), dp(16).toFloat(), dp(16).toFloat(), dp(16).toFloat())
            setPadding(dp(20), 0, dp(20), dp(8))
        }
        publisherField = TextInputEditText(publisherLayout.context).apply {
            setSingleLine(true)
            setText(pack.publisher)
            contentDescription = "Nombre del creador del paquete"
            maxLines = 1
        }
        publisherLayout.addView(publisherField)
        root.addView(publisherLayout, matchWidthWrap())

        addButton = MaterialButton(this, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
            text = "Añadir stickers desde la biblioteca"
            isAllCaps = false
            minHeight = resources.getDimensionPixelSize(R.dimen.min_touch_target)
            setOnClickListener { chooseStickersFromLibrary() }
        }
        root.addView(addButton, matchWidthWrap().apply { setMargins(dp(20), dp(4), dp(20), dp(4)) })

        val listHeader = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(20), dp(8), dp(20), dp(8))
        }
        listHeader.addView(TextView(this).apply {
            text = "Orden de stickers"
            textSize = 16f
            setTextColor(ContextCompat.getColor(this@PackEditorActivity, R.color.ui_on_surface))
        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        countLabel = TextView(this).apply {
            text = "${stickerList.size} / 30 (mínimo 3)"
            setTextColor(ContextCompat.getColor(this@PackEditorActivity, R.color.ui_on_surface_variant))
        }
        listHeader.addView(countLabel)
        root.addView(listHeader, matchWidthWrap())

        val scroll = ScrollView(this).apply { isFillViewport = true }
        rowsContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(4), dp(16), dp(12))
        }
        scroll.addView(rowsContainer)
        root.addView(scroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))

        val actions = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.END or Gravity.CENTER_VERTICAL
            setPadding(dp(16), dp(8), dp(16), dp(8))
            setBackgroundColor(ContextCompat.getColor(this@PackEditorActivity, R.color.ui_surface))
        }
        cancelButton = MaterialButton(this, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
            text = "Cancelar"
            isAllCaps = false
            minHeight = resources.getDimensionPixelSize(R.dimen.min_touch_target)
            setOnClickListener { setResult(Activity.RESULT_CANCELED); finish() }
        }
        actions.addView(cancelButton)
        actions.addView(MaterialButton(this, null, com.google.android.material.R.attr.materialButtonStyle).apply {
            text = "Guardar"
            isAllCaps = false
            contentDescription = "Guardar cambios del paquete"
            minHeight = resources.getDimensionPixelSize(R.dimen.min_touch_target)
            setOnClickListener { saveChanges() }
        }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginStart = dp(8) })
        root.addView(actions, matchWidthWrap())
        setContentView(root)
        title = "Editar paquete"
        renderStickerRows()
    }

    private fun renderStickerRows() {
        rowsContainer.removeAllViews()
        stickerList.forEachIndexed { index, sticker ->
            val card = MaterialCardView(this).apply {
                radius = resources.getDimension(R.dimen.card_corner_radius)
                cardElevation = 0f
                strokeWidth = dp(1)
                strokeColor = ContextCompat.getColor(this@PackEditorActivity, R.color.ui_outline)
                setCardBackgroundColor(ContextCompat.getColor(this@PackEditorActivity, R.color.ui_surface))
            }
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(10), dp(8), dp(10), dp(8))
            }
            val image = ImageView(this).apply {
                scaleType = ImageView.ScaleType.FIT_CENTER
                background = EditorCheckerboardDrawable(this@PackEditorActivity)
                contentDescription = "Vista previa del sticker ${index + 1}"
                val stickerFile = File(StickerPackRepository.getStickerPackDir(this@PackEditorActivity, pack.identifier), sticker.imageFileName)
                if (stickerFile.isFile) setImageBitmap(BitmapFactory.decodeFile(stickerFile.absolutePath))
            }
            row.addView(image, LinearLayout.LayoutParams(dp(64), dp(64)))
            row.addView(TextView(this).apply {
                text = "${index + 1}. ${sticker.imageFileName}"
                contentDescription = "Sticker ${index + 1}, ${sticker.imageFileName}"
                maxLines = 2
                setTextColor(ContextCompat.getColor(this@PackEditorActivity, R.color.ui_on_surface))
                setPadding(dp(12), 0, dp(8), 0)
            }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            row.addView(MaterialButton(this, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
                text = "Subir"
                isAllCaps = false
                textSize = 12f
                maxLines = 1
                setPadding(0, 0, 0, 0)
                contentDescription = "Mover ${sticker.imageFileName} arriba"
                minWidth = resources.getDimensionPixelSize(R.dimen.min_touch_target)
                minHeight = resources.getDimensionPixelSize(R.dimen.min_touch_target)
                isEnabled = index > 0
                setOnClickListener { moveSticker(index, index - 1) }
            }, compactButtonLayout())
            row.addView(MaterialButton(this, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
                text = "Bajar"
                isAllCaps = false
                textSize = 12f
                maxLines = 1
                setPadding(0, 0, 0, 0)
                contentDescription = "Mover ${sticker.imageFileName} abajo"
                minWidth = resources.getDimensionPixelSize(R.dimen.min_touch_target)
                minHeight = resources.getDimensionPixelSize(R.dimen.min_touch_target)
                isEnabled = index < stickerList.lastIndex
                setOnClickListener { moveSticker(index, index + 1) }
            }, compactButtonLayout().apply { marginStart = dp(4) })
            row.addView(MaterialButton(this, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
                text = "Quitar"
                isAllCaps = false
                textSize = 11f
                minWidth = dp(64)
                minHeight = resources.getDimensionPixelSize(R.dimen.min_touch_target)
                contentDescription = "Quitar ${sticker.imageFileName} del paquete"
                isEnabled = stickerList.size > MIN_PACK_SIZE
                setOnClickListener { removeSticker(index) }
            }, LinearLayout.LayoutParams(dp(64), resources.getDimensionPixelSize(R.dimen.min_touch_target)).apply { marginStart = dp(4) })
            card.addView(row)
            rowsContainer.addView(card, matchWidthWrap().apply { bottomMargin = dp(8) })
        }
    }

    private fun moveSticker(from: Int, to: Int) {
        if (from !in stickerList.indices || to !in stickerList.indices) return
        val item = stickerList.removeAt(from)
        stickerList.add(to, item)
        renderStickerRows()
    }

    private fun chooseStickersFromLibrary() {
        lifecycleScope.launch {
            val items = withContext(Dispatchers.IO) { library.getAll() }
            if (items.isEmpty()) {
                Toast.makeText(this@PackEditorActivity, "La biblioteca no tiene stickers guardados.", Toast.LENGTH_LONG).show()
                return@launch
            }
            val labels = items.map { sticker ->
                val label = sticker.name.ifBlank { "Sticker ${sticker.id.take(8)}" }
                "$label · ${if (sticker.animated) "animado" else "fijo"}"
            }.toTypedArray()
            val checked = BooleanArray(items.size)
            AlertDialog.Builder(this@PackEditorActivity)
                .setTitle("Añadir desde la biblioteca")
                .setMultiChoiceItems(labels, checked) { _, which, isChecked -> checked[which] = isChecked }
                .setNegativeButton("Cancelar", null)
                .setPositiveButton("Añadir") { _, _ ->
                    val chosen = items.filterIndexed { index, _ -> checked[index] }
                    if (chosen.isNotEmpty()) appendLibraryStickers(chosen)
                }
                .show()
        }
    }

    private fun appendLibraryStickers(selected: List<LibrarySticker>) {
        if (stickerList.size + selected.size > MAX_PACK_SIZE) {
            Toast.makeText(this, "Un paquete admite hasta 30 stickers.", Toast.LENGTH_LONG).show()
            return
        }
        val name = nameField.text?.toString()?.trim().orEmpty()
        val publisher = publisherField.text?.toString()?.trim().orEmpty()
        if (name.isBlank() || name.length > MAX_NAME_LENGTH) { nameField.error = "Escribe un nombre de hasta 128 caracteres"; return }
        if (publisher.isBlank() || publisher.length > MAX_NAME_LENGTH) { publisherField.error = "Escribe el nombre del creador (hasta 128 caracteres)"; return }
        val currentOrder = stickerList.toList()
        addButton.isEnabled = false
        lifecycleScope.launch {
            try {
                val updated = withContext(Dispatchers.IO) { appendLibraryStickersTransaction(selected, name, publisher, currentOrder) }
                pack = updated
                stickerList = updated.stickers.toMutableList()
                countLabel.text = "${stickerList.size} / 30 (mínimo 3)"
                renderStickerRows()
                setResult(Activity.RESULT_OK, Intent().putExtra(EXTRA_PACK_IDENTIFIER, updated.identifier))
                cancelButton.text = "Cerrar"
                Toast.makeText(this@PackEditorActivity, "Stickers añadidos y cambios guardados.", Toast.LENGTH_LONG).show()
            } catch (error: Exception) {
                Toast.makeText(this@PackEditorActivity, error.message ?: "No se pudieron añadir los stickers.", Toast.LENGTH_LONG).show()
            } finally {
                addButton.isEnabled = true
            }
        }
    }

    private suspend fun appendLibraryStickersTransaction(
        selected: List<LibrarySticker>,
        name: String,
        publisher: String,
        currentOrder: List<StickerInPack>
    ): StickerPack {
        require(currentOrder.size + selected.size <= MAX_PACK_SIZE) { "Un paquete admite hasta 30 stickers." }
        val sources = selected.map { sticker ->
            sticker to (library.fileFor(sticker) ?: throw IllegalStateException("Falta el archivo de ${sticker.name.ifBlank { "un sticker" }}."))
        }
        val directory = StickerPackRepository.getStickerPackDir(this, pack.identifier)
        val work = File(directory, ".edit_${UUID.randomUUID()}").apply { check(mkdirs()) { "No se pudo preparar la edición." } }
        val staged = linkedMapOf<File, File>()
        val installed = mutableListOf<Pair<File, File?>>()
        try {
            val processed = sources.mapIndexed { index, (sticker, source) ->
                val normalized = File(work, "normalized_$index.webp")
                sticker to StickerProcessor.processStickerFile(this, source, normalized)
            }
            val makeAnimated = pack.animatedStickerPack || processed.any { it.second.isAnimated }
            if (makeAnimated && !pack.animatedStickerPack) {
                pack.stickers.forEachIndexed { index, item ->
                    val source = File(directory, item.imageFileName)
                    val temp = File(work, "existing_$index.webp")
                    WebpStillMuxer.wrapTwice(source, temp)
                    staged[source] = temp
                }
            }
            val newEntries = processed.mapIndexed { index, (sticker, result) ->
                val name = "sticker_edit_${UUID.randomUUID().toString().replace("-", "")}.webp"
                val target = File(directory, name)
                val temp = File(work, "added_$index.webp")
                if (makeAnimated && !result.isAnimated) WebpStillMuxer.wrapTwice(result.file, temp)
                else result.file.copyTo(temp, overwrite = true)
                staged[target] = temp
                StickerInPack(name)
            }
            staged.forEach { (target, temp) ->
                val backup = if (target.exists()) File(work, "backup_${installed.size}.webp").also {
                    check(target.renameTo(it)) { "No se pudo respaldar un sticker existente." }
                } else null
                if (!temp.renameTo(target)) {
                    backup?.renameTo(target)
                    throw IllegalStateException("No se pudo instalar un sticker editado.")
                }
                installed += target to backup
            }
            val updated = pack.copy(
                name = name,
                publisher = publisher,
                stickers = currentOrder + newEntries,
                animatedStickerPack = makeAnimated,
                imageDataVersion = (pack.imageDataVersion + 1).coerceAtLeast(1)
            )
            StickerPackRepository.setPack(this, updated)
            return updated
        } catch (error: Exception) {
            installed.asReversed().forEach { (target, backup) ->
                target.delete()
                backup?.renameTo(target)
            }
            throw error
        } finally {
            work.deleteRecursively()
        }
    }

    private fun removeSticker(index: Int) {
        if (stickerList.size <= MIN_PACK_SIZE || index !in stickerList.indices) return
        stickerList.removeAt(index)
        countLabel.text = "${stickerList.size} / 30 (mínimo 3)"
        renderStickerRows()
    }

    private fun saveChanges() {
        val newName = nameField.text?.toString()?.trim().orEmpty()
        if (newName.isBlank()) {
            nameField.error = "Escribe un nombre para el paquete"
            return
        }
        if (newName.length > MAX_NAME_LENGTH) {
            nameField.error = "Usa un nombre de hasta $MAX_NAME_LENGTH caracteres"
            return
        }
        val newPublisher = publisherField.text?.toString()?.trim().orEmpty()
        if (newPublisher.isBlank()) {
            publisherField.error = "Escribe el nombre del creador"
            return
        }
        if (newPublisher.length > MAX_NAME_LENGTH) {
            publisherField.error = "Usa hasta $MAX_NAME_LENGTH caracteres"
            return
        }
        if (stickerList.size !in MIN_PACK_SIZE..MAX_PACK_SIZE) {
            Toast.makeText(this, "El paquete debe tener entre 3 y 30 stickers.", Toast.LENGTH_LONG).show()
            return
        }
        try {
            val updated = pack.copy(name = newName, publisher = newPublisher, stickers = stickerList.toList(), imageDataVersion = (pack.imageDataVersion + 1).coerceAtLeast(1))
            StickerPackRepository.setPack(this, updated)
            setResult(Activity.RESULT_OK, Intent().putExtra(EXTRA_PACK_IDENTIFIER, updated.identifier))
            finish()
        } catch (e: Exception) {
            Toast.makeText(this, "No se pudo guardar el paquete: ${e.message ?: "error"}", Toast.LENGTH_LONG).show()
        }
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    private fun matchWidthWrap() = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)

    private fun compactButtonLayout() = LinearLayout.LayoutParams(dp(76), dp(48))

    companion object {
        const val EXTRA_PACK_IDENTIFIER = "com.thenicebott.tiktokstickers.extra.PACK_IDENTIFIER"
        private const val MAX_NAME_LENGTH = 128
        private const val MIN_PACK_SIZE = 3
        private const val MAX_PACK_SIZE = 30

        fun createIntent(context: Context, packIdentifier: String): Intent =
            Intent(context, PackEditorActivity::class.java).putExtra(EXTRA_PACK_IDENTIFIER, packIdentifier)
    }
}

private class EditorCheckerboardDrawable(context: android.content.Context) : android.graphics.drawable.Drawable() {
    private val cell = (8 * context.resources.displayMetrics.density).toInt().coerceAtLeast(1)
    private val light = android.graphics.Paint().apply { color = ContextCompat.getColor(context, R.color.ui_sticker_checker_light) }
    private val dark = android.graphics.Paint().apply { color = ContextCompat.getColor(context, R.color.ui_sticker_checker_dark) }
    override fun draw(canvas: android.graphics.Canvas) {
        canvas.drawColor(light.color)
        val bounds = bounds
        var y = bounds.top
        var row = 0
        while (y < bounds.bottom) {
            var x = bounds.left + if (row % 2 == 0) 0 else cell
            while (x < bounds.right) {
                canvas.drawRect(x.toFloat(), y.toFloat(), (x + cell).toFloat(), (y + cell).toFloat(), dark)
                x += cell * 2
            }
            y += cell
            row++
        }
    }
    override fun setAlpha(alpha: Int) { light.alpha = alpha; dark.alpha = alpha; invalidateSelf() }
    override fun setColorFilter(colorFilter: android.graphics.ColorFilter?) { light.colorFilter = colorFilter; dark.colorFilter = colorFilter; invalidateSelf() }
    @Deprecated("Deprecated in Java") override fun getOpacity() = android.graphics.PixelFormat.OPAQUE
}
