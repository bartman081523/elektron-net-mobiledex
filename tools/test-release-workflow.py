#!/usr/bin/env python3
"""Contract test for the release workflow.

The release path is the one thing that cannot be tried out without spending a
runner, and a silent mistake there means either no release at all or an APK
nobody can update. This test pins the parts that have to stay true, so an edit
that removes the signing check or the CI gate fails in a second instead of after
a twenty minute build.

Deliberately no PyYAML: the runner image does not guarantee it, and the things
worth checking (the triggers, the gate, the signing step) are visible in the
plain text of the file.

Run with:  python3 -I tools/test-release-workflow.py
"""

import os
import pathlib
import sys

WORKFLOW = pathlib.Path(__file__).resolve().parent.parent / ".github" / "workflows" / "release.yml"

failures = []


def check(name, condition, detail=""):
    if condition:
        print(f"ok   {name}")
    else:
        print(f"FAIL {name}{': ' + detail if detail else ''}")
        failures.append(name)


def block(text, start, end):
    """Return the text between two top-level keys, to scope a search to one job."""
    a = text.find(start)
    if a < 0:
        return ""
    b = text.find(end, a + len(start))
    return text[a:b] if b > 0 else text[a:]


def main():
    if not WORKFLOW.exists():
        print(f"FAIL {WORKFLOW} is missing")
        return 1
    text = WORKFLOW.read_text()

    on_block = block(text, "\non:", "\npermissions:")
    check("triggers on a v* tag", "tags:" in on_block and "v*" in on_block)
    check("triggers on green CI", "workflow_run:" in on_block,
          "the automatic path needs the CI result as the gate")
    check("triggers manually", "workflow_dispatch:" in on_block)

    prepare = block(text, "\n  prepare:", "\n  native:")
    # The gate is what keeps a red build from publishing.
    check("prepare is gated", "conclusion == 'success'" in prepare,
          "a red CI run must not release")
    check("gate checks the default branch", "default_branch" in prepare,
          "a feature-branch build must not release")
    check("gate skips an already released commit", "targetCommitish" in prepare,
          "a repeated push of the same version is a no-op, not a rebuild")
    check("gate exposes a publish flag", "publish:" in prepare)
    # The version has to come from the tree, otherwise every release needs a
    # version-bump commit. The node half cannot come from app/src/main/assets/
    # core-manifest/: that directory is a gitignored build artifact, so it is
    # absent in a fresh checkout (measured: "grep: … No such file or directory",
    # prepare exit 2). It comes from the resolver the native build uses instead.
    check("derives the mobile version from the tree", "mobile-version.txt" in prepare,
          "the automatic path needs mobile-version.txt")
    check("derives the node version from the resolver",
          "native-build/resolve-core-tag.sh" in prepare,
          "reading core-manifest/ fails in a fresh checkout, it is gitignored")
    prepare_code = "\n".join(
        line for line in prepare.splitlines() if not line.strip().startswith("#")
    )
    check("does not read the gitignored core-manifest",
          "assets/core-manifest" not in prepare_code,
          "that path does not exist in a fresh checkout")
    check("the resolver exists and is executable",
          os.access(WORKFLOW.parent.parent.parent / "native-build" / "resolve-core-tag.sh", os.X_OK),
          "prepare calls it, so it has to be checked in as executable")
    # Upstream's main has the Elektron test prefixes but no tag does, so a release
    # build against upstream fails the node contract check. Measured: a v4.0.6 node
    # answers bcrt1q/tb1q, which this wallet rejects.
    core_source = (WORKFLOW.parent.parent.parent / "native-build" / "core-source.env").read_text()
    check("the node comes from our fork, which tags the HRP fix",
          "bartman081523/elektron-net" in core_source,
          "upstream has no tag with tbe/rbe, a release build needs one")
    check("the resolver reuses the native build's tag selection",
          "fetch-core.sh" in (WORKFLOW.parent.parent.parent / "native-build" / "resolve-core-tag.sh").read_text(),
          "a second copy of the selection logic would drift from the node that is built")
    check("validates with version.py", "tools/version.py" in prepare)

    native = block(text, "\n  native:", "\n  apk:")
    check("native respects the gate", "publish == 'true'" in native)
    check("native builds from the tested commit", "workflow_run.head_sha" in native,
          "workflow_run puts the default branch in github.ref")

    apk = block(text, "\n  apk:", "\n  publish:")
    check("apk respects the gate", "publish == 'true'" in apk)
    check("apk builds from the tested commit", "workflow_run.head_sha" in apk)
    check("builds both flavors", "assembleMainnet" in apk and "assembleTnet" in apk)
    # Signing is the difference between a release and a test build.
    check("requires the release keystore", "ELEKTRON_KEYSTORE_BASE64" in apk,
          "release builds must use the release key")
    check("rejects the public test key", "public test key" in apk,
          "a test-signed APK must never be published")
    check("verifies the signing certificate", "apksigner" in apk)
    check("apk bundles libkdfbin.so", "tools/fetch-kdf.sh" in apk and "libkdfbin.so" in apk,
          "release APKs without libkdfbin.so cannot start the DEX engine")
    fetch_kdf = WORKFLOW.parent.parent.parent / "tools" / "fetch-kdf.sh"
    check("fetch-kdf.sh exists and is executable", os.access(fetch_kdf, os.X_OK),
          "the release workflow calls tools/fetch-kdf.sh")
    prerelease = (WORKFLOW.parent / "prerelease.yml").read_text()
    check("prerelease bundles libkdfbin.so",
          "tools/fetch-kdf.sh" in prerelease and "libkdfbin.so" in prerelease,
          "prerelease APKs also need libkdfbin.so")

    publish = text[text.find("\n  publish:"):]
    check("publish respects the gate", "publish == 'true'" in publish)
    check("publishes with gh release", "gh release" in publish)
    check("uploads checksums", "SHA256SUMS" in publish)

    # A Maven Central rate limit (HTTP 429) is not a broken dependency and must
    # not cost a version, so the gradle calls go through the retry wrapper.
    check("build retries a rate limit", "tools/gradle-ci.sh" in apk,
          "a 429 from Maven Central would otherwise fail the release")
    check("the retry wrapper exists",
          (WORKFLOW.parent.parent.parent / "tools" / "gradle-ci.sh").exists())

    # A second workflow that dispatched this one was removed; keep it gone.
    stale = WORKFLOW.parent / "auto-release.yml"
    check("no leftover auto-release.yml", not stale.exists(),
          "the trigger belongs in release.yml")

    # `ci` runs on push and on pull_request. The Android build is the expensive
    # half and used to run twice for the same commit, which doubled the Maven
    # Central load on a shared runner for no extra signal.
    ci = (WORKFLOW.parent / "ci.yml").read_text()
    check("ci has an app job", "\n  app:" in ci)
    app_job = ci[ci.find("\n  app:"):]
    check("app runs on push only",
          "event_name == 'push'" in app_job or "event_name != 'pull_request'" in app_job,
          "a pull request must not repeat the Android build")
    check("checks still runs for both events",
          "pull_request:" in ci[:ci.find("\njobs:")],
          "a pull request still needs the contract tests")

    if failures:
        print(f"\n{len(failures)} check(s) failed")
        return 1
    print("\nthe release workflow contract holds")
    return 0


if __name__ == "__main__":
    sys.exit(main())
