package no.nav.kafkamanager.application.error

class RecordReadTimeoutException(
    cause: Throwable? = null,
) : RuntimeException("Timed out reading Kafka records", cause)
