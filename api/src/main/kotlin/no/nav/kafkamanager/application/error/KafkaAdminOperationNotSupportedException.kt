package no.nav.kafkamanager.application.error

class KafkaAdminOperationNotSupportedException : RuntimeException("Kafka admin operations are not supported for this topic")
