import com.diffplug.gradle.spotless.SpotlessExtension
import com.diffplug.spotless.FormatterFunc
import com.diffplug.spotless.LineEnding
import io.spring.javaformat.formatter.StreamsFormatter
import java.io.Serializable
import java.io.StringReader

buildscript {
    repositories {
        mavenCentral()
    }
    dependencies {
        val springJavaFormatVersion = "0.0.48"
        classpath("io.spring.javaformat:spring-javaformat-formatter:$springJavaFormatVersion")
        classpath("io.spring.javaformat:spring-javaformat-formatter-eclipse-runtime:$springJavaFormatVersion")
    }
}

plugins {
    java
    alias(libs.plugins.spotless)
    id("com.gorylenko.gradle-git-properties") version "4.0.1"
}

gitProperties {
    keys = listOf("git.build.version", "git.commit.id", "git.commit.id.abbrev", "git.dirty")
    customProperty("hytale.version", providers.gradleProperty("hytaleServerVersion").orElse(libs.versions.hytale.server).get())
}

// The plugin tracks Git refs but local edits can change the dirty flag without moving HEAD.
val buildInfo = tasks.named("generateGitProperties") {
    outputs.upToDateWhen { false }
}

configurations.consumable("buildInfo") {
    outgoing.artifact(buildInfo)
}

class SpringJavaFormatter : FormatterFunc, Serializable {
    override fun apply(source: String): String {
        return StreamsFormatter().format(StringReader(source), "\n").formattedContent
    }
}

allprojects {
    apply(plugin = "com.diffplug.spotless")

    repositories {
        mavenCentral()
        maven("https://repo.okaeri.cloud/releases") {
            content { includeGroup("eu.okaeri") }
        }
    }

    extensions.configure<SpotlessExtension> {
        lineEndings = LineEnding.UNIX
        java {
            target("src/*/java/**/*.java")
            shortenFullyQualifiedTypes()
            removeUnusedImports()
            importOrder("java", "javax", "", "dev.onyxium", "#")
            forbidWildcardImports()
            bumpThisNumberIfACustomStepChanges(1)
            custom("springJavaFormat-0.0.48", SpringJavaFormatter())
            trimTrailingWhitespace()
            endWithNewline()
        }
        format("buildFiles") {
            target("*.gradle.kts", "gradle.properties", "gradle/*.toml")
            trimTrailingWhitespace()
            endWithNewline()
        }
    }
}

spotless {
    format("buildLogic") {
        target("build-logic/*.gradle.kts", "build-logic/src/**/*.gradle.kts")
        trimTrailingWhitespace()
        endWithNewline()
    }
}

tasks.register("lint") {
    group = "verification"
    description = "Checks formatting and import conventions in every module."
    dependsOn(allprojects.map { it.tasks.named("spotlessCheck") })
}

tasks.named("check") {
    dependsOn("lint")
}

subprojects {
    apply(plugin = "java")

    group = "dev.onyxium"
    version = rootProject.version

    repositories {
        mavenCentral()
    }

    dependencies {
        compileOnly("org.jetbrains:annotations:26.1.0")
    }

    java {
        toolchain {
            languageVersion = JavaLanguageVersion.of(25)
        }
    }

    tasks.processResources {
        val pluginVersion = project.version.toString()
        inputs.property("pluginVersion", pluginVersion)
        filesMatching("onyxium.json") {
            expand("version" to pluginVersion)
        }
    }

    // Command argument names come from reflection rather than duplicate annotation attributes.
    tasks.withType<JavaCompile>().configureEach {
        options.compilerArgs.add("-parameters")
    }
}
