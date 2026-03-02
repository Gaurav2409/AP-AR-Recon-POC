package com.fyorin.sapconnector.transform

import com.fyorin.sapconnector.model.FyorinMatchConf
import com.fyorin.sapconnector.model.IncomingPayment
import java.math.BigDecimal
import java.time.LocalDate
import org.springframework.stereotype.Component

/** Payload interface for Fyorin webhooks: payment.completed or collection.received */
data class FyorinIncomingWebhookPayload(val eventType: String, val data: FyorinIncomingData)

data class FyorinIncomingData(
        val paymentId: String,
        val amount: BigDecimal,
        val currency: String,
        val fxRate: BigDecimal?,
        val settlementDate: String, // ISO 8601 Date
        val metadata: Map<String, String>?,
        val senderReference: String?,
        val creditedAccountId: String
)

/**
 * Transforms Fyorin webhook payloads into SAP B1 IncomingPayment models. Implements Section 5.3 of
 * the V3.0 Specification.
 */
@Component
class CollectionTransformer {

    fun transformToSapModel(payload: FyorinIncomingWebhookPayload): IncomingPayment {
        val data = payload.data

        try {
            val valueDate = LocalDate.parse(data.settlementDate)

            // Assume MANUAL confidence for incoming webhooks by default unless logic dictacts
            // otherwise
            val matchConfidence = FyorinMatchConf.MANUAL

            return IncomingPayment(
                    transactionId = data.paymentId,
                    amount = data.amount,
                    currency = data.currency,
                    valueDate = valueDate,
                    senderReference = data.senderReference ?: "",
                    fyorinCreditedAccountId = data.creditedAccountId,
                    fxRate = data.fxRate,
                    matchedInvoices = emptyList(), // Filled later by reconciliation engine
                    matchConfidence = matchConfidence
            )
        } catch (e: Exception) {
            throw TransformationException(
                    "Failed to transform Fyorin incoming payload to SAP model: ${e.message}",
                    e
            )
        }
    }
}
