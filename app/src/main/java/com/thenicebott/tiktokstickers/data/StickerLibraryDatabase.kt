package com.thenicebott.tiktokstickers.data

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.TypeConverters

@Database(entities = [LibrarySticker::class], version = 1, exportSchema = true)
@TypeConverters(LibraryStickerConverters::class)
abstract class StickerLibraryDatabase : RoomDatabase() {
    abstract fun stickerDao(): LibraryStickerDao

    companion object {
        @Volatile private var instance: StickerLibraryDatabase? = null

        fun get(context: Context): StickerLibraryDatabase = instance ?: synchronized(this) {
            instance ?: Room.databaseBuilder(
                context.applicationContext,
                StickerLibraryDatabase::class.java,
                "sticker-library.db"
            ).build().also { instance = it }
        }
    }
}
