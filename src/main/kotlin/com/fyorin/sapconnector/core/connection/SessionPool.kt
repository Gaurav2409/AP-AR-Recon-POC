package com.fyorin.sapconnector.core.connection

/**
 * Interface for managing the pool of B1Session objects.
 * 
 * To handle SAP B1's concurrent request limits, the connector maintains a pool 
 * of active sessions per company database. V3.0 introduces aggressive session 
 * recycling instead of keep-alive pings.
 */
interface SessionPool {
    
    /**
     * Acquires an available session for the specified company DB.
     * If no session is free, this might block or throw an exception based on implementation.
     */
    fun acquireSession(companyDB: String): B1Session

    /**
     * Returns a session to the pool so it can be reused.
     */
    fun releaseSession(session: B1Session)

    /**
     * Invalidates a specific session (e.g., if a 401 Unauthorized is received).
     */
    fun invalidateSession(session: B1Session)

    /**
     * Explicitly recycles an active session (hard-kill and regenerate) per V3.0 
     * caching strategy once limits are reached.
     */
    fun recycleSession(session: B1Session)
}
