# Notes for the TwistCoin developers

Braid Wallet is an independent, open-source Android wallet for TwistCoin (with Bitcoin and Bitcoin Cash alongside). It is offered to the TwistCoin project to use, adopt, fork or link to as you see fit, under the MIT licence. Nothing is asked in return.

## What it does for TwistCoin

- Create or restore a wallet from 24 English BIP39 words (no passphrase). Keys stay on the phone, encrypted with the Android Keystore.
- Receive with QR codes and fresh addresses; send with fee choice, review and phone unlock; Max; merge many small payments (useful for miners).
- Import TwistCoin private keys (WIF; native SegWit and legacy compressed/uncompressed), and spend from them.
- Watch any address; activity in plain English (mining rewards, sent, received, moved).
- Mining rewards are only spent after 100 confirmations.

## TwistCoin specifics the app relies on

| Item | Value used |
|---|---|
| Genesis block | `0000000000010248a159720bbe1efa86184e3df2b244a3987d3a7f4632dc2069` |
| Address prefix (bech32 HRP) | `tw` (native SegWit `tw1q…`) |
| P2P port | 8433 (`node.twistcoin.org`, `node1.twistcoin.org`, `node2.twistcoin.org`) |
| Explorer API | `https://explorer.twistcoin.org/api/…` (`block/0`, `blocks/tip`, `address/…`, `tx/…`) |
| HD path | `m/84'/8433'/0'` (receive `/0/i`, change `/1/i`) |
| Smallest unit | shown as "wisps" (1 TWIST = 100,000,000) |

- **Balances and history** come from the explorer API. Every response is checked against the genesis hash, and amounts are never guessed when data is missing.
- **Before spending**, the app connects directly to the public nodes on port 8433, follows headers, and checks each coin against the transaction that created it.
- **Optionally**, a user can point the app at an Electrum-protocol (Fulcrum) server instead.

## Things that would help users (suggestions only)

1. **Coin type for the HD path.** `8433` is this app's own choice, not a registered SLIP-44 number. Choosing an official one would let other wallets restore TwistCoin words automatically. Braid's restore screen accepts other settings, and could adopt an official number.
2. **A public Fulcrum server.** We noticed the TwistCoin Fulcrum project. If a public server is (or will be) running, please share its address and port: Braid can use it as a faster, standard way to read balances than the explorer API.
3. **Keeping the explorer API stable**, or announcing changes, avoids breaking wallets that depend on it.
4. **A link from twistcoin.org** to the download page, if you're happy with the app.

## Status and honesty

- Version 1.3.0. In daily use with real funds by its author, including mining payouts and large merges, but **not independently audited**.
- The release signing certificate (SHA-256) is `a1350d79916f1d2c717aaf223fd1a3aff5e81dd002213463f9037823bebb4dda`.
- See README.md, BUILDING.md and SECURITY.md.
