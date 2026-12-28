package no.nav.kafkamanager.domain

/**
 * Konfigurasjon for ett Kafka-topic som tjenesten kan operere på.
 *
 * @property name topicnavn.
 * @property location hvor topicet er plassert (Aiven eller on-prem).
 * @property keyDeserializerType deserializer som brukes for nøkkel.
 * @property valueDeserializerType deserializer som brukes for verdi.
 * @property isolationLevel valgfritt isolasjonsnivå for consumer.
 */
data class TopicConfig(
    val name: String,
    val location: TopicLocation,
    val keyDeserializerType: DeserializerType,
    val valueDeserializerType: DeserializerType,
    val isolationLevel: String?,
) {
    /** Om topicet støtter sletting av poster via Kafka admin-operasjoner. */
    val supportsRecordDeletion: Boolean
        get() = location == TopicLocation.AIVEN
}

/** Lokasjon for Kafka-topicet. */
enum class TopicLocation {
    /** Topic i on-prem Kafka-miljø. */
    ON_PREM,

    /** Topic i Aiven Kafka-miljø. */
    AIVEN,
}

/** Støttede deserializer-typer for nøkler og verdier. */
enum class DeserializerType {
    STRING,
    DOUBLE,
    FLOAT,
    INTEGER,
    LONG,
    SHORT,
    UUID,
    AVRO,
}
