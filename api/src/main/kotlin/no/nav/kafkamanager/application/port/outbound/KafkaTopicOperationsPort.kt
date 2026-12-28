package no.nav.kafkamanager.application.port.outbound

import no.nav.kafkamanager.application.model.PartitionOffset

interface KafkaTopicOperationsPort {
    fun getLastRecordOffset(
        topicName: String,
        partition: Int,
    ): Long

    fun getLastRecordOffsets(topicName: String): List<PartitionOffset>

    fun deleteRecords(
        topicName: String,
        partition: Int,
        beforeOffset: Long,
    )
}
