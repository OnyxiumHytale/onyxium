import org.gradle.api.credentials.PasswordCredentials
import org.gradle.authentication.http.BasicAuthentication

plugins {
    `maven-publish`
}

val repository = if (version.toString().endsWith("-SNAPSHOT")) "snapshots" else "releases"
val projectUrl = "https://github.com/OnyxiumHytale/onyxium"

publishing {
    publications.register<MavenPublication>("maven") {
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
