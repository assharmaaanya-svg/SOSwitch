package com.soswitch.responder.push

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AlertDeduplicatorTest {
    private var stored = listOf<String>()
    private fun filter() = AlertDeduplicator({ stored }, { stored = it })

    @Test
    fun aCopyAfterASuccessfulPostIsDropped() {
        val f = filter()
        assertTrue(f.begin("m_1"))
        f.finish("m_1", posted = true)
        assertFalse(f.begin("m_1"))
    }

    // the defect this class fixes: the id used to be saved before posting, so a crash between
    // the two made every later copy of the alert disappear
    @Test
    fun aCrashBeforePostingDoesNotSuppressTheNextCopy() {
        assertTrue(filter().begin("m_1"))
        // the process dies here, before finish, so a new process starts with a new filter
        assertTrue(filter().begin("m_1"))
        assertEquals(emptyList<String>(), stored)
    }

    @Test
    fun aFailedPostDoesNotSuppressTheNextCopy() {
        val f = filter()
        assertTrue(f.begin("m_1"))
        f.finish("m_1", posted = false)
        assertTrue(f.begin("m_1"))
    }

    @Test
    fun aCopyArrivingWhileTheFirstIsBeingPostedIsDropped() {
        val f = filter()
        assertTrue(f.begin("m_1"))
        assertFalse(f.begin("m_1"))
        f.finish("m_1", posted = true)
    }

    @Test
    fun aNewRoundHasANewIdAndIsAlwaysShown() {
        val f = filter()
        f.begin("m_round1"); f.finish("m_round1", true)
        assertTrue(f.begin("m_round2"))
    }
}
