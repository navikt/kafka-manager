package no.nav.kafkamanager.application.model

data class ReadTopicQuery(
    val topicName: String,
    val topicAllPartitions: Boolean,
    val topicPartition: Int,
    val maxRecords: Int,
    val fromOffset: Long,
    val filter: RecordFilter?,
    val fromEnd: Boolean = false,
)

@JvmInline
value class RecordFilter(
    val text: String,
)
