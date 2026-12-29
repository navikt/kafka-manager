package no.nav.kafkamanager.application.policy

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import no.nav.kafkamanager.application.error.KafkaAdminOperationNotSupportedException
import no.nav.kafkamanager.application.error.TopicConfigurationNotFoundException
import no.nav.kafkamanager.domain.DeserializerType
import no.nav.kafkamanager.domain.TopicConfig
import no.nav.kafkamanager.domain.TopicLocation

class KafkaTopicConfigurationTest :
    FunSpec({
        val aivenTopic = TopicConfig(
            name = "aiven-topic",
            location = TopicLocation.AIVEN,
            keyDeserializerType = DeserializerType.STRING,
            valueDeserializerType = DeserializerType.STRING,
            isolationLevel = null,
        )
        val onPremTopic = aivenTopic.copy(name = "on-prem-topic", location = TopicLocation.ON_PREM)

        context("Oppslag av topic-konfigurasjon") {
            test("Finner konfigurert topic etter navn") {
                // Arrange
                val configuration = KafkaTopicConfiguration(listOf(aivenTopic, onPremTopic))

                // Act
                val topic = configuration.findTopicConfigOrThrow(onPremTopic.name)

                // Assert
                topic shouldBe onPremTopic
            }

            test("Avviser oppslag av ukjent topic") {
                // Arrange
                val configuration = KafkaTopicConfiguration(listOf(aivenTopic))

                // Act / Assert
                shouldThrow<TopicConfigurationNotFoundException> {
                    configuration.findTopicConfigOrThrow("ukjent-topic")
                }
            }
        }

        context("Validering av administrasjonsstøtte") {
            test("Godtar adminoperasjon for et konfigurert Aiven-topic") {
                // Arrange
                val configuration = KafkaTopicConfiguration(listOf(aivenTopic))

                // Act
                val topic = configuration.validateKafkaAdminTopic(aivenTopic.name)

                // Assert
                topic shouldBe aivenTopic
            }

            test("Avviser adminoperasjon for et konfigurert on-prem-topic") {
                // Arrange
                val configuration = KafkaTopicConfiguration(listOf(onPremTopic))

                // Act / Assert
                shouldThrow<KafkaAdminOperationNotSupportedException> {
                    configuration.validateKafkaAdminTopic(onPremTopic.name)
                }
            }

            test("Avviser adminoperasjon for et ukjent topic") {
                // Arrange
                val configuration = KafkaTopicConfiguration(listOf(aivenTopic))

                // Act / Assert
                shouldThrow<TopicConfigurationNotFoundException> {
                    configuration.validateKafkaAdminTopic("ukjent-topic")
                }
            }
        }
    })
