# Contributing to Dosh

Contributions are welcome via pull requests.

## Before you start

- For bug fixes, documentation improvements or small changes, open a pull request directly.
- For larger changes (new payment rails, wallet or custody behaviour, UI architecture), open an issue first to discuss the approach.
- For security vulnerabilities, **do not** open a public issue or pull request - see [SECURITY.md](SECURITY.md).

## Development workflow

1. Fork the repository and create a branch from `main`.
2. Build and test locally (see [README.md](README.md#build-and-install) for SDK requirements and the local regtest stack):
   ```sh
   ./gradlew testSignetDebugUnitTest
   ./gradlew assembleSignetDebug
   ```
3. Keep commits focused and clear.
4. Open a pull request against `main` describing:
   - what changed and why,
   - how you tested it (unit tests, signet, regtest, or physical terminal),
   - any impact on payment verification, custody, NFC, or wallet recovery.

## Safety and testing rules

- Use the `signet` or `regtest` build flavours when developing and testing. Do not test unverified changes with mainnet funds.
- Never post BIP-39 recovery phrases, private keys, seed backups, or live wallet databases in issues, pull requests, or logs.

## License

By contributing to Dosh, you agree that your contributions will be licensed under the repository's [MIT License](LICENSE).
