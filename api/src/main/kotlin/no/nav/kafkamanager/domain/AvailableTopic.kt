package no.nav.kafkamanager.domain

data class AvailableTopic(
    val name: String,
    val supportsRecordDeletion: Boolean,
)
