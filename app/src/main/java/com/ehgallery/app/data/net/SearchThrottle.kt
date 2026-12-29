package com.ehgallery.app.data.net

import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * E-Hentai asks clients to wait at least 3 seconds between searches. This
 * limiter serializes list requests and adds a tiny safety margin.
 */
class SearchThrottle(
    private val minIntervalMs: Long = 3100L,
    private val now: () -> Long = System::currentTimeMillis,
    private val sleep: suspend (Long) -> Unit = { delay(it) },
) {
    private val mutex = Mutex()
    private var lastRequestAt = 0L
    private var hasRequested = false

    suspend fun awaitSlot() {
        mutex.withLock {
            if (hasRequested) {
                val waitMs = lastRequestAt + minIntervalMs - now()
                if (waitMs > 0) sleep(waitMs + 30L)
            }
            lastRequestAt = now()
            hasRequested = true
        }
    }
}
