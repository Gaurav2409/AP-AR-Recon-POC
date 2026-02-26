package com.fyorin.sapconnector.event.capture

import com.fyorin.sapconnector.event.model.B1IfEventPayload
import com.fyorin.sapconnector.event.model.EventAction
import com.fyorin.sapconnector.event.model.EventSource
import com.fyorin.sapconnector.event.model.InternalEvent
import com.fyorin.sapconnector.event.model.SapObjectType
import com.fyorin.sapconnector.event.routing.EventRouter
import org.slf4j.LoggerFactory
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController
import java.time.Instant

@RestController
@RequestMapping("/events/b1if")
class B1ifWebhookReceiver(
    private val eventRouter: EventRouter
) {
    private val logger = LoggerFactory.getLogger(javaClass)

    @PostMapping
    fun receiveEvent(@RequestBody payload: B1IfEventPayload): ResponseEntity<String> {
        logger.debug("Received B1if webhook event: {}", payload)

        val action = when (payload.action) {
            "A" -> EventAction.ADD
            "U" -> EventAction.UPDATE
            "D" -> EventAction.DELETE
            else -> {
                logger.warn("Unknown action \${payload.action} in B1if event")
                EventAction.UPDATE // default
            }
        }

        val internalEvent = InternalEvent(
            eventId = null,
            objectType = SapObjectType.fromCode(payload.objectType),
            objectKey = payload.objectKey,
            action = action,
            companyDb = payload.companyDB,
            timestamp = Instant.parse(payload.timestamp), // Assumes ISO-8601 formatting from B1if
            source = EventSource.B1IF
        )

        // Asynchronous processing or synchronous handover depending on Spring setup
        // For SAP B1 connector, acknowledging webhook fast is preferred
        eventRouter.routeEvent(internalEvent)

        return ResponseEntity.accepted().body("Event Accepted")
    }
}
