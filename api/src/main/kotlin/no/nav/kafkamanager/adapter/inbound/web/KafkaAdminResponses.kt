package no.nav.kafkamanager.adapter.inbound.web

import no.nav.kafkamanager.application.model.PartitionOffset
import no.nav.kafkamanager.domain.ConsumerOffset
import no.nav.kafkamanager.domain.AvailableTopic
import no.nav.kafkamanager.domain.KafkaRecord
import no.nav.kafkamanager.domain.KafkaRecordHeader

/**
 * Konfigurert Kafka-topic og støtte for sletting av poster.
 *
 * @property name navnet på Kafka-topicet.
 * @property supportsRecordDeletion om sletting av poster støttes.
 */
data class AvailableTopicResponse(
    val name: String,
    val supportsRecordDeletion: Boolean,
) {
    constructor(topic: AvailableTopic) : this(
        name = topic.name,
        supportsRecordDeletion = topic.supportsRecordDeletion,
    )
}

/**
 * Kafka-post i HTTP-responsen.
 *
 * @property partition partisjonen posten tilhører.
 * @property key postens nøkkel.
 * @property value postens verdi.
 * @property headers postens headers.
 * @property timestamp tidspunktet posten ble skrevet.
 * @property offset postens offset.
 */
data class KafkaRecordResponse(
    val partition: Int,
    val key: String?,
    val value: String?,
    val headers: List<KafkaRecordHeaderResponse>,
    val timestamp: Long,
    val offset: Long,
) {
    constructor(record: KafkaRecord) : this(
        partition = record.partition,
        key = record.key,
        value = record.value,
        headers = record.headers.map(::KafkaRecordHeaderResponse),
        timestamp = record.timestamp,
        offset = record.offset,
    )
}

/**
 * Header i en Kafka-posts HTTP-respons.
 *
 * @property name headerens navn.
 * @property value headerens verdi.
 */
data class KafkaRecordHeaderResponse(
    val name: String,
    val value: String?,
) {
    constructor(header: KafkaRecordHeader) : this(
        name = header.name,
        value = header.value,
    )
}

/**
 * Svar med endeforskyvningen for én partisjon.
 *
 * @property latestRecordOffset siste tilgjengelige forskyvning.
 */
data class GetLastRecordOffsetResponse(
    val latestRecordOffset: Long,
)

/**
 * Kafka-topic, partisjon og forskyvning i en offsetrespons.
 *
 * @property topicName navnet på Kafka-topicet.
 * @property topicPartition partisjonsnummeret.
 * @property offset forskyvningen.
 */
data class TopicWithOffset(
    val topicName: String,
    val topicPartition: Int,
    val offset: Long,
) {
    constructor(topicName: String, partitionOffset: PartitionOffset) : this(
        topicName = topicName,
        topicPartition = partitionOffset.partition,
        offset = partitionOffset.offset,
    )

    constructor(topicName: String, consumerOffset: ConsumerOffset) : this(
        topicName = topicName,
        topicPartition = consumerOffset.partition,
        offset = consumerOffset.offset,
    )
}
