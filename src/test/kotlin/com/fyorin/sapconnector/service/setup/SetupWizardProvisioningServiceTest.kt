package com.fyorin.sapconnector.service.setup

import com.fyorin.sapconnector.core.connection.B1Client
import com.fyorin.sapconnector.core.connection.B1Session
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class FakeB1ClientSetup : B1Client {
    val postPreferNoContentCalls = mutableListOf<String>()

    override fun getPaginated(
            companyDB: String,
            resourcePath: String,
            queryParams: Map<String, String>
    ) = emptyList<Map<String, Any>>()
    override fun post(companyDB: String, resourcePath: String, payload: Any) =
            emptyMap<String, Any>()
    override fun postPreferNoContent(
            companyDB: String,
            resourcePath: String,
            payload: Any
    ): Boolean {
        postPreferNoContentCalls.add(resourcePath)
        return true
    }
    override fun patch(companyDB: String, resourcePath: String, payload: Any) {}
    override fun login(companyDB: String) = B1Session("mock", "mock", companyDB)
}

class SetupWizardProvisioningServiceTest {

    private val fakeClient = FakeB1ClientSetup()
    private val service = SetupWizardProvisioningService(fakeClient)

    @Test
    fun `provisionAllCustomizations executes perfectly without throwing`() {
        val companyDb = "TEST_DB"

        service.provisionAllCustomizations(companyDb)

        // We expect table creation (1) + UDT fields (5) + UDF fields (2) = 8 provisions
        assertEquals(8, fakeClient.postPreferNoContentCalls.size)
        assertTrue(fakeClient.postPreferNoContentCalls.contains("/UserTablesMD"))
        assertTrue(fakeClient.postPreferNoContentCalls.contains("/UserFieldsMD"))
    }
}
