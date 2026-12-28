package no.nav.kafkamanager.domain

/**
 * Kafka-post brukt internt mellom adaptere, applikasjonslag og web-responsmapping.
 *
 * @property partition partisjonen posten kommer fra.
 * @property key postens nøkkel.
 * @property value postens verdi.
 * @property headers postens headers.
 * @property timestamp tidspunktet posten ble skrevet i Kafka.
 * @property offset postens offset i partisjonen.
 */
data class KafkaRecord(
    val partition: Int,
    val key: String?,
    val value: String?,
    val headers: List<KafkaRecordHeader>,
    val timestamp: Long,
    val offset: Long,
)

/**
 * Header for en Kafka-post.
 *
 * @property name headernavn.
 * @property value headerverdi.
 */
data class KafkaRecordHeader(
    val name: String,
    val value: String?,
)
