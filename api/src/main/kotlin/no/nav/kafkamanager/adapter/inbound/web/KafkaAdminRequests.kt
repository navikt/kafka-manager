package no.nav.kafkamanager.adapter.inbound.web

/**
 * Inndata for lesing av poster fra et Kafka-topic.
 *
 * @property topicName navnet på Kafka-topicet.
 * @property topicAllPartitions om alle partisjoner skal leses.
 * @property topicPartition partisjonen som leses når `topicAllPartitions` er `false`.
 * @property maxRecords maksimalt antall poster i svaret.
 * @property fromOffset startforskyvningen.
 * @property filter valgfritt tekstfilter for nøkkel og verdi.
 * @property fromEnd beregn startforskyvningen fra slutten av hver partisjon i stedet for `fromOffset`.
 */
data class ReadTopicRequest(
    val topicName: String,
    val topicAllPartitions: Boolean,
    val topicPartition: Int,
    val maxRecords: Int,
    val fromOffset: Long,
    val filter: RecordFilter?,
    val fromEnd: Boolean = false,
)

/**
 * Tekst som brukes til å filtrere nøkkel og verdi i poster.
 *
 * @property text teksten som skal finnes i nøkkelen eller verdien.
 */
data class RecordFilter(
    val text: String?,
)

/**
 * Inndata for å hente endeforskyvningen til én partisjon.
 *
 * @property topicName navnet på Kafka-topicet.
 * @property topicPartition partisjonsnummeret.
 */
data class GetLastRecordOffsetRequest(
    val topicName: String,
    val topicPartition: Int,
)

/**
 * Inndata for å hente endeforskyvningene til alle partisjonene i et Kafka-topic.
 *
 * @property topicName navnet på Kafka-topicet.
 */
data class GetLastRecordOffsetsRequest(
    val topicName: String,
)

/**
 * Inndata for å hente consumer-gruppens committed offsets.
 *
 * @property groupId ID-en til consumer-gruppen.
 * @property topicName navnet på Kafka-topicet.
 */
data class GetConsumerOffsetsRequest(
    val groupId: String,
    val topicName: String,
)

/**
 * Inndata for å endre offsetten til en consumer-gruppe.
 *
 * @property groupId ID-en til consumer-gruppen.
 * @property topicName navnet på Kafka-topicet.
 * @property topicPartition partisjonsnummeret.
 * @property offset den nye offsetten.
 */
data class SetConsumerOffsetRequest(
    val groupId: String,
    val topicName: String,
    val topicPartition: Int,
    val offset: Long,
)

/**
 * Inndata for å hente consumer-grupper som bruker et Kafka-topic.
 *
 * @property topicName navnet på Kafka-topicet.
 */
data class GetConsumerGroupsRequest(
    val topicName: String,
)

/**
 * Inndata for å slette poster fra en partisjon.
 *
 * @property topicName navnet på Kafka-topicet.
 * @property topicPartition partisjonsnummeret.
 * @property beforeOffset slett poster før denne forskyvningen.
 */
data class DeleteRecordsRequest(
    val topicName: String,
    val topicPartition: Int,
    val beforeOffset: Long,
)
