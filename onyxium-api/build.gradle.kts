plugins {
    id("onyxium.publishing")
}

description = "Public API for developing Onyxium proxy plugins."

dependencies {
    api(libs.guava)
    api(libs.slf4j.api)
    api(project(":onyxium-eventbus"))

    testImplementation(libs.junit)
    testImplementation(libs.assertj)
}

// Allow retrying the API alone if the event bus release was already published.
tasks.withType<PublishToMavenRepository>().configureEach {
    mustRunAfter(":onyxium-eventbus:publish")
}
