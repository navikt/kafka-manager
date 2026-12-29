package no.nav.kafkamanager.adapter.outbound.kafka

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.booleans.shouldBeTrue
import io.kotest.matchers.types.shouldBeSameInstanceAs
import io.mockk.mockk
import io.mockk.verify
import no.nav.kafkamanager.application.error.RecordReadTimeoutException
import org.apache.kafka.common.errors.TimeoutException
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours
import kotlin.time.toJavaDuration

class ReadDeadlineTest :
    FunSpec({
        context("Gjenværende tid") {
            test("Gir positiv gjenværende tid før fristen") {
                // Arrange
                val timeout = 1.hours
                val deadline = ReadDeadline(timeout)

                // Act
                val remaining = deadline.remaining()

                // Assert
                (remaining > Duration.ZERO && remaining <= timeout).shouldBeTrue()
            }

            test("Kaster tidsavbrudd når fristen er ute") {
                // Arrange
                val deadline = ReadDeadline(Duration.ZERO)

                // Act / Assert
                shouldThrow<RecordReadTimeoutException> { deadline.remaining() }
            }
        }

        context("Kafka-kall med gjenværende tid") {
            test("Gir Kafka-kallet gjenværende tid og returnerer resultatet") {
                // Arrange
                val timeout = 1.hours
                val deadline = ReadDeadline(timeout)
                val expected = Any()

                // Act
                val result = deadline.withRemaining { remaining ->
                    (!remaining.isZero && !remaining.isNegative && remaining <= timeout.toJavaDuration()).shouldBeTrue()
                    expected
                }

                // Assert
                result shouldBeSameInstanceAs expected
            }

            test("Kaller ikke Kafka når fristen er ute") {
                // Arrange
                val deadline = ReadDeadline(Duration.ZERO)
                val kafkaCall = mockk<(java.time.Duration) -> Unit>()

                // Act
                shouldThrow<RecordReadTimeoutException> {
                    deadline.withRemaining(kafkaCall)
                }

                // Assert
                verify(exactly = 0) { kafkaCall.invoke(any()) }
            }

            test("Beholder tidsavbruddet fra Kafka som årsak") {
                // Arrange
                val deadline = ReadDeadline(1.hours)
                val kafkaTimeout = TimeoutException("Timed out")

                // Act
                val exception = shouldThrow<RecordReadTimeoutException> {
                    deadline.withRemaining { throw kafkaTimeout }
                }

                // Assert
                exception.cause shouldBeSameInstanceAs kafkaTimeout
            }
        }
    })
