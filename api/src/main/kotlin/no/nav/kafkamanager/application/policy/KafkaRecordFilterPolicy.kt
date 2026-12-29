package no.nav.kafkamanager.application.policy

import no.nav.kafkamanager.application.query.RecordFilter
import no.nav.kafkamanager.domain.KafkaRecord
import java.util.Locale

fun filterRecords(
    filter: RecordFilter?,
    records: List<KafkaRecord>,
): List<KafkaRecord> {
    if (filter == null || filter.text.isBlank()) {
        return records
    }

    val filterText = insensitiveText(filter.text)
    return records.filter { (val key, val value) ->
        val keyMatches = key != null && insensitiveText(key).contains(filterText)
        val valueMatches = value != null && insensitiveText(value).contains(filterText)
        keyMatches || valueMatches
    }
}

private fun insensitiveText(text: String): String = text
    .lowercase(Locale.getDefault())
    .replace(
        oldValue = " ",
        newValue = "",
    )
    .replace(
        oldValue = "\n",
        newValue = "",
    )
