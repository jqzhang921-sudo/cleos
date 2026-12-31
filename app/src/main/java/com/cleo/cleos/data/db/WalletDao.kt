package com.cleo.cleos.data.db

import androidx.room.*
import kotlinx.coroutines.flow.Flow
import kotlinx.serialization.Serializable

@Serializable
@Entity(tableName = "wallet_gifts", indices = [Index("owner")], foreignKeys = [
    ForeignKey(entity = CompanionEntity::class, parentColumns = ["id"], childColumns = ["owner"], onDelete = ForeignKey.CASCADE),
])
data class WalletGiftEntity(
    @PrimaryKey val id: String,
    val owner: Long,
    val conversationId: Long,
    val fromTa: Boolean,
    val coins: Int,
    val createdAt: Long,
    val status: String = "pending",
)

@Serializable
@Entity(tableName = "wallet_receipt_notes", primaryKeys = ["owner", "month"], foreignKeys = [
    ForeignKey(entity = CompanionEntity::class, parentColumns = ["id"], childColumns = ["owner"], onDelete = ForeignKey.CASCADE),
])
data class WalletReceiptNote(val owner: Long, val month: String, val text: String)

@Dao
interface WalletDao {
    @Query("SELECT * FROM wallet_gifts WHERE owner = :owner ORDER BY createdAt, id")
    fun observeGifts(owner: Long): Flow<List<WalletGiftEntity>>
    @Query("SELECT * FROM wallet_gifts WHERE owner = :owner ORDER BY createdAt, id")
    suspend fun gifts(owner: Long): List<WalletGiftEntity>
    @Query("SELECT * FROM wallet_gifts WHERE id = :id")
    suspend fun gift(id: String): WalletGiftEntity?
    @Query("SELECT * FROM wallet_gifts WHERE id = :id")
    fun observeGift(id: String): Flow<WalletGiftEntity?>
    @Insert suspend fun insert(gift: WalletGiftEntity)
    @Update suspend fun update(gift: WalletGiftEntity)
    @Query("SELECT * FROM wallet_gifts")
    suspend fun allGifts(): List<WalletGiftEntity>
    @Insert suspend fun restoreGifts(rows: List<WalletGiftEntity>)

    @Query("SELECT * FROM wallet_receipt_notes WHERE owner = :owner AND month = :month")
    suspend fun receiptNote(owner: Long, month: String): WalletReceiptNote?
    @Upsert suspend fun save(note: WalletReceiptNote)
    @Query("SELECT * FROM wallet_receipt_notes")
    suspend fun allNotes(): List<WalletReceiptNote>
    @Insert suspend fun restoreNotes(rows: List<WalletReceiptNote>)
}
