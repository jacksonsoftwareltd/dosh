# Security Policy

## Reporting a vulnerability

If you discover a security vulnerability in Dosh - especially anything affecting wallet keys, recovery phrases, payment verification, NFC/Cashu ecash handling, or funds safety - **please do not open a public GitHub issue or pull request**.

Report it privately using either of these methods:

1. **GitHub Private Vulnerability Reporting (preferred):**
   [Open a private security advisory](https://github.com/jacksonsoftwareltd/dosh/security/advisories/new)
2. **Encrypted email:**
   Send details to `jacksonsoftware@proton.me` encrypted with our GPG key.

### GPG key

- **Fingerprint:** `BBC9 0334 1331 8299 8B75 469B 3B80 AF6E A417 292E`
- **Key ID:** `3B80AF6EA417292E`
- **Public key:** <https://github.com/jacksonsoftwareltd.gpg>

```sh
curl -fsSL https://github.com/jacksonsoftwareltd.gpg | gpg --import
```

### What to include

- Affected component or build flavour (`signet`, `regtest`, `mainnet`)
- Clear reproduction steps or proof of concept
- Potential impact and any suggested remediation

We will acknowledge receipt as promptly as possible and coordinate a fix before public disclosure.

## Supported versions

Dosh is currently pre-release (`main` branch only). Security fixes are applied to `main`.

## Disclaimer

Dosh is early-stage software and has not been independently audited. Mainnet hardening and release signing are still in progress; use `signet` or `regtest` for testing.
