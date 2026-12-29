package no.nav.kafkamanager.adapter.outbound.kafka

import no.nav.kafkamanager.application.port.outbound.KafkaRecordReadPort
import no.nav.kafkamanager.application.query.ReadTopicQuery
import no.nav.kafkamanager.domain.KafkaRecord
import org.apache.kafka.clients.consumer.KafkaConsumer
import org.apache.kafka.common.TopicPartition
import org.springframework.stereotype.Component
import kotlin.time.Duration.Companion.seconds

@Component
class KafkaRecordReadAdapter(
    private val kafkaClientFactory: KafkaClientFactory,
) : KafkaRecordReadPort {
    override fun readTopic(query: ReadTopicQuery): List<KafkaRecord> {
        val deadline = ReadDeadline(30.seconds)
        val kafkaConsumer = kafkaClientFactory.createKafkaConsumerForTopic(
            consumerGroupId = null,
            topicName = query.topicName,
        )

        kafkaConsumer.use { consumer ->
            val topicPartitions = consumer.resolveTopicPartitions(
                query = query,
                deadline = deadline,
            )
            if (topicPartitions.isEmpty() || query.maxRecords == 0) {
                return emptyList()
            }

            val beginningOffsets = deadline.withRemaining { consumer.beginningOffsets(topicPartitions, it) }
            val endOffsets = deadline.withRemaining { consumer.endOffsets(topicPartitions, it) }
            consumer.assign(topicPartitions)

            return KafkaTopicReader(
                consumer = consumer,
                request = query,
                topicPartitions = topicPartitions,
                beginningOffsets = beginningOffsets,
                snapshotEndOffsets = endOffsets,
                deadline = deadline,
            ).read()
        }
    }
}

private fun KafkaConsumer<Any?, Any?>.resolveTopicPartitions(
    query: ReadTopicQuery,
    deadline: ReadDeadline,
) = if (query.topicAllPartitions) {
    deadline.withRemaining {
        topicPartitions(
            topicName = query.topicName,
            timeout = it,
        )
    }
} else {
    listOf(
        TopicPartition(
            query.topicName,
            query.topicPartition,
        ),
    )
}
