package top.maary.darkbag.utils

import androidx.annotation.VisibleForTesting
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull

/**
 * In-process coordinator synchronizing Half-Frame Frame 1 background staging with Frame 2
 * stitching so Frame 2 can be captured immediately without waiting for Frame 1 to finish
 * Stage 1/Stage 2 processing.
 *
 * Uses a single synchronized state map per `(profile, groupId)` so cancel/fail/complete/await
 * transitions are atomic, cancellation checks are non-destructive, and terminal entries are
 * bounded by TTL and capacity.
 */
object HalfFrameStagingCoordinator {

    enum class StagingOutcome {
        READY,
        FAILED,
        CANCELLED
    }

    private enum class State {
        IN_FLIGHT,
        READY,
        FAILED,
        CANCELLED
    }

    private class Entry(
        @Volatile var state: State,
        val deferred: CompletableDeferred<StagingOutcome>,
        @Volatile var updatedAtMs: Long
    )

    private const val DEFAULT_AWAIT_TIMEOUT_MS = 60_000L
    private const val TERMINAL_TTL_MS = 5 * 60_000L
    private const val MAX_ENTRIES = 64

    private val lock = Any()
    private val entries = LinkedHashMap<String, Entry>()

    private fun key(profile: String, groupId: String): String = "$profile:$groupId"

    private fun nowMs(): Long = System.currentTimeMillis()

    private fun pruneLocked(now: Long) {
        val iter = entries.entries.iterator()
        while (iter.hasNext()) {
            val e = iter.next().value
            if (e.state != State.IN_FLIGHT && (now - e.updatedAtMs) > TERMINAL_TTL_MS) {
                iter.remove()
            }
        }
        if (entries.size > MAX_ENTRIES) {
            val trimIter = entries.entries.iterator()
            while (trimIter.hasNext() && entries.size > MAX_ENTRIES) {
                if (trimIter.next().value.state != State.IN_FLIGHT) {
                    trimIter.remove()
                }
            }
        }
    }

    fun registerFrame1(profile: String, groupId: String) {
        val k = key(profile, groupId)
        val now = nowMs()
        synchronized(lock) {
            pruneLocked(now)
            entries.remove(k)
            entries[k] = Entry(
                state = State.IN_FLIGHT,
                deferred = CompletableDeferred(),
                updatedAtMs = now
            )
        }
    }

    fun completeFrame1(profile: String, groupId: String) {
        val k = key(profile, groupId)
        val now = nowMs()
        synchronized(lock) {
            val entry = entries[k]
            if (entry == null) {
                entries[k] = Entry(State.READY, CompletableDeferred(StagingOutcome.READY), now)
            } else if (entry.state == State.IN_FLIGHT) {
                entry.state = State.READY
                entry.updatedAtMs = now
                entry.deferred.complete(StagingOutcome.READY)
            }
            pruneLocked(now)
        }
    }

    fun failFrame1(profile: String, groupId: String) {
        val k = key(profile, groupId)
        val now = nowMs()
        synchronized(lock) {
            val entry = entries[k]
            if (entry == null) {
                entries[k] = Entry(State.FAILED, CompletableDeferred(StagingOutcome.FAILED), now)
            } else if (entry.state == State.IN_FLIGHT) {
                entry.state = State.FAILED
                entry.updatedAtMs = now
                entry.deferred.complete(StagingOutcome.FAILED)
            }
            pruneLocked(now)
        }
    }

    fun cancelFrame1(profile: String, groupId: String) {
        val k = key(profile, groupId)
        val now = nowMs()
        synchronized(lock) {
            val entry = entries[k]
            if (entry == null) {
                entries[k] = Entry(State.CANCELLED, CompletableDeferred(StagingOutcome.CANCELLED), now)
            } else if (entry.state != State.CANCELLED) {
                entry.state = State.CANCELLED
                entry.updatedAtMs = now
                entry.deferred.complete(StagingOutcome.CANCELLED)
            }
            pruneLocked(now)
        }
    }

    /**
     * Non-destructive check returning whether [groupId] under [profile] was cancelled.
     */
    fun isCancelled(profile: String, groupId: String): Boolean {
        val k = key(profile, groupId)
        synchronized(lock) {
            return entries[k]?.state == State.CANCELLED
        }
    }

    fun hasInFlight(profile: String, groupId: String?): Boolean {
        if (groupId.isNullOrBlank()) return false
        val k = key(profile, groupId)
        synchronized(lock) {
            return entries[k]?.state == State.IN_FLIGHT
        }
    }

    /**
     * Waits for Frame 1 staging of [groupId] to settle.
     * Returns [StagingOutcome.READY] immediately when no entry exists
     * (for example, after process restart when the staged file is already on disk).
     */
    suspend fun awaitFrame1(
        profile: String,
        groupId: String,
        timeoutMs: Long = DEFAULT_AWAIT_TIMEOUT_MS
    ): StagingOutcome {
        val k = key(profile, groupId)
        val entry = synchronized(lock) {
            val e = entries[k] ?: return StagingOutcome.READY
            when (e.state) {
                State.READY -> return StagingOutcome.READY
                State.FAILED -> return StagingOutcome.FAILED
                State.CANCELLED -> return StagingOutcome.CANCELLED
                State.IN_FLIGHT -> e
            }
        }
        val outcome = withTimeoutOrNull(timeoutMs) {
            entry.deferred.await()
        }
        if (outcome != null) return outcome

        val now = nowMs()
        synchronized(lock) {
            val current = entries[k]
            if (current === entry && current.state == State.IN_FLIGHT) {
                current.state = State.FAILED
                current.updatedAtMs = now
                current.deferred.complete(StagingOutcome.FAILED)
                return StagingOutcome.FAILED
            }
            return when (current?.state) {
                State.READY -> StagingOutcome.READY
                State.CANCELLED -> StagingOutcome.CANCELLED
                else -> StagingOutcome.FAILED
            }
        }
    }

    @VisibleForTesting
    fun resetForTest() {
        synchronized(lock) {
            entries.clear()
        }
    }
}
