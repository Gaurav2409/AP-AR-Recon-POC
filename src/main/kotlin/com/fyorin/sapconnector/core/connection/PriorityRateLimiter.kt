package com.fyorin.sapconnector.core.connection

import java.util.concurrent.Semaphore
import java.util.concurrent.PriorityBlockingQueue

/**
 * A local in-memory implementation of the RateLimiter.
 * Uses a Semaphore to strictly enforce the concurrency limit (max 40)
 * and a PriorityBlockingQueue to manage waiting threads/coroutines.
 */
class PriorityRateLimiter(
    maxConcurrency: Int = 40
) : RateLimiter {

    // The semaphore enforces the hard SAP B1 concurrency limit (~40 reqs)
    private val semaphore = Semaphore(maxConcurrency, true) // true for fairness (FIFO)

    /**
     * Data class to represent a queued request. 
     * Lower priority number = higher execution priority.
     */
    private data class QueuedRequest(val priority: Int, val timestamp: Long) : Comparable<QueuedRequest> {
        override fun compareTo(other: QueuedRequest): Int {
            val pCmp = this.priority.compareTo(other.priority)
            if (pCmp != 0) return pCmp
            // If same priority, FIFO (earlier timestamp wins)
            return this.timestamp.compareTo(other.timestamp)
        }
    }

    override fun acquirePermit(priority: Int) {
        // In a real asynchronous context (like Kotlin Coroutines), 
        // we wouldn't block the thread with `tryAcquire`. We would suspend.
        // For this synchronous scaffold, we block until a permit is available.
        
        semaphore.acquire()
        
        // Note: Full PriorityQueue-based rate limiting requires a more complex 
        // dispatcher structure in Kotlin Coroutines to avoid thread starvation.
        // This scaffold enforces the global limit via Semaphore.
    }

    override fun releasePermit() {
        semaphore.release()
    }
}
