package com.fyorin.sapconnector.model

/**
 * Data classes matching SAP B1 Service Layer's `UserFieldsMD` Object.
 * Used by the Connector Setup Wizard to automatically provision UDFs.
 * Implements Section 5.5.1 of the V3.0 Specification.
 */
data class UserFieldDefinition(
    val Name: String,
    val Type: String,               // e.g., "db_Alpha", "db_Float", "db_Date"
    val SubType: String? = null,    // e.g., "st_Price", "st_Time"
    val Size: Int? = null,
    val Description: String,
    val TableName: String,          // e.g., "OVPM", "ORCT", "OACT", "OCRD"
    val EditSize: Int? = null,
    val ValidValuesMD: List<ValidValue>? = null
)

/**
 * Data class matching SAP B1 Service Layer's `UserTablesMD` Object.
 * Used for provisioning UDTs like the Event Queue.
 */
data class UserTableDefinition(
    val TableName: String,
    val TableDescription: String,
    val TableType: String           // e.g., "bott_NoObject"
)

data class ValidValue(
    val Value: String,
    val Description: String
)

/**
 * Standardized Fyorin Enums that map to ValidValuesMD
 */
enum class FyorinStatus(val desc: String) {
    PENDING("Payment created, not yet submitted"),
    SUBMITTED("Submitted to Fyorin"),
    COMPLETED("Funds delivered"),
    FAILED("Payment failed"),
    RETURNED("Funds returned"),
    REJECTED("Rejected by approval or compliance"),
    CANCELLED("Cancelled before submission")
}

enum class FyorinRail(val desc: String) {
    SWIFT("SWIFT gpi international wire"),
    SEPA_SCT("SEPA Credit Transfer"),
    SEPA_INST("SEPA Instant Credit Transfer"),
    ACH("US ACH transfer"),
    FPS("UK Faster Payments"),
    LOCAL("Local domestic rail"),
    STABLECOIN("Stablecoin rail (where permitted)")
}
