package com.cleo.cleos.ui.savings

import com.cleo.cleos.data.db.SavingsEntryEntity
import org.junit.Assert.*
import org.junit.Test

class GoalHistoryTest {
    private fun row(id: Long, amount: Long, corrects: Long? = null) =
        SavingsEntryEntity(id, "card", "op$id", amount, "", id * 100, corrects)

    @Test fun correctionsRecalculateFirstCrossingsAndSkipVoidedDeposits() {
        val result = goalHistory(listOf(row(5,-20,2), row(4,-50,1), row(3,35), row(2,20), row(1,80)),100)
        assertEquals(GoalHistory(65,0,2,mapOf(25 to 100L, 50 to 300L)), result)
    }

    @Test fun crossingSeveralThresholdsAndWithdrawingKeepsFirstDates() {
        val result = goalHistory(listOf(row(1,25), row(2,76), row(3,-50), row(4,50)),101)
        assertEquals(50L,result.withdrawals)
        assertEquals(mapOf(25 to 200L, 50 to 200L, 75 to 200L, 100 to 200L),result.milestones)
        assertTrue(goalHistory(emptyList(),101).milestones.isEmpty())
    }
}
