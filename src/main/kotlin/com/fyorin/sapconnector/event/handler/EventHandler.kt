package com.fyorin.sapconnector.event.handler

import com.fyorin.sapconnector.event.model.InternalEvent
import com.fyorin.sapconnector.event.model.SapObjectType

interface EventHandler {
    val supportedObjectType: SapObjectType
    
    fun handle(event: InternalEvent)
}
