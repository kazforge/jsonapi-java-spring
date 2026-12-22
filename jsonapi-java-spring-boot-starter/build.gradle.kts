plugins {
    id("jsonapi-java-spring-library")
    alias(libs.plugins.cyclonedx)
    id("jsonapi-java-spring-publish")
}

description = "JSON:API WebMVC auto-configuration for Spring Boot with Jackson 3."

val springTestVersion = providers.gradleProperty("springTestVersion").orNull
val bootBom =
    when (springTestVersion) {
        null -> libs.boot.default.bom
        "minimum" -> libs.boot.bom
        "current" -> libs.boot.current.bom
        else -> error("springTestVersion must be minimum or current")
    }

dependencies {
    api(platform(bootBom))
    api(project(":jsonapi-java-spring-webmvc"))
    api(libs.jsonapi.jackson3)
    api(libs.boot.webmvc)
    api(libs.boot.validation)
    testImplementation(libs.boot.test)
    testImplementation(libs.assertj)
    testImplementation(libs.spring.test)
}
