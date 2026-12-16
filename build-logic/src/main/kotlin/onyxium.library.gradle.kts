plugins {
    `java-library`
    id("onyxium.build-info")
    id("onyxium.publishing")
}

java {
    withSourcesJar()
    withJavadocJar()
}

tasks.javadoc {
    // Validate links and markup while allowing self-explanatory accessors to omit Javadoc.
    (options as StandardJavadocDocletOptions).addBooleanOption("Xdoclint:all,-missing", true)
}

publishing.publications.named<MavenPublication>("maven") {
    from(components["java"])
}
