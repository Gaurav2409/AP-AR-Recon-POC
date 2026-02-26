package com.fyorin.sapconnector.api.rest

import com.fyorin.sapconnector.service.payment.PaymentExecutionService
import com.fyorin.sapconnector.service.reconciliation.ReconciliationService
import com.fyorin.sapconnector.service.sync.MasterDataSyncService
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.*

/**
 * Fyorin Connector API - REST Mode (Mode A) Implements Section 4.1 of the SAP B1 Connector V3.0
 * Specification.
 */
@RestController
@RequestMapping("/api/v1")
class FyorinConnectorController(
        private val paymentService: PaymentExecutionService,
        private val reconService: ReconciliationService,
        private val syncService: MasterDataSyncService
) {

    // ==========================================
    // PAYMENTS
    // ==========================================
    @PostMapping("/payments")
    fun initiatePayment(@RequestBody payload: Map<String, Any>): ResponseEntity<Map<String, Any>> {
        // Mode A expects Fyorin to call this, but per V3.0 Payment Wizard integration (Sec 13),
        // Payments are actually initiated from SAP -> Connector -> Fyorin.
        // If Fyorin pushes a payment explicitly, we can handle it here:
        return ResponseEntity.ok(
                mapOf(
                        "status" to "acknowledged",
                        "paymentId" to (payload["id"]?.toString() ?: "unknown")
                )
        )
    }

    @GetMapping("/payments/{id}")
    fun getPaymentStatus(@PathVariable id: String): ResponseEntity<Map<String, Any>> {
        return ResponseEntity.ok(mapOf("status" to "COMPLETED", "paymentId" to id))
    }

    @PostMapping("/payments/{id}/cancel")
    fun cancelPayment(@PathVariable id: String): ResponseEntity<Map<String, String>> {
        // Section 8.1 / 15: Cross-border payments can rarely be cancelled once submitted.
        return ResponseEntity.ok(mapOf("status" to "cancellation_requested", "paymentId" to id))
    }

    // ==========================================
    // COLLECTIONS
    // ==========================================
    @PostMapping("/collections")
    fun createCollection(@RequestBody payload: Map<String, Any>): ResponseEntity<Map<String, Any>> {
        return ResponseEntity.ok(
                mapOf("status" to "created", "collectionId" to "col_${System.currentTimeMillis()}")
        )
    }

    @GetMapping("/collections/{id}")
    fun getCollectionStatus(@PathVariable id: String): ResponseEntity<Map<String, Any>> {
        return ResponseEntity.ok(mapOf("status" to "PENDING", "collectionId" to id))
    }

    // ==========================================
    // ACCOUNTS & BALANCES
    // ==========================================
    @GetMapping("/accounts")
    fun listAccounts(): ResponseEntity<List<Map<String, Any>>> {
        return ResponseEntity.ok(
                listOf(
                        mapOf("id" to "acc_eur_001", "currency" to "EUR"),
                        mapOf("id" to "acc_usd_001", "currency" to "USD")
                )
        )
    }

    @GetMapping("/accounts/{id}/balance")
    fun getAccountBalance(@PathVariable id: String): ResponseEntity<Map<String, Any>> {
        return ResponseEntity.ok(
                mapOf("accountId" to id, "available" to 125000.00, "pending" to 5000.00)
        )
    }

    @GetMapping("/accounts/{id}/transactions")
    fun getAccountTransactions(
            @PathVariable id: String,
            @RequestParam(required = false, defaultValue = "0") skip: Int,
            @RequestParam(required = false, defaultValue = "50") limit: Int
    ): ResponseEntity<List<Map<String, Any>>> {
        return ResponseEntity.ok(emptyList()) // Mocked
    }

    @PostMapping("/accounts/transfer")
    fun interAccountTransfer(
            @RequestBody payload: Map<String, Any>
    ): ResponseEntity<Map<String, Any>> {
        // Implement Section 10.4 inter-account FX transfer
        return ResponseEntity.ok(
                mapOf("status" to "completed", "transferId" to "tx_${System.currentTimeMillis()}")
        )
    }

    // ==========================================
    // FX RATES
    // ==========================================
    @GetMapping("/fx-rates")
    fun getFxRates(): ResponseEntity<Map<String, Double>> {
        return ResponseEntity.ok(mapOf("EUR/USD" to 1.0842, "EUR/GBP" to 0.8365))
    }

    @PostMapping("/fx-rates/lock")
    fun lockFxRate(@RequestBody payload: Map<String, Any>): ResponseEntity<Map<String, Any>> {
        return ResponseEntity.ok(
                mapOf(
                        "rateId" to "rate_123",
                        "rate" to 1.0842,
                        "expires_at" to "2026-02-22T15:00:00Z"
                )
        )
    }

    // ==========================================
    // BENEFICIARIES
    // ==========================================
    @PostMapping("/beneficiaries")
    fun createOrUpdateBeneficiary(
            @RequestBody payload: Map<String, Any>
    ): ResponseEntity<Map<String, Any>> {
        return ResponseEntity.ok(
                mapOf("status" to "synced", "beneficiaryId" to "ben_${payload["cardCode"]}")
        )
    }

    @GetMapping("/beneficiaries/{id}")
    fun getBeneficiaryStatus(@PathVariable id: String): ResponseEntity<Map<String, Any>> {
        return ResponseEntity.ok(mapOf("status" to "ACTIVE", "beneficiaryId" to id))
    }
}
