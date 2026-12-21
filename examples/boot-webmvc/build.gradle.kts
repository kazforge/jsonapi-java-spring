plugins {
    application
    id("jsonapi-java-spring-library")
}

application {
    mainClass.set("com.kazforge.jsonapi.example.boot.ArticleApplication")
}

val springTestVersion = providers.gradleProperty("springTestVersion").orNull
val bootBom =
    when (springTestVersion) {
        null -> libs.boot.default.bom
        "minimum" -> libs.boot.bom
        "current" -> libs.boot.current.bom
        else -> error("springTestVersion must be minimum or current")
    }
val bootExpectedVersion =
    when (springTestVersion) {
        null -> {
            libs.versions.boot.default
                .get()
        }

        "minimum" -> {
            libs.versions.boot.minimum
                .get()
        }

        "current" -> {
            libs.versions.boot.current
                .get()
        }

        else -> {
            error("springTestVersion must be minimum or current")
        }
    }

dependencies {
    implementation(platform(bootBom))
    implementation(project(":jsonapi-java-spring-boot-starter"))
    testImplementation(libs.boot.test)
    testImplementation(libs.spring.test)
    testImplementation(libs.hamcrest)
}

tasks.test {
    systemProperty("boot.expectedVersion", bootExpectedVersion)
}
