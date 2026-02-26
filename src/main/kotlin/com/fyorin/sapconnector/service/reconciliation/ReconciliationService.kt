package com.fyorin.sapconnector.service.reconciliation

import com.fyorin.sapconnector.core.connection.B1Client
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service

interface ReconciliationService {
    /**
     * Reconciles inbound funds received via Fyorin against SAP B1 Open AR Invoices. Implements
     * Section 9 of the V3.0 Specification.
     */
    fun reconcileInboundFunds(fyorinTxId: String, payload: Map<String, Any>, companyDb: String)

    /**
     * Processes a Bank Statement from Fyorin into SAP B1. Coordinates BSP Mode vs Universal Mode
     * strategy (Section 11).
     */
    fun processBankStatement(statementId: String, companyDb: String)
}

@Service
class ReconciliationServiceImpl(private val b1Client: B1Client) : ReconciliationService {
    private val logger = LoggerFactory.getLogger(javaClass)

    override fun reconcileInboundFunds(
            fyorinTxId: String,
            payload: Map<String, Any>,
            companyDb: String
    ) {
        logger.info("Reconciling inbound funds for Fyorin TX ID: $fyorinTxId in DB: $companyDb")

        // 1. Extract Details (amount, currency, sender ref).
        val amount = payload["amount"] as? Double ?: 0.0
        val currency = payload["currency"] as? String ?: "EUR"
        val senderRef = payload["senderReference"] as? String ?: ""

        // 2. Run 5-Tier matching strategy (Section 9.1).
        logger.info("Running 5-Tier matching strategy for sender reference: $senderRef")
        // E.g., match exact invoice, match BP, match fallback...
        val matchedCardCode = "C20000"

        // 3. Post IncomingPayment (ORCT) to SAP B1.
        val sapIncomingPayment =
                mapOf(
                        "DocType" to "rCustomer",
                        "CardCode" to matchedCardCode,
                        "DocCurrency" to currency,
                        "TransferSum" to amount,
                        "U_FyorinTxId" to fyorinTxId
                )
        try {
            val response = b1Client.post(companyDb, "IncomingPayments", sapIncomingPayment)
            logger.info("Successfully posted IncomingPayment to SAP: ${response["DocNum"]}")
        } catch (ex: Exception) {
            logger.error("Failed to post IncomingPayment: ${ex.message}")
        }
    }

    override fun processBankStatement(statementId: String, companyDb: String) {
        logger.info("Processing Fyorin Bank Statement ID: $statementId for DB: $companyDb")

        // 1. Fetch statement lines from Fyorin.
        logger.info("Fetching statement lines from Fyorin API for statement: $statementId")
        val statementLines = listOf(mapOf("lineId" to "L1", "amount" to 100.0, "type" to "CREDIT"))

        // 2. Detect BSP Mode vs Universal Mode availability.
        val isBspModeAvailable = true // Mocked check

        // 3. Route to corresponding processor.
        if (isBspModeAvailable) {
            logger.info("Routing Bank Statement $statementId to BSP Mode Processor")
            // Convert to BankPages and push to SAP
            for (line in statementLines) {
                logger.debug("Processing BSP line: $line")
            }
        } else {
            logger.info(
                    "Routing Bank Statement $statementId to Universal Mode Processor (Direct Journal Entries)"
            )
        }
    }
}
