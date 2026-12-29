package no.nav.kafkamanager.adapter.outbound.kafka

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.FunSpec
import io.kotest.datatest.withData
import io.kotest.matchers.booleans.shouldBeFalse
import io.kotest.matchers.booleans.shouldBeTrue
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeSameInstanceAs
import io.mockk.every
import io.mockk.mockk
import io.mockk.slot
import io.mockk.verify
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
import org.springframework.core.env.StandardEnvironment
import org.springframework.mock.env.MockEnvironment
import java.util.Properties

/** Tester opprettelse av Kafka-klienter og valg av påloggingsinformasjon. */
class KafkaClientFactoryTest :
    FunSpec({
        context("Opprettelse av consumer") {
            test("Beholder on-prem-innstillinger og leser legitimasjon med spesialtegn") {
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
                properties[CommonClientConfigs.SECURITY_PROTOCOL_CONFIG] shouldBe "SASL_SSL"
                properties[SaslConfigs.SASL_MECHANISM] shouldBe "PLAIN"
                properties[ConsumerConfig.AUTO_OFFSET_RESET_CONFIG] shouldBe "earliest"
                properties[ConsumerConfig.ENABLE_AUTO_COMMIT_CONFIG] shouldBe false
                properties[ConsumerConfig.MAX_POLL_INTERVAL_MS_CONFIG] shouldBe 750_000
                properties[CommonClientConfigs.CONNECTIONS_MAX_IDLE_MS_CONFIG] shouldBe 750_000
                val options = jaas.configurationEntries().single().options
                options["username"] shouldBe credentials.username
                (credentials.password == options["password"]).shouldBeTrue()
            }

            test("Oppretter consumer for et tillatt on-prem Kafka-topic og bruker oppgitt gruppe-ID") {
                // Arrange
                val receivedCredentials = slot<Credentials>()
                val properties = consumerProperties()
                val propertiesFactory = mockk<KafkaPropertiesFactory>()
                every {
                    propertiesFactory.createOnPremConsumerProperties(
                        any(),
                        capture(receivedCredentials),
                        any(),
                        any(),
                        any(),
                        any(),
                    )
                } returns properties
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
                receivedCredentials.captured.username shouldBe "synthetic-user"
                properties[ConsumerConfig.GROUP_ID_CONFIG] shouldBe "test-group"
                consumer.close()
            }

            test("Oppretter Aiven-consumer uten å hente on-prem-legitimasjon") {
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
                consumer.shouldNotBeNull()
                consumer.close()
            }

            test("Ukjente Kafka-topics avvises før en klient opprettes") {
                // Arrange
                val factory = createFactory(topics = emptyList())

                // Act
                val exception = shouldThrow<TopicConfigurationNotFoundException> {
                    factory.createKafkaConsumerForTopic(
                        consumerGroupId = null,
                        topicName = "unknown-topic",
                    )
                }

                // Assert
                exception.message shouldBe "Could not find config for topic"
            }
        }

        context("Opprettelse av administrasjonsklient") {
            withData(
                "KAFKA_BROKERS",
                "KAFKA_KEYSTORE_PATH",
                "KAFKA_TRUSTSTORE_PATH",
                "KAFKA_CREDSTORE_PASSWORD",
            ) { propertyName ->
                test("Avviser tomme Aiven-tilkoblingsinnstillinger") {
                    // Arrange
                    val factory = KafkaPropertiesFactory(aivenEnvironment().withProperty(propertyName, ""))

                    // Act
                    val exception = shouldThrow<IllegalStateException> {
                        factory.createAivenAdminProperties()
                    }

                    // Assert
                    exception.message shouldBe "$propertyName must not be empty"
                }
            }

            test("Bygger Aiven-administrasjonsegenskaper uten deserialisering") {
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
                properties shouldBe expected
            }

            test("Oppretter Aiven-administrasjonsklient uten topic-konfigurasjon") {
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
                    admin.shouldNotBeNull()
                }
            }

            test("Validerer administrasjonsstøtte uten å opprette en klient") {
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
                val unknownTopic = shouldThrow<TopicConfigurationNotFoundException> {
                    factory.validateKafkaAdminTopic("unknown-topic")
                }
                val unsupportedTopic = shouldThrow<KafkaAdminOperationNotSupportedException> {
                    factory.validateKafkaAdminTopic("on-prem-topic")
                }

                // Assert
                validatedTopic shouldBeSameInstanceAs aivenTopic
                unknownTopic.message shouldBe "Could not find config for topic"
                unsupportedTopic.message shouldBe "Kafka admin operations are not supported for this topic"
            }

            test("Oppretter administrasjonsklient for et tillatt Kafka-topic med støtte for sletting") {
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
                admin.shouldNotBeNull()
                admin.close()
            }

            test("Avviser administrasjonsoperasjoner på Kafka-topics uten støtte") {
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
                val exception = shouldThrow<KafkaAdminOperationNotSupportedException> {
                    factory.createKafkaAdminClientForTopic("on-prem-topic")
                }

                // Assert
                exception.message shouldBe "Kafka admin operations are not supported for this topic"
            }

            test("Avviser Kafka-topics som ikke finnes i allowlisten") {
                // Arrange
                val factory = createFactory(emptyList())

                // Act
                val exception = shouldThrow<TopicConfigurationNotFoundException> {
                    factory.createKafkaAdminClientForTopic("unknown-topic")
                }

                // Assert
                exception.message shouldBe "Could not find config for topic"
            }
        }

        context("On-prem-legitimasjon") {
            test("Bruker begge miljøverdiene når de er satt uten å kalle reserveoppslaget") {
                // Arrange
                val fallback = mockk<() -> Credentials>()

                // Act
                val credentials = resolveServiceUserCredentials(
                    serviceUserName = "synthetic-user",
                    serviceUserPassword = "synthetic-password",
                    fallback = fallback,
                )

                // Assert
                credentials.username shouldBe "synthetic-user"
                credentials.password shouldBe "synthetic-password"
                verify(exactly = 0) { fallback.invoke() }
            }

            test("Bruker montert legitimasjon når begge miljøverdiene er blanke") {
                // Arrange
                val mountedCredentials = Credentials("mounted-user", "mounted-password")
                val fallback = mockk<() -> Credentials>()
                every { fallback.invoke() } returns mountedCredentials

                // Act
                val credentials = resolveServiceUserCredentials(
                    serviceUserName = "",
                    serviceUserPassword = "  ",
                    fallback = fallback,
                )

                // Assert
                credentials shouldBeSameInstanceAs mountedCredentials
                verify(exactly = 1) { fallback.invoke() }
            }

            test("Avviser brukernavn uten passord uten å røpe verdien eller bruke reserveoppslag") {
                // Arrange
                val syntheticCanary = "synthetic-username-canary"
                val fallback = mockk<() -> Credentials>()

                // Act
                val exception = shouldThrow<IllegalStateException> {
                    resolveServiceUserCredentials(
                        serviceUserName = syntheticCanary,
                        serviceUserPassword = "",
                        fallback = fallback,
                    )
                }

                // Assert
                exception.message shouldBe "SERVICE_USER_NAME and SERVICE_USER_PASSWORD must both be set or both be blank"
                exception.message
                    .orEmpty()
                    .contains(syntheticCanary)
                    .shouldBeFalse()
                verify(exactly = 0) { fallback.invoke() }
            }

            test("Avviser passord uten brukernavn uten å røpe verdien eller bruke reserveoppslag") {
                // Arrange
                val syntheticCanary = "synthetic-password-canary"
                val fallback = mockk<() -> Credentials>()

                // Act
                val exception = shouldThrow<IllegalStateException> {
                    resolveServiceUserCredentials(
                        serviceUserName = "",
                        serviceUserPassword = syntheticCanary,
                        fallback = fallback,
                    )
                }

                // Assert
                exception.message shouldBe "SERVICE_USER_NAME and SERVICE_USER_PASSWORD must both be set or both be blank"
                exception.message
                    .orEmpty()
                    .contains(syntheticCanary)
                    .shouldBeFalse()
                verify(exactly = 0) { fallback.invoke() }
            }
        }
    })

private fun aivenEnvironment() = MockEnvironment()
    .withProperty("KAFKA_BROKERS", "localhost:9092")
    .withProperty("KAFKA_KEYSTORE_PATH", "/test/client.keystore.p12")
    .withProperty("KAFKA_TRUSTSTORE_PATH", "/test/client.truststore.jks")
    .withProperty("KAFKA_CREDSTORE_PASSWORD", "test-only")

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
