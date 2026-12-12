plugins {
    java
}

val buildInfo = configurations.dependencyScope("buildInfo")
val buildInfoFiles = configurations.resolvable("buildInfoFiles") {
    extendsFrom(buildInfo.get())
}

dependencies {
    buildInfo(project(path = ":", configuration = "buildInfo"))
}

// The proxy bundles both libraries. Each module must have a distinct resource path.
val metadataPath = "META-INF/${project.name}"
tasks.processResources {
    from(buildInfoFiles) {
        into(metadataPath)
    }
}

tasks.withType<Jar>().configureEach {
    manifest.attributes("Implementation-Title" to project.name, "Implementation-Version" to project.version)
}
