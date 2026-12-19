plugins {
    id("jsonapi-java-spring-library")
}

description = "Experimental JSON:API OpenAPI 3.1 projection for Springdoc MVC"

val testCurrentSpring = providers.gradleProperty("springTestVersion").getOrElse("minimum") == "current"

dependencies {
    compileOnly(enforcedPlatform(libs.boot.bom))
    implementation(project(":jsonapi-java-spring-boot-starter"))
    api(libs.springdoc.webmvc)
    testImplementation(enforcedPlatform(if (testCurrentSpring) libs.boot.current.bom else libs.boot.bom))
    testImplementation(libs.boot.test)
    testImplementation(libs.spring.test)
    testImplementation(libs.json.schema.validator)
    // Only the bundled OpenAPI 3.1 document schema is needed for offline validation.
    testRuntimeOnly(libs.openapi.parser) { isTransitive = false }
}

// This opt-in auto-configuration has no public Java types.
tasks.javadoc {
    (options as StandardJavadocDocletOptions).memberLevel = JavadocMemberLevel.PACKAGE
}
