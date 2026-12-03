package no.nav.kafkamanager.service

import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import no.nav.kafkamanager.controller.KafkaAdminController
import no.nav.kafkamanager.domain.KafkaRecord
import no.nav.kafkamanager.service.KafkaRecordReaderService.Companion.filterRecords
import org.apache.kafka.clients.consumer.ConsumerRecord
import org.apache.kafka.clients.consumer.ConsumerRecords
import org.apache.kafka.clients.consumer.KafkaConsumer
import org.apache.kafka.common.PartitionInfo
import org.apache.kafka.common.TopicPartition
import org.apache.kafka.common.errors.TimeoutException
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
import org.springframework.http.HttpStatus
import org.springframework.web.server.ResponseStatusException
import java.time.Duration

/** Tester lesing, avgrensing og filtrering av poster fra Kafka. */
class KafkaRecordReaderServiceTest {
    /** Tester leseløpet og livssyklusen til consumeren. */
    @Nested
    inner class TopicReading {
        @Test
        fun `Leser valgt partisjon fra ikke-negativ offset og begrenser antall poster`() {
            // Arrange
            val consumer = mockk<KafkaConsumer<Any?, Any?>>(relaxed = true)
            val factory = mockk<KafkaClientFactory>()
            every { factory.createKafkaConsumerForTopic(null, "events") } returns consumer
            val partition = TopicPartition("events", 2)
            every { consumer.beginningOffsets(any<Collection<TopicPartition>>()) } returns mapOf(partition to 0L)
            every { consumer.endOffsets(any<Collection<TopicPartition>>()) } returns mapOf(partition to 2L)
            val firstRecord = org.apache.kafka.clients.consumer.ConsumerRecord<Any?, Any?>(
                "events",
                2,
                0L,
                "first",
                "value-a",
            )
            val secondRecord = org.apache.kafka.clients.consumer.ConsumerRecord<Any?, Any?>(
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
            val service = KafkaRecordReaderService(factory)

            // Act
            val records = service.readTopic(
                KafkaAdminController.ReadTopicRequest(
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
            assertEquals(KafkaRecord(2, "first", "value-a", emptyList(), -1, 0), records.single())
            verify { consumer.assign(listOf(partition)) }
            verify { consumer.seek(partition, 0) }
            verify { consumer.close() }
        }

        @Test
        fun `Leser alle partisjoner filtrerer poster og avslutter når endeforskyvningene er nådd`() {
            // Arrange
            val consumer = mockk<KafkaConsumer<Any?, Any?>>(relaxed = true)
            val factory = mockk<KafkaClientFactory>()
            every { factory.createKafkaConsumerForTopic(null, "events") } returns consumer
            every { consumer.partitionsFor("events") } returns listOf(
                PartitionInfo("events", 0, null, emptyArray(), emptyArray()),
                PartitionInfo("events", 1, null, emptyArray(), emptyArray()),
            )
            val first = TopicPartition("events", 0)
            val second = TopicPartition("events", 1)
            every { consumer.beginningOffsets(any<Collection<TopicPartition>>()) } returns
                mapOf(first to 0L, second to 0L)
            every { consumer.endOffsets(any<Collection<TopicPartition>>()) } returns
                mapOf(first to 5L, second to 6L)
            every { consumer.position(first, any<Duration>()) } returns 5L
            every { consumer.position(second, any<Duration>()) } returns 6L
            val matchRecord = org.apache.kafka.clients.consumer.ConsumerRecord<Any?, Any?>(
                "events",
                0,
                4L,
                "match",
                "yes",
            )
            val skipRecord = org.apache.kafka.clients.consumer.ConsumerRecord<Any?, Any?>(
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
            val service = KafkaRecordReaderService(factory)

            // Act
            val records = service.readTopic(
                KafkaAdminController.ReadTopicRequest(
                    topicName = "events",
                    topicAllPartitions = true,
                    topicPartition = 0,
                    maxRecords = 10,
                    fromOffset = 4,
                    filter = KafkaAdminController.RecordFilter("MATCH"),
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
            every { factory.createKafkaConsumerForTopic(null, "unknown-topic") } throws
                ResponseStatusException(HttpStatus.BAD_REQUEST, "Could not find config for topic")
            val service = KafkaRecordReaderService(factory)

            // Act
            val exception = assertThrows<ResponseStatusException> {
                service.readTopic(
                    KafkaAdminController.ReadTopicRequest(
                        "unknown-topic",
                        false,
                        0,
                        10,
                        0,
                        null,
                    ),
                )
            }

            // Assert
            assertEquals(HttpStatus.BAD_REQUEST, exception.statusCode)
        }

        @Test
        fun `Begrenser hvert posisjonsoppslag til gjenværende tidsbudsjett`() {
            // Arrange
            val consumer = mockk<KafkaConsumer<Any?, Any?>>(relaxed = true)
            val factory = mockk<KafkaClientFactory>()
            every { factory.createKafkaConsumerForTopic(null, "events") } returns consumer
            val first = TopicPartition("events", 0)
            val second = TopicPartition("events", 1)
            every { consumer.partitionsFor("events") } returns (0..1).map {
                PartitionInfo("events", it, null, emptyArray(), emptyArray())
            }
            every { consumer.beginningOffsets(any<Collection<TopicPartition>>()) } returns
                mapOf(first to 0L, second to 0L)
            every { consumer.endOffsets(any<Collection<TopicPartition>>()) } returns
                mapOf(first to 1L, second to 1L)
            every { consumer.poll(any<Duration>()) } returns ConsumerRecords(emptyMap(), emptyMap())
            every { consumer.position(any()) } returns 1L
            val timeouts = mutableListOf<Duration>()
            every { consumer.position(any(), capture(timeouts)) } returns 1L
            val service = KafkaRecordReaderService(factory)

            // Act
            val records = service.readTopic(
                KafkaAdminController.ReadTopicRequest("events", true, 0, 10, 0, null),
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
            every { factory.createKafkaConsumerForTopic(null, "events") } returns consumer
            val partition = TopicPartition("events", 0)
            every { consumer.beginningOffsets(any<Collection<TopicPartition>>()) } returns mapOf(partition to 0L)
            every { consumer.endOffsets(any<Collection<TopicPartition>>()) } returns mapOf(partition to 1L)
            every { consumer.poll(any<Duration>()) } returns ConsumerRecords(emptyMap(), emptyMap())
            every { consumer.position(partition) } returns 1L
            val timeout = TimeoutException("Position lookup timed out")
            every { consumer.position(partition, any<Duration>()) } throws timeout
            val service = KafkaRecordReaderService(factory)

            // Act
            val exception = assertThrows<ResponseStatusException> {
                service.readTopic(
                    KafkaAdminController.ReadTopicRequest("events", false, 0, 10, 0, null),
                )
            }

            // Assert
            assertEquals(HttpStatus.GATEWAY_TIMEOUT, exception.statusCode)
            assertSame(timeout, exception.cause)
            verify(exactly = 0) { consumer.position(partition) }
            verify { consumer.close() }
        }

        @Test
        fun `Fortsetter etter en tom poll når partisjonen fortsatt har uleste poster`() {
            // Arrange
            val consumer = mockk<KafkaConsumer<Any?, Any?>>(relaxed = true)
            val factory = mockk<KafkaClientFactory>()
            every { factory.createKafkaConsumerForTopic(null, "events") } returns consumer
            val partition = TopicPartition("events", 0)
            every { consumer.beginningOffsets(any<Collection<TopicPartition>>()) } returns mapOf(partition to 0L)
            every { consumer.endOffsets(any<Collection<TopicPartition>>()) } returns mapOf(partition to 1L)
            every { consumer.position(partition, any<Duration>()) } returns 0L
            val record = org.apache.kafka.clients.consumer.ConsumerRecord<Any?, Any?>(
                "events", 0, 0L, "delayed", "value",
            )
            every { consumer.poll(any<Duration>()) } returnsMany listOf(
                ConsumerRecords(emptyMap(), emptyMap()),
                ConsumerRecords(mapOf(partition to listOf(record)), emptyMap()),
            )
            val service = KafkaRecordReaderService(factory)

            // Act
            val records = service.readTopic(
                KafkaAdminController.ReadTopicRequest("events", false, 0, 1, 0, null),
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
            every { factory.createKafkaConsumerForTopic(null, "events") } returns consumer
            val first = TopicPartition("events", 0)
            val second = TopicPartition("events", 1)
            every { consumer.partitionsFor("events") } returns listOf(
                PartitionInfo("events", 0, null, emptyArray(), emptyArray()),
                PartitionInfo("events", 1, null, emptyArray(), emptyArray()),
            )
            every { consumer.beginningOffsets(any<Collection<TopicPartition>>()) } returns
                mapOf(first to 0L, second to 0L)
            every { consumer.endOffsets(any<Collection<TopicPartition>>()) } returns
                mapOf(first to 1L, second to 1L)
            every { consumer.position(first, any<Duration>()) } returns 1L
            every { consumer.position(second, any<Duration>()) } returnsMany listOf(0L, 0L, 1L)
            val firstRecord = org.apache.kafka.clients.consumer.ConsumerRecord<Any?, Any?>(
                "events", 0, 0L, "first", "value",
            )
            val secondRecord = org.apache.kafka.clients.consumer.ConsumerRecord<Any?, Any?>(
                "events", 1, 0L, "delayed", "value",
            )
            every { consumer.poll(any<Duration>()) } returnsMany listOf(
                ConsumerRecords(mapOf(first to listOf(firstRecord)), emptyMap()),
                ConsumerRecords(emptyMap(), emptyMap()),
                ConsumerRecords(mapOf(second to listOf(secondRecord)), emptyMap()),
            )
            val service = KafkaRecordReaderService(factory)

            // Act
            val records = service.readTopic(
                KafkaAdminController.ReadTopicRequest("events", true, 0, 10, 0, null),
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
            every { factory.createKafkaConsumerForTopic(null, "events") } returns consumer
            val first = TopicPartition("events", 0)
            val second = TopicPartition("events", 1)
            val empty = TopicPartition("events", 2)
            every { consumer.partitionsFor("events") } returns (0..2).map {
                PartitionInfo("events", it, null, emptyArray(), emptyArray())
            }
            every { consumer.beginningOffsets(any<Collection<TopicPartition>>()) } returns
                mapOf(first to 0L, second to 1_980L, empty to 0L)
            every { consumer.endOffsets(any<Collection<TopicPartition>>()) } returns
                mapOf(first to 100_000L, second to 2_000L, empty to 0L)
            every { consumer.position(first, any<Duration>()) } returns 100_000L
            every { consumer.position(second, any<Duration>()) } returns 2_000L
            every { consumer.position(empty, any<Duration>()) } returns 0L
            val firstRecords = (99_951L..99_999L).map {
                ConsumerRecord<Any?, Any?>("events", 0, it, "first", "value")
            }
            val secondRecord = org.apache.kafka.clients.consumer.ConsumerRecord<Any?, Any?>(
                "events", 1, 1_999L, "second", "value",
            )
            every { consumer.poll(any<Duration>()) } returns ConsumerRecords(
                mapOf(first to firstRecords, second to listOf(secondRecord)),
                emptyMap(),
            )
            val service = KafkaRecordReaderService(factory)

            // Act
            val records = service.readTopic(
                KafkaAdminController.ReadTopicRequest("events", true, 0, 50, 0, null, fromEnd = true),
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
                mapOf(0 to end),
                listOf(ConsumerRecord("events", 0, recordOffset, "last", "value")),
                mapOf(0 to beginning),
            )
            val factory = mockk<KafkaClientFactory>()
            every { factory.createKafkaConsumerForTopic(null, "events") } returns consumer

            // Act
            val records = KafkaRecordReaderService(factory).readTopic(
                KafkaAdminController.ReadTopicRequest("events", false, 0, 1, 0, null, fromEnd = true),
            )

            // Assert
            assertEquals(listOf(recordOffset), records.map { it.offset })
            verify(exactly = 1) { consumer.endOffsets(any<Collection<TopicPartition>>()) }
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
            val consumer = consumerWithOffsetGaps(mapOf(0 to 200L), consumerRecords, batchSize = 2)
            val factory = mockk<KafkaClientFactory>()
            every { factory.createKafkaConsumerForTopic(null, "events") } returns consumer

            // Act
            val records = KafkaRecordReaderService(factory).readTopic(
                KafkaAdminController.ReadTopicRequest(
                    "events", false, 0, 3, 0, KafkaAdminController.RecordFilter("match"), fromEnd = true,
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
                mapOf(0 to 1000L, 1 to 20L),
                consumerRecords,
                mapOf(0 to 900L, 1 to 10L),
            )
            val factory = mockk<KafkaClientFactory>()
            every { factory.createKafkaConsumerForTopic(null, "events") } returns consumer

            // Act
            val records = KafkaRecordReaderService(factory).readTopic(
                KafkaAdminController.ReadTopicRequest("events", true, 0, 4, 0, null, fromEnd = true),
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
                mapOf(0 to 100L),
                listOf(
                    ConsumerRecord("events", 0, 91L, "old", "value"),
                    ConsumerRecord("events", 0, 98L, "new", "value"),
                ),
                mapOf(0 to 90L),
            )
            val factory = mockk<KafkaClientFactory>()
            every { factory.createKafkaConsumerForTopic(null, "events") } returns consumer

            // Act
            val records = KafkaRecordReaderService(factory).readTopic(
                KafkaAdminController.ReadTopicRequest("events", false, 0, 4, 0, null, fromEnd = true),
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
                mapOf(0 to 10L),
                listOf(ConsumerRecord("events", 0, 1L, "skip", "value")),
            )
            val factory = mockk<KafkaClientFactory>()
            every { factory.createKafkaConsumerForTopic(null, "events") } returns consumer

            // Act
            val records = KafkaRecordReaderService(factory).readTopic(
                KafkaAdminController.ReadTopicRequest(
                    "events", false, 0, 1, 0, KafkaAdminController.RecordFilter("missing"), fromEnd = true,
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
            every { factory.createKafkaConsumerForTopic(null, "events") } returns consumer
            val partition = TopicPartition("events", 0)
            every { consumer.beginningOffsets(any<Collection<TopicPartition>>()) } returns mapOf(partition to 0L)
            every { consumer.endOffsets(any<Collection<TopicPartition>>()) } returns mapOf(partition to 100L)
            every { consumer.poll(any<Duration>()) } returns ConsumerRecords(emptyMap(), emptyMap())
            val timeouts = mutableListOf<Duration>()
            val timeout = TimeoutException("Position lookup timed out during backfill")
            every { consumer.position(partition, capture(timeouts)) } returns 100L andThenThrows timeout

            // Act
            val exception = assertThrows<ResponseStatusException> {
                KafkaRecordReaderService(factory).readTopic(
                    KafkaAdminController.ReadTopicRequest("events", false, 0, 1, 0, null, fromEnd = true),
                )
            }

            // Assert
            assertEquals(HttpStatus.GATEWAY_TIMEOUT, exception.statusCode)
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
            every { factory.createKafkaConsumerForTopic(null, "events") } returns consumer
            val partition = TopicPartition("events", 0)
            every { consumer.beginningOffsets(any<Collection<TopicPartition>>()) } returns mapOf(partition to 50L)
            every { consumer.endOffsets(any<Collection<TopicPartition>>()) } returns mapOf(partition to 100L)
            every { consumer.poll(any<Duration>()) } returns ConsumerRecords(emptyMap(), emptyMap())
            every { consumer.position(partition, any<Duration>()) } returns 100L
            val service = KafkaRecordReaderService(factory)

            // Act
            val records = service.readTopic(
                KafkaAdminController.ReadTopicRequest("events", false, 0, 10, fromOffset, null),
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
            every { factory.createKafkaConsumerForTopic(null, "events") } returns consumer
            val partition = TopicPartition("events", 0)
            every { consumer.beginningOffsets(any<Collection<TopicPartition>>()) } returns mapOf(partition to 0L)
            every { consumer.endOffsets(any<Collection<TopicPartition>>()) } returns mapOf(partition to 1L)
            every { consumer.position(partition, any<Duration>()) } returns 2L
            val original = org.apache.kafka.clients.consumer.ConsumerRecord<Any?, Any?>(
                "events", 0, 0L, "original", "value",
            )
            val newRecord = org.apache.kafka.clients.consumer.ConsumerRecord<Any?, Any?>(
                "events", 0, 1L, "new", "value",
            )
            every { consumer.poll(any<Duration>()) } returns ConsumerRecords(
                mapOf(partition to listOf(original, newRecord)),
                emptyMap(),
            )
            val service = KafkaRecordReaderService(factory)

            // Act
            val records = service.readTopic(
                KafkaAdminController.ReadTopicRequest("events", false, 0, 10, 0, null),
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
            every { factory.createKafkaConsumerForTopic(null, "events") } returns consumer
            val partition = TopicPartition("events", 2)
            every { consumer.beginningOffsets(any<Collection<TopicPartition>>()) } returns mapOf(partition to 10L)
            every { consumer.endOffsets(any<Collection<TopicPartition>>()) } returns mapOf(partition to 12L)
            every { consumer.poll(any<Duration>()) } returns ConsumerRecords(emptyMap(), emptyMap())
            every { consumer.position(partition, any<Duration>()) } returns 12L
            val service = KafkaRecordReaderService(factory)

            // Act
            service.readTopic(
                KafkaAdminController.ReadTopicRequest("events", false, 2, 50, 0, null, fromEnd = true),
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
            val filtered = filterRecords(null, records)

            // Assert
            assertEquals(records, filtered)
        }

        @Test
        fun `Blank filtertekst lar alle poster passere uendret`() {
            // Arrange
            val records = sampleRecords

            // Act
            val filtered = filterRecords(KafkaAdminController.RecordFilter("  "), records)

            // Assert
            assertEquals(records, filtered)
        }

        @Test
        fun `Null filtertekst lar alle poster passere uendret`() {
            // Arrange
            val records = sampleRecords

            // Act
            val filtered = filterRecords(KafkaAdminController.RecordFilter(null), records)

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
            val filtered = filterRecords(KafkaAdminController.RecordFilter("KeY 123"), records)

            // Assert
            assertEquals(listOf("key123", "key1234"), filtered.map { it.key })
        }

        @Test
        fun `Matcher filtertekst i verdi uten treff i nøkkelen`() {
            // Arrange
            val records = sampleRecords

            // Act
            val filtered = filterRecords(KafkaAdminController.RecordFilter("needle"), records)

            // Assert
            assertEquals(listOf("value needle"), filtered.map { it.value })
        }

        @Test
        fun `Null nøkkel og verdi matcher ikke en ikke-blank filtertekst`() {
            // Arrange
            val records = listOf(sampleRecords[1])

            // Act
            val filtered = filterRecords(KafkaAdminController.RecordFilter("needle"), records)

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
            every { consumer.partitionsFor("events") } returns endOffsets.keys.map {
                PartitionInfo("events", it, null, emptyArray(), emptyArray())
            }
            every { consumer.beginningOffsets(any<Collection<TopicPartition>>()) } returns beginnings
            every { consumer.endOffsets(any<Collection<TopicPartition>>()) } returns ends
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
            KafkaRecord(0, "", "", emptyList(), 123, 123),
            KafkaRecord(0, null, null, emptyList(), 123, 124),
            KafkaRecord(0, "key123", "value123", emptyList(), 123, 125),
            KafkaRecord(0, "key1234", "value needle", emptyList(), 123, 126),
            KafkaRecord(0, "key9876", "value9876", emptyList(), 123, 127),
        )
    }
}
