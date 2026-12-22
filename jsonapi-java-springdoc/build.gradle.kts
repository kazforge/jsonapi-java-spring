plugins {
    id("jsonapi-java-spring-library")
    alias(libs.plugins.cyclonedx)
    id("jsonapi-java-spring-publish")
}

description = "OpenAPI 3.1 schemas for JSON:API endpoints in Spring MVC."

val springTestVersion = providers.gradleProperty("springTestVersion").orNull
val current = springTestVersion == "current"
val testBoot =
    when (springTestVersion) {
        // Match the starter's published default when no lane is selected.
        null -> libs.boot.default.bom

        "minimum" -> libs.boot.bom

        "current" -> libs.boot.current.bom

        else -> error("springTestVersion must be minimum or current")
    }
val testSpringdoc = if (current) libs.springdoc.current.webmvc else libs.springdoc.webmvc

dependencies {
    implementation(project(":jsonapi-java-spring-boot-starter"))
    implementation(platform(libs.boot.bom))
    implementation(libs.jackson.yaml)
    api(libs.springdoc.webmvc) {
        // Keep the starter's Boot and Jackson versions on the minimum lane.
        exclude(group = "org.springframework.boot")
        exclude(group = "com.fasterxml.jackson.core", module = "jackson-annotations")
        exclude(group = "tools.jackson.core", module = "jackson-databind")
        exclude(group = "tools.jackson.dataformat", module = "jackson-dataformat-yaml")
    }

    testImplementation(enforcedPlatform(testBoot))
    if (current) constraints { testImplementation(testSpringdoc) }
    testImplementation(libs.boot.test)
    testImplementation(libs.json.schema.validator)
    // Use the bundled OpenAPI schema offline.
    testRuntimeOnly(libs.openapi.parser) { isTransitive = false }
}

tasks.test {
    systemProperty("boot.expectedVersion", testBoot.get().versionConstraint.requiredVersion)
    systemProperty("springdoc.expectedVersion", testSpringdoc.get().versionConstraint.requiredVersion)
}

// This opt-in auto-configuration has no public Java types.
tasks.javadoc {
    (options as StandardJavadocDocletOptions).memberLevel = JavadocMemberLevel.PACKAGE
}
