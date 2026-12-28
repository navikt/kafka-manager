package no.nav.kafkamanager.application

/**
 * Marker-annotasjon for applikasjonstjenester som skal registreres via component scan.
 *
 * Holder Spring-annotasjoner ute av tjenesteklassene, men gjør bean-registrering eksplisitt.
 */
@Target(AnnotationTarget.CLASS)
@Retention(AnnotationRetention.RUNTIME)
annotation class ApplicationService
