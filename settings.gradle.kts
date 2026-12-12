// Maven Central answers a burst of requests from a shared CI runner with HTTP 429
// and Gradle turns that into a hard failure rather than a retry:
//
//     Could not resolve org.slf4j:slf4j-api:1.7.30
//     > Could not GET '...slf4j-api-1.7.30.pom' Received status code 429
//
// Retrying alone does not survive it either: the limit is bound to the runner's
// IP and outlasted all four attempts of tools/gradle-ci.sh (measured — the same
// commit built `mobiledex` green and failed `mobile` red, four attempts each,
// 2m46s of retries). Google publishes an official Maven Central mirror on Cloud
// Storage, and it serves exactly the artifacts the limit was blocking
// (slf4j-api, jdom2, javawriter, jsr305: all 200).
//
// The mirror is opt-in through the environment, and that is the whole point:
// pointing the build at a different repository changes the cache identity of
// every artifact, which is what breaks `--offline` (measured — a hard-wired
// mirror made the already working offline `assembleTnetDebug` fail with
// "No cached version available for offline mode"). With the variable unset, as
// in every local build, this script calls `mavenCentral()` and nothing about the
// build changes. tools/gradle-ci.sh documents the CI side.
//
// `pluginManagement` has to be the first statement of the script, so the
// environment is read inside each block rather than once at the top.
pluginManagement {
    repositories {
        // Android Gradle Plugin and AndroidX are served by google(), not Central,
        // so the rate limit never touched them and they stay first.
        google()
        val centralMirror = System.getenv("ELEKTRON_MAVEN_CENTRAL_MIRROR")?.trim()
        if (centralMirror.isNullOrEmpty()) {
            mavenCentral()
        } else {
            // The plugin portal proxies Maven Central as well — its 429s surface as
            // "Could not get resource 'https://plugins.gradle.org/m2/…' > Could not
            // GET 'https://repo.maven.apache.org/…'" — so the mirror precedes it.
            maven { url = uri(centralMirror) }
        }
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        val centralMirror = System.getenv("ELEKTRON_MAVEN_CENTRAL_MIRROR")?.trim()
        if (centralMirror.isNullOrEmpty()) {
            mavenCentral()
        } else {
            maven { url = uri(centralMirror) }
        }
    }
}

rootProject.name = "elektron-net-mobiledex"
include(":app")
