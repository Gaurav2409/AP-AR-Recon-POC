package com.fyorin.sapconnector.core.connection

/**
 * The primary interface for communicating with the SAP B1 Service Layer. Abstracts away session
 * handling, pagination, and rate limiting.
 */
interface B1Client {

    /**
     * Executes an HTTP GET request to the Service Layer, handling pagination automatically.
     *
     * Per V3.0 architecture, this MUST primarily follow `@odata.nextLink` (OData v4 syntax).
     * However, server-side tokens can expire under heavy throttling, so this method should
     * gracefully fall back to a cursor-based approach (`$filter=DocEntry gt X`) when `nextLink`
     * fails. `$skip` is strictly prohibited.
     *
     * @param companyDB The target SAP B1 database
     * @param resourcePath The relative OData path (e.g., "/VendorPayments")
     * @param queryParams OData query parameters (e.g., "\$filter", "\$select")
     * @return A list of JSON objects representing the queried entities
     */
    fun getPaginated(
            companyDB: String,
            resourcePath: String,
            queryParams: Map<String, String> = emptyMap()
    ): List<Map<String, Any>>

    /**
     * Executes an HTTP POST request to the Service Layer.
     *
     * Per V3.0 hardening, this MUST include the `Prefer: return-no-content` header to eliminate
     * HANA object serialization overhead on every write operation.
     */
    fun post(companyDB: String, resourcePath: String, payload: Any): Map<String, Any>

    /**
     * Executes an HTTP POST request to the Service Layer using the `Prefer: return-no-content`
     * header. Returns true if successful (204 No Content), false otherwise.
     */
    fun postPreferNoContent(companyDB: String, resourcePath: String, payload: Any): Boolean
    /** Executes an HTTP PATCH request to the Service Layer (e.g., for updating UDFs). */
    fun patch(companyDB: String, resourcePath: String, payload: Any)

    /**
     * Logs into the Service Layer to create a new session. Generally used internally by the
     * SessionPool, but exposed for initial setup/testing.
     */
    fun login(companyDB: String): B1Session
}
