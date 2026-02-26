package com.fyorin.sapconnector.model

/**
 * Maps SAP B1 OCRD (Business Partner) to Fyorin Beneficiary/Payer.
 * Implements Section 5.1 of the V3.0 Specification.
 */
data class BusinessPartner(
    val cardCode: String,           // OCRD.CardCode
    val cardType: String,           // OCRD.CardType ('V' for Vendor, 'C' for Customer)
    val cardName: String,           // OCRD.CardName
    val fyorinBeneficiaryId: String?, // OCRD.U_FyorinBenefId
    val bankAccounts: List<BPBankAccount> // Linked CRD2 records
)

/**
 * Maps SAP B1 CRD2 (Business Partner Bank Details) to Fyorin Beneficiary Bank Account.
 * Implements Section 5.1 of the V3.0 Specification.
 */
data class BPBankAccount(
    val bpCode: String,             // CRD2.CardCode
    val lineNum: Int,               // CRD2.LineNum
    val bankCode: String?,          // CRD2.BankCode
    val account: String?,           // CRD2.Account
    val iban: String?               // CRD2.IBAN
)
