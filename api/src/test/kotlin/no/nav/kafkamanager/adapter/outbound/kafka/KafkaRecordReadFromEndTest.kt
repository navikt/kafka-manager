package no.nav.kafkamanager.adapter.outbound.kafka

import io.kotest.assertions.withClue
import io.kotest.core.spec.style.FunSpec
import io.kotest.datatest.withData
import io.kotest.matchers.booleans.shouldBeTrue
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import java.time.Duration
import no.nav.kafkamanager.application.query.ReadTopicQuery
import no.nav.kafkamanager.application.query.RecordFilter
import org.apache.kafka.clients.consumer.ConsumerRecord
import org.apache.kafka.clients.consumer.ConsumerRecords
import org.apache.kafka.clients.consumer.KafkaConsumer
import org.apache.kafka.common.PartitionInfo
import org.apache.kafka.common.TopicPartition

class KafkaRecordReadFromEndTest : FunSpec({
    context("Lesing fra slutten av topics") {
        test("Leser fra slutten med separate offsetter og respekterer lagrede startoffsetter") {
            // Arrange
            val consumer = mockk<KafkaConsumer<Any?, Any?>>(relaxed = true)
            val factory = factoryFor(consumer)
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
            records.map { it.key }.toSet() shouldBe setOf("first", "second")
            records.size shouldBe 50
            verify { consumer.seek(first, 99_950L) }
            verify { consumer.seek(second, 1_980L) }
            verify { consumer.seek(empty, 0L) }
            verify(exactly = 1) { consumer.poll(any<Duration>()) }
            verify { consumer.pause(match { empty in it }) }
            verify { consumer.close() }
        }

        withData(
            nameFn = { [beginning, end, recordOffset] -> "$beginning, $end, $recordOffset" },
            Triple(0L, 100L, 98L),
            Triple(900L, 1000L, 940L),
            Triple(0L, Long.MAX_VALUE, 0L),
        ) { [beginning, end, recordOffset] ->
            test("Finner siste synlige post selv om de siste offsettene er hull") {
                // Arrange
                val partition = TopicPartition("events", 0)
                val consumer = consumerWithOffsetGaps(
                    endOffsets = mapOf(0 to end),
                    records = listOf(ConsumerRecord("events", 0, recordOffset, "last", "value")),
                    beginningOffsets = mapOf(0 to beginning),
                )
                val factory = factoryFor(consumer)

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
                records.map { it.offset } shouldBe listOf(recordOffset)
                verify(exactly = 1) { consumer.endOffsets(any<Collection<TopicPartition>>(), any<Duration>()) }
                verify(exactly = 0) { consumer.seek(partition, match<Long> { it < beginning }) }
                verify { consumer.close() }
            }
        }

        test("Beholder de nyeste filtrerte postene uten duplikater over flere vinduer og poller") {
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
            val factory = factoryFor(consumer)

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
            records.map { it.offset }.sorted() shouldBe listOf(186L, 187L, 198L)
            verify { consumer.close() }
        }

        test("Søker bakover i hver partisjon og gjenopptar pausede partisjoner") {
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
            val factory = factoryFor(consumer)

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
            records.map { it.key }.toSet() shouldBe setOf("first-old", "first-new", "second-old", "second-new")
            records.size shouldBe 4
            verify { consumer.resume(match { first in it }) }
            verify { consumer.resume(match { second in it }) }
            verify(exactly = 0) { consumer.seek(first, match<Long> { it < 900L }) }
            verify(exactly = 0) { consumer.seek(second, match<Long> { it < 10L }) }
            verify { consumer.close() }
        }

        test("Returnerer tilgjengelige poster og stopper ved starten når maksimum ikke kan fylles") {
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
            val factory = factoryFor(consumer)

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
            records.map { it.offset }.sorted() shouldBe listOf(91L, 98L)
            verify { consumer.seek(partition, 90L) }
            verify { consumer.close() }
        }

        test("Stopper ved starten når ingen poster matcher filteret") {
            // Arrange
            val partition = TopicPartition("events", 0)
            val consumer = consumerWithOffsetGaps(
                endOffsets = mapOf(0 to 10L),
                records = listOf(ConsumerRecord("events", 0, 1L, "skip", "value")),
            )
            val factory = factoryFor(consumer)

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
            records.isEmpty().shouldBeTrue()
            verify { consumer.seek(partition, 0L) }
            verify { consumer.close() }
        }

        test("Leser fra slutten av en kort enkeltpartisjon uten å søke før starten") {
            // Arrange
            val consumer = mockk<KafkaConsumer<Any?, Any?>>(relaxed = true)
            val factory = factoryFor(consumer)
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
    }
})

private fun consumerWithOffsetGaps(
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
        withClue("Leseren må gjøre fremgang mellom pollene") { (++polls <= 200).shouldBeTrue() }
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
