// How long to wait before the next connection attempt: doubling from [baseMs] up to [maxMs], each
// wait spread by +-[jitter] so a daemon coming back doesn't see every device at the same instant.
package dev.neoworks.neo.bus

import kotlin.math.min
import kotlin.math.pow
import kotlin.random.Random

class Backoff(
    val baseMs: Long = 1_000,
    val maxMs: Long = 30_000,
    val jitter: Double = 0.25,
) {
    /** The wait before attempt number [attempt] (0 = the first retry). [random] is in [0, 1). Never above [maxMs]. */
    fun delayMs(attempt: Int, random: Double = Random.nextDouble()): Long {
        val exponential = min(maxMs.toDouble(), baseMs * 2.0.pow(attempt.coerceIn(0, 30)))
        val spread = 1 - jitter + 2 * jitter * random.coerceIn(0.0, 1.0)
        return min(maxMs.toDouble(), exponential * spread).toLong().coerceAtLeast(0)
    }
}
