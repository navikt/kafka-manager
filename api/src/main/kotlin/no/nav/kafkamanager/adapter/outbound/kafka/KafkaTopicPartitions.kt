package no.nav.kafkamanager.adapter.outbound.kafka

import org.apache.kafka.clients.consumer.KafkaConsumer
import org.apache.kafka.common.TopicPartition

internal fun KafkaConsumer<Any?, Any?>.topicPartitions(topicName: String): List<TopicPartition> =
    partitionsFor(topicName).map { TopicPartition(it.topic(), it.partition()) }
