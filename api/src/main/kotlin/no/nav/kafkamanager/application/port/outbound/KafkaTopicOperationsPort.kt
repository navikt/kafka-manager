package no.nav.kafkamanager.application.port.outbound

import no.nav.kafkamanager.domain.PartitionOffset

interface KafkaTopicOperationsPort {
    fun getLastRecordOffsets(topicName: String): List<PartitionOffset>

    fun deleteRecords(
        topicName: String,
        partition: Int,
        beforeOffset: Long,
    )
}
