package com.fyorin.sapconnector.service.fx

import com.fyorin.sapconnector.core.company.AccountMapEntry
import com.fyorin.sapconnector.core.company.CompanyConfig
import com.fyorin.sapconnector.core.company.CompanyRegistry
import com.fyorin.sapconnector.core.connection.B1Client
import com.fyorin.sapconnector.core.connection.B1Session
import java.math.BigDecimal
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class FakeB1Client : B1Client {
    val postCalls = mutableListOf<Pair<String, Any>>()
    val postPreferNoContentCalls = mutableListOf<Pair<String, Any>>()

    override fun getPaginated(
            companyDB: String,
            resourcePath: String,
            queryParams: Map<String, String>
    ) = emptyList<Map<String, Any>>()
    override fun post(companyDB: String, resourcePath: String, payload: Any): Map<String, Any> {
        postCalls.add(resourcePath to payload)
        return emptyMap()
    }
    override fun postPreferNoContent(
            companyDB: String,
            resourcePath: String,
            payload: Any
    ): Boolean {
        postPreferNoContentCalls.add(resourcePath to payload)
        return true
    }
    override fun patch(companyDB: String, resourcePath: String, payload: Any) {}
    override fun login(companyDB: String): B1Session = B1Session("mock", "mock", companyDB)
}

class FakeCompanyRegistry(private val config: CompanyConfig) : CompanyRegistry {
    override fun getConfigForDb(companyDb: String) = config
    override fun getConfigForFyorinTenant(fyorinAccountId: String) = config
    override fun getMappedGlAccount(companyDb: String, fyorinAccountId: String) = "gl"
    override fun getNumberingSeries(
            companyDb: String,
            flowType: com.fyorin.sapconnector.core.company.FlowType
    ) = "1"
    override fun getAllCompanies() = listOf(config)
}

class ExchangeRateSyncServiceTest {

    private val fakeClient = FakeB1Client()

    private val accountMap = listOf(AccountMapEntry("fyorin1", "USD", "1010", "Bank USD", "USD"))
    private val company =
            CompanyConfig(
                    companyId = "TEST_DB",
                    fyorinAccountId = "FYORIN_1",
                    b1HostUrl = "https://mock",
                    b1DatabaseName = "TEST_DB",
                    localCurrency = "EUR",
                    systemCurrency = "EUR",
                    accountMap = accountMap
            )

    private val fakeRegistry = FakeCompanyRegistry(company)
    private val service = ExchangeRateSyncService(fakeRegistry, fakeClient)

    @Test
    fun `calculateSapRate uses direct pair when available`() {
        val fyorinRates = mapOf("EUR/USD" to BigDecimal("1.08"), "EUR/GBP" to BigDecimal("0.85"))
        val sapRate = service.calculateSapRate("EUR", "USD", fyorinRates)
        assertEquals(BigDecimal("1.08"), sapRate)
    }

    @Test
    fun `calculateSapRate uses inverted pair when available`() {
        val fyorinRates = mapOf("USD/EUR" to BigDecimal("1.25"))
        val sapRate = service.calculateSapRate("EUR", "USD", fyorinRates)
        assertEquals(BigDecimal("0.800000"), sapRate)
    }

    @Test
    fun `syncDailyRates calls b1client with valid payload`() {
        val fyorinRates = mapOf("EUR/USD" to BigDecimal("1.08"))
        service.syncDailyRates(fyorinRates)

        assertEquals(1, fakeClient.postCalls.size)
        assertEquals("/SBOBobService_SetCurrencyRate", fakeClient.postCalls[0].first)
        val payload = fakeClient.postCalls[0].second as BobSetCurrencyRatePayload
        assertEquals("USD", payload.Currency)
        assertEquals("1.08", payload.Rate)
    }
}
