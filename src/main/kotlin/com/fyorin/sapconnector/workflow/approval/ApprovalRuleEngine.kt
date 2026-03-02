package com.fyorin.sapconnector.workflow.approval

import com.fyorin.sapconnector.model.OutgoingPayment
import org.springframework.stereotype.Component

/**
 * Evaluates OutgoingPayments against configured ApprovalRules. Implements Section 12.2 of the V3.0
 * Specification.
 */
@Component
class ApprovalRuleEngine {

    /**
     * Evaluates a payment against a list of rules and returns the first matching rule. If no rule
     * matches, defaults to SINGLE_APPROVAL as a safe fallback.
     */
    fun evaluate(payment: OutgoingPayment, rules: List<ApprovalRule>): ApprovalRule {
        for (rule in rules) {
            if (matches(payment, rule.conditions)) {
                return rule
            }
        }

        // Defensive fallback: If no rule matches, require single approval
        return ApprovalRule(
                name = "Default Fallback Rule",
                conditions = ApprovalConditions(),
                action = ApprovalAction.SINGLE_APPROVAL,
                approvers = emptyList() // Needs to be handled by service
        )
    }

    private fun matches(payment: OutgoingPayment, conditions: ApprovalConditions): Boolean {
        if (conditions.amountGt != null && payment.amount <= conditions.amountGt) {
            return false
        }
        if (conditions.amountLte != null && payment.amount > conditions.amountLte) {
            return false
        }
        if (conditions.currency != null &&
                        !payment.currency.equals(conditions.currency, ignoreCase = true)
        ) {
            return false
        }
        if (conditions.rail != null &&
                        !payment.fyorinPaymentRail.equals(conditions.rail, ignoreCase = true)
        ) {
            return false
        }
        return true
    }
}
