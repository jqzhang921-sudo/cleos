package com.cleo.cleos.data

import com.cleo.cleos.data.db.LetterEntity
import com.cleo.cleos.data.db.MessageEntity
import com.cleo.cleos.ui.letters.Mailbox
import java.time.LocalDate
import kotlinx.serialization.json.Json
import kotlinx.serialization.encodeToString
import org.junit.Assert.*
import org.junit.Test

class HolidayPlanTest {
    private val christmas = LocalDate.of(2026,12,25)

    @Test fun optInAndMergeSameDay() {
        val plan = HolidayPlan(birthday="12-25", extra=mapOf("12-25" to "旅行纪念"))
        assertTrue(plan.reasons(christmas,null).isEmpty())
        val enabled = plan.copy(enabled=true)
        assertEquals(listOf("圣诞节","相识3周年","收信人的生日","旅行纪念"),
            enabled.reasons(christmas,christmas.minusYears(3)) { null })
        assertEquals(enabled, Json.decodeFromString<HolidayPlan>(Json.encodeToString(enabled)))
        assertNull(HolidayPlan.parse("02-30"))
        assertNotNull(HolidayPlan.parse("02-29"))
    }

    @Test fun selectedLunarDayOnlyAndNoSameYearAnniversary() {
        val plan = HolidayPlan(enabled=true, events=setOf("中秋节","相识纪念日"))
        assertEquals(listOf("中秋节"),plan.reasons(christmas,christmas) { 8 to 15 })
        assertTrue(plan.reasons(christmas,null) { 1 to 1 }.isEmpty())
    }

    @Test fun stylesAndDefaultSurviveSnapshot() {
        val s = AppSettings(defaultEnvelopeTheme="aurora")
        assertEquals("aurora",HolidayPost.theme(s,false,listOf("元旦")).id)
        for (name in listOf("元旦","圣诞节","纪念日")) {
            val t = HolidayPost.theme(s,true,listOf(name))
            assertTrue(EnvelopeThemes.valid(t))
            assertEquals(t,InstantLetterData.theme(InstantLetterData.encode(t)))
        }
    }

    @Test fun chatAndHomeShareOneDelivery() {
        val letter = LetterEntity(3,1,"ai","test",1,deliverAt=100,chatPosted=true,holidayDay=5,
            envelope=InstantLetterData.encode(EnvelopeSnapshot()))
        val m = MessageEntity(7,5,"assistant","",100,letterId=3)
        InstantLetterData.validate(listOf(letter),listOf(m),mapOf(5L to 1L))
        assertEquals(0,Mailbox.unread(listOf(letter),99))
        assertEquals(1,Mailbox.unread(listOf(letter),100))
        assertEquals(0,Mailbox.unread(listOf(letter.copy(readAt=110)),110))
        fun resolve(l:LetterEntity, time:Long, owner:Long=1) = InstantLetterData.resolve(listOf(m),listOf(l),owner,time).single()
        assertEquals("note",resolve(letter,99).role)
        assertEquals("note",resolve(letter,100,2).role)
        assertEquals("note",resolve(letter.copy(chatPosted=false),100).role)
        assertTrue(resolve(letter,100).content.contains("test"))
    }
}
