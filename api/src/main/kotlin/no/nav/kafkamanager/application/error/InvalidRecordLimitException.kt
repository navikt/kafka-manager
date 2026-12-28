package no.nav.kafkamanager.application.error

class InvalidRecordLimitException : RuntimeException("maxRecords must be between 0 and 100")
