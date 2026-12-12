# Releases

Every fork ships through a GitHub Actions workflow. This file lists what exists,
what triggers it and what the thing that comes out is called.

## Overview

| Repository | Workflow | Trigger | Assets |
|---|---|---|---|
| `elektron-net-mobiledex` | `release.yml` | `v*` tag, **green CI on the default branch**, manual | `Elektron-Mobile-<v>.apk`, `-testnet.apk`, `SHA256SUMS.txt` |
| `elektron-net-mobile` | `release.yml` | `v*` tag, **green CI on the default branch**, manual | `Elektron-Mobile-<v>.apk`, `-testnet4.apk`, `SHA256SUMS.txt` |
| `elektron-net-electrs` | `release.yml` | `v*` tag, manual | 6 binaries (Linux x86_64 with and without metrics, Linux arm64, macOS arm64 and x86_64, Windows x64) plus checksums |
| `elektron-net` | `release-linux.yml` | `v*` tag, push to `fork-main` with a **new** version, manual | `elektron-net-linux-<v>-x86_64[-static].tar.gz` |
| `elektron-net` | `build.yaml` | `v*` tag, push to `fork-main` with a **new** version, manual | Windows setup EXE and portable ZIP |
| `elektron-net-electrum` | `builds.yml` | `v*` tag, nightly, manual | APK, AppImage, tarball, Windows |
| `elektron-net-registry` | `validate.yml` | every push and pull request | none — the data is the product, validation is the gate |

`esp-miner`, `libbitcoin-system` and `libbitcoin-explorer` are upstream clones and
have no release of their own.

## Where the version comes from

The apps do not get a version bump commit per release. Both parts are in the tree:

```
node    app/src/main/assets/core-manifest/arm64-v8a.env   CORE_TAG=v4.0.6
wallet  app/mobile-version.txt                            0.2.1
tag     v4.0.6-m0.2.1                                     versionCode 400060201
```

`tools/version.py` is the only source for the tag and the version code, and it
fails when the two parts disagree with `app/mobile-version.txt`. A wallet-only
change therefore touches one file and the tag and version code follow, which is
what Android needs for an update.

## Why the automatic trigger is `workflow_run`

A tag pushed with the default `GITHUB_TOKEN` does not start a workflow run.
GitHub suppresses it so that a workflow cannot trigger itself in a loop. A
release that starts by itself therefore cannot be a tag push; it is a
`workflow_run` on the CI result.

That trigger needs a gate, which is three conditions:

1. `conclusion == 'success'` — a red run must not publish.
2. `event == 'push'` — a pull request run must not publish.
3. `head_branch == repository.default_branch` — a feature branch must not publish.
   The branch name is not hard-coded, so renaming or moving the default branch
   does not silently stop the releases.

Two details that are easy to get wrong and are therefore tested:

- Under `workflow_run`, `github.ref` is the default branch, not the tested
  commit. Every job checks out `github.event.workflow_run.head_sha` instead.
- The gate compares the release's `targetCommitish` with the commit, so a second
  push of the same version is a no-op instead of a twenty minute rebuild.

## Signing

The release key lives as a repository secret, never in the tree:

| Secret | Value |
|---|---|
| `ELEKTRON_KEYSTORE_BASE64` | the JKS, Base64 encoded |
| `ELEKTRON_KEYSTORE_PASSWORD` | keystore password |
| `ELEKTRON_KEY_ALIAS` | `elektron-release` |
| `ELEKTRON_KEY_PASSWORD` | key password |
| `ELEKTRON_RELEASE_CERT_SHA256` | expected certificate fingerprint |

The workflow refuses to publish a missing keystore and refuses to publish an APK
that carries the public test key. See
[`guideline-release-signing.md`](doc-elektron/guideline-release-signing.md) for
how the key is created and backed up.

`debug` and `nightly` builds carry an application ID suffix (`.debug`,
`.nightly`), a release build does not. A release APK therefore installs next to a
debug build instead of updating it, and switching is a fresh install with a
wallet restore.

## Cutting a release

Automatic: merge to the default branch and let CI finish.

Deliberate:

```bash
git tag v4.0.6-m0.2.2 && git push origin v4.0.6-m0.2.2
```

Manual: Actions, `release`, "Run workflow", the version without the leading `v`.

Build without publishing: the `prerelease` workflow (apps) or `dry_run`
(electrs). It signs with the public test key and the `.nightly` ID, so it can
never replace a release install.

## Tests

The release path cannot be tried out without spending a runner, and a mistake
there means either no release or an APK nobody can update. The contract is
therefore pinned in a test that runs on every push:

| Repository | Test | Runs in |
|---|---|---|
| both apps | `tools/test-release-workflow.py` | `ci.yml`, job `checks` |
| `elektron-net-electrs` | `contrib/test-release-workflow.py` | `rust.yml`, job `build` |
| `elektron-net` | `tools/test-release-workflows.py` | first step of both workflows |
| `elektron-net-registry` | `tools/check-registry.py` | `validate.yml` |

They check that the triggers exist, that the gate exists and runs before the
expensive step, that the version comes from the tree, that the keystore is
required and the test key rejected, that both flavors are built and that
checksums are attached.

```bash
cd elektron-net-mobiledex && python3 -I tools/test-release-workflow.py
cd ../elektron-net-electrs && python3 -I contrib/test-release-workflow.py
cd ../elektron-net && python3 -I tools/test-release-workflows.py
cd ../elektron-net-registry && python3 -I tools/check-registry.py
```
