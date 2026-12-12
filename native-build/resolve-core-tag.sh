#!/usr/bin/env bash
# Print the node release tag the release build would use, as "<tag> <sha>".
#
# The release workflow needs the node version to build the app version
# (`<node>-m<wallet>`), but the obvious place to read it — the generated
# `app/src/main/assets/core-manifest/*.env` — is a build artifact and gitignored,
# so a fresh CI checkout does not have it (measured: `prepare` died with
# "grep: app/src/main/assets/core-manifest/arm64-v8a.env: No such file or
# directory"). Re-deriving it here instead of committing a copy keeps one source
# of truth: this calls the same `select_ref` that `native-build/build.sh` calls,
# so the version in the tag cannot disagree with the node that gets built.
#
# Only `git ls-remote` runs — no clone, no checkout. It does need a network.
#
# Usage: bash native-build/resolve-core-tag.sh
set -euo pipefail

SCRIPT_DIR=$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)

# A release resolves to the highest final version tag, never to a branch, which is
# exactly what `fetch-core.sh` does for BUILD_TYPE=release with CORE_REF empty.
export BUILD_TYPE=release
unset CORE_REF

# shellcheck source=fetch-core.sh
source "$SCRIPT_DIR/fetch-core.sh"

select_ref
[[ -n ${CORE_TAG:-} ]] || { echo "resolve-core-tag: no release tag found in $CORE_REPO_URL" >&2; exit 1; }
echo "$CORE_TAG $CORE_SHA"
