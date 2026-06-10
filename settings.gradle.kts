plugins {
    id("org.gradle.toolchains.foojay-resolver-convention") version "0.8.0"
}

rootProject.name = "mock-oauth2-server-poc"

include("app", "blackbox-test", "fidelity")
