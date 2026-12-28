package no.nav.kafkamanager.adapter.outbound.kafka

import no.nav.kafkamanager.domain.KafkaRecord
import no.nav.kafkamanager.domain.KafkaRecordHeader
import org.apache.avro.generic.GenericData
import org.apache.avro.generic.GenericRecord
import org.apache.kafka.clients.consumer.ConsumerRecord
import java.util.UUID

internal fun ConsumerRecord<*, *>.toKafkaRecord() = KafkaRecord(
    partition = partition(),
    key = convertToString(key()),
    value = convertToString(value()),
    headers = headers().map { header ->
        KafkaRecordHeader(
            name = header.key(),
            value = header.value()?.let { String(it) },
        )
    },
    timestamp = timestamp(),
    offset = offset(),
)

private fun convertToString(keyOrValue: Any?): String? = when (keyOrValue) {
    null -> null
    is String -> keyOrValue
    is GenericRecord -> GenericData.get().toString(keyOrValue)
    is Number, is UUID -> keyOrValue.toString()
    else -> keyOrValue.toString()
}
