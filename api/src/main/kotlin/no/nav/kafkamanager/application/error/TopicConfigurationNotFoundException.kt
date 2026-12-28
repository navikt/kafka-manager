package no.nav.kafkamanager.application.error

class TopicConfigurationNotFoundException : RuntimeException("Could not find config for topic")
