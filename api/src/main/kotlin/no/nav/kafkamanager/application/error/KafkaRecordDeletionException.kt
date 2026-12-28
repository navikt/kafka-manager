package no.nav.kafkamanager.application.error

class KafkaRecordDeletionException(
    cause: Exception,
) : RuntimeException("Failed to delete records", cause)
