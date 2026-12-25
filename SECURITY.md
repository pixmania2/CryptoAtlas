# Security

## Reporting a problem

Please do not open a public issue for a security problem. Use **Report a vulnerability** on the
[Security page](https://github.com/pixmania2/CryptoAtlas/security) of this repository. Only the maintainer sees it.

Say which version or commit you used, what an attacker could do, and how to repeat it. This is a personal project, so there is
no promised response time. Only the newest state of `main` gets fixes.

## What counts

Crypto Atlas reads files that it does not trust, keeps an inventory of weak places, and can write branches. Reports about
these are especially welcome:

- a scanned project that makes Crypto Atlas run code, or read or write outside its folders,
- a web site or another computer that can use a running server without permission,
- a role or an access token that can do more than [docs/server.md](docs/server.md) says,
- a private key or a password that ends up in a report, a log or a request to a language model.

A missed or wrong finding is an ordinary bug. Please open an issue for it.

## Keys in this repository

`lab` and `benchmark/regression` contain private keys, passwords and weak cryptography **on purpose**. They were made for the
tests, protect nothing and are used nowhere else. `lab` is a deliberately insecure program: never put it on a network.
