# Elektron DEX (`elektron-net-mobiledex`)

[![CI](https://github.com/bartman081523/elektron-net-mobiledex/actions/workflows/ci.yml/badge.svg)](https://github.com/bartman081523/elektron-net-mobiledex/actions/workflows/ci.yml)

**Self-custodial Android Full Node Wallet + Pure P2P Atomic Swap DEX for Elektron Net (ELEK).**

- **Version:** `v4.0.7-m0.2.4`
- **Repository:** [`bartman081523/elektron-net-mobiledex`](https://github.com/bartman081523/elektron-net-mobiledex) (default branch: `m1-swap-layer`)
- **Upstream Node:** [`bartman081523/elektron-net`](https://github.com/bartman081523/elektron-net) (`v4.0.7` / `main`)
- **Changelog (Single Source of Truth):** [`CHANGELOG.md`](./CHANGELOG.md) (also bundled inside the APK as `assets/docs/CHANGELOG.md` and shown automatically after app updates)

---

## Seeking Testers: Testnet4 & Debug Builds

We are actively looking for community testers for **Testnet4** and **Debug** builds of **Elektron DEX**!

What we need tested right now:
1. **Pure P2P DEX Discovery (No Central Server):** Verify peer discovery and atomic swap orderbook/maker/taker matching without any central seed server (`onrender.com` has been completely removed).
2. **Exact 4-Variant Auto Update Check:** Confirm that your build checks only its own exact release channel (`Mainnet Release`, `Mainnet Debug`, `Testnet4 Release`, `Testnet4 Debug`), stays completely silent when you are up to date, and prompts cleanly on startup when a newer matching build is published.
3. **Coexistence & Port Isolation:** Install and run `Elektron DEX` (`org.elektronnet.mobiledex*`) alongside `Elektron Mobile` (`org.elektronnet.mobile*`)—as well as Release alongside Debug (`.debug`)—on the same phone without port collisions or data overlap.
4. **Update Welcome & Changelog Flow:** Confirm that updating from an older version (e.g. `0.2.3` → `0.2.4`) shows the post-update Welcome screen with a direct link to [`CHANGELOG.md`](./CHANGELOG.md).

### Which APK should testers install?

| Variant | Application ID | Purpose | Update Channel |
|---|---|---|---|
| **Testnet4 Debug** | `org.elektronnet.mobiledextestnet.debug` | **Primary tester build** (Testnet4 coins, fast iteration) | Pre-releases tagged `v*-debug` (`*-testnet-debug.apk`) |
| **Testnet4 Release** | `org.elektronnet.mobiledextestnet` | Release-signed Testnet4 testing | Releases matching `Elektron-DEX-*-testnet.apk` |
| **Mainnet Debug** | `org.elektronnet.mobiledex.debug` | Debug logging on Mainnet (**small amounts only**) | Pre-releases tagged `v*-debug` (`*-debug.apk`) |
| **Mainnet Release** | `org.elektronnet.mobiledex` | Everyday Mainnet wallet & DEX (**beta**) | Releases matching `Elektron-DEX-*.apk` |

- Debug builds coexist side-by-side with Release builds because `.debug` has its own application ID and separate data directory.
- **Keep your recovery phrase and `wallet.dat` backup offline.** Do not clear app data unless you intend to resync from scratch.

### How to verify & report test results

1. Download the matching APK and `SHA256SUMS.txt` from [GitHub Releases](https://github.com/bartman081523/elektron-net-mobiledex/releases).
2. Verify the checksum before installing:
   ```bash
   sha256sum -c SHA256SUMS.txt --ignore-missing
   ```
3. Open a bug report or feedback issue with:
   - Phone model, Android version, and exact APK variant + version (`Settings -> Updates` / build tag)
   - Sync status, peer counts (`Node` tab and `Market` P2P peers), and steps to reproduce
   - Cleaned node/logcat snippets if applicable (**never post recovery phrases, passphrases, or `wallet.dat` files**)

---

## 0. Wallet vs. DEX Line (`elektron-net-mobile` vs. `elektron-net-mobiledex`)

This repository is the **DEX line** of the Elektron Net Android app, bundling the Komodo DeFi Framework (`libkdfbin.so`, GPL-3.0) alongside the validating full node (`libelektrond.so`).

| | `elektron-net-mobile` | `elektron-net-mobiledex` (this repository) |
|---|---|---|
| Purpose | Wallet-only line (MIT) | Wallet + Pure P2P Atomic Swap DEX (GPL-3.0 combined APK) |
| Application ID (Mainnet) | `org.elektronnet.mobile` | `org.elektronnet.mobiledex` (`*.debug` for debug) |
| Application ID (Testnet4) | `org.elektronnet.mobiletestnet` | `org.elektronnet.mobiledextestnet` (`*.debug` for debug) |
| Atomic Swap Engine (`libkdfbin.so`) | Removed (MIT license compliance) | Bundled (`libkdfbin.so`, GPL-3.0) |
| Default branch | `main` | `m1-swap-layer` |

Both apps use distinct application IDs, keep independent data directories, and automatically shift P2P/Tor/I2P/KDF ports if defaults are occupied, so **wallet and DEX apps run safely side by side**.

---

## 1. Pure P2P DEX Architecture

`elektron-net-mobiledex` runs both a validating Elektron Net full node and the atomic swap engine directly on the phone:

```text
Android app (Kotlin, Jetpack Compose)
        |  JSON-RPC, 127.0.0.1 only, cookie-authenticated
        +---> elektrond (native, libelektrond.so)
        |       +-- P2P Elektron network (IPv4, IPv6, Tor, I2P)
        |       +-- chainstate, pruned block data, checkpoints/snapshots
        |       +-- descriptor wallet, encrypted keys, PSBT signing
        |       +-- dynamic DEX P2P peer discovery (getpeerinfo -> KdfSupervisor)
        |
        +---> libkdfbin.so (Komodo DeFi Framework, local RPC)
        |       +-- pure P2P seednodes from live elektrond peers + 127.0.0.1 fallback
        |       +-- zero central relay servers (no onrender.com)
        |
        +---> libtor.so, libi2pd.so (optional Tor & I2P helpers on 127.0.0.1)
```

### Key P2P & App Features

- **Zero Central Seed Server:** Central relay endpoints (such as `onrender.com`) have been removed. `KdfSupervisor` seeds KDF exclusively from live P2P peers discovered via `elektrond` (`getpeerinfo`) and user-configured P2P peers, falling back to `127.0.0.1` loopback when starting offline.
- **Exact-Variant Auto Update Check & Post-Update Welcome:** Checks GitHub Releases for `bartman081523/elektron-net-mobiledex` and filters strictly by `(Mainnet | Testnet4) × (Release | Debug | Nightly)`. Silent when no newer matching build exists; shows a startup popup with release notes and direct APK download when an update is available; displays `WelcomeUpdateScreen` after an upgrade with a direct link to [`CHANGELOG.md`](./CHANGELOG.md).
- **Full Validating Full Node (`elektrond`):** Header/block validation, per-block UTXO attestation checks, checkpoint snapshots, P2P snapshot bootstrap, mandatory pruning (197,280 blocks / ~137 days retention).
- **Non-Custodial Descriptor Wallet:** Native SegWit (`be1q...`), BIP-39 phrase with entropy health checks + dice mode + optional extra seed word, coin control, RBF/CPFP, animated QR codes (`crypto-psbt`), watch-only wallets, M-of-N escrow, Expert console, Tor & I2P routing, and 15 languages.

Details on wallet architecture and roadmap: [`WHITEPAPER.md`](./WHITEPAPER.md), [`doc-elektron/concept-elektron-dex.md`](./doc-elektron/concept-elektron-dex.md), and [`doc-elektron/guideline-mobile-fullnode-wallet-plan.md`](./doc-elektron/guideline-mobile-fullnode-wallet-plan.md).

---

## 2. Node Source & Supported Platforms

The native node is fetched from [`bartman081523/elektron-net`](https://github.com/bartman081523/elektron-net) during native builds (`CORE_REF` override supported), alongside cross-compiled Tor and I2P helpers (`HELPERS=0` builds without helpers).

| Item | Value |
|---|---|
| Android | `minSdk 28`, `targetSdk 36` |
| Release / Phone ABI | `arm64-v8a` |
| Emulator / CI ABI | `x86_64` |
| UI | Kotlin, Jetpack Compose |
| JDK | Java 17 |

32-bit ARM is not supported.

---

## 3. Building & Local Verification

Prerequisites: `git`, `python3`, Java 17 (`JAVA_HOME=/usr/lib/jvm/java-17-openjdk`), Android SDK/NDK (see `native-build/core-source.env`).

```bash
# 1. Build native node and helpers (or use CI artifacts)
./native-build/build.sh all

# 2. Run contract checks and unit tests
PYTHONDONTWRITEBYTECODE=1 python3 -I tools/check-locales.py .
PYTHONDONTWRITEBYTECODE=1 python3 -I tools/check-rng.py
PYTHONDONTWRITEBYTECODE=1 python3 -I tools/test-hrp.py
PYTHONDONTWRITEBYTECODE=1 python3 -I tools/test-gradle-ci.py
PYTHONDONTWRITEBYTECODE=1 python3 -I tools/test-release-workflow.py

JAVA_HOME=/usr/lib/jvm/java-17-openjdk ./gradlew \
  :app:testMainnetDebugUnitTest :app:testTnetDebugUnitTest \
  :app:lintMainnetDebug :app:lintTnetDebug

# 3. Build Mainnet / Testnet4 Debug or Release APKs
JAVA_HOME=/usr/lib/jvm/java-17-openjdk ./gradlew :app:assembleTnetDebug :app:assembleMainnetDebug
```

---

## 4. Automated Releases

- **CI (`ci.yml`):** Runs Python contract checks, builds both variants (`Mainnet`, `Tnet`), runs all JVM unit tests and Android lint checks (`MainnetDebug`, `TnetDebug`).
- **Release (`release.yml`):** Signed release APKs (`Elektron-DEX-<version>.apk`, `Elektron-DEX-<version>-testnet.apk`) + `SHA256SUMS.txt` published under GitHub Releases.
- **Debug Pre-Releases (`debug-release.yml`):** Publishes signed Testnet4 & Mainnet Debug pre-releases (`v<version>-debug`, assets `*-debug.apk` & `*-testnet-debug.apk` + `SHA256SUMS.txt`) so testers receive exact-variant `UpdateCheck` notifications automatically.

---

## 5. Security Summary

- **Network Surface:** Node RPC binds strictly to `127.0.0.1` with per-start cookie auth. Cleartext HTTP is blocked app-wide except to loopback (`127.0.0.1`, `localhost`) and `.onion` hosts. `UpdateCheck` queries only the GitHub Releases API (`api.github.com/repos/bartman081523/elektron-net-mobiledex/releases`) and opens user-confirmed browser links.
- **Key Custody:** Private keys and `wallet.dat` never leave the device; recovery phrases are never persisted by app code.
- **Beta Notice:** Keep larger holdings in a cold wallet until an independent external security audit is completed. Always store recovery phrases offline.

---

## 6. Documentation Index

| Document | Content |
|---|---|
| [`CHANGELOG.md`](./CHANGELOG.md) | Canonical release & change log (bundled into APK & linked from Welcome/Settings) |
| [`doc-elektron/concept-elektron-dex.md`](./doc-elektron/concept-elektron-dex.md) | DEX architecture, port isolation, KDF integration & GPL-3.0 compliance |
| [`doc-elektron/NOTICE-komodo-defi-framework.md`](./doc-elektron/NOTICE-komodo-defi-framework.md) | Komodo DeFi Framework copyright & attribution notice |
| [`doc-elektron/guideline-mobile-fullnode-wallet-plan.md`](./doc-elektron/guideline-mobile-fullnode-wallet-plan.md) | Architecture, roadmap, security, build and test plan |
| [`doc-elektron/guideline-distribution-and-signing.md`](./doc-elektron/guideline-distribution-and-signing.md) | Flavors, channels, signing, distribution |
| [`doc-elektron/guideline-release-signing.md`](./doc-elektron/guideline-release-signing.md) | Release keys and signing steps |
| [`doc-elektron/guideline-tor-and-i2p.md`](./doc-elektron/guideline-tor-and-i2p.md) | Tor and I2P integration details |
| [`WHITEPAPER.md`](./WHITEPAPER.md) | Architecture, privacy model and full feature overview |

---

## 7. Credits & License

- **Credits:** Elektron Net Developers, Ali Kutlusoy ([@kutlusoy](https://x.com/kutlusoy)), Milio aka 1000io ([@spiroflex](https://x.com/spiroflex)), and fork maintainers (`bartman081523`).
- **License:** Wallet app code under [MIT License](./LICENSE). **The DEX line bundles `libkdfbin.so` (Komodo DeFi Framework, GPL-3.0):** any APK containing `libkdfbin.so` is distributed as a combined work under [GPL-3.0](./LICENSE-GPL-3.0), while the inherited wallet code retains its MIT notice. Review [`doc-elektron/concept-elektron-dex.md`](./doc-elektron/concept-elektron-dex.md) and [`doc-elektron/NOTICE-komodo-defi-framework.md`](./doc-elektron/NOTICE-komodo-defi-framework.md) before redistribution.
