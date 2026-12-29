package no.nav.kafkamanager.adapter.outbound.kafka

import io.confluent.kafka.serializers.KafkaAvroDeserializer
import io.confluent.kafka.serializers.KafkaAvroSerializerConfig
import no.nav.kafkamanager.domain.DeserializerType
import org.apache.kafka.clients.CommonClientConfigs
import org.apache.kafka.clients.consumer.ConsumerConfig
import org.apache.kafka.common.config.SslConfigs
import org.apache.kafka.common.serialization.StringDeserializer
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.springframework.mock.env.MockEnvironment

class KafkaPropertiesFactoryTest {
    @Test
    fun `Bygger Aiven consumer-innstillinger med TLS og Avro`() {
        // Arrange
        val factory = KafkaPropertiesFactory(aivenEnvironment())

        // Act
        val properties = factory.createAivenConsumerProperties(
            keyDeserializerType = DeserializerType.STRING,
            valueDeserializerType = DeserializerType.AVRO,
            isolationLevel = "read_committed",
        )

        // Assert
        assertEquals("localhost:9092", properties[CommonClientConfigs.BOOTSTRAP_SERVERS_CONFIG])
        assertEquals("SSL", properties[CommonClientConfigs.SECURITY_PROTOCOL_CONFIG])
        assertEquals("/test/client.keystore.p12", properties[SslConfigs.SSL_KEYSTORE_LOCATION_CONFIG])
        assertEquals("/test/client.truststore.jks", properties[SslConfigs.SSL_TRUSTSTORE_LOCATION_CONFIG])
        assertTrue(properties[SslConfigs.SSL_KEYSTORE_PASSWORD_CONFIG] == "test-only")
        assertTrue(properties[SslConfigs.SSL_TRUSTSTORE_PASSWORD_CONFIG] == "test-only")
        assertEquals("read_committed", properties[ConsumerConfig.ISOLATION_LEVEL_CONFIG])
        assertEquals(StringDeserializer::class.java.name, properties[ConsumerConfig.KEY_DESERIALIZER_CLASS_CONFIG])
        assertEquals(KafkaAvroDeserializer::class.java.name, properties[ConsumerConfig.VALUE_DESERIALIZER_CLASS_CONFIG])
        assertEquals("https://registry.example", properties[KafkaAvroSerializerConfig.SCHEMA_REGISTRY_URL_CONFIG])
        assertEquals("USER_INFO", properties[KafkaAvroSerializerConfig.BASIC_AUTH_CREDENTIALS_SOURCE])
        assertTrue(properties[KafkaAvroSerializerConfig.USER_INFO_CONFIG] == "test-user:test-only")
    }

    @Test
    fun `Avviser tom broker-adresse for Aiven-consumer`() {
        // Arrange
        val factory = KafkaPropertiesFactory(aivenEnvironment().withProperty("KAFKA_BROKERS", ""))

        // Act
        val exception = assertThrows<IllegalStateException> {
            factory.createAivenConsumerProperties(
                keyDeserializerType = DeserializerType.STRING,
                valueDeserializerType = DeserializerType.AVRO,
                isolationLevel = "read_committed",
            )
        }

        // Assert
        assertEquals("KAFKA_BROKERS must not be empty", exception.message)
    }

    private fun aivenEnvironment() = MockEnvironment()
        .withProperty("KAFKA_BROKERS", "localhost:9092")
        .withProperty("KAFKA_KEYSTORE_PATH", "/test/client.keystore.p12")
        .withProperty("KAFKA_TRUSTSTORE_PATH", "/test/client.truststore.jks")
        .withProperty("KAFKA_CREDSTORE_PASSWORD", "test-only")
        .withProperty("KAFKA_SCHEMA_REGISTRY", "https://registry.example")
        .withProperty("KAFKA_SCHEMA_REGISTRY_USER", "test-user")
        .withProperty("KAFKA_SCHEMA_REGISTRY_PASSWORD", "test-only")
}
