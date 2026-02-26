package com.fyorin.sapconnector.model

import java.math.BigDecimal
import java.time.LocalDate

/**
 * Maps SAP B1 OVPM (Outgoing Payment) to a Fyorin Payment Request.
 * Implements Section 5.2 of the V3.0 Specification.
 */
data class OutgoingPayment(
    val sapDocEntry: Int,          // OVPM.DocEntry
    val sapCardCode: String,       // OVPM.CardCode
    val fyorinBeneficiaryId: String?, // Resolved from U_FyorinBenefId or OCRD lookup
    val amount: BigDecimal,        // OVPM.DocTotal
    val currency: String,          // OVPM.DocCur (ISO 4217)
    val sapBankGl: String,         // OVPM.TrsfrAcct
    val fyorinSourceAccountId: String?, // Resolved from OACT map via Company Registry
    val valueDate: LocalDate,      // OVPM.DocDate
    val executionDate: LocalDate?, // OVPM.TrsfrDate
    val sapPayMethod: String,      // OVPM.PayMethCod
    var fyorinPaymentRail: String?,// Resolved via predefined mapping
    val invoices: List<String>,    // VPM2[].InvoiceId (Joined)
    val vendorBankCode: String?,   // CRD2.BankCode
    val vendorAccount: String?,    // CRD2.Account
    val vendorIban: String?,       // CRD2.IBAN
    val sapTransId: Int?,          // OVPM.TransId (OJDT link)
    val companyDb: String          // Injected connector metadata
) {
    /**
     * V3.0 Required Idempotency Key
     */
    val idempotencyKey: String
        get() = "OVPM-$sapDocEntry"
        
    /**
     * Formats the invoices string to be passed into Fyorin's reference field
     */
    val joinedReference: String
        get() = invoices.joinToString(",")
}
