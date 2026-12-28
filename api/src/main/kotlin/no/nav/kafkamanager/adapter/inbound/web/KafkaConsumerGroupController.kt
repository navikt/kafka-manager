package no.nav.kafkamanager.adapter.inbound.web

import no.nav.kafkamanager.application.service.KafkaConsumerGroupService
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController

/**
 * Eksponerer endepunkter for consumer-grupper og committed offsets.
 *
 * @param kafkaConsumerGroupService henter consumer-grupper og håndterer committed offsets.
 */
@RestController
@RequestMapping("/api/kafka")
class KafkaConsumerGroupController(
    private val kafkaConsumerGroupService: KafkaConsumerGroupService,
) {
    /**
     * Henter consumer-gruppens committed offsets og mapper dem til responsformatet.
     *
     * @param request Kafka-topic og consumer-gruppe.
     * @return committed offsets for Kafka-topicets partisjoner.
     */
    @PostMapping("/get-consumer-offsets")
    fun getOffsets(
        @RequestBody request: GetConsumerOffsetsRequest,
    ): List<TopicWithOffset> = kafkaConsumerGroupService
        .getConsumerOffsets(
            groupId = request.groupId,
            topicName = request.topicName,
        ).map {
            TopicWithOffset(
                topicName = request.topicName,
                consumerOffset = it,
            )
        }

    /**
     * Setter og lagrer offsetten for én partisjon i en consumer-gruppe.
     *
     * @param request Kafka-topic, gruppe, partisjon og ny offset.
     */
    @PostMapping("/set-consumer-offset")
    fun setConsumerOffset(
        @RequestBody request: SetConsumerOffsetRequest,
    ) {
        kafkaConsumerGroupService.setConsumerOffset(
            groupId = request.groupId,
            topicName = request.topicName,
            partition = request.topicPartition,
            offset = request.offset,
        )
    }

    /**
     * Henter consumer-gruppene som har committed offsets for Kafka-topicet.
     *
     * @param request Kafka-topic-navnet.
     * @return sorterte consumer-gruppe-ID-er.
     */
    @PostMapping("/get-consumer-groups")
    fun getConsumerGroups(
        @RequestBody request: GetConsumerGroupsRequest,
    ): List<String> = kafkaConsumerGroupService.getConsumerGroups(
        topicName = request.topicName,
    )
}
