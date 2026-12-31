package com.cleo.cleos.data

import com.cleo.cleos.data.db.LetterEntity
import com.cleo.cleos.ui.letters.Mailbox
import com.cleo.cleos.ui.letters.instantMonths
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

class LetterStacksTest {
    @Test fun groupsArrivedMailByLocalMonthInDeliveryOrder() {
        fun day(month:Int,day:Int) = LocalDate.of(2026,month,day).atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()
        val sent=LetterEntity(id=1,companionId=1,author=LetterEntity.AUTHOR_ME,content="a",createdAt=day(10,2),
            deliverAt=day(11,30),sourceType=LetterEntity.INSTANT)
        val received=sent.copy(id=2,author=LetterEntity.AUTHOR_AI,deliverAt=day(12,1))
        val rows=listOf(sent,received,sent.copy(id=3,deliverAt=day(12,3)),sent.copy(id=4,deliverAt=null),
            received.copy(id=5,deliverAt=day(12,20)),sent.copy(id=6,sourceType=LetterEntity.RETROSPECTIVE))
        val stacks=instantMonths(Mailbox.shown(rows,day(12,12)))
        assertEquals(listOf(listOf(3L,2L),listOf(1L)),stacks.values.map { group -> group.map { it.id } })
    }
}
