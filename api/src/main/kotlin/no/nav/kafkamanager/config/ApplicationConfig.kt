package no.nav.kafkamanager.config

import no.nav.kafkamanager.application.policy.KafkaTopicConfiguration
import no.nav.kafkamanager.application.port.outbound.ConsumerGroupPort
import no.nav.kafkamanager.application.port.outbound.KafkaRecordReadPort
import no.nav.kafkamanager.application.port.outbound.KafkaTopicOperationsPort
import no.nav.kafkamanager.application.service.KafkaConsumerGroupLookupService
import no.nav.kafkamanager.application.service.KafkaConsumerGroupService
import no.nav.kafkamanager.application.service.KafkaRecordReaderService
import no.nav.kafkamanager.application.service.KafkaTopicOperationsService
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
    fun kafkaTopicConfiguration(appConfig: AppConfig) = KafkaTopicConfiguration(appConfig)

    @Bean
    fun kafkaConsumerGroupLookupService(consumerGroupPort: ConsumerGroupPort) = KafkaConsumerGroupLookupService(consumerGroupPort)

    @Bean
    fun kafkaConsumerGroupService(
        kafkaTopicConfiguration: KafkaTopicConfiguration,
        consumerGroupPort: ConsumerGroupPort,
        kafkaConsumerGroupLookupService: KafkaConsumerGroupLookupService,
    ) = KafkaConsumerGroupService(
        kafkaTopicConfiguration = kafkaTopicConfiguration,
        consumerGroupPort = consumerGroupPort,
        kafkaConsumerGroupLookupService = kafkaConsumerGroupLookupService,
    )

    @Bean
    fun kafkaTopicOperationsService(
        kafkaTopicOperationsPort: KafkaTopicOperationsPort,
        appConfig: AppConfig,
    ) = KafkaTopicOperationsService(
        kafkaTopicOperationsPort = kafkaTopicOperationsPort,
        appConfig = appConfig,
    )

    @Bean
    fun kafkaRecordReaderService(kafkaRecordReadPort: KafkaRecordReadPort) = KafkaRecordReaderService(kafkaRecordReadPort)
}
