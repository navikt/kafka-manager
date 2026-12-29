package no.nav.kafkamanager.application.service

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.StringSpec
import io.kotest.datatest.withData
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeSameInstanceAs
import io.mockk.clearMocks
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import no.nav.kafkamanager.application.error.InvalidRecordLimitException
import no.nav.kafkamanager.application.port.outbound.KafkaRecordReadPort
import no.nav.kafkamanager.application.query.ReadTopicQuery
import no.nav.kafkamanager.domain.KafkaRecord

/** Tester at lesetjenesten videresender forespørselen til utporten. */
class KafkaRecordReaderServiceTest :
    StringSpec({
        val port = mockk<KafkaRecordReadPort>()
        val service = KafkaRecordReaderService(port)

        beforeEach { clearMocks(port) }

        "Videresender leseforespørselen til Kafka-porten" {
            // Arrange
            val query = ReadTopicQuery(
                topicName = "events",
                topicAllPartitions = true,
                topicPartition = 0,
                maxRecords = 25,
                fromOffset = 0,
                filter = null,
                fromEnd = true,
            )
            val records = listOf(
                KafkaRecord(
                    partition = 1,
                    key = "key",
                    value = "value",
                    headers = emptyList(),
                    timestamp = 1,
                    offset = 7,
                ),
            )
            every { port.readTopic(query) } returns records

            // Act
            val result = service.readTopic(query)

            // Assert
            result shouldBe records
            verify(exactly = 1) { port.readTopic(query) }
        }

        withData(nameFn = { "Godtar begge grensene for maksimalt antall poster ($it)" }, 0, 100) { maxRecords ->
            // Arrange
            val query = query(maxRecords)
            every { port.readTopic(query) } returns emptyList()

            // Act
            val result = service.readTopic(query)

            // Assert
            result shouldBe emptyList()
            verify(exactly = 1) { port.readTopic(query) }
        }

        withData(nameFn = { "Avviser antall poster utenfor grensene før porten kalles ($it)" }, -1, 101) { maxRecords ->
            // Arrange
            val query = query(maxRecords)

            // Act
            shouldThrow<InvalidRecordLimitException> {
                service.readTopic(query)
            }

            // Assert
            verify(exactly = 0) { port.readTopic(any()) }
        }

        "Propagerer feil fra Kafka-porten uendret" {
            // Arrange
            val query = query(maxRecords = 25)
            val failure = IllegalStateException("synthetic read failure")
            every { port.readTopic(query) } throws failure

            // Act
            val exception = shouldThrow<IllegalStateException> {
                service.readTopic(query)
            }

            // Assert
            exception shouldBeSameInstanceAs failure
            verify(exactly = 1) { port.readTopic(query) }
        }
    }) {
    private companion object {
        fun query(maxRecords: Int) = ReadTopicQuery(
            topicName = "events",
            topicAllPartitions = false,
            topicPartition = 0,
            maxRecords = maxRecords,
            fromOffset = 0,
            filter = null,
        )
    }
}
