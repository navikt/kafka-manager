package no.nav.kafkamanager.application.port.outbound

import no.nav.kafkamanager.domain.ConsumerOffset

interface ConsumerGroupPort {
    fun getConsumerGroupsByTopic(): Map<String, List<String>>

    fun getConsumerOffsets(
        groupId: String,
        topicName: String,
    ): List<ConsumerOffset>

    fun setConsumerOffset(
        groupId: String,
        topicName: String,
        partition: Int,
        offset: Long,
    )
}
