package com.thenicebott.tiktokstickers.ui.settings

import android.app.AlertDialog
import android.content.res.ColorStateList
import android.os.Build
import android.os.Bundle
import android.webkit.CookieManager
import android.webkit.WebStorage
import android.webkit.WebView
import android.webkit.WebViewDatabase
import android.view.View
import android.view.Gravity
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.view.ViewCompat
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView
import com.thenicebott.tiktokstickers.R
import com.thenicebott.tiktokstickers.data.LibraryBackupManager
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.util.UUID
import kotlinx.coroutines.CancellationException

class SettingsActivity : ComponentActivity() {
    private lateinit var storageSummary: TextView
    private lateinit var webViewSummary: TextView
    private val createBackup = registerForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri ->
        if (uri != null) exportBackup(uri)
    }
    private val restoreBackup = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) importBackup(uri)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val maxContentWidth = resources.getDimensionPixelSize(R.dimen.content_max_width)
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(R.dimen.space_4), dp(R.dimen.space_2), dp(R.dimen.space_4), dp(R.dimen.space_5))
        }

        val toolbar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, dp(R.dimen.space_2))
        }
        toolbar.addView(MaterialButton(this).apply {
            text = "Volver"
            isAllCaps = false
            minWidth = dp(R.dimen.min_touch_target)
            minHeight = dp(R.dimen.min_touch_target)
            backgroundTintList = ColorStateList.valueOf(getColor(R.color.ui_surface))
            setTextColor(getColor(R.color.ui_on_surface))
            strokeColor = ColorStateList.valueOf(getColor(R.color.ui_outline))
            strokeWidth = dp(R.dimen.navigation_outline_width)
            cornerRadius = dp(R.dimen.card_corner_radius)
            contentDescription = "Volver a la pantalla anterior"
            setOnClickListener { finish() }
        }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(R.dimen.min_touch_target)))
        toolbar.addView(TextView(this).apply {
            text = "Ajustes"
            textSize = 26f
            setTextColor(getColor(R.color.ui_on_surface))
            setPadding(dp(R.dimen.space_2), 0, 0, 0)
            contentDescription = "Ajustes"
        }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        content.addView(toolbar, LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)

        content.addView(sectionCard("Almacenamiento", "Uso local de la biblioteca y los paquetes") {
            storageSummary = bodyText(16f).apply {
                minHeight = dp(R.dimen.min_touch_target)
                accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
                contentDescription = "Espacio ocupado por la biblioteca y los paquetes"
            }
            addView(storageSummary, matchWidthWrap())
        }, sectionMargin())

        content.addView(sectionCard("Respaldo", "Protege los stickers y paquetes guardados en esta app.") {
            bodyText(14f).apply {
                text = "Exportar crea un archivo ZIP. Restaurar añade stickers del archivo y reemplaza paquetes con el mismo identificador."
            }
            addActionButton("Crear respaldo ZIP", primary = true) {
                createBackup.launch("tiktok-stickers-${System.currentTimeMillis()}.zip")
            }
            addActionButton("Restaurar respaldo ZIP") {
                restoreBackup.launch(arrayOf("application/zip", "application/octet-stream"))
            }
        }, sectionMargin())

        content.addView(sectionCard("Datos web", "Estas acciones afectan la sesión o los datos almacenados por TikTok en el WebView.") {
            bodyText(14f).apply {
                text = "Limpiar la caché web quita archivos temporales. No borra la biblioteca ni los paquetes."
            }
            addActionButton("Limpiar caché de WebView") {
                runCatching { WebView(this@SettingsActivity).apply { clearCache(true); destroy() } }
                    .onSuccess { Toast.makeText(this@SettingsActivity, "Caché web limpiada.", Toast.LENGTH_SHORT).show(); refreshStorage() }
                    .onFailure { Toast.makeText(this@SettingsActivity, "No se pudo limpiar la caché.", Toast.LENGTH_LONG).show() }
            }
            bodyText(14f).apply {
                text = "Cerrar sesión y borrar datos web elimina cookies, formularios y almacenamiento de TikTok. La biblioteca y los paquetes locales se conservan."
                setPadding(0, dp(R.dimen.space_2), 0, dp(R.dimen.space_1))
            }
            addActionButton("Cerrar sesión y borrar datos web", destructive = true) {
                AlertDialog.Builder(this@SettingsActivity)
                    .setTitle("Borrar datos de TikTok")
                    .setMessage("Se eliminarán cookies y almacenamiento web de TikTok. La biblioteca y los paquetes locales se conservarán.")
                    .setNegativeButton("Cancelar", null)
                    .setPositiveButton("Borrar datos web") { _, _ ->
                        CookieManager.getInstance().removeAllCookies {
                            CookieManager.getInstance().flush()
                            WebStorage.getInstance().deleteAllData()
                            WebViewDatabase.getInstance(this@SettingsActivity).clearHttpAuthUsernamePassword()
                            WebViewDatabase.getInstance(this@SettingsActivity).clearFormData()
                            Toast.makeText(this@SettingsActivity, "Datos web eliminados.", Toast.LENGTH_LONG).show()
                        }
                    }
                    .show()
            }
        }, sectionMargin())

        content.addView(sectionCard("Acerca de", "Información del entorno y los límites actuales.") {
            webViewSummary = bodyText(14f).apply {
                text = webViewVersion()
                contentDescription = "Versión de Android System WebView"
            }
            addView(webViewSummary, matchWidthWrap())
            bodyText(14f).apply {
                text = "Los stickers y paquetes se guardan en el almacenamiento privado de esta app. WhatsApp admite paquetes de 3 a 30 stickers; hasta 10 paquetes pueden estar expuestos a la vez."
                setPadding(0, dp(R.dimen.space_2), 0, 0)
            }
        })

        val scroll = ScrollView(this).apply {
            isFillViewport = true
            clipToPadding = false
            setBackgroundColor(getColor(R.color.ui_background))
        }
        // Attach the fully built content only after all children have been added.
        scroll.addView(content)
        val root = FrameLayout(this).apply {
            setBackgroundColor(getColor(R.color.ui_background))
            addView(
                scroll,
                FrameLayout.LayoutParams(
                    minOf(resources.displayMetrics.widthPixels, maxContentWidth),
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    Gravity.CENTER
                )
            )
        }
        setContentView(root)
        refreshStorage()
    }

    private fun sectionCard(title: String, description: String, contentBuilder: (LinearLayout.() -> Unit)? = null): MaterialCardView {
        return MaterialCardView(this).apply {
            radius = dp(R.dimen.card_corner_radius).toFloat()
            cardElevation = 0f
            strokeWidth = dp(R.dimen.navigation_outline_width)
            strokeColor = getColor(R.color.ui_outline)
            setCardBackgroundColor(getColor(R.color.ui_surface))
            val body = LinearLayout(this@SettingsActivity).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(R.dimen.space_3), dp(R.dimen.space_3), dp(R.dimen.space_3), dp(R.dimen.space_3))
            }
            body.addView(TextView(this@SettingsActivity).apply {
                text = title
                textSize = 18f
                setTextColor(getColor(R.color.ui_on_surface))
                ViewCompat.setAccessibilityHeading(this, true)
            }, matchWidthWrap())
            body.addView(TextView(this@SettingsActivity).apply {
                text = description
                textSize = 14f
                setTextColor(getColor(R.color.ui_on_surface_variant))
                setPadding(0, dp(R.dimen.space_1), 0, dp(R.dimen.space_2))
            }, matchWidthWrap())
            contentBuilder?.invoke(body)
            addView(body, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT))
        }
    }

    private fun LinearLayout.addActionButton(
        label: String,
        primary: Boolean = false,
        destructive: Boolean = false,
        onClick: () -> Unit
    ) {
        val button = MaterialButton(this@SettingsActivity).apply {
            text = label
            isAllCaps = false
            minHeight = dp(R.dimen.min_touch_target)
            setOnClickListener { onClick() }
            backgroundTintList = ColorStateList.valueOf(getColor(if (primary) R.color.ui_accent else R.color.ui_surface))
            setTextColor(getColor(when {
                primary -> R.color.ui_on_accent
                destructive -> R.color.ui_error
                else -> R.color.ui_on_surface
            }))
            strokeColor = ColorStateList.valueOf(getColor(if (destructive) R.color.ui_error else R.color.ui_outline))
            strokeWidth = if (primary) 0 else dp(R.dimen.navigation_outline_width)
            cornerRadius = dp(R.dimen.card_corner_radius)
        }
        val params = matchWidthWrap().apply { topMargin = dp(R.dimen.space_1) }
        addView(button, params)
    }

    private fun bodyText(sizeSp: Float): TextView = TextView(this).apply {
        textSize = sizeSp
        setTextColor(getColor(R.color.ui_on_surface_variant))
        setPadding(0, dp(R.dimen.space_1), 0, dp(R.dimen.space_1))
    }

    private fun matchWidthWrap() = LinearLayout.LayoutParams(
        LinearLayout.LayoutParams.MATCH_PARENT,
        LinearLayout.LayoutParams.WRAP_CONTENT
    )

    private fun sectionMargin() = LinearLayout.LayoutParams(
        LinearLayout.LayoutParams.MATCH_PARENT,
        LinearLayout.LayoutParams.WRAP_CONTENT
    ).apply { bottomMargin = dp(R.dimen.space_3) }

    private fun refreshStorage() {
        lifecycleScope.launch {
            val bytes = withContext(Dispatchers.IO) {
                directorySize(File(filesDir, "sticker-library")) + directorySize(File(filesDir, "stickerpacks"))
            }
            storageSummary.text = "Biblioteca y paquetes locales: ${formatBytes(bytes)}"
        }
    }

    private fun exportBackup(uri: android.net.Uri) {
        lifecycleScope.launch {
            val result = withContext(Dispatchers.IO) {
                val temp = File(cacheDir, "backup-${UUID.randomUUID()}.zip")
                try {
                    val backupResult = LibraryBackupManager(this@SettingsActivity).export(temp)
                    if (backupResult is LibraryBackupManager.BackupResult.Completed) {
                        contentResolver.openOutputStream(uri, "w")?.use { output ->
                            FileInputStream(temp).use { input -> input.copyTo(output) }
                        } ?: return@withContext LibraryBackupManager.BackupResult.Failed("No se pudo escribir en el destino elegido.")
                    }
                    backupResult
                } catch (error: CancellationException) {
                    throw error
                } catch (error: Exception) {
                    LibraryBackupManager.BackupResult.Failed(error.message ?: "No se pudo guardar el respaldo.")
                } finally { temp.delete() }
            }
            showBackupResult(result, "Respaldo creado.")
        }
    }

    private fun importBackup(uri: android.net.Uri) {
        lifecycleScope.launch {
            val result = withContext(Dispatchers.IO) {
                val temp = File(cacheDir, "restore-${UUID.randomUUID()}.zip")
                try {
                    contentResolver.openInputStream(uri)?.use { input ->
                        FileOutputStream(temp).use { output ->
                            val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                            var copied = 0L
                            while (true) {
                                val count = input.read(buffer)
                                if (count < 0) break
                                copied += count
                                if (copied > 1024L * 1024L * 1024L) {
                                    return@withContext LibraryBackupManager.BackupResult.Failed("El respaldo supera el límite de 1 GiB.")
                                }
                                output.write(buffer, 0, count)
                            }
                        }
                    } ?: return@withContext LibraryBackupManager.BackupResult.Failed("No se pudo leer el archivo elegido.")
                    LibraryBackupManager(this@SettingsActivity).restore(temp)
                } catch (error: CancellationException) {
                    throw error
                } catch (error: Exception) {
                    LibraryBackupManager.BackupResult.Failed(error.message ?: "No se pudo restaurar el respaldo.")
                } finally { temp.delete() }
            }
            showBackupResult(result, "Respaldo restaurado.")
        }
    }

    private fun showBackupResult(result: LibraryBackupManager.BackupResult, success: String) {
        when (result) {
            is LibraryBackupManager.BackupResult.Completed -> {
                Toast.makeText(this, "$success ${result.stickers} stickers, ${result.packs} paquetes.", Toast.LENGTH_LONG).show()
                refreshStorage()
            }
            is LibraryBackupManager.BackupResult.Failed -> Toast.makeText(this, result.reason, Toast.LENGTH_LONG).show()
        }
    }

    private fun webViewVersion(): String = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
        "Android System WebView: ${WebView.getCurrentWebViewPackage()?.versionName ?: "no disponible"}"
    } else "Android System WebView: lo informa el sistema"

    private fun directorySize(root: File): Long = if (!root.exists()) 0L else
        root.walkTopDown().filter { it.isFile }.sumOf { it.length() }

    private fun formatBytes(bytes: Long): String = when {
        bytes < 1024 -> "$bytes B"
        bytes < 1024 * 1024 -> "%.1f KiB".format(bytes / 1024.0)
        else -> "%.1f MiB".format(bytes / (1024.0 * 1024.0))
    }

    private fun dp(dimensionResource: Int): Int = resources.getDimensionPixelSize(dimensionResource)
}
