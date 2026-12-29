package no.nav.kafkamanager.domain

/**
 * Endeforskyvning for én partisjon i et Kafka-topic.
 *
 * @property partition partisjonsnummeret offseten gjelder for.
 * @property offset offseten etter siste post i partisjonen.
 */
data class PartitionOffset(
    val partition: Int,
    val offset: Long,
)
