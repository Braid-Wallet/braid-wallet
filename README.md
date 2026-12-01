# Braid Wallet

An open-source Android wallet for **TwistCoin**, **Bitcoin** and **Bitcoin Cash**.

- One set of 24 recovery words backs up all three coins.
- Your keys are made and kept on your phone, encrypted with Android's secure hardware. They are never sent anywhere.
- Send, receive, scan QR codes, import or sweep paper-wallet keys, watch any address, and see your coins' value.
- No account, no sign-up, no analytics.

**Download:** see the [Releases](../../releases/latest) page, or the project website.

## Recovery details

If you ever restore your words in another wallet, these are the paths Braid uses (24 English BIP39 words, no passphrase):

| Coin | Path | Address type |
|---|---|---|
| TwistCoin | `m/84'/8433'/0'` | native SegWit (`tw1q…`) |
| Bitcoin | `m/84'/0'/0'` | native SegWit (`bc1q…`) |
| Bitcoin Cash | `m/44'/145'/0'` | CashAddr (`bitcoincash:q…`) |

`8433` is this app's own choice for TwistCoin; it is not a registered coin number, so other wallets may need the path entered by hand.

Private keys you **import** (rather than sweep) are stored separately and are **not** covered by the 24 words. Keep their paper backups.

## How it connects

- **TwistCoin:** public TwistCoin nodes and the public explorer, or a server you choose.
- **Bitcoin / Bitcoin Cash:** public Electrum servers (Fulcrum / ElectrumX) over TLS, or your own server (Settings → Bitcoin & Bitcoin Cash servers). Every server must prove it is on the right chain (genesis and checkpoint blocks) before it is used.
- Prices: Kraken, with CoinGecko as a fallback (Bitcoin and Bitcoin Cash only).

Servers see which public addresses you look up. Use your own server if that matters to you.

## Checking your download

Release APKs are signed with this certificate (SHA-256):

```
a1350d79916f1d2c717aaf223fd1a3aff5e81dd002213463f9037823bebb4dda
```

Check with `apksigner verify --print-certs Braid-Wallet-*.apk`. Updates signed with any other certificate will not install over the app, by design.

## Building

See [BUILDING.md](BUILDING.md).

## Status

Pre-1.0 software, used with real funds by its developer but **not independently audited**. Start with small amounts. See [SECURITY.md](SECURITY.md).

## Licence

MIT. See [LICENSE](LICENSE).
