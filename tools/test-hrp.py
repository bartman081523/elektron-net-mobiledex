#!/usr/bin/env python3
"""Regression test for the address prefixes (Bech32 HRP) of this line.

The DEX line was branched before the node switched its test networks from
Bitcoin's `tb`/`bcrt` to Elektron's own `tbe`/`rbe`, and the prefix fix was
never carried over. That broke the build in two places at once:

1. The `tnet` flavor announced `tb`, so `AddressCheck` rejected every address
   the bundled node derived. Measured on run 48965594513: 32 integration tests
   failed with `SendException` in `CoinControlIntegrationTest`,
   `SendEngineIntegrationTest`, `ToolsIntegrationTest` and others, because
   `SendEngine.prepare` classified the node's own `rbe1q...` output as a foreign
   network.
2. `native-build/contract/contract.json` still expected `bcrt`, so the contract
   check would have rejected the node before the Android build even started.

Both are silent failures: the app builds, installs and then refuses to send.
The check below pins every place that names a prefix to one value, so the four
copies cannot drift apart again.

Run with:  python3 -I tools/test-hrp.py
"""

import json
import pathlib
import re
import sys

BASE = pathlib.Path(__file__).resolve().parent.parent
GRADLE = BASE / "app" / "build.gradle.kts"
ADDRESS_CHECK = BASE / "app" / "src" / "main" / "java" / "org" / "elektronnet" / "mobile" / "wallet" / "AddressCheck.kt"
KDF_CONFIG = BASE / "app" / "src" / "main" / "java" / "org" / "elektronnet" / "mobile" / "kdf" / "KdfConfig.kt"
SANITIZER = BASE / "app" / "src" / "main" / "java" / "org" / "elektronnet" / "mobile" / "node" / "LogSanitizer.kt"
CONTRACT = BASE / "native-build" / "contract" / "contract.json"

# The bundled node is built from our fork, which uses Elektron's own prefixes.
# Bitcoin's `tb` and `bcrt` are the values the node answered before that change.
EXPECTED_TESTNET = "tbe"
EXPECTED_REGTEST = "rbe"
BITCOIN_PREFIXES = ("tb", "bcrt")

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


def flavor_block(text, name):
    """The `create("<name>") { ... }` block of the product flavors."""
    start = text.find(f'create("{name}")')
    if start < 0:
        return ""
    depth = 0
    for i in range(start, len(text)):
        if text[i] == "{":
            depth += 1
        elif text[i] == "}":
            depth -= 1
            if depth == 0:
                return text[start : i + 1]
    return ""


def testnet_coins(text):
    """The testnet half of `val coins = if (isTestnet) { ... } else { ... }`."""
    marker = "val coins = if (isTestnet) {"
    start = text.find(marker)
    if start < 0:
        return ""
    end = text.find("} else {", start)
    return text[start:end] if end > 0 else ""


def main():
    missing = [p.name for p in (GRADLE, ADDRESS_CHECK, KDF_CONFIG, SANITIZER, CONTRACT) if not p.exists()]
    if missing:
        print(f"FAIL missing source files: {', '.join(missing)}", file=sys.stderr)
        return 1

    gradle = strip_comments(GRADLE.read_text(encoding="utf-8"))
    address_check = strip_comments(ADDRESS_CHECK.read_text(encoding="utf-8"))
    kdf = strip_comments(KDF_CONFIG.read_text(encoding="utf-8"))
    sanitizer = strip_comments(SANITIZER.read_text(encoding="utf-8"))
    contract = json.loads(CONTRACT.read_text(encoding="utf-8"))

    # 1. The flavor constant the app runs with.
    tnet = flavor_block(gradle, "tnet")
    hrp_line = re.search(r'"BECH32_HRP"\s*,\s*"\\"([a-z0-9]+)\\""', tnet)
    check(
        "the tnet flavor announces the node's testnet prefix",
        hrp_line is not None and hrp_line.group(1) == EXPECTED_TESTNET,
        f'BECH32_HRP={hrp_line.group(1) if hrp_line else "not found"}',
    )
    mainnet = flavor_block(gradle, "mainnet")
    main_line = re.search(r'"BECH32_HRP"\s*,\s*"\\"([a-z0-9]+)\\""', mainnet)
    check(
        "the mainnet flavor keeps the mainnet prefix",
        main_line is not None and main_line.group(1) == "be",
        f'BECH32_HRP={main_line.group(1) if main_line else "not found"}',
    )

    # 2. The default `AddressCheck` builds for the testnet flavor.
    constant = re.search(r'const val TESTNET_HRP = "([a-z0-9]+)"', address_check)
    check(
        "AddressCheck defaults to the node's testnet prefix",
        constant is not None and constant.group(1) == EXPECTED_TESTNET,
        f'TESTNET_HRP={constant.group(1) if constant else "not found"}',
    )
    check(
        "AddressCheck derives its default from the constant, not a second literal",
        "if (testnet) TESTNET_HRP else" in address_check,
        "the default must read TESTNET_HRP so the two cannot disagree",
    )

    # 3. The swap engine writes its own coin definitions; they must agree.
    coins = testnet_coins(kdf)
    testnet_hrps = re.findall(r'"bech32_hrp"\s+to\s+"([a-z0-9]+)"', coins)
    check(
        "every testnet coin of the swap engine carries the node's prefix",
        bool(testnet_hrps) and set(testnet_hrps) == {EXPECTED_TESTNET},
        f"found {sorted(set(testnet_hrps))}",
    )

    # 4. The log sanitizer must know both prefixes, or it leaks addresses into logs.
    for prefix in (EXPECTED_TESTNET, EXPECTED_REGTEST):
        check(
            f"the log sanitizer redacts {prefix}1 addresses",
            prefix in sanitizer,
            "a prefix missing from the regex leaves addresses in the log",
        )

    # 5. The contract check compares the node against this file before building.
    check(
        "the contract expects the node's regtest prefix",
        contract.get("regtest_hrp") == EXPECTED_REGTEST,
        f'regtest_hrp={contract.get("regtest_hrp")}',
    )

    # 6. Via negativa: Bitcoin's prefixes must not appear as this network's own
    #    value anywhere on the testnet path. They stay legal as *foreign* input
    #    (the app names them when it rejects an address), so the check looks at
    #    the places that define the network, not at the classification tests.
    offenders = []
    for label, text in (
        ('the tnet flavor', tnet),
        ("the swap engine's testnet coins", coins),
        ("AddressCheck's default", address_check),
    ):
        for prefix in BITCOIN_PREFIXES:
            if f'"{prefix}"' in text:
                offenders.append(f"{label} names {prefix}")
    check(
        "no testnet path still uses Bitcoin's prefixes as its own value",
        not offenders,
        "; ".join(offenders),
    )

    if failures:
        print(f"{len(failures)} check(s) failed", file=sys.stderr)
        return 1
    print("all checks passed")
    return 0


if __name__ == "__main__":
    sys.exit(main())
