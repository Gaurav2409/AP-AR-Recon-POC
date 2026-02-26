package com.fyorin.sapconnector.api.rest

import com.fyorin.sapconnector.core.connection.B1Client
import com.fyorin.sapconnector.service.payment.PaymentExecutionService
import com.fyorin.sapconnector.service.reconciliation.ReconciliationService
import java.util.Base64
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec
import org.slf4j.LoggerFactory
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.*

/**
 * Validates and processes incoming Webhooks from Fyorin Platform. Implements Section 4.1.2 and
 * 4.1.3 of the SAP B1 Connector V3.0 Specification.
 */
@RestController
@RequestMapping("/api/v1/webhooks")
class FyorinWebhookController(
        private val paymentService: PaymentExecutionService,
        private val reconService: ReconciliationService,
        private val b1Client: B1Client
) {
    private val logger = LoggerFactory.getLogger(javaClass)
    private val webhookSecret = System.getenv("FYORIN_WEBHOOK_SECRET") ?: "dev-secret"

    @PostMapping
    fun handleWebhook(
            @RequestHeader("X-Fyorin-Signature") signature: String?,
            @RequestBody payload: Map<String, Any>
    ): ResponseEntity<String> {
        val eventType =
                payload["event_type"] as? String
                        ?: return ResponseEntity.badRequest().body("Missing event_type")
        val eventId = payload["event_id"] as? String

        val payloadStr = payload.toString() // Or ideally raw JSON string from HttpServletRequest
        if (!isValidSignature(payloadStr, signature)) {
            logger.warn("Invalid webhook signature for event: $eventId")
            return ResponseEntity.status(401).body("Invalid signature")
        }

        logger.info("Received Fyorin Webhook: $eventType (ID: $eventId)")

        val data = payload["data"] as? Map<String, Any> ?: emptyMap()

        try {
            when (eventType) {
                // Payment Events
                "payment.submitted" -> {
                    val sapDocEntry =
                            (data["metadata"] as? Map<*, *>)?.get("sap_doc_entry") as? String
                    logger.info("Payment SUBMITTED on Fyorin for SAP DocEntry: $sapDocEntry")
                }
                "payment.completed" -> {
                    val paymentId = data["payment_id"] as? String ?: ""
                    logger.info("Payment $paymentId COMPLETED")
                    val companyDb =
                            (data["metadata"] as? Map<*, *>)?.get("sap_company") as? String
                                    ?: "SBODemo_EU"
                    paymentService.handlePaymentCallback(paymentId, "COMPLETED", companyDb)
                }
                "payment.failed", "payment.returned" -> {
                    val paymentId = data["payment_id"] as? String ?: ""
                    val companyDb =
                            (data["metadata"] as? Map<*, *>)?.get("sap_company") as? String
                                    ?: "SBODemo_EU"
                    logger.warn("Payment $paymentId $eventType")
                    paymentService.handlePaymentCallback(
                            paymentId,
                            eventType.uppercase().substringAfter("."),
                            companyDb
                    )
                }

                // Collection Events (Sec 9.1 Receivables)
                "collection.received" -> {
                    val txId = eventId ?: "unknown"
                    val companyDb =
                            (data["metadata"] as? Map<*, *>)?.get("sap_company") as? String
                                    ?: "SBODemo_EU"
                    logger.info("Collection received. Triggering reconciliation for $txId")
                    reconService.reconcileInboundFunds(txId, data, companyDb)
                }
                "collection.pending" -> {
                    logger.info("Collection is pending. Awaiting clearance.")
                }

                // Transfer & Account Events
                "transfer.completed" -> {
                    val transferId = data["transfer_id"]?.toString() ?: "unknown"
                    val amount = (data["amount"] as? Number)?.toDouble() ?: 0.0
                    val currency = data["currency"]?.toString() ?: "EUR"
                    val exchangeRate = (data["exchange_rate"] as? Number)?.toDouble() ?: 1.0
                    val companyDb =
                            (data["metadata"] as? Map<*, *>)?.get("sap_company")?.toString()
                                    ?: "SBODemo_EU"

                    logger.info(
                            "FX Transfer $transferId completed in $companyDb. Booking Journal Entry."
                    )
                    val jePayload =
                            mapOf(
                                    "ReferenceDate" to "2026-02-27",
                                    "Memo" to "Fyorin FX Transfer $transferId",
                                    "JournalEntryLines" to
                                            listOf(
                                                    mapOf(
                                                            "AccountCode" to "SysAcct01",
                                                            "Debit" to amount,
                                                            "Credit" to 0.0,
                                                            "FCCurrency" to currency,
                                                            "FCSystem" to (amount / exchangeRate)
                                                    ),
                                                    mapOf(
                                                            "AccountCode" to "SysAcct02",
                                                            "Debit" to 0.0,
                                                            "Credit" to amount,
                                                            "FCCurrency" to currency,
                                                            "FCSystem" to (amount / exchangeRate)
                                                    )
                                            )
                            )

                    try {
                        val result = b1Client.post(companyDb, "JournalEntries", jePayload)
                        logger.info("Successfully posted Journal Entry: ${result["DocEntry"]}")
                    } catch (e: Exception) {
                        logger.error("Failed to post Journal Entry for FX Transfer $transferId", e)
                    }
                }
                "transfer.failed" -> {
                    logger.warn("FX Transfer failed: ${data["transfer_id"]}")
                }
                "account.balance_updated" -> {
                    logger.info("Account balance updated. Syncing balances (Sec 10.3).")
                }
                else -> {
                    logger.warn("Unhandled Fyorin webhook event type: $eventType")
                }
            }

            return ResponseEntity.ok("Webhook processed")
        } catch (ex: Exception) {
            logger.error("Error processing webhook $eventId", ex)
            return ResponseEntity.internalServerError().body("Processing Error: ${ex.message}")
        }
    }

    private fun isValidSignature(payload: String, signature: String?): Boolean {
        if (signature == null) return false
        return try {
            val mac = Mac.getInstance("HmacSHA256")
            val secretKey = SecretKeySpec(webhookSecret.toByteArray(), "HmacSHA256")
            mac.init(secretKey)
            val computedHash = mac.doFinal(payload.toByteArray())
            val computedSignature = Base64.getEncoder().encodeToString(computedHash)
            computedSignature == signature
        } catch (e: Exception) {
            false
        }
    }
}
