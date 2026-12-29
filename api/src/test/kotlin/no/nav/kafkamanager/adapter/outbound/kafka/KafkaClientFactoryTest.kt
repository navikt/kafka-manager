package no.nav.kafkamanager.adapter.outbound.kafka

import no.nav.common.utils.Credentials
import no.nav.kafkamanager.application.error.KafkaAdminOperationNotSupportedException
import no.nav.kafkamanager.application.error.TopicConfigurationNotFoundException
import no.nav.kafkamanager.application.policy.KafkaTopicConfiguration
import no.nav.kafkamanager.config.EnvironmentProperties
import no.nav.kafkamanager.domain.DeserializerType
import no.nav.kafkamanager.domain.TopicConfig
import no.nav.kafkamanager.domain.TopicLocation
import org.apache.kafka.clients.CommonClientConfigs
import org.apache.kafka.clients.consumer.ConsumerConfig
import org.apache.kafka.common.config.SaslConfigs
import org.apache.kafka.common.config.types.Password
import org.apache.kafka.common.security.JaasContext
import org.apache.kafka.common.serialization.StringDeserializer
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import org.springframework.core.env.StandardEnvironment
import org.springframework.mock.env.MockEnvironment
import java.util.Properties

/** Tester opprettelse av Kafka-klienter og valg av påloggingsinformasjon. */
class KafkaClientFactoryTest {
    /** Tester opprettelse av consumer-klienter for konfigurerte Kafka-topics. */
    @Nested
    inner class ConsumerCreation {
        @Test
        fun `Beholder on-prem-innstillinger og leser legitimasjon med spesialtegn`() {
            // Arrange
            val factory = KafkaPropertiesFactory(MockEnvironment())
            val credentials = Credentials("test-user", "test\\\"value")

            // Act
            val properties = factory.createOnPremConsumerProperties(
                kafkaBrokerUrl = "localhost:9092",
                credentials = credentials,
                schemaRegistryUrl = null,
                keyDeserializerType = DeserializerType.STRING,
                valueDeserializerType = DeserializerType.AVRO,
                isolationLevel = "read_committed",
            )
            val jaas = JaasContext.loadClientContext(
                mapOf(SaslConfigs.SASL_JAAS_CONFIG to Password(properties.getProperty(SaslConfigs.SASL_JAAS_CONFIG))),
            )

            // Assert
            assertEquals("SASL_SSL", properties[CommonClientConfigs.SECURITY_PROTOCOL_CONFIG])
            assertEquals("PLAIN", properties[SaslConfigs.SASL_MECHANISM])
            assertEquals("earliest", properties[ConsumerConfig.AUTO_OFFSET_RESET_CONFIG])
            assertEquals(false, properties[ConsumerConfig.ENABLE_AUTO_COMMIT_CONFIG])
            assertEquals(750_000, properties[ConsumerConfig.MAX_POLL_INTERVAL_MS_CONFIG])
            assertEquals(750_000, properties[CommonClientConfigs.CONNECTIONS_MAX_IDLE_MS_CONFIG])
            val options = jaas.configurationEntries().single().options
            assertEquals(credentials.username, options["username"])
            assertTrue(credentials.password == options["password"])
        }

        @Test
        fun `Oppretter consumer for et tillatt on-prem Kafka-topic og bruker oppgitt gruppe-ID`() {
            // Arrange
            var receivedCredentials: Credentials? = null
            var receivedProperties: Properties? = null
            val propertiesFactory = object : KafkaPropertiesFactory(StandardEnvironment()) {
                override fun createOnPremConsumerProperties(
                    kafkaBrokerUrl: String,
                    credentials: Credentials,
                    schemaRegistryUrl: String?,
                    keyDeserializerType: DeserializerType,
                    valueDeserializerType: DeserializerType,
                    isolationLevel: String,
                ): Properties {
                    receivedCredentials = credentials
                    return consumerProperties().also { receivedProperties = it }
                }
            }
            val factory = KafkaClientFactory(
                environmentProperties = EnvironmentProperties(
                    serviceUserName = "synthetic-user",
                    serviceUserPassword = "synthetic-password",
                ),
                kafkaPropertiesFactory = propertiesFactory,
                kafkaTopicConfiguration = KafkaTopicConfiguration(
                    listOf(
                        topicConfig(
                            name = "allowed-topic",
                            location = TopicLocation.ON_PREM,
                        ),
                    ),
                ),
            )

            // Act
            val consumer = factory.createKafkaConsumerForTopic(
                consumerGroupId = "test-group",
                topicName = "allowed-topic",
            )

            // Assert
            assertNotNull(receivedCredentials)
            assertEquals("synthetic-user", receivedCredentials!!.username)
            assertEquals("test-group", receivedProperties!![ConsumerConfig.GROUP_ID_CONFIG])
            consumer.close()
        }

        @Test
        fun `Oppretter Aiven-consumer uten å hente on-prem-legitimasjon`() {
            // Arrange
            val properties = consumerProperties()
            val propertiesFactory = object : KafkaPropertiesFactory(StandardEnvironment()) {
                override fun createAivenConsumerProperties(
                    keyDeserializerType: DeserializerType,
                    valueDeserializerType: DeserializerType,
                    isolationLevel: String,
                ): Properties = properties
            }
            val factory = KafkaClientFactory(
                environmentProperties = EnvironmentProperties(serviceUserName = "synthetic-user"),
                kafkaPropertiesFactory = propertiesFactory,
                kafkaTopicConfiguration = KafkaTopicConfiguration(
                    listOf(
                        topicConfig(
                            name = "aiven-topic",
                            location = TopicLocation.AIVEN,
                        ),
                    ),
                ),
            )

            // Act
            val consumer = factory.createKafkaConsumerForTopic(
                consumerGroupId = "aiven-group",
                topicName = "aiven-topic",
            )

            // Assert
            assertNotNull(consumer)
            consumer.close()
        }

        @Test
        fun `Ukjente Kafka-topics avvises før en klient opprettes`() {
            // Arrange
            val factory = createFactory(topics = emptyList())

            // Act
            val exception = assertThrows<TopicConfigurationNotFoundException> {
                factory.createKafkaConsumerForTopic(
                    consumerGroupId = null,
                    topicName = "unknown-topic",
                )
            }

            // Assert
            assertEquals("Could not find config for topic", exception.message)
        }
    }

    /** Tester opprettelse og tilgangskontroll for administrasjonsklienter. */
    @Nested
    inner class AdminClientCreation {
        private fun aivenEnvironment() = MockEnvironment()
            .withProperty("KAFKA_BROKERS", "localhost:9092")
            .withProperty("KAFKA_KEYSTORE_PATH", "/test/client.keystore.p12")
            .withProperty("KAFKA_TRUSTSTORE_PATH", "/test/client.truststore.jks")
            .withProperty("KAFKA_CREDSTORE_PASSWORD", "test-only")

        @ParameterizedTest
        @ValueSource(strings = ["KAFKA_BROKERS", "KAFKA_KEYSTORE_PATH", "KAFKA_TRUSTSTORE_PATH", "KAFKA_CREDSTORE_PASSWORD"])
        fun `Avviser tomme Aiven-tilkoblingsinnstillinger`(propertyName: String) {
            // Arrange
            val factory = KafkaPropertiesFactory(aivenEnvironment().withProperty(propertyName, ""))

            // Act
            val exception = assertThrows<IllegalStateException> {
                factory.createAivenAdminProperties()
            }

            // Assert
            assertEquals("$propertyName must not be empty", exception.message)
        }

        @Test
        fun `Bygger Aiven-administrasjonsegenskaper uten deserialisering`() {
            // Arrange
            val factory = KafkaPropertiesFactory(aivenEnvironment())

            val expected = Properties().apply {
                put("bootstrap.servers", "localhost:9092")
                put("security.protocol", "SSL")
                put("ssl.keystore.location", "/test/client.keystore.p12")
                put("ssl.keystore.password", "test-only")
                put("ssl.truststore.location", "/test/client.truststore.jks")
                put("ssl.truststore.password", "test-only")
            }

            // Act
            val properties = factory.createAivenAdminProperties()

            // Assert
            assertEquals(expected, properties)
        }

        @Test
        fun `Oppretter Aiven-administrasjonsklient uten topic-konfigurasjon`() {
            // Arrange
            val propertiesFactory = object : KafkaPropertiesFactory(StandardEnvironment()) {
                override fun createAivenAdminProperties(): Properties = Properties().apply {
                    put("bootstrap.servers", "localhost:9092")
                }
            }
            val factory = KafkaClientFactory(
                environmentProperties = EnvironmentProperties(),
                kafkaPropertiesFactory = propertiesFactory,
                kafkaTopicConfiguration = KafkaTopicConfiguration(emptyList()),
            )

            // Act
            factory.createAivenAdminClient().use { admin ->
                // Assert
                assertNotNull(admin)
            }
        }

        @Test
        fun `Validerer administrasjonsstøtte uten å opprette en klient`() {
            // Arrange
            val aivenTopic = topicConfig(
                name = "aiven-topic",
                location = TopicLocation.AIVEN,
            )
            val factory = createFactory(
                listOf(
                    aivenTopic,
                    topicConfig(
                        name = "on-prem-topic",
                        location = TopicLocation.ON_PREM,
                    ),
                ),
            )

            // Act
            val validatedTopic = factory.validateKafkaAdminTopic("aiven-topic")
            val unknownTopic = assertThrows<TopicConfigurationNotFoundException> {
                factory.validateKafkaAdminTopic("unknown-topic")
            }
            val unsupportedTopic = assertThrows<KafkaAdminOperationNotSupportedException> {
                factory.validateKafkaAdminTopic("on-prem-topic")
            }

            // Assert
            assertSame(aivenTopic, validatedTopic)
            assertEquals("Could not find config for topic", unknownTopic.message)
            assertEquals("Kafka admin operations are not supported for this topic", unsupportedTopic.message)
        }

        @Test
        fun `Oppretter administrasjonsklient for et tillatt Kafka-topic med støtte for sletting`() {
            // Arrange
            val propertiesFactory = object : KafkaPropertiesFactory(StandardEnvironment()) {
                override fun createAivenAdminProperties(): Properties = consumerProperties()
            }
            val factory = KafkaClientFactory(
                environmentProperties = EnvironmentProperties(),
                kafkaPropertiesFactory = propertiesFactory,
                kafkaTopicConfiguration = KafkaTopicConfiguration(
                    listOf(
                        topicConfig(
                            name = "aiven-topic",
                            location = TopicLocation.AIVEN,
                        ),
                    ),
                ),
            )

            // Act
            val admin = factory.createKafkaAdminClientForTopic("aiven-topic")

            // Assert
            assertNotNull(admin)
            admin.close()
        }

        @Test
        fun `Avviser administrasjonsoperasjoner på Kafka-topics uten støtte`() {
            // Arrange
            val factory = createFactory(
                listOf(
                    topicConfig(
                        name = "on-prem-topic",
                        location = TopicLocation.ON_PREM,
                    ),
                ),
            )

            // Act
            val exception = assertThrows<KafkaAdminOperationNotSupportedException> {
                factory.createKafkaAdminClientForTopic("on-prem-topic")
            }

            // Assert
            assertEquals("Kafka admin operations are not supported for this topic", exception.message)
        }

        @Test
        fun `Avviser Kafka-topics som ikke finnes i allowlisten`() {
            // Arrange
            val factory = createFactory(emptyList())

            // Act
            val exception = assertThrows<TopicConfigurationNotFoundException> {
                factory.createKafkaAdminClientForTopic("unknown-topic")
            }

            // Assert
            assertEquals("Could not find config for topic", exception.message)
        }
    }

    /** Tester reglene for legitimasjon til on-prem consumers. */
    @Nested
    inner class OnPremCredentials {
        @Test
        fun `Bruker begge miljøverdiene når de er satt uten å kalle reserveoppslaget`() {
            // Arrange
            var fallbackCalled = false

            // Act
            val credentials = resolveServiceUserCredentials(
                serviceUserName = "synthetic-user",
                serviceUserPassword = "synthetic-password",
            ) {
                fallbackCalled = true
                Credentials("mounted-user", "mounted-password")
            }

            // Assert
            assertEquals("synthetic-user", credentials.username)
            assertEquals("synthetic-password", credentials.password)
            assertFalse(fallbackCalled)
        }

        @Test
        fun `Bruker montert legitimasjon når begge miljøverdiene er blanke`() {
            // Arrange
            val mountedCredentials = Credentials("mounted-user", "mounted-password")
            var fallbackCalled = false

            // Act
            val credentials = resolveServiceUserCredentials(
                serviceUserName = "",
                serviceUserPassword = "  ",
            ) {
                fallbackCalled = true
                mountedCredentials
            }

            // Assert
            assertSame(mountedCredentials, credentials)
            assertTrue(fallbackCalled)
        }

        @Test
        fun `Avviser brukernavn uten passord uten å røpe verdien eller bruke reserveoppslag`() {
            // Arrange
            val syntheticCanary = "synthetic-username-canary"
            var fallbackCalled = false

            // Act
            val exception = assertThrows<IllegalStateException> {
                resolveServiceUserCredentials(
                    serviceUserName = syntheticCanary,
                    serviceUserPassword = "",
                ) {
                    fallbackCalled = true
                    Credentials("mounted-user", "mounted-password")
                }
            }

            // Assert
            assertEquals(
                "SERVICE_USER_NAME and SERVICE_USER_PASSWORD must both be set or both be blank",
                exception.message,
            )
            assertFalse(exception.message.orEmpty().contains(syntheticCanary))
            assertFalse(fallbackCalled)
        }

        @Test
        fun `Avviser passord uten brukernavn uten å røpe verdien eller bruke reserveoppslag`() {
            // Arrange
            val syntheticCanary = "synthetic-password-canary"
            var fallbackCalled = false

            // Act
            val exception = assertThrows<IllegalStateException> {
                resolveServiceUserCredentials(
                    serviceUserName = "",
                    serviceUserPassword = syntheticCanary,
                ) {
                    fallbackCalled = true
                    Credentials("mounted-user", "mounted-password")
                }
            }

            // Assert
            assertEquals(
                "SERVICE_USER_NAME and SERVICE_USER_PASSWORD must both be set or both be blank",
                exception.message,
            )
            assertFalse(exception.message.orEmpty().contains(syntheticCanary))
            assertFalse(fallbackCalled)
        }
    }

    /** Lager en klientfabrikk med de oppgitte Kafka-topic-konfigurasjonene. */
    private fun createFactory(topics: List<TopicConfig>) = KafkaClientFactory(
        environmentProperties = EnvironmentProperties(),
        kafkaPropertiesFactory = KafkaPropertiesFactory(StandardEnvironment()),
        kafkaTopicConfiguration = KafkaTopicConfiguration(topics),
    )

    /** Lager konfigurasjon for et Kafka-topic med strengserialisering. */
    private fun topicConfig(
        name: String,
        location: TopicLocation,
    ) = TopicConfig(
        name = name,
        location = location,
        keyDeserializerType = DeserializerType.STRING,
        valueDeserializerType = DeserializerType.STRING,
        isolationLevel = null,
    )

    /** Lager minimale klientegenskaper for å opprette en Kafka-consumer i testen. */
    private fun consumerProperties() = Properties().apply {
        put(ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG, "localhost:9092")
        put(ConsumerConfig.KEY_DESERIALIZER_CLASS_CONFIG, StringDeserializer::class.java)
        put(ConsumerConfig.VALUE_DESERIALIZER_CLASS_CONFIG, StringDeserializer::class.java)
    }
}
