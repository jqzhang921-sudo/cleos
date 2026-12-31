package com.cleo.cleos.data

import androidx.room.withTransaction
import com.cleo.cleos.data.db.AppDatabase
import com.cleo.cleos.data.db.SavingsAccountEntity
import com.cleo.cleos.data.db.SavingsEntryEntity
import com.cleo.cleos.data.db.SavingsSummary
import java.math.BigDecimal
import java.time.LocalDate
import java.util.UUID

internal object SavingsRules {
    const val COVER_PREFIX = "wallet-cover-"
    const val COVER_MAX_EDGE = 1280
    const val MAX_CENTS = 9_999_999_999L
    const val MAX_TITLE = 40
    const val MAX_NOTE = 200
    private val decimal = Regex("""[0-9]{1,8}(?:\.[0-9]{1,2})?""")
    private val dayRange = LocalDate.of(1900, 1, 1).toEpochDay()..LocalDate.of(9999, 12, 31).toEpochDay()

    fun parseCents(raw: String): Long? {
        val amount = raw.trim().replace('．', '.').replace('。', '.')
        if (!decimal.matches(amount)) return null
        return BigDecimal(amount).movePointRight(2).longValueExact().takeIf { it in 1..MAX_CENTS }
    }

    fun format(cents: Long): String = BigDecimal.valueOf(cents, 2).toPlainString()

    fun balanceAfter(balance: Long, amount: Long): Long {
        require(amount in -MAX_CENTS..MAX_CENTS && amount != 0L) { "请输入大于 0 的金额，最多两位小数。" }
        require(balance in 0..MAX_CENTS) { "账户余额超出记录范围。" }
        val next = balance + amount
        require(next >= 0L) { "取出金额超过已记录的余额。" }
        require(next <= MAX_CENTS) { "账户余额超出记录范围。" }
        return next
    }

    fun validateAccount(account: SavingsAccountEntity) {
        require(validId(account.id) && account.createdAt > 0 && (account.closedAt == null || account.closedAt >= account.createdAt)) { "共同存钱账户无效。" }
        require(account.title.isNotBlank() && account.title.length <= MAX_TITLE) { "请输入 1–40 字的目标名称。" }
        require(account.targetCents == null || account.targetCents in 1..MAX_CENTS) { "请输入有效的目标金额。" }
        require(account.targetDay == null || account.targetDay in dayRange) { "请输入有效的目标日期。" }
        require(account.coverImage == null || validCoverName(account.coverImage)) { "卡面图片文件名无效。" }
    }

    fun validateBackup(owners: Set<Long>, accounts: List<SavingsAccountEntity>, entries: List<SavingsEntryEntity>) {
        val byId = accounts.associateBy { it.id }
        require(byId.size == accounts.size && accounts.all { it.companionId in owners }) { "备份中的共同存钱账户归属无效。" }
        require(accounts.filter { it.personal && it.closedAt == null }.groupingBy { it.companionId }.eachCount().values.all { it == 1 }) {
            "备份中同一位 TA 有多张启用的个人卡。"
        }
        accounts.forEach(::validateAccount)
        val covers = accounts.mapNotNull { it.coverImage }
        require(covers.distinct().size == covers.size) { "备份中有重复引用的卡面图片。" }
        val ids = HashSet<Long>()
        val operations = HashSet<String>()
        val balances = HashMap<String, Long>()
        val originals = HashMap<Long, SavingsEntryEntity>()
        val effective = HashMap<Long, Long>()
        for (entry in entries.sortedBy { it.id }) {
            require(entry.id > 0 && ids.add(entry.id) && validId(entry.operation) && operations.add(entry.operation) &&
                entry.accountId in byId && entry.note.length <= MAX_NOTE && entry.createdAt > 0) { "备份中的存取记录无效。" }
            balances[entry.accountId] = balanceAfter(balances[entry.accountId] ?: 0L, entry.amountCents)
            if (entry.correctsId == null) {
                originals[entry.id] = entry
                effective[entry.id] = entry.amountCents
            } else {
                val original = originals[entry.correctsId]
                require(original != null && original.accountId == entry.accountId) { "备份中的更正找不到原记录。" }
                effective[original.id] = corrected(original.amountCents, effective.getValue(original.id), entry.amountCents)
            }
        }
    }

    fun corrected(original: Long, prior: Long, delta: Long): Long {
        val updated = prior + delta
        val range = if (original > 0) 0L..MAX_CENTS else -MAX_CENTS..0L
        require(updated in range) { "更正金额超出原记录的方向或范围。" }
        return updated
    }

    fun validId(id: String): Boolean = id.length == 36 && runCatching { UUID.fromString(id).toString() == id }.getOrDefault(false)

    fun validCoverName(name: String): Boolean = name.startsWith(COVER_PREFIX) &&
        name.substringAfterLast('.', "") in setOf("jpg", "png") &&
        validId(name.removePrefix(COVER_PREFIX).substringBeforeLast('.'))
}

internal data class SavingsStatement(
    val card: SavingsSummary,
    val entries: List<SavingsEntryEntity>,
    val correctedAmounts: Map<Long, Long>,
)

internal class Savings(private val db: AppDatabase) {
    private val dao get() = db.savings()

    private suspend fun checkOwner(owner: Long, incarnation: Long) {
        check(db.companions().get(owner)?.createdAt == incarnation) { "这位 TA 的资料已变化，请回到主页重新打开。" }
    }

    suspend fun cards(owner: Long, incarnation: Long, limit: Int, offset: Int): List<SavingsSummary> =
        db.withTransaction {
            checkOwner(owner, incarnation)
            dao.summaries(owner, limit, offset)
        }

    suspend fun statement(owner: Long, incarnation: Long, id: String, beforeId: Long?, limit: Int): SavingsStatement? =
        db.withTransaction {
            checkOwner(owner, incarnation)
            val card = dao.summary(owner, id) ?: return@withTransaction null
            val entries = dao.entries(id, beforeId, limit)
            val corrected = entries.filter { it.correctsId == null }.associate { row ->
                row.id to row.amountCents + dao.corrections(id, row.id)
            }
            SavingsStatement(card, entries, corrected)
        }

    suspend fun save(owner: Long, incarnation: Long, id: String, editing: Boolean, title: String, goal: Long?, by: Long?) =
        db.withTransaction {
            checkOwner(owner, incarnation)
            val old = dao.account(id)
            if (editing) check(old?.companionId == owner && old.closedAt == null) { "这个账户已变化，请重新打开。" }
            else if (old != null) {
                check(!old.personal && old.companionId == owner && old.closedAt == null && old.title == title.trim() &&
                    old.targetCents == goal && old.targetDay == by) { "共同目标已变化，请重新打开。" }
                return@withTransaction
            }
            val account = old?.copy(title = title.trim(), targetCents = goal, targetDay = by)
                ?: SavingsAccountEntity(id, owner, title.trim(), goal, by, System.currentTimeMillis())
            SavingsRules.validateAccount(account)
            if (old == null) dao.insert(account) else dao.update(account)
        }

    suspend fun openPersonal(owner: Long, incarnation: Long, id: String, title: String) = db.withTransaction {
        checkOwner(owner, incarnation)
        val previous = dao.account(id)
        if (previous != null) {
            check(previous.personal && previous.companionId == owner) { "开卡申请已变化。" }
            return@withTransaction
        }
        check(dao.personal(owner) == null) { "TA 已经有一张启用的个人卡。" }
        val account = SavingsAccountEntity(id, owner, title, null, null, System.currentTimeMillis(), personal = true)
        SavingsRules.validateAccount(account)
        dao.insert(account)
    }

    suspend fun setCover(owner: Long, incarnation: Long, id: String, cover: String?): String? = db.withTransaction {
        checkOwner(owner, incarnation)
        val account = dao.account(id)
        check(account?.companionId == owner && account.closedAt == null) { "这张卡已变化，请重新打开。" }
        val updated = account.copy(coverImage = cover)
        SavingsRules.validateAccount(updated)
        if (account.coverImage == cover) return@withTransaction null
        dao.update(updated)
        account.coverImage
    }

    suspend fun record(owner: Long, incarnation: Long, id: String, operation: String, amount: Long, note: String) =
        db.withTransaction {
            checkOwner(owner, incarnation)
            val account = dao.account(id)
            check(account?.companionId == owner) { "这个账户已变化，请重新打开。" }
            require(SavingsRules.validId(operation) && note.length <= SavingsRules.MAX_NOTE) { "存取记录无效。" }
            val existing = dao.entry(operation)
            if (existing != null) {
                check(existing.accountId == id && existing.amountCents == amount && existing.note == note.trim()) { "这笔记录已登记，请重新打开表单。" }
                return@withTransaction
            }
            check(account.closedAt == null) { "这个账户已归档。" }
            SavingsRules.balanceAfter(dao.balance(id), amount)
            dao.insert(SavingsEntryEntity(accountId = id, operation = operation, amountCents = amount,
                note = note.trim(), createdAt = System.currentTimeMillis()))
        }

    suspend fun archive(owner: Long, incarnation: Long, id: String) = db.withTransaction {
        checkOwner(owner, incarnation)
        val account = dao.account(id)
        check(account?.companionId == owner) { "这个账户已变化，请重新打开。" }
        if (account.closedAt == null) dao.update(account.copy(closedAt = maxOf(account.createdAt, System.currentTimeMillis())))
    }

    suspend fun correct(owner: Long, incarnation: Long, originalId: Long, operation: String, amount: Long, note: String) =
        db.withTransaction {
            checkOwner(owner, incarnation)
            val original = checkNotNull(dao.entryById(originalId)) { "原记录已变化。" }
            val account = dao.account(original.accountId)
            check(account?.companionId == owner && account.closedAt == null && original.correctsId == null) { "这笔记录目前无法更正。" }
            require(SavingsRules.validId(operation) && note.length <= SavingsRules.MAX_NOTE) { "更正记录无效。" }
            val existing = dao.entry(operation)
            if (existing != null) {
                check(existing.correctsId == originalId && existing.note == note.trim() &&
                    original.amountCents + dao.corrections(original.accountId, originalId) == amount) { "这笔更正已登记。" }
                return@withTransaction
            }
            val prior = original.amountCents + dao.corrections(original.accountId, originalId)
            val delta = amount - prior
            SavingsRules.corrected(original.amountCents, prior, delta)
            require(delta != 0L) { "更正金额与当前金额相同。" }
            SavingsRules.balanceAfter(dao.balance(original.accountId), delta)
            dao.insert(SavingsEntryEntity(accountId = original.accountId, operation = operation, amountCents = delta,
                note = note.trim(), createdAt = System.currentTimeMillis(), correctsId = original.id))
        }
}
