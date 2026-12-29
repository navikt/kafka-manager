package no.nav.kafkamanager.adapter.inbound.web

import com.ninjasquad.springmockk.MockkBean
import io.mockk.every
import io.mockk.verify
import no.nav.kafkamanager.application.error.InvalidRecordLimitException
import no.nav.kafkamanager.application.error.RecordReadTimeoutException
import no.nav.kafkamanager.application.query.ReadTopicQuery
import no.nav.kafkamanager.application.query.RecordFilter as ApplicationRecordFilter
import no.nav.kafkamanager.application.service.KafkaRecordReaderService
import no.nav.kafkamanager.domain.KafkaRecord
import no.nav.kafkamanager.domain.KafkaRecordHeader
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
    controllers = [KafkaRecordReadController::class],
    excludeAutoConfiguration = [
        OAuth2ClientAutoConfiguration::class,
        OAuth2ClientWebSecurityAutoConfiguration::class,
    ],
)
class KafkaRecordReadControllerTest
@Autowired
constructor(
    private val mockMvc: MockMvc,
    @MockkBean private val kafkaRecordReaderService: KafkaRecordReaderService,
) : KafkaControllerWebMvcTestBase() {
    @Test
    fun `Videresender lesing fra slutten av alle partisjoner til lesertjenesten`() {
        val query = ReadTopicQuery(
            topicName = "aiven-topic",
            topicAllPartitions = true,
            topicPartition = 0,
            maxRecords = 50,
            fromOffset = 0,
            filter = null,
            fromEnd = true,
        )
        every { kafkaRecordReaderService.readTopic(query) } returns emptyList()

        val result = mockMvc.perform(
            post("/api/kafka/read-topic")
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    """{"topicName":"aiven-topic","topicAllPartitions":true,"topicPartition":0,"maxRecords":50,"fromOffset":0,"filter":null,"fromEnd":true}""",
                ),
        )

        result.andExpect(status().isOk).andExpect(content().json("[]"))
        verify(exactly = 1) { kafkaRecordReaderService.readTopic(query) }
    }

    @Test
    fun `Leser poster og videresender forespørselen til lesertjenesten`() {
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
                headers = listOf(
                    KafkaRecordHeader(
                        name = "trace-id",
                        value = "trace-123",
                    ),
                ),
                timestamp = 123,
                offset = 42,
            ),
        )
        every { kafkaRecordReaderService.readTopic(query) } returns records

        val result = mockMvc.perform(
            post("/api/kafka/read-topic")
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    """{"topicName":"aiven-topic","topicAllPartitions":false,"topicPartition":0,"maxRecords":10,"fromOffset":0,"filter":{"text":"match"}}""",
                ),
        )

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
        val query = ReadTopicQuery(
            topicName = "aiven-topic",
            topicAllPartitions = false,
            topicPartition = 0,
            maxRecords = 101,
            fromOffset = 0,
            filter = null,
        )
        every { kafkaRecordReaderService.readTopic(query) } throws InvalidRecordLimitException()

        val result = mockMvc.perform(
            post("/api/kafka/read-topic")
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    """{"topicName":"aiven-topic","topicAllPartitions":false,"topicPartition":0,"maxRecords":101,"fromOffset":0,"filter":null}""",
                ),
        )

        result
            .andExpect(status().isBadRequest)
            .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
            .andExpect(jsonPath("$.detail").value("maxRecords must be between 0 and 100"))
        verify(exactly = 1) { kafkaRecordReaderService.readTopic(query) }
    }

    @Test
    fun `Returnerer gateway timeout når postlesingen overskrider tidsbudsjettet`() {
        val query = ReadTopicQuery(
            topicName = "aiven-topic",
            topicAllPartitions = false,
            topicPartition = 0,
            maxRecords = 10,
            fromOffset = 0,
            filter = null,
        )
        every { kafkaRecordReaderService.readTopic(query) } throws RecordReadTimeoutException()

        val result = mockMvc.perform(
            post("/api/kafka/read-topic")
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    """{"topicName":"aiven-topic","topicAllPartitions":false,"topicPartition":0,"maxRecords":10,"fromOffset":0,"filter":null}""",
                ),
        )

        result
            .andExpect(status().isGatewayTimeout)
            .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
            .andExpect(jsonPath("$.detail").value("Timed out reading Kafka records"))
        verify(exactly = 1) { kafkaRecordReaderService.readTopic(query) }
    }
}
