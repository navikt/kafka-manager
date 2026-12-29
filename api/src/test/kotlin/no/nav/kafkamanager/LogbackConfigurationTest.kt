package no.nav.kafkamanager

import ch.qos.logback.classic.Level
import ch.qos.logback.classic.Logger
import ch.qos.logback.classic.LoggerContext
import ch.qos.logback.classic.joran.JoranConfigurator
import ch.qos.logback.classic.util.LogbackMDCAdapter
import ch.qos.logback.core.ConsoleAppender
import ch.qos.logback.core.status.Status
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.StringSpec
import io.kotest.datatest.withData
import io.kotest.matchers.booleans.shouldBeFalse
import io.kotest.matchers.booleans.shouldBeTrue
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import java.io.ByteArrayOutputStream
import java.nio.charset.StandardCharsets.UTF_8
import java.nio.file.Path
import no.nav.common.log.MaskingAppender
import tools.jackson.databind.json.JsonMapper

class LogbackConfigurationTest : StringSpec({
    withData(
        mapOf(
            "Maskerer ett fødselsnummer i JSON-logg" to ("01419012345" to "***********"),
            "Maskerer fødselsnummer i fritekst" to
                ("Foedselsnummer: 01419012345 mottatt" to "Foedselsnummer: *********** mottatt"),
            "Maskerer fødselsnummer i en JSON-melding" to ("""{"fnr":"01419012345"}""" to """{"fnr":"***********"}"""),
            "Maskerer flere fødselsnumre i samme melding" to ("01419012345,02429054321" to "***********,***********"),
        ),
    ) { [message, expected] ->
        val output = captureLog { it.info(message) }

        JsonMapper.builder().build().readTree(output)["message"].stringValue() shouldBe expected
        output.contains("01419012345").shouldBeFalse()
        output.contains("02429054321").shouldBeFalse()
    }

    "Maskerer 11 sifre i loggargumenter" {
        val output = captureLog { it.info("Foedselsnummer: {} og {}", "01419012345", "02429054321") }

        JsonMapper.builder().build().readTree(output)["message"].stringValue() shouldBe "Foedselsnummer: *********** og ***********"
        output.contains("01419012345").shouldBeFalse()
        output.contains("02429054321").shouldBeFalse()
    }

    "Maskerer 11 sifre i MDC" {
        val output = captureLog {
            it.loggerContext.mdcAdapter.put("fnr", "01419012345")
            it.info("Melding med MDC")
        }

        val json = JsonMapper.builder().build().readTree(output)
        json["message"].stringValue() shouldBe "Melding med MDC"
        json["fnr"].stringValue() shouldBe "***********"
        output.contains("01419012345").shouldBeFalse()
    }

    "Maskerer 11 sifre i exception og underliggende aarsak" {
        val output = captureLog {
            it.error(
                "Kunne ikke behandle melding",
                IllegalStateException("Feil for 01419012345", IllegalArgumentException("Ugyldig 02429054321")),
            )
        }

        val json = JsonMapper.builder().build().readTree(output)
        json["message"].stringValue() shouldBe "Kunne ikke behandle melding"
        val stackTrace = json["stack_trace"].stringValue()
        stackTrace.contains("IllegalStateException: Feil for ***********").shouldBeTrue()
        stackTrace.contains("IllegalArgumentException: Ugyldig ***********").shouldBeTrue()
        output.contains("01419012345").shouldBeFalse()
        output.contains("02429054321").shouldBeFalse()
    }

    withData(
        nameFn = { "Beholder tall med ${it.length} sifre" },
        "0141901234",
        "014190123456",
    ) { number ->
        val output = captureLog { it.info("Tall: {}", number) }

        JsonMapper.builder().build().readTree(output)["message"].stringValue() shouldBe "Tall: $number"
    }

    "Laster lokal loggkonfigurasjon uten advarsler og beholder maskering" {
        // Arrange
        val context = LoggerContext()
        val configurator = JoranConfigurator().apply { setContext(context) }

        try {
            // Act
            configurator.doConfigure(Path.of("src/main/resources/logback.xml").toFile())

            // Assert
            val problems = context.statusManager.copyOfStatusList.filter { it.level >= Status.WARN }
            withClue(problems.joinToString("\n") { it.toString() }) { problems.shouldBeEmpty() }
            val root = context.getLogger(Logger.ROOT_LOGGER_NAME)
            val maskedAppender = root.getAppender("stdout_json_masked")
            maskedAppender.shouldBeInstanceOf<MaskingAppender>()
            maskedAppender.isStarted.shouldBeTrue()
            context.getLogger("no.nav.common.rest.filter.LogRequestFilter").effectiveLevel shouldBe Level.DEBUG
        } finally {
            context.stop()
        }
    }
})

private fun captureLog(log: (Logger) -> Unit): String {
    val output = ByteArrayOutputStream()
    val context = LoggerContext().apply { mdcAdapter = LogbackMDCAdapter() }
    try {
        JoranConfigurator().apply { setContext(context) }
            .doConfigure(Path.of("src/main/resources/logback.xml").toFile())
        val root = context.getLogger(Logger.ROOT_LOGGER_NAME)
        root.level = Level.INFO
        val maskingAppender = root.getAppender("stdout_json_masked").shouldBeInstanceOf<MaskingAppender>()
        val consoleAppender = maskingAppender.getAppender("consoleAppender").shouldBeInstanceOf<ConsoleAppender<*>>()
        consoleAppender.outputStream = output

        log(root)
    } finally {
        // MaskingAppender er asynkron; stopp venter til loggen er skrevet.
        context.stop()
    }
    return output.toString(UTF_8)
}
