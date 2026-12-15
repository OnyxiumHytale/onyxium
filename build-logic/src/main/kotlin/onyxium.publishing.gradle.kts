import org.gradle.api.credentials.PasswordCredentials
import org.gradle.authentication.http.BasicAuthentication

plugins {
    `java-library`
    `maven-publish`
    id("onyxium.build-info")
}

java {
    withSourcesJar()
    withJavadocJar()
}

tasks.javadoc {
    // Validate links and markup while allowing self-explanatory accessors to omit Javadoc.
    (options as StandardJavadocDocletOptions).addBooleanOption("Xdoclint:all,-missing", true)
}

val repository = if (version.toString().endsWith("-SNAPSHOT")) "snapshots" else "releases"
val projectUrl = "https://github.com/OnyxiumHytale/onyxium"

publishing {
    publications.register<MavenPublication>("maven") {
        from(components["java"])
        pom {
            name.set(project.name)
            description.set(provider { project.description })
            url.set(projectUrl)
            licenses {
                license {
                    name.set("MIT License")
                    url.set("https://opensource.org/license/mit")
                }
            }
            developers {
                developer {
                    id.set("oskarscot")
                    url.set("https://github.com/oskarscot")
                }
            }
            scm {
                url.set(projectUrl)
                connection.set("scm:git:$projectUrl.git")
                developerConnection.set("scm:git:ssh://git@github.com/OnyxiumHytale/onyxium.git")
            }
        }
    }

    repositories.maven {
        name = "reposilite"
        url = uri("https://repo.onyxium.dev/$repository")
        credentials(PasswordCredentials::class)
        authentication {
            create<BasicAuthentication>("basic")
        }
    }
}
