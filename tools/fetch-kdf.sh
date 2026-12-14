#!/usr/bin/env bash
# Downloads the prebuilt arm64-v8a libkdfbin.so binary from the kdf-android release
# and verifies its SHA-256 digest before placing it in app/src/main/jniLibs/arm64-v8a/.
set -euo pipefail

if [[ "${1:-}" == "--help" || "${1:-}" == "-h" ]]; then
    echo "Usage: bash tools/fetch-kdf.sh"
    echo "Downloads and verifies arm64-v8a libkdfbin.so into app/src/main/jniLibs/arm64-v8a/."
    exit 0
fi

KDF_COMMIT="367e4dd4d77dd873ab2a5b9d38a998b36e9efe3c"
KDF_SHA256="3be96442ff41a93664f26197d589ca48ed1643831ecd5eddba98c78d692939d1"
KDF_ARCHIVE="kdf-android-arm64-${KDF_COMMIT}.tar.gz"
KDF_URL="https://github.com/bartman081523/elektron-net-mobiledex/releases/download/kdf-android/${KDF_ARCHIVE}"

repo_root="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
dest_dir="${repo_root}/app/src/main/jniLibs/arm64-v8a"
dest_file="${dest_dir}/libkdfbin.so"
mkdir -p "$dest_dir"

if [[ -f "$dest_file" ]]; then
    existing_sha="$(sha256sum "$dest_file" | awk '{print $1}')"
    if [[ "$existing_sha" == "$KDF_SHA256" ]]; then
        echo "kdf: $dest_file already matches pinned sha256 ($KDF_SHA256)"
        exit 0
    fi
    echo "kdf: existing $dest_file sha256 ($existing_sha) differs from pinned ($KDF_SHA256), re-fetching"
fi

tmp="$(mktemp -d)"
trap 'rm -rf "$tmp"' EXIT

curl -fsSL --retry 3 --retry-delay 3 --connect-timeout 15 --max-time 180 "$KDF_URL" -o "$tmp/$KDF_ARCHIVE"
tar -C "$tmp" -xzf "$tmp/$KDF_ARCHIVE" libkdfbin.so libkdfbin.so.sha256

manifest_sha="$(awk '{print $1}' "$tmp/libkdfbin.so.sha256")"
actual_sha="$(sha256sum "$tmp/libkdfbin.so" | awk '{print $1}')"

if [[ "$manifest_sha" != "$KDF_SHA256" ]]; then
    echo "ERROR: libkdfbin.so.sha256 manifest ($manifest_sha) != pinned ($KDF_SHA256)" >&2
    exit 1
fi
if [[ "$actual_sha" != "$KDF_SHA256" ]]; then
    echo "ERROR: extracted libkdfbin.so sha256 ($actual_sha) != pinned ($KDF_SHA256)" >&2
    exit 1
fi

chmod 0755 "$tmp/libkdfbin.so"
mv -f "$tmp/libkdfbin.so" "$dest_file"
echo "kdf: installed libkdfbin.so ($KDF_COMMIT, sha256=$actual_sha)"
