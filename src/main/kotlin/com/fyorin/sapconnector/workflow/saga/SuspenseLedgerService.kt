package com.fyorin.sapconnector.workflow.saga

import java.time.Instant
import java.time.temporal.ChronoUnit
import java.util.UUID
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service

/**
 * Manages operations on the Suspense Ledger. In a real application, this would interface with a
 * database repository.
 */
@Service
class SuspenseLedgerService {

    private val log = LoggerFactory.getLogger(SuspenseLedgerService::class.java)

    // In-memory mock for the POC
    private val ledger = mutableMapOf<String, SuspenseLedgerEntry>()

    /** Parks a failed SAP B1 writeback into the Suspense Ledger. */
    fun parkFailedWriteback(
            company: String,
            sapDocEntry: Int,
            fyorinPaymentId: String,
            amount: java.math.BigDecimal,
            currency: String,
            vendor: String?,
            errorCode: Int,
            errorMessage: String
    ): SuspenseLedgerEntry {
        val suspenseId = "SUS-${UUID.randomUUID()}"

        val entry =
                SuspenseLedgerEntry(
                        suspenseId = suspenseId,
                        company = company,
                        flow = "outgoing_payment",
                        sapDocEntry = sapDocEntry,
                        fyorinPaymentId = fyorinPaymentId,
                        fyorinStatus = "COMPLETED",
                        sapWritebackStatus = "FAILED",
                        amount = amount,
                        currency = currency,
                        vendor = vendor,
                        error =
                                SapWritebackError(
                                        code = errorCode,
                                        message = errorMessage,
                                        lastRetry = Instant.now()
                                ),
                        retryCount = 0,
                        nextRetry = Instant.now().plus(1, ChronoUnit.HOURS),
                        parkedAt = Instant.now(),
                        priority = SuspensePriority.P2 // Starts as P2 while auto-retries happen
                )

        ledger[suspenseId] = entry
        log.warn(
                "Parked writeback failure in Suspense Ledger. ID: $suspenseId, DocEntry: $sapDocEntry"
        )

        return entry
    }

    /** Escalates a parked entry to P1 status if retries are exhausted. */
    fun escalate(suspenseId: String) {
        val entry = ledger[suspenseId] ?: return
        entry.priority = SuspensePriority.P1
        entry.nextRetry = null
        log.error(
                "ESCALATED Suspense Ledger Entry $suspenseId to P1. Manual intervention required!"
        )
        // TODO: Trigger Ops/Finance team P1 alert
    }

    /** Marks an entry as resolved. */
    fun resolve(suspenseId: String, resolutionNotes: String, user: String) {
        val entry = ledger[suspenseId] ?: return
        entry.resolution = resolutionNotes
        entry.assignedTo = user
        log.info("Resolved Suspense Ledger Entry $suspenseId. Notes: $resolutionNotes")
    }
}
