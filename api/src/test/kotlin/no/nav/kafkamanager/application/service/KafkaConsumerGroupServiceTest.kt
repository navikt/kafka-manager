package no.nav.kafkamanager.application.service

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeSameInstanceAs
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import no.nav.kafkamanager.adapter.outbound.kafka.KafkaClientFactory
import no.nav.kafkamanager.adapter.outbound.kafka.KafkaConsumerGroupAdapter
import no.nav.kafkamanager.application.error.KafkaAdminOperationNotSupportedException
import no.nav.kafkamanager.application.error.NegativeConsumerOffsetException
import no.nav.kafkamanager.application.error.TopicConfigurationNotFoundException
import no.nav.kafkamanager.application.policy.KafkaTopicConfiguration
import no.nav.kafkamanager.application.port.outbound.ConsumerGroupPort
import no.nav.kafkamanager.domain.ConsumerOffset
import no.nav.kafkamanager.domain.DeserializerType
import no.nav.kafkamanager.domain.TopicConfig
import no.nav.kafkamanager.domain.TopicLocation
import org.apache.kafka.clients.admin.AdminClient
import org.apache.kafka.clients.admin.GroupListing
import org.apache.kafka.clients.admin.ListConsumerGroupOffsetsResult
import org.apache.kafka.clients.admin.ListConsumerGroupOffsetsSpec
import org.apache.kafka.clients.admin.ListGroupsResult
import org.apache.kafka.clients.consumer.KafkaConsumer
import org.apache.kafka.clients.consumer.OffsetAndMetadata
import org.apache.kafka.common.KafkaFuture
import org.apache.kafka.common.PartitionInfo
import org.apache.kafka.common.TopicPartition
import org.springframework.boot.test.context.TestConfiguration
import org.springframework.cache.annotation.EnableCaching
import org.springframework.cache.concurrent.ConcurrentMapCacheManager
import org.springframework.context.annotation.AnnotationConfigApplicationContext

/** Tester oppslag og endring av consumer-grupper og deres committed offsets. */
class KafkaConsumerGroupServiceTest :
    FunSpec({
        context("Oppslag av consumer-grupper") {
            test("Filtrerer på Kafka-topicet og sorterer treffene") {
                // Arrange
                val admin = adminWithGroups("zeta", "other", "alpha", "empty")
                val factory = factoryFor(admin)
                val offsetsByGroup = mapOf(
                    "zeta" to mapOf(TopicPartition("events", 0) to OffsetAndMetadata(4)),
                    "other" to mapOf(TopicPartition("another-topic", 0) to OffsetAndMetadata(2)),
                    "alpha" to mapOf(TopicPartition("events", 1) to OffsetAndMetadata(8)),
                    "empty" to emptyMap(),
                )
                every { admin.listConsumerGroupOffsets(any<Map<String, ListConsumerGroupOffsetsSpec>>()) } returns
                    offsetsResult(offsetsByGroup)
                val service = service(factory)

                // Act
                val groups = service.getConsumerGroups("events")

                // Assert
                groups shouldBe listOf("alpha", "zeta")
                verify { factory.createAivenAdminClient() }
                verify(exactly = 1) {
                    admin.listConsumerGroupOffsets(
                        match<Map<String, ListConsumerGroupOffsetsSpec>> { it.keys == offsetsByGroup.keys },
                    )
                }
                verify(exactly = 0) { admin.listConsumerGroupOffsets(any<String>()) }
                verify { admin.close() }
            }

            test("Hopper over offset-oppslag når ingen consumer-grupper finnes") {
                // Arrange
                val admin = adminWithGroups()
                val service = service(factoryFor(admin))

                // Act
                val groups = service.getConsumerGroups("events")

                // Assert
                groups shouldBe emptyList()
                verify(exactly = 0) { admin.listConsumerGroupOffsets(any<Map<String, ListConsumerGroupOffsetsSpec>>()) }
                verify { admin.close() }
            }

            test("Avviser ukjente Kafka-topics før administrasjonsklienten opprettes") {
                // Arrange
                val factory = mockk<KafkaClientFactory>()
                val service = service(factory)

                // Act
                val exception = shouldThrow<TopicConfigurationNotFoundException> {
                    service.getConsumerGroups("unknown-topic")
                }

                // Assert
                exception.message shouldBe "Could not find config for topic"
                verify(exactly = 0) { factory.createAivenAdminClient() }
            }

            test("Avviser Kafka-topics uten administrasjonsstøtte") {
                // Arrange
                val factory = mockk<KafkaClientFactory>()
                val service = service(factory)

                // Act
                val exception = shouldThrow<KafkaAdminOperationNotSupportedException> {
                    service.getConsumerGroups("on-prem-topic")
                }

                // Assert
                exception.message shouldBe "Kafka admin operations are not supported for this topic"
            }
        }

        context("Cache for consumer-grupper") {
            test("Deler ett gruppeoppslag på tvers av topics") {
                // Arrange
                val admin = adminWithGroups("group-a")
                val factory = factoryFor(admin)
                val offsets = mapOf(
                    TopicPartition("events", 0) to OffsetAndMetadata(4),
                    TopicPartition("another-topic", 0) to OffsetAndMetadata(8),
                )
                every { admin.listConsumerGroupOffsets(any<Map<String, ListConsumerGroupOffsetsSpec>>()) } returns
                    offsetsResult(mapOf("group-a" to offsets))

                cachingContext(factory).use {
                    val service = it.getBean(KafkaConsumerGroupService::class.java)
                    // Act
                    val groups = service.getConsumerGroups("events")
                    val cachedGroups = service.getConsumerGroups("events")
                    val groupsForAnotherTopic = service.getConsumerGroups("another-topic")

                    // Assert
                    groups shouldBe listOf("group-a")
                    cachedGroups shouldBe groups
                    groupsForAnotherTopic shouldBe listOf("group-a")
                    verify(exactly = 1) { factory.createAivenAdminClient() }
                    verify(exactly = 1) { admin.listGroups() }
                    verify(exactly = 1) { admin.listConsumerGroupOffsets(any<Map<String, ListConsumerGroupOffsetsSpec>>()) }
                    verify(exactly = 1) { admin.close() }
                    shouldThrow<TopicConfigurationNotFoundException> {
                        service.getConsumerGroups("unknown-topic")
                    }
                    shouldThrow<KafkaAdminOperationNotSupportedException> {
                        service.getConsumerGroups("on-prem-topic")
                    }
                    verify(exactly = 1) { factory.createAivenAdminClient() }
                }
            }

            test("Cacher ikke resultatet hvis oppslag av committed offsets feiler") {
                // Arrange
                val admin = adminWithGroups("group-a")
                val factory = factoryFor(admin)

                val failedOffsetsResult = mockk<ListConsumerGroupOffsetsResult>()
                every { failedOffsetsResult.partitionsToOffsetAndMetadata("group-a") } returns mockk {
                    every { get() } throws IllegalStateException("synthetic lookup failure")
                }
                val successfulOffsetsResult = offsetsResult(
                    mapOf("group-a" to mapOf(TopicPartition("events", 0) to OffsetAndMetadata(4))),
                )
                every { admin.listConsumerGroupOffsets(any<Map<String, ListConsumerGroupOffsetsSpec>>()) } returnsMany
                    listOf(failedOffsetsResult, successfulOffsetsResult)

                cachingContext(factory).use {
                    val service = it.getBean(KafkaConsumerGroupService::class.java)
                    // Act
                    val exception = shouldThrow<IllegalStateException> {
                        service.getConsumerGroups("events")
                    }
                    val groups = service.getConsumerGroups("events")

                    // Assert
                    exception.message shouldBe "synthetic lookup failure"
                    groups shouldBe listOf("group-a")
                    verify(exactly = 2) { factory.createAivenAdminClient() }
                    verify(exactly = 2) { admin.listGroups() }
                    verify(exactly = 2) { admin.listConsumerGroupOffsets(any<Map<String, ListConsumerGroupOffsetsSpec>>()) }
                    verify(exactly = 2) { admin.close() }
                }
            }
        }

        context("Oppslag av consumer-offsetter") {
            test("Returnerer committed offsets bare for partisjoner med lagret offset") {
                // Arrange
                val consumer = mockk<KafkaConsumer<Any?, Any?>>(relaxed = true)
                every { consumer.partitionsFor("events") } returns listOf(
                    PartitionInfo("events", 0, null, emptyArray(), emptyArray()),
                    PartitionInfo("events", 1, null, emptyArray(), emptyArray()),
                )
                val existingPartition = TopicPartition("events", 0)
                val missingPartition = TopicPartition("events", 1)
                val committed = mutableMapOf(
                    existingPartition to OffsetAndMetadata(17),
                    missingPartition to null,
                )
                every { consumer.committed(setOf(existingPartition, missingPartition)) } returns committed
                val service = service(factoryFor(consumer, groupId = "group-a", topicName = "events"))

                // Act
                val offsets = service.getConsumerOffsets(
                    groupId = "group-a",
                    topicName = "events",
                )

                // Assert
                offsets shouldBe listOf(
                    ConsumerOffset(
                        partition = 0,
                        offset = 17,
                    ),
                )
                verify { consumer.close() }
            }
        }

        context("Oppdatering av consumer-offsetter") {
            test("Tildeler partisjonen søker til offsetten og committer endringen") {
                // Arrange
                val consumer = mockk<KafkaConsumer<Any?, Any?>>(relaxed = true)
                val partition = TopicPartition("events", 3)
                val service = service(factoryFor(consumer, groupId = "group-a", topicName = "events"))

                // Act
                service.setConsumerOffset(
                    groupId = "group-a",
                    topicName = "events",
                    partition = 3,
                    offset = 29,
                )

                // Assert
                verify { consumer.assign(listOf(partition)) }
                verify { consumer.seek(partition, 29) }
                verify { consumer.commitSync() }
                verify { consumer.close() }
            }

            test("Avviser negativ offset før porten kalles") {
                // Arrange
                val consumerGroupPort = mockk<ConsumerGroupPort>()
                val service = service(consumerGroupPort)

                // Act
                shouldThrow<NegativeConsumerOffsetException> {
                    service.setConsumerOffset(
                        groupId = "group-a",
                        topicName = "events",
                        partition = 3,
                        offset = -1,
                    )
                }

                // Assert
                verify(exactly = 0) {
                    consumerGroupPort.setConsumerOffset(
                        groupId = any(),
                        topicName = any(),
                        partition = any(),
                        offset = any(),
                    )
                }
            }

            test("Godtar 0 som offset") {
                // Arrange
                val consumerGroupPort = mockk<ConsumerGroupPort>(relaxed = true)
                val service = service(consumerGroupPort)

                // Act
                service.setConsumerOffset(
                    groupId = "group-a",
                    topicName = "events",
                    partition = 3,
                    offset = 0,
                )

                // Assert
                verify(exactly = 1) {
                    consumerGroupPort.setConsumerOffset(
                        groupId = "group-a",
                        topicName = "events",
                        partition = 3,
                        offset = 0,
                    )
                }
            }
        }

        context("Kontrakter for porten") {
            test("Propagerer oppslagsfeil fra consumer-group-porten uendret") {
                // Arrange
                val consumerGroupPort = mockk<ConsumerGroupPort>()
                val service = service(consumerGroupPort)
                val failure = IllegalStateException("synthetic consumer offset failure")
                every {
                    consumerGroupPort.getConsumerOffsets(
                        groupId = "group-a",
                        topicName = "events",
                    )
                } throws failure

                // Act
                val exception = shouldThrow<IllegalStateException> {
                    service.getConsumerOffsets(
                        groupId = "group-a",
                        topicName = "events",
                    )
                }

                // Assert
                exception shouldBeSameInstanceAs failure
            }

            test("Propagerer oppdateringsfeil fra consumer-group-porten uendret") {
                // Arrange
                val consumerGroupPort = mockk<ConsumerGroupPort>()
                val service = service(consumerGroupPort)
                val failure = IllegalStateException("synthetic set offset failure")
                every {
                    consumerGroupPort.setConsumerOffset(
                        groupId = "group-a",
                        topicName = "events",
                        partition = 3,
                        offset = 29,
                    )
                } throws failure

                // Act
                val exception = shouldThrow<IllegalStateException> {
                    service.setConsumerOffset(
                        groupId = "group-a",
                        topicName = "events",
                        partition = 3,
                        offset = 29,
                    )
                }

                // Assert
                exception shouldBeSameInstanceAs failure
            }
        }
    }) {
    @TestConfiguration(proxyBeanMethods = false)
    @EnableCaching(proxyTargetClass = true)
    class TestCachingConfiguration

    private companion object {
        fun adminWithGroups(vararg groupIds: String): AdminClient = mockk<AdminClient>(relaxed = true) {
            val listings = groupIds.map { id ->
                mockk<GroupListing> { every { groupId() } returns id }
            }
            val result = mockk<ListGroupsResult> {
                every { all() } returns KafkaFuture.completedFuture(listings)
            }
            every { listGroups() } returns result
        }

        fun offsetsResult(offsetsByGroup: Map<String, Map<TopicPartition, OffsetAndMetadata>>): ListConsumerGroupOffsetsResult =
            mockk<ListConsumerGroupOffsetsResult> {
                for ([groupId, offsets] in offsetsByGroup) {
                    every { partitionsToOffsetAndMetadata(groupId) } returns KafkaFuture.completedFuture(offsets)
                }
            }

        fun factoryFor(admin: AdminClient): KafkaClientFactory = mockk<KafkaClientFactory> {
            every { createAivenAdminClient() } returns admin
        }

        fun factoryFor(
            consumer: KafkaConsumer<Any?, Any?>,
            groupId: String,
            topicName: String,
        ): KafkaClientFactory = mockk<KafkaClientFactory> {
            every { createKafkaConsumerForTopic(consumerGroupId = groupId, topicName = topicName) } returns consumer
        }

        fun cachingContext(factory: KafkaClientFactory): AnnotationConfigApplicationContext = AnnotationConfigApplicationContext().apply {
            register(TestCachingConfiguration::class.java)
            beanFactory.registerSingleton("cacheManager", ConcurrentMapCacheManager("consumer-groups"))
            beanFactory.registerSingleton("kafkaClientFactory", factory)
            beanFactory.registerSingleton("kafkaTopicConfiguration", KafkaTopicConfiguration(configuredTopics))
            register(KafkaConsumerGroupAdapter::class.java, KafkaConsumerGroupService::class.java)
            refresh()
        }

        fun service(factory: KafkaClientFactory): KafkaConsumerGroupService = service(KafkaConsumerGroupAdapter(factory))

        fun service(consumerGroupPort: ConsumerGroupPort): KafkaConsumerGroupService = KafkaConsumerGroupService(
            kafkaTopicConfiguration = KafkaTopicConfiguration(configuredTopics),
            consumerGroupPort = consumerGroupPort,
        )

        val configuredTopics = listOf(
            topicConfig(
                name = "events",
                location = TopicLocation.AIVEN,
            ),
            topicConfig(
                name = "another-topic",
                location = TopicLocation.AIVEN,
            ),
            topicConfig(
                name = "on-prem-topic",
                location = TopicLocation.ON_PREM,
            ),
        )

        fun topicConfig(
            name: String,
            location: TopicLocation,
        ) = TopicConfig(
            name = name,
            location = location,
            keyDeserializerType = DeserializerType.STRING,
            valueDeserializerType = DeserializerType.STRING,
            isolationLevel = null,
        )
    }
}
