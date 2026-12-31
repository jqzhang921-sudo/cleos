package com.cleo.cleos.ui.home

import org.junit.Assert.assertEquals
import org.junit.Test

class HomeTaOrderTest {
    @Test fun savedOrderIgnoresDeletedPeopleAndKeepsNewPeopleAtTheEnd() {
        assertEquals(listOf(3L, 1L, 4L), HomeTaOrder.apply(listOf(1L, 3L, 4L), listOf(3L, 2L, 1L, 3L)))
        assertEquals(listOf(1L, 3L, 4L), HomeTaOrder.apply(listOf(1L, 3L, 4L), emptyList()))
    }

    @Test fun movingAnAvatarInsertsItAtTheDestinationWithoutChangingOtherPeople() {
        val order = listOf(1L, 2L, 3L, 4L)
        assertEquals(listOf(2L, 3L, 4L, 1L), HomeTaOrder.move(order, 0, 3))
        assertEquals(listOf(4L, 1L, 2L, 3L), HomeTaOrder.move(order, 3, 0))
    }
}
