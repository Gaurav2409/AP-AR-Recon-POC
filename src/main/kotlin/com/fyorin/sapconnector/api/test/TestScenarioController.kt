package com.fyorin.sapconnector.api.test

import com.fyorin.sapconnector.service.payment.PaymentExecutionService
import org.springframework.context.annotation.Profile
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.*

/**
 * Dedicated Controller for executing end-to-end integration scenarios. Note: In a real production
 * deployment, this should be secured or omitted entirely via profiles (e.g., @Profile("dev",
 * "test")).
 */
@RestController
@RequestMapping("/api/test/scenarios")
@Profile("!prod") // Active in all profiles except 'prod'
class TestScenarioController(private val paymentService: PaymentExecutionService) {

    /**
     * Test Endpoint for Scenario 1: Outgoing Payments Replicates the flow of SAP emitting an
     * outgoing payment event and the connector intercepting it, building the Fyorin payload, and
     * attempting to send it.
     */
    @PostMapping("/1/outgoing-payment")
    fun testScenario1OutgoingPayment(
            @RequestBody payload: Map<String, Any>
    ): ResponseEntity<Map<String, Any>> {
        val docEntry = (payload["docEntry"] ?: 1).toString().toIntOrNull() ?: 1
        val companyDb = payload["companyDb"]?.toString() ?: "SBODemo_EU"

        // Triggers the payment service pipeline and returns the Fyorin payload
        val fyorinPayload = paymentService.executePayment(docEntry, companyDb)

        return ResponseEntity.ok(
                mapOf(
                        "message" to
                                "Scenario 1: Outgoing Payment executed successfully (Using Mocked SAP Data if SAP is offline)",
                        "fyorinPayload" to fyorinPayload
                )
        )
    }
}
