// SPDX-License-Identifier: GPL-3.0-or-later
package com.ichi2.anki.knowledge

import kotlin.random.Random

/** Separate from Anki's card scheduler. Days are local calendar epoch days. */
internal data class ReadingTask(
    val id: Long,
    val title: String,
    val priority: Int = 50,
    val dueDay: Long,
    val interval: Double = 1.0,
    val factor: Double = 2.0,
    val seen: Int = 0,
    val extracts: Int = 0,
    val postpones: Int = 0,
    val status: String = "active",
    val answeredDay: Long? = null,
)

internal enum class ReadingAction { SOON, LATER, POSTPONE, ARCHIVE, DONE, SKIP, REACTIVATE }

internal data class ReadingQueue(val ready: List<ReadingTask>, val overflow: List<ReadingTask>)

internal object ReadingScheduler {
    const val DAILY_BUDGET = 20
    private const val MAX_INTERVAL = 36500.0

    fun score(task: ReadingTask, today: Long): Long =
        (100 - task.priority.coerceIn(0, 100)) * 2L +
            (today - task.dueDay).coerceAtLeast(0) * 6 +
            task.extracts.coerceIn(0, 5) * 2L -
            task.postpones * 4L -
            (task.seen - 10).coerceAtLeast(0) * 2L

    fun queue(tasks: List<ReadingTask>, today: Long, budget: Int = DAILY_BUDGET): ReadingQueue {
        val remaining = (budget.coerceAtLeast(0) - tasks.count { it.answeredDay == today }).coerceAtLeast(0)
        val ordered = tasks.filter { it.status == "active" && it.dueDay <= today }
            .sortedWith(compareByDescending<ReadingTask> { score(it, today) }.thenBy { it.dueDay }.thenBy { it.id })
        val ready = ordered.take(remaining) + ordered.drop(remaining).filter { it.priority <= 30 }
        return ReadingQueue(ready, ordered.drop(remaining).filter { it.priority > 30 })
    }

    fun overflowDelay(priority: Int, random: Random = Random.Default): Int? = when (priority.coerceIn(0, 100)) {
        in 0..30 -> null
        in 31..60 -> random.nextInt(1, 3)
        in 61..80 -> random.nextInt(3, 8)
        else -> random.nextInt(14, 31)
    }

    fun answer(task: ReadingTask, action: ReadingAction, today: Long): ReadingTask {
        if (action == ReadingAction.REACTIVATE) return task.copy(status = "active", dueDay = today)
        if (task.status != "active") return task
        val interval = task.interval.coerceIn(1.0, MAX_INTERVAL)
        val factor = task.factor.coerceIn(1.0, 10.0)
        return when (action) {
            ReadingAction.SOON -> task.copy(dueDay = today + interval.toLong(), seen = task.seen + 1, answeredDay = today)
            ReadingAction.LATER -> {
                val next = (interval * factor).coerceIn(1.0, MAX_INTERVAL)
                task.copy(dueDay = today + next.toLong(), interval = next,
                    factor = (factor + 0.1).coerceAtMost(10.0), seen = task.seen + 1, answeredDay = today)
            }
            ReadingAction.POSTPONE -> task.copy(dueDay = today + 7, postpones = task.postpones + 1, answeredDay = today)
            ReadingAction.ARCHIVE -> task.copy(status = "archived", answeredDay = today)
            ReadingAction.DONE -> task.copy(status = "done", answeredDay = today)
            ReadingAction.SKIP, ReadingAction.REACTIVATE -> task
        }
    }
}
