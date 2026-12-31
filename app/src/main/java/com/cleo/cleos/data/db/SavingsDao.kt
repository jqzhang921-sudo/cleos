package com.cleo.cleos.data.db

import androidx.room.*
import kotlinx.coroutines.flow.Flow
import kotlinx.serialization.Serializable

@Serializable
@Entity(tableName = "savings_accounts", indices = [Index(value = ["companionId", "closedAt"])], foreignKeys = [
    ForeignKey(entity = CompanionEntity::class, parentColumns = ["id"], childColumns = ["companionId"], onDelete = ForeignKey.CASCADE),
])
data class SavingsAccountEntity(
    @PrimaryKey val id: String,
    val companionId: Long,
    val title: String,
    val targetCents: Long?,
    val targetDay: Long?,
    val createdAt: Long,
    val closedAt: Long? = null,
    @ColumnInfo(defaultValue = "0") val personal: Boolean = false,
    val coverImage: String? = null,
)

@Serializable
@Entity(tableName = "savings_entries", indices = [Index(value = ["accountId", "id"]), Index(value = ["operation"], unique = true)], foreignKeys = [
    ForeignKey(entity = SavingsAccountEntity::class, parentColumns = ["id"], childColumns = ["accountId"], onDelete = ForeignKey.CASCADE),
])
data class SavingsEntryEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val accountId: String,
    val operation: String,
    val amountCents: Long,
    val note: String,
    val createdAt: Long,
    val correctsId: Long? = null,
)

data class SavingsSummary(@Embedded val account: SavingsAccountEntity, val balanceCents: Long)

private const val SUMMARIES = "SELECT a.*, COALESCE(SUM(e.amountCents), 0) AS balanceCents " +
    "FROM savings_accounts a LEFT JOIN savings_entries e ON e.accountId = a.id WHERE a.companionId = :owner"
private const val SUMMARIES_ORDER = " GROUP BY a.id ORDER BY a.closedAt IS NOT NULL, a.closedAt DESC, a.createdAt DESC, a.id"

@Dao
interface SavingsDao {
    @Query(SUMMARIES + SUMMARIES_ORDER)
    fun observe(owner: Long): Flow<List<SavingsSummary>>

    @Query(SUMMARIES + SUMMARIES_ORDER + " LIMIT :limit OFFSET :offset")
    suspend fun summaries(owner: Long, limit: Int, offset: Int): List<SavingsSummary>

    @Query(SUMMARIES + " AND a.id = :id GROUP BY a.id")
    suspend fun summary(owner: Long, id: String): SavingsSummary?

    @Query("SELECT * FROM savings_entries WHERE accountId = :account ORDER BY id DESC")
    fun observeEntries(account: String): Flow<List<SavingsEntryEntity>>

    @Query("SELECT * FROM savings_entries WHERE accountId = :account AND (:beforeId IS NULL OR id < :beforeId) ORDER BY id DESC LIMIT :limit")
    suspend fun entries(account: String, beforeId: Long?, limit: Int): List<SavingsEntryEntity>

    @Query("SELECT * FROM savings_accounts WHERE id = :id")
    suspend fun account(id: String): SavingsAccountEntity?

    @Query("SELECT * FROM savings_accounts WHERE companionId = :owner AND closedAt IS NULL AND personal = 0 ORDER BY createdAt DESC, id")
    suspend fun active(owner: Long): List<SavingsAccountEntity>

    @Query("SELECT * FROM savings_accounts WHERE companionId = :owner AND closedAt IS NULL AND personal = 1 LIMIT 1")
    suspend fun personal(owner: Long): SavingsAccountEntity?

    @Query("SELECT COALESCE(SUM(amountCents), 0) FROM savings_entries WHERE accountId = :account")
    suspend fun balance(account: String): Long

    @Query("SELECT * FROM savings_entries WHERE operation = :operation")
    suspend fun entry(operation: String): SavingsEntryEntity?

    @Query("SELECT * FROM savings_entries WHERE operation = :operation")
    fun observeEntry(operation: String): Flow<SavingsEntryEntity?>

    @Query("SELECT * FROM savings_entries WHERE id = :id")
    suspend fun entryById(id: Long): SavingsEntryEntity?

    @Query("SELECT COALESCE(SUM(amountCents), 0) FROM savings_entries WHERE accountId = :account AND correctsId = :original")
    suspend fun corrections(account: String, original: Long): Long

    @Query("SELECT e.* FROM savings_entries e JOIN savings_accounts a ON e.accountId = a.id WHERE a.companionId = :owner AND a.personal = 0 AND e.createdAt >= :from AND e.createdAt < :until ORDER BY e.id")
    suspend fun between(owner: Long, from: Long, until: Long): List<SavingsEntryEntity>

    @Insert suspend fun insert(account: SavingsAccountEntity)
    @Insert suspend fun insert(entry: SavingsEntryEntity)
    @Update suspend fun update(account: SavingsAccountEntity)

    @Query("SELECT * FROM savings_accounts ORDER BY createdAt, id")
    suspend fun allAccounts(): List<SavingsAccountEntity>

    @Query("SELECT * FROM savings_entries ORDER BY id")
    suspend fun allEntries(): List<SavingsEntryEntity>

    @Query("DELETE FROM savings_accounts")
    suspend fun clear()

    @Insert suspend fun restoreAccounts(accounts: List<SavingsAccountEntity>)
    @Insert suspend fun restoreEntries(entries: List<SavingsEntryEntity>)
}
