# Dosh 🛒⚡🪙🧾

An open-source, Bitcoin-only point-of-sale app for Android payment terminals.
Sales settle into a self-custodial [Bark](https://second.tech/docs) (Ark) wallet on the
terminal. Cashu ecash is optional and treated as a custodial fallback that is swept back
to Bark.

> **Early-stage software:** Dosh has not been independently audited, and mainnet hardening
> and release signing are still in progress. Use the `signet` or `regtest` flavours for testing.

## Payment methods

| Method | How the customer pays | Custody |
| --- | --- | --- |
| Lightning | Scan the QR, or tap a phone/Bolt Card | Self-custodial (Bark, via the Ark server) |
| Ark | Scan the QR with an Ark wallet (Bark, Noah, …) | Self-custodial (Bark) |
| On-chain | Scan the QR; accepted from the mempool or after 1 confirmation | Self-custodial (Bark on-chain wallet) |
| Cashu ecash | Tap a Numo-compatible ecash wallet (Cashu.me, Minibits, …) | **Custodial** until swept to Bark |
| Lightning via mint | Fallback invoice when the Ark server is unreachable | **Custodial** until swept to Bark |

Every charge produces one [BIP-321](https://github.com/bitcoin/bips/blob/master/bip-0321.mediawiki)
`bitcoin:` URI bundling all enabled methods (`lightning=`, `ark=`, on-chain address, `amount=`).
On test networks the on-chain address goes in a `tb=` parameter, as BIP-321 requires.

### NFC tap to pay

The terminal does two things at once while a charge is open:

- **Emulates an NFC Forum Type 4 tag** (host card emulation, AID `D2760000850101`) that holds the
  payment request. Android phones open their Lightning/Bitcoin wallet from the URI record;
  Cashu wallets read the `creq` (NUT-18) request and write ecash back to the tag, following
  [Numo's payer-side spec](https://github.com/cashubtc/Numo/blob/main/docs/NDEF_Payer_Side_Spec.md).
  The record layout (URI + Text, Text only or URI only) is configurable in Settings.
- **Reads cards** through foreground dispatch, which leaves card emulation running. Bolt Cards
  and other LNURL-withdraw tags (`lnurlw://`, `LNURL1…`) are paid by submitting the charge's
  Lightning invoice to the card's service.

### Receipts

On SUNMI terminals receipts print on the built-in 58 mm printer through SUNMI's printer service,
either on demand or automatically after each sale.

## Trust model

- **Bark (default).** Keys never leave the terminal. Ark payments are out-of-round until the
  wallet refreshes its VTXOs, and VTXOs expire (about 1 day on signet), so the terminal must come
  online regularly; the app runs Bark's background daemon and delegated maintenance.
- **Cashu (opt-in).** A mint can freeze or lose ecash. Only mints listed in Settings are accepted,
  the app reminds the merchant about ecash held, and it can move ecash to Bark automatically
  above a threshold (Cashu melt → Bark Lightning invoice).
- One BIP-39 recovery phrase restores both wallets. Second recommends also backing up the Bark
  database for a full restore; see [Backups](https://second.tech/docs/backups.md).

## Build and install

Requirements: JDK 17, Android SDK Platform 37.1 (target SDK 36).

```sh
./gradlew testSignetDebugUnitTest      # unit tests
./gradlew installSignetDebug           # build and install on a connected device
```

Flavors: `signet` (Second's public signet Ark server, testnut Cashu mint), `regtest` (the local
network below) and `mainnet` (Second's Ark server; Numo's default mints, with Minibits issuing the
Lightning fallback).

## Local regtest network

`regtest/` runs a complete network in Docker: Bitcoin Core, an Ark server with its CLN node,
Esplora, and a [CDK](https://github.com/cashubtc/cdk) Cashu mint backed by LND, with a channel
between the two Lightning nodes. Unlike testnut, whose Lightning is simulated, Lightning between
the mint and Bark settles for real, so ecash sweeps and the mint fallback can be tested end to end.
It needs about 500 MB of RAM, plus [`cdk-cli`](https://github.com/cashubtc/cdk/releases) 0.18.2
and `jq`.

```sh
regtest/regtest.sh up && regtest/regtest.sh setup   # first run: start, mine, fund, open channel
./gradlew installRegtestDebug
regtest/regtest.sh adb-reverse                      # after each USB reconnect
```

Then start a charge on the terminal and pay it from the command line:

```sh
regtest/regtest.sh pay-invoice <lnbcrt…>    # Lightning from the payer's Bark wallet
regtest/regtest.sh bark send <tark1…> "1500 sats"   # Ark
regtest/regtest.sh send-onchain <bcrt1…> 0.0001 && regtest/regtest.sh mine 1
regtest/regtest.sh pay-ecash 1500           # Cashu ecash, delivered as an NFC write
regtest/regtest.sh melt <lnbcrt…>           # Lightning paid with the payer's ecash
```

`pay-ecash` uses a broadcast receiver that only exists in debug builds and only accepts
broadcasts from `adb`; it writes the token to the emulated tag exactly as a phone would.
Run `regtest/regtest.sh` for all commands. `stop` keeps the data; `down` deletes it.
After `stop`, run `regtest/regtest.sh up` without repeating `setup`. On an initialized
network it reloads the developer wallet, mines one block if the tip is over two hours
old, and reconnects the existing Lightning channel if necessary.

## Testing on signet with the Bark CLI

Install [bark](https://gitlab.com/ark-bitcoin/bark/-/releases) 0.9.3, get signet sats from the
[faucet](https://signet.2nd.dev/), start a charge on the terminal, then from the terminal's log
(`adb logcat -s PaymentSession`) or QR:

```sh
bark lightning pay invoice <lntbs…>     # Lightning
bark send <tark1…> "1500 sats"          # Ark
bark send "bitcoin:?amount=…&lightning=…&ark=…&tb=…"   # unified URI; bark asks which method
```

## Project layout

```
app/src/main/java/uk/co/jacksonsoftware/dosh/
  AppGraph.kt            services, wallet start-up, withdrawals
  wallet/                Bark (BarkService), Cashu (CashuService), ecash sweeping
  payment/               PaymentSession (one charge, all rails), BIP-321, NUT-18, LNURL, Esplora
  nfc/                   NDEF codec, Type 4 tag emulation, HCE service
  print/                 receipt layout and SUNMI printer
  ui/                    Jetpack Compose screens
```

## Roadmap

- Merchant PIN for settings, withdrawals and the recovery phrase
- Field-test NFC with Phoenix, Cashu.me, Minibits and Bolt Cards; tune the default record layout
- Track on-chain confirmations after the sale; refund flow
- Accept ecash from unknown mints by melting it straight into the Bark invoice
- Payjoin for on-chain receipts (Bark `board_psbt`), BOLT12 offers
- Continuous Bark database backups, foreground service, release signing, mainnet hardening

## Credits

- [Bark SDK](https://gitlab.com/ark-bitcoin/bark-ffi-bindings) by Second (CC0)
- [Cashu Development Kit](https://github.com/cashubtc/cdk) (MIT)
- [Numo](https://github.com/cashubtc/Numo) (MIT): Type 4 tag parameters and the ecash write-back
  flow follow Numo's implementation and spec
- [Noah](https://github.com/smolcars/noah) (MIT): reference for Bark wallet configuration; the
  regtest network and Ark server config are adapted from Noah's
- SUNMI printer library

## Contributing & security

Contributions are welcome via pull requests — see [CONTRIBUTING.md](CONTRIBUTING.md).
To report a security vulnerability privately, see [SECURITY.md](SECURITY.md).

## License

[MIT](LICENSE)
