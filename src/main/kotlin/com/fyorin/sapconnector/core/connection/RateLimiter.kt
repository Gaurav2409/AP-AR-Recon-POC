package com.fyorin.sapconnector.core.connection

/**
 * Ensures that the connector does not exceed SAP B1's ~40 concurrent request ceiling. Implements a
 * FIFO queue with priority routing.
 */
interface RateLimiter {

    /**
     * Acquires a permit to execute a Service Layer request. Blocks and applies exponential backoff
     * if the concurrency limit is reached.
     *
     * Priority: 1 (High) - Payment processing (sync) 2 (Med) - Reconciliation 3 (Low) - Master Data
     * polling
     */
    fun acquirePermit(priority: Int = 2)

    /** Releases a permit back to the limiter. */
    fun releasePermit()
}

@org.springframework.stereotype.Service
class MockRateLimiter : RateLimiter {
    override fun acquirePermit(priority: Int) {
        // No-op for POC
    }

    override fun releasePermit() {
        // No-op for POC
    }
}
