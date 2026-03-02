package com.fyorin.sapconnector.transform

import com.fyorin.sapconnector.core.company.CompanyRegistry
import com.fyorin.sapconnector.model.OutgoingPayment
import org.springframework.stereotype.Component

/**
 * Payload interface for Fyorin Payment. Represents the request body sent to Fyorin's
 * /api/v1/payments endpoint.
 */
data class FyorinPaymentRequest(
        val idempotencyKey: String,
        val amount: java.math.BigDecimal,
        val currency: String,
        val beneficiaryId: String,
        val sourceAccountId: String,
        val reference: String,
        val paymentRail: String,
        val metadata: Map<String, Any>
)

/**
 * Transforms SAP B1's OutgoingPayment into Fyorin's PaymentRequest. Implements Section 5.2 of the
 * V3.0 Specification.
 */
@Component
class PaymentTransformer(private val companyRegistry: CompanyRegistry) {
    /** Converts the internal SAP B1 OutgoingPayment model into a Fyorin Payment Request model. */
    fun transformToFyorinRequest(sapPayment: OutgoingPayment): FyorinPaymentRequest {
        val fyorinBeneficiaryId =
                sapPayment.fyorinBeneficiaryId
                        ?: throw TransformationException(
                                "Missing Fyorin Beneficiary ID for CardCode: ${sapPayment.sapCardCode}"
                        )

        val sourceAccountId =
                sapPayment.fyorinSourceAccountId
                        ?: throw TransformationException(
                                "Unmapped House Bank Account: ${sapPayment.sapBankGl} for company ${sapPayment.companyDb}"
                        )

        // Rail selection logic fallback
        val rail = sapPayment.fyorinPaymentRail ?: determineDefaultRail(sapPayment)

        return FyorinPaymentRequest(
                idempotencyKey = sapPayment.idempotencyKey,
                amount = sapPayment.amount,
                currency = sapPayment.currency,
                beneficiaryId = fyorinBeneficiaryId,
                sourceAccountId = sourceAccountId,
                reference = sapPayment.joinedReference,
                paymentRail = rail,
                metadata =
                        mapOf(
                                "sap_company" to sapPayment.companyDb,
                                "sap_doc_entry" to sapPayment.sapDocEntry.toString(),
                                "sap_trans_id" to (sapPayment.sapTransId?.toString() ?: "")
                        )
        )
    }

    private fun determineDefaultRail(sapPayment: OutgoingPayment): String {
        // Simple heuristic for rail fallback based on currency if not explicitly set
        return when (sapPayment.currency.uppercase()) {
            "EUR" -> "SEPA_SCT"
            "USD" -> "ACH"
            "GBP" -> "FPS"
            else -> "SWIFT"
        }
    }
}
