# Crypto Atlas

Crypto Atlas finds the cryptography inside your software and shows what a quantum computer would break.

This is milestone 2 of 7. It looks in five places and joins what it finds into one cryptography bill of materials
(CBOM):

| Where it looks | What that proves |
|---|---|
| Java source | The code names the algorithm |
| Compiled classes and library jars | The application can reach the call |
| Settings, certificates, keys and key stores | The system is set up to use it |
| A recording of the running program | It was really used |
| Your servers' own answers | A client can really get it |

When two of these disagree, it says so. A server that accepts TLS 1.2 although its settings promise TLS 1.3 is one
example.

## Try it

You need [JDK 25](https://adoptium.net/temurin/releases/?version=25). Maven is downloaded for you on the first build.
On Linux or macOS, write `./mvnw` and `./atlas.sh` in place of `mvnw.cmd` and `atlas.cmd`.

```
mvnw.cmd package
mvnw.cmd -f lab/pom.xml package
atlas.cmd scan lab
```

`lab` is Fernway Payments, a made-up company whose code has weak and quantum-breakable cryptography planted in it.
Point the command at any other folder to scan your own project.

Some of Fernway's algorithms cannot be known from its source, and the scan above says so. To see them, start the app
and leave it running:

```
java -jar lab/app/target/app-1.0.jar
```

Then, in a second window, find its number, record it and scan again:

```
atlas.cmd record
atlas.cmd record 12345 --seconds 10
atlas.cmd scan lab --recording atlas.jfr --probe
```

The scan now names the hidden algorithms, and reports that the app's server breaks two promises in its settings.

To see how a finding was worked out, pass its id and the same options:

```
atlas.cmd explain lab CA-825055a5b49c --recording atlas.jfr
```

## What you get

A scan writes three files to `atlas-out`:

| File | What it is for |
|---|---|
| `cbom.json` | The inventory in CycloneDX 1.7, for other CBOM tools |
| `findings.sarif` | The findings that need attention, for GitHub code scanning and editors |
| `report.json` | Everything, including the evidence, how each value was traced and what was not read |

Useful options:

| Option | What it does |
|---|---|
| `--all` | Lists findings with no known problem too |
| `--include-tests` | Adds test code |
| `--source-only` | Skips compiled code |
| `--recording FILE` | Adds a Flight Recorder file. Files ending in `.jfr` inside the folder are found on their own |
| `--probe` | Contacts the servers listed in `atlas.yaml` |

## Tell it what belongs together

An optional `atlas.yaml` in the scanned folder names your services. It is needed only for probing and for comparing a
service's settings with its server.

```yaml
services:
  - name: pay
    paths: [app, deploy/Dockerfile]   # its code and settings
    endpoints: ["localhost:8443"]     # its servers; ssh://host:22 works too
exclude: [docs/]                      # files and folders to leave out
```

List only servers you are allowed to test. Crypto Atlas contacts no other address, and only with `--probe`.

## What it keeps to itself

Nothing leaves your computer. Private keys and passwords are never written to a report. For a key, only its kind, its
size and a fingerprint of the public part are kept.

## How accurate it is

It catches nearly every planted use in the test sets now. The fairer numbers are from the first look at unfamiliar
cases, and they are lower. [docs/accuracy.md](docs/accuracy.md) has both, and the known gaps.

## What it does not do yet

It reads Java only. Other languages, the web app, migration planning and tested fixes come in later milestones.

## The code

| Folder | Contents |
|---|---|
| `core` | Algorithm names and status, the finding model, joining the evidence, and the report formats |
| `collectors` | The five collectors and the value tracing |
| `cli` | The `atlas` command |
| `benchmark` | Accuracy scoring and the regression sets |
| `lab` | Fernway Payments and its answer keys |

[docs/engine.md](docs/engine.md) explains how it works and how to add a rule.
