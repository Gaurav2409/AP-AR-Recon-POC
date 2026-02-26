package com.fyorin.sapconnector.event.handler

import com.fyorin.sapconnector.event.model.InternalEvent
import com.fyorin.sapconnector.event.model.SapObjectType
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Component

import com.fyorin.sapconnector.service.payment.PaymentExecutionService
import com.fyorin.sapconnector.service.sync.MasterDataSyncService

@Component
class BpSyncHandler(
    private val masterDataSyncService: MasterDataSyncService
) : EventHandler {
    private val logger = LoggerFactory.getLogger(javaClass)
    override val supportedObjectType = SapObjectType.BUSINESS_PARTNER
    
    override fun handle(event: InternalEvent) {
        logger.info("[BP Sync] Processing Business Partner: \${event.objectKey} / Action: \${event.action}")
        masterDataSyncService.syncBusinessPartner(event.objectKey, event.companyDb)
    }
}

@Component
class OutgoingPaymentHandler(
    private val paymentExecutionService: PaymentExecutionService
) : EventHandler {
    private val logger = LoggerFactory.getLogger(javaClass)
    override val supportedObjectType = SapObjectType.OUTGOING_PAYMENT
    
    override fun handle(event: InternalEvent) {
        logger.info("[Outgoing Pmt] Processing OVPM: \${event.objectKey}")
        paymentExecutionService.executePayment(event.objectKey.toInt(), event.companyDb)
    }
}

@Component
class IncomingPaymentHandler : EventHandler {
    private val logger = LoggerFactory.getLogger(javaClass)
    override val supportedObjectType = SapObjectType.INCOMING_PAYMENT
    
    override fun handle(event: InternalEvent) {
        logger.info("[Incoming Pmt] Processing ORCT: \${event.objectKey}")
        // TODO: Sync to Fyorin collection if manually created
    }
}

@Component
class ApInvoiceHandler : EventHandler {
    private val logger = LoggerFactory.getLogger(javaClass)
    override val supportedObjectType = SapObjectType.AP_INVOICE
    
    override fun handle(event: InternalEvent) {
        logger.info("[AP Invoice] Processing OPCH: \${event.objectKey}")
        // TODO: Index for future payment matching
    }
}

@Component
class ArInvoiceHandler : EventHandler {
    private val logger = LoggerFactory.getLogger(javaClass)
    override val supportedObjectType = SapObjectType.AR_INVOICE
    
    override fun handle(event: InternalEvent) {
        logger.info("[AR Invoice] Processing OINV: \${event.objectKey}")
        // TODO: Collection link creation
    }
}

@Component
class JournalEntryHandler : EventHandler {
    private val logger = LoggerFactory.getLogger(javaClass)
    override val supportedObjectType = SapObjectType.JOURNAL_ENTRY
    
    override fun handle(event: InternalEvent) {
        logger.info("[Journal Entry] Processing OJDT: \${event.objectKey}")
        // TODO: Determine processing logic if needed
    }
}
