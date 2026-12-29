package no.nav.kafkamanager.application.model

/**
 * Konfigurert Kafka-topic med avledet støtte for administrasjonsoperasjoner.
 *
 * @property name navnet på topicet.
 * @property supportsRecordDeletion om topicet støtter sletting av poster.
 */
data class AvailableTopic(
    val name: String,
    val supportsRecordDeletion: Boolean,
)
