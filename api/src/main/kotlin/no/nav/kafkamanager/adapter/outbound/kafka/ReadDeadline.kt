package no.nav.kafkamanager.adapter.outbound.kafka

import no.nav.kafkamanager.application.error.RecordReadTimeoutException
import org.apache.kafka.common.errors.TimeoutException
import kotlin.time.Duration
import kotlin.time.TimeSource
import kotlin.time.toJavaDuration

/** Felles tidsfrist for alle Kafka-kall i én leseforespørsel. Fristen løper fra objektet opprettes. */
internal class ReadDeadline(timeout: Duration) {
    private val expiresAt = TimeSource.Monotonic.markNow() + timeout

    /** Beregner gjenværende tid mot den monotone klokken og avbryter med HTTP 504 når fristen er ute. */
    fun remaining(): Duration {
        val remaining = -expiresAt.elapsedNow()
        if (remaining <= Duration.ZERO) {
            throw RecordReadTimeoutException()
        }
        return remaining
    }

    /** Gir Kafka-kallet gjenværende tid, og oversetter tidsavbrudd fra Kafka til HTTP 504. */
    fun <T> withRemaining(kafkaCall: (java.time.Duration) -> T): T = try {
        kafkaCall(remaining().toJavaDuration())
    } catch (e: TimeoutException) {
        throw RecordReadTimeoutException(e)
    }
}
