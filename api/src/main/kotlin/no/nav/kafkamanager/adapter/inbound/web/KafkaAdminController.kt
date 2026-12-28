package no.nav.kafkamanager.adapter.inbound.web

import no.nav.kafkamanager.application.service.KafkaConsumerGroupService
import no.nav.kafkamanager.application.error.InvalidRecordLimitException
import no.nav.kafkamanager.application.model.ReadTopicQuery
import no.nav.kafkamanager.application.model.RecordFilter as ApplicationRecordFilter
import no.nav.kafkamanager.application.service.KafkaTopicOperationsService
import no.nav.kafkamanager.application.service.KafkaRecordReaderService
import org.springframework.http.HttpStatus
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.ResponseStatus
import org.springframework.web.bind.annotation.RestController

/**
 * Eksponerer endepunkter for oppslag og operasjoner på Kafka-topics.
 *
 * @param kafkaTopicOperationsService utfører oppslag av Kafka-topics, end offsets og sletting av poster.
 * @param kafkaConsumerGroupService henter consumer-grupper og håndterer committed offsets.
 * @param kafkaRecordReaderService leser poster fra Kafka-topics.
 */
@RestController
@RequestMapping("/api/kafka")
class KafkaAdminController(
    private val kafkaTopicOperationsService: KafkaTopicOperationsService,
    private val kafkaConsumerGroupService: KafkaConsumerGroupService,
    private val kafkaRecordReaderService: KafkaRecordReaderService,
) {
    /**
     * Henter Kafka-topicene som er konfigurert for tjenesten.
     *
     * @return Kafka-topic-navn og informasjon om støtte for sletting av poster.
     */
    @GetMapping("/available-topics")
    fun availableTopics(): List<AvailableTopicResponse> = kafkaTopicOperationsService
        .getAvailableTopics()
        .map(::AvailableTopicResponse)

    /**
     * Leser poster fra et Kafka-topic etter at forespørselen er validert.
     *
     * @param request Kafka-topic, partisjonsvalg, startforskyvning, maksimal mengde og filter.
     * @return postene som samsvarer med forespørselen.
     * @throws InvalidRecordLimitException hvis maksimal mengde er utenfor intervallet 0–100.
     */
    @PostMapping("/read-topic")
    fun readTopic(
        @RequestBody request: ReadTopicRequest,
    ): List<KafkaRecordResponse> = kafkaRecordReaderService
        .readTopic(
            ReadTopicQuery(
                topicName = request.topicName,
                topicAllPartitions = request.topicAllPartitions,
                topicPartition = request.topicPartition,
                maxRecords = request.maxRecords,
                fromOffset = request.fromOffset,
                filter = request.filter?.text?.let(::ApplicationRecordFilter),
                fromEnd = request.fromEnd,
            ),
        ).map(::KafkaRecordResponse)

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
     * Henter endeforskyvningen for én partisjon.
     *
     * @param request Kafka-topic og partisjonsnummer.
     * @return siste tilgjengelige forskyvning.
     */
    @PostMapping("/get-last-record-offset")
    fun getLastRecordOffset(
        @RequestBody request: GetLastRecordOffsetRequest,
    ): GetLastRecordOffsetResponse = GetLastRecordOffsetResponse(
        latestRecordOffset = kafkaTopicOperationsService.getLastRecordOffset(
            topicName = request.topicName,
            partition = request.topicPartition,
        ),
    )

    /**
     * Henter endeforskyvningen for alle partisjonene i et Kafka-topic.
     *
     * @param request Kafka-topic-navnet.
     * @return forskyvninger sortert etter partisjonsnummer.
     */
    @PostMapping("/get-last-record-offsets")
    fun getLastRecordOffsets(
        @RequestBody request: GetLastRecordOffsetsRequest,
    ): List<TopicWithOffset> = kafkaTopicOperationsService
        .getLastRecordOffsets(
            topicName = request.topicName,
        ).map {
            TopicWithOffset(
                topicName = request.topicName,
                partitionOffset = it,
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

    /**
     * Sletter poster fra en partisjon før den angitte forskyvningen.
     *
     * @param request Kafka-topic, partisjon og grenseforskyvning.
     */
    @PostMapping("/delete-records")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    fun deleteRecords(
        @RequestBody request: DeleteRecordsRequest,
    ) {
        kafkaTopicOperationsService.deleteRecords(
            topicName = request.topicName,
            partition = request.topicPartition,
            beforeOffset = request.beforeOffset,
        )
    }

}
