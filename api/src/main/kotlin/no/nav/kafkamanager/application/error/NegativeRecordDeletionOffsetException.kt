package no.nav.kafkamanager.application.error

class NegativeRecordDeletionOffsetException : RuntimeException("beforeOffset must be non-negative")
