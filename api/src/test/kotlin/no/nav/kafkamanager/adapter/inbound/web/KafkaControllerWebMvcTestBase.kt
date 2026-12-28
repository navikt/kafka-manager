package no.nav.kafkamanager.adapter.inbound.web

import no.nav.kafkamanager.Application
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.test.context.ContextConfiguration

/**
 * Felles testoppsett for controller-tester som verifiserer request-mapping og feilkontrakt uten security-filterkjeden.
 */
@AutoConfigureMockMvc(addFilters = false)
@ContextConfiguration(classes = [Application::class])
abstract class KafkaControllerWebMvcTestBase
