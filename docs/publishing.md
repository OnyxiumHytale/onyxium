# Publishing the Onyxium API

The API and event bus opt into the [publishing convention](../build-logic/src/main/kotlin/onyxium.publishing.gradle.kts). Each publication includes a binary JAR, sources, Javadoc, a Maven POM and Gradle module metadata. The proxy provides both libraries at runtime, so plugins only need `compileOnly("dev.onyxium:onyxium-api:<version>")`.

## Publish to Reposilite

Put the Reposilite token name and secret in your personal `~/.gradle/gradle.properties`. Keep credentials out of the checkout.

```properties
reposiliteUsername=<token name>
reposilitePassword=<token secret>
```

Run `./gradlew publish` to upload the event bus followed by the API. Gradle reads the version from the project's `gradle.properties`. Versions ending in `-SNAPSHOT` go to [snapshots](https://repo.onyxium.dev/snapshots/). Other versions go to [releases](https://repo.onyxium.dev/releases/).

To build the proxy and publish a release at the same version, use `./gradlew :onyxium-proxy:shadowJar publish -Pversion=0.0.1`. If the event bus upload succeeded but the API upload failed, retry just the API from the same revision with `./gradlew :onyxium-api:publish -Pversion=0.0.1`.

## Identify a build

The proxy and both libraries share one version and Git revision. Each binary JAR contains `META-INF/<module>/git.properties` with the full and abbreviated commit IDs, the version and the working tree's dirty flag. Compare these with the proxy's `--version` output when diagnosing a snapshot mismatch. A dirty build includes local changes that the commit alone cannot identify.

## Try the API locally

To try both artifacts locally without credentials or uploads, run `./gradlew publishToMavenLocal` and add `mavenLocal()` to the consuming project's repositories.
