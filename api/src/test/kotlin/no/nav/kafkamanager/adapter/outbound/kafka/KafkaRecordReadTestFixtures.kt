package no.nav.kafkamanager.adapter.outbound.kafka

import io.mockk.every
import io.mockk.mockk
import java.time.Duration
import org.apache.kafka.clients.consumer.ConsumerRecords
import org.apache.kafka.clients.consumer.KafkaConsumer
import org.apache.kafka.common.PartitionInfo
import org.apache.kafka.common.TopicPartition

internal fun factoryFor(consumer: KafkaConsumer<Any?, Any?>) = mockk<KafkaClientFactory> {
    every {
        createKafkaConsumerForTopic(
            consumerGroupId = null,
            topicName = "events",
        )
    } returns consumer
}

    internal fun consumerWithOffsets(vararg partitions: TopicPartition, endOffset: Long = 1L, beginningOffset: Long = 0L) =
        consumerWithOffsets(partitions.associateWith { endOffset }, beginningOffset)

    internal fun consumerWithOffsets(endOffsets: Map<TopicPartition, Long>, beginningOffset: Long = 0L) =
        mockk<KafkaConsumer<Any?, Any?>>(relaxed = true) {
            every { partitionsFor("events", any<Duration>()) } returns endOffsets.keys.map {
                PartitionInfo(it.topic(), it.partition(), null, emptyArray(), emptyArray())
            }
            every { beginningOffsets(any<Collection<TopicPartition>>(), any<Duration>()) } returns
                endOffsets.mapValues { beginningOffset }
            every { endOffsets(any<Collection<TopicPartition>>(), any<Duration>()) } returns endOffsets
            every { poll(any<Duration>()) } returns ConsumerRecords(emptyMap(), emptyMap())
        }
