package com.soswitch.responder.push

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SeenMessagesTest {
    @Test fun aCopyIsRecognisedAndADifferentRoundIsNot() {
        val s = SeenMessages()
        assertTrue(s.firstTime("m_round0"))
        assertFalse(s.firstTime("m_round0"))
        assertTrue("a release or eta round has a new id and must alert again", s.firstTime("m_round1"))
    }

    @Test fun survivesAProcessRestartThroughItsSnapshot() {
        val before = SeenMessages().apply { firstTime("m_a"); firstTime("m_b") }
        val after = SeenMessages(initial = before.snapshot())
        assertFalse(after.firstTime("m_a"))
        assertTrue(after.firstTime("m_c"))
    }

    @Test fun isBoundedAndForgetsTheOldestFirst() {
        val s = SeenMessages(capacity = 3)
        for (id in listOf("m_1", "m_2", "m_3", "m_4")) s.firstTime(id)
        assertEquals(listOf("m_2", "m_3", "m_4"), s.snapshot())
        assertTrue("the oldest was forgotten", s.firstTime("m_1"))
        assertFalse(s.firstTime("m_4"))
    }

    @Test fun aRestoredListLongerThanTheBoundKeepsTheNewest() {
        val s = SeenMessages(capacity = 2, initial = listOf("m_1", "m_2", "m_3"))
        assertEquals(listOf("m_2", "m_3"), s.snapshot())
    }
}
