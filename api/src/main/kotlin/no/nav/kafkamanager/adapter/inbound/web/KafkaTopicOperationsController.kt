package no.nav.kafkamanager.adapter.inbound.web

import no.nav.kafkamanager.application.service.KafkaTopicOperationsService
import org.springframework.http.HttpStatus
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.ResponseStatus
import org.springframework.web.bind.annotation.RestController

/**
 * Eksponerer endepunkter for oppslag av topics, end offsets og sletting av poster.
 *
 * @param kafkaTopicOperationsService utfører oppslag av Kafka-topics, end offsets og sletting av poster.
 */
@RestController
@RequestMapping("/api/kafka")
class KafkaTopicOperationsController(
    private val kafkaTopicOperationsService: KafkaTopicOperationsService,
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
