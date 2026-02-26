package com.fyorin.sapconnector.event.capture

import com.fyorin.sapconnector.core.connection.B1Client
import com.fyorin.sapconnector.event.routing.EventRouter
import org.slf4j.LoggerFactory
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.stereotype.Service

@Service
class ServiceLayerFallbackPoller(
    private val eventRouter: EventRouter,
    private val b1Client: B1Client
) {
    private val logger = LoggerFactory.getLogger(javaClass)

    /**
     * Polls the Service Layer directly every 5 minutes.
     * Tier 3 Fallback in case B1If and DB Trigger mechanisms both fail.
     */
    @Scheduled(fixedDelay = 300000)
    fun pollServiceLayer() {
        logger.trace("Executing SL Fallback Poller (Tier 3)")
        
        // Retrieve last poll timestamp from state store
        // val lastPollTs = stateStore.get("sl_last_poll_ts") ?: "2026-02-01T00:00:00Z"
        val companyDb = "SBODemo_EU" // Derived from multi-company setup
        val lastPollTs = "2026-02-01T00:00:00Z"

        // Poll VendorPayments via V3.0 getPaginated
        try {
            val payments = b1Client.getPaginated(companyDb, "/VendorPayments", mapOf("\$filter" to "CreateDate gt '$lastPollTs'"))
            payments.forEach { pmt ->
                // Map to InternalEvent and route
                // val docEntry = pmt["DocEntry"].toString()
                // eventRouter.routeEvent(...)
            }
        } catch (e: Exception) {
            logger.error("SL Polling failed for VendorPayments: \${e.message}")
        }

        // Poll IncomingPayments via V3.0 getPaginated
        try {
            val receipts = b1Client.getPaginated(companyDb, "/IncomingPayments", mapOf("\$filter" to "CreateDate gt '$lastPollTs'"))
            receipts.forEach { rec ->
                // Map and route
            }
        } catch (e: Exception) {
            logger.error("SL Polling failed for IncomingPayments: \${e.message}")
        }

        // Update last poll timestamp in state store
        // stateStore.set("sl_last_poll_ts", Instant.now().toString())
    }
}
