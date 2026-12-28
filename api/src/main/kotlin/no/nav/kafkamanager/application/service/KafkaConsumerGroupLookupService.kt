package no.nav.kafkamanager.application.service

import no.nav.kafkamanager.application.ApplicationService
import no.nav.kafkamanager.application.port.outbound.ConsumerGroupPort

/**
 * Henter consumer-grupper per topic via outbound-porten.
 *
 * @param consumerGroupPort leverer oppslag av consumer-grupper fra Kafka.
 */
@ApplicationService
class KafkaConsumerGroupLookupService(
    private val consumerGroupPort: ConsumerGroupPort,
) {
    /**
     * Henter consumer-grupper gruppert per topic.
     *
     * @return map med topic-navn som nøkkel og sorterte gruppe-ID-er som verdi.
     */
    fun getAivenGroupsByTopic(): Map<String, List<String>> = consumerGroupPort.getConsumerGroupsByTopic()
}
