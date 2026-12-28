package no.nav.kafkamanager.application.service

import no.nav.kafkamanager.application.ApplicationService
import no.nav.kafkamanager.application.error.InvalidRecordLimitException
import no.nav.kafkamanager.application.model.ReadTopicQuery
import no.nav.kafkamanager.application.port.outbound.KafkaRecordReadPort
import no.nav.kafkamanager.domain.KafkaRecord
import no.nav.kafkamanager.domain.KafkaRecordLimits

/**
 * Validerer leseforespørsler og delegerer lesing av poster til outbound-porten.
 *
 * @param kafkaRecordReadPort utfører lesing av Kafka-poster.
 */
@ApplicationService
class KafkaRecordReaderService(
    private val kafkaRecordReadPort: KafkaRecordReadPort,
) {
    /**
     * Leser poster fra et Kafka-topic basert på forespørselen.
     *
     * @param query topic, partisjonsvalg, offset, maks antall og filter.
     * @return poster som samsvarer med forespørselen.
     * @throws InvalidRecordLimitException hvis `maxRecords` er utenfor tillatt intervall.
     */
    fun readTopic(query: ReadTopicQuery): List<KafkaRecord> {
        if (query.maxRecords !in 0..KafkaRecordLimits.MAX_KAFKA_RECORDS) {
            throw InvalidRecordLimitException()
        }
        return kafkaRecordReadPort.readTopic(query)
    }
}
