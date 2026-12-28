package no.nav.kafkamanager.adapter.inbound.web

import com.ninjasquad.springmockk.MockkBean
import io.mockk.every
import io.mockk.justRun
import io.mockk.verify
import no.nav.kafkamanager.Application
import no.nav.kafkamanager.application.error.KafkaAdminOperationNotSupportedException
import no.nav.kafkamanager.application.error.KafkaRecordDeletionException
import no.nav.kafkamanager.application.error.InvalidRecordLimitException
import no.nav.kafkamanager.application.error.NegativeRecordDeletionOffsetException
import no.nav.kafkamanager.application.error.RecordReadTimeoutException
import no.nav.kafkamanager.application.error.TopicConfigurationNotFoundException
import no.nav.kafkamanager.application.service.KafkaConsumerGroupService
import no.nav.kafkamanager.application.model.ReadTopicQuery
import no.nav.kafkamanager.application.model.RecordFilter as ApplicationRecordFilter
import no.nav.kafkamanager.application.service.KafkaRecordReaderService
import no.nav.kafkamanager.application.service.KafkaTopicOperationsService
import no.nav.kafkamanager.application.model.PartitionOffset
import no.nav.kafkamanager.domain.AvailableTopic
import no.nav.kafkamanager.domain.KafkaRecord
import no.nav.kafkamanager.domain.KafkaRecordHeader
import org.hamcrest.Matchers.containsString
import org.hamcrest.Matchers.not
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.security.oauth2.client.autoconfigure.OAuth2ClientAutoConfiguration
import org.springframework.boot.security.oauth2.client.autoconfigure.servlet.OAuth2ClientWebSecurityAutoConfiguration
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest
import org.springframework.http.MediaType
import org.springframework.test.context.ContextConfiguration
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.content
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status

/**
 * Tester at Kafka-administrasjonsendepunktene videresender forespørsler til riktige tjenester.
 */
@WebMvcTest(
    controllers = [KafkaAdminController::class],
    excludeAutoConfiguration = [
        OAuth2ClientAutoConfiguration::class,
        OAuth2ClientWebSecurityAutoConfiguration::class,
    ],
)
@AutoConfigureMockMvc(addFilters = false)
@ContextConfiguration(classes = [Application::class])
class KafkaAdminControllerTest
@Autowired
constructor(
    private val mockMvc: MockMvc,
    @MockkBean private val kafkaTopicOperationsService: KafkaTopicOperationsService,
    @MockkBean private val kafkaConsumerGroupService: KafkaConsumerGroupService,
    @MockkBean private val kafkaRecordReaderService: KafkaRecordReaderService,
) {
    /** Tester endepunktene for tilgjengelige Kafka-topics og topic-operasjoner. */
    @Nested
    inner class TopicOperationsTests {
        @Test
        fun `Henter tilgjengelige Kafka-topics med støtte for sletting av poster`() {
            // Arrange
            every { kafkaTopicOperationsService.getAvailableTopics() } returns
                listOf(
                    AvailableTopic("aiven-topic", supportsRecordDeletion = true),
                    AvailableTopic("on-prem-topic", supportsRecordDeletion = false),
                )

            // Act
            val result = mockMvc.perform(get("/api/kafka/available-topics"))

            // Assert
            result
                .andExpect(status().isOk)
                .andExpect(
                    content().json(
                        """[{"name":"aiven-topic","supportsRecordDeletion":true},{"name":"on-prem-topic","supportsRecordDeletion":false}]""",
                    ),
                )

            verify(exactly = 1) { kafkaTopicOperationsService.getAvailableTopics() }
        }

        @Test
        fun `Sletter poster for et støttet Kafka-topic og videresender parametrene til tjenesten`() {
            // Arrange
            justRun { kafkaTopicOperationsService.deleteRecords("aiven-topic", 2, 42) }

            // Act
            val result = mockMvc.perform(
                post("/api/kafka/delete-records")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content("""{"topicName":"aiven-topic","topicPartition":2,"beforeOffset":42}"""),
            )

            // Assert
            result.andExpect(status().isNoContent)
            verify(exactly = 1) {
                kafkaTopicOperationsService.deleteRecords("aiven-topic", 2, 42)
            }
        }

        @Test
        fun `Returnerer ikke implementert når Kafka-topicet ikke støtter sletting av poster`() {
            // Arrange
            every { kafkaTopicOperationsService.deleteRecords("on-prem-topic", 0, 42) } throws
                KafkaAdminOperationNotSupportedException()

            // Act
            val result = mockMvc.perform(
                post("/api/kafka/delete-records")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content("""{"topicName":"on-prem-topic","topicPartition":0,"beforeOffset":42}"""),
            )

            // Assert
            result
                .andExpect(status().isNotImplemented)
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.detail").value("Kafka admin operations are not supported for this topic"))
            verify(exactly = 1) { kafkaTopicOperationsService.deleteRecords("on-prem-topic", 0, 42) }
        }

        @Test
        fun `Skjuler interne Kafka-feildetaljer når sletting av poster feiler`() {
            // Arrange
            val sensitiveDetail = "sasl.password=super-secret"
            every {
                kafkaTopicOperationsService.deleteRecords(
                    topicName = "aiven-topic",
                    partition = 2,
                    beforeOffset = 42,
                )
            } throws KafkaRecordDeletionException(
                cause = IllegalStateException(sensitiveDetail),
            )

            // Act
            val result = mockMvc.perform(
                post("/api/kafka/delete-records")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content("""{"topicName":"aiven-topic","topicPartition":2,"beforeOffset":42}"""),
            )

            // Assert
            result
                .andExpect(status().isInternalServerError)
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.status").value(500))
                .andExpect(jsonPath("$.detail").value("Failed to delete records"))
                .andExpect(content().string(not(containsString(sensitiveDetail))))
            verify(exactly = 1) {
                kafkaTopicOperationsService.deleteRecords(
                    topicName = "aiven-topic",
                    partition = 2,
                    beforeOffset = 42,
                )
            }
        }

        @Test
        fun `Returnerer bad request med ProblemDetail når sletting får negativ beforeOffset`() {
            // Arrange
            every {
                kafkaTopicOperationsService.deleteRecords(
                    topicName = "aiven-topic",
                    partition = 0,
                    beforeOffset = -1,
                )
            } throws NegativeRecordDeletionOffsetException()

            // Act
            val result = mockMvc.perform(
                post("/api/kafka/delete-records")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content("""{"topicName":"aiven-topic","topicPartition":0,"beforeOffset":-1}"""),
            )

            // Assert
            result
                .andExpect(status().isBadRequest)
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.detail").value("beforeOffset must be non-negative"))
            verify(exactly = 1) {
                kafkaTopicOperationsService.deleteRecords(
                    topicName = "aiven-topic",
                    partition = 0,
                    beforeOffset = -1,
                )
            }
        }

        @Test
        fun `Henter siste postoffset for alle partisjoner fra topic-operasjonstjenesten`() {
            // Arrange
            val offsets = listOf(PartitionOffset(0, 42), PartitionOffset(1, 84))
            val request = GetLastRecordOffsetsRequest("aiven-topic")
            every { kafkaTopicOperationsService.getLastRecordOffsets(request.topicName) } returns offsets

            // Act
            val result = mockMvc.perform(
                post("/api/kafka/get-last-record-offsets")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content("""{"topicName":"aiven-topic"}"""),
            )

            // Assert
            result
                .andExpect(status().isOk)
                .andExpect(
                    content().json(
                        """[{"topicName":"aiven-topic","topicPartition":0,"offset":42},{"topicName":"aiven-topic","topicPartition":1,"offset":84}]""",
                    ),
                )
            verify(exactly = 1) { kafkaTopicOperationsService.getLastRecordOffsets(request.topicName) }
        }

        @Test
        fun `Henter siste postoffset for én partisjon fra topic-operasjonstjenesten`() {
            // Arrange
            (val topicName, val topicPartition) = GetLastRecordOffsetRequest("aiven-topic", 0)
            every {
                kafkaTopicOperationsService.getLastRecordOffset(topicName, topicPartition)
            } returns 42

            // Act
            val result = mockMvc.perform(
                post("/api/kafka/get-last-record-offset")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content("""{"topicName":"aiven-topic","topicPartition":0}"""),
            )

            // Assert
            result
                .andExpect(status().isOk)
                .andExpect(content().json("""{"latestRecordOffset":42}"""))
            verify(exactly = 1) {
                kafkaTopicOperationsService.getLastRecordOffset(topicName, topicPartition)
            }
        }
    }

    /** Tester endepunktene for consumer-grupper og committed offsets. */
    @Nested
    inner class ConsumerGroupTests {
        @Test
        fun `Henter consumer-grupper fra consumer-gruppetjenesten`() {
            // Arrange
            val request = GetConsumerGroupsRequest("aiven-topic")
            every { kafkaConsumerGroupService.getConsumerGroups(request.topicName) } returns listOf("group")

            // Act
            val result = mockMvc.perform(
                post("/api/kafka/get-consumer-groups")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content("""{"topicName":"aiven-topic"}"""),
            )

            // Assert
            result
                .andExpect(status().isOk)
                .andExpect(content().json("""["group"]"""))
            verify(exactly = 1) { kafkaConsumerGroupService.getConsumerGroups(request.topicName) }
        }

        @Test
        fun `Returnerer bad request med ProblemDetail når topic ikke finnes i konfigurasjon`() {
            // Arrange
            every { kafkaConsumerGroupService.getConsumerGroups("unknown-topic") } throws TopicConfigurationNotFoundException()

            // Act
            val result = mockMvc.perform(
                post("/api/kafka/get-consumer-groups")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content("""{"topicName":"unknown-topic"}"""),
            )

            // Assert
            result
                .andExpect(status().isBadRequest)
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.detail").value("Could not find config for topic"))
            verify(exactly = 1) { kafkaConsumerGroupService.getConsumerGroups("unknown-topic") }
        }

        @Test
        fun `Henter committed offsets fra consumer-gruppetjenesten`() {
            // Arrange
            (val groupId, val topicName) = GetConsumerOffsetsRequest("group", "aiven-topic")
            every {
                kafkaConsumerGroupService.getConsumerOffsets(groupId, topicName)
            } returns emptyList()

            // Act
            val result = mockMvc.perform(
                post("/api/kafka/get-consumer-offsets")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content("""{"groupId":"group","topicName":"aiven-topic"}"""),
            )

            // Assert
            result
                .andExpect(status().isOk)
                .andExpect(content().json("[]"))
            verify(exactly = 1) {
                kafkaConsumerGroupService.getConsumerOffsets(groupId, topicName)
            }
        }

        @Test
        fun `Setter en consumer-offset ved å videresende forespørselen til tjenesten`() {
            // Arrange
            (val groupId, val topicName, val topicPartition, val offset) = SetConsumerOffsetRequest("group", "aiven-topic", 0, 42)
            justRun {
                kafkaConsumerGroupService.setConsumerOffset(
                    groupId,
                    topicName,
                    topicPartition,
                    offset,
                )
            }

            // Act
            val result = mockMvc.perform(
                post("/api/kafka/set-consumer-offset")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content("""{"groupId":"group","topicName":"aiven-topic","topicPartition":0,"offset":42}"""),
            )

            // Assert
            result.andExpect(status().isOk)
            verify(exactly = 1) {
                kafkaConsumerGroupService.setConsumerOffset(
                    groupId,
                    topicName,
                    topicPartition,
                    offset,
                )
            }
        }
    }

    /** Tester lesing av poster fra et Kafka-topic. */
    @Nested
    inner class ReadTopicTests {
        @Test
        fun `Videresender lesing fra slutten av alle partisjoner til lesertjenesten`() {
            // Arrange
            val query = ReadTopicQuery(
                "aiven-topic", true, 0, 50, 0, null, fromEnd = true,
            )
            every { kafkaRecordReaderService.readTopic(query) } returns emptyList()

            // Act
            val result = mockMvc.perform(
                post("/api/kafka/read-topic")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(
                        """{"topicName":"aiven-topic","topicAllPartitions":true,"topicPartition":0,"maxRecords":50,"fromOffset":0,"filter":null,"fromEnd":true}""",
                    ),
            )

            // Assert
            result.andExpect(status().isOk).andExpect(content().json("[]"))
            verify(exactly = 1) { kafkaRecordReaderService.readTopic(query) }
        }

        @Test
        fun `Leser poster og videresender forespørselen til lesertjenesten`() {
            // Arrange
            (val topicName, val topicAllPartitions, val topicPartition, val maxRecords, val fromOffset, val fromEnd) = ReadTopicRequest(
                topicName = "aiven-topic",
                topicAllPartitions = false,
                topicPartition = 0,
                maxRecords = 10,
                fromOffset = 0,
                filter = RecordFilter("match"),
            )
            val query = ReadTopicQuery(
                topicName = topicName,
                topicAllPartitions = topicAllPartitions,
                topicPartition = topicPartition,
                maxRecords = maxRecords,
                fromOffset = fromOffset,
                filter = ApplicationRecordFilter("match"),
                fromEnd = fromEnd,
            )
            val records = listOf(
                KafkaRecord(
                    partition = 0,
                    key = "key",
                    value = "value",
                    headers = listOf(KafkaRecordHeader("trace-id", "trace-123")),
                    timestamp = 123,
                    offset = 42,
                ),
            )
            every { kafkaRecordReaderService.readTopic(query) } returns records

            // Act
            val result = mockMvc.perform(
                post("/api/kafka/read-topic")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(
                        """{"topicName":"aiven-topic","topicAllPartitions":false,"topicPartition":0,"maxRecords":10,"fromOffset":0,"filter":{"text":"match"}}""",
                    ),
            )

            // Assert
            result
                .andExpect(status().isOk)
                .andExpect(
                    content().json(
                        """[{"partition":0,"key":"key","value":"value","headers":[{"name":"trace-id","value":"trace-123"}],"timestamp":123,"offset":42}]""",
                    ),
                )
            verify(exactly = 1) { kafkaRecordReaderService.readTopic(query) }
        }

        @Test
        fun `Mapper ugyldig antall poster fra lesertjenesten til bad request`() {
            // Arrange
            val query = ReadTopicQuery("aiven-topic", false, 0, 101, 0, null)
            every { kafkaRecordReaderService.readTopic(query) } throws InvalidRecordLimitException()

            // Act
            val result = mockMvc.perform(
                post("/api/kafka/read-topic")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(
                        """{"topicName":"aiven-topic","topicAllPartitions":false,"topicPartition":0,"maxRecords":101,"fromOffset":0,"filter":null}""",
                    ),
            )

            // Assert
            result
                .andExpect(status().isBadRequest)
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.detail").value("maxRecords must be between 0 and 100"))
            verify(exactly = 1) { kafkaRecordReaderService.readTopic(query) }
        }

        @Test
        fun `Returnerer gateway timeout når postlesingen overskrider tidsbudsjettet`() {
            // Arrange
            val query = ReadTopicQuery("aiven-topic", false, 0, 10, 0, null)
            every { kafkaRecordReaderService.readTopic(query) } throws RecordReadTimeoutException()

            // Act
            val result = mockMvc.perform(
                post("/api/kafka/read-topic")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(
                        """{"topicName":"aiven-topic","topicAllPartitions":false,"topicPartition":0,"maxRecords":10,"fromOffset":0,"filter":null}""",
                    ),
            )

            // Assert
            result
                .andExpect(status().isGatewayTimeout)
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.detail").value("Timed out reading Kafka records"))
            verify(exactly = 1) { kafkaRecordReaderService.readTopic(query) }
        }
    }
}
