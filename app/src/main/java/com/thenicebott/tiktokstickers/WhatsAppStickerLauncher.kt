package com.thenicebott.tiktokstickers

import android.app.Activity
import android.app.AlertDialog
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.pm.PackageManager

object WhatsAppStickerLauncher {
    private const val ACTION_ENABLE_STICKER_PACK = "com.whatsapp.intent.action.ENABLE_STICKER_PACK"
    private const val EXTRA_STICKER_PACK_ID = "sticker_pack_id"
    private const val EXTRA_STICKER_PACK_AUTHORITY = "sticker_pack_authority"
    private const val EXTRA_STICKER_PACK_NAME = "sticker_pack_name"
    private const val REQUEST_CODE = 200
    private val targets = listOf(
        "com.whatsapp" to "WhatsApp",
        "com.whatsapp.w4b" to "WhatsApp Business"
    )

    fun addPackToWhatsApp(activity: Activity, pack: StickerPack) {
        val installed = targets.filter { (packageName, _) -> isInstalled(activity, packageName) }
        when (installed.size) {
            0 -> throw IllegalStateException("No se encontrÃ³ WhatsApp ni WhatsApp Business en este dispositivo.")
            1 -> launch(activity, pack, installed.single().first)
            else -> AlertDialog.Builder(activity)
                .setTitle("AÃ±adir paquete")
                .setItems(installed.map { it.second }.toTypedArray()) { _, index ->
                    runCatching { launch(activity, pack, installed[index].first) }
                        .onFailure { android.widget.Toast.makeText(activity, it.message, android.widget.Toast.LENGTH_LONG).show() }
                }
                .setNegativeButton("Cancelar", null)
                .show()
        }
    }

    private fun isInstalled(activity: Activity, packageName: String): Boolean = try {
        activity.packageManager.getPackageInfo(packageName, PackageManager.MATCH_DEFAULT_ONLY)
        true
    } catch (_: PackageManager.NameNotFoundException) {
        false
    }

    private fun launch(activity: Activity, pack: StickerPack, packageName: String) {
        val intent = Intent(ACTION_ENABLE_STICKER_PACK).apply {
            putExtra(EXTRA_STICKER_PACK_ID, pack.identifier)
            putExtra(EXTRA_STICKER_PACK_AUTHORITY, "${activity.packageName}.stickercontentprovider")
            putExtra(EXTRA_STICKER_PACK_NAME, pack.name)
            setPackage(packageName)
        }
        try {
            activity.startActivityForResult(intent, REQUEST_CODE)
        } catch (error: ActivityNotFoundException) {
            throw IllegalStateException("La app seleccionada no admite agregar paquetes de stickers.", error)
        }
    }
}
