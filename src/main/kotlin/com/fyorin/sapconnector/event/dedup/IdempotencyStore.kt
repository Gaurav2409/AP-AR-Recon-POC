package com.fyorin.sapconnector.event.dedup

enum class EventStatus {
    IN_PROGRESS,
    PROCESSED,
    FAILED
}

/** Port for Idempotency Storage (Redis or DB) */
interface IdempotencyStore {
    fun getStatus(dedupKey: String): EventStatus?
    fun setStatus(dedupKey: String, status: EventStatus, ttlSeconds: Long? = null)
    fun lockKey(dedupKey: String, lockDurationMs: Long = 5000): Boolean
    fun unlockKey(dedupKey: String)
}

@org.springframework.stereotype.Service
class MockIdempotencyStore : IdempotencyStore {
    private val store = mutableMapOf<String, EventStatus>()
    private val locks = mutableSetOf<String>()

    override fun getStatus(dedupKey: String): EventStatus? = store[dedupKey]

    override fun setStatus(dedupKey: String, status: EventStatus, ttlSeconds: Long?) {
        store[dedupKey] = status
    }

    override fun lockKey(dedupKey: String, lockDurationMs: Long): Boolean {
        return locks.add(dedupKey)
    }

    override fun unlockKey(dedupKey: String) {
        locks.remove(dedupKey)
    }
}
