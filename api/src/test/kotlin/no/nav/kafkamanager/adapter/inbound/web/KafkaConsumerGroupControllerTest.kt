package no.nav.kafkamanager.adapter.inbound.web

import com.ninjasquad.springmockk.MockkBean
import io.mockk.every
import io.mockk.justRun
import io.mockk.verify
import no.nav.kafkamanager.application.error.NegativeConsumerOffsetException
import no.nav.kafkamanager.application.error.TopicConfigurationNotFoundException
import no.nav.kafkamanager.application.service.KafkaConsumerGroupService
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.security.oauth2.client.autoconfigure.OAuth2ClientAutoConfiguration
import org.springframework.boot.security.oauth2.client.autoconfigure.servlet.OAuth2ClientWebSecurityAutoConfiguration
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest
import org.springframework.http.MediaType
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.content
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status

@WebMvcTest(
    controllers = [KafkaConsumerGroupController::class],
    excludeAutoConfiguration = [
        OAuth2ClientAutoConfiguration::class,
        OAuth2ClientWebSecurityAutoConfiguration::class,
    ],
)
class KafkaConsumerGroupControllerTest
@Autowired
constructor(
    private val mockMvc: MockMvc,
    @MockkBean private val kafkaConsumerGroupService: KafkaConsumerGroupService,
) : KafkaControllerWebMvcTestBase() {
    @Test
    fun `Henter consumer-grupper fra consumer-gruppetjenesten`() {
        val request = GetConsumerGroupsRequest("aiven-topic")
        every { kafkaConsumerGroupService.getConsumerGroups(request.topicName) } returns listOf("group")

        val result = mockMvc.perform(
            post("/api/kafka/get-consumer-groups")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""{"topicName":"aiven-topic"}"""),
        )

        result
            .andExpect(status().isOk)
            .andExpect(content().json("""["group"]"""))
        verify(exactly = 1) { kafkaConsumerGroupService.getConsumerGroups(request.topicName) }
    }

    @Test
    fun `Returnerer bad request med ProblemDetail når topic ikke finnes i konfigurasjon`() {
        every { kafkaConsumerGroupService.getConsumerGroups("unknown-topic") } throws TopicConfigurationNotFoundException()

        val result = mockMvc.perform(
            post("/api/kafka/get-consumer-groups")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""{"topicName":"unknown-topic"}"""),
        )

        result
            .andExpect(status().isBadRequest)
            .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
            .andExpect(jsonPath("$.detail").value("Could not find config for topic"))
        verify(exactly = 1) { kafkaConsumerGroupService.getConsumerGroups("unknown-topic") }
    }

    @Test
    fun `Henter committed offsets fra consumer-gruppetjenesten`() {
        (val groupId, val topicName) = GetConsumerOffsetsRequest(
            groupId = "group",
            topicName = "aiven-topic",
        )
        every {
            kafkaConsumerGroupService.getConsumerOffsets(
                groupId = groupId,
                topicName = topicName,
            )
        } returns emptyList()

        val result = mockMvc.perform(
            post("/api/kafka/get-consumer-offsets")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""{"groupId":"group","topicName":"aiven-topic"}"""),
        )

        result
            .andExpect(status().isOk)
            .andExpect(content().json("[]"))
        verify(exactly = 1) {
            kafkaConsumerGroupService.getConsumerOffsets(
                groupId = groupId,
                topicName = topicName,
            )
        }
    }

    @Test
    fun `Setter en consumer-offset ved å videresende forespørselen til tjenesten`() {
        (val groupId, val topicName, val topicPartition, val offset) = SetConsumerOffsetRequest(
            groupId = "group",
            topicName = "aiven-topic",
            topicPartition = 0,
            offset = 42,
        )
        justRun {
            kafkaConsumerGroupService.setConsumerOffset(
                groupId = groupId,
                topicName = topicName,
                partition = topicPartition,
                offset = offset,
            )
        }

        val result = mockMvc.perform(
            post("/api/kafka/set-consumer-offset")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""{"groupId":"group","topicName":"aiven-topic","topicPartition":0,"offset":42}"""),
        )

        result.andExpect(status().isOk)
        verify(exactly = 1) {
            kafkaConsumerGroupService.setConsumerOffset(
                groupId = groupId,
                topicName = topicName,
                partition = topicPartition,
                offset = offset,
            )
        }
    }

    @Test
    fun `Returnerer bad request med ProblemDetail når consumer-offset er negativ`() {
        // Arrange
        every {
            kafkaConsumerGroupService.setConsumerOffset(
                groupId = "group",
                topicName = "aiven-topic",
                partition = 0,
                offset = -1,
            )
        } throws NegativeConsumerOffsetException()

        // Act
        val result = mockMvc.perform(
            post("/api/kafka/set-consumer-offset")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""{"groupId":"group","topicName":"aiven-topic","topicPartition":0,"offset":-1}"""),
        )

        // Assert
        result
            .andExpect(status().isBadRequest)
            .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
            .andExpect(jsonPath("$.detail").value("offset must be non-negative"))
    }
}
