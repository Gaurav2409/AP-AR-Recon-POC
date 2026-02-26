package com.fyorin.sapconnector.model

import java.math.BigDecimal
import java.time.LocalDate

/**
 * Maps a Fyorin Incoming Payment/Collection back into SAP B1 ORCT.
 * Implements Section 5.3 of the V3.0 Specification.
 */
data class IncomingPayment(
    val transactionId: String,          // Maps to ORCT.Ref1
    val amount: BigDecimal,             // Maps to ORCT.DocTotal
    val currency: String,               // Maps to ORCT.DocCur
    val valueDate: LocalDate,           // Maps to ORCT.DocDate
    val senderReference: String?,       // Maps to ORCT.NumAtCard
    val fyorinCreditedAccountId: String,// Mapped back to ORCT.TrsfrAcct
    val fxRate: BigDecimal?,            // Maps to ORCT.DocRate
    val matchedInvoices: List<MatchedInvoice>, // Maps to ORCT lines
    val matchConfidence: FyorinMatchConf // Maps to custom UDF: U_FyorinMatchConf
)

data class MatchedInvoice(
    val sapDocEntry: Int,
    val invoiceType: String,            // e.g. 'it_Invoice'
    val appliedAmount: BigDecimal
)

/**
 * V3.0 Pre-defined Enums for SAP UDF ValidValuesMD
 */
enum class FyorinMatchConf {
    AUTO,
    MANUAL,
    PARTIAL,
    ON_ACCOUNT,
    UNMATCHED
}
