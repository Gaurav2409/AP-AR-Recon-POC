package com.fyorin.sapconnector.event.model

import java.time.Instant

enum class EventAction {
    ADD, UPDATE, DELETE
}

enum class EventSource {
    B1IF,
    POLLER_SP,
    POLLER_SL
}

// Map to SAP B1 Object Types
enum class SapObjectType(val code: Int) {
    BUSINESS_PARTNER(2),
    AR_INVOICE(13),
    AP_INVOICE(18),
    INCOMING_PAYMENT(24),
    OUTGOING_PAYMENT(46),
    JOURNAL_ENTRY(165),
    UNKNOWN(-1);

    companion object {
        fun fromCode(code: Int): SapObjectType {
            return entries.find { it.code == code } ?: UNKNOWN
        }
    }
}

/**
 * Standardized internal event model matching the B1if payload and DB queue layout.
 */
data class InternalEvent(
    val eventId: String? = null,
    val objectType: SapObjectType,
    val objectKey: String,
    val action: EventAction,
    val companyDb: String,
    val timestamp: Instant,
    val source: EventSource
) {
    /**
     * Computed deduplication key as per architectural spec: "{companyDB}:{objectType}:{objectKey}:{action}"
     */
    val dedupKey: String
        get() = "$companyDb:${objectType.code}:$objectKey:${action.name}"
}

/**
 * Raw payload expected from B1if Webhook
 */
data class B1IfEventPayload(
    val objectType: Int,
    val objectKey: String,
    val action: String, // 'A', 'U', 'D'
    val companyDB: String,
    val timestamp: String
)

/**
 * Raw payload expected from Tier 2 Database Event Queue Polling
 * Per V3.0 spec, this reflects the `U_FYORIN_EVENT_QUEUE` unindexed heap.
 */
data class RawDatabaseEvent(
    val id: Long,               // Identity column
    val objectType: Int,        // U_ObjectType
    val objectKey: String,      // U_ObjectKey
    val action: String,         // U_Action
    val companyDb: String,      // Inferred from JDBC connection
    val timestamp: Instant      // U_Timestamp
)
