package com.dphonor.roadbook.testing

/**
 * Deterministic clock for unit tests: time only moves when a test moves it.
 *
 * The clock is not thread-safe; drive it from a single test coroutine or thread.
 * Feed [now] into fixtures (`Field.at`, `observedAt`, `createdAt`) so freshness and
 * stale-data assertions stay reproducible.
 */
class FakeClock(
    startAtMillis: Long = DEFAULT_START_AT_MILLIS,
) {

    private var currentMillis: Long = startAtMillis

    /** Current fake time in epoch milliseconds. */
    fun now(): Long = currentMillis

    /** Moves time forward by [deltaMillis] and returns the new [now]. */
    fun advanceBy(deltaMillis: Long): Long {
        require(deltaMillis >= 0) { "deltaMillis must be >= 0, was $deltaMillis" }
        currentMillis += deltaMillis
        return currentMillis
    }

    /** Moves time forward by [seconds] and returns the new [now]. */
    fun advanceSeconds(seconds: Long): Long {
        require(seconds >= 0) { "seconds must be >= 0, was $seconds" }
        return advanceBy(seconds * MILLIS_PER_SECOND)
    }

    /** Moves time forward by [minutes] and returns the new [now]. */
    fun advanceMinutes(minutes: Long): Long {
        require(minutes >= 0) { "minutes must be >= 0, was $minutes" }
        return advanceBy(minutes * MILLIS_PER_MINUTE)
    }

    /** Jumps to an absolute epoch timestamp, e.g. to cross a freshness window. */
    fun set(atMillis: Long) {
        require(atMillis >= 0) { "atMillis must be >= 0, was $atMillis" }
        currentMillis = atMillis
    }

    companion object {
        /** Fixed epoch (2023-11-14T22:13:20Z) so fixtures never depend on wall time. */
        const val DEFAULT_START_AT_MILLIS: Long = 1_700_000_000_000L

        private const val MILLIS_PER_SECOND = 1_000L
        private const val MILLIS_PER_MINUTE = 60_000L
    }
}
