# Changelog — Elektron DEX (`elektron-net-mobiledex`)

Canonical release notes for **Elektron DEX** (Single Point of Responsibility).
For earlier release write-ups (`m0.1.0`–`m0.2.2`), see [`doc-elektron/CHANGELOG-Release-m0.2.2.md`](./doc-elektron/CHANGELOG-Release-m0.2.2.md).

## v4.0.7-m0.2.4 — Pure P2P DEX, 4-Variant Auto-Updates & Update Welcome (Testnet4 & Debug Focus)

- **Pure P2P DEX discovery (no `onrender.com`):** Removed the central `wss://elektron-market.onrender.com` default relay from KDF configuration. `KdfSupervisor` now automatically feeds clearnet IPv4 P2P peers discovered by `libelektrond` (`getpeerinfo`) and optional `kdf/net.txt` entries directly into `MM2.json` with `127.0.0.1` loopback fallback.
- **Exact 4-variant `UpdateCheck` + startup popup:** Update checks now strictly match the running app's exact variant (`Mainnet` vs `Testnet4` × `Release` vs `Debug`, including exact APK asset matching), stay silent when no newer matching build exists, and show a startup popup when an update is available. Debug APKs (`v<ver>-debug`) are published via `.github/workflows/debug-release.yml`.
- **Automatic Welcome & What's-New screen after updates:** Installing a newer app version automatically opens a Welcome screen summarizing this changelog with a clickable link to [`CHANGELOG.md`](./CHANGELOG.md), matching first-install onboarding.
- **Tester-focused documentation:** Rewrote [`README.md`](./README.md) with Testnet4 and Debug onboarding instructions, coexistence notes, and bug-reporting guidelines.

## v4.0.7-m0.2.3 — Multi-App Coexistence & KDF Startup Fix

- **Concurrent node port resolution:** Added automatic port conflict shifting (`RPC`/`P2P`/`P2P+1` Onion) so `Elektron DEX` and `Elektron Mobile` run side by side on the same device without port collisions.
- **KDF config env fix:** Passed `MM2.json` path to `libkdfbin.so` via `MM_CONF_PATH` instead of `argv[1]`, fixing KDF engine startup failures on Android.
- **HRP & Testnet4 alignment:** Full `tbe`/`rbe` address prefix parity with `elektrond` `v4.0.7` on Testnet4 (`-testnet4`).
