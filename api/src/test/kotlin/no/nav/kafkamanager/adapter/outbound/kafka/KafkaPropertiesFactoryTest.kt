package no.nav.kafkamanager.adapter.outbound.kafka

import io.confluent.kafka.serializers.KafkaAvroDeserializer
import io.confluent.kafka.serializers.KafkaAvroSerializerConfig
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.booleans.shouldBeTrue
import io.kotest.matchers.shouldBe
import no.nav.kafkamanager.domain.DeserializerType
import org.apache.kafka.clients.CommonClientConfigs
import org.apache.kafka.clients.consumer.ConsumerConfig
import org.apache.kafka.common.config.SslConfigs
import org.apache.kafka.common.serialization.StringDeserializer
import org.springframework.mock.env.MockEnvironment

class KafkaPropertiesFactoryTest :
    StringSpec({
        "Bygger Aiven consumer-innstillinger med TLS og Avro" {
            // Arrange
            val factory = KafkaPropertiesFactory(aivenEnvironment())

            // Act
            val properties = factory.createAivenConsumerProperties(
                keyDeserializerType = DeserializerType.STRING,
                valueDeserializerType = DeserializerType.AVRO,
                isolationLevel = "read_committed",
            )

            // Assert
            properties[CommonClientConfigs.BOOTSTRAP_SERVERS_CONFIG] shouldBe "localhost:9092"
            properties[CommonClientConfigs.SECURITY_PROTOCOL_CONFIG] shouldBe "SSL"
            properties[SslConfigs.SSL_KEYSTORE_LOCATION_CONFIG] shouldBe "/test/client.keystore.p12"
            properties[SslConfigs.SSL_TRUSTSTORE_LOCATION_CONFIG] shouldBe "/test/client.truststore.jks"
            (properties[SslConfigs.SSL_KEYSTORE_PASSWORD_CONFIG] == "test-only").shouldBeTrue()
            (properties[SslConfigs.SSL_TRUSTSTORE_PASSWORD_CONFIG] == "test-only").shouldBeTrue()
            properties[ConsumerConfig.ISOLATION_LEVEL_CONFIG] shouldBe "read_committed"
            properties[ConsumerConfig.KEY_DESERIALIZER_CLASS_CONFIG] shouldBe StringDeserializer::class.java.name
            properties[ConsumerConfig.VALUE_DESERIALIZER_CLASS_CONFIG] shouldBe KafkaAvroDeserializer::class.java.name
            properties[KafkaAvroSerializerConfig.SCHEMA_REGISTRY_URL_CONFIG] shouldBe "https://registry.example"
            properties[KafkaAvroSerializerConfig.BASIC_AUTH_CREDENTIALS_SOURCE] shouldBe "USER_INFO"
            (properties[KafkaAvroSerializerConfig.USER_INFO_CONFIG] == "test-user:test-only").shouldBeTrue()
        }

        "Avviser tom broker-adresse for Aiven-consumer" {
            // Arrange
            val factory = KafkaPropertiesFactory(aivenEnvironment().withProperty("KAFKA_BROKERS", ""))

            // Act
            val exception = shouldThrow<IllegalStateException> {
                factory.createAivenConsumerProperties(
                    keyDeserializerType = DeserializerType.STRING,
                    valueDeserializerType = DeserializerType.AVRO,
                    isolationLevel = "read_committed",
                )
            }

            // Assert
            exception.message shouldBe "KAFKA_BROKERS must not be empty"
        }
    })

private fun aivenEnvironment() = MockEnvironment()
    .withProperty("KAFKA_BROKERS", "localhost:9092")
    .withProperty("KAFKA_KEYSTORE_PATH", "/test/client.keystore.p12")
    .withProperty("KAFKA_TRUSTSTORE_PATH", "/test/client.truststore.jks")
    .withProperty("KAFKA_CREDSTORE_PASSWORD", "test-only")
    .withProperty("KAFKA_SCHEMA_REGISTRY", "https://registry.example")
    .withProperty("KAFKA_SCHEMA_REGISTRY_USER", "test-user")
    .withProperty("KAFKA_SCHEMA_REGISTRY_PASSWORD", "test-only")
