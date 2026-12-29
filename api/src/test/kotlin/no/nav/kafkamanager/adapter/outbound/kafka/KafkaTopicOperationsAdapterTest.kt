package no.nav.kafkamanager.adapter.outbound.kafka

import io.mockk.every
import io.mockk.mockk
import io.mockk.slot
import io.mockk.verify
import no.nav.kafkamanager.application.error.KafkaAdminOperationNotSupportedException
import no.nav.kafkamanager.application.error.KafkaRecordDeletionException
import no.nav.kafkamanager.application.error.TopicConfigurationNotFoundException
import no.nav.kafkamanager.domain.PartitionOffset
import org.apache.kafka.clients.admin.AdminClient
import org.apache.kafka.clients.admin.DeleteRecordsResult
import org.apache.kafka.clients.admin.RecordsToDelete
import org.apache.kafka.clients.consumer.KafkaConsumer
import org.apache.kafka.common.KafkaFuture
import org.apache.kafka.common.PartitionInfo
import org.apache.kafka.common.TopicPartition
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows

/** Tester Kafka-adapteren for oppslag av offsetter og sletting av poster. */
class KafkaTopicOperationsAdapterTest {
    @Nested
    inner class LastRecordOffsets {
        @Test
        fun `Søker til slutten av den valgte partisjonen og returnerer posisjonen`() {
            // Arrange
            val consumer = mockk<KafkaConsumer<Any?, Any?>>(relaxed = true)
            val factory = mockk<KafkaClientFactory>()
            every {
                factory.createKafkaConsumerForTopic(
                    consumerGroupId = null,
                    topicName = "aiven-topic",
                )
            } returns consumer
            val partition = TopicPartition("aiven-topic", 4)
            every { consumer.position(partition) } returns 91L
            val adapter = KafkaTopicOperationsAdapter(factory)

            // Act
            val offset = adapter.getLastRecordOffset(
                topicName = "aiven-topic",
                partition = 4,
            )

            // Assert
            assertEquals(91L, offset)
            verify { consumer.assign(setOf(partition)) }
            verify { consumer.seekToEnd(setOf(partition)) }
            verify { consumer.close() }
        }

        @Test
        fun `Returnerer offsetter sortert etter partisjonsnummer`() {
            // Arrange
            val consumer = mockk<KafkaConsumer<Any?, Any?>>(relaxed = true)
            val factory = mockk<KafkaClientFactory>()
            every {
                factory.createKafkaConsumerForTopic(
                    consumerGroupId = null,
                    topicName = "aiven-topic",
                )
            } returns consumer
            every { consumer.partitionsFor("aiven-topic") } returns listOf(
                PartitionInfo("aiven-topic", 2, null, emptyArray(), emptyArray()),
                PartitionInfo("aiven-topic", 0, null, emptyArray(), emptyArray()),
                PartitionInfo("aiven-topic", 1, null, emptyArray(), emptyArray()),
            )
            val p0 = TopicPartition("aiven-topic", 0)
            val p1 = TopicPartition("aiven-topic", 1)
            val p2 = TopicPartition("aiven-topic", 2)
            every { consumer.endOffsets(listOf(p2, p0, p1)) } returns mapOf(p2 to 30L, p0 to 10L, p1 to 20L)
            val adapter = KafkaTopicOperationsAdapter(factory)

            // Act
            val offsets = adapter.getLastRecordOffsets("aiven-topic")

            // Assert
            assertEquals(
                setOf(
                    PartitionOffset(
                        partition = 0,
                        offset = 10,
                    ),
                    PartitionOffset(
                        partition = 1,
                        offset = 20,
                    ),
                    PartitionOffset(
                        partition = 2,
                        offset = 30,
                    ),
                ),
                offsets.toSet(),
            )
            verify { consumer.close() }
        }

        @Test
        fun `Returnerer en tom liste når Kafka-topicet ikke har partisjoner`() {
            // Arrange
            val consumer = mockk<KafkaConsumer<Any?, Any?>>(relaxed = true)
            val factory = mockk<KafkaClientFactory>()
            every {
                factory.createKafkaConsumerForTopic(
                    consumerGroupId = null,
                    topicName = "aiven-topic",
                )
            } returns consumer
            every { consumer.partitionsFor("aiven-topic") } returns emptyList()
            val adapter = KafkaTopicOperationsAdapter(factory)

            // Act
            val offsets = adapter.getLastRecordOffsets("aiven-topic")

            // Assert
            assertTrue(offsets.isEmpty())
            verify(exactly = 0) { consumer.endOffsets(any()) }
            verify { consumer.close() }
        }

        @Test
        fun `Propagerer ukjent topic-feil fra klientfabrikken`() {
            // Arrange
            val factory = mockk<KafkaClientFactory>()
            every {
                factory.createKafkaConsumerForTopic(
                    consumerGroupId = null,
                    topicName = "unknown-topic",
                )
            } throws
                TopicConfigurationNotFoundException()
            val adapter = KafkaTopicOperationsAdapter(factory)

            // Act
            val exception = assertThrows<TopicConfigurationNotFoundException> {
                adapter.getLastRecordOffset(
                    topicName = "unknown-topic",
                    partition = 0,
                )
            }

            // Assert
            assertEquals("Could not find config for topic", exception.message)
        }
    }

    @Nested
    inner class RecordDeletion {
        @Test
        fun `Sletter poster før oppgitt offsett for riktig partisjon`() {
            // Arrange
            val admin = mockk<AdminClient>(relaxed = true)
            val factory = mockk<KafkaClientFactory>()
            every { factory.createKafkaAdminClientForTopic("aiven-topic") } returns admin
            val deleteResult = mockk<DeleteRecordsResult>()
            every { admin.deleteRecords(any()) } returns deleteResult
            every { deleteResult.all() } returns KafkaFuture.completedFuture(null)
            val requestedDeletion = slot<Map<TopicPartition, RecordsToDelete>>()
            val adapter = KafkaTopicOperationsAdapter(factory)

            // Act
            adapter.deleteRecords(
                topicName = "aiven-topic",
                partition = 2,
                beforeOffset = 42,
            )

            // Assert
            verify { admin.deleteRecords(capture(requestedDeletion)) }
            assertEquals(
                mapOf(TopicPartition("aiven-topic", 2) to RecordsToDelete.beforeOffset(42)),
                requestedDeletion.captured,
            )
            verify { admin.close() }
        }

        @Test
        fun `Mapper Kafka-feil under sletting til applikasjonsfeil`() {
            // Arrange
            val admin = mockk<AdminClient>(relaxed = true)
            val factory = mockk<KafkaClientFactory>()
            every { factory.createKafkaAdminClientForTopic("aiven-topic") } returns admin
            val deleteResult = mockk<DeleteRecordsResult>()
            every { admin.deleteRecords(any()) } returns deleteResult
            every { deleteResult.all() } returns mockk<KafkaFuture<Void>> {
                every { get() } throws IllegalStateException("synthetic broker failure")
            }
            val adapter = KafkaTopicOperationsAdapter(factory)

            // Act
            val exception = assertThrows<KafkaRecordDeletionException> {
                adapter.deleteRecords(
                    topicName = "aiven-topic",
                    partition = 2,
                    beforeOffset = 25,
                )
            }

            // Assert
            assertTrue(exception.message.orEmpty().contains("Failed to delete records"))
            assertEquals("synthetic broker failure", exception.cause?.message)
        }

        @Test
        fun `Propagerer feil når topicet ikke støtter administrasjonsoperasjoner`() {
            // Arrange
            val factory = mockk<KafkaClientFactory>()
            every { factory.createKafkaAdminClientForTopic("on-prem-topic") } throws
                KafkaAdminOperationNotSupportedException()
            val adapter = KafkaTopicOperationsAdapter(factory)

            // Act
            val exception = assertThrows<KafkaAdminOperationNotSupportedException> {
                adapter.deleteRecords(
                    topicName = "on-prem-topic",
                    partition = 0,
                    beforeOffset = 1,
                )
            }

            // Assert
            assertEquals("Kafka admin operations are not supported for this topic", exception.message)
        }
    }
}
