package no.nav.kafkamanager.application.error

class NegativeConsumerOffsetException : RuntimeException("offset must be non-negative")
