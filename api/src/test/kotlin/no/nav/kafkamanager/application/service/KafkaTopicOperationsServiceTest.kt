package no.nav.kafkamanager.application.service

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
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test

/** Tester applikasjonstjenesten for Kafka-topic-operasjoner. */
class KafkaTopicOperationsServiceTest {
    private val port = mockk<KafkaTopicOperationsPort>(relaxed = true)
    private val service = KafkaTopicOperationsService(
        kafkaTopicOperationsPort = port,
        kafkaTopicConfiguration = kafkaTopicConfiguration,
    )

    @Nested
    inner class AvailableTopics {
        @Test
        fun `Viser alle konfigurerte Kafka-topics og om sletting støttes`() {
            // Act
            val topics = service.getAvailableTopics()

            // Assert
            assertEquals(
                listOf(
                    "aiven-topic" to true,
                    "on-prem-topic" to false,
                ),
                topics.map { it.name to it.supportsRecordDeletion },
            )
        }
    }

    @Nested
    inner class LastRecordOffsets {
        @Test
        fun `Videresender offsettoppslag for én partisjon til porten`() {
            // Arrange
            every {
                port.getLastRecordOffset(
                    topicName = "aiven-topic",
                    partition = 4,
                )
            } returns 91L

            // Act
            val offset = service.getLastRecordOffset(
                topicName = "aiven-topic",
                partition = 4,
            )

            // Assert
            assertEquals(91L, offset)
            verify(exactly = 1) {
                port.getLastRecordOffset(
                    topicName = "aiven-topic",
                    partition = 4,
                )
            }
        }

        @Test
        fun `Returnerer partisjonsoffsetter fra porten`() {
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
            assertEquals(
                listOf(
                    PartitionOffset(
                        partition = 0,
                        offset = 10,
                    ),
                    PartitionOffset(
                        partition = 1,
                        offset = 20,
                    ),
                ),
                result,
            )
            verify(exactly = 1) { port.getLastRecordOffsets("aiven-topic") }
        }

        @Test
        fun `Propagerer offset-oppslagsfeil fra porten uendret`() {
            // Arrange
            val failure = IllegalStateException("synthetic offset lookup failure")
            every {
                port.getLastRecordOffset(
                    topicName = "aiven-topic",
                    partition = 4,
                )
            } throws failure

            // Act
            val exception = assertThrows(IllegalStateException::class.java) {
                service.getLastRecordOffset(
                    topicName = "aiven-topic",
                    partition = 4,
                )
            }

            // Assert
            assertSame(failure, exception)
        }
    }

    @Nested
    inner class RecordDeletion {
        @Test
        fun `Videresender gyldig sletting til porten`() {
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

        @Test
        fun `Avviser negativ sletteoffset før porten kalles`() {
            // Act
            assertThrows(NegativeRecordDeletionOffsetException::class.java) {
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

        @Test
        fun `Avviser sletting for on-prem-topic før porten kalles`() {
            // Act
            assertThrows(KafkaAdminOperationNotSupportedException::class.java) {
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

        @Test
        fun `Avviser sletting for ukjent topic før porten kalles`() {
            // Act
            assertThrows(TopicConfigurationNotFoundException::class.java) {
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

        @Test
        fun `Propagerer slettingsfeil fra porten uendret`() {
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
            val exception = assertThrows(IllegalStateException::class.java) {
                service.deleteRecords(
                    topicName = "aiven-topic",
                    partition = 2,
                    beforeOffset = 42,
                )
            }

            // Assert
            assertSame(failure, exception)
        }
    }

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
