package no.nav.kafkamanager.adapter.outbound.kafka

import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import no.nav.kafkamanager.application.error.RecordReadTimeoutException
import no.nav.kafkamanager.application.error.TopicConfigurationNotFoundException
import no.nav.kafkamanager.application.policy.filterRecords
import no.nav.kafkamanager.application.query.ReadTopicQuery
import no.nav.kafkamanager.application.query.RecordFilter
import no.nav.kafkamanager.domain.KafkaRecord
import org.apache.kafka.clients.consumer.ConsumerRecord
import org.apache.kafka.clients.consumer.ConsumerRecords
import org.apache.kafka.clients.consumer.KafkaConsumer
import org.apache.kafka.common.PartitionInfo
import org.apache.kafka.common.TopicPartition
import org.apache.kafka.common.errors.TimeoutException
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
import org.junit.jupiter.params.provider.ValueSource
import java.time.Duration

/** Tester lesing, avgrensing og filtrering av poster fra Kafka. */
class KafkaRecordReadAdapterTest {
    /** Tester leseløpet og livssyklusen til consumeren. */
    @Nested
    inner class TopicReading {
        @Test
        fun `Leser valgt partisjon fra ikke-negativ offset og begrenser antall poster`() {
            // Arrange
            val consumer = mockk<KafkaConsumer<Any?, Any?>>(relaxed = true)
            val factory = mockk<KafkaClientFactory>()
            every {
                factory.createKafkaConsumerForTopic(
                    consumerGroupId = null,
                    topicName = "events",
                )
            } returns consumer
            val partition = TopicPartition("events", 2)
            every { consumer.beginningOffsets(any<Collection<TopicPartition>>(), any<Duration>()) } returns mapOf(partition to 0L)
            every { consumer.endOffsets(any<Collection<TopicPartition>>(), any<Duration>()) } returns mapOf(partition to 2L)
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
            val service = KafkaRecordReadAdapter(factory)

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
            assertEquals(1, records.size)
            assertEquals(
                KafkaRecord(
                    partition = 2,
                    key = "first",
                    value = "value-a",
                    headers = emptyList(),
                    timestamp = -1,
                    offset = 0,
                ),
                records.single(),
            )
            verify { consumer.assign(listOf(partition)) }
            verify { consumer.seek(partition, 0) }
            verify { consumer.close() }
        }

        @Test
        fun `Leser alle partisjoner filtrerer poster og avslutter når endeforskyvningene er nådd`() {
            // Arrange
            val consumer = mockk<KafkaConsumer<Any?, Any?>>(relaxed = true)
            val factory = mockk<KafkaClientFactory>()
            every {
                factory.createKafkaConsumerForTopic(
                    consumerGroupId = null,
                    topicName = "events",
                )
            } returns consumer
            every { consumer.partitionsFor("events", any<Duration>()) } returns listOf(
                PartitionInfo("events", 0, null, emptyArray(), emptyArray()),
                PartitionInfo("events", 1, null, emptyArray(), emptyArray()),
            )
            val first = TopicPartition("events", 0)
            val second = TopicPartition("events", 1)
            every { consumer.beginningOffsets(any<Collection<TopicPartition>>(), any<Duration>()) } returns
                mapOf(first to 0L, second to 0L)
            every { consumer.endOffsets(any<Collection<TopicPartition>>(), any<Duration>()) } returns
                mapOf(first to 5L, second to 6L)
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
            val service = KafkaRecordReadAdapter(factory)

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
            assertEquals(listOf("match"), records.map { it.key })
            assertEquals(listOf(0), records.map { it.partition })
            verify { consumer.assign(listOf(first, second)) }
            verify { consumer.seek(first, 4) }
            verify { consumer.seek(second, 4) }
            verify(exactly = 1) { consumer.poll(any<Duration>()) }
            verify { consumer.close() }
        }

        @Test
        fun `Avviser ukjente Kafka-topics før consumeren brukes`() {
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
            val exception = assertThrows<TopicConfigurationNotFoundException> {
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
            assertEquals("Could not find config for topic", exception.message)
        }

        @Test
        fun `Begrenser hvert posisjonsoppslag til gjenværende tidsbudsjett`() {
            // Arrange
            val consumer = mockk<KafkaConsumer<Any?, Any?>>(relaxed = true)
            val factory = mockk<KafkaClientFactory>()
            every {
                factory.createKafkaConsumerForTopic(
                    consumerGroupId = null,
                    topicName = "events",
                )
            } returns consumer
            val first = TopicPartition("events", 0)
            val second = TopicPartition("events", 1)
            every { consumer.partitionsFor("events", any<Duration>()) } returns (0..1).map {
                PartitionInfo("events", it, null, emptyArray(), emptyArray())
            }
            every { consumer.beginningOffsets(any<Collection<TopicPartition>>(), any<Duration>()) } returns
                mapOf(first to 0L, second to 0L)
            every { consumer.endOffsets(any<Collection<TopicPartition>>(), any<Duration>()) } returns
                mapOf(first to 1L, second to 1L)
            every { consumer.poll(any<Duration>()) } returns ConsumerRecords(emptyMap(), emptyMap())
            every { consumer.position(any()) } returns 1L
            val timeouts = mutableListOf<Duration>()
            every { consumer.position(any(), capture(timeouts)) } returns 1L
            val service = KafkaRecordReadAdapter(factory)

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
            assertTrue(records.isEmpty())
            assertEquals(2, timeouts.size)
            assertTrue(timeouts.all { !it.isNegative && !it.isZero && it <= Duration.ofSeconds(30) })
            assertTrue(timeouts[1] < timeouts[0])
            verify(exactly = 0) { consumer.position(any()) }
            verify { consumer.close() }
        }

        @Test
        fun `Returnerer gateway timeout når posisjonsoppslaget overskrider tidsbudsjettet`() {
            // Arrange
            val consumer = mockk<KafkaConsumer<Any?, Any?>>(relaxed = true)
            val factory = mockk<KafkaClientFactory>()
            every {
                factory.createKafkaConsumerForTopic(
                    consumerGroupId = null,
                    topicName = "events",
                )
            } returns consumer
            val partition = TopicPartition("events", 0)
            every { consumer.beginningOffsets(any<Collection<TopicPartition>>(), any<Duration>()) } returns mapOf(partition to 0L)
            every { consumer.endOffsets(any<Collection<TopicPartition>>(), any<Duration>()) } returns mapOf(partition to 1L)
            every { consumer.poll(any<Duration>()) } returns ConsumerRecords(emptyMap(), emptyMap())
            every { consumer.position(partition) } returns 1L
            val timeout = TimeoutException("Position lookup timed out")
            every { consumer.position(partition, any<Duration>()) } throws timeout
            val service = KafkaRecordReadAdapter(factory)

            // Act
            val exception = assertThrows<RecordReadTimeoutException> {
                service.readTopic(
                    ReadTopicQuery(
                        topicName = "events",
                        topicAllPartitions = false,
                        topicPartition = 0,
                        maxRecords = 10,
                        fromOffset = 0,
                        filter = null,
                    ),
                )
            }

            // Assert
            assertSame(timeout, exception.cause)
            verify(exactly = 0) { consumer.position(partition) }
            verify { consumer.close() }
        }

        @Test
        fun `Deler tidsbudsjettet mellom oppslagene før lesing og selve lesingen`() {
            // Arrange
            val consumer = mockk<KafkaConsumer<Any?, Any?>>(relaxed = true)
            val factory = mockk<KafkaClientFactory>()
            every {
                factory.createKafkaConsumerForTopic(
                    consumerGroupId = null,
                    topicName = "events",
                )
            } returns consumer
            val partition = TopicPartition("events", 0)
            val timeouts = mutableListOf<Duration>()
            every { consumer.partitionsFor("events", capture(timeouts)) } returns
                listOf(PartitionInfo("events", 0, null, emptyArray(), emptyArray()))
            every { consumer.beginningOffsets(any<Collection<TopicPartition>>(), capture(timeouts)) } returns mapOf(partition to 0L)
            every { consumer.endOffsets(any<Collection<TopicPartition>>(), capture(timeouts)) } returns mapOf(partition to 1L)
            every { consumer.poll(any<Duration>()) } returns ConsumerRecords(emptyMap(), emptyMap())
            every { consumer.position(partition, capture(timeouts)) } returns 1L

            // Act
            KafkaRecordReadAdapter(factory).readTopic(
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
            assertEquals(4, timeouts.size)
            assertTrue(timeouts.first() <= Duration.ofSeconds(30))
            assertTrue(timeouts.zipWithNext().all { [previous, next] -> next < previous })
            verify { consumer.close() }
        }

        @ParameterizedTest
        @ValueSource(strings = ["partitionsFor", "beginningOffsets", "endOffsets"])
        fun `Returnerer gateway timeout når et oppslag før lesing overskrider tidsbudsjettet`(failingLookup: String) {
            // Arrange
            val consumer = mockk<KafkaConsumer<Any?, Any?>>(relaxed = true)
            val factory = mockk<KafkaClientFactory>()
            every {
                factory.createKafkaConsumerForTopic(
                    consumerGroupId = null,
                    topicName = "events",
                )
            } returns consumer
            val partition = TopicPartition("events", 0)
            val timeout = TimeoutException("Lookup timed out")
            every { consumer.partitionsFor("events", any<Duration>()) } answers {
                if (failingLookup == "partitionsFor") throw timeout
                listOf(PartitionInfo("events", 0, null, emptyArray(), emptyArray()))
            }
            every { consumer.beginningOffsets(any<Collection<TopicPartition>>(), any<Duration>()) } answers {
                if (failingLookup == "beginningOffsets") throw timeout
                mapOf(partition to 0L)
            }
            every { consumer.endOffsets(any<Collection<TopicPartition>>(), any<Duration>()) } answers {
                if (failingLookup == "endOffsets") throw timeout
                mapOf(partition to 1L)
            }

            // Act
            val exception = assertThrows<RecordReadTimeoutException> {
                KafkaRecordReadAdapter(factory).readTopic(
                    ReadTopicQuery(
                        topicName = "events",
                        topicAllPartitions = true,
                        topicPartition = 0,
                        maxRecords = 10,
                        fromOffset = 0,
                        filter = null,
                    ),
                )
            }

            // Assert
            assertSame(timeout, exception.cause)
            verify(exactly = 0) { consumer.poll(any<Duration>()) }
            verify { consumer.close() }
        }

        @Test
        fun `Fortsetter etter en tom poll når partisjonen fortsatt har uleste poster`() {
            // Arrange
            val consumer = mockk<KafkaConsumer<Any?, Any?>>(relaxed = true)
            val factory = mockk<KafkaClientFactory>()
            every {
                factory.createKafkaConsumerForTopic(
                    consumerGroupId = null,
                    topicName = "events",
                )
            } returns consumer
            val partition = TopicPartition("events", 0)
            every { consumer.beginningOffsets(any<Collection<TopicPartition>>(), any<Duration>()) } returns mapOf(partition to 0L)
            every { consumer.endOffsets(any<Collection<TopicPartition>>(), any<Duration>()) } returns mapOf(partition to 1L)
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
            val service = KafkaRecordReadAdapter(factory)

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
            assertEquals(listOf("delayed"), records.map { it.key })
            verify(exactly = 2) { consumer.poll(any<Duration>()) }
            verify { consumer.close() }
        }

        @Test
        fun `Venter på en treg partisjon selv om en annen partisjon er ferdig`() {
            // Arrange
            val consumer = mockk<KafkaConsumer<Any?, Any?>>(relaxed = true)
            val factory = mockk<KafkaClientFactory>()
            every {
                factory.createKafkaConsumerForTopic(
                    consumerGroupId = null,
                    topicName = "events",
                )
            } returns consumer
            val first = TopicPartition("events", 0)
            val second = TopicPartition("events", 1)
            every { consumer.partitionsFor("events", any<Duration>()) } returns listOf(
                PartitionInfo("events", 0, null, emptyArray(), emptyArray()),
                PartitionInfo("events", 1, null, emptyArray(), emptyArray()),
            )
            every { consumer.beginningOffsets(any<Collection<TopicPartition>>(), any<Duration>()) } returns
                mapOf(first to 0L, second to 0L)
            every { consumer.endOffsets(any<Collection<TopicPartition>>(), any<Duration>()) } returns
                mapOf(first to 1L, second to 1L)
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
            val service = KafkaRecordReadAdapter(factory)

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
            assertEquals(listOf("first", "delayed"), records.map { it.key })
            verify(exactly = 3) { consumer.poll(any<Duration>()) }
            verify { consumer.close() }
        }

        @Test
        fun `Leser fra slutten med separate offsetter og respekterer lagrede startoffsetter`() {
            // Arrange
            val consumer = mockk<KafkaConsumer<Any?, Any?>>(relaxed = true)
            val factory = mockk<KafkaClientFactory>()
            every {
                factory.createKafkaConsumerForTopic(
                    consumerGroupId = null,
                    topicName = "events",
                )
            } returns consumer
            val first = TopicPartition("events", 0)
            val second = TopicPartition("events", 1)
            val empty = TopicPartition("events", 2)
            every { consumer.partitionsFor("events", any<Duration>()) } returns (0..2).map {
                PartitionInfo("events", it, null, emptyArray(), emptyArray())
            }
            every { consumer.beginningOffsets(any<Collection<TopicPartition>>(), any<Duration>()) } returns
                mapOf(first to 0L, second to 1_980L, empty to 0L)
            every { consumer.endOffsets(any<Collection<TopicPartition>>(), any<Duration>()) } returns
                mapOf(first to 100_000L, second to 2_000L, empty to 0L)
            every { consumer.position(first, any<Duration>()) } returns 100_000L
            every { consumer.position(second, any<Duration>()) } returns 2_000L
            every { consumer.position(empty, any<Duration>()) } returns 0L
            val firstRecords = (99_951L..99_999L).map {
                ConsumerRecord<Any?, Any?>("events", 0, it, "first", "value")
            }
            val secondRecord = ConsumerRecord<Any?, Any?>(
                "events",
                1,
                1_999L,
                "second",
                "value",
            )
            every { consumer.poll(any<Duration>()) } returns ConsumerRecords(
                mapOf(first to firstRecords, second to listOf(secondRecord)),
                emptyMap(),
            )
            val service = KafkaRecordReadAdapter(factory)

            // Act
            val records = service.readTopic(
                ReadTopicQuery(
                    topicName = "events",
                    topicAllPartitions = true,
                    topicPartition = 0,
                    maxRecords = 50,
                    fromOffset = 0,
                    filter = null,
                    fromEnd = true,
                ),
            )

            // Assert
            assertEquals(setOf("first", "second"), records.map { it.key }.toSet())
            assertEquals(50, records.size)
            verify { consumer.seek(first, 99_950L) }
            verify { consumer.seek(second, 1_980L) }
            verify { consumer.seek(empty, 0L) }
            verify(exactly = 1) { consumer.poll(any<Duration>()) }
            verify { consumer.pause(match { empty in it }) }
            verify { consumer.close() }
        }

        @ParameterizedTest
        @CsvSource("0, 100, 98", "900, 1000, 940", "0, 9223372036854775807, 0")
        fun `Finner siste synlige post selv om de siste offsettene er hull`(
            beginning: Long,
            end: Long,
            recordOffset: Long,
        ) {
            // Arrange
            val partition = TopicPartition("events", 0)
            val consumer = consumerWithOffsetGaps(
                endOffsets = mapOf(0 to end),
                records = listOf(ConsumerRecord("events", 0, recordOffset, "last", "value")),
                beginningOffsets = mapOf(0 to beginning),
            )
            val factory = mockk<KafkaClientFactory>()
            every {
                factory.createKafkaConsumerForTopic(
                    consumerGroupId = null,
                    topicName = "events",
                )
            } returns consumer

            // Act
            val records = KafkaRecordReadAdapter(factory).readTopic(
                ReadTopicQuery(
                    topicName = "events",
                    topicAllPartitions = false,
                    topicPartition = 0,
                    maxRecords = 1,
                    fromOffset = 0,
                    filter = null,
                    fromEnd = true,
                ),
            )

            // Assert
            assertEquals(listOf(recordOffset), records.map { it.offset })
            verify(exactly = 1) { consumer.endOffsets(any<Collection<TopicPartition>>(), any<Duration>()) }
            verify(exactly = 0) { consumer.seek(partition, match<Long> { it < beginning }) }
            verify { consumer.close() }
        }

        @Test
        fun `Beholder de nyeste filtrerte postene uten duplikater over flere vinduer og poller`() {
            // Arrange
            val consumerRecords = (179L..187L).map {
                ConsumerRecord<Any?, Any?>("events", 0, it, "match", "value")
            } + listOf(
                ConsumerRecord<Any?, Any?>("events", 0, 190L, "skip", "value"),
                ConsumerRecord<Any?, Any?>("events", 0, 198L, "match", "value"),
                ConsumerRecord<Any?, Any?>("events", 0, 199L, "skip", "value"),
                ConsumerRecord<Any?, Any?>("events", 0, 200L, "match-new", "value"),
            )
            val consumer = consumerWithOffsetGaps(
                endOffsets = mapOf(0 to 200L),
                records = consumerRecords,
                batchSize = 2,
            )
            val factory = mockk<KafkaClientFactory>()
            every {
                factory.createKafkaConsumerForTopic(
                    consumerGroupId = null,
                    topicName = "events",
                )
            } returns consumer

            // Act
            val records = KafkaRecordReadAdapter(factory).readTopic(
                ReadTopicQuery(
                    topicName = "events",
                    topicAllPartitions = false,
                    topicPartition = 0,
                    maxRecords = 3,
                    fromOffset = 0,
                    filter = RecordFilter("match"),
                    fromEnd = true,
                ),
            )

            // Assert
            assertEquals(listOf(186L, 187L, 198L), records.map { it.offset }.sorted())
            verify { consumer.close() }
        }

        @Test
        fun `Søker bakover i hver partisjon og gjenopptar pausede partisjoner`() {
            // Arrange
            val first = TopicPartition("events", 0)
            val second = TopicPartition("events", 1)
            val consumerRecords = listOf(
                ConsumerRecord<Any?, Any?>("events", 0, 910L, "first-old", "value"),
                ConsumerRecord<Any?, Any?>("events", 0, 950L, "first-new", "value"),
                ConsumerRecord<Any?, Any?>("events", 1, 10L, "second-old", "value"),
                ConsumerRecord<Any?, Any?>("events", 1, 18L, "second-new", "value"),
            )
            val consumer = consumerWithOffsetGaps(
                endOffsets = mapOf(0 to 1000L, 1 to 20L),
                records = consumerRecords,
                beginningOffsets = mapOf(0 to 900L, 1 to 10L),
            )
            val factory = mockk<KafkaClientFactory>()
            every {
                factory.createKafkaConsumerForTopic(
                    consumerGroupId = null,
                    topicName = "events",
                )
            } returns consumer

            // Act
            val records = KafkaRecordReadAdapter(factory).readTopic(
                ReadTopicQuery(
                    topicName = "events",
                    topicAllPartitions = true,
                    topicPartition = 0,
                    maxRecords = 4,
                    fromOffset = 0,
                    filter = null,
                    fromEnd = true,
                ),
            )

            // Assert
            assertEquals(setOf("first-old", "first-new", "second-old", "second-new"), records.map { it.key }.toSet())
            assertEquals(4, records.size)
            verify { consumer.resume(match { first in it }) }
            verify { consumer.resume(match { second in it }) }
            verify(exactly = 0) { consumer.seek(first, match<Long> { it < 900L }) }
            verify(exactly = 0) { consumer.seek(second, match<Long> { it < 10L }) }
            verify { consumer.close() }
        }

        @Test
        fun `Returnerer tilgjengelige poster og stopper ved starten når maksimum ikke kan fylles`() {
            // Arrange
            val partition = TopicPartition("events", 0)
            val consumer = consumerWithOffsetGaps(
                endOffsets = mapOf(0 to 100L),
                records = listOf(
                    ConsumerRecord("events", 0, 91L, "old", "value"),
                    ConsumerRecord("events", 0, 98L, "new", "value"),
                ),
                beginningOffsets = mapOf(0 to 90L),
            )
            val factory = mockk<KafkaClientFactory>()
            every {
                factory.createKafkaConsumerForTopic(
                    consumerGroupId = null,
                    topicName = "events",
                )
            } returns consumer

            // Act
            val records = KafkaRecordReadAdapter(factory).readTopic(
                ReadTopicQuery(
                    topicName = "events",
                    topicAllPartitions = false,
                    topicPartition = 0,
                    maxRecords = 4,
                    fromOffset = 0,
                    filter = null,
                    fromEnd = true,
                ),
            )

            // Assert
            assertEquals(listOf(91L, 98L), records.map { it.offset }.sorted())
            verify { consumer.seek(partition, 90L) }
            verify { consumer.close() }
        }

        @Test
        fun `Stopper ved starten når ingen poster matcher filteret`() {
            // Arrange
            val partition = TopicPartition("events", 0)
            val consumer = consumerWithOffsetGaps(
                endOffsets = mapOf(0 to 10L),
                records = listOf(ConsumerRecord("events", 0, 1L, "skip", "value")),
            )
            val factory = mockk<KafkaClientFactory>()
            every {
                factory.createKafkaConsumerForTopic(
                    consumerGroupId = null,
                    topicName = "events",
                )
            } returns consumer

            // Act
            val records = KafkaRecordReadAdapter(factory).readTopic(
                ReadTopicQuery(
                    topicName = "events",
                    topicAllPartitions = false,
                    topicPartition = 0,
                    maxRecords = 1,
                    fromOffset = 0,
                    filter = RecordFilter("missing"),
                    fromEnd = true,
                ),
            )

            // Assert
            assertTrue(records.isEmpty())
            verify { consumer.seek(partition, 0L) }
            verify { consumer.close() }
        }

        @Test
        fun `Beholder tidsbudsjettet og returnerer gateway timeout under bakoversøk`() {
            // Arrange
            val consumer = mockk<KafkaConsumer<Any?, Any?>>(relaxed = true)
            val factory = mockk<KafkaClientFactory>()
            every {
                factory.createKafkaConsumerForTopic(
                    consumerGroupId = null,
                    topicName = "events",
                )
            } returns consumer
            val partition = TopicPartition("events", 0)
            every { consumer.beginningOffsets(any<Collection<TopicPartition>>(), any<Duration>()) } returns mapOf(partition to 0L)
            every { consumer.endOffsets(any<Collection<TopicPartition>>(), any<Duration>()) } returns mapOf(partition to 100L)
            every { consumer.poll(any<Duration>()) } returns ConsumerRecords(emptyMap(), emptyMap())
            val timeouts = mutableListOf<Duration>()
            val timeout = TimeoutException("Position lookup timed out during backfill")
            every { consumer.position(partition, capture(timeouts)) } returns 100L andThenThrows timeout

            // Act
            val exception = assertThrows<RecordReadTimeoutException> {
                KafkaRecordReadAdapter(factory).readTopic(
                    ReadTopicQuery(
                        topicName = "events",
                        topicAllPartitions = false,
                        topicPartition = 0,
                        maxRecords = 1,
                        fromOffset = 0,
                        filter = null,
                        fromEnd = true,
                    ),
                )
            }

            // Assert
            assertSame(timeout, exception.cause)
            assertEquals(2, timeouts.size)
            assertTrue(timeouts.all { !it.isNegative && !it.isZero && it <= Duration.ofSeconds(30) })
            assertTrue(timeouts[1] < timeouts[0])
            verify { consumer.seek(partition, 98L) }
            verify { consumer.close() }
        }

        @ParameterizedTest
        @CsvSource("0, 50, 1", "60, 60, 1", "1000, 100, 0")
        fun `Avgrenser eksplisitt offset til partisjonens tilgjengelige intervall`(
            fromOffset: Long,
            expectedOffset: Long,
            expectedPolls: Int,
        ) {
            // Arrange
            val consumer = mockk<KafkaConsumer<Any?, Any?>>(relaxed = true)
            val factory = mockk<KafkaClientFactory>()
            every {
                factory.createKafkaConsumerForTopic(
                    consumerGroupId = null,
                    topicName = "events",
                )
            } returns consumer
            val partition = TopicPartition("events", 0)
            every { consumer.beginningOffsets(any<Collection<TopicPartition>>(), any<Duration>()) } returns mapOf(partition to 50L)
            every { consumer.endOffsets(any<Collection<TopicPartition>>(), any<Duration>()) } returns mapOf(partition to 100L)
            every { consumer.poll(any<Duration>()) } returns ConsumerRecords(emptyMap(), emptyMap())
            every { consumer.position(partition, any<Duration>()) } returns 100L
            val service = KafkaRecordReadAdapter(factory)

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
            assertTrue(records.isEmpty())
            verify { consumer.seek(partition, expectedOffset) }
            verify(exactly = expectedPolls) { consumer.poll(any<Duration>()) }
            verify { consumer.close() }
        }

        @Test
        fun `Utelater nye poster etter den opprinnelige endeforskyvningen`() {
            // Arrange
            val consumer = mockk<KafkaConsumer<Any?, Any?>>(relaxed = true)
            val factory = mockk<KafkaClientFactory>()
            every {
                factory.createKafkaConsumerForTopic(
                    consumerGroupId = null,
                    topicName = "events",
                )
            } returns consumer
            val partition = TopicPartition("events", 0)
            every { consumer.beginningOffsets(any<Collection<TopicPartition>>(), any<Duration>()) } returns mapOf(partition to 0L)
            every { consumer.endOffsets(any<Collection<TopicPartition>>(), any<Duration>()) } returns mapOf(partition to 1L)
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
            val service = KafkaRecordReadAdapter(factory)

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
            assertEquals(listOf("original"), records.map { it.key })
            verify(exactly = 1) { consumer.poll(any<Duration>()) }
            verify { consumer.close() }
        }

        @Test
        fun `Leser fra slutten av en kort enkeltpartisjon uten å søke før starten`() {
            // Arrange
            val consumer = mockk<KafkaConsumer<Any?, Any?>>(relaxed = true)
            val factory = mockk<KafkaClientFactory>()
            every {
                factory.createKafkaConsumerForTopic(
                    consumerGroupId = null,
                    topicName = "events",
                )
            } returns consumer
            val partition = TopicPartition("events", 2)
            every { consumer.beginningOffsets(any<Collection<TopicPartition>>(), any<Duration>()) } returns mapOf(partition to 10L)
            every { consumer.endOffsets(any<Collection<TopicPartition>>(), any<Duration>()) } returns mapOf(partition to 12L)
            every { consumer.poll(any<Duration>()) } returns ConsumerRecords(emptyMap(), emptyMap())
            every { consumer.position(partition, any<Duration>()) } returns 12L
            val service = KafkaRecordReadAdapter(factory)

            // Act
            service.readTopic(
                ReadTopicQuery(
                    topicName = "events",
                    topicAllPartitions = false,
                    topicPartition = 2,
                    maxRecords = 50,
                    fromOffset = 0,
                    filter = null,
                    fromEnd = true,
                ),
            )

            // Assert
            verify { consumer.assign(listOf(partition)) }
            verify { consumer.seek(partition, 10L) }
            verify { consumer.close() }
        }

        @Test
        fun `Et null-filter lar alle poster passere uendret`() {
            // Arrange
            val records = sampleRecords

            // Act
            val filtered = filterRecords(
                filter = null,
                records = records,
            )

            // Assert
            assertEquals(records, filtered)
        }

        @Test
        fun `Blank filtertekst lar alle poster passere uendret`() {
            // Arrange
            val records = sampleRecords

            // Act
            val filtered = filterRecords(
                filter = RecordFilter("  "),
                records = records,
            )

            // Assert
            assertEquals(records, filtered)
        }

        @Test
        fun `Manglende filter lar alle poster passere uendret`() {
            // Arrange
            val records = sampleRecords

            // Act
            val filtered = filterRecords(
                filter = null,
                records = records,
            )

            // Assert
            assertEquals(records, filtered)
        }
    }

    /** Tester tekstmatching på nøkkel og verdi. */
    @Nested
    inner class RecordFiltering {
        @Test
        fun `Matcher filtertekst i nøkkel uten å skille mellom store bokstaver og mellomrom`() {
            // Arrange
            val records = sampleRecords

            // Act
            val filtered = filterRecords(
                filter = RecordFilter("KeY 123"),
                records = records,
            )

            // Assert
            assertEquals(listOf("key123", "key1234"), filtered.map { it.key })
        }

        @Test
        fun `Matcher filtertekst i verdi uten treff i nøkkelen`() {
            // Arrange
            val records = sampleRecords

            // Act
            val filtered = filterRecords(
                filter = RecordFilter("needle"),
                records = records,
            )

            // Assert
            assertEquals(listOf("value needle"), filtered.map { it.value })
        }

        @Test
        fun `Null nøkkel og verdi matcher ikke en ikke-blank filtertekst`() {
            // Arrange
            val records = listOf(sampleRecords[1])

            // Act
            val filtered = filterRecords(
                filter = RecordFilter("needle"),
                records = records,
            )

            // Assert
            assertTrue(filtered.isEmpty())
        }
    }

    private companion object {
        fun consumerWithOffsetGaps(
            endOffsets: Map<Int, Long>,
            records: List<ConsumerRecord<Any?, Any?>>,
            beginningOffsets: Map<Int, Long> = endOffsets.mapValues { 0L },
            batchSize: Int = 100,
        ): KafkaConsumer<Any?, Any?> {
            val consumer = mockk<KafkaConsumer<Any?, Any?>>(relaxed = true)
            val ends = endOffsets.mapKeys { TopicPartition("events", it.key) }
            val beginnings = beginningOffsets.mapKeys { TopicPartition("events", it.key) }
            val positions = mutableMapOf<TopicPartition, Long>()
            val assigned = mutableSetOf<TopicPartition>()
            val paused = mutableSetOf<TopicPartition>()
            var polls = 0
            every { consumer.partitionsFor("events", any<Duration>()) } returns endOffsets.keys.map {
                PartitionInfo("events", it, null, emptyArray(), emptyArray())
            }
            every { consumer.beginningOffsets(any<Collection<TopicPartition>>(), any<Duration>()) } returns beginnings
            every { consumer.endOffsets(any<Collection<TopicPartition>>(), any<Duration>()) } returns ends
            every { consumer.assign(any<Collection<TopicPartition>>()) } answers {
                assigned.clear()
                assigned.addAll(firstArg<Collection<TopicPartition>>())
            }
            every { consumer.seek(any(), any<Long>()) } answers {
                positions[firstArg()] = secondArg()
            }
            every { consumer.pause(any<Collection<TopicPartition>>()) } answers {
                paused.addAll(firstArg<Collection<TopicPartition>>())
            }
            every { consumer.resume(any<Collection<TopicPartition>>()) } answers {
                paused.removeAll(firstArg<Collection<TopicPartition>>().toSet())
            }
            every { consumer.position(any(), any<Duration>()) } answers {
                positions.getValue(firstArg())
            }
            every { consumer.poll(any<Duration>()) } answers {
                assertTrue(++polls <= 200, "Leseren må gjøre fremgang mellom pollene")
                val batch = (assigned - paused).associateWith { partition ->
                    val available = records
                        .filter { it.partition() == partition.partition() && it.offset() >= positions.getValue(partition) }
                        .sortedBy { it.offset() }
                    val fetched = available.take(batchSize)
                    positions[partition] = if (available.size > fetched.size) {
                        fetched.last().offset() + 1
                    } else {
                        maxOf(ends.getValue(partition), fetched.lastOrNull()?.offset()?.plus(1) ?: 0L)
                    }
                    fetched
                }
                ConsumerRecords(batch, emptyMap())
            }
            return consumer
        }

        val sampleRecords = listOf(
            KafkaRecord(
                partition = 0,
                key = "",
                value = "",
                headers = emptyList(),
                timestamp = 123,
                offset = 123,
            ),
            KafkaRecord(
                partition = 0,
                key = null,
                value = null,
                headers = emptyList(),
                timestamp = 123,
                offset = 124,
            ),
            KafkaRecord(
                partition = 0,
                key = "key123",
                value = "value123",
                headers = emptyList(),
                timestamp = 123,
                offset = 125,
            ),
            KafkaRecord(
                partition = 0,
                key = "key1234",
                value = "value needle",
                headers = emptyList(),
                timestamp = 123,
                offset = 126,
            ),
            KafkaRecord(
                partition = 0,
                key = "key9876",
                value = "value9876",
                headers = emptyList(),
                timestamp = 123,
                offset = 127,
            ),
        )
    }
}
