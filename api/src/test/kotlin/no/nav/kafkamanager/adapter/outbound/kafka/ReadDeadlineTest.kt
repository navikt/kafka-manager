package no.nav.kafkamanager.adapter.outbound.kafka

import no.nav.kafkamanager.application.error.RecordReadTimeoutException
import org.apache.kafka.common.errors.TimeoutException
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours
import kotlin.time.toJavaDuration

class ReadDeadlineTest {
    @Nested
    inner class Remaining {
        @Test
        fun `Gir positiv gjenværende tid før fristen`() {
            // Arrange
            val timeout = 1.hours
            val deadline = ReadDeadline(timeout)

            // Act
            val remaining = deadline.remaining()

            // Assert
            assertTrue(remaining > Duration.ZERO && remaining <= timeout)
        }

        @Test
        fun `Kaster tidsavbrudd når fristen er ute`() {
            // Arrange
            val deadline = ReadDeadline(Duration.ZERO)

            // Act / Assert
            assertThrows<RecordReadTimeoutException> { deadline.remaining() }
        }
    }

    @Nested
    inner class WithRemaining {
        @Test
        fun `Gir Kafka-kallet gjenværende tid og returnerer resultatet`() {
            // Arrange
            val timeout = 1.hours
            val deadline = ReadDeadline(timeout)
            val expected = Any()

            // Act
            val result = deadline.withRemaining { remaining ->
                assertTrue(!remaining.isZero && !remaining.isNegative && remaining <= timeout.toJavaDuration())
                expected
            }

            // Assert
            assertSame(expected, result)
        }

        @Test
        fun `Kaller ikke Kafka når fristen er ute`() {
            // Arrange
            val deadline = ReadDeadline(Duration.ZERO)
            var called = false

            // Act
            assertThrows<RecordReadTimeoutException> {
                deadline.withRemaining { called = true }
            }

            // Assert
            assertFalse(called)
        }

        @Test
        fun `Beholder tidsavbruddet fra Kafka som årsak`() {
            // Arrange
            val deadline = ReadDeadline(1.hours)
            val kafkaTimeout = TimeoutException("Timed out")

            // Act
            val exception = assertThrows<RecordReadTimeoutException> {
                deadline.withRemaining { throw kafkaTimeout }
            }

            // Assert
            assertSame(kafkaTimeout, exception.cause)
        }
    }
}
