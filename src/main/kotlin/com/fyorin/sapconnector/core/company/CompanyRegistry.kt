package com.fyorin.sapconnector.core.company

/**
 * Service providing lookups and caching for CompanyConfigs.
 *
 * Also handles associated property maps, like linking a sequence of Fyorin multi-currency accounts
 * to specific SAP B1 General Ledger Chart of Accounts.
 */
interface CompanyRegistry {

    /** Retrieve a loaded configuration profile for a specific SAP B1 database. */
    fun getConfigForDb(companyDb: String): CompanyConfig?

    /** Returns all registered company configurations. */
    fun getAllCompanies(): List<CompanyConfig>

    /** Retrieve a configuration profile based on the Fyorin Account/Tenant ID. */
    fun getConfigForFyorinTenant(fyorinAccountId: String): CompanyConfig?

    /**
     * Retrieves the mapped SAP B1 GL Account Code for a given Fyorin multi-currency account.
     *
     * @param companyDb The SAP B1 DB
     * @param fyorinAccountId The Fyorin account ID (e.g. from /api/v1/accounts)
     * @return The B1 AcctCode, or null if unmapped
     */
    fun getMappedGlAccount(companyDb: String, fyorinAccountId: String): String?

    /** Retrieve the specific document numbering series assigned for a given feature flow. */
    fun getNumberingSeries(companyDb: String, flowType: FlowType): String?
}

enum class FlowType {
    OUTGOING_PAYMENT,
    INCOMING_RECEIPT,
    JOURNAL_ENTRY
}
