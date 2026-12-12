#!/usr/bin/env python3
"""Regression test for the Maven Central rate-limit handling.

Two properties have to hold, and both were broken once already:

1. A local build must resolve against `mavenCentral()`. Pointing the build at a
   mirror unconditionally changes the cache identity of every artifact and breaks
   `--offline` (measured: `assembleTnetDebug` failed with "No cached version
   available for offline mode"). The mirror may therefore only take effect when
   the environment asks for it.
2. The CI helper must ask for it. A retry loop alone did not survive the limit
   (four attempts, every one 429) — that is why `ci` stayed red while the same
   commit built green in the sibling repository.

Run with:  python3 -I tools/test-gradle-ci.py
"""

import pathlib
import subprocess
import sys

BASE = pathlib.Path(__file__).resolve().parent.parent
SETTINGS = BASE / "settings.gradle.kts"
HELPER = BASE / "tools" / "gradle-ci.sh"

failures = []


def check(name, condition, detail=""):
    if condition:
        print(f"ok   {name}")
    else:
        print(f"FAIL {name}{': ' + detail if detail else ''}")
        failures.append(name)


def strip_comments(text):
    """Drop whole-line // comments so a rule is checked against code, not prose."""
    return "\n".join(
        line for line in text.splitlines() if not line.lstrip().startswith("//")
    )


def main():
    if not SETTINGS.exists() or not HELPER.exists():
        print("FAIL settings.gradle.kts or tools/gradle-ci.sh is missing")
        return 1

    settings = SETTINGS.read_text()
    code = strip_comments(settings)
    helper = HELPER.read_text()

    # 1. The build's default is Central, and the mirror is opt-in.
    check("a local build resolves against mavenCentral()", "mavenCentral()" in code)
    check("the settings script reads the mirror from the environment",
          "ELEKTRON_MAVEN_CENTRAL_MIRROR" in code)
    check("no mirror URL is hard-wired into the build", "storage" not in code,
          "a hard-wired mirror breaks `--offline`")
    check("the mirror is only used when the variable is set (a fallback branch)",
          "isNullOrEmpty()" in code and "else {" in code,
          "an unconditional mirror is the bug this test exists for")

    # `pluginManagement` must be the first statement of the script, which rules out
    # a top-level val; Kotlin fails the build with "only buildscript {}, pluginManagement
    # {} and other plugins {} script blocks are allowed before plugins {} blocks".
    first_statement = ""
    for line in code.splitlines():
        if line.strip():
            first_statement = line.strip()
            break
    check("pluginManagement is the first statement", first_statement.startswith("pluginManagement"),
          "a top-level val before it makes Gradle reject the script")

    # AGP and AndroidX come from google(); the mirror must not shadow them.
    plugin_block = code.split("pluginManagement", 1)[-1]
    check("google() precedes Central in pluginManagement",
          plugin_block.find("google()") < plugin_block.find("centralMirror"),
          "AGP/AndroidX would otherwise be resolved from a mirror that lacks them")

    # 2. The CI helper opts in and stays overridable.
    check("gradle-ci.sh sets the mirror", "export ELEKTRON_MAVEN_CENTRAL_MIRROR=" in helper)
    check("the default mirror is https", "https://" in helper.split("ELEKTRON_MAVEN_CENTRAL_MIRROR", 1)[-1].split("\n", 1)[0],
          "a plain-http mirror would be refused by Gradle")
    check("an explicit value still wins",
          "ELEKTRON_MAVEN_CENTRAL_MIRROR-" in helper,
          "a caller must be able to build against Central again")
    check("the helper still retries a transient failure", "retrying in" in helper)
    check("a missing gradle binary is not retried", "exit 127" in helper)

    # 3. Every workflow that builds goes through the helper.
    for name in ("ci.yml", "release.yml", "prerelease.yml"):
        workflow = BASE / ".github" / "workflows" / name
        if not workflow.exists():
            check(f"{name} exists", False)
            continue
        text = workflow.read_text()
        check(f"{name} builds through the helper", "gradle-ci.sh" in text)
        bare = [
            line for line in text.splitlines()
            if line.strip().startswith("run:") and "./gradlew" in line
        ]
        check(f"{name} has no bare gradle invocation", not bare)

    # 4. The mirror really serves what the rate limit was blocking. This is the only
    #    check that proves the chosen mirror is the right one rather than merely
    #    another URL, and it is skipped without a network.
    mirror = "https://maven-central.storage-download.googleapis.com/maven2"
    probe = f"{mirror}/org/slf4j/slf4j-api/1.7.30/slf4j-api-1.7.30.pom"
    try:
        result = subprocess.run(
            ["curl", "-sf", "-o", "/dev/null", "--max-time", "15", probe],
            capture_output=True,
        )
        reachable = result.returncode == 0
    except FileNotFoundError:
        reachable = False
    if reachable:
        print("ok   the mirror serves the artifact Central rate-limited")
    elif __import__("os").environ.get("CI"):
        check("the mirror serves the artifact Central rate-limited", False)
    else:
        print("skip mirror reachability (no network)")

    if failures:
        print(f"{len(failures)} check(s) failed", file=sys.stderr)
        return 1
    print("all checks passed")
    return 0


if __name__ == "__main__":
    sys.exit(main())
