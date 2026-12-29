package no.nav.kafkamanager.security

import com.ninjasquad.springmockk.MockkBean
import io.mockk.justRun
import io.mockk.verify
import jakarta.servlet.http.Cookie
import no.nav.kafkamanager.adapter.inbound.web.KafkaConsumerGroupController
import no.nav.kafkamanager.adapter.inbound.web.KafkaRecordReadController
import no.nav.kafkamanager.adapter.inbound.web.KafkaTopicOperationsController
import no.nav.kafkamanager.application.service.KafkaConsumerGroupService
import no.nav.kafkamanager.application.service.KafkaRecordReaderService
import no.nav.kafkamanager.application.service.KafkaTopicOperationsService
import no.nav.kafkamanager.config.SecurityConfig
import org.hamcrest.Matchers.startsWith
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest
import org.springframework.context.annotation.Import
import org.springframework.http.HttpMethod
import org.springframework.http.MediaType
import org.springframework.mock.web.MockHttpSession
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity
import org.springframework.security.core.authority.SimpleGrantedAuthority
import org.springframework.security.core.context.SecurityContextHolder
import org.springframework.security.web.context.HttpSessionSecurityContextRepository
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.request
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.header
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status

/** Tester autentisering av beskyttede applikasjonsendepunkter. */
@EnableWebSecurity
@WebMvcTest(
    controllers = [
        KafkaTopicOperationsController::class,
        KafkaConsumerGroupController::class,
        KafkaRecordReadController::class,
    ],
    properties = [
        "app.oauth2.callback-path=/oauth2/callback",
        "spring.security.oauth2.client.registration.azure.client-id=test-client",
    ],
)
@Import(SecurityConfig::class, OAuthTestClientConfiguration::class)
class AuthenticationTest
    @Autowired
    constructor(
        private val mockMvc: MockMvc,
        @MockkBean private val kafkaConsumerGroupService: KafkaConsumerGroupService,
        @Suppress("UNUSED_PARAMETER") @MockkBean private val kafkaTopicOperationsService: KafkaTopicOperationsService,
        @Suppress("UNUSED_PARAMETER") @MockkBean private val kafkaRecordReaderService: KafkaRecordReaderService,
    ) {
        @ParameterizedTest(name = "{0} {1} svarer 401 uten sesjon")
        @CsvSource(
            "GET, /api/kafka/available-topics",
            "POST, /api/kafka/read-topic",
            "POST, /api/kafka/get-consumer-offsets",
            "POST, /api/kafka/get-last-record-offsets",
            "POST, /api/kafka/set-consumer-offset",
            "POST, /api/kafka/get-consumer-groups",
            "POST, /api/kafka/delete-records",
        )
        fun `Svarer 401 for API-kall uten autentisert sesjon`(
            method: String,
            path: String,
        ) {
            // Arrange
            val csrfCookie = if (method.equals(HttpMethod.POST.name(), ignoreCase = true)) {
                getCsrfCookie()
            } else {
                null
            }

            val securedRequest = request(HttpMethod.valueOf(method), path).accept(MediaType.APPLICATION_JSON).apply {
                csrfCookie?.let {
                    cookie(it)
                    header("X-XSRF-TOKEN", it.value)
                }
            }

            // Act
            val result = mockMvc.perform(securedRequest)

            // Assert
            result
                .andExpect(status().isUnauthorized)
                .andExpect(header().doesNotExist("Location"))
            assertNull(
                result
                    .andReturn()
                    .request
                    .getSession(false)
                    ?.getAttribute("SPRING_SECURITY_SAVED_REQUEST"),
            )
        }

        @ParameterizedTest(name = "{0} krever OAuth2-login")
        @CsvSource("/", "/index.html")
        fun `Starter OAuth2-login ved sidenavigasjon uten sesjon`(path: String) {
            mockMvc
                .perform(get(path).accept(MediaType.TEXT_HTML))
                .andExpect(status().is3xxRedirection)
                .andExpect(redirectedUrl("/oauth2/authorization/azure"))
        }

        @Test
        fun `Svarer 401 ved utløpt sesjon selv om klienten godtar HTML`() {
            mockMvc
                .perform(
                    get("/api/kafka/available-topics")
                        .accept(MediaType.TEXT_HTML)
                        .with {
                            it.requestedSessionId = "expired-session"
                            it.isRequestedSessionIdValid = false
                            it
                        },
                ).andExpect(status().isUnauthorized)
                .andExpect(header().doesNotExist("Location"))
        }

        @Test
        fun `API-kall erstatter ikke lagret sidenavigasjon etter innlogging`() {
            val session = MockHttpSession()
            mockMvc
                .perform(get("/").accept(MediaType.TEXT_HTML).session(session))
                .andExpect(status().is3xxRedirection)
            val savedRequest = requireNotNull(session.getAttribute("SPRING_SECURITY_SAVED_REQUEST"))

            mockMvc
                .perform(get("/api/kafka/available-topics").accept(MediaType.APPLICATION_JSON).session(session))
                .andExpect(status().isUnauthorized)

            assertSame(savedRequest, session.getAttribute("SPRING_SECURITY_SAVED_REQUEST"))
        }

        @ParameterizedTest(name = "Avviser {0} uten CSRF-token")
        @CsvSource(
            "/api/kafka/set-consumer-offset",
            "/api/kafka/delete-records",
        )
        fun `Avviser POST-kall uten CSRF-token`(path: String) {
            mockMvc
                .perform(request(HttpMethod.POST, path))
                .andExpect(status().isForbidden)
        }

        @Test
        fun `Godtar offset-endring med gyldig CSRF-cookie og header`() {
            val csrfCookie = getCsrfCookie()

            justRun {
                kafkaConsumerGroupService.setConsumerOffset(
                    groupId = GROUP_ID,
                    topicName = TOPIC_NAME,
                    partition = TOPIC_PARTITION,
                    offset = OFFSET,
                )
            }

            mockMvc
                .perform(
                    setOffsetRequest(
                        csrfCookie = csrfCookie,
                        csrfHeader = csrfCookie.value,
                    ),
                ).andExpect(status().isOk)

            verify(exactly = 1) {
                kafkaConsumerGroupService.setConsumerOffset(
                    groupId = GROUP_ID,
                    topicName = TOPIC_NAME,
                    partition = TOPIC_PARTITION,
                    offset = OFFSET,
                )
            }
        }

        @Test
        fun `Avviser autentisert offset-endring uten CSRF-header`() {
            val csrfCookie = getCsrfCookie()

            mockMvc
                .perform(
                    setOffsetRequest(
                        csrfCookie = csrfCookie,
                        csrfHeader = null,
                    ),
                ).andExpect(status().isForbidden)

            verify(exactly = 0) {
                kafkaConsumerGroupService.setConsumerOffset(
                    groupId = any(),
                    topicName = any(),
                    partition = any(),
                    offset = any(),
                )
            }
        }

        @Test
        fun `Avviser autentisert offset-endring med feil CSRF-header`() {
            val csrfCookie = getCsrfCookie()

            mockMvc
                .perform(
                    setOffsetRequest(
                        csrfCookie = csrfCookie,
                        csrfHeader = "not-the-cookie-token",
                    ),
                ).andExpect(status().isForbidden)

            verify(exactly = 0) {
                kafkaConsumerGroupService.setConsumerOffset(
                    groupId = any(),
                    topicName = any(),
                    partition = any(),
                    offset = any(),
                )
            }
        }

        @Test
        fun `Eksponerer CSRF-cookie som frontend kan lese`() {
            val csrfCookie = getCsrfCookie()

            assertFalse(csrfCookie.isHttpOnly)
            assertTrue(csrfCookie.value.isNotBlank())
        }

        @Test
        fun `Starter OAuth2-login med klientregistreringen`() {
            // Arrange
            val authorizationRequest = get("/oauth2/authorization/azure")

            // Act
            val result = mockMvc.perform(authorizationRequest)

            // Assert
            result
                .andExpect(status().is3xxRedirection)
                .andExpect(header().string("Location", startsWith("https://idp.invalid/authorize")))
        }

        private fun getCsrfCookie(): Cookie = requireNotNull(
            mockMvc
                .perform(get("/api/kafka/available-topics"))
                .andReturn()
                .response
                .getCookie("XSRF-TOKEN"),
        )

        private fun setOffsetRequest(
            csrfCookie: Cookie,
            csrfHeader: String?,
        ): MockHttpServletRequestBuilder = request(HttpMethod.POST, "/api/kafka/set-consumer-offset")
            .session(authenticatedSession())
            .cookie(csrfCookie)
            .apply {
                csrfHeader?.let { header("X-XSRF-TOKEN", it) }
            }.contentType(MediaType.APPLICATION_JSON)
            .content("""{"groupId":"$GROUP_ID","topicName":"$TOPIC_NAME","topicPartition":$TOPIC_PARTITION,"offset":$OFFSET}""")

        private fun authenticatedSession(): MockHttpSession {
            val securityContext = SecurityContextHolder.createEmptyContext()
            securityContext.authentication = UsernamePasswordAuthenticationToken(
                "test-user",
                "test-credentials",
                listOf(SimpleGrantedAuthority("ROLE_USER")),
            )
            return MockHttpSession().apply {
                setAttribute(HttpSessionSecurityContextRepository.SPRING_SECURITY_CONTEXT_KEY, securityContext)
            }
        }

        private companion object {
            const val GROUP_ID = "test-group"
            const val TOPIC_NAME = "test-topic"
            const val TOPIC_PARTITION = 0
            const val OFFSET = 42L
        }
    }
