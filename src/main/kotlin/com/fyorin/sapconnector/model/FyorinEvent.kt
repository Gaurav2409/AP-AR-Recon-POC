package com.fyorin.sapconnector.model

import java.time.Instant

/**
 * Maps to the SAP B1 UDT `U_FYORIN_EVENT_QUEUE`.
 * Represents the Tier 2 event capture queue as defined in Section 5.7.
 */
data class FyorinEvent(
    val objectType: Int,        // U_ObjectType: Code (13, 18, 24, 46, 165)
    val objectKey: String,      // U_ObjectKey: DocEntry or CardCode
    val action: String,         // U_Action: 'ADD' or 'UPDATE'
    val timestamp: Instant,     // U_Timestamp: Event timestamp (UTC)
    var processed: String       // U_Processed: 'N' (pending) or 'Y' (consumed)
)
