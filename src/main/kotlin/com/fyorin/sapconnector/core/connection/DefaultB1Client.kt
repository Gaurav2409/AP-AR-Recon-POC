package com.fyorin.sapconnector.core.connection

import org.springframework.http.*
import org.springframework.stereotype.Component
import org.springframework.web.client.RestTemplate

/**
 * A scaffold implementation of the B1Client interface that adheres to the V3.0 connector
 * specifications.
 */
@Component
class DefaultB1Client(
        private val sessionPool: SessionPool,
        private val rateLimiter: RateLimiter,
        private val restTemplate: RestTemplate
) : B1Client {

    // Base URL would be managed by Company Registry in production
    private val baseUrl = "https://sap-server:50000/b1s/v2"

    override fun getPaginated(
            companyDB: String,
            resourcePath: String,
            queryParams: Map<String, String>
    ): List<Map<String, Any>> {
        val results = mutableListOf<Map<String, Any>>()
        var currentUrl: String? = buildUrl(resourcePath, queryParams)

        // V3.0 Cursor Fallback State
        var lastDocEntry = 0
        var isUsingCursorFallback = false

        while (currentUrl != null) {
            val session = sessionPool.acquireSession(companyDB)
            rateLimiter.acquirePermit(priority = 2) // Med priority for GETs

            try {
                // Execute HTTP GET
                val responseBody = executeHttpGet(currentUrl, session)

                // Parse results
                val pageData = responseBody["value"] as? List<Map<String, Any>> ?: emptyList()
                results.addAll(pageData)

                // Track pagination for cursor fallback
                if (pageData.isNotEmpty()) {
                    val lastRecord = pageData.last()
                    lastDocEntry = (lastRecord["DocEntry"] as? Int) ?: lastDocEntry
                }

                // Follow V3.0 standard `@odata.nextLink`
                val nextLink = responseBody["@odata.nextLink"] as? String

                if (nextLink != null) {
                    currentUrl = nextLink
                } else {
                    // Check if we hit a pagination termination that wasn't clean
                    // (e.g., SAP throttling dropped the nextLink mid-pull)
                    if (pageData.size == 20 && !isUsingCursorFallback) {
                        // Assuming 20 is page size, if full page but no nextLink, fallback
                        isUsingCursorFallback = true
                        currentUrl = "$resourcePath?\$filter=DocEntry gt $lastDocEntry"
                    } else {
                        currentUrl = null // End of data
                    }
                }
            } finally {
                rateLimiter.releasePermit()
                sessionPool.releaseSession(session)
            }
        }

        return results
    }

    override fun post(companyDB: String, resourcePath: String, payload: Any): Map<String, Any> {
        val session = sessionPool.acquireSession(companyDB)
        rateLimiter.acquirePermit(priority = 1) // High priority for POSTs

        try {
            // Standard POST
            val headers =
                    HttpHeaders().apply {
                        add(
                                HttpHeaders.COOKIE,
                                "B1SESSION=${session.b1SessionId}; ROUTEID=${session.routeId}"
                        )
                        contentType = MediaType.APPLICATION_JSON
                    }

            // Execute HTTP POST
            return executeHttpPost(resourcePath, payload, headers)
        } finally {
            rateLimiter.releasePermit()
            sessionPool.releaseSession(session)
        }
    }

    override fun postPreferNoContent(
            companyDB: String,
            resourcePath: String,
            payload: Any
    ): Boolean {
        val session = sessionPool.acquireSession(companyDB)
        rateLimiter.acquirePermit(priority = 1)

        try {
            // V3.0 Add Prefer header
            val headers =
                    HttpHeaders().apply {
                        add("Prefer", "return-no-content")
                        add(
                                HttpHeaders.COOKIE,
                                "B1SESSION=${session.b1SessionId}; ROUTEID=${session.routeId}"
                        )
                        contentType = MediaType.APPLICATION_JSON
                    }

            val entity = HttpEntity(payload, headers)
            val fullUrl =
                    if (resourcePath.startsWith("http")) resourcePath else "$baseUrl$resourcePath"

            val response = restTemplate.exchange(fullUrl, HttpMethod.POST, entity, Void::class.java)
            return response.statusCode == HttpStatus.NO_CONTENT
        } finally {
            rateLimiter.releasePermit()
            sessionPool.releaseSession(session)
        }
    }

    override fun patch(companyDB: String, resourcePath: String, payload: Any) {
        val session = sessionPool.acquireSession(companyDB)
        rateLimiter.acquirePermit(priority = 1)

        try {
            val headers =
                    HttpHeaders().apply {
                        add(
                                HttpHeaders.COOKIE,
                                "B1SESSION=${session.b1SessionId}; ROUTEID=${session.routeId}"
                        )
                        contentType = MediaType.APPLICATION_JSON
                    }
            // Execute HTTP PATCH
            executeHttpPatch(resourcePath, payload, headers)
        } finally {
            rateLimiter.releasePermit()
            sessionPool.releaseSession(session)
        }
    }

    override fun login(companyDB: String): B1Session {
        // Mock Login
        rateLimiter.acquirePermit(priority = 1)
        try {
            return B1Session(
                    b1SessionId = "mock-session-id",
                    routeId = "mock-route-id",
                    companyDB = companyDB
            )
        } finally {
            rateLimiter.releasePermit()
        }
    }

    // --- Mocks to simulate HTTP networking ---

    private fun buildUrl(path: String, query: Map<String, String>): String {
        return if (query.isEmpty()) path
        else "$path?${query.entries.joinToString("&") { "${it.key}=${it.value}" }}"
    }

    private fun executeHttpGet(url: String, session: B1Session): Map<String, Any> {
        val headers =
                HttpHeaders().apply {
                    add(
                            HttpHeaders.COOKIE,
                            "B1SESSION=${session.b1SessionId}; ROUTEID=${session.routeId}"
                    )
                    accept = listOf(MediaType.APPLICATION_JSON)
                }
        val entity = HttpEntity<Void>(headers)
        val fullUrl = if (url.startsWith("http")) url else "$baseUrl$url"

        val response = restTemplate.exchange(fullUrl, HttpMethod.GET, entity, Map::class.java)
        @Suppress("UNCHECKED_CAST") return response.body as? Map<String, Any> ?: emptyMap()
    }

    private fun executeHttpPost(url: String, payload: Any, headers: HttpHeaders): Map<String, Any> {
        val entity = HttpEntity(payload, headers)
        val fullUrl = if (url.startsWith("http")) url else "$baseUrl$url"

        val response = restTemplate.exchange(fullUrl, HttpMethod.POST, entity, Void::class.java)

        // Return simulated location doc entry parsing since 204 has no body
        val locationHeader = response.headers.location?.toString() ?: ""
        val docEntryMatch = Regex("""\(([^)]*)\)""").find(locationHeader)

        return mapOf(
                "status" to response.statusCodeValue,
                "DocEntry" to (docEntryMatch?.groupValues?.getOrNull(1) ?: ""),
                "DocNum" to (docEntryMatch?.groupValues?.getOrNull(1) ?: "")
        )
    }

    private fun executeHttpPatch(url: String, payload: Any, headers: HttpHeaders) {
        val entity = HttpEntity(payload, headers)
        val fullUrl = if (url.startsWith("http")) url else "$baseUrl$url"
        restTemplate.exchange(fullUrl, HttpMethod.PATCH, entity, Void::class.java)
    }
}
