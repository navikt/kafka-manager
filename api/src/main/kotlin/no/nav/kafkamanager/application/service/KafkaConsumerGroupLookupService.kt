package no.nav.kafkamanager.application.service

import no.nav.kafkamanager.application.port.outbound.ConsumerGroupPort

class KafkaConsumerGroupLookupService(
    private val consumerGroupPort: ConsumerGroupPort,
) {
    fun getAivenGroupsByTopic(): Map<String, List<String>> = consumerGroupPort.getConsumerGroupsByTopic()
}
