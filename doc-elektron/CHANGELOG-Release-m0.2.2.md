# Elektron Net: `elektron-net-mobiledex` Release m0.2.2

- **Version:** m0.2.2
- **Date:** December 12, 2026
- **Audience:** Testers, maintainers and users who want to know what a release added
- **Reference implementation:** [`elektron-net-mobiledex`](https://github.com/bartman081523/elektron-net-mobiledex) `app/`, release names look like `v<node version>-m0.2.2` (see `guideline-distribution-and-signing.md` section 8.1)
- **See also:** [`CHANGELOG-Release-m0.2.1.md`](./CHANGELOG-Release-m0.2.1.md)
- **Website:** https://elektron-net.org | **X:** @elektronnet, @kutlusoy | **Telegram:** @elektronnet

This file lists the features and corrections this release added.

---

**Status:** in preparation, branch `m1-swap-layer`. It continues from `m0.2.1`, the wallet version is 0.2.2.

## The app accepts the addresses of its own node again

- The node switched the address prefix of its test networks from Bitcoin's `tb`/`bcrt` to Elektron's own `tbe`/`rbe`. The wallet line adopted that change in `890ff67`; this line was branched before it and never carried the fix over. It stayed invisible while the bundled node was an upstream build that used the old prefixes too — both sides agreed on the wrong value.
- With the node from `v4.0.7` the disagreement became a hard failure: the node derived `rbe1q…` on regtest and `tbe1q…` on Testnet4, while the app expected `bcrt` and `tb`. Every send was refused with "foreign network", 32 integration tests failed, and the build stopped at the contract check before the Android half started.
- The prefix is now `tbe` in the testnet flavor, in `AddressCheck`, and in both testnet coin definitions of the swap engine, and `rbe` in the node contract. Addresses of Bitcoin's testnet and regtest are still recognised and named as a foreign network when they are pasted.
- `tools/test-hrp.py` pins the value in all four places and fails the build when one of them drifts again. A silent drift is the dangerous case: the app builds, installs and starts, and only refuses the address when the user tries to send.

## Everything else

The swap layer, the order book, the console and the wallet screens are unchanged from m0.2.1.
