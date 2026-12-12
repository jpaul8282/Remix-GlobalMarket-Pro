package com.example.data

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Entity(tableName = "enterprise_chat_messages")
data class EnterpriseChatMessageEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0L,
    val roleKey: String,
    val senderRole: String, // "user" or "model"
    val modelName: String,
    val messageText: String,
    val isError: Boolean = false,
    val timestampMs: Long = System.currentTimeMillis()
)

@Dao
interface EnterpriseChatDao {
    @Query("SELECT * FROM enterprise_chat_messages WHERE roleKey = :roleKey ORDER BY timestampMs ASC, id ASC")
    fun observeMessagesForRole(roleKey: String): Flow<List<EnterpriseChatMessageEntity>>

    @Query("SELECT * FROM enterprise_chat_messages ORDER BY timestampMs ASC, id ASC")
    fun observeAllMessages(): Flow<List<EnterpriseChatMessageEntity>>

    @Query("SELECT COUNT(*) FROM enterprise_chat_messages")
    fun observeMessageCount(): Flow<Int>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertMessage(message: EnterpriseChatMessageEntity): Long

    @Query("DELETE FROM enterprise_chat_messages WHERE roleKey = :roleKey")
    suspend fun clearMessagesForRole(roleKey: String)

    @Query("DELETE FROM enterprise_chat_messages")
    suspend fun clearAllMessages()
}
