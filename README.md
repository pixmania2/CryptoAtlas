# Crypto Atlas

Crypto Atlas finds the cryptography inside your software and shows what a quantum computer would break.

This is milestone 1 of 7: the Java engine, used from the command line. It reads Java source, works out which
algorithm each call really uses, and writes a cryptography bill of materials (CBOM).

## Try it

You need [JDK 25](https://adoptium.net/temurin/releases/?version=25). Maven is downloaded for you on the first build.

On Windows:

```
mvnw.cmd package
atlas.cmd scan lab
```

On Linux or macOS:

```
./mvnw package
./atlas.sh scan lab
```

`lab` is Fernway Payments, a made-up company whose code has weak and quantum-breakable cryptography planted in it.
Point the command at any other folder to scan your own code.

To see how a finding was worked out, pass its id:

```
atlas.cmd explain lab CA-ffb914ffde01
```

## What you get

A scan writes three files to `atlas-out`:

| File | What it is for |
|---|---|
| `cbom.json` | The inventory in CycloneDX 1.7, for other CBOM tools |
| `findings.sarif` | The findings that need attention, for GitHub code scanning and editors |
| `report.json` | Everything, including how each value was traced and which files were not read |

Useful options: `--all` lists findings with no known problem, `--include-tests` adds test code, and `-o` changes the
output folder.

## Why it is more than a text search

The algorithm is often nowhere near the call. Crypto Atlas follows names through constants, parameters, fields,
enums, maps, subclasses, callbacks and Spring settings. When a name is not in the source at all, it says so rather
than guessing.

## How accurate it is

It catches every planted use in the lab. On code written to be unfamiliar it first caught 85% and then, on a harder
set, 56%, before being improved on both. [docs/accuracy.md](docs/accuracy.md) has the full results and known gaps.

## What it does not do yet

It reads Java source only. Compiled code, certificates, running programs and network connections come in milestone 2.
Other languages, the web app, migration planning and tested fixes come later.

## The code

| Folder | Contents |
|---|---|
| `core` | Algorithm names and status, the finding model, and the report formats |
| `collectors` | The Java reader and the value tracing |
| `cli` | The `atlas` command |
| `benchmark` | Accuracy scoring and the regression sets |
| `lab` | Fernway Payments and its answer key |

[docs/engine.md](docs/engine.md) explains how the engine works and how to add a rule.
