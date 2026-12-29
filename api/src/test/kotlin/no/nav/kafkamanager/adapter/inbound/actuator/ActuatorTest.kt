package no.nav.kafkamanager.adapter.inbound.actuator

import io.kotest.core.extensions.ApplyExtension
import io.kotest.core.spec.style.StringSpec
import io.kotest.extensions.spring.SpringExtension
import io.kotest.matchers.shouldBe
import no.nav.kafkamanager.Application
import no.nav.kafkamanager.security.OAuthTestClientConfiguration
import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureRestTestClient
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.test.web.server.LocalManagementPort
import org.springframework.context.annotation.Import
import org.springframework.test.web.servlet.client.RestTestClient
import org.springframework.test.web.servlet.client.expectBody
import org.springframework.web.util.UriComponentsBuilder

/** Tester anonym tilgang til Kafka Managers Actuator-endepunkter. */
@SpringBootTest(
    webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
    classes = [Application::class],
    properties = [
        "app.env.app-config-json={\"topics\":[]}",
        "spring.security.oauth2.client.registration.azure.client-id=test-client",
    ],
)
@Import(OAuthTestClientConfiguration::class)
@AutoConfigureRestTestClient
@ApplyExtension(SpringExtension::class)
class ActuatorTest(
    @LocalManagementPort managementPort: Int,
    restTestClient: RestTestClient,
) : StringSpec({
        "Gir OK for anonym forespørsel til liveness" {
            // Arrange
            val uri = UriComponentsBuilder
                .fromUriString("http://localhost:{port}/internal/health/liveness")
                .buildAndExpand(managementPort)
                .toUri()

            // Act
            val response = restTestClient.get().uri(uri).exchange()

            // Assert
            response.expectStatus().isOk
            response.expectBody<String>().returnResult().responseBody shouldBe """{"status":"UP"}"""
        }

        "Gir OK for anonym forespørsel til readiness" {
            // Arrange
            val uri = UriComponentsBuilder
                .fromUriString("http://localhost:{port}/internal/health/readiness")
                .buildAndExpand(managementPort)
                .toUri()

            // Act
            val response = restTestClient.get().uri(uri).exchange()

            // Assert
            response.expectStatus().isOk
            response.expectBody<String>().returnResult().responseBody shouldBe """{"status":"UP"}"""
        }

        "Gir OK for anonym forespørsel til Prometheus" {
            // Arrange
            val uri = UriComponentsBuilder
                .fromUriString("http://localhost:{port}/internal/prometheus")
                .buildAndExpand(managementPort)
                .toUri()

            // Act
            val response = restTestClient.get().uri(uri).exchange()

            // Assert
            response.expectStatus().isOk
        }
    })
