package no.nav.kafkamanager.application.service

import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import no.nav.kafkamanager.application.error.InvalidRecordLimitException
import no.nav.kafkamanager.application.port.outbound.KafkaRecordReadPort
import no.nav.kafkamanager.application.query.ReadTopicQuery
import no.nav.kafkamanager.domain.KafkaRecord
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource

/** Tester at lesetjenesten videresender forespørselen til utporten. */
class KafkaRecordReaderServiceTest {
    private val port = mockk<KafkaRecordReadPort>()
    private val service = KafkaRecordReaderService(port)

    @Test
    fun `Videresender leseforespørselen til Kafka-porten`() {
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
        assertEquals(records, result)
        verify(exactly = 1) { port.readTopic(query) }
    }

    @ParameterizedTest
    @ValueSource(ints = [0, 100])
    fun `Godtar begge grensene for maksimalt antall poster`(maxRecords: Int) {
        // Arrange
        val query = query(maxRecords)
        every { port.readTopic(query) } returns emptyList()

        // Act
        val result = service.readTopic(query)

        // Assert
        assertEquals(emptyList<KafkaRecord>(), result)
        verify(exactly = 1) { port.readTopic(query) }
    }

    @ParameterizedTest
    @ValueSource(ints = [-1, 101])
    fun `Avviser antall poster utenfor grensene før porten kalles`(maxRecords: Int) {
        // Arrange
        val query = query(maxRecords)

        // Act
        assertThrows<InvalidRecordLimitException> {
            service.readTopic(query)
        }

        // Assert
        verify(exactly = 0) { port.readTopic(any()) }
    }

    @Test
    fun `Propagerer feil fra Kafka-porten uendret`() {
        // Arrange
        val query = query(maxRecords = 25)
        val failure = IllegalStateException("synthetic read failure")
        every { port.readTopic(query) } throws failure

        // Act
        val exception = assertThrows<IllegalStateException> {
            service.readTopic(query)
        }

        // Assert
        assertSame(failure, exception)
        verify(exactly = 1) { port.readTopic(query) }
    }

    private fun query(maxRecords: Int) = ReadTopicQuery(
        topicName = "events",
        topicAllPartitions = false,
        topicPartition = 0,
        maxRecords = maxRecords,
        fromOffset = 0,
        filter = null,
    )
}
