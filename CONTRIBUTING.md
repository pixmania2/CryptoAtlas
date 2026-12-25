# Contributing

Bug reports are the most useful contribution, above all about cryptography that Crypto Atlas missed or named wrongly. A
few lines of code that show the problem are enough.

For a larger change, please open an issue first, so that nobody works for nothing.

## Build and test

You need JDK 25. Maven and Node are downloaded for you.

```
./mvnw package
```

This builds everything and runs all tests except two groups:

- The fix lab's tests with real containers need Docker: set `ATLAS_TEST_DOCKER=true`.
- The browser tests need the running server and Chrome. [docs/server.md](docs/server.md) explains them under "Working on it".

The server's PostgreSQL does not start for the root user, so do not build as root on Linux.

## Adding to it

| You want to | Read |
|---|---|
| Teach it a library or an algorithm | [docs/engine.md](docs/engine.md) |
| Add a fix | [docs/fixes.md](docs/fixes.md) |
| Change the scores or the planner | [docs/risk.md](docs/risk.md) |
| Work on the server or the web app | [docs/server.md](docs/server.md) |

A new rule needs a test, and an entry in an answer key when it changes what a set should find. The build fails when a score in
`benchmark` drops below 95%. Never change a key only to make the scanner look right.

Contributions are under the [Apache License 2.0](LICENSE), like the rest.
