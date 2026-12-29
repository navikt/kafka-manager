package no.nav.kafkamanager.adapter.inbound.web

import no.nav.kafkamanager.application.error.InvalidRecordLimitException
import no.nav.kafkamanager.application.model.ReadTopicQuery
import no.nav.kafkamanager.application.model.RecordFilter as ApplicationRecordFilter
import no.nav.kafkamanager.application.service.KafkaRecordReaderService
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController

/**
 * Eksponerer endepunkt for lesing av poster fra Kafka-topics.
 *
 * @param kafkaRecordReaderService leser poster fra Kafka-topics.
 */
@RestController
@RequestMapping("/api/kafka")
class KafkaRecordReadController(
    private val kafkaRecordReaderService: KafkaRecordReaderService,
) {
    /**
     * Leser poster fra et Kafka-topic etter at forespørselen er validert.
     *
     * @param request Kafka-topic, partisjonsvalg, startforskyvning, maksimal mengde og filter.
     * @return postene som samsvarer med forespørselen.
     * @throws InvalidRecordLimitException hvis maksimal mengde er utenfor tillatt intervall.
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
}
