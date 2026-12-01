package com.thenicebott.tiktokstickers.data

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import androidx.room.TypeConverter
import androidx.room.TypeConverters
import org.json.JSONArray
import org.json.JSONObject

/** A catalog item stored independently from any WhatsApp pack. */
@Entity(tableName = "library_stickers", indices = [Index(value = ["contentHash"], unique = true), Index(value = ["createdAt"])])
@TypeConverters(LibraryStickerConverters::class)
data class LibrarySticker(
    @PrimaryKey
    val id: String,
    val contentHash: String,
    val fileName: String,
    val animated: Boolean,
    val width: Int,
    val height: Int,
    val durationMs: Long = 0,
    val name: String = "",
    val tags: List<String> = emptyList(),
    val favorite: Boolean = false,
    val createdAt: Long,
    val source: String = "local"
) {
    internal fun toJson(): JSONObject = JSONObject().apply {
        put("id", id)
        put("contentHash", contentHash)
        put("fileName", fileName)
        put("animated", animated)
        put("width", width)
        put("height", height)
        put("durationMs", durationMs)
        put("name", name)
        put("tags", JSONArray(tags))
        put("favorite", favorite)
        put("createdAt", createdAt)
        put("source", source)
    }

    companion object {
        internal fun fromJson(json: JSONObject): LibrarySticker = LibrarySticker(
            id = json.getString("id"),
            contentHash = json.getString("contentHash"),
            fileName = json.getString("fileName"),
            animated = json.optBoolean("animated", false),
            width = json.optInt("width", 0),
            height = json.optInt("height", 0),
            durationMs = json.optLong("durationMs", 0),
            name = json.optString("name", ""),
            tags = json.optJSONArray("tags")?.let { array ->
                (0 until array.length()).map { array.optString(it) }.filter { it.isNotBlank() }
            } ?: emptyList(),
            favorite = json.optBoolean("favorite", false),
            createdAt = json.optLong("createdAt", 0),
            source = json.optString("source", "local")
        )
    }
}

class LibraryStickerConverters {
    @TypeConverter
    fun tagsToJson(tags: List<String>): String = JSONArray(tags).toString()

    @TypeConverter
    fun jsonToTags(value: String): List<String> = try {
        val array = JSONArray(value)
        (0 until array.length()).map { array.optString(it) }.filter { it.isNotBlank() }
    } catch (_: Exception) {
        emptyList()
    }
}

enum class LibraryFilter { ALL, STATIC, ANIMATED, FAVORITES }

sealed class ImportStickerResult {
    data class Saved(val sticker: LibrarySticker) : ImportStickerResult()
    data class Duplicate(val sticker: LibrarySticker) : ImportStickerResult()
    data class Failed(val reason: String) : ImportStickerResult()
}
