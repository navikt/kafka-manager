package no.nav.kafkamanager.adapter.outbound.kafka

import no.nav.kafkamanager.application.port.outbound.KafkaRecordReadPort
import no.nav.kafkamanager.application.query.ReadTopicQuery
import no.nav.kafkamanager.domain.KafkaRecord
import org.apache.kafka.clients.consumer.KafkaConsumer
import org.apache.kafka.common.TopicPartition
import org.springframework.stereotype.Component

@Component
class KafkaRecordReadAdapter(
    private val kafkaClientFactory: KafkaClientFactory,
) : KafkaRecordReadPort {
    override fun readTopic(query: ReadTopicQuery): List<KafkaRecord> {
        val kafkaConsumer = kafkaClientFactory.createKafkaConsumerForTopic(
            consumerGroupId = null,
            topicName = query.topicName,
        )

        kafkaConsumer.use { consumer ->
            val topicPartitions = consumer.resolveTopicPartitions(query)
            if (topicPartitions.isEmpty() || query.maxRecords == 0) {
                return emptyList()
            }

            val beginningOffsets = consumer.beginningOffsets(topicPartitions)
            val endOffsets = consumer.endOffsets(topicPartitions)
            consumer.assign(topicPartitions)

            return KafkaTopicReader(
                consumer = consumer,
                request = query,
                topicPartitions = topicPartitions,
                beginningOffsets = beginningOffsets,
                snapshotEndOffsets = endOffsets,
            ).read()
        }
    }
}

private fun KafkaConsumer<Any?, Any?>.resolveTopicPartitions(query: ReadTopicQuery) = if (query.topicAllPartitions) {
    topicPartitions(query.topicName)
} else {
    listOf(TopicPartition(query.topicName, query.topicPartition))
}
