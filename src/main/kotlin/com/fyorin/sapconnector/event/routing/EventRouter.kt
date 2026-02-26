package com.fyorin.sapconnector.event.routing

import com.fyorin.sapconnector.event.dedup.DedupEngine
import com.fyorin.sapconnector.event.handler.EventHandler
import com.fyorin.sapconnector.event.model.InternalEvent
import com.fyorin.sapconnector.event.model.SapObjectType
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service

@Service
class EventRouter(
    private val dedupEngine: DedupEngine,
    handlers: List<EventHandler>
) {
    private val logger = LoggerFactory.getLogger(javaClass)
    private val handlerMap: Map<SapObjectType, EventHandler> = handlers.associateBy { it.supportedObjectType }

    /**
     * Entry point for all events (from Webhook, SP poller, or SL poller)
     */
    fun routeEvent(event: InternalEvent) {
        logger.debug("Received event: {}", event)

        if (event.objectType == SapObjectType.UNKNOWN) {
            logger.warn("Dropping event with UNKNOWN object type. Key: \${event.objectKey}")
            return
        }

        // 1. Deduplication Check
        if (!dedupEngine.attemptToProcess(event)) {
            logger.debug("Dropped duplicate or in-progress event: \${event.dedupKey}")
            return
        }

        // 2. Find Handler
        val handler = handlerMap[event.objectType]
        if (handler == null) {
            logger.warn("No handler found for object type \${event.objectType}. Marking failed.")
            dedupEngine.markFailed(event)
            return
        }

        // 3. Execution
        try {
            logger.info("Routing event [\${event.dedupKey}] to \${handler.javaClass.simpleName}")
            handler.handle(event)
            dedupEngine.markProcessed(event)
        } catch (e: Exception) {
            logger.error("Error processing event [\${event.dedupKey}]: \${e.message}", e)
            dedupEngine.markFailed(event)
            // DLQ logic can be added here
        }
    }
}
