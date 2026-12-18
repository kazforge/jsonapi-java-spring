pluginManagement {
    includeBuild("build-logic")
    repositories {
        gradlePluginPortal()
        mavenCentral()
    }
}

val coreSnapshot = providers.gradleProperty("coreSnapshot").orNull?.takeIf { it.isNotEmpty() }

dependencyResolutionManagement {
    if (coreSnapshot != null) {
        require(coreSnapshot.matches(Regex("[0-9a-f]{40}"))) { "Expected a full Core SHA" }
        val coordinate = "0.0.0-$coreSnapshot-SNAPSHOT"
        versionCatalogs.create("libs") { version("jsonapi", coordinate) }
        repositories {
            exclusiveContent {
                forRepository {
                    maven {
                        url = uri("https://central.sonatype.com/repository/maven-snapshots/")
                        mavenContent { snapshotsOnly() }
                    }
                }
                filter {
                    for (module in listOf("annotations", "api", "core", "jackson3", "query")) {
                        includeVersion("com.kazforge", "jsonapi-java-$module", coordinate)
                    }
                }
            }
        }
    }
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        mavenCentral()
    }
}

rootProject.name = "jsonapi-java-spring"
include("jsonapi-java-spring-webmvc")
include("jsonapi-java-spring-boot-starter")
include("examples:jackson3-webmvc")
include("examples:boot-webmvc")
