#!/usr/bin/env bash
# Run gradle and survive a Maven Central rate limit.
#
# Maven Central answers a burst of requests from a shared CI runner with HTTP 429,
# and Gradle turns that into a hard failure:
#
#     Could not resolve org.jetbrains.kotlin:kotlin-reflect:2.0.21
#     > Could not GET '...' Received status code 429 from server: Too Many Requests
#
# 429 is a rate limit, not a broken dependency: the next attempt gets through,
# and Gradle keeps whatever it already resolved in its cache. A repository mirror
# would fix it too, but pointing the build at another repository invalidates the
# cache identity of every artifact and breaks `--offline` builds (measured: the
# `assembleTnetDebug` that works offline today fails with "No cached version
# available for offline mode"). A retry loop at the call site is the smaller
# change and it leaves the local build untouched.
#
# The runner has no ./gradlew: the wrapper is not committed, CI installs Gradle
# through gradle/actions/setup-gradle. Locally the opposite is true, so this
# prefers the wrapper when it is there and falls back to a Gradle on PATH.
#
# Usage: tools/gradle-ci.sh :app:assembleMainnetDebug :app:assembleTnetDebug
set -uo pipefail

if [[ -x ./gradlew ]]; then
    gradle=(./gradlew)
else
    gradle=(gradle --no-daemon)
fi

attempts=${GRADLE_ATTEMPTS:-4}
backoff=${GRADLE_BACKOFF:-30}

for attempt in $(seq 1 "$attempts"); do
    # The status is read with `cmd && exit`, not after an `if cmd; then ...; fi`:
    # with no branch taken $? is 0 and the real exit code would be lost.
    "${gradle[@]}" "$@" && exit 0
    rc=$?
    # A missing binary will not appear on the next attempt, so do not wait for it.
    if [[ $rc == 127 ]]; then
        echo "gradle not found (exit 127), not retrying" >&2
        exit 127
    fi
    if [[ $attempt == "$attempts" ]]; then
        echo "gradle failed with exit $rc after $attempts attempts" >&2
        exit "$rc"
    fi
    pause=$((attempt * backoff))
    echo "gradle failed with exit $rc (attempt $attempt of $attempts), retrying in ${pause}s" >&2
    sleep "$pause"
done
