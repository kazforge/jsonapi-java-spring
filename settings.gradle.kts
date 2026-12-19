pluginManagement {
    includeBuild("build-logic")
    repositories {
        gradlePluginPortal()
        mavenCentral()
    }
}

dependencyResolutionManagement {
    val coreSnapshot = "1.2.0-5355a440df08fa8e7e017e7b20c9a154b866e709-SNAPSHOT"
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        mavenCentral()
        exclusiveContent {
            forRepository {
                maven("https://central.sonatype.com/repository/maven-snapshots/") {
                    mavenContent { snapshotsOnly() }
                }
            }
            filter {
                for (module in listOf("annotations", "api", "core", "jackson3", "query")) {
                    includeVersion("com.kazforge", "jsonapi-java-$module", coreSnapshot)
                }
            }
        }
    }
}

rootProject.name = "jsonapi-java-spring"
include("jsonapi-java-spring-webmvc")
include("jsonapi-java-spring-boot-starter")
include("examples:jackson3-webmvc")
include("examples:boot-webmvc")

include("jsonapi-java-springdoc")
