package no.nav.kafkamanager.application.service

import no.nav.kafkamanager.application.error.InvalidRecordLimitException
import no.nav.kafkamanager.application.model.ReadTopicQuery
import no.nav.kafkamanager.application.port.outbound.KafkaRecordReadPort
import no.nav.kafkamanager.domain.KafkaRecord
import no.nav.kafkamanager.domain.KafkaRecordLimits

class KafkaRecordReaderService(
    private val kafkaRecordReadPort: KafkaRecordReadPort,
) {
    fun readTopic(query: ReadTopicQuery): List<KafkaRecord> {
        if (query.maxRecords !in 0..KafkaRecordLimits.MAX_KAFKA_RECORDS) {
            throw InvalidRecordLimitException()
        }
        return kafkaRecordReadPort.readTopic(query)
    }
}
