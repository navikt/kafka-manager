package no.nav.kafkamanager.utils

import org.apache.avro.Schema
import org.apache.avro.generic.GenericData
import org.apache.avro.util.Utf8
import org.apache.kafka.clients.consumer.ConsumerRecord
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import tools.jackson.databind.json.JsonMapper

class ConsumerRecordMapperTest {
    @Test
    fun `beholder datatyper og null i Avro-nokler og verdier`() {
        // Arrange
        val schema = Schema.Parser().parse(
            """
            {
              "type": "record", "name": "Payload",
              "fields": [
                {"name": "count", "type": "int"},
                {"name": "large", "type": "long"},
                {"name": "ratio", "type": "float"},
                {"name": "amount", "type": "double"},
                {"name": "active", "type": "boolean"},
                {"name": "optional", "type": ["null", "string"]},
                {"name": "text", "type": "string"}
              ]
            }
            """.trimIndent(),
        )
        val payload = GenericData.Record(schema).apply {
            put("count", 42)
            put("large", 9007199254740993L)
            put("ratio", 1.5f)
            put("amount", 42.5)
            put("active", true)
            put("optional", null)
            put("text", Utf8("tekst med \"anforselstegn\"\nog linjeskift"))
        }
        val jsonMapper = JsonMapper.builder().build()
        val expected = jsonMapper.readTree(
            """
            {"count":42,"large":9007199254740993,"ratio":1.5,"amount":42.5,"active":true,
             "optional":null,"text":"tekst med \"anforselstegn\"\nog linjeskift"}
            """.trimIndent(),
        )

        // Act
        val mapped = ConsumerRecordMapper.mapConsumerRecord(
            ConsumerRecord<Any?, Any?>("topic", 0, 0L, payload, payload),
        )

        // Assert
        assertEquals(expected, jsonMapper.readTree(mapped.key()))
        assertEquals(expected, jsonMapper.readTree(mapped.value()))
    }

    @Test
    fun `beholder nestede Avro-records arrayer og maps uten union-innpakking`() {
        // Arrange
        val schema = Schema.Parser().parse(
            """
            {
              "type": "record", "name": "Payload",
              "fields": [
                {"name": "nested", "type": {
                  "type": "record", "name": "Child",
                  "fields": [{"name": "count", "type": "int"}]
                }},
                {"name": "items", "type": {"type": "array", "items": ["null", "Child"]}},
                {"name": "lookup", "type": {"type": "map", "values": ["null", "Child"]}},
                {"name": "optional", "type": ["null", "Child"]}
              ]
            }
            """.trimIndent(),
        )
        val child = GenericData.Record(schema.getField("nested").schema()).apply {
            put("count", 42)
        }
        val payload = GenericData.Record(schema).apply {
            put("nested", child)
            put("items", listOf(child, null))
            put("lookup", mapOf(Utf8("present") to child, Utf8("missing") to null))
            put("optional", child)
        }
        val jsonMapper = JsonMapper.builder().build()
        val expected = jsonMapper.readTree(
            """
            {"nested":{"count":42},"items":[{"count":42},null],
             "lookup":{"present":{"count":42},"missing":null},"optional":{"count":42}}
            """.trimIndent(),
        )

        // Act
        val mapped = ConsumerRecordMapper.mapConsumerRecord(
            ConsumerRecord<Any?, Any?>("topic", 0, 0L, payload, payload),
        )

        // Assert
        assertEquals(expected, jsonMapper.readTree(mapped.key()))
        assertEquals(expected, jsonMapper.readTree(mapped.value()))
    }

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
