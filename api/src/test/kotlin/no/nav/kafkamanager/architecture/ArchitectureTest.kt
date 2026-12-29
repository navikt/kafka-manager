package no.nav.kafkamanager.architecture

import com.tngtech.archunit.core.domain.JavaClasses
import com.tngtech.archunit.core.importer.ClassFileImporter
import com.tngtech.archunit.core.importer.ImportOption
import com.tngtech.archunit.lang.syntax.ArchRuleDefinition.classes
import com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses
import io.kotest.core.spec.style.StringSpec

/** Håndhever avhengighetsretningen i ports-and-adapters-arkitekturen. */
class ArchitectureTest :
    StringSpec({
        "Domenet avhenger bare av seg selv og språkbiblioteker" {
            // Arrange
            val rule = classes()
                .that()
                .resideInAPackage(DOMAIN)
                .should()
                .onlyDependOnClassesThat()
                .resideInAnyPackage(DOMAIN, *LANGUAGE_PACKAGES)

            // Act & Assert
            rule.check(productionClasses)
        }

        "Applikasjonslaget avhenger bare av domenet, seg selv, språkbiblioteker og Spring-stereotyper" {
            // Arrange
            val rule = classes()
                .that()
                .resideInAPackage(APPLICATION)
                .should()
                .onlyDependOnClassesThat()
                .resideInAnyPackage(APPLICATION, DOMAIN, SPRING_STEREOTYPES, *LANGUAGE_PACKAGES)

            // Act & Assert
            rule.check(productionClasses)
        }

        "Inbound-adaptere bruker verken outbound-adaptere eller outbound-porter" {
            // Arrange
            val rule = noClasses()
                .that()
                .resideInAPackage(INBOUND_ADAPTERS)
                .should()
                .dependOnClassesThat()
                .resideInAnyPackage(OUTBOUND_ADAPTERS, OUTBOUND_PORTS)

            // Act & Assert
            rule.check(productionClasses)
        }

        "Outbound-adaptere bruker verken inbound-adaptere eller applikasjonstjenester" {
            // Arrange
            val rule = noClasses()
                .that()
                .resideInAPackage(OUTBOUND_ADAPTERS)
                .should()
                .dependOnClassesThat()
                .resideInAnyPackage(INBOUND_ADAPTERS, APPLICATION_SERVICES)

            // Act & Assert
            rule.check(productionClasses)
        }
    }) {
    private companion object {
        const val BASE = "no.nav.kafkamanager"
        const val DOMAIN = "$BASE.domain.."
        const val APPLICATION = "$BASE.application.."
        const val APPLICATION_SERVICES = "$BASE.application.service.."
        const val OUTBOUND_PORTS = "$BASE.application.port.outbound.."
        const val INBOUND_ADAPTERS = "$BASE.adapter.inbound.."
        const val OUTBOUND_ADAPTERS = "$BASE.adapter.outbound.."

        // Tillater @Service, men ikke resten av Spring.
        const val SPRING_STEREOTYPES = "org.springframework.stereotype.."

        // Kotlin-kompilatoren legger inn nullability-annotasjoner fra org.jetbrains.annotations.
        val LANGUAGE_PACKAGES = arrayOf("java..", "kotlin..", "org.jetbrains.annotations..")

        val productionClasses: JavaClasses = ClassFileImporter()
            .withImportOption(ImportOption.DoNotIncludeTests())
            .importPackages(BASE)
    }
}
