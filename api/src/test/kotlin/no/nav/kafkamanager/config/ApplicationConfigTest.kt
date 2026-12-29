package no.nav.kafkamanager.config

import io.mockk.mockk
import no.nav.kafkamanager.application.model.AvailableTopic
import no.nav.kafkamanager.application.policy.KafkaTopicConfiguration
import no.nav.kafkamanager.application.port.outbound.ConsumerGroupPort
import no.nav.kafkamanager.application.port.outbound.KafkaRecordReadPort
import no.nav.kafkamanager.application.port.outbound.KafkaTopicOperationsPort
import no.nav.kafkamanager.application.service.KafkaTopicOperationsService
import no.nav.kafkamanager.domain.DeserializerType
import no.nav.kafkamanager.domain.TopicConfig
import no.nav.kafkamanager.domain.TopicLocation
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.springframework.boot.autoconfigure.AutoConfigurations
import org.springframework.boot.jackson.autoconfigure.JacksonAutoConfiguration
import org.springframework.boot.test.context.runner.ApplicationContextRunner
import org.springframework.cache.CacheManager
import org.springframework.cache.concurrent.ConcurrentMapCacheManager
import java.util.function.Supplier

/** Tester at topic-konfigurasjonen i JSON når frem til applikasjonslaget. */
class ApplicationConfigTest {
    @Test
    fun `Leser topics fra JSON og gjør dem tilgjengelige for applikasjonslaget`() {
        // Arrange
        val contextRunner = ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(JacksonAutoConfiguration::class.java))
            .withUserConfiguration(ApplicationConfig::class.java)
            .withBean(CacheManager::class.java, Supplier { ConcurrentMapCacheManager() })
            .withBean(ConsumerGroupPort::class.java, Supplier { mockk<ConsumerGroupPort>() })
            .withBean(KafkaRecordReadPort::class.java, Supplier { mockk<KafkaRecordReadPort>() })
            .withBean(KafkaTopicOperationsPort::class.java, Supplier { mockk<KafkaTopicOperationsPort>() })
            .withPropertyValues("app.env.app-config-json=$TOPICS_JSON")

        contextRunner.run { context ->
            // Act
            val configuredTopics = context.getBean(KafkaTopicConfiguration::class.java).topics
            val availableTopics = context.getBean(KafkaTopicOperationsService::class.java).getAvailableTopics()

            // Assert
            assertEquals(
                listOf(
                    TopicConfig(
                        name = "aiven-topic",
                        location = TopicLocation.AIVEN,
                        keyDeserializerType = DeserializerType.STRING,
                        valueDeserializerType = DeserializerType.AVRO,
                        isolationLevel = "read_committed",
                    ),
                    TopicConfig(
                        name = "on-prem-topic",
                        location = TopicLocation.ON_PREM,
                        keyDeserializerType = DeserializerType.LONG,
                        valueDeserializerType = DeserializerType.STRING,
                        isolationLevel = null,
                    ),
                ),
                configuredTopics,
            )
            assertEquals(
                listOf(
                    AvailableTopic("aiven-topic", supportsRecordDeletion = true),
                    AvailableTopic("on-prem-topic", supportsRecordDeletion = false),
                ),
                availableTopics,
            )
        }
    }

    private companion object {
        // isolationLevel er utelatt for on-prem-topicet fordi feltet er valgfritt.
        val TOPICS_JSON = """
            {
              "topics": [
                {
                  "name": "aiven-topic",
                  "location": "AIVEN",
                  "keyDeserializerType": "STRING",
                  "valueDeserializerType": "AVRO",
                  "isolationLevel": "read_committed"
                },
                {
                  "name": "on-prem-topic",
                  "location": "ON_PREM",
                  "keyDeserializerType": "LONG",
                  "valueDeserializerType": "STRING"
                }
              ]
            }
        """.trimIndent()
    }
}
