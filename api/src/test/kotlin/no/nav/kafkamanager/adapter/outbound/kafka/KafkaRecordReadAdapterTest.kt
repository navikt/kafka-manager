package no.nav.kafkamanager.adapter.outbound.kafka

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.FunSpec
import io.kotest.datatest.withData
import io.kotest.matchers.booleans.shouldBeTrue
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import java.time.Duration
import no.nav.kafkamanager.application.error.TopicConfigurationNotFoundException
import no.nav.kafkamanager.application.query.ReadTopicQuery
import no.nav.kafkamanager.application.query.RecordFilter
import no.nav.kafkamanager.domain.KafkaRecord
import org.apache.kafka.clients.consumer.ConsumerRecord
import org.apache.kafka.clients.consumer.ConsumerRecords
import org.apache.kafka.common.TopicPartition

class KafkaRecordReadAdapterTest : FunSpec({
    context("Lesing av topics") {
        test("Leser valgt partisjon fra ikke-negativ offset og begrenser antall poster") {
            // Arrange
            val partition = TopicPartition("events", 2)
            val consumer = consumerWithOffsets(partition, endOffset = 2L)
            val firstRecord = ConsumerRecord<Any?, Any?>(
                "events",
                2,
                0L,
                "first",
                "value-a",
            )
            val secondRecord = ConsumerRecord<Any?, Any?>(
                "events",
                2,
                1L,
                "second",
                "value-b",
            )
            val batch: ConsumerRecords<Any?, Any?> = ConsumerRecords(
                mapOf(partition to listOf(firstRecord, secondRecord)),
                emptyMap(),
            )
            every { consumer.poll(any<Duration>()) } returns batch
            val service = KafkaRecordReadAdapter(factoryFor(consumer))

            // Act
            val records = service.readTopic(
                ReadTopicQuery(
                    topicName = "events",
                    topicAllPartitions = false,
                    topicPartition = 2,
                    maxRecords = 1,
                    fromOffset = -5,
                    filter = null,
                ),
            )

            // Assert
            records.size shouldBe 1
            records.single() shouldBe KafkaRecord(
                partition = 2,
                key = "first",
                value = "value-a",
                headers = emptyList(),
                timestamp = -1,
                offset = 0,
            )
            verify { consumer.assign(listOf(partition)) }
            verify { consumer.seek(partition, 0) }
            verify { consumer.close() }
        }

        test("Leser alle partisjoner filtrerer poster og avslutter når endeforskyvningene er nådd") {
            // Arrange
            val first = TopicPartition("events", 0)
            val second = TopicPartition("events", 1)
            val consumer = consumerWithOffsets(mapOf(first to 5L, second to 6L))
            every { consumer.position(first, any<Duration>()) } returns 5L
            every { consumer.position(second, any<Duration>()) } returns 6L
            val matchRecord = ConsumerRecord<Any?, Any?>(
                "events",
                0,
                4L,
                "match",
                "yes",
            )
            val skipRecord = ConsumerRecord<Any?, Any?>(
                "events",
                1,
                5L,
                "skip",
                "no",
            )
            val batch: ConsumerRecords<Any?, Any?> = ConsumerRecords(
                mapOf(
                    first to listOf(matchRecord),
                    second to listOf(skipRecord),
                ),
                emptyMap(),
            )
            val emptyBatch: ConsumerRecords<Any?, Any?> = ConsumerRecords(emptyMap(), emptyMap())
            every { consumer.poll(any<Duration>()) } returnsMany listOf(batch, emptyBatch)
            val service = KafkaRecordReadAdapter(factoryFor(consumer))

            // Act
            val records = service.readTopic(
                ReadTopicQuery(
                    topicName = "events",
                    topicAllPartitions = true,
                    topicPartition = 0,
                    maxRecords = 10,
                    fromOffset = 4,
                    filter = RecordFilter("MATCH"),
                ),
            )

            // Assert
            records.map { it.key } shouldBe listOf("match")
            records.map { it.partition } shouldBe listOf(0)
            verify { consumer.assign(listOf(first, second)) }
            verify { consumer.seek(first, 4) }
            verify { consumer.seek(second, 4) }
            verify(exactly = 1) { consumer.poll(any<Duration>()) }
            verify { consumer.close() }
        }

        test("Avviser ukjente Kafka-topics før consumeren brukes") {
            // Arrange
            val factory = mockk<KafkaClientFactory>()
            every {
                factory.createKafkaConsumerForTopic(
                    consumerGroupId = null,
                    topicName = "unknown-topic",
                )
            } throws
                TopicConfigurationNotFoundException()
            val service = KafkaRecordReadAdapter(factory)

            // Act
            val exception = shouldThrow<TopicConfigurationNotFoundException> {
                service.readTopic(
                    ReadTopicQuery(
                        topicName = "unknown-topic",
                        topicAllPartitions = false,
                        topicPartition = 0,
                        maxRecords = 10,
                        fromOffset = 0,
                        filter = null,
                    ),
                )
            }

            // Assert
            exception.message shouldBe "Could not find config for topic"
        }

        test("Fortsetter etter en tom poll når partisjonen fortsatt har uleste poster") {
            // Arrange
            val partition = TopicPartition("events", 0)
            val consumer = consumerWithOffsets(partition)
            every { consumer.position(partition, any<Duration>()) } returns 0L
            val record = ConsumerRecord<Any?, Any?>(
                "events",
                0,
                0L,
                "delayed",
                "value",
            )
            every { consumer.poll(any<Duration>()) } returnsMany listOf(
                ConsumerRecords(emptyMap(), emptyMap()),
                ConsumerRecords(mapOf(partition to listOf(record)), emptyMap()),
            )
            val service = KafkaRecordReadAdapter(factoryFor(consumer))

            // Act
            val records = service.readTopic(
                ReadTopicQuery(
                    topicName = "events",
                    topicAllPartitions = false,
                    topicPartition = 0,
                    maxRecords = 1,
                    fromOffset = 0,
                    filter = null,
                ),
            )

            // Assert
            records.map { it.key } shouldBe listOf("delayed")
            verify(exactly = 2) { consumer.poll(any<Duration>()) }
            verify { consumer.close() }
        }

        test("Venter på en treg partisjon selv om en annen partisjon er ferdig") {
            // Arrange
            val first = TopicPartition("events", 0)
            val second = TopicPartition("events", 1)
            val consumer = consumerWithOffsets(first, second)
            every { consumer.position(first, any<Duration>()) } returns 1L
            every { consumer.position(second, any<Duration>()) } returnsMany listOf(0L, 0L, 1L)
            val firstRecord = ConsumerRecord<Any?, Any?>(
                "events",
                0,
                0L,
                "first",
                "value",
            )
            val secondRecord = ConsumerRecord<Any?, Any?>(
                "events",
                1,
                0L,
                "delayed",
                "value",
            )
            every { consumer.poll(any<Duration>()) } returnsMany listOf(
                ConsumerRecords(mapOf(first to listOf(firstRecord)), emptyMap()),
                ConsumerRecords(emptyMap(), emptyMap()),
                ConsumerRecords(mapOf(second to listOf(secondRecord)), emptyMap()),
            )
            val service = KafkaRecordReadAdapter(factoryFor(consumer))

            // Act
            val records = service.readTopic(
                ReadTopicQuery(
                    topicName = "events",
                    topicAllPartitions = true,
                    topicPartition = 0,
                    maxRecords = 10,
                    fromOffset = 0,
                    filter = null,
                ),
            )

            // Assert
            records.map { it.key } shouldBe listOf("first", "delayed")
            verify(exactly = 3) { consumer.poll(any<Duration>()) }
            verify { consumer.close() }
        }

        withData(
            nameFn = { [fromOffset, expectedOffset, expectedPolls] -> "$fromOffset, $expectedOffset, $expectedPolls" },
            Triple(0L, 50L, 1),
            Triple(60L, 60L, 1),
            Triple(1000L, 100L, 0),
        ) { [fromOffset, expectedOffset, expectedPolls] ->
            test("Avgrenser eksplisitt offset til partisjonens tilgjengelige intervall") {
                // Arrange
                val partition = TopicPartition("events", 0)
                val consumer = consumerWithOffsets(partition, beginningOffset = 50L, endOffset = 100L)
                every { consumer.position(partition, any<Duration>()) } returns 100L
                val service = KafkaRecordReadAdapter(factoryFor(consumer))

                // Act
                val records = service.readTopic(
                    ReadTopicQuery(
                        topicName = "events",
                        topicAllPartitions = false,
                        topicPartition = 0,
                        maxRecords = 10,
                        fromOffset = fromOffset,
                        filter = null,
                    ),
                )

                // Assert
                records.isEmpty().shouldBeTrue()
                verify { consumer.seek(partition, expectedOffset) }
                verify(exactly = expectedPolls) { consumer.poll(any<Duration>()) }
                verify { consumer.close() }
            }
        }

        test("Utelater nye poster etter den opprinnelige endeforskyvningen") {
            // Arrange
            val partition = TopicPartition("events", 0)
            val consumer = consumerWithOffsets(partition)
            every { consumer.position(partition, any<Duration>()) } returns 2L
            val original = ConsumerRecord<Any?, Any?>(
                "events",
                0,
                0L,
                "original",
                "value",
            )
            val newRecord = ConsumerRecord<Any?, Any?>(
                "events",
                0,
                1L,
                "new",
                "value",
            )
            every { consumer.poll(any<Duration>()) } returns ConsumerRecords(
                mapOf(partition to listOf(original, newRecord)),
                emptyMap(),
            )
            val service = KafkaRecordReadAdapter(factoryFor(consumer))

            // Act
            val records = service.readTopic(
                ReadTopicQuery(
                    topicName = "events",
                    topicAllPartitions = false,
                    topicPartition = 0,
                    maxRecords = 10,
                    fromOffset = 0,
                    filter = null,
                ),
            )

            // Assert
            records.map { it.key } shouldBe listOf("original")
            verify(exactly = 1) { consumer.poll(any<Duration>()) }
            verify { consumer.close() }
        }
    }
})
