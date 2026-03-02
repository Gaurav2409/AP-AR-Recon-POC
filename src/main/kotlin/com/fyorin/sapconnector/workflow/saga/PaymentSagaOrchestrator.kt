package com.fyorin.sapconnector.workflow.saga

import com.fyorin.sapconnector.model.OutgoingPayment
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service

/**
 * Orchestrates the Outgoing Payment flow, ensuring irrevocable bank transfers are managed safely
 * according to Section 15.2 (Saga Rollback replaced by Suspense Ledger).
 */
@Service
class PaymentSagaOrchestrator(private val suspenseLedgerService: SuspenseLedgerService) {
    private val log = LoggerFactory.getLogger(PaymentSagaOrchestrator::class.java)

    /**
     * Called when a webhook from Fyorin indicates a payment is COMPLETED. We must write this status
     * back to SAP B1.
     */
    fun handleFyorinPaymentCompleted(payment: OutgoingPayment, fyorinPaymentId: String) {
        log.info(
                "Saga Orchestrator handling completed payment ${payment.idempotencyKey} (Fyorin ID: $fyorinPaymentId)"
        )

        try {
            // Step 1: Attempt to writeback to SAP B1
            writebackToSapB1(payment, fyorinPaymentId, "COMPLETED")
            log.info("Successfully updated SAP B1 for payment ${payment.idempotencyKey}")
        } catch (e: SapWritebackException) {
            log.error(
                    "Failed to writeback to SAP B1 for ${payment.idempotencyKey}. Error: ${e.message}"
            )

            // Step 2: Park in Suspense Ledger instead of compensating cancel
            // Fiat SWIFT/SEPA payments cannot be cancelled programmatically
            // once submitted to the banking network.
            suspenseLedgerService.parkFailedWriteback(
                    company = payment.companyDb,
                    sapDocEntry = payment.sapDocEntry,
                    fyorinPaymentId = fyorinPaymentId,
                    amount = payment.amount,
                    currency = payment.currency,
                    vendor = "${payment.sapCardCode} - ${payment.fyorinBeneficiaryId}",
                    errorCode = e.errorCode,
                    errorMessage = e.message ?: "Unknown SAP Writeback Error"
            )
        }
    }

    private fun writebackToSapB1(
            payment: OutgoingPayment,
            fyorinPaymentId: String,
            status: String
    ) {
        // Simulated call to SAP B1 Service Layer Connection Manager
        // Uses `Prefer: return-no-content` logic as specified in V3.0

        // Simulating a random failure for demonstration purposes (e.g. Object Locked)
        val simulateError = Math.random() < 0.1
        if (simulateError) {
            throw SapWritebackException(-10, "Object locked by another user")
        }

        log.debug(
                "PATCH /b1s/v2/VendorPayments(${payment.sapDocEntry}) -> U_FyorinStatus='$status'"
        )
    }
}

class SapWritebackException(val errorCode: Int, message: String) : RuntimeException(message)
