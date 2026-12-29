package no.nav.kafkamanager.application.service

import no.nav.kafkamanager.application.ApplicationService
import no.nav.kafkamanager.application.error.NegativeConsumerOffsetException
import no.nav.kafkamanager.application.policy.KafkaTopicConfiguration
import no.nav.kafkamanager.application.port.outbound.ConsumerGroupPort
import no.nav.kafkamanager.domain.ConsumerOffset

/**
 * Leser consumer-grupper og håndterer consumer-gruppenes committed offsets for Kafka-topics.
 *
 * @param kafkaTopicConfiguration validerer topic-oppslag for adminoperasjoner.
 * @param consumerGroupPort henter og oppdaterer consumer-gruppedata i Kafka.
 */
@ApplicationService
class KafkaConsumerGroupService(
    private val kafkaTopicConfiguration: KafkaTopicConfiguration,
    private val consumerGroupPort: ConsumerGroupPort,
) {
    /**
     * Henter sorterte ID-er for consumer-grupper som har committed offsets for Kafka-topicet.
     *
     * Grupper slettet under oppslaget utelates. Andre feil ved henting av committed offsets propageres.
     *
     * @param topicName navnet på Kafka-topicet som skal undersøkes.
     * @return sorterte ID-er for consumer-gruppene som har committed offsets for Kafka-topicet.
     */
    fun getConsumerGroups(topicName: String): List<String> {
        kafkaTopicConfiguration.validateKafkaAdminTopic(topicName)
        return consumerGroupPort
            .getConsumerGroupsByTopic()[topicName]
            .orEmpty()
    }

    /**
     * Henter consumer-gruppens committed offsets for alle partisjonene i Kafka-topicet.
     *
     * @param groupId ID-en til consumer-gruppen.
     * @param topicName navnet på Kafka-topicet.
     * @return committed offsets for partisjoner som har en lagret offset.
     */
    fun getConsumerOffsets(
        groupId: String,
        topicName: String,
    ): List<ConsumerOffset> = consumerGroupPort.getConsumerOffsets(
        groupId = groupId,
        topicName = topicName,
    )

    /**
     * Setter og committer offsetten for én partisjon i den angitte consumer-gruppen.
     *
     * @param groupId ID-en til consumer-gruppen.
     * @param topicName navnet på Kafka-topicet.
     * @param partition partisjonsnummeret.
     * @param offset den nye offsetten.
     * @throws NegativeConsumerOffsetException hvis offsetten er negativ.
     */
    fun setConsumerOffset(
        groupId: String,
        topicName: String,
        partition: Int,
        offset: Long,
    ) {
        if (offset < 0) throw NegativeConsumerOffsetException()
        consumerGroupPort.setConsumerOffset(
            groupId = groupId,
            topicName = topicName,
            partition = partition,
            offset = offset,
        )
    }
}
