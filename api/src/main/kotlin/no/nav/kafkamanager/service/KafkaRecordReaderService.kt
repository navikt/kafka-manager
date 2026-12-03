package no.nav.kafkamanager.service

import no.nav.kafkamanager.controller.KafkaAdminController
import no.nav.kafkamanager.domain.KafkaRecord
import org.apache.kafka.clients.consumer.KafkaConsumer
import org.apache.kafka.common.TopicPartition
import org.springframework.stereotype.Service
import org.springframework.web.server.ResponseStatusException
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
     * utvides søket bakover i stadig større vinduer til ønsket antall treff eller starten er nådd.
     * Et eventuelt tekstfilter brukes på nøkkel og verdi. Alle vinduene deler samme tidsbudsjett.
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

        kafkaConsumer.use { consumer ->
            val topicPartitions = topicPartitions(consumer, request)
            if (topicPartitions.isEmpty() || request.maxRecords == 0) {
                return emptyList()
            }

            val beginningOffsets = consumer.beginningOffsets(topicPartitions)
            val endOffsets = consumer.endOffsets(topicPartitions)
            consumer.assign(topicPartitions)

            return KafkaTopicReader(consumer, request, topicPartitions, beginningOffsets, endOffsets).read()
        }
    }

    /**
     * Finner alle partisjoner via Kafka-metadata, eller bruker partisjonen angitt i forespørselen.
     * Oppretter ikke abonnement eller tilordning på consumeren.
     */
    private fun topicPartitions(
        consumer: KafkaConsumer<Any?, Any?>,
        request: KafkaAdminController.ReadTopicRequest,
    ): List<TopicPartition> = if (request.topicAllPartitions) {
        consumer.partitionsFor(request.topicName).map { TopicPartition(it.topic(), it.partition()) }
    } else {
        listOf(TopicPartition(request.topicName, request.topicPartition))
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
