package com.fyorin.sapconnector.workflow.approval

import com.fyorin.sapconnector.model.OutgoingPayment
import java.util.UUID
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service

/** Service orchestrating the actual approval workflows based on engine evaluation. */
@Service
class ApprovalWorkflowService(private val ruleEngine: ApprovalRuleEngine) {
    private val log = LoggerFactory.getLogger(ApprovalWorkflowService::class.java)

    /** Entry point for a new payment to be evaluated. */
    fun processPaymentApproval(payment: OutgoingPayment, rules: List<ApprovalRule>) {
        val matchedRule = ruleEngine.evaluate(payment, rules)

        log.info("Payment ${payment.idempotencyKey} matched approval rule: ${matchedRule.name}")

        when (matchedRule.action) {
            ApprovalAction.AUTO_APPROVE -> {
                log.info("Auto-approving payment ${payment.idempotencyKey}")
                submitToFyorin(payment)
            }
            ApprovalAction.SINGLE_APPROVAL -> {
                initiateSingleApproval(payment, matchedRule)
            }
            ApprovalAction.DUAL_APPROVAL -> {
                initiateDualApproval(payment, matchedRule)
            }
        }
    }

    private fun initiateSingleApproval(payment: OutgoingPayment, rule: ApprovalRule) {
        val token = UUID.randomUUID().toString()
        val approvers = rule.approvers ?: emptyList()

        log.info(
                "Initiating single approval for ${payment.idempotencyKey}. Token: $token, Approvers: $approvers"
        )

        // TODO: Send notification (email + optional Slack/Teams webhook)
        // Includes: vendor name, amount, currency, invoice refs, rail, external links
        // Approval link: https://connector:8443/approve/{token}
        // Reject link: https://connector:8443/reject/{token}

        // In a real implementation, we'd persist the token mapping to the payment in the DB here
    }

    private fun initiateDualApproval(payment: OutgoingPayment, rule: ApprovalRule) {
        val token = UUID.randomUUID().toString()
        val approversL1 = rule.approversLevel1 ?: emptyList()
        val approversL2 = rule.approversLevel2 ?: emptyList()

        log.info(
                "Initiating dual approval for ${payment.idempotencyKey}. Token: $token, L1: $approversL1, L2: $approversL2"
        )
        // Level 1 approval flow initiated first. Then Level 2.
    }

    private fun submitToFyorin(payment: OutgoingPayment) {
        // Here we would hand off to the Fyorin Payment Execution Service
        // e.g., paymentExecutionService.execute(payment)
        log.info("Handoff to Fyorin submission for payment ${payment.idempotencyKey}")
    }

    /** Simulated HTTP callback endpoint handler for when an approver clicks the link. */
    fun handleApprovalCallback(token: String, action: String) {
        // 1. Lookup payment by token
        // 2. If action == "approve" -> update state, proceed to next level or submit
        // 3. If action == "reject" -> update state, update OVPM UDF (U_FyorinStatus = "REJECTED")
        log.info("Received approval callback for token $token, action: $action")
    }
}
