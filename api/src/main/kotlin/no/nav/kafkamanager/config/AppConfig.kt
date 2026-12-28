package no.nav.kafkamanager.config

import no.nav.kafkamanager.domain.TopicConfig

data class AppConfig(
    val topics: List<TopicConfig>,
)
