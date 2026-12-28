package no.nav.kafkamanager.domain

/**
 * Lagrer committed offset for én partisjon i en consumer-gruppe.
 *
 * @property partition partisjonsnummeret offseten gjelder for.
 * @property offset lagret offset i partisjonen.
 */
data class ConsumerOffset(
    val partition: Int,
    val offset: Long,
)
