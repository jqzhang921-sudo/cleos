package com.cleo.cleos.data

import com.cleo.cleos.data.db.SavingsAccountEntity
import com.cleo.cleos.data.db.SavingsEntryEntity
import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Test
import java.util.UUID

class SavingsTest {
    private val savings = SavingsAccountEntity(UUID.randomUUID().toString(), 1, "一起旅行", 200_00, null, 1)
    private val deposit = SavingsEntryEntity(1, savings.id, UUID.randomUUID().toString(), 30_05, "第一次存入", 2)
    private val withdrawal = SavingsEntryEntity(2, savings.id, UUID.randomUUID().toString(), -10_00, "", 2)

    @Test fun decimalInputAndBalanceUseExactCents() {
        assertEquals(3_005L, SavingsRules.parseCents("30.05"))
        assertEquals(5L, SavingsRules.parseCents("0.05"))
        assertEquals("20.05", SavingsRules.format(SavingsRules.balanceAfter(3_005, -1_000)))
        for (input in listOf("", "0", "-2", "+2", "0.001", "1e2", "100000000.00")) assertNull(SavingsRules.parseCents(input))
        assertTrue(runCatching { SavingsRules.balanceAfter(1_000, -1_001) }.isFailure)
        assertTrue(runCatching { SavingsRules.balanceAfter(SavingsRules.MAX_CENTS, 1) }.isFailure)
    }

    @Test fun backupReplaysEntriesInDatabaseOrderAndChecksTheirIdentity() {
        val owners = setOf(1L)
        SavingsRules.validateBackup(owners, listOf(savings), listOf(withdrawal, deposit))
        val invalid = listOf(
            listOf(withdrawal),
            listOf(deposit, deposit.copy(id = 2)),
            listOf(deposit.copy(accountId = UUID.randomUUID().toString())),
        )
        for (entries in invalid) assertTrue(runCatching { SavingsRules.validateBackup(owners, listOf(savings), entries) }.isFailure)
        SavingsRules.validateBackup(owners, listOf(savings, savings.copy(id = UUID.randomUUID().toString())), emptyList())
        assertTrue(runCatching { SavingsRules.validateBackup(setOf(2L), listOf(savings), emptyList()) }.isFailure)
    }

    @Test fun correctingAnEntryAppendsOnlyTheDifference() {
        val corrected = deposit.copy(id = 3, operation = UUID.randomUUID().toString(), amountCents = -5, correctsId = deposit.id)
        SavingsRules.validateBackup(setOf(1L), listOf(savings), listOf(deposit, withdrawal, corrected))
        assertEquals(3_000L, SavingsRules.corrected(3_005, 3_005, -5))
        assertTrue(runCatching { SavingsRules.corrected(3_005, 3_000, -3_001) }.isFailure)
    }

    @Test fun newerBackupsCarryTheLedgerAndOlderBackupsWorkWithNoSavings() {
        val config = BackupSettings(apiBaseUrl = "", apiModel = "", userName = "", aiName = "", persona = "", historySize = 10,
            wallpaper = null, glassMode = "liquid", wallpaperDark = null, wallpaperHue = null, wallpaperChroma = null)
        val previous = BackupFile(BackupFile.FORMAT, 36, 1, config, emptyList(), emptyList(), emptyList(), emptyList())
        val old = Json.decodeFromString<BackupFile>(Json.encodeToString(previous))
        assertTrue(old.savingsAccounts.isEmpty() && old.savingsEntries.isEmpty())
        val backup = previous.copy(version = BackupFile.VERSION, savingsAccounts = listOf(savings), savingsEntries = listOf(deposit))
        assertEquals(backup, Json.decodeFromString<BackupFile>(Json.encodeToString(backup)))
    }
}
