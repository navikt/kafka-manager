package no.nav.kafkamanager.adapter.outbound.kafka

import no.nav.kafkamanager.application.error.KafkaRecordDeletionException
import no.nav.kafkamanager.application.port.outbound.KafkaTopicOperationsPort
import no.nav.kafkamanager.domain.PartitionOffset
import org.apache.kafka.clients.admin.RecordsToDelete
import org.apache.kafka.common.TopicPartition
import org.springframework.stereotype.Component

@Component
class KafkaTopicOperationsAdapter(
    private val kafkaClientFactory: KafkaClientFactory,
) : KafkaTopicOperationsPort {
    override fun getLastRecordOffsets(topicName: String): List<PartitionOffset> {
        val kafkaConsumer = kafkaClientFactory.createKafkaConsumerForTopic(
            consumerGroupId = null,
            topicName = topicName,
        )

        kafkaConsumer.use { consumer ->
            val topicPartitions = consumer.topicPartitions(topicName)

            if (topicPartitions.isEmpty()) return emptyList()

            return consumer
                .endOffsets(topicPartitions)
                .map { [topicPartition, offset] ->
                    PartitionOffset(
                        partition = topicPartition.partition(),
                        offset = offset,
                    )
                }
        }
    }

    override fun deleteRecords(topicName: String, partition: Int, beforeOffset: Long) {
        val adminClient = kafkaClientFactory.createKafkaAdminClientForTopic(topicName)
        val topicPartition = TopicPartition(topicName, partition)
        val recordsToDelete = mapOf(topicPartition to RecordsToDelete.beforeOffset(beforeOffset))

        adminClient.use { admin ->
            try {
                val result = admin.deleteRecords(recordsToDelete)
                result.all().get()
            } catch (exception: Exception) {
                throw KafkaRecordDeletionException(exception)
            }
        }
    }
}
