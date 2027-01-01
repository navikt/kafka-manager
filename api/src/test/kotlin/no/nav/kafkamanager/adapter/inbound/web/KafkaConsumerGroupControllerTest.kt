package no.nav.kafkamanager.adapter.inbound.web

import com.ninjasquad.springmockk.MockkBean
import io.kotest.core.extensions.ApplyExtension
import io.kotest.extensions.spring.SpringExtension
import io.mockk.every
import io.mockk.justRun
import io.mockk.verify
import no.nav.kafkamanager.application.error.NegativeConsumerOffsetException
import no.nav.kafkamanager.application.error.TopicConfigurationNotFoundException
import no.nav.kafkamanager.application.service.KafkaConsumerGroupService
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
@ApplyExtension(SpringExtension::class)
class KafkaConsumerGroupControllerTest(
    mockMvc: MockMvc,
    @MockkBean private val kafkaConsumerGroupService: KafkaConsumerGroupService,
) : KafkaControllerWebMvcTestBase({
        "Henter consumer-grupper fra consumer-gruppetjenesten" {
            val topicName = "aiven-topic"
            every { kafkaConsumerGroupService.getConsumerGroups(topicName) } returns listOf("group")

            val result = mockMvc.perform(
                post("/api/kafka/get-consumer-groups")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content("""{"topicName":"$topicName"}"""),
            )

            result
                .andExpect(status().isOk)
                .andExpect(content().json("""["group"]"""))
            verify(exactly = 1) { kafkaConsumerGroupService.getConsumerGroups(topicName) }
        }

        "Returnerer ProblemDetail med generisk detalj for ugyldig JSON" {
            val result = mockMvc.perform(
                post("/api/kafka/get-consumer-groups")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content("{"),
            )

            result
                .andExpect(status().isBadRequest)
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.status").value(400))
                .andExpect(jsonPath("$.detail").value("Forespørselen inneholder ugyldige data"))
        }

        "Returnerer ProblemDetail med generisk detalj når påkrevde felt mangler" {
            val result = mockMvc.perform(
                post("/api/kafka/get-consumer-groups")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content("{}"),
            )

            result
                .andExpect(status().isBadRequest)
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.status").value(400))
                .andExpect(jsonPath("$.detail").value("Forespørselen inneholder ugyldige data"))
        }

        "Returnerer bad request med ProblemDetail når topic ikke finnes i konfigurasjon" {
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

        "Henter committed offsets fra consumer-gruppetjenesten" {
            val groupId = "group"
            val topicName = "aiven-topic"
            every {
                kafkaConsumerGroupService.getConsumerOffsets(
                    groupId = groupId,
                    topicName = topicName,
                )
            } returns emptyList()

            val result = mockMvc.perform(
                post("/api/kafka/get-consumer-offsets")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content("""{"groupId":"$groupId","topicName":"$topicName"}"""),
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

        "Setter en consumer-offset ved å videresende forespørselen til tjenesten" {
            val groupId = "group"
            val topicName = "aiven-topic"
            val topicPartition = 0
            val offset = 42L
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
                    .content("""{"groupId":"$groupId","topicName":"$topicName","topicPartition":$topicPartition,"offset":$offset}"""),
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

        "Returnerer bad request med ProblemDetail når consumer-offset er negativ" {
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
    })
