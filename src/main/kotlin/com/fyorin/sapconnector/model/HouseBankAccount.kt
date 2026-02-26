package com.fyorin.sapconnector.model

/**
 * Maps SAP B1 OACT (House Bank Account / GL) to a Fyorin Multi-Ccy Account.
 * Implements Section 5.1 of the V3.0 Specification.
 */
data class HouseBankAccount(
    val acctCode: String,           // OACT.AcctCode (bank GL)
    val acctName: String,           // OACT.AcctName
    val fyorinAccountId: String?    // OACT.U_FyorinAcctId
)
