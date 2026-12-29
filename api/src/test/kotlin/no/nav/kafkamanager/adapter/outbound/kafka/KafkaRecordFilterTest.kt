package no.nav.kafkamanager.adapter.outbound.kafka

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.booleans.shouldBeTrue
import io.kotest.matchers.shouldBe
import no.nav.kafkamanager.application.policy.filterRecords
import no.nav.kafkamanager.application.query.RecordFilter
import no.nav.kafkamanager.domain.KafkaRecord

class KafkaRecordFilterTest :
    FunSpec({
        context("Filtrering av poster") {
            test("Et null-filter lar alle poster passere uendret") {
                // Arrange
                val records = sampleRecords

                // Act
                val filtered = filterRecords(
                    filter = null,
                    records = records,
                )

                // Assert
                filtered shouldBe records
            }

            test("Blank filtertekst lar alle poster passere uendret") {
                // Arrange
                val records = sampleRecords

                // Act
                val filtered = filterRecords(
                    filter = RecordFilter("  "),
                    records = records,
                )

                // Assert
                filtered shouldBe records
            }

            test("Manglende filter lar alle poster passere uendret") {
                // Arrange
                val records = sampleRecords

                // Act
                val filtered = filterRecords(
                    filter = null,
                    records = records,
                )

                // Assert
                filtered shouldBe records
            }

            test("Matcher filtertekst i nøkkel uten å skille mellom store bokstaver og mellomrom") {
                // Arrange
                val records = sampleRecords

                // Act
                val filtered = filterRecords(
                    filter = RecordFilter("KeY 123"),
                    records = records,
                )

                // Assert
                filtered.map { it.key } shouldBe listOf("key123", "key1234")
            }

            test("Matcher filtertekst i verdi uten treff i nøkkelen") {
                // Arrange
                val records = sampleRecords

                // Act
                val filtered = filterRecords(
                    filter = RecordFilter("needle"),
                    records = records,
                )

                // Assert
                filtered.map { it.value } shouldBe listOf("value needle")
            }

            test("Null nøkkel og verdi matcher ikke en ikke-blank filtertekst") {
                // Arrange
                val records = listOf(sampleRecords[1])

                // Act
                val filtered = filterRecords(
                    filter = RecordFilter("needle"),
                    records = records,
                )

                // Assert
                filtered.isEmpty().shouldBeTrue()
            }
        }
    })

private val sampleRecords = listOf(
    KafkaRecord(
        partition = 0,
        key = "",
        value = "",
        headers = emptyList(),
        timestamp = 123,
        offset = 123,
    ),
    KafkaRecord(
        partition = 0,
        key = null,
        value = null,
        headers = emptyList(),
        timestamp = 123,
        offset = 124,
    ),
    KafkaRecord(
        partition = 0,
        key = "key123",
        value = "value123",
        headers = emptyList(),
        timestamp = 123,
        offset = 125,
    ),
    KafkaRecord(
        partition = 0,
        key = "key1234",
        value = "value needle",
        headers = emptyList(),
        timestamp = 123,
        offset = 126,
    ),
    KafkaRecord(
        partition = 0,
        key = "key9876",
        value = "value9876",
        headers = emptyList(),
        timestamp = 123,
        offset = 127,
    ),
)
