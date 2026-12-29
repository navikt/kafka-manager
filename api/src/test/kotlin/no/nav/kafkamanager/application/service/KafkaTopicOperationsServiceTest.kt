package no.nav.kafkamanager.application.service

import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import no.nav.kafkamanager.application.error.KafkaAdminOperationNotSupportedException
import no.nav.kafkamanager.application.error.NegativeRecordDeletionOffsetException
import no.nav.kafkamanager.application.error.TopicConfigurationNotFoundException
import no.nav.kafkamanager.application.model.AvailableTopic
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
    private val service = KafkaTopicOperationsService(port, kafkaTopicConfiguration)

    @Nested
    inner class AvailableTopics {
        @Test
        fun `Viser alle konfigurerte Kafka-topics og om sletting støttes`() {
            // Act
            val topics = service.getAvailableTopics()

            // Assert
            assertEquals(
                listOf(
                    AvailableTopic("aiven-topic", supportsRecordDeletion = true),
                    AvailableTopic("on-prem-topic", supportsRecordDeletion = false),
                ),
                topics,
            )
        }
    }

    @Nested
    inner class LastRecordOffsets {
        @Test
        fun `Videresender offsettoppslag for én partisjon til porten`() {
            // Arrange
            every { port.getLastRecordOffset("aiven-topic", 4) } returns 91L

            // Act
            val offset = service.getLastRecordOffset("aiven-topic", 4)

            // Assert
            assertEquals(91L, offset)
            verify(exactly = 1) { port.getLastRecordOffset("aiven-topic", 4) }
        }

        @Test
        fun `Returnerer partisjonsoffsetter fra porten`() {
            // Arrange
            val offsets = listOf(PartitionOffset(1, 20), PartitionOffset(0, 10))
            every { port.getLastRecordOffsets("aiven-topic") } returns offsets

            // Act
            val result = service.getLastRecordOffsets("aiven-topic")

            // Assert
            assertEquals(listOf(PartitionOffset(0, 10), PartitionOffset(1, 20)), result)
            verify(exactly = 1) { port.getLastRecordOffsets("aiven-topic") }
        }

        @Test
        fun `Propagerer offset-oppslagsfeil fra porten uendret`() {
            // Arrange
            val failure = IllegalStateException("synthetic offset lookup failure")
            every { port.getLastRecordOffset("aiven-topic", 4) } throws failure

            // Act
            val exception = assertThrows(IllegalStateException::class.java) {
                service.getLastRecordOffset("aiven-topic", 4)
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
            service.deleteRecords("aiven-topic", 2, 42)

            // Assert
            verify(exactly = 1) { port.deleteRecords("aiven-topic", 2, 42) }
        }

        @Test
        fun `Avviser negativ sletteoffset før porten kalles`() {
            // Act
            assertThrows(NegativeRecordDeletionOffsetException::class.java) {
                service.deleteRecords("aiven-topic", 0, -1)
            }

            // Assert
            verify(exactly = 0) { port.deleteRecords(any(), any(), any()) }
        }

        @Test
        fun `Avviser sletting for on-prem-topic før porten kalles`() {
            // Act
            assertThrows(KafkaAdminOperationNotSupportedException::class.java) {
                service.deleteRecords("on-prem-topic", 0, 42)
            }

            // Assert
            verify(exactly = 0) { port.deleteRecords(any(), any(), any()) }
        }

        @Test
        fun `Avviser sletting for ukjent topic før porten kalles`() {
            // Act
            assertThrows(TopicConfigurationNotFoundException::class.java) {
                service.deleteRecords("unknown-topic", 0, 42)
            }

            // Assert
            verify(exactly = 0) { port.deleteRecords(any(), any(), any()) }
        }

        @Test
        fun `Propagerer slettingsfeil fra porten uendret`() {
            // Arrange
            val failure = IllegalStateException("synthetic delete failure")
            every { port.deleteRecords("aiven-topic", 2, 42) } throws failure

            // Act
            val exception = assertThrows(IllegalStateException::class.java) {
                service.deleteRecords("aiven-topic", 2, 42)
            }

            // Assert
            assertSame(failure, exception)
        }
    }

    private companion object {
        val kafkaTopicConfiguration = KafkaTopicConfiguration(
            topics = listOf(
                TopicConfig("aiven-topic", TopicLocation.AIVEN, DeserializerType.STRING, DeserializerType.STRING, null),
                TopicConfig("on-prem-topic", TopicLocation.ON_PREM, DeserializerType.STRING, DeserializerType.STRING, null),
            ),
        )
    }
}
