package no.nav.kafkamanager.adapter.outbound.kafka

import io.confluent.kafka.serializers.KafkaAvroDeserializer
import io.confluent.kafka.serializers.KafkaAvroSerializerConfig
import no.nav.common.kafka.util.KafkaEnvironmentVariables.KAFKA_BROKERS
import no.nav.common.kafka.util.KafkaEnvironmentVariables.KAFKA_CREDSTORE_PASSWORD
import no.nav.common.kafka.util.KafkaEnvironmentVariables.KAFKA_KEYSTORE_PATH
import no.nav.common.kafka.util.KafkaEnvironmentVariables.KAFKA_SCHEMA_REGISTRY
import no.nav.common.kafka.util.KafkaEnvironmentVariables.KAFKA_SCHEMA_REGISTRY_PASSWORD
import no.nav.common.kafka.util.KafkaEnvironmentVariables.KAFKA_SCHEMA_REGISTRY_USER
import no.nav.common.kafka.util.KafkaEnvironmentVariables.KAFKA_TRUSTSTORE_PATH
import no.nav.common.kafka.util.KafkaPropertiesBuilder
import no.nav.common.utils.Credentials
import no.nav.kafkamanager.domain.DeserializerType
import no.nav.kafkamanager.domain.KafkaRecordLimits
import org.apache.kafka.clients.CommonClientConfigs.BOOTSTRAP_SERVERS_CONFIG
import org.apache.kafka.clients.CommonClientConfigs.SECURITY_PROTOCOL_CONFIG
import org.apache.kafka.clients.consumer.ConsumerConfig.ISOLATION_LEVEL_CONFIG
import org.apache.kafka.clients.consumer.ConsumerConfig.KEY_DESERIALIZER_CLASS_CONFIG
import org.apache.kafka.clients.consumer.ConsumerConfig.MAX_POLL_RECORDS_CONFIG
import org.apache.kafka.clients.consumer.ConsumerConfig.VALUE_DESERIALIZER_CLASS_CONFIG
import org.apache.kafka.common.config.SslConfigs.SSL_KEYSTORE_LOCATION_CONFIG
import org.apache.kafka.common.config.SslConfigs.SSL_KEYSTORE_PASSWORD_CONFIG
import org.apache.kafka.common.config.SslConfigs.SSL_TRUSTSTORE_LOCATION_CONFIG
import org.apache.kafka.common.config.SslConfigs.SSL_TRUSTSTORE_PASSWORD_CONFIG
import org.apache.kafka.common.serialization.DoubleDeserializer
import org.apache.kafka.common.serialization.FloatDeserializer
import org.apache.kafka.common.serialization.IntegerDeserializer
import org.apache.kafka.common.serialization.LongDeserializer
import org.apache.kafka.common.serialization.ShortDeserializer
import org.apache.kafka.common.serialization.StringDeserializer
import org.apache.kafka.common.serialization.UUIDDeserializer
import org.springframework.core.env.Environment
import org.springframework.stereotype.Component
import java.util.Properties

@Component
class KafkaPropertiesFactory(
    private val environment: Environment,
) {
    fun createOnPremConsumerProperties(
        kafkaBrokerUrl: String,
        credentials: Credentials,
        schemaRegistryUrl: String?,
        keyDeserializerType: DeserializerType,
        valueDeserializerType: DeserializerType,
        isolationLevel: String,
    ): Properties {
        val builder = KafkaPropertiesBuilder
            .consumerBuilder()
            .withBaseProperties()
            .withProp(ISOLATION_LEVEL_CONFIG, isolationLevel)
            .withProp(MAX_POLL_RECORDS_CONFIG, KafkaRecordLimits.MAX_KAFKA_RECORDS)
            .withBrokerUrl(kafkaBrokerUrl)
            .withOnPremAuth(credentials.username, credentials.password)
            .withProp(KEY_DESERIALIZER_CLASS_CONFIG, findDeserializer(keyDeserializerType).name)
            .withProp(VALUE_DESERIALIZER_CLASS_CONFIG, findDeserializer(valueDeserializerType).name)

        schemaRegistryUrl
            ?.takeIf { it.isNotBlank() }
            ?.let {
                builder.withProp(
                    KafkaAvroSerializerConfig.SCHEMA_REGISTRY_URL_CONFIG,
                    it,
                )
            }

        return builder.build()
    }

    fun createAivenConsumerProperties(
        keyDeserializerType: DeserializerType,
        valueDeserializerType: DeserializerType,
        isolationLevel: String,
    ): Properties {
        val schemaRegistryUrl = environment.getRequiredProperty(KAFKA_SCHEMA_REGISTRY)
        val schemaRegistryUsername = environment.getRequiredProperty(KAFKA_SCHEMA_REGISTRY_USER)
        val schemaRegistryPassword = environment.getRequiredProperty(KAFKA_SCHEMA_REGISTRY_PASSWORD)

        return KafkaPropertiesBuilder
            .consumerBuilder()
            .withBaseProperties()
            .withProp(MAX_POLL_RECORDS_CONFIG, KafkaRecordLimits.MAX_KAFKA_RECORDS)
            .withAivenBrokerUrl()
            .withAivenAuth()
            .withProp(ISOLATION_LEVEL_CONFIG, isolationLevel)
            .withProp(KEY_DESERIALIZER_CLASS_CONFIG, findDeserializer(keyDeserializerType).name)
            .withProp(VALUE_DESERIALIZER_CLASS_CONFIG, findDeserializer(valueDeserializerType).name)
            .withProp(KafkaAvroSerializerConfig.SCHEMA_REGISTRY_URL_CONFIG, schemaRegistryUrl)
            .withProp(KafkaAvroSerializerConfig.BASIC_AUTH_CREDENTIALS_SOURCE, "USER_INFO")
            .withProp(KafkaAvroSerializerConfig.USER_INFO_CONFIG, "$schemaRegistryUsername:$schemaRegistryPassword")
            .build()
    }

    fun createAivenAdminProperties(): Properties {
        val credstorePassword = environment.getRequiredProperty(KAFKA_CREDSTORE_PASSWORD)
        return Properties().apply {
            put(BOOTSTRAP_SERVERS_CONFIG, environment.getRequiredProperty(KAFKA_BROKERS))
            put(SECURITY_PROTOCOL_CONFIG, "SSL")
            put(SSL_KEYSTORE_LOCATION_CONFIG, environment.getRequiredProperty(KAFKA_KEYSTORE_PATH))
            put(SSL_KEYSTORE_PASSWORD_CONFIG, credstorePassword)
            put(SSL_TRUSTSTORE_LOCATION_CONFIG, environment.getRequiredProperty(KAFKA_TRUSTSTORE_PATH))
            put(SSL_TRUSTSTORE_PASSWORD_CONFIG, credstorePassword)
        }
    }

    private fun findDeserializer(deserializerType: DeserializerType): Class<*> = when (deserializerType) {
        DeserializerType.STRING -> StringDeserializer::class.java
        DeserializerType.DOUBLE -> DoubleDeserializer::class.java
        DeserializerType.FLOAT -> FloatDeserializer::class.java
        DeserializerType.INTEGER -> IntegerDeserializer::class.java
        DeserializerType.LONG -> LongDeserializer::class.java
        DeserializerType.SHORT -> ShortDeserializer::class.java
        DeserializerType.UUID -> UUIDDeserializer::class.java
        DeserializerType.AVRO -> KafkaAvroDeserializer::class.java
    }
}
