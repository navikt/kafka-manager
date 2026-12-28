package no.nav.kafkamanager.application.policy

import no.nav.kafkamanager.application.error.KafkaAdminOperationNotSupportedException
import no.nav.kafkamanager.application.error.TopicConfigurationNotFoundException
import no.nav.kafkamanager.config.AppConfig
import no.nav.kafkamanager.domain.TopicConfig
import no.nav.kafkamanager.domain.TopicLocation

class KafkaTopicConfiguration(
    private val appConfig: AppConfig,
) {
    fun findTopicConfigOrThrow(topicName: String): TopicConfig = appConfig.topics.find { it.name == topicName }
        ?: throw TopicConfigurationNotFoundException()

    fun validateKafkaAdminTopic(topicName: String): TopicConfig {
        val topicConfig = findTopicConfigOrThrow(topicName)
        if (topicConfig.location != TopicLocation.AIVEN) {
            throw KafkaAdminOperationNotSupportedException()
        }
        return topicConfig
    }
}
