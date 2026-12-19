plugins {
    id("jsonapi-java-spring-library")
}

description = "Experimental JSON:API OpenAPI 3.1 projection for Springdoc MVC"

val testCurrentSpring = providers.gradleProperty("springTestVersion").getOrElse("minimum") == "current"
val testBoot = if (testCurrentSpring) libs.boot.current.bom else libs.boot.bom
val testSpringdoc = if (testCurrentSpring) libs.springdoc.current.webmvc else libs.springdoc.webmvc

dependencies {
    compileOnly(enforcedPlatform(libs.boot.bom))
    implementation(project(":jsonapi-java-spring-boot-starter"))
    api(libs.springdoc.webmvc) {
        // Let the starter supply Boot and Jackson. Springdoc and Swagger otherwise
        // upgrade the minimum runtime to Boot 4.2 and Jackson 3.2.
        exclude(group = "org.springframework.boot")
        exclude(group = "com.fasterxml.jackson.core", module = "jackson-annotations")
        exclude(group = "tools.jackson.core", module = "jackson-databind")
        exclude(group = "tools.jackson.dataformat", module = "jackson-dataformat-yaml")
    }
    implementation(libs.jackson.yaml)
    testImplementation(enforcedPlatform(testBoot))
    constraints { testImplementation(testSpringdoc) }
    testImplementation(libs.boot.test)
    testImplementation(libs.spring.test)
    testImplementation(libs.json.schema.validator)
    // Only the bundled OpenAPI 3.1 document schema is needed for offline validation.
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
