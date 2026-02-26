package com.fyorin.sapconnector.core.connection

import java.time.Instant

/**
 * Represents an active SAP B1 Service Layer session.
 * 
 * V3.0 Hardening: SAP B1 Service Layer requires a dual-cookie authentication 
 * strategy in clustered environments:
 * 1. B1SESSION: The actual session token
 * 2. ROUTEID: The load-balancer stickiness routing token
 * 
 * This session supports aggressive recycling (hard-kill after X requests or Y hours)
 * to prevent HANA memory bloat. Keep-alive pings have been eliminated in V3.0.
 */
data class B1Session(
    val b1SessionId: String,
    val routeId: String,
    val companyDB: String,
    val createdAt: Instant = Instant.now(),
    var requestCount: Int = 0,
    var isBusy: Boolean = false
) {
    /**
     * Checks if the session should be aggressively recycled per V3.0 standards.
     */
    fun needsRecycling(maxRequests: Int = 500, maxHours: Int = 2): Boolean {
        val hoursAlive = Instant.now().epochSecond - createdAt.epochSecond / 3600
        return requestCount >= maxRequests || hoursAlive >= maxHours
    }
}
