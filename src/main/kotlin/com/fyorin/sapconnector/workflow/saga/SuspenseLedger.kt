package com.fyorin.sapconnector.workflow.saga

import java.math.BigDecimal
import java.time.Instant

/**
 * Data model for an entry in the Suspense Ledger. Implements Section 15.2 of the V3.0
 * Specification. Used for parking fiat payment failures where Fyorin executed the payment but the
 * SAP B1 status writeback failed (cross-border payments cannot be cancelled).
 */
data class SuspenseLedgerEntry(
        val suspenseId: String, // e.g. "SUS-20260222-001"
        val company: String,
        val flow: String, // e.g. "outgoing_payment"
        val sapDocEntry: Int,
        val fyorinPaymentId: String,
        val fyorinStatus: String, // e.g. "COMPLETED"
        val sapWritebackStatus: String, // e.g. "FAILED"
        val amount: BigDecimal,
        val currency: String,
        val vendor: String?,
        val error: SapWritebackError,
        var retryCount: Int,
        var nextRetry: Instant?,
        val parkedAt: Instant,
        var priority: SuspensePriority,
        var assignedTo: String? = null,
        var resolution: String? = null
)

data class SapWritebackError(val code: Int, val message: String, val lastRetry: Instant)

enum class SuspensePriority {
    P1, // High priority manual review needed (Escalated after retries exhausted)
    P2, // Normal
    P3 // Low
}

enum class SuspenseLedgerState {
    PARKED, // Automatic retries happening
    ESCALATED, // Retries exhausted, P1 alert sent
    RESOLVED // Manual or automatic resolution recorded
}
