package com.thenicebott.tiktokstickers.ui.library

import android.net.Uri
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.lifecycle.lifecycleScope
import com.google.android.material.button.MaterialButton
import com.thenicebott.tiktokstickers.R
import com.thenicebott.tiktokstickers.data.ImportStickerResult
import com.thenicebott.tiktokstickers.data.StickerLibraryRepository
import com.thenicebott.tiktokstickers.ui.navigation.AppSection
import com.thenicebott.tiktokstickers.ui.navigation.AppSectionNavigationView
import com.thenicebott.tiktokstickers.ui.packs.PacksActivity
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID

/** Standalone library host. MainActivity remains alive underneath for the import section. */
class LibraryActivity : ComponentActivity() {
    private val library by lazy { StickerLibraryRepository(applicationContext) }
    private val initialSelectionIds by lazy {
        intent.getStringArrayListExtra(EXTRA_PRESELECT_STICKER_IDS)?.toSet().orEmpty()
    }
    private val guidedPackageFlow by lazy { intent.getBooleanExtra(EXTRA_GUIDED_PACKAGE_FLOW, false) }
    private val openWebpFiles = registerForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isNotEmpty()) importFiles(uris)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val navigation = AppSectionNavigationView(this).apply {
            setCurrentSection(AppSection.LIBRARY)
            setOnSectionSelectedListener { section ->
                when (section) {
                    AppSection.IMPORT -> finish()
                    AppSection.PACKS -> {
                        startActivity(android.content.Intent(this@LibraryActivity, PacksActivity::class.java))
                        finish()
                    }
                    AppSection.LIBRARY -> Unit
                }
            }
        }
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(getColor(R.color.ui_background))
        }
        val toolbar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(20), dp(8), dp(16), dp(8))
        }
        toolbar.addView(LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_VERTICAL
            addView(android.widget.TextView(this@LibraryActivity).apply {
                text = "Biblioteca"
                setTextAppearance(com.google.android.material.R.style.TextAppearance_Material3_HeadlineSmall)
                setTextColor(getColor(R.color.ui_on_surface))
                contentDescription = "Biblioteca de stickers"
            })
            addView(android.widget.TextView(this@LibraryActivity).apply {
                text = if (guidedPackageFlow) "Paso 2: confirma la selección y crea tu paquete" else "Tus stickers guardados"
                setTextAppearance(com.google.android.material.R.style.TextAppearance_Material3_BodyMedium)
                setTextColor(getColor(R.color.ui_on_surface_variant))
            })
        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        toolbar.addView(MaterialButton(this, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
            text = "Archivos"
            isAllCaps = false
            minHeight = resources.getDimensionPixelSize(R.dimen.min_touch_target)
            contentDescription = "Importar stickers WebP desde archivos"
            setOnClickListener { openWebpFiles.launch(arrayOf("image/webp")) }
        })
        content.addView(toolbar, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        content.addView(
            StickerLibraryView(
                context = this,
                lifecycleOwner = this,
                repository = library,
                initialSelectionIds = initialSelectionIds,
                onPacksCreated = if (guidedPackageFlow) {
                    {
                        startActivity(android.content.Intent(this@LibraryActivity, PacksActivity::class.java))
                        finish()
                    }
                } else null
            ),
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
        )

        val root = if (navigation.usesRail) LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setBackgroundColor(getColor(R.color.ui_background))
            addView(navigation, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.MATCH_PARENT))
            addView(content, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f))
        } else LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(getColor(R.color.ui_background))
            addView(content, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
            addView(navigation, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }
        setContentView(root)
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    private fun importFiles(uris: List<Uri>) {
        lifecycleScope.launch {
            var saved = 0
            var duplicates = 0
            var failed = 0
            uris.forEach { uri ->
                val temp = File(cacheDir, "file_import_${UUID.randomUUID()}.webp")
                try {
                    val animated = withContext(Dispatchers.IO) {
                        contentResolver.openInputStream(uri)?.use { input -> temp.outputStream().use(input::copyTo) }
                        require(temp.isFile && temp.length() in 1..(15L * 1024 * 1024)) { "Archivo vacío o demasiado grande." }
                        val bytes = temp.readBytes()
                        require(bytes.size >= 12 && String(bytes, 0, 4, Charsets.US_ASCII) == "RIFF" &&
                            String(bytes, 8, 4, Charsets.US_ASCII) == "WEBP") { "El archivo no es WebP." }
                        val contains = { tag: String -> bytes.indices.any { start ->
                            start + tag.length <= bytes.size && tag.indices.all { bytes[start + it] == tag[it].code.toByte() }
                        } }
                        contains("ANIM") || contains("ANMF")
                    }
                    val result = withContext(Dispatchers.IO) {
                        library.importSticker(temp, animated, name = displayName(uri), source = "file")
                    }
                    when (result) {
                        is ImportStickerResult.Saved -> saved++
                        is ImportStickerResult.Duplicate -> duplicates++
                        is ImportStickerResult.Failed -> failed++
                    }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    failed++
                } finally {
                    temp.delete()
                }
            }
            Toast.makeText(this@LibraryActivity, "Guardados: $saved · duplicados: $duplicates · errores: $failed", Toast.LENGTH_LONG).show()
        }
    }

    private fun displayName(uri: Uri): String = runCatching {
        contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) cursor.getString(0)?.substringBeforeLast('.')?.take(80).orEmpty() else ""
        }.orEmpty()
    }.getOrDefault("")

    companion object {
        const val EXTRA_PRESELECT_STICKER_IDS = "library.preselectedStickerIds"
        const val EXTRA_GUIDED_PACKAGE_FLOW = "library.guidedPackageFlow"
    }
}
