package no.nav.kafkamanager.config

import no.nav.kafkamanager.application.ApplicationService
import no.nav.kafkamanager.application.policy.KafkaTopicConfiguration
import no.nav.kafkamanager.application.service.KafkaRecordReaderService
import org.springframework.boot.context.properties.EnableConfigurationProperties
import org.springframework.cache.annotation.EnableCaching
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.ComponentScan
import org.springframework.context.annotation.Configuration
import org.springframework.context.annotation.FilterType
import tools.jackson.databind.ObjectMapper
import tools.jackson.module.kotlin.readValue

@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(EnvironmentProperties::class)
@EnableCaching(proxyTargetClass = true)
// Skanner application-tjenester via en nøytral marker-annotasjon i stedet for @Service,
// slik at application-laget holder seg Spring-fritt og vi unngår manuell @Bean-wiring.
@ComponentScan(
    basePackageClasses = [KafkaRecordReaderService::class],
    useDefaultFilters = false,
    includeFilters = [
        ComponentScan.Filter(
            type = FilterType.ANNOTATION,
            classes = [ApplicationService::class],
        ),
    ],
)
class ApplicationConfig {
    @Bean
    fun appConfig(
        properties: EnvironmentProperties,
        objectMapper: ObjectMapper,
    ): AppConfig = objectMapper.readValue<AppConfig>(properties.appConfigJson)

    @Bean
    fun kafkaTopicConfiguration(appConfig: AppConfig) = KafkaTopicConfiguration(appConfig.topics)
}
