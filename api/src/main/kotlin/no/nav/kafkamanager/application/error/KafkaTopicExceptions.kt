package no.nav.kafkamanager.application.error

class TopicConfigurationNotFoundException : RuntimeException("Could not find config for topic")

class KafkaAdminOperationNotSupportedException : RuntimeException("Kafka admin operations are not supported for this topic")

class NegativeRecordDeletionOffsetException : RuntimeException("beforeOffset must be non-negative")

class KafkaRecordDeletionException(
    cause: Exception,
) : RuntimeException("Failed to delete records", cause)
