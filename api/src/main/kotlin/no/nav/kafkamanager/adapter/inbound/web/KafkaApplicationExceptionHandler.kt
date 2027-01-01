package no.nav.kafkamanager.adapter.inbound.web

import no.nav.kafkamanager.application.error.InvalidRecordLimitException
import no.nav.kafkamanager.application.error.KafkaAdminOperationNotSupportedException
import no.nav.kafkamanager.application.error.KafkaRecordDeletionException
import no.nav.kafkamanager.application.error.NegativeConsumerOffsetException
import no.nav.kafkamanager.application.error.NegativeRecordDeletionOffsetException
import no.nav.kafkamanager.application.error.RecordReadTimeoutException
import no.nav.kafkamanager.application.error.TopicConfigurationNotFoundException
import org.slf4j.LoggerFactory
import org.springframework.http.HttpHeaders
import org.springframework.http.HttpStatus
import org.springframework.http.HttpStatusCode
import org.springframework.http.ProblemDetail
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.ExceptionHandler
import org.springframework.web.bind.annotation.RestControllerAdvice
import org.springframework.web.context.request.WebRequest
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler

/**
 * Mapper applikasjonsfeil til RFC 9457 `application/problem+json`.
 *
 * Interne detaljer fra underliggende Kafka-feil eksponeres ikke i responsen.
 */
@RestControllerAdvice
class KafkaApplicationExceptionHandler : ResponseEntityExceptionHandler() {
    private val log = LoggerFactory.getLogger(javaClass)

    override fun handleExceptionInternal(
        exception: Exception,
        body: Any?,
        headers: HttpHeaders,
        statusCode: HttpStatusCode,
        request: WebRequest,
    ): ResponseEntity<Any>? {
        val sanitizedBody = ProblemDetail.forStatusAndDetail(
            statusCode,
            detailForStatus(statusCode),
        )

        return super.handleExceptionInternal(
            exception,
            sanitizedBody,
            headers,
            statusCode,
            request,
        )
    }

    @ExceptionHandler(InvalidRecordLimitException::class)
    fun handleInvalidRecordLimit(exception: InvalidRecordLimitException): ResponseEntity<ProblemDetail> = problem(
        status = HttpStatus.BAD_REQUEST,
        detail = exception.message,
    )

    @ExceptionHandler(TopicConfigurationNotFoundException::class)
    fun handleTopicConfigurationNotFound(exception: TopicConfigurationNotFoundException): ResponseEntity<ProblemDetail> = problem(
        status = HttpStatus.BAD_REQUEST,
        detail = exception.message,
    )

    @ExceptionHandler(KafkaAdminOperationNotSupportedException::class)
    fun handleUnsupportedAdminOperation(exception: KafkaAdminOperationNotSupportedException): ResponseEntity<ProblemDetail> = problem(
        status = HttpStatus.NOT_IMPLEMENTED,
        detail = exception.message,
    )

    @ExceptionHandler(NegativeRecordDeletionOffsetException::class)
    fun handleNegativeRecordDeletionOffset(exception: NegativeRecordDeletionOffsetException): ResponseEntity<ProblemDetail> = problem(
        status = HttpStatus.BAD_REQUEST,
        detail = exception.message,
    )

    @ExceptionHandler(NegativeConsumerOffsetException::class)
    fun handleNegativeConsumerOffset(exception: NegativeConsumerOffsetException): ResponseEntity<ProblemDetail> = problem(
        status = HttpStatus.BAD_REQUEST,
        detail = exception.message,
    )

    @ExceptionHandler(KafkaRecordDeletionException::class)
    fun handleRecordDeletionFailure(exception: KafkaRecordDeletionException): ResponseEntity<ProblemDetail> {
        log.error("Failed to delete records", exception)
        return problem(
            status = HttpStatus.INTERNAL_SERVER_ERROR,
            detail = "Failed to delete records",
        )
    }

    @ExceptionHandler(RecordReadTimeoutException::class)
    fun handleRecordReadTimeout(exception: RecordReadTimeoutException): ResponseEntity<ProblemDetail> = problem(
        status = HttpStatus.GATEWAY_TIMEOUT,
        detail = exception.message,
    )

    private fun problem(
        status: HttpStatus,
        detail: String?,
    ): ResponseEntity<ProblemDetail> = ResponseEntity
        .status(status)
        .body(ProblemDetail.forStatusAndDetail(status, detail.orEmpty()))

    private fun detailForStatus(status: HttpStatusCode): String = when (status.value()) {
        HttpStatus.BAD_REQUEST.value() -> "Forespørselen inneholder ugyldige data"
        HttpStatus.NOT_FOUND.value() -> "Ressursen finnes ikke"
        else -> "Forespørselen kunne ikke behandles"
    }
}
