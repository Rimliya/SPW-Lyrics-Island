package io.github.solitaire.spwlyrics.application

import java.util.concurrent.ExecutorCompletionService
import java.util.concurrent.Callable
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.FutureTask
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.RunnableFuture
import java.util.concurrent.ThreadPoolExecutor
import io.github.solitaire.spwlyrics.provider.ProviderCancellation
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/** Runs independent provider work concurrently under one caller-owned deadline. */
internal class ProviderTaskPool(
    parallelism: Int = DEFAULT_PARALLELISM,
) : AutoCloseable {
    private val active = ConcurrentHashMap.newKeySet<FutureTask<*>>()
    private val executor = object : ThreadPoolExecutor(parallelism, parallelism, 0, TimeUnit.MILLISECONDS,
        LinkedBlockingQueue(), { task ->
            Thread(task, "spw-provider-${THREAD_NUMBER.incrementAndGet()}").apply { isDaemon = true }
        }) {
        override fun <T> newTaskFor(callable: Callable<T>): RunnableFuture<T> {
            val cancellation = ProviderCancellation()
            val task = object : FutureTask<T>(Callable { cancellation.run { callable.call() } }) {
                override fun cancel(mayInterruptIfRunning: Boolean): Boolean {
                    val changed = super.cancel(mayInterruptIfRunning)
                    if (changed) cancellation.cancel()
                    return changed
                }
                override fun done() { active.remove(this) }
            }
            active.add(task)
            return task
        }
    }

    /** Shares socket cancellation and worker accounting with collect(), for incrementally arriving jobs. */
    fun submit(task: () -> Unit): java.util.concurrent.Future<Unit> = executor.submit(Callable { task() })

    fun <T> collect(
        tasks: List<() -> T?>,
        deadlineNanos: Long,
        stopWhen: (completed: List<IndexedValue<T>>, pendingIndices: Set<Int>) -> Boolean = { _, _ -> false },
        onProgress: (completed: List<IndexedValue<T>>, pendingIndices: Set<Int>) -> Unit = { _, _ -> },
    ): List<IndexedValue<T>> {
        if (tasks.isEmpty()) return emptyList()
        val completion = ExecutorCompletionService<TaskOutcome<T>>(executor)
        val futures = tasks.mapIndexed { index, task ->
            completion.submit {
                TaskOutcome(index, runCatching { task() }.getOrNull())
            }
        }
        val completed = mutableListOf<IndexedValue<T>>()
        val pending = tasks.indices.toMutableSet()
        try {
            while (pending.isNotEmpty()) {
                val remaining = remainingNanos(deadlineNanos)
                if (remaining <= 0L) break
                val future = if (deadlineNanos == Long.MAX_VALUE) {
                    completion.take()
                } else {
                    completion.poll(remaining, TimeUnit.NANOSECONDS) ?: break
                }
                val outcome = runCatching { future.get() }.getOrNull() ?: continue
                pending -= outcome.index
                outcome.value?.let { completed += IndexedValue(outcome.index, it) }
                onProgress(completed.sortedBy(IndexedValue<T>::index), pending.toSet())
                if (stopWhen(completed, pending)) break
            }
        } finally {
            futures.filterNot { it.isDone }.forEach { it.cancel(true) }
        }
        return completed.sortedBy(IndexedValue<T>::index)
    }

    /** Provider workers can offer several candidates. The caller alone chooses and publishes snapshots. */
    fun <T : Any> collectProgressively(
        tasks: List<((T) -> Unit) -> Unit>,
        snapshotDeadlineNanos: Long,
        completionDeadlineNanos: Long = Long.MAX_VALUE,
        snapshotWhen: (completed: List<IndexedValue<T>>, pendingIndices: Set<Int>) -> Boolean = { _, _ -> false },
        stopWhen: (completed: List<IndexedValue<T>>, pendingIndices: Set<Int>) -> Boolean = { _, _ -> false },
        onProgress: (completed: List<IndexedValue<T>>, pendingIndices: Set<Int>) -> Unit = { _, _ -> },
        onSnapshot: (List<IndexedValue<T>>) -> Unit,
    ): List<IndexedValue<T>> {
        val outcomes = LinkedBlockingQueue<TaskOutcome<T>>()
        val completed = mutableListOf<IndexedValue<T>>()
        val pending = tasks.indices.toMutableSet()
        val futures = mutableListOf<java.util.concurrent.Future<Unit>>()
        var snapshotPublished = false
        try {
            tasks.forEachIndexed { index, task ->
                futures += submit {
                    try {
                        task { value -> outcomes.offer(TaskOutcome(index, value)) }
                    } finally {
                        outcomes.offer(TaskOutcome(index, null))
                    }
                }
            }
            while (pending.isNotEmpty() && !executor.isShutdown) {
                if (!snapshotPublished && remainingNanos(snapshotDeadlineNanos) <= 0L) {
                    onSnapshot(completed.sortedBy { it.index })
                    snapshotPublished = true
                }
                val deadline = if (snapshotPublished) completionDeadlineNanos
                    else minOf(snapshotDeadlineNanos, completionDeadlineNanos)
                val remaining = remainingNanos(deadline)
                if (remaining <= 0L) break
                val event = outcomes.poll(minOf(remaining, TimeUnit.MILLISECONDS.toNanos(250)), TimeUnit.NANOSECONDS)
                    ?: continue
                if (event.value == null) pending -= event.index
                else completed += IndexedValue(event.index, event.value)
                val ordered = completed.sortedBy { it.index }
                onProgress(ordered, pending.toSet())
                if (event.value != null && (snapshotPublished || snapshotWhen(ordered, pending))) {
                    onSnapshot(ordered)
                    snapshotPublished = true
                }
                if (stopWhen(ordered, pending)) break
            }
            if (!snapshotPublished) onSnapshot(completed.sortedBy { it.index })
        } finally {
            futures.filterNot { it.isDone }.forEach { it.cancel(true) }
        }
        return completed.sortedBy { it.index }
    }

    override fun close() {
        active.toList().forEach { it.cancel(true) }
        executor.shutdownNow()
    }

    private fun remainingNanos(deadlineNanos: Long): Long =
        if (deadlineNanos == Long.MAX_VALUE) Long.MAX_VALUE else deadlineNanos - System.nanoTime()

    private data class TaskOutcome<T>(val index: Int, val value: T?)

    private companion object {
        const val DEFAULT_PARALLELISM = 4
        val THREAD_NUMBER = AtomicInteger()
    }
}
