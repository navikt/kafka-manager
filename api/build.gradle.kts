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

val javaVersion = 25
val commonVersion = "4.2026.12.28_11.23-2a14232eb63c"

group = "no.nav.kafkamanager"
version = "4.1.2"

kotlin {
    jvmToolchain(javaVersion)
    compilerOptions {
        jvmTarget = JvmTarget.fromTarget(javaVersion.toString())
        freeCompilerArgs.add("-Xjsr305=strict")
    }
}

dependencyManagement {
    dependencies {
        dependency("org.apache.commons:commons-compress:1.28.0")
        dependency("org.xerial.snappy:snappy-java:1.1.10.13")
        dependency("at.yawk.lz4:lz4-java:1.16.0")
        dependency("com.google.guava:guava:33.8.0-jre")
        dependency("ch.qos.logback:logback-classic:1.6.10")
        dependency("ch.qos.logback:logback-core:1.6.10")
        dependency("com.google.re2j:re2j:1.8")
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
    implementation("org.apache.avro:avro:1.12.2")
    implementation("io.confluent:kafka-avro-serializer:8.4.0")

    // Nav Common
    // Ekskluderer transitive avhengigheter til funksjonalitet appen ikke bruker.
    implementation("no.nav.common:log:$commonVersion") {
        exclude(group = "com.papertrailapp", module = "logback-syslog4j")
        exclude(group = "io.prometheus", module = "simpleclient_logback")
    }
    implementation("no.nav.common:kafka:$commonVersion") {
        exclude(group = "no.nav.common", module = "job")
        exclude(group = "no.nav.common", module = "json")
        exclude(group = "net.javacrumbs.shedlock", module = "shedlock-core")
        exclude(group = "com.github.erosb", module = "everit-json-schema")
        exclude(group = "org.json", module = "json")
    }
    implementation("no.nav.common:util:$commonVersion")
    implementation("no.nav.common:rest:$commonVersion") {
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
    testImplementation("com.ninja-squad:springmockk:5.0.1")
    testImplementation(libs.archunit)
}

tasks.named<Test>("test") {
    useJUnitPlatform()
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
