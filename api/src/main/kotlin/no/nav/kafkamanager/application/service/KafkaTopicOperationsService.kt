package no.nav.kafkamanager.application.service

import no.nav.kafkamanager.application.ApplicationService
import no.nav.kafkamanager.application.error.KafkaAdminOperationNotSupportedException
import no.nav.kafkamanager.application.error.NegativeRecordDeletionOffsetException
import no.nav.kafkamanager.application.error.TopicConfigurationNotFoundException
import no.nav.kafkamanager.application.model.AvailableTopic
import no.nav.kafkamanager.application.policy.KafkaTopicConfiguration
import no.nav.kafkamanager.application.port.outbound.KafkaTopicOperationsPort
import no.nav.kafkamanager.domain.PartitionOffset

/**
 * Utfører oppslag av topic-offsetter og sletting av poster.
 *
 * @param kafkaTopicOperationsPort utfører topic-operasjoner mot Kafka.
 * @param kafkaTopicConfiguration inneholder konfigurasjonen av tilgjengelige Kafka-topics.
 */
@ApplicationService
class KafkaTopicOperationsService(
    private val kafkaTopicOperationsPort: KafkaTopicOperationsPort,
    private val kafkaTopicConfiguration: KafkaTopicConfiguration,
) {
    /**
     * Henter Kafka-topicene som er konfigurert i applikasjonen.
     *
     * @return tilgjengelige Kafka-topics med informasjon om støtte for sletting av poster.
     */
    fun getAvailableTopics(): List<AvailableTopic> = kafkaTopicConfiguration.topics.map { topic ->
        AvailableTopic(
            name = topic.name,
            supportsRecordDeletion = topic.supportsRecordDeletion,
        )
    }

    /**
     * Henter endeforskyvningen for én partisjon i et Kafka-topic.
     *
     * @param topicName navnet på Kafka-topicet.
     * @param partition partisjonsnummeret.
     * @return consumerens posisjon etter at den er flyttet til slutten av partisjonen.
     */
    fun getLastRecordOffset(topicName: String, partition: Int): Long =
        kafkaTopicOperationsPort.getLastRecordOffset(topicName, partition)

    /**
     * Henter endeforskyvningene for alle partisjonene i et Kafka-topic.
     *
     * @param topicName navnet på Kafka-topicet.
     * @return partisjonenes endeforskyvninger, sortert etter partisjonsnummer.
     */
    fun getLastRecordOffsets(topicName: String): List<PartitionOffset> =
        kafkaTopicOperationsPort.getLastRecordOffsets(topicName).sortedBy { it.partition }

    /**
     * Sletter poster fra en partisjon i Kafka-topicet før den angitte forskyvningen.
     *
     * @param topicName navnet på Kafka-topicet.
     * @param partition partisjonsnummeret.
     * @param beforeOffset slett alle poster før denne forskyvningen.
     * @throws NegativeRecordDeletionOffsetException hvis forskyvningen er negativ.
     * @throws TopicConfigurationNotFoundException hvis Kafka-topicet ikke er konfigurert.
     * @throws KafkaAdminOperationNotSupportedException hvis Kafka-topicet ikke ligger i Aiven.
     */
    fun deleteRecords(
        topicName: String,
        partition: Int,
        beforeOffset: Long,
    ) {
        if (beforeOffset < 0) throw NegativeRecordDeletionOffsetException()
        kafkaTopicConfiguration.validateKafkaAdminTopic(topicName)
        kafkaTopicOperationsPort.deleteRecords(topicName, partition, beforeOffset)
    }
}
