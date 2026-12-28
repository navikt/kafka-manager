package no.nav.kafkamanager.domain

data class ConsumerOffset(
    val partition: Int,
    val offset: Long,
)
