plugins {
    application
    id("jsonapi-java-spring-library")
}

application {
    mainClass.set("com.kazforge.jsonapi.example.boot.ArticleApplication")
}

dependencies {
    implementation(project(":jsonapi-java-spring-boot-starter"))
    testImplementation(libs.boot.test)
    testImplementation(libs.spring.test)
    testImplementation(libs.hamcrest)
}

tasks.test {
    val bootLane = providers.gradleProperty("springTestVersion").getOrElse("default")
    val expectedBoot = versionCatalogs.named("libs").findVersion("boot-$bootLane").get()
    systemProperty("boot.expectedVersion", expectedBoot.requiredVersion)
}
