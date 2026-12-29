package com.ehgallery.app.data.net

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SearchThrottleTest {
    @Test
    fun firstRequestIsImmediateAndSecondWaitsAtLeastThreeSeconds() = runTest {
        var now = 1_000_000L
        val sleeps = mutableListOf<Long>()
        val throttle = SearchThrottle(
            minIntervalMs = 3100L,
            now = { now },
            sleep = { ms ->
                sleeps += ms
                now += ms
            },
        )
        throttle.awaitSlot()
        assertTrue(sleeps.isEmpty())
        throttle.awaitSlot()
        assertEquals(1, sleeps.size)
        assertTrue(sleeps[0] >= 3100L)
        throttle.awaitSlot()
        assertEquals(2, sleeps.size)
        assertTrue(sleeps[1] >= 3100L)
    }

    @Test
    fun noWaitWhenEnoughTimeAlreadyPassed() = runTest {
        var now = 1_000_000L
        val sleeps = mutableListOf<Long>()
        val throttle = SearchThrottle(
            minIntervalMs = 3100L,
            now = { now },
            sleep = { ms ->
                sleeps += ms
                now += ms
            },
        )
        throttle.awaitSlot()
        now += 5000
        throttle.awaitSlot()
        assertTrue(sleeps.isEmpty())
    }
}

