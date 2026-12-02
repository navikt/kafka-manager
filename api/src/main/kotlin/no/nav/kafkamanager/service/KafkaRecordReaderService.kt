package no.nav.kafkamanager.service

import no.nav.kafkamanager.controller.KafkaAdminController
import no.nav.kafkamanager.domain.KafkaRecord
import no.nav.kafkamanager.utils.ConsumerRecordMapper
import no.nav.kafkamanager.utils.DtoMappers.toKafkaRecordHeader
import org.apache.kafka.common.TopicPartition
import org.apache.kafka.common.errors.TimeoutException
import org.springframework.http.HttpStatus
import org.springframework.stereotype.Service
import org.springframework.web.server.ResponseStatusException
import java.time.Duration
import java.util.Locale

/**
 * Leser poster fra Kafka-topics og filtrerer resultatet ved behov.
 *
 * @param kafkaClientFactory oppretter Kafka-consumer-klienter for Kafka-topicene.
 */
@Service
class KafkaRecordReaderService(
    private val kafkaClientFactory: KafkaClientFactory,
) {
    /**
     * Leser poster fram til partisjonenes opprinnelige endeforskyvninger eller ønsket antall er nådd.
     *
     * Startforskyvningen avgrenses til hver partisjons tilgjengelige intervall. Ved lesing fra slutten
     * beregnes den separat per partisjon. Et eventuelt tekstfilter brukes på nøkkel og verdi.
     *
     * @param request inneholder Kafka-topic, partisjonsvalg, startforskyvning, maksimal mengde og filter.
     * @return de leste postene, begrenset til det maksimale antallet som er angitt i forespørselen.
     * @throws ResponseStatusException hvis pollingen ikke fullføres innen 30 sekunder.
     */
    fun readTopic(request: KafkaAdminController.ReadTopicRequest): List<KafkaRecord> {
        val kafkaConsumer = kafkaClientFactory.createKafkaConsumerForTopic(
            consumerGroupId = null,
            topicName = request.topicName,
        )
        val kafkaRecords = ArrayList<KafkaRecord>()

        kafkaConsumer.use { consumer ->
            val topicPartitions: List<TopicPartition> = if (request.topicAllPartitions) {
                consumer.partitionsFor(request.topicName).map {
                    TopicPartition(it.topic(), it.partition())
                }
            } else {
                listOf(TopicPartition(request.topicName, request.topicPartition))
            }

            val maxRecords = request.maxRecords
            if (topicPartitions.isEmpty() || maxRecords == 0) {
                return emptyList()
            }

            val beginningOffsets = consumer.beginningOffsets(topicPartitions)
            val endOffsets = consumer.endOffsets(topicPartitions)
            consumer.assign(topicPartitions)
            val pendingPartitions = topicPartitions.filterTo(mutableSetOf()) { partition ->
                val endOffset = endOffsets.getValue(partition)
                val fromOffset = if (request.fromEnd) endOffset - maxRecords else request.fromOffset
                val startOffset = fromOffset.coerceIn(beginningOffsets.getValue(partition), endOffset)
                consumer.seek(partition, startOffset)
                startOffset < endOffset
            }
            consumer.pause(topicPartitions.filterNot { it in pendingPartitions })
            val deadline = System.nanoTime() + Duration.ofSeconds(30).toNanos()

            while (kafkaRecords.size < maxRecords && pendingPartitions.isNotEmpty()) {
                val consumerRecords = consumer.poll(minOf(remainingTimeout(deadline), Duration.ofSeconds(1)))

                // Nye poster etter oppslaget av endeforskyvninger tilhører ikke denne lesingen.
                val kafkaRecordsBatch = consumerRecords.records(request.topicName).filter {
                    it.offset() < endOffsets.getValue(TopicPartition(it.topic(), it.partition()))
                }.map {
                    val stringRecord = ConsumerRecordMapper.mapConsumerRecord(it)
                    toKafkaRecordHeader(stringRecord)
                }

                val filteredRecords = filterRecords(
                    filter = request.filter,
                    records = kafkaRecordsBatch,
                )

                kafkaRecords.addAll(filteredRecords)
                if (kafkaRecords.size >= maxRecords) {
                    break
                }

                val completedPartitions = pendingPartitions.filter {
                    val position = try {
                        consumer.position(it, remainingTimeout(deadline))
                    } catch (e: TimeoutException) {
                        throw ResponseStatusException(HttpStatus.GATEWAY_TIMEOUT, "Timed out reading Kafka records", e)
                    }
                    position >= endOffsets.getValue(it)
                }
                consumer.pause(completedPartitions)
                pendingPartitions.removeAll(completedPartitions.toSet())
            }

            return kafkaRecords.take(request.maxRecords)
        }
    }

    private fun remainingTimeout(deadline: Long): Duration {
        val remainingNanos = deadline - System.nanoTime()
        if (remainingNanos <= 0) {
            throw ResponseStatusException(HttpStatus.GATEWAY_TIMEOUT, "Timed out reading Kafka records")
        }
        return Duration.ofNanos(remainingNanos)
    }

    companion object {
        /**
         * Filtrerer poster etter tekst i nøkkel eller verdi.
         *
         * Sammenligningen ignorerer forskjeller i store og små bokstaver etter gjeldende standardlokale,
         * samt vanlige mellomrom og LF-linjeskift. Et manglende eller blankt filter gir alle postene tilbake.
         *
         * @param filter filteret som skal brukes, eller `null` for å ikke filtrere.
         * @param records postene som skal filtreres.
         * @return postene som samsvarer med filteret, i opprinnelig rekkefølge.
         */
        fun filterRecords(
            filter: KafkaAdminController.RecordFilter?,
            records: List<KafkaRecord>,
        ): List<KafkaRecord> {
            if (filter == null || filter.text.isNullOrBlank()) {
                return records
            }

            return records.filter {
                val filterText = insensitiveText(filter.text)
                val keyMatches = it.key != null && insensitiveText(it.key).contains(filterText)
                val valueMatches = it.value != null && insensitiveText(it.value).contains(filterText)

                return@filter keyMatches || valueMatches
            }
        }

        /**
         * Gjør tekst om til sammenligningsformat ved å bruke gjeldende standardlokale og fjerne
         * vanlige mellomrom og LF-linjeskift.
         *
         * @param str teksten som skal normaliseres.
         * @return teksten med små bokstaver uten vanlige mellomrom eller LF-linjeskift.
         */
        private fun insensitiveText(str: String): String = str
            .lowercase(Locale.getDefault())
            .replace(" ", "")
            .replace("\n", "")
    }
}
