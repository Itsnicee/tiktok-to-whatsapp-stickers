package com.thenicebott.tiktokstickers.ui.packs

import android.app.AlertDialog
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
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView
import com.thenicebott.tiktokstickers.R
import com.thenicebott.tiktokstickers.StickerPack
import com.thenicebott.tiktokstickers.StickerPackRepository
import com.thenicebott.tiktokstickers.WhatsAppStickerLauncher
import com.thenicebott.tiktokstickers.ui.library.LibraryActivity
import com.thenicebott.tiktokstickers.ui.navigation.AppSection
import com.thenicebott.tiktokstickers.ui.navigation.AppSectionNavigationView
import java.io.File

/** Locally persisted sticker packs, with edit, WhatsApp exposure and export actions. */
class PacksActivity : ComponentActivity() {
    private lateinit var list: LinearLayout
    private val editPackLauncher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.resultCode == RESULT_OK) renderPacks()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val navigation = AppSectionNavigationView(this).apply {
            setCurrentSection(AppSection.PACKS)
            setOnSectionSelectedListener { section ->
                when (section) {
                    AppSection.IMPORT -> finish()
                    AppSection.LIBRARY -> {
                        startActivity(Intent(this@PacksActivity, LibraryActivity::class.java))
                        finish()
                    }
                    AppSection.PACKS -> Unit
                }
            }
        }
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(ContextCompat.getColor(this@PacksActivity, R.color.ui_background))
        }
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(20), dp(12), dp(20), dp(12))
        }
        header.addView(TextView(this).apply {
            text = "Paquetes"
            setTextAppearance(com.google.android.material.R.style.TextAppearance_Material3_HeadlineSmall)
            setTextColor(ContextCompat.getColor(this@PacksActivity, R.color.ui_on_surface))
            contentDescription = "Paquetes de stickers"
        })
        header.addView(TextView(this).apply {
            text = "Edita contenido y administra los paquetes de WhatsApp"
            setTextAppearance(com.google.android.material.R.style.TextAppearance_Material3_BodyMedium)
            setTextColor(ContextCompat.getColor(this@PacksActivity, R.color.ui_on_surface_variant))
        })
        content.addView(header, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))

        list = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(16), dp(4), dp(16), dp(16))
        }
        val scroll = ScrollView(this).apply {
            isFillViewport = true
            addView(list)
        }
        content.addView(scroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))

        val root = if (navigation.usesRail) LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setBackgroundColor(ContextCompat.getColor(this@PacksActivity, R.color.ui_background))
            addView(navigation, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.MATCH_PARENT))
            addView(content, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f))
        } else LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(ContextCompat.getColor(this@PacksActivity, R.color.ui_background))
            addView(content, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
            addView(navigation, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }
        setContentView(root)
        StickerPackRepository.loadPacks(this)
        renderPacks()
    }

    override fun onResume() {
        super.onResume()
        if (::list.isInitialized) renderPacks()
    }

    private fun renderPacks() {
        list.removeAllViews()
        val packs = StickerPackRepository.getAllPacks()
        if (packs.isEmpty()) {
            val empty = MaterialCardView(this).apply {
                radius = resources.getDimension(R.dimen.card_corner_radius)
                cardElevation = 0f
                setCardBackgroundColor(ContextCompat.getColor(this@PacksActivity, R.color.ui_surface))
            }
            empty.addView(TextView(this).apply {
                text = "Todavía no hay paquetes listos. Importa stickers y crea un paquete de al menos 3."
                textSize = 16f
                setTextColor(ContextCompat.getColor(this@PacksActivity, R.color.ui_on_surface_variant))
                gravity = Gravity.CENTER
                setPadding(dp(24), dp(36), dp(24), dp(36))
            })
            list.addView(empty, itemLayout())
            return
        }

        val exposedCount = StickerPackRepository.getExposedPackCount()
        packs.forEach { pack -> list.addView(packCard(pack, exposedCount), itemLayout()) }
    }

    private fun packCard(pack: StickerPack, exposedCount: Int): MaterialCardView = MaterialCardView(this).apply {
        radius = resources.getDimension(R.dimen.card_corner_radius)
        cardElevation = 0f
        strokeWidth = dp(1)
        strokeColor = ContextCompat.getColor(this@PacksActivity, R.color.ui_outline)
        setCardBackgroundColor(ContextCompat.getColor(this@PacksActivity, R.color.ui_surface))
        val body = LinearLayout(this@PacksActivity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(16), dp(16), dp(16))
        }
        val top = LinearLayout(this@PacksActivity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val cover = ImageView(this@PacksActivity).apply {
            scaleType = ImageView.ScaleType.FIT_CENTER
            background = PackCoverCheckerboardDrawable(this@PacksActivity)
            contentDescription = "Vista previa del paquete ${pack.name}"
            val imageFile = File(StickerPackRepository.getStickerPackDir(this@PacksActivity, pack.identifier), pack.trayImageFile)
            if (imageFile.isFile) setImageBitmap(BitmapFactory.decodeFile(imageFile.absolutePath))
        }
        top.addView(cover, LinearLayout.LayoutParams(dp(88), dp(88)))
        val texts = LinearLayout(this@PacksActivity).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16), 0, 0, 0)
        }
        texts.addView(TextView(this@PacksActivity).apply {
            text = pack.name
            textSize = 18f
            setTextColor(ContextCompat.getColor(this@PacksActivity, R.color.ui_on_surface))
            maxLines = 2
        })
        texts.addView(TextView(this@PacksActivity).apply {
            text = "${pack.stickers.size} stickers · ${if (pack.animatedStickerPack) "Animado" else "Fijo"}"
            textSize = 14f
            setTextColor(ContextCompat.getColor(this@PacksActivity, R.color.ui_on_surface_variant))
            setPadding(0, dp(4), 0, 0)
        })
        top.addView(texts, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        body.addView(top)

        val exposed = pack.exposedToWhatsApp
        val exposure = TextView(this@PacksActivity).apply {
            text = if (exposed) "Disponible en WhatsApp" else "Guardado solo en esta app"
            textSize = 13f
            setTextColor(ContextCompat.getColor(this@PacksActivity, if (exposed) R.color.ui_success else R.color.ui_on_surface_variant))
            setPadding(dp(4), dp(12), 0, dp(8))
        }
        body.addView(exposure)

        val primary = MaterialButton(this@PacksActivity, null, com.google.android.material.R.attr.materialButtonStyle).apply {
            text = if (exposed) "Actualizar en WhatsApp" else "Añadir a WhatsApp"
            isAllCaps = false
            minHeight = resources.getDimensionPixelSize(R.dimen.min_touch_target)
            isEnabled = exposed || exposedCount < 10
            setOnClickListener {
                try {
                    val current = pack.copy(
                        exposedToWhatsApp = true,
                        imageDataVersion = (pack.imageDataVersion + 1).coerceAtLeast(1)
                    )
                    StickerPackRepository.setPack(this@PacksActivity, current)
                    WhatsAppStickerLauncher.addPackToWhatsApp(this@PacksActivity, current)
                    if (exposed) Toast.makeText(this@PacksActivity, "Se abrió WhatsApp para revisar la actualización del paquete.", Toast.LENGTH_LONG).show()
                    renderPacks()
                } catch (error: Exception) {
                    Toast.makeText(this@PacksActivity, error.message ?: "No se pudo abrir WhatsApp.", Toast.LENGTH_LONG).show()
                }
            }
        }
        body.addView(primary, matchWidth())

        val secondary = LinearLayout(this@PacksActivity).apply {
            orientation = LinearLayout.HORIZONTAL
        }
        secondary.addView(MaterialButton(this@PacksActivity, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
            text = "Editar paquete"
            isAllCaps = false
            minHeight = resources.getDimensionPixelSize(R.dimen.min_touch_target)
            setOnClickListener { editPackLauncher.launch(PackEditorActivity.createIntent(this@PacksActivity, pack.identifier)) }
        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(8) })
        secondary.addView(MaterialButton(this@PacksActivity, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
            text = if (exposed) "Ocultar" else "Exponer"
            isAllCaps = false
            minHeight = resources.getDimensionPixelSize(R.dimen.min_touch_target)
            isEnabled = exposed || exposedCount < 10
            contentDescription = if (exposed) "Ocultar paquete de WhatsApp" else "Exponer paquete en WhatsApp"
            setOnClickListener {
                try {
                    StickerPackRepository.setPack(this@PacksActivity, pack.copy(exposedToWhatsApp = !exposed))
                    renderPacks()
                } catch (error: Exception) {
                    Toast.makeText(this@PacksActivity, error.message ?: "No se pudo actualizar el paquete.", Toast.LENGTH_LONG).show()
                }
            }
        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        body.addView(secondary, matchWidth().apply { topMargin = dp(4) })

        body.addView(MaterialButton(this@PacksActivity, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
            text = "Eliminar paquete"
            isAllCaps = false
            minHeight = resources.getDimensionPixelSize(R.dimen.min_touch_target)
            contentDescription = "Eliminar localmente el paquete ${pack.name}"
            setOnClickListener { confirmDeletePack(pack) }
        }, matchWidth().apply { topMargin = dp(4) })
        addView(body)
    }

    private fun confirmDeletePack(pack: StickerPack) {
        val message = if (pack.exposedToWhatsApp) {
            "Esto borrará el paquete y sus archivos de esta app. Si ya está instalado en WhatsApp, elimínalo también desde WhatsApp; al borrarlo aquí, WhatsApp perderá acceso a sus archivos."
        } else {
            "Esto borrará permanentemente el paquete y sus archivos de esta app."
        }
        AlertDialog.Builder(this)
            .setTitle("Eliminar paquete")
            .setMessage(message)
            .setNegativeButton("Cancelar", null)
            .setPositiveButton("Eliminar") { _, _ ->
                val removed = StickerPackRepository.removePack(this, pack.identifier)
                if (removed) renderPacks()
                else Toast.makeText(this, "No se pudo eliminar el paquete.", Toast.LENGTH_LONG).show()
            }
            .show()
    }

    private fun itemLayout() = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
        width = minOf(resources.getDimensionPixelSize(R.dimen.content_max_width), resources.displayMetrics.widthPixels - dp(32))
        bottomMargin = dp(12)
    }

    private fun matchWidth() = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()
}

private class PackCoverCheckerboardDrawable(context: android.content.Context) : android.graphics.drawable.Drawable() {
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
