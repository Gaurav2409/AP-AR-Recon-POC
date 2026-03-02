package com.fyorin.sapconnector.transform

import com.fyorin.sapconnector.model.BankStatementLine
import java.math.BigDecimal
import java.time.LocalDate
import java.time.format.DateTimeParseException
import org.springframework.stereotype.Component

/** Represents a normalized line item from a Fyorin Bank Statement (e.g. SFTP camt.053). */
data class FyorinStatementLinePayload(
        val date: String,
        val amount: BigDecimal,
        val currency: String,
        val counterparty: String?,
        val reference: String?,
        val balance: BigDecimal?
)

/**
 * Transforms Fyorin Statement payloads to SAP B1 Bank Statement Line models. Implements Section 5.4
 * of the V3.0 Specification.
 */
@Component
class BankStatementTransformer {

    fun transformToSapModel(payload: FyorinStatementLinePayload): BankStatementLine {
        val date =
                try {
                    LocalDate.parse(payload.date)
                } catch (e: DateTimeParseException) {
                    throw TransformationException(
                            "Invalid date format in bank statement line: ${payload.date}",
                            e
                    )
                }

        return BankStatementLine(
                date = date,
                amount = payload.amount,
                currency = payload.currency,
                counterpartyName = payload.counterparty,
                reference = payload.reference,
                closingBalance = payload.balance
        )
    }

    fun transformBatch(payloads: List<FyorinStatementLinePayload>): List<BankStatementLine> {
        return payloads.map { transformToSapModel(it) }
    }
}
