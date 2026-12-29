package no.nav.kafkamanager.config

import no.nav.kafkamanager.application.policy.KafkaTopicConfiguration
import org.springframework.boot.context.properties.EnableConfigurationProperties
import org.springframework.cache.annotation.EnableCaching
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import tools.jackson.databind.ObjectMapper
import tools.jackson.module.kotlin.readValue

@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(EnvironmentProperties::class)
@EnableCaching(proxyTargetClass = true)
class ApplicationConfig {
    @Bean
    fun appConfig(
        properties: EnvironmentProperties,
        objectMapper: ObjectMapper,
    ): AppConfig = objectMapper.readValue<AppConfig>(properties.appConfigJson)

    @Bean
    fun kafkaTopicConfiguration(appConfig: AppConfig) = KafkaTopicConfiguration(appConfig.topics)
}
