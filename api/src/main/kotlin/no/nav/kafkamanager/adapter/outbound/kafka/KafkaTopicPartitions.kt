package no.nav.kafkamanager.adapter.outbound.kafka

import org.apache.kafka.clients.consumer.KafkaConsumer
import org.apache.kafka.common.PartitionInfo
import org.apache.kafka.common.TopicPartition
import java.time.Duration

internal fun KafkaConsumer<Any?, Any?>.topicPartitions(topicName: String): List<TopicPartition> =
    partitionsFor(topicName).toTopicPartitions()

internal fun KafkaConsumer<Any?, Any?>.topicPartitions(
    topicName: String,
    timeout: Duration,
): List<TopicPartition> = partitionsFor(topicName, timeout).toTopicPartitions()

private fun List<PartitionInfo>.toTopicPartitions() = map { TopicPartition(it.topic(), it.partition()) }
