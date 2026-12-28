package no.nav.kafkamanager.application.model

data class PartitionOffset(
    val partition: Int,
    val offset: Long,
)
