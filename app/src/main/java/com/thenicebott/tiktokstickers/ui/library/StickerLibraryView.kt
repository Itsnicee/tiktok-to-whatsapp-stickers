package com.thenicebott.tiktokstickers.ui.library

import android.app.AlertDialog
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ImageDecoder
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.drawable.AnimatedImageDrawable
import android.graphics.drawable.Drawable
import android.net.Uri
import android.os.Build
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView
import com.thenicebott.tiktokstickers.R
import com.thenicebott.tiktokstickers.data.LibraryFilter
import com.thenicebott.tiktokstickers.data.LibrarySticker
import com.thenicebott.tiktokstickers.data.StickerLibraryRepository
import com.thenicebott.tiktokstickers.export.LibraryPackBuildResult
import com.thenicebott.tiktokstickers.export.LibraryPackBuilder
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/** Reusable library screen with search, filtering, favorites, selection and previews. */
class StickerLibraryView(
    context: Context,
    private val lifecycleOwner: LifecycleOwner,
    private val repository: StickerLibraryRepository,
    private val onStickerPicked: ((LibrarySticker) -> Unit)? = null,
    private val initialSelectionIds: Set<String> = emptySet(),
    private val onPacksCreated: (() -> Unit)? = null
) : LinearLayout(context) {
    private val selectedIds = linkedSetOf<String>()
    private val adapter = StickerLibraryAdapter(
        context = context,
        onFavorite = { sticker, value -> lifecycleOwner.lifecycleScope.launch { repository.setFavorite(sticker.id, value) } },
        onDelete = { sticker -> confirmDelete(sticker) },
        onToggleSelection = { sticker ->
            if (!selectedIds.add(sticker.id)) selectedIds.remove(sticker.id)
            render()
        },
        onOpen = { sticker -> onStickerPicked?.invoke(sticker) ?: showPreview(sticker) }
    )
    private val search = EditText(context).apply {
        hint = "Buscar por nombre o etiqueta"
        setSingleLine(true)
        contentDescription = "Buscar stickers por nombre o etiqueta"
        setPadding(dp(16), 0, dp(16), 0)
        backgroundTintList = android.content.res.ColorStateList.valueOf(ContextCompat.getColor(context, R.color.ui_outline))
    }
    private var filter = LibraryFilter.ALL
    private var allItems: List<LibrarySticker> = emptyList()
    private val status = TextView(context).apply {
        setTextAppearance(com.google.android.material.R.style.TextAppearance_Material3_BodyMedium)
        setTextColor(ContextCompat.getColor(context, R.color.ui_on_surface_variant))
        gravity = Gravity.CENTER_VERTICAL
    }
    private val createPack = MaterialButton(context, null, com.google.android.material.R.attr.materialButtonStyle).apply {
        text = "Crear paquete (0)"
        isAllCaps = false
        isEnabled = false
        minHeight = resources.getDimensionPixelSize(R.dimen.min_touch_target)
    }
    private val filterButtons = linkedMapOf<LibraryFilter, MaterialButton>()
    private val list: RecyclerView

    init {
        orientation = VERTICAL
        setPadding(dp(16), dp(4), dp(16), dp(8))
        selectedIds.addAll(initialSelectionIds)
        addView(search, LayoutParams(LayoutParams.MATCH_PARENT, dp(52)))

        val filters = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        listOf(
            LibraryFilter.ALL to "Todos",
            LibraryFilter.STATIC to "Fijos",
            LibraryFilter.ANIMATED to "Animados",
            LibraryFilter.FAVORITES to "Favoritos"
        ).forEach { (kind, label) ->
            val button = MaterialButton(context, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
                text = label
                isAllCaps = false
                minHeight = resources.getDimensionPixelSize(R.dimen.min_touch_target)
                minWidth = 0
                setPadding(dp(8), 0, dp(8), 0)
                contentDescription = "Filtrar: $label"
                setOnClickListener { filter = kind; render() }
            }
            filterButtons[kind] = button
            filters.addView(button, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = dp(4)
            })
        }
        addView(filters, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

        val actions = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        actions.addView(status, LayoutParams(0, dp(48), 1f))
        actions.addView(MaterialButton(context, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
            text = "Seleccionar todo"
            isAllCaps = false
            minHeight = resources.getDimensionPixelSize(R.dimen.min_touch_target)
            setOnClickListener { selectVisibleItems() }
        })
        addView(actions, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

        createPack.setOnClickListener { createSelectedPacks() }
        addView(createPack, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
            topMargin = dp(4)
            bottomMargin = dp(8)
        })

        list = RecyclerView(context).apply {
            layoutManager = GridLayoutManager(context, 2)
            adapter = this@StickerLibraryView.adapter
            itemAnimator = null
            contentDescription = "Stickers guardados"
            setPadding(0, dp(2), 0, dp(8))
            clipToPadding = false
            addOnLayoutChangeListener { _, left, _, right, _, oldLeft, _, oldRight, _ ->
                if (right - left != oldRight - oldLeft) updateGridColumns()
            }
        }
        addView(list, LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f))
        search.addTextChangedListener(SimpleTextWatcher { render() })
        updateGridColumns()
        lifecycleOwner.lifecycleScope.launch {
            repository.observeStickers().collectLatest { items ->
                allItems = items
                render()
            }
        }
    }

    private fun updateGridColumns() {
        val manager = list.layoutManager as? GridLayoutManager ?: return
        val available = (list.width - list.paddingLeft - list.paddingRight).coerceAtLeast(width)
        val minCell = dp(156)
        val columns = (available / minCell.coerceAtLeast(1)).coerceIn(2, 6)
        if (manager.spanCount != columns) manager.spanCount = columns
    }

    private fun selectVisibleItems() {
        val term = search.text?.toString()?.trim()?.lowercase().orEmpty()
        selectedIds.addAll(allItems.filter { item ->
            matchesFilter(item) && (term.isEmpty() || item.name.lowercase().contains(term) || item.tags.any { it.lowercase().contains(term) })
        }.map { it.id })
        render()
    }

    private fun matchesFilter(item: LibrarySticker) = when (filter) {
        LibraryFilter.ALL -> true
        LibraryFilter.STATIC -> !item.animated
        LibraryFilter.ANIMATED -> item.animated
        LibraryFilter.FAVORITES -> item.favorite
    }

    private fun render() {
        val term = search.text?.toString()?.trim()?.lowercase().orEmpty()
        val filtered = allItems.asSequence()
            .filter(::matchesFilter)
            .filter { item -> term.isEmpty() || item.name.lowercase().contains(term) || item.tags.any { it.lowercase().contains(term) } }
            .toList()
        selectedIds.retainAll(allItems.mapTo(HashSet()) { it.id })
        adapter.submit(filtered, selectedIds)
        filterButtons.forEach { (kind, button) ->
            val selected = filter == kind
            button.setBackgroundColor(ContextCompat.getColor(context, if (selected) R.color.ui_accent_container else R.color.ui_surface))
            button.setTextColor(ContextCompat.getColor(context, if (selected) R.color.ui_on_accent_container else R.color.ui_on_surface_variant))
            button.strokeWidth = if (selected) 0 else resources.getDimensionPixelSize(R.dimen.navigation_outline_width)
        }
        createPack.text = when {
            selectedIds.isEmpty() -> "Selecciona stickers para crear un paquete"
            selectedIds.size < MIN_PACK_STICKERS -> "Añade ${MIN_PACK_STICKERS - selectedIds.size} más para crear un paquete"
            else -> "Crear paquete · ${selectedIds.size}"
        }
        createPack.isEnabled = selectedIds.size >= MIN_PACK_STICKERS
        status.text = when {
            filtered.isEmpty() && allItems.isEmpty() -> "Aún no hay stickers"
            filtered.isEmpty() -> "Sin resultados para este filtro"
            selectedIds.size in 1 until MIN_PACK_STICKERS -> "${filtered.size} stickers · ${selectedIds.size} seleccionados · mínimo $MIN_PACK_STICKERS"
            selectedIds.isNotEmpty() -> "${filtered.size} stickers · ${selectedIds.size} seleccionados"
            else -> "${filtered.size} sticker${if (filtered.size == 1) "" else "s"}"
        }
    }

    private fun createSelectedPacks() {
        val chosen = allItems.filter { it.id in selectedIds }
        if (chosen.size < MIN_PACK_STICKERS) {
            Toast.makeText(context, "Selecciona al menos 3 stickers para crear un paquete.", Toast.LENGTH_LONG).show()
            return
        }
        val fields = LinearLayout(context).apply {
            orientation = VERTICAL
            setPadding(dp(24), dp(8), dp(24), 0)
        }
        val nameInput = EditText(context).apply { setSingleLine(true); setText("Mis Stickers TikTok"); hint = "Nombre del paquete" }
        val publisherInput = EditText(context).apply { setSingleLine(true); setText(context.getString(R.string.sticker_pack_publisher)); hint = "Nombre del creador" }
        fields.addView(nameInput, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        fields.addView(publisherInput, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        val dialog = AlertDialog.Builder(context)
            .setTitle("Detalles del paquete")
            .setMessage("${chosen.size} stickers seleccionados")
            .setView(fields)
            .setNegativeButton("Cancelar", null)
            .setPositiveButton("Crear", null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val name = nameInput.text.toString().trim()
                val publisher = publisherInput.text.toString().trim()
                if (name.isBlank()) { nameInput.error = "Escribe el nombre del paquete"; return@setOnClickListener }
                if (publisher.isBlank()) { publisherInput.error = "Escribe el nombre del creador"; return@setOnClickListener }
                if (name.length > 128 || publisher.length > 128) {
                    Toast.makeText(context, "Nombre y creador deben tener hasta 128 caracteres.", Toast.LENGTH_LONG).show()
                    return@setOnClickListener
                }
                dialog.dismiss()
                buildSelectedPacks(chosen, name, publisher)
            }
        }
        dialog.show()
    }

    private fun buildSelectedPacks(chosen: List<LibrarySticker>, name: String, publisher: String) {
        val progressText = TextView(context).apply { text = "Preparando ${chosen.size} stickers…" }
        val progressBar = ProgressBar(context, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = chosen.size
            progress = 0
        }
        val progressContent = LinearLayout(context).apply {
            orientation = VERTICAL
            setPadding(dp(24), dp(8), dp(24), dp(8))
            addView(progressText, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
            addView(progressBar, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { topMargin = dp(16) })
        }
        val progressDialog = AlertDialog.Builder(context)
            .setTitle("Creando paquetes")
            .setView(progressContent)
            .setCancelable(false)
            .create()
        progressDialog.show()
        lifecycleOwner.lifecycleScope.launch {
            createPack.isEnabled = false
            try {
                when (val result = LibraryPackBuilder.build(context, repository, chosen, name, publisher) { completed, total, detail ->
                    withContext(Dispatchers.Main) {
                        progressBar.max = total
                        progressBar.progress = completed
                        progressText.text = "$completed/$total · $detail"
                    }
                }) {
                    is LibraryPackBuildResult.Draft -> Toast.makeText(context, "Selecciona al menos 3 stickers para crear un paquete.", Toast.LENGTH_LONG).show()
                    is LibraryPackBuildResult.Ready -> {
                        selectedIds.clear()
                        render()
                        if (onPacksCreated != null) {
                            onPacksCreated.invoke()
                            return@launch
                        }
                        Toast.makeText(context, "${result.packs.size} paquete(s) listos. Ábrelos desde Paquetes.", Toast.LENGTH_LONG).show()
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                Toast.makeText(context, error.message ?: "No se pudo crear el paquete.", Toast.LENGTH_LONG).show()
            } finally {
                progressDialog.dismiss()
                createPack.isEnabled = selectedIds.isNotEmpty()
            }
        }
    }

    private fun confirmDelete(sticker: LibrarySticker) {
        AlertDialog.Builder(context)
            .setTitle("Eliminar sticker")
            .setMessage("Se eliminará la copia guardada en la biblioteca. Esta acción no se puede deshacer.")
            .setNegativeButton("Cancelar", null)
            .setPositiveButton("Eliminar") { _, _ -> lifecycleOwner.lifecycleScope.launch { repository.delete(sticker.id) } }
            .show()
    }

    private fun showPreview(sticker: LibrarySticker) {
        val file = repository.fileFor(sticker) ?: return
        val preview = LinearLayout(context).apply {
            orientation = VERTICAL
            gravity = Gravity.CENTER
            setPadding(dp(24), dp(20), dp(24), dp(20))
        }
        val image = ImageView(context).apply {
            scaleType = ImageView.ScaleType.FIT_CENTER
            background = CheckerboardDrawable(context)
            contentDescription = sticker.name.ifBlank { "Vista previa del sticker" }
            setStickerImage(this, file)
        }
        preview.addView(image, LayoutParams(LayoutParams.MATCH_PARENT, dp(280)))
        preview.addView(TextView(context).apply {
            text = buildString {
                append(if (sticker.animated) "Animado" else "Fijo")
                if (sticker.width > 0 && sticker.height > 0) append(" · ${sticker.width} × ${sticker.height}")
                if (sticker.animated && sticker.durationMs > 0) append(" · ${sticker.durationMs} ms")
            }
            setPadding(0, dp(12), 0, 0)
            setTextColor(ContextCompat.getColor(context, R.color.ui_on_surface_variant))
        })
        val dialog = AlertDialog.Builder(context).setTitle(sticker.name.ifBlank { "Sticker" }).setView(preview).setPositiveButton("Cerrar", null).show()
        (image.drawable as? AnimatedImageDrawable)?.start()
        dialog.setOnDismissListener { (image.drawable as? AnimatedImageDrawable)?.stop() }
    }

    private fun setStickerImage(image: ImageView, file: File) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            runCatching { image.setImageDrawable(ImageDecoder.decodeDrawable(ImageDecoder.createSource(file))) }
                .onFailure { image.setImageURI(Uri.fromFile(file)) }
        } else image.setImageURI(Uri.fromFile(file))
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    private companion object {
        const val MIN_PACK_STICKERS = 3
    }
}

private class StickerLibraryAdapter(
    private val context: Context,
    private val onFavorite: (LibrarySticker, Boolean) -> Unit,
    private val onDelete: (LibrarySticker) -> Unit,
    private val onToggleSelection: (LibrarySticker) -> Unit,
    private val onOpen: (LibrarySticker) -> Unit
) : RecyclerView.Adapter<StickerLibraryAdapter.Holder>() {
    private var items: List<LibrarySticker> = emptyList()
    private var selectedIds: Set<String> = emptySet()

    fun submit(next: List<LibrarySticker>, selected: Set<String>) {
        items = next
        selectedIds = selected.toSet()
        notifyDataSetChanged()
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder {
        val card = MaterialCardView(context).apply {
            radius = context.resources.getDimension(R.dimen.card_corner_radius)
            cardElevation = 0f
            strokeWidth = dp(1)
            strokeColor = ContextCompat.getColor(context, R.color.ui_outline)
            setCardBackgroundColor(ContextCompat.getColor(context, R.color.ui_surface))
            isClickable = true
            isFocusable = true
        }
        val inner = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(8), dp(8), dp(8), dp(4))
        }
        val image = ImageView(context).apply {
            scaleType = ImageView.ScaleType.FIT_CENTER
            background = CheckerboardDrawable(context)
            contentDescription = "Vista previa del sticker"
        }
        inner.addView(image, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(132)))
        val title = TextView(context).apply {
            textSize = 14f
            maxLines = 1
            gravity = Gravity.CENTER_VERTICAL
            setTextColor(ContextCompat.getColor(context, R.color.ui_on_surface))
            setPadding(dp(4), dp(4), dp(4), 0)
        }
        inner.addView(title, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(32)))
        val detail = TextView(context).apply {
            textSize = 12f
            maxLines = 1
            setTextColor(ContextCompat.getColor(context, R.color.ui_on_surface_variant))
            setPadding(dp(4), 0, dp(4), dp(4))
        }
        inner.addView(detail, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(24)))
        val actions = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER }
        val favorite = actionButton("☆", "Cambiar favorito")
        val select = actionButton("＋", "Seleccionar sticker")
        val delete = actionButton("⋮", "Eliminar sticker")
        actions.addView(favorite, LinearLayout.LayoutParams(0, dp(48), 1f))
        actions.addView(select, LinearLayout.LayoutParams(0, dp(48), 1f))
        actions.addView(delete, LinearLayout.LayoutParams(0, dp(48), 1f))
        inner.addView(actions, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(48)))
        card.addView(inner)
        card.layoutParams = RecyclerView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            setMargins(dp(4), dp(4), dp(4), dp(8))
        }
        return Holder(card, image, title, detail, favorite, select, delete)
    }

    override fun onBindViewHolder(holder: Holder, position: Int) {
        val sticker = items[position]
        val file = FileRef.resolve(context, sticker)
        holder.image.setImageDrawable(null)
        if (file != null) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                runCatching { holder.image.setImageDrawable(ImageDecoder.decodeDrawable(ImageDecoder.createSource(file))) }
                    .onFailure { holder.image.setImageURI(Uri.fromFile(file)) }
            } else holder.image.setImageURI(Uri.fromFile(file))
        }
        holder.image.contentDescription = sticker.name.ifBlank { if (sticker.animated) "Sticker animado" else "Sticker fijo" }
        holder.title.text = sticker.name.ifBlank { if (sticker.animated) "Sticker animado" else "Sticker fijo" }
        holder.detail.text = if (sticker.animated) "Animado" else "Fijo"
        val selected = sticker.id in selectedIds
        holder.card.strokeColor = ContextCompat.getColor(context, if (selected) R.color.ui_accent else R.color.ui_outline)
        holder.card.strokeWidth = if (selected) dp(2) else dp(1)
        holder.favorite.text = if (sticker.favorite) "★" else "☆"
        holder.favorite.contentDescription = if (sticker.favorite) "Quitar de favoritos" else "Añadir a favoritos"
        holder.favorite.setOnClickListener { onFavorite(sticker, !sticker.favorite) }
        holder.select.text = if (selected) "✓" else "＋"
        holder.select.contentDescription = if (selected) "Quitar de la selección" else "Añadir a la selección"
        holder.select.setOnClickListener { onToggleSelection(sticker) }
        holder.delete.contentDescription = "Eliminar ${holder.title.text}"
        holder.delete.setOnClickListener { onDelete(sticker) }
        holder.card.setOnClickListener { onOpen(sticker) }
    }

    override fun getItemCount(): Int = items.size

    class Holder(
        val card: MaterialCardView,
        val image: ImageView,
        val title: TextView,
        val detail: TextView,
        val favorite: MaterialButton,
        val select: MaterialButton,
        val delete: MaterialButton
    ) : RecyclerView.ViewHolder(card)

    private fun actionButton(label: String, description: String) = MaterialButton(context, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
        text = label
        textSize = 20f
        minWidth = dp(48)
        minHeight = dp(48)
        isAllCaps = false
        contentDescription = description
        setPadding(0, 0, 0, 0)
    }

    private fun dp(value: Int): Int = (value * context.resources.displayMetrics.density).toInt()

}

private class CheckerboardDrawable(context: Context) : Drawable() {
    private val cell = (8 * context.resources.displayMetrics.density).toInt().coerceAtLeast(1)
    private val light = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = ContextCompat.getColor(context, R.color.ui_sticker_checker_light) }
    private val dark = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = ContextCompat.getColor(context, R.color.ui_sticker_checker_dark) }

    override fun draw(canvas: Canvas) {
        val bounds = bounds
        canvas.drawColor(light.color)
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
    @Deprecated("Deprecated in Java") override fun getOpacity(): Int = android.graphics.PixelFormat.OPAQUE
}

private object FileRef {
    fun resolve(context: Context, sticker: LibrarySticker) = File(context.filesDir, "sticker-library/originals/${sticker.fileName}").takeIf { it.isFile }
}

private class SimpleTextWatcher(private val onChanged: () -> Unit) : android.text.TextWatcher {
    override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
    override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = onChanged()
    override fun afterTextChanged(s: android.text.Editable?) = Unit
}
