package com.fyorin.sapconnector.workflow.approval

import java.math.BigDecimal

/**
 * Configuration model for the Approval Workflow rules. Implements Section 12.1 of the V3.0
 * Specification.
 */
data class ApprovalRuleConfig(val company: String, val rules: List<ApprovalRule>)

data class ApprovalRule(
        val name: String,
        val conditions: ApprovalConditions,
        val action: ApprovalAction,
        val approvers: List<String>? = null,
        val approversLevel1: List<String>? = null,
        val approversLevel2: List<String>? = null,
        val timeoutHours: Int? = null,
        val timeoutAction: TimeoutAction? = null
)

data class ApprovalConditions(
        val amountGt: BigDecimal? = null,
        val amountLte: BigDecimal? = null,
        val currency: String? = null,
        val rail: String? = null
)

/** Valid action values for approval rules. */
enum class ApprovalAction {
    AUTO_APPROVE,
    SINGLE_APPROVAL,
    DUAL_APPROVAL
}

enum class TimeoutAction {
    REJECT,
    ESCALATE
}
