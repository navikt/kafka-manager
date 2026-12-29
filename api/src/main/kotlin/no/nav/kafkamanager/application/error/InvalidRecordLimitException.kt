package no.nav.kafkamanager.application.error

import no.nav.kafkamanager.application.policy.MAX_KAFKA_RECORDS

class InvalidRecordLimitException : RuntimeException("maxRecords must be between 0 and $MAX_KAFKA_RECORDS")
