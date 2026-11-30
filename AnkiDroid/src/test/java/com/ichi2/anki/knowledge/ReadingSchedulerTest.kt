// SPDX-License-Identifier: GPL-3.0-or-later
package com.ichi2.anki.knowledge

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class ReadingSchedulerTest {
    private val today = 20000L
    private fun task(id: Long = 1, priority: Int = 50, due: Long = today) =
        ReadingTask(id, "Topic", priority, due)

    @Test
    fun priorityZeroIsHighest() {
        assertTrue(ReadingScheduler.score(task(priority = 0), today) > ReadingScheduler.score(task(priority = 50), today))
    }

    @Test
    fun dueQueueProtectsCriticalAndExcludesFutureAndArchived() {
        val tasks = listOf(task(1, 0), task(2, 30), task(3, 70), task(4, 50, today + 1),
            task(5).copy(status = "archived"), task(6, 50).copy(answeredDay = today, dueDay = today + 1))
        val queue = ReadingScheduler.queue(tasks, today, 2)
        assertEquals(listOf(1L, 2L), queue.ready.map { it.id })
        assertEquals(listOf(3L), queue.overflow.map { it.id })
    }

    @Test
    fun overdueAndPostponementAffectScore() {
        assertTrue(ReadingScheduler.score(task(due = today - 2), today) > ReadingScheduler.score(task(), today))
        assertTrue(ReadingScheduler.score(task().copy(postpones = 2), today) < ReadingScheduler.score(task(), today))
    }

    @Test
    fun tieredDelaysStayInRange() {
        val random = Random(42)
        assertNull(ReadingScheduler.overflowDelay(0, random))
        assertNull(ReadingScheduler.overflowDelay(30, random))
        repeat(50) {
            assertTrue(ReadingScheduler.overflowDelay(31, random)!! in 1..2)
            assertTrue(ReadingScheduler.overflowDelay(61, random)!! in 3..7)
            assertTrue(ReadingScheduler.overflowDelay(81, random)!! in 14..30)
        }
    }

    @Test
    fun actionsMaintainIndependentReadingIntervals() {
        val original = task().copy(interval = 3.0, factor = 2.0)
        val soon = ReadingScheduler.answer(original, ReadingAction.SOON, today)
        assertEquals(today + 3, soon.dueDay)
        assertEquals(1, soon.seen)
        val later = ReadingScheduler.answer(original, ReadingAction.LATER, today)
        assertEquals(today + 6, later.dueDay)
        assertEquals(6.0, later.interval, 0.0)
        assertEquals(2.1, later.factor, 0.000001)
        assertEquals(today + 7, ReadingScheduler.answer(original, ReadingAction.POSTPONE, today).dueDay)
        assertEquals(original, ReadingScheduler.answer(original, ReadingAction.SKIP, today))
        val archived = ReadingScheduler.answer(original, ReadingAction.ARCHIVE, today)
        assertEquals("archived", archived.status)
        assertEquals(archived, ReadingScheduler.answer(archived, ReadingAction.LATER, today))
        assertEquals("active", ReadingScheduler.answer(archived, ReadingAction.REACTIVATE, today).status)
        assertEquals("done", ReadingScheduler.answer(original, ReadingAction.DONE, today).status)
    }
}
