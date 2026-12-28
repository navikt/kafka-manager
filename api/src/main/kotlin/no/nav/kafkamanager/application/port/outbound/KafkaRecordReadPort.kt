package no.nav.kafkamanager.application.port.outbound

import no.nav.kafkamanager.application.model.ReadTopicQuery
import no.nav.kafkamanager.domain.KafkaRecord

interface KafkaRecordReadPort {
    fun readTopic(query: ReadTopicQuery): List<KafkaRecord>
}
