package com.fyorin.sapconnector.transform

/** Thrown when data validation fails during transformation between SAP B1 and Fyorin models. */
class TransformationException(message: String, cause: Throwable? = null) :
        RuntimeException(message, cause)
