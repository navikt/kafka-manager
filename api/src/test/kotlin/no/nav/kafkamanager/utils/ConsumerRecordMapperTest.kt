package no.nav.kafkamanager.utils

import org.apache.kafka.clients.consumer.ConsumerRecord
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class ConsumerRecordMapperTest {
    @Test
    fun `Bevarer null tomme og tekstlige Kafka-headere`() {
        // Arrange
        val consumerRecord = ConsumerRecord<Any?, Any?>("topic", 0, 0L, "key", "value")
        consumerRecord.headers()
            .add("nullable", null)
            .add("empty", byteArrayOf())
            .add("text", "tekst".toByteArray())

        // Act
        val kafkaRecord = DtoMappers.toKafkaRecordHeader(ConsumerRecordMapper.mapConsumerRecord(consumerRecord))

        // Assert
        assertEquals(listOf("nullable", "empty", "text"), kafkaRecord.headers.map { it.name })
        assertNull(kafkaRecord.headers[0].value)
        assertEquals("", kafkaRecord.headers[1].value)
        assertEquals("tekst", kafkaRecord.headers[2].value)
    }

    @Test
    fun `null key and value remain null when mapping consumer record`() {
        val consumerRecord = ConsumerRecord<Any?, Any?>("topic", 0, 0L, null, null)

        val mappedRecord = ConsumerRecordMapper.mapConsumerRecord(consumerRecord)
        val kafkaRecord = DtoMappers.toKafkaRecordHeader(mappedRecord)

        assertNull(kafkaRecord.key)
        assertNull(kafkaRecord.value)
    }
}
