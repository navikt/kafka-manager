package no.nav.kafkamanager.application.service

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeSameInstanceAs
import io.mockk.clearMocks
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import no.nav.kafkamanager.application.error.KafkaAdminOperationNotSupportedException
import no.nav.kafkamanager.application.error.NegativeRecordDeletionOffsetException
import no.nav.kafkamanager.application.error.TopicConfigurationNotFoundException
import no.nav.kafkamanager.application.policy.KafkaTopicConfiguration
import no.nav.kafkamanager.application.port.outbound.KafkaTopicOperationsPort
import no.nav.kafkamanager.domain.DeserializerType
import no.nav.kafkamanager.domain.PartitionOffset
import no.nav.kafkamanager.domain.TopicConfig
import no.nav.kafkamanager.domain.TopicLocation

/** Tester applikasjonstjenesten for Kafka-topic-operasjoner. */
class KafkaTopicOperationsServiceTest :
    FunSpec({
        val port = mockk<KafkaTopicOperationsPort>(relaxed = true)
        val service = KafkaTopicOperationsService(
            kafkaTopicOperationsPort = port,
            kafkaTopicConfiguration = kafkaTopicConfiguration,
        )

        beforeEach { clearMocks(port) }

        context("Tilgjengelige topics") {
            test("Viser alle konfigurerte Kafka-topics og om sletting støttes") {
                // Act
                val topics = service.getAvailableTopics()

                // Assert
                topics.map { it.name to it.supportsRecordDeletion } shouldBe listOf(
                    "aiven-topic" to true,
                    "on-prem-topic" to false,
                )
            }
        }

        context("Siste postoffsetter") {
            test("Returnerer partisjonsoffsetter fra porten") {
                // Arrange
                val offsets = listOf(
                    PartitionOffset(
                        partition = 1,
                        offset = 20,
                    ),
                    PartitionOffset(
                        partition = 0,
                        offset = 10,
                    ),
                )
                every { port.getLastRecordOffsets("aiven-topic") } returns offsets

                // Act
                val result = service.getLastRecordOffsets("aiven-topic")

                // Assert
                result shouldBe listOf(
                    PartitionOffset(
                        partition = 0,
                        offset = 10,
                    ),
                    PartitionOffset(
                        partition = 1,
                        offset = 20,
                    ),
                )
                verify(exactly = 1) { port.getLastRecordOffsets("aiven-topic") }
            }

            test("Propagerer offset-oppslagsfeil fra porten uendret") {
                // Arrange
                val failure = IllegalStateException("synthetic offset lookup failure")
                every { port.getLastRecordOffsets("aiven-topic") } throws failure

                // Act
                val exception = shouldThrow<IllegalStateException> {
                    service.getLastRecordOffsets("aiven-topic")
                }

                // Assert
                exception shouldBeSameInstanceAs failure
            }
        }

        context("Sletting av poster") {
            test("Videresender gyldig sletting til porten") {
                // Act
                service.deleteRecords(
                    topicName = "aiven-topic",
                    partition = 2,
                    beforeOffset = 42,
                )

                // Assert
                verify(exactly = 1) {
                    port.deleteRecords(
                        topicName = "aiven-topic",
                        partition = 2,
                        beforeOffset = 42,
                    )
                }
            }

            test("Avviser negativ sletteoffset før porten kalles") {
                // Act
                shouldThrow<NegativeRecordDeletionOffsetException> {
                    service.deleteRecords(
                        topicName = "aiven-topic",
                        partition = 0,
                        beforeOffset = -1,
                    )
                }

                // Assert
                verify(exactly = 0) {
                    port.deleteRecords(
                        topicName = any(),
                        partition = any(),
                        beforeOffset = any(),
                    )
                }
            }

            test("Avviser sletting for on-prem-topic før porten kalles") {
                // Act
                shouldThrow<KafkaAdminOperationNotSupportedException> {
                    service.deleteRecords(
                        topicName = "on-prem-topic",
                        partition = 0,
                        beforeOffset = 42,
                    )
                }

                // Assert
                verify(exactly = 0) {
                    port.deleteRecords(
                        topicName = any(),
                        partition = any(),
                        beforeOffset = any(),
                    )
                }
            }

            test("Avviser sletting for ukjent topic før porten kalles") {
                // Act
                shouldThrow<TopicConfigurationNotFoundException> {
                    service.deleteRecords(
                        topicName = "unknown-topic",
                        partition = 0,
                        beforeOffset = 42,
                    )
                }

                // Assert
                verify(exactly = 0) {
                    port.deleteRecords(
                        topicName = any(),
                        partition = any(),
                        beforeOffset = any(),
                    )
                }
            }

            test("Propagerer slettingsfeil fra porten uendret") {
                // Arrange
                val failure = IllegalStateException("synthetic delete failure")
                every {
                    port.deleteRecords(
                        topicName = "aiven-topic",
                        partition = 2,
                        beforeOffset = 42,
                    )
                } throws failure

                // Act
                val exception = shouldThrow<IllegalStateException> {
                    service.deleteRecords(
                        topicName = "aiven-topic",
                        partition = 2,
                        beforeOffset = 42,
                    )
                }

                // Assert
                exception shouldBeSameInstanceAs failure
            }
        }
    }) {
    private companion object {
        val kafkaTopicConfiguration = KafkaTopicConfiguration(
            topics = listOf(
                TopicConfig(
                    name = "aiven-topic",
                    location = TopicLocation.AIVEN,
                    keyDeserializerType = DeserializerType.STRING,
                    valueDeserializerType = DeserializerType.STRING,
                    isolationLevel = null,
                ),
                TopicConfig(
                    name = "on-prem-topic",
                    location = TopicLocation.ON_PREM,
                    keyDeserializerType = DeserializerType.STRING,
                    valueDeserializerType = DeserializerType.STRING,
                    isolationLevel = null,
                ),
            ),
        )
    }
}
