package no.nav.kafkamanager.adapter.outbound.kafka

import io.confluent.kafka.serializers.KafkaAvroDeserializer
import io.confluent.kafka.serializers.KafkaAvroSerializerConfig
import no.nav.common.utils.Credentials
import no.nav.kafkamanager.application.policy.MAX_KAFKA_RECORDS
import no.nav.kafkamanager.domain.DeserializerType
import org.apache.kafka.clients.CommonClientConfigs.BOOTSTRAP_SERVERS_CONFIG
import org.apache.kafka.clients.CommonClientConfigs.CONNECTIONS_MAX_IDLE_MS_CONFIG
import org.apache.kafka.clients.CommonClientConfigs.SECURITY_PROTOCOL_CONFIG
import org.apache.kafka.clients.consumer.ConsumerConfig.AUTO_OFFSET_RESET_CONFIG
import org.apache.kafka.clients.consumer.ConsumerConfig.ENABLE_AUTO_COMMIT_CONFIG
import org.apache.kafka.clients.consumer.ConsumerConfig.ISOLATION_LEVEL_CONFIG
import org.apache.kafka.clients.consumer.ConsumerConfig.KEY_DESERIALIZER_CLASS_CONFIG
import org.apache.kafka.clients.consumer.ConsumerConfig.MAX_POLL_INTERVAL_MS_CONFIG
import org.apache.kafka.clients.consumer.ConsumerConfig.MAX_POLL_RECORDS_CONFIG
import org.apache.kafka.clients.consumer.ConsumerConfig.VALUE_DESERIALIZER_CLASS_CONFIG
import org.apache.kafka.common.config.SaslConfigs.SASL_JAAS_CONFIG
import org.apache.kafka.common.config.SaslConfigs.SASL_MECHANISM
import org.apache.kafka.common.config.SslConfigs.SSL_KEYSTORE_LOCATION_CONFIG
import org.apache.kafka.common.config.SslConfigs.SSL_KEYSTORE_PASSWORD_CONFIG
import org.apache.kafka.common.config.SslConfigs.SSL_TRUSTSTORE_LOCATION_CONFIG
import org.apache.kafka.common.config.SslConfigs.SSL_TRUSTSTORE_PASSWORD_CONFIG
import org.apache.kafka.common.security.plain.PlainLoginModule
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
    ): Properties = consumerProperties(
        keyDeserializerType = keyDeserializerType,
        valueDeserializerType = valueDeserializerType,
        isolationLevel = isolationLevel,
    ).apply {
        put(BOOTSTRAP_SERVERS_CONFIG, kafkaBrokerUrl)
        put(SECURITY_PROTOCOL_CONFIG, "SASL_SSL")
        put(SASL_MECHANISM, "PLAIN")
        put(
            SASL_JAAS_CONFIG,
            "${PlainLoginModule::class.java.name} required " +
                "username=${jaasQuote(credentials.username)} password=${jaasQuote(credentials.password)};",
        )
        if (!schemaRegistryUrl.isNullOrBlank()) {
            put(KafkaAvroSerializerConfig.SCHEMA_REGISTRY_URL_CONFIG, schemaRegistryUrl)
        }
    }

    fun createAivenConsumerProperties(
        keyDeserializerType: DeserializerType,
        valueDeserializerType: DeserializerType,
        isolationLevel: String,
    ): Properties {
        val schemaRegistryUrl = environment.getRequiredProperty("KAFKA_SCHEMA_REGISTRY")
        val schemaRegistryUsername = environment.getRequiredProperty("KAFKA_SCHEMA_REGISTRY_USER")
        val schemaRegistryPassword = environment.getRequiredProperty("KAFKA_SCHEMA_REGISTRY_PASSWORD")

        return consumerProperties(keyDeserializerType, valueDeserializerType, isolationLevel).apply {
            putAll(aivenConnectionProperties())
            put(KafkaAvroSerializerConfig.SCHEMA_REGISTRY_URL_CONFIG, schemaRegistryUrl)
            put(KafkaAvroSerializerConfig.BASIC_AUTH_CREDENTIALS_SOURCE, "USER_INFO")
            put(KafkaAvroSerializerConfig.USER_INFO_CONFIG, "$schemaRegistryUsername:$schemaRegistryPassword")
        }
    }

    fun createAivenAdminProperties(): Properties = aivenConnectionProperties()

    private fun aivenConnectionProperties(): Properties {
        val credstorePassword = requiredAivenProperty("KAFKA_CREDSTORE_PASSWORD")
        return Properties().apply {
            put(BOOTSTRAP_SERVERS_CONFIG, requiredAivenProperty("KAFKA_BROKERS"))
            put(SECURITY_PROTOCOL_CONFIG, "SSL")
            put(SSL_KEYSTORE_LOCATION_CONFIG, requiredAivenProperty("KAFKA_KEYSTORE_PATH"))
            put(SSL_KEYSTORE_PASSWORD_CONFIG, credstorePassword)
            put(SSL_TRUSTSTORE_LOCATION_CONFIG, requiredAivenProperty("KAFKA_TRUSTSTORE_PATH"))
            put(SSL_TRUSTSTORE_PASSWORD_CONFIG, credstorePassword)
        }
    }

    private fun requiredAivenProperty(name: String): String =
        environment.getRequiredProperty(name).also {
            check(it.isNotEmpty()) { "$name must not be empty" }
        }

    private fun consumerProperties(
        keyDeserializerType: DeserializerType,
        valueDeserializerType: DeserializerType,
        isolationLevel: String,
    ): Properties = Properties().apply {
        put(AUTO_OFFSET_RESET_CONFIG, "earliest")
        put(ENABLE_AUTO_COMMIT_CONFIG, false)
        put(MAX_POLL_RECORDS_CONFIG, MAX_KAFKA_RECORDS)
        // Behold tidsgrensene fra Nav Common uavhengig av antall poster per poll.
        put(MAX_POLL_INTERVAL_MS_CONFIG, 750_000)
        put(CONNECTIONS_MAX_IDLE_MS_CONFIG, 750_000)
        put(ISOLATION_LEVEL_CONFIG, isolationLevel)
        put(KEY_DESERIALIZER_CLASS_CONFIG, findDeserializer(keyDeserializerType).name)
        put(VALUE_DESERIALIZER_CLASS_CONFIG, findDeserializer(valueDeserializerType).name)
    }

    private fun jaasQuote(value: String): String = "\"" + value.replace("\\", "\\\\").replace("\"", "\\\"") + "\""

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
