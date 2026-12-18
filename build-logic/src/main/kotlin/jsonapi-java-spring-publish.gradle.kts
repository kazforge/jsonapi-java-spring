plugins {
    `java-library`
    `maven-publish`
    signing
}

java {
    withSourcesJar()
}

val releaseSbom = tasks.named("cyclonedxDirectBom")

val snapshotCommit = providers.gradleProperty("snapshotCommit").orNull
if (snapshotCommit != null) {
    require(snapshotCommit.matches(Regex("[0-9a-f]{40}"))) { "Expected a full snapshot commit SHA" }
    version = "0.0.0-$snapshotCommit-SNAPSHOT"
} else {
    require(!version.toString().endsWith("-SNAPSHOT")) { "Use -PsnapshotCommit for snapshots" }
}

publishing {
    publications {
        create<MavenPublication>("mavenJava") {
            from(components["java"])
            artifact(layout.buildDirectory.file("reports/release/bom.json")) {
                classifier = "cyclonedx"
                extension = "json"
                builtBy(releaseSbom)
            }
            pom {
                name.set(project.name)
                description.set(provider { project.description })
                url.set("https://github.com/kazforge/jsonapi-java-spring")
                licenses {
                    license {
                        name.set("Apache License, Version 2.0")
                        url.set("https://www.apache.org/licenses/LICENSE-2.0.txt")
                    }
                }
                developers {
                    developer {
                        id.set("kazforge")
                        name.set("kazforge")
                        url.set("https://github.com/kazforge")
                    }
                }
                scm {
                    snapshotCommit?.let { tag.set(it) }
                    connection.set("scm:git:https://github.com/kazforge/jsonapi-java-spring.git")
                    developerConnection.set("scm:git:ssh://git@github.com/kazforge/jsonapi-java-spring.git")
                    url.set("https://github.com/kazforge/jsonapi-java-spring")
                }
            }
        }
    }
    repositories {
        maven {
            if (snapshotCommit == null) {
                name = "centralStaging"
                url = uri(rootProject.layout.buildDirectory.dir("staging-deploy"))
            } else {
                name = "centralSnapshots"
                if (providers.gradleProperty("uploadSnapshots").orNull == "true") {
                    url = uri("https://central.sonatype.com/repository/maven-snapshots/")
                    credentials(PasswordCredentials::class)
                } else {
                    url = uri(rootProject.layout.buildDirectory.dir("snapshots"))
                }
            }
        }
    }
}

signing {
    val key = providers.gradleProperty("signingKey")
    isRequired = key.isPresent
    if (key.isPresent) {
        useInMemoryPgpKeys(key.get(), providers.gradleProperty("signingPassword").orElse("").get())
    }
    sign(publishing.publications["mavenJava"])
}

if (snapshotCommit == null) {
    tasks.withType<PublishToMavenRepository>().configureEach {
        doFirst {
            val metadata = layout.buildDirectory.dir("publications/mavenJava").get()
            for (file in listOf("pom-default.xml", "module.json")) {
                check("-SNAPSHOT" !in metadata.file(file).asFile.readText()) {
                    "Stable publications cannot include snapshots ($file)"
                }
            }
        }
    }
}
