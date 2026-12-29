package no.nav.kafkamanager.adapter.outbound.kafka

import no.nav.kafkamanager.application.port.outbound.ConsumerGroupPort
import no.nav.kafkamanager.domain.ConsumerOffset
import org.apache.kafka.clients.admin.Admin
import org.apache.kafka.clients.admin.ListConsumerGroupOffsetsSpec
import org.apache.kafka.common.TopicPartition
import org.apache.kafka.common.errors.GroupIdNotFoundException
import org.slf4j.LoggerFactory
import org.springframework.cache.annotation.Cacheable
import org.springframework.stereotype.Component
import java.util.concurrent.ExecutionException
import kotlin.time.TimeSource
import kotlin.time.measureTimedValue

@Component
class KafkaConsumerGroupAdapter(
    private val kafkaClientFactory: KafkaClientFactory,
) : ConsumerGroupPort {
    private val logger = LoggerFactory.getLogger(javaClass)

    @Cacheable(
        cacheNames = ["consumer-groups"],
        key = "'aiven'",
        sync = true,
    )
    override fun getConsumerGroupsByTopic(): Map<String, List<String>> =
        kafkaClientFactory.createAivenAdminClient().use { admin ->
            loadGroupsByTopic(admin)
        }

    override fun getConsumerOffsets(
        groupId: String,
        topicName: String,
    ): List<ConsumerOffset> {
        val kafkaConsumer = kafkaClientFactory.createKafkaConsumerForTopic(
            consumerGroupId = groupId,
            topicName = topicName,
        )

        kafkaConsumer.use { consumer ->
            val topicPartitions = consumer.topicPartitions(topicName).toSet()
            val committed = consumer.committed(topicPartitions)

            return committed.mapNotNull { [topicPartition, offsetAndMetadata] ->
                offsetAndMetadata?.let {
                    ConsumerOffset(
                        partition = topicPartition.partition(),
                        offset = it.offset(),
                    )
                }
            }
        }
    }

    override fun setConsumerOffset(
        groupId: String,
        topicName: String,
        partition: Int,
        offset: Long,
    ) {
        val topicPartition = TopicPartition(topicName, partition)
        val kafkaConsumer = kafkaClientFactory.createKafkaConsumerForTopic(
            consumerGroupId = groupId,
            topicName = topicName,
        )

        kafkaConsumer.use { consumer ->
            consumer.assign(listOf(topicPartition))
            consumer.seek(topicPartition, offset)
            consumer.commitSync()
        }
    }

    private fun loadGroupsByTopic(admin: Admin): Map<String, List<String>> {
        (val groupIds = value, val duration) = measureTimedValue {
            admin
                .listGroups()
                .all()
                .get()
                .map { it.groupId() }
        }
        logger.info(
            "Listed consumer groups: groups={}, durationMs={}",
            groupIds.size,
            duration.inWholeMilliseconds,
        )
        if (groupIds.isEmpty()) return emptyMap()

        val offsetsStarted = TimeSource.Monotonic.markNow()
        val offsetsResult = admin.listConsumerGroupOffsets(
            groupIds.associateWith { ListConsumerGroupOffsetsSpec() },
        )
        var groupsNotFound = 0

        val groupsByTopic = buildMap<String, MutableSet<String>> {
            for (groupId in groupIds) {
                val offsets = try {
                    offsetsResult.partitionsToOffsetAndMetadata(groupId).get()
                } catch (exception: ExecutionException) {
                    if (exception.cause !is GroupIdNotFoundException) throw exception
                    groupsNotFound++
                    continue
                }
                offsets.keys.forEach { partition ->
                    getOrPut(partition.topic()) { mutableSetOf() }.add(groupId)
                }
            }
        }
        logger.info(
            "Fetched consumer group offsets: groups={}, groupsNotFound={}, durationMs={}",
            groupIds.size,
            groupsNotFound,
            offsetsStarted.elapsedNow().inWholeMilliseconds,
        )

        return groupsByTopic.mapValues { [_, groups] -> groups.sorted() }
    }
}
