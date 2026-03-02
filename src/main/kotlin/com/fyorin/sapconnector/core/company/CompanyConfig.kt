package com.fyorin.sapconnector.core.company

/**
 * Entity representing a single SAP B1 company database configuration.
 *
 * In Fyorin's multi-entity architecture, distinct customer companies map to distinct database
 * instances within SAP B1.
 */
data class CompanyConfig(
        val companyId: String, // The SAP B1 database name
        val fyorinAccountId: String, // The unique Fyorin tenant ID
        val b1HostUrl: String, // Service Layer base URL
        val b1DatabaseName: String, // Underlying DB name
        var sslEnabled: Boolean = true,
        var b1ifInstalled: Boolean = true,
        var bspAvailable: Boolean = false,
        var sessionPoolSize: Int = 5,
        var sessionRecycleRequests: Int = 500,
        var sessionRecycleHours: Int = 2,
        var localCurrency: String = "EUR",
        var systemCurrency: String = "EUR",
        var accountMap: List<AccountMapEntry> = emptyList()
) {

    /**
     * Look up the credentials associated with this company. In a production system, these should be
     * stored securely (e.g., Vault).
     */
    fun getCredentials(): CompanyCredentials {
        // Mock implementation
        return CompanyCredentials("manager", "password")
    }
}

data class CompanyCredentials(val username: String, val password: String)

/** Maps a Fyorin Multi-Currency account to an SAP B1 House Bank GL Account. */
data class AccountMapEntry(
        val fyorinAccountId: String,
        val fyorinCurrency: String,
        val sapGlAccount: String,
        val sapGlName: String,
        val sapAccountCurrency: String
)
