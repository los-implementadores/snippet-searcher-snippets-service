plugins {
    java
    checkstyle
    pmd
    jacoco
    id("org.springframework.boot") version "4.1.3"
    id("io.spring.dependency-management") version "1.1.7"
    id("com.diffplug.spotless") version "7.2.1"
}

group = "org.snippetsearcher"
version = "0.0.1-SNAPSHOT"

java {
    toolchain {
        languageVersion.set(JavaLanguageVersion.of(21))
    }
}

repositories {
    mavenCentral()
}

val newRelicVersion = "9.5.0"

// New Relic agent: resolved by Gradle but kept off the classpath. The Dockerfile attaches it with
// -javaagent (see copyNewRelic).
val newRelic: Configuration by configurations.creating {
    isCanBeConsumed = false
    isCanBeResolved = true
    isTransitive = false
}

dependencies {
    implementation("org.springframework.boot:spring-boot-starter-webmvc")
    // WS /snippets/{id}/run and the client to the language service (US 10, execution/)
    implementation("org.springframework.boot:spring-boot-starter-websocket")
    implementation("org.springframework.boot:spring-boot-starter-restclient")
    implementation("org.springframework.boot:spring-boot-starter-validation")
    implementation("org.springframework.boot:spring-boot-starter-data-jpa")
    implementation("org.springframework.boot:spring-boot-starter-security")
    implementation("org.springframework.boot:spring-boot-starter-security-oauth2-resource-server")
    implementation("org.springframework.boot:spring-boot-starter-actuator")
    implementation("org.springframework.boot:spring-boot-starter-data-redis")
    implementation("org.springframework.boot:spring-boot-starter-flyway")
    implementation("org.flywaydb:flyway-database-postgresql")
    runtimeOnly("org.postgresql:postgresql")

    // Distributed tracing across Redis Streams (issue #9). Without the agent every call is a no-op.
    implementation("com.newrelic.agent.java:newrelic-api:$newRelicVersion")

    testImplementation("org.springframework.boot:spring-boot-starter-test")
    testImplementation("org.springframework.boot:spring-boot-starter-webmvc-test")
    testImplementation("org.springframework.boot:spring-boot-starter-restclient-test")
    testImplementation("org.springframework.boot:spring-boot-starter-security-test")
    testImplementation("org.springframework.boot:spring-boot-testcontainers")
    testImplementation("org.testcontainers:testcontainers-junit-jupiter")
    testImplementation("org.testcontainers:testcontainers-postgresql")
    testImplementation("org.awaitility:awaitility")
    testRuntimeOnly("com.h2database:h2")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")

    newRelic("com.newrelic.agent.java:newrelic-agent:$newRelicVersion")
}

checkstyle {
    toolVersion = "10.17.0"
    configFile = rootProject.file("config/checkstyle/checkstyle.xml")
}

pmd {
    toolVersion = "7.3.0"
    isConsoleOutput = true
    ruleSetFiles = files("${rootProject.projectDir}/config/pmd/pmd-rules.xml")
    ruleSets = listOf()
}

spotless {
    java {
        googleJavaFormat("1.22.0")
        removeUnusedImports()
        trimTrailingWhitespace()
        endWithNewline()
    }
}

tasks.withType<Test> {
    useJUnitPlatform()
    finalizedBy(tasks.jacocoTestReport)
}

// Classes with no logic of their own, left out of the coverage report and the minimum: the Spring
// Boot entry point, the @ConfigurationProperties records (*Properties: the values come from the
// YAML) and SchedulingConfig (only annotations). Same rule as printscript-service.
val coverageExclusions =
    listOf(
        "org/snippetsearcher/snippets/SnippetsApplication.class",
        "**/*Properties.class",
        "**/SchedulingConfig.class",
    )

fun coveredClasses() = sourceSets.main.get().output.asFileTree.matching { exclude(coverageExclusions) }

tasks.jacocoTestReport {
    classDirectories.setFrom(coveredClasses())
    reports {
        xml.required.set(true)
        html.required.set(true)
    }
}

// Fails the build if coverage drops below the minimum, and says how much it got and how much was
// required. The minimum goes up, never down.
tasks.jacocoTestCoverageVerification {
    classDirectories.setFrom(coveredClasses())
    violationRules {
        rule {
            limit {
                counter = "LINE"
                minimum = "0.85".toBigDecimal()
            }
            limit {
                counter = "BRANCH"
                minimum = "0.75".toBigDecimal()
            }
        }
    }
}

tasks.check {
    dependsOn(tasks.jacocoTestCoverageVerification)
}

// Fixed name so the Dockerfile and the CI don't depend on the project name or version.
tasks.bootJar {
    archiveFileName.set("app.jar")
}

// Puts the agent and its config side by side in build/newrelic: the agent reads newrelic.yml from
// the directory of newrelic.jar.
val copyNewRelic by tasks.registering(Sync::class) {
    description = "Copies the New Relic agent and its config to build/newrelic."
    group = "build"
    from(newRelic) {
        rename { "newrelic.jar" }
    }
    from("newrelic") {
        include("newrelic.yml")
    }
    into(layout.buildDirectory.dir("newrelic"))
}

tasks.register<Copy>("installGitHooks") {
    description = "Installs git hooks from hooks/ into .git/hooks/"
    group = "setup"
    from("hooks")
    into(".git/hooks")
    filePermissions {
        unix("rwxr-xr-x")
    }
}
