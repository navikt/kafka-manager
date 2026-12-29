package no.nav.kafkamanager.adapter.inbound.web

import com.ninjasquad.springmockk.MockkBean
import io.mockk.every
import io.mockk.justRun
import io.mockk.verify
import no.nav.kafkamanager.application.error.KafkaAdminOperationNotSupportedException
import no.nav.kafkamanager.application.error.KafkaRecordDeletionException
import no.nav.kafkamanager.application.error.NegativeRecordDeletionOffsetException
import no.nav.kafkamanager.application.service.KafkaTopicOperationsService
import no.nav.kafkamanager.domain.DeserializerType
import no.nav.kafkamanager.domain.PartitionOffset
import no.nav.kafkamanager.domain.TopicConfig
import no.nav.kafkamanager.domain.TopicLocation
import org.hamcrest.Matchers.containsString
import org.hamcrest.Matchers.not
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.security.oauth2.client.autoconfigure.OAuth2ClientAutoConfiguration
import org.springframework.boot.security.oauth2.client.autoconfigure.servlet.OAuth2ClientWebSecurityAutoConfiguration
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest
import org.springframework.http.MediaType
import org.springframework.test.json.JsonCompareMode
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.content
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status

@WebMvcTest(
    controllers = [KafkaTopicOperationsController::class],
    excludeAutoConfiguration = [
        OAuth2ClientAutoConfiguration::class,
        OAuth2ClientWebSecurityAutoConfiguration::class,
    ],
)
class KafkaTopicOperationsControllerTest
@Autowired
constructor(
    private val mockMvc: MockMvc,
    @MockkBean private val kafkaTopicOperationsService: KafkaTopicOperationsService,
) : KafkaControllerWebMvcTestBase() {
    @Test
    fun `Henter tilgjengelige Kafka-topics med støtte for sletting av poster`() {
        every { kafkaTopicOperationsService.getAvailableTopics() } returns
            listOf(
                TopicConfig(
                    name = "aiven-topic",
                    location = TopicLocation.AIVEN,
                    keyDeserializerType = DeserializerType.STRING,
                    valueDeserializerType = DeserializerType.STRING,
                    isolationLevel = null,
                ),
                TopicConfig(
                    name = "on-prem-topic",
                    location = TopicLocation.ON_PREM,
                    keyDeserializerType = DeserializerType.STRING,
                    valueDeserializerType = DeserializerType.STRING,
                    isolationLevel = null,
                ),
            )

        val result = mockMvc.perform(get("/api/kafka/available-topics"))

        result
            .andExpect(status().isOk)
            .andExpect(
                content().json(
                    """[{"name":"aiven-topic","supportsRecordDeletion":true},{"name":"on-prem-topic","supportsRecordDeletion":false}]""",
                    JsonCompareMode.STRICT,
                ),
            )
        verify(exactly = 1) { kafkaTopicOperationsService.getAvailableTopics() }
    }

    @Test
    fun `Sletter poster for et støttet Kafka-topic og videresender parametrene til tjenesten`() {
        justRun {
            kafkaTopicOperationsService.deleteRecords(
                topicName = "aiven-topic",
                partition = 2,
                beforeOffset = 42,
            )
        }

        val result = mockMvc.perform(
            post("/api/kafka/delete-records")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""{"topicName":"aiven-topic","topicPartition":2,"beforeOffset":42}"""),
        )

        result.andExpect(status().isNoContent)
        verify(exactly = 1) {
            kafkaTopicOperationsService.deleteRecords(
                topicName = "aiven-topic",
                partition = 2,
                beforeOffset = 42,
            )
        }
    }

    @Test
    fun `Returnerer ikke implementert når Kafka-topicet ikke støtter sletting av poster`() {
        every {
            kafkaTopicOperationsService.deleteRecords(
                topicName = "on-prem-topic",
                partition = 0,
                beforeOffset = 42,
            )
        } throws
            KafkaAdminOperationNotSupportedException()

        val result = mockMvc.perform(
            post("/api/kafka/delete-records")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""{"topicName":"on-prem-topic","topicPartition":0,"beforeOffset":42}"""),
        )

        result
            .andExpect(status().isNotImplemented)
            .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
            .andExpect(jsonPath("$.detail").value("Kafka admin operations are not supported for this topic"))
        verify(exactly = 1) {
            kafkaTopicOperationsService.deleteRecords(
                topicName = "on-prem-topic",
                partition = 0,
                beforeOffset = 42,
            )
        }
    }

    @Test
    fun `Skjuler interne Kafka-feildetaljer når sletting av poster feiler`() {
        val sensitiveDetail = "sasl.******"
        every {
            kafkaTopicOperationsService.deleteRecords(
                topicName = "aiven-topic",
                partition = 2,
                beforeOffset = 42,
            )
        } throws KafkaRecordDeletionException(
            cause = IllegalStateException(sensitiveDetail),
        )

        val result = mockMvc.perform(
            post("/api/kafka/delete-records")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""{"topicName":"aiven-topic","topicPartition":2,"beforeOffset":42}"""),
        )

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
        every {
            kafkaTopicOperationsService.deleteRecords(
                topicName = "aiven-topic",
                partition = 0,
                beforeOffset = -1,
            )
        } throws NegativeRecordDeletionOffsetException()

        val result = mockMvc.perform(
            post("/api/kafka/delete-records")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""{"topicName":"aiven-topic","topicPartition":0,"beforeOffset":-1}"""),
        )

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
        val offsets = listOf(
            PartitionOffset(
                partition = 0,
                offset = 42,
            ),
            PartitionOffset(
                partition = 1,
                offset = 84,
            ),
        )
        val request = GetLastRecordOffsetsRequest("aiven-topic")
        every { kafkaTopicOperationsService.getLastRecordOffsets(request.topicName) } returns offsets

        val result = mockMvc.perform(
            post("/api/kafka/get-last-record-offsets")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""{"topicName":"aiven-topic"}"""),
        )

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
        (val topicName, val topicPartition) = GetLastRecordOffsetRequest(
            topicName = "aiven-topic",
            topicPartition = 0,
        )
        every {
            kafkaTopicOperationsService.getLastRecordOffset(
                topicName = topicName,
                partition = topicPartition,
            )
        } returns 42

        val result = mockMvc.perform(
            post("/api/kafka/get-last-record-offset")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""{"topicName":"aiven-topic","topicPartition":0}"""),
        )

        result
            .andExpect(status().isOk)
            .andExpect(content().json("""{"latestRecordOffset":42}"""))
        verify(exactly = 1) {
            kafkaTopicOperationsService.getLastRecordOffset(
                topicName = topicName,
                partition = topicPartition,
            )
        }
    }
}
