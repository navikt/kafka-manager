package no.nav.kafkamanager.application.policy

import no.nav.kafkamanager.application.error.KafkaAdminOperationNotSupportedException
import no.nav.kafkamanager.application.error.TopicConfigurationNotFoundException
import no.nav.kafkamanager.domain.DeserializerType
import no.nav.kafkamanager.domain.TopicConfig
import no.nav.kafkamanager.domain.TopicLocation
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows

class KafkaTopicConfigurationTest {
    private val aivenTopic = TopicConfig(
        name = "aiven-topic",
        location = TopicLocation.AIVEN,
        keyDeserializerType = DeserializerType.STRING,
        valueDeserializerType = DeserializerType.STRING,
        isolationLevel = null,
    )
    private val onPremTopic = aivenTopic.copy(name = "on-prem-topic", location = TopicLocation.ON_PREM)

    @Nested
    inner class FindTopicConfigOrThrow {
        @Test
        fun `Finner konfigurert topic etter navn`() {
            // Arrange
            val configuration = KafkaTopicConfiguration(listOf(aivenTopic, onPremTopic))

            // Act
            val topic = configuration.findTopicConfigOrThrow(onPremTopic.name)

            // Assert
            assertEquals(onPremTopic, topic)
        }

        @Test
        fun `Avviser oppslag av ukjent topic`() {
            // Arrange
            val configuration = KafkaTopicConfiguration(listOf(aivenTopic))

            // Act / Assert
            assertThrows<TopicConfigurationNotFoundException> {
                configuration.findTopicConfigOrThrow("ukjent-topic")
            }
        }
    }

    @Nested
    inner class ValidateKafkaAdminTopic {
        @Test
        fun `Godtar adminoperasjon for et konfigurert Aiven-topic`() {
            // Arrange
            val configuration = KafkaTopicConfiguration(listOf(aivenTopic))

            // Act
            val topic = configuration.validateKafkaAdminTopic(aivenTopic.name)

            // Assert
            assertEquals(aivenTopic, topic)
        }

        @Test
        fun `Avviser adminoperasjon for et konfigurert on-prem-topic`() {
            // Arrange
            val configuration = KafkaTopicConfiguration(listOf(onPremTopic))

            // Act / Assert
            assertThrows<KafkaAdminOperationNotSupportedException> {
                configuration.validateKafkaAdminTopic(onPremTopic.name)
            }
        }

        @Test
        fun `Avviser adminoperasjon for et ukjent topic`() {
            // Arrange
            val configuration = KafkaTopicConfiguration(listOf(aivenTopic))

            // Act / Assert
            assertThrows<TopicConfigurationNotFoundException> {
                configuration.validateKafkaAdminTopic("ukjent-topic")
            }
        }
    }
}
