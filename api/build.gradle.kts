import org.gradle.api.tasks.bundling.Jar
import org.gradle.api.tasks.testing.Test
import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import org.springframework.boot.gradle.tasks.bundling.BootJar

plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.kotlin.spring)
    alias(libs.plugins.spring.boot)
    alias(libs.plugins.dependency.management)
}

val javaVersion = libs.versions.java.get().toInt()

group = "no.nav.kafkamanager"

kotlin {
    jvmToolchain(javaVersion)
    compilerOptions {
        jvmTarget = JvmTarget.fromTarget(javaVersion.toString())
        freeCompilerArgs.add("-Xjsr305=strict")
    }
}

dependencyManagement {
    dependencies {
        dependency("org.xerial.snappy:snappy-java:${libs.versions.snappy.java.get()}")
        dependency("at.yawk.lz4:lz4-java:${libs.versions.lz4.java.get()}")
        dependency("com.google.guava:guava:${libs.versions.guava.get()}")
        dependency("ch.qos.logback:logback-classic:${libs.versions.logback.get()}")
        dependency("ch.qos.logback:logback-core:${libs.versions.logback.get()}")
        dependency("com.google.re2j:re2j:${libs.versions.re2j.get()}")
    }
}

dependencies {
    // Spring Boot and Kotlin
    implementation("org.springframework.boot:spring-boot-starter-security-oauth2-client")
    implementation("org.springframework.boot:spring-boot-starter-actuator")
    implementation("org.springframework.boot:spring-boot-starter-cache")
    implementation("org.springframework.boot:spring-boot-starter-webmvc") {
        exclude(group = "org.springframework.boot", module = "spring-boot-starter-tomcat")
    }
    implementation("org.springframework.boot:spring-boot-starter-jetty")
    implementation("org.springframework.boot:spring-boot-starter-security")
    implementation("org.springframework.boot:spring-boot-starter-logging")
    implementation("io.micrometer:micrometer-registry-prometheus")
    implementation("tools.jackson.module:jackson-module-kotlin")
    implementation("com.github.ben-manes.caffeine:caffeine")

    // Kafka and Avro
    implementation(libs.kafka.clients)
    implementation(libs.avro)
    implementation(libs.confluent.avro.serializer)

    // Nav Common
    // Ekskluderer transitive avhengigheter til funksjonalitet appen ikke bruker.
    implementation(libs.nav.common.log) {
        exclude(group = "com.papertrailapp", module = "logback-syslog4j")
        exclude(group = "io.prometheus", module = "simpleclient_logback")
    }
    implementation(libs.nav.common.util)
    implementation(libs.nav.common.rest) {
        exclude(group = "com.squareup.okhttp3")
        exclude(group = "no.nav.common", module = "json")
        exclude(group = "com.papertrailapp", module = "logback-syslog4j")
        exclude(group = "io.prometheus", module = "simpleclient_logback")
    }

    // Tests
    testImplementation("org.springframework.boot:spring-boot-starter-test")
    testImplementation("org.springframework.boot:spring-boot-restclient-test")
    testImplementation("org.springframework.boot:spring-boot-resttestclient")
    testImplementation("org.springframework.boot:spring-boot-webmvc-test")
    testImplementation(libs.kotest.runner)
    testImplementation(libs.kotest.spring)
    testImplementation(libs.springmockk)
    testImplementation(libs.archunit)
}

tasks.named<Test>("test") {
    useJUnitPlatform {
        includeEngines("kotest")
    }
    systemProperty("kotest.listener.spring.ignore.warning", "true")
    jvmArgs("-Xshare:off", "-XX:+EnableDynamicAgentLoading")
}

// Spring Boot-apper kjøres via bootJar, ikke den vanlige jar-tasken.
tasks.named<Jar>("jar") {
    enabled = false
}

tasks.named<BootJar>("bootJar") {
    dependsOn(":web-app:assembleFrontend")
    from(project(":web-app").layout.projectDirectory.dir("dist")) {
        into("BOOT-INF/classes/static")
    }
    archiveFileName.set("kafka-manager.jar")
}
