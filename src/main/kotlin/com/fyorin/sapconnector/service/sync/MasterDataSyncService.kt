package com.fyorin.sapconnector.service.sync

import com.fyorin.sapconnector.core.connection.B1Client
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service

interface MasterDataSyncService {
    /** Synchronizes SAP B1 Master Data (Vendors/Customers) to Fyorin. */
    fun syncBusinessPartner(cardCode: String, companyDb: String)

    /** Synchronizes SAP House Banks / GL to Fyorin setup schemas. */
    fun syncChartOfAccount(acctCode: String, companyDb: String)

    /** Fetches current FX Rates from Fyorin and updates SAP B1 Legacy BobSystem. */
    fun syncFxRates(companyDb: String)
}

@Service
class MasterDataSyncServiceImpl(private val b1Client: B1Client) : MasterDataSyncService {
    private val logger = LoggerFactory.getLogger(javaClass)

    override fun syncBusinessPartner(cardCode: String, companyDb: String) {
        logger.info("Syncing Business Partner: $cardCode logic for DB: $companyDb")

        // 1. Fetch Business Partner from SAP using B1Client
        val b1Partners =
                b1Client.getPaginated(
                        companyDb,
                        "BusinessPartners",
                        mapOf("\$filter" to "CardCode eq '$cardCode'")
                )
        val partner = b1Partners.firstOrNull()

        if (partner != null) {
            // 2. Map to Fyorin Beneficiary format
            val beneficiaryMap = mapOf("name" to partner["CardName"], "type" to partner["CardType"])

            // 3. Push to Fyorin Beneficiary API (Mocked call)
            logger.info("Pushing to Fyorin Beneficiary API: \$beneficiaryMap")

            // 4. Store Fyorin ID back in SAP B1
            b1Client.patch(
                    companyDb,
                    "BusinessPartners('$cardCode')",
                    mapOf("U_FyorinBeneficiaryId" to "BEN-12345")
            )
        } else {
            logger.warn("Business Partner \$cardCode not found in SAP")
        }
    }

    override fun syncChartOfAccount(acctCode: String, companyDb: String) {
        logger.info("Syncing Chart of Account: $acctCode")

        // 1. Fetch CoA from SAP using B1Client
        val accounts =
                b1Client.getPaginated(
                        companyDb,
                        "ChartOfAccounts",
                        mapOf("\$filter" to "Code eq '$acctCode'")
                )
        val account = accounts.firstOrNull()

        if (account != null) {
            // 2. Establish GL to Multi-Currency mapping sync
            val currency = account["ActCurr"] ?: "Local"
            logger.info(
                    "Syncing Multi-Currency mapping for account $acctCode with currency $currency"
            )

            // 3. Register GL account to Fyorin
            logger.info("Pushing GL \$acctCode to Fyorin Platform.")
        }
    }

    override fun syncFxRates(companyDb: String) {
        logger.info("Syncing FX Rates from Fyorin to SAP B1")

        // 1. Fetch pairs from Fyorin API (Mocked response)
        val fxRates = mapOf("EUR" to 1.1, "GBP" to 1.25)

        // 2. Iterate over pairs and invoke SAP SBOBobService_SetCurrencyRate
        for ((currency, rate) in fxRates) {
            val payload = mapOf("Currency" to currency, "RateDate" to "2026-02-27", "Rate" to rate)
            logger.info("Setting exchange rate for \$currency to \$rate in DB: \$companyDb")
            try {
                b1Client.post(companyDb, "SBOBobService_SetCurrencyRate", payload)
            } catch (ex: Exception) {
                logger.error("Failed to set currency rate for \$currency: \${ex.message}")
            }
        }
    }
}
