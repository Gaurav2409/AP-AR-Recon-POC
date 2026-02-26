package com.fyorin.sapconnector.event.dedup

import com.fyorin.sapconnector.event.model.InternalEvent
import org.springframework.stereotype.Component

@Component
class DedupEngine(
    private val idempotencyStore: IdempotencyStore
) {
    /**
     * Checks if the event should be processed. If true, it marks the event as IN_PROGRESS.
     */
    fun attemptToProcess(event: InternalEvent): Boolean {
        val key = event.dedupKey
        
        // Ensure atomic check-and-set via locking
        if (!idempotencyStore.lockKey(key)) {
            return false // Another thread is currently routing this event
        }

        try {
            val status = idempotencyStore.getStatus(key)
            if (status == EventStatus.PROCESSED || status == EventStatus.IN_PROGRESS) {
                return false // Drop duplicate or already handling
            }

            idempotencyStore.setStatus(key, EventStatus.IN_PROGRESS, ttlSeconds = 86400) // 24 hours TTL for locks
            return true
        } finally {
            idempotencyStore.unlockKey(key)
        }
    }

    /**
     * Mark event as successfully processed
     */
    fun markProcessed(event: InternalEvent) {
        idempotencyStore.setStatus(event.dedupKey, EventStatus.PROCESSED, ttlSeconds = 604800) // Keep history for 7 days
    }

    /**
     * Mark event processing failed
     */
    fun markFailed(event: InternalEvent) {
        idempotencyStore.setStatus(event.dedupKey, EventStatus.FAILED, ttlSeconds = 3600) // Keep failed briefly to retry
    }
}
