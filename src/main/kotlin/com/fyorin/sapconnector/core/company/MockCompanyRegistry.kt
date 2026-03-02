package com.fyorin.sapconnector.core.company

import org.springframework.stereotype.Service

@Service
class MockCompanyRegistry : CompanyRegistry {
    override fun getConfigForDb(companyDb: String): CompanyConfig? {
        return CompanyConfig(
                companyId = companyDb,
                fyorinAccountId = "mock-account-id",
                b1HostUrl = "https://mock-sap-b1:50000/b1s/v2",
                b1DatabaseName = companyDb,
                sessionPoolSize = 5,
                sessionRecycleRequests = 100,
                sessionRecycleHours = 4
        )
    }

    override fun getConfigForFyorinTenant(fyorinAccountId: String): CompanyConfig? {
        return getConfigForDb("SBODemo_EU")
    }

    override fun getAllCompanies(): List<CompanyConfig> {
        val mockConfig = getConfigForDb("SBODemo_EU")
        return if (mockConfig != null) listOf(mockConfig) else emptyList()
    }

    override fun getMappedGlAccount(companyDb: String, fyorinAccountId: String): String? {
        return "mock-gl-account"
    }

    override fun getNumberingSeries(companyDb: String, flowType: FlowType): String? {
        return "1"
    }
}
