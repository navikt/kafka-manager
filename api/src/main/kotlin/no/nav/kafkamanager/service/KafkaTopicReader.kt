package no.nav.kafkamanager.service

import no.nav.kafkamanager.controller.KafkaAdminController
import no.nav.kafkamanager.domain.KafkaRecord
import no.nav.kafkamanager.service.KafkaRecordReaderService.Companion.filterRecords
import no.nav.kafkamanager.utils.ConsumerRecordMapper
import no.nav.kafkamanager.utils.DtoMappers.toKafkaRecordHeader
import org.apache.kafka.clients.consumer.KafkaConsumer
import org.apache.kafka.common.TopicPartition
import org.apache.kafka.common.errors.TimeoutException
import org.springframework.http.HttpStatus
import org.springframework.web.server.ResponseStatusException
import java.time.Duration

/**
 * Holder tilstanden for én leseforespørsel, uten å dele den med andre forespørsler.
 * Consumeren eies og lukkes av kalleren.
 *
 * Leser først vinduet nærmest ønsket startoffset. Ved lesing fra slutten søkes det deretter
 * bakover i større vinduer hvis resultatet mangler treff.
 *
 * [snapshotEndOffsets] ligger fast gjennom hele lesingen og utelukker nye poster.
 * [windowStartOffsets] og [windowEndOffsets] avgrenser vinduet som leses nå.
 * Alle vinduene bruker samme tidsfrist.
 */
internal class KafkaTopicReader(
    private val consumer: KafkaConsumer<Any?, Any?>,
    private val request: KafkaAdminController.ReadTopicRequest,
    private val topicPartitions: List<TopicPartition>,
    private val beginningOffsets: Map<TopicPartition, Long>,
    private val snapshotEndOffsets: Map<TopicPartition, Long>,
) {
    private val maxRecords = request.maxRecords
    private val kafkaRecords = ArrayList<KafkaRecord>()
    private val windowStartOffsets = topicPartitions
        .associateWith { partition ->
            val endOffset = snapshotEndOffsets.getValue(partition)
            val fromOffset = if (request.fromEnd) endOffset - maxRecords else request.fromOffset
            fromOffset.coerceIn(beginningOffsets.getValue(partition), endOffset)
        }.toMutableMap()
    private val windowEndOffsets = snapshotEndOffsets.toMutableMap()
    private val pendingPartitions = mutableSetOf<TopicPartition>()

    /** Leser opptil angitt antall treff med ett felles tidsbudsjett for alle vinduer. */
    fun read(): List<KafkaRecord> {
        seekInitialWindow()
        val deadline = System.nanoTime() + Duration.ofSeconds(30).toNanos()

        readCurrentWindow(deadline, stopAtRecordLimit = true)
        while (request.fromEnd && kafkaRecords.size < maxRecords && seekPreviousWindow()) {
            readCurrentWindow(deadline, stopAtRecordLimit = false)
        }

        return if (request.fromEnd) {
            kafkaRecords.groupBy { it.partition }.values.flatMap { records -> records.sortedBy { it.offset } }
        } else {
            kafkaRecords.take(maxRecords)
        }
    }

    /** Setter startposisjonene og pauser partisjoner uten poster i det første vinduet. */
    private fun seekInitialWindow() {
        for (partition in topicPartitions) {
            val startOffset = windowStartOffsets.getValue(partition)
            consumer.seek(partition, startOffset)
            if (startOffset < windowEndOffsets.getValue(partition)) {
                pendingPartitions.add(partition)
            }
        }
        consumer.pause(topicPartitions.filterNot { it in pendingPartitions })
    }

    /**
     * Leser ett vindu. Første vindu kan avsluttes når resultatet er fullt.
     * Eldre vinduer må leses ferdig for å beholde treffene nærmest slutten.
     */
    private fun readCurrentWindow(deadline: Long, stopAtRecordLimit: Boolean) {
        while (pendingPartitions.isNotEmpty()) {
            collectRecords(readMatchingBatch(deadline))
            if (stopAtRecordLimit && kafkaRecords.size >= maxRecords) {
                return
            }
            pauseCompletedPartitions(deadline)
        }
    }

    /**
     * Henter én batch med polling på høyst ett sekund, avgrenset av den felles tidsfristen.
     * Utelater poster utenfor gjeldende vindu og bruker forespørselens tekstfilter.
     *
     * @param deadline felles tidsfrist, målt med [System.nanoTime].
     */
    private fun readMatchingBatch(deadline: Long): List<KafkaRecord> {
        val consumerRecords = consumer.poll(minOf(remainingTimeout(deadline), Duration.ofSeconds(1)))
        // Vindusgrensen utelater både nyere poster og poster fra vinduer som allerede er lest.
        val records = consumerRecords
            .records(request.topicName)
            .filter { it.offset() < windowEndOffsets.getValue(TopicPartition(it.topic(), it.partition())) }
            .map { toKafkaRecordHeader(ConsumerRecordMapper.mapConsumerRecord(it)) }
        return filterRecords(request.filter, records)
    }

    /** Ved lesing fra slutten prioriteres høyeste offset innenfor hver partisjon, ikke på tvers. */
    private fun collectRecords(records: List<KafkaRecord>) {
        kafkaRecords.addAll(records)
        if (request.fromEnd) {
            val latestRecords = kafkaRecords
                .groupBy { it.partition }
                .values
                .flatMap { partitionRecords -> partitionRecords.sortedByDescending { it.offset } }
                .take(maxRecords)
            kafkaRecords.clear()
            kafkaRecords.addAll(latestRecords)
        }
    }

    /** Bruker consumerens posisjon til å oppdage vindusslutt; en tom poll er ikke tilstrekkelig. */
    private fun pauseCompletedPartitions(deadline: Long) {
        val completedPartitions = pendingPartitions.filter {
            val position = try {
                consumer.position(it, remainingTimeout(deadline))
            } catch (e: TimeoutException) {
                throw ResponseStatusException(HttpStatus.GATEWAY_TIMEOUT, "Timed out reading Kafka records", e)
            }
            position >= windowEndOffsets.getValue(it)
        }
        consumer.pause(completedPartitions)
        pendingPartitions.removeAll(completedPartitions.toSet())
    }

    /** Søker til et eldre, ikke-overlappende vindu og angir om det finnes mer å lese. */
    private fun seekPreviousWindow(): Boolean {
        for (partition in topicPartitions) {
            val currentStart = windowStartOffsets.getValue(partition)
            // Dobler søkeområdet uten å lese tidligere vinduer på nytt.
            val searchedOffsetSpan = snapshotEndOffsets.getValue(partition) - currentStart
            val nextStart = (currentStart - searchedOffsetSpan).coerceAtLeast(beginningOffsets.getValue(partition))
            if (nextStart < currentStart) {
                windowEndOffsets[partition] = currentStart
                windowStartOffsets[partition] = nextStart
                consumer.seek(partition, nextStart)
                pendingPartitions.add(partition)
            }
        }
        consumer.resume(pendingPartitions.toList())
        return pendingPartitions.isNotEmpty()
    }

    /** Beregner gjenværende tid mot den monotone klokken og avbryter med HTTP 504 når fristen er ute. */
    private fun remainingTimeout(deadline: Long): Duration {
        val remainingNanos = deadline - System.nanoTime()
        if (remainingNanos <= 0) {
            throw ResponseStatusException(HttpStatus.GATEWAY_TIMEOUT, "Timed out reading Kafka records")
        }
        return Duration.ofNanos(remainingNanos)
    }
}
