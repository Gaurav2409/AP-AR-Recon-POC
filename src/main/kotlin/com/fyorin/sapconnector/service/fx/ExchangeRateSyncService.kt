package com.fyorin.sapconnector.service.fx

import com.fyorin.sapconnector.core.company.CompanyConfig
import com.fyorin.sapconnector.core.company.CompanyRegistry
import com.fyorin.sapconnector.core.connection.B1Client
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service

/** Payload for SAP B1's legacy SBOBobService_SetCurrencyRate bridge. */
data class BobSetCurrencyRatePayload(
        val Currency: String,
        val Rate: String,
        val RateDate: String // Format: YYYYMMDD
)

/**
 * Service handling FX Rate Synchronization. Implements Flow 3 (Section 10) of the V3.0
 * Specification.
 */
@Service
class ExchangeRateSyncService(
        private val companyRegistry: CompanyRegistry,
        private val b1Client: B1Client
) {
    private val log = LoggerFactory.getLogger(ExchangeRateSyncService::class.java)

    /**
     * Executes the daily batch FX sync process.
     * @param fyorinRates Map of currency pair to rate (e.g., "EUR/USD" to 1.0842)
     */
    fun syncDailyRates(fyorinRates: Map<String, BigDecimal>) {
        log.info("Starting daily FX rate synchronization for all registered companies.")

        val targetDate = LocalDate.now().format(DateTimeFormatter.ofPattern("yyyyMMdd"))

        // Iterate through all companies configured in the connector
        companyRegistry.getAllCompanies().forEach { company ->
            log.info("Processing FX sync for company: ${company.companyId}")

            try {
                processCompanyRates(company, fyorinRates, targetDate)
            } catch (e: Exception) {
                log.error(
                        "Failed to sync FX rates for company ${company.companyId}: ${e.message}",
                        e
                )
                // Continue with next company upon failure
            }
        }
    }

    private fun processCompanyRates(
            company: CompanyConfig,
            fyorinRates: Map<String, BigDecimal>,
            targetDate: String
    ) {
        val localCurrency = company.localCurrency
        val processedCurrencies = mutableSetOf<String>()

        // Find all foreign currencies required by the mapped accounts
        company.accountMap.forEach { account ->
            val targetCurrency = account.sapAccountCurrency

            // Skip if it's the local currency or we already processed it
            if (targetCurrency == localCurrency || processedCurrencies.contains(targetCurrency)) {
                return@forEach
            }

            // Determine rate direction and value
            val sapRate = calculateSapRate(localCurrency, targetCurrency, fyorinRates)

            if (sapRate != null) {
                pushRateToSapB1(company.companyId, targetCurrency, sapRate, targetDate)
                processedCurrencies.add(targetCurrency)
            } else {
                log.warn(
                        "Could not determine FX rate for $localCurrency to $targetCurrency in company ${company.companyId}"
                )
            }
        }
    }

    /**
     * Converts Fyorin rates to SAP B1 direction ("1 local currency = X foreign currency" or
     * inverted depending on SAP DB config). For V3.0 we assume Direct rate setup: "1 local currency
     * = X foreign currency".
     */
    fun calculateSapRate(
            localCurrency: String,
            targetCurrency: String,
            fyorinRates: Map<String, BigDecimal>
    ): BigDecimal? {
        // Try direct pair first: "EUR/USD"
        val directPair = "$localCurrency/$targetCurrency"
        fyorinRates[directPair]?.let {
            return it
        }

        // Try implied inverted pair: "USD/EUR"
        val inversePair = "$targetCurrency/$localCurrency"
        fyorinRates[inversePair]?.let {
            // SAP rate for USD = 1 / 0.9224
            if (it.compareTo(BigDecimal.ZERO) == 0) return null
            return BigDecimal.ONE.divide(it, 6, RoundingMode.HALF_UP)
        }

        return null
    }

    private fun pushRateToSapB1(
            companyDb: String,
            currency: String,
            rate: BigDecimal,
            dateStr: String
    ) {
        val payload =
                BobSetCurrencyRatePayload(
                        Currency = currency,
                        Rate = rate.toPlainString(),
                        RateDate = dateStr
                )
        // Sequential POST one per pair as required by SBOBobService limitation
        try {
            log.debug("Updating rate in $companyDb -> $currency: $rate for $dateStr")
            b1Client.post(companyDb, "/SBOBobService_SetCurrencyRate", payload)
        } catch (e: Exception) {
            log.error("SBOBobService POST failed for $currency in $companyDb: ${e.message}")
        }
    }
}
