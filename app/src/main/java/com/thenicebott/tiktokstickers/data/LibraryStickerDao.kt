package com.thenicebott.tiktokstickers.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

@Dao
interface LibraryStickerDao {
    @Query("SELECT * FROM library_stickers ORDER BY createdAt DESC")
    fun observeAll(): Flow<List<LibrarySticker>>

    @Query("SELECT * FROM library_stickers ORDER BY createdAt DESC")
    suspend fun getAll(): List<LibrarySticker>

    @Query("SELECT * FROM library_stickers WHERE id = :id LIMIT 1")
    suspend fun getById(id: String): LibrarySticker?

    @Query("SELECT * FROM library_stickers WHERE contentHash = :hash LIMIT 1")
    suspend fun getByHash(hash: String): LibrarySticker?

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insert(sticker: LibrarySticker)

    @Update
    suspend fun update(sticker: LibrarySticker)

    @Query("DELETE FROM library_stickers WHERE id = :id")
    suspend fun deleteById(id: String): Int

    @Query("SELECT COUNT(*) FROM library_stickers")
    suspend fun count(): Int
}
