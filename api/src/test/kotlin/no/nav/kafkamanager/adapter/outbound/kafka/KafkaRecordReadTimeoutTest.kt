package no.nav.kafkamanager.adapter.outbound.kafka

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.FunSpec
import io.kotest.datatest.withData
import io.kotest.matchers.booleans.shouldBeTrue
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeSameInstanceAs
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import java.time.Duration
import no.nav.kafkamanager.application.error.RecordReadTimeoutException
import no.nav.kafkamanager.application.query.ReadTopicQuery
import org.apache.kafka.clients.consumer.ConsumerRecords
import org.apache.kafka.clients.consumer.KafkaConsumer
import org.apache.kafka.common.PartitionInfo
import org.apache.kafka.common.TopicPartition
import org.apache.kafka.common.errors.TimeoutException

class KafkaRecordReadTimeoutTest : FunSpec({
    context("Tidsbudsjett for lesing av topics") {
        test("Begrenser hvert posisjonsoppslag til gjenværende tidsbudsjett") {
            // Arrange
            val first = TopicPartition("events", 0)
            val second = TopicPartition("events", 1)
            val consumer = consumerWithOffsets(first, second)
            every { consumer.position(any()) } returns 1L
            val timeouts = mutableListOf<Duration>()
            every { consumer.position(any(), capture(timeouts)) } returns 1L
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
            records.isEmpty().shouldBeTrue()
            timeouts.size shouldBe 2
            (timeouts.all { !it.isNegative && !it.isZero && it <= Duration.ofSeconds(30) }).shouldBeTrue()
            (timeouts[1] < timeouts[0]).shouldBeTrue()
            verify(exactly = 0) { consumer.position(any()) }
            verify { consumer.close() }
        }

        test("Returnerer gateway timeout når posisjonsoppslaget overskrider tidsbudsjettet") {
            // Arrange
            val partition = TopicPartition("events", 0)
            val consumer = consumerWithOffsets(partition)
            every { consumer.position(partition) } returns 1L
            val timeout = TimeoutException("Position lookup timed out")
            every { consumer.position(partition, any<Duration>()) } throws timeout
            val service = KafkaRecordReadAdapter(factoryFor(consumer))

            // Act
            val exception = shouldThrow<RecordReadTimeoutException> {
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
            exception.cause shouldBeSameInstanceAs timeout
            verify(exactly = 0) { consumer.position(partition) }
            verify { consumer.close() }
        }

        test("Deler tidsbudsjettet mellom oppslagene før lesing og selve lesingen") {
            // Arrange
            val consumer = mockk<KafkaConsumer<Any?, Any?>>(relaxed = true)
            val factory = factoryFor(consumer)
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
            timeouts.size shouldBe 4
            (timeouts.first() <= Duration.ofSeconds(30)).shouldBeTrue()
            (timeouts.zipWithNext().all { [previous, next] -> next < previous }).shouldBeTrue()
            verify { consumer.close() }
        }

        withData("partitionsFor", "beginningOffsets", "endOffsets") { failingLookup ->
            test("Returnerer gateway timeout når et oppslag før lesing overskrider tidsbudsjettet") {
                // Arrange
                val partition = TopicPartition("events", 0)
                val consumer = consumerWithOffsets(partition)
                val timeout = TimeoutException("Lookup timed out")
                when (failingLookup) {
                    "partitionsFor" -> every { consumer.partitionsFor("events", any<Duration>()) } throws timeout
                    "beginningOffsets" ->
                        every { consumer.beginningOffsets(any<Collection<TopicPartition>>(), any<Duration>()) } throws timeout

                    "endOffsets" ->
                        every { consumer.endOffsets(any<Collection<TopicPartition>>(), any<Duration>()) } throws timeout

                    else -> error("Ukjent oppslag: $failingLookup")
                }
                val service = KafkaRecordReadAdapter(factoryFor(consumer))

                // Act
                val exception = shouldThrow<RecordReadTimeoutException> {
                    service.readTopic(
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
                exception.cause shouldBeSameInstanceAs timeout
                verify(exactly = 0) { consumer.poll(any<Duration>()) }
                verify { consumer.close() }
            }
        }

        test("Beholder tidsbudsjettet og returnerer gateway timeout under bakoversøk") {
            // Arrange
            val partition = TopicPartition("events", 0)
            val consumer = consumerWithOffsets(partition, endOffset = 100L)
            val timeouts = mutableListOf<Duration>()
            val timeout = TimeoutException("Position lookup timed out during backfill")
            every { consumer.position(partition, capture(timeouts)) } returns 100L andThenThrows timeout
            val service = KafkaRecordReadAdapter(factoryFor(consumer))

            // Act
            val exception = shouldThrow<RecordReadTimeoutException> {
                service.readTopic(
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
            exception.cause shouldBeSameInstanceAs timeout
            timeouts.size shouldBe 2
            (timeouts.all { !it.isNegative && !it.isZero && it <= Duration.ofSeconds(30) }).shouldBeTrue()
            (timeouts[1] < timeouts[0]).shouldBeTrue()
            verify { consumer.seek(partition, 98L) }
            verify { consumer.close() }
        }
    }
})
