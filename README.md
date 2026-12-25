# Crypto Atlas

[![Build](https://github.com/pixmania2/CryptoAtlas/actions/workflows/build.yml/badge.svg)](https://github.com/pixmania2/CryptoAtlas/actions/workflows/build.yml)
[![Licence: Apache 2.0](https://img.shields.io/badge/licence-Apache_2.0-blue)](LICENSE)

Crypto Atlas finds the cryptography inside your software and shows what a quantum computer would break.

![The map: servers, services, modules, keys and algorithms as floors in 3D. MD5 is chosen, and everything that a change to it can affect is lit](docs/images/map.png)

It looks in five places and joins what it finds into one cryptography bill of materials
(CBOM):

| Where it looks | What that proves |
|---|---|
| Source code in Java, JavaScript, TypeScript and Python | The code names the algorithm |
| Compiled classes and library jars | The application can reach the call |
| Settings, certificates, keys and key stores | The system is set up to use it |
| A recording of the running program | It was really used |
| Your servers' own answers | A client can really get it |

When two of these disagree, it says so. A server that accepts TLS 1.2 although its settings promise TLS 1.3 is one
example.

You can explore the result in your browser: which services use which algorithms, what a change to a key would affect,
the evidence behind every finding, and what the scan could not see. It then shows what becomes readable and when, and
plans what to change first. For many findings it can also write the fix, test it in a container and hand you a branch. It
replays the past of a repository to show which commit brought what, and it can stop a pull request that adds weak
cryptography.

It works for one person or a team, and an AI assistant can ask it questions. AI is optional and never decides that something
is safe.

| | |
|---|---|
| ![Results: every use of cryptography is a solid on a globe](docs/images/results.png) | ![A finding: what could break it, where it is and how its score is worked out](docs/images/finding.png) |
| **Results.** Every use of cryptography is one solid | **Finding.** Where it is, and every number behind its score |
| ![Exposure: what becomes readable when quantum computers are large enough](docs/images/exposure.png) | ![Planner: the steps in order, and the risk that is left after each](docs/images/planner.png) |
| **Exposure.** What becomes readable, and when | **Planner.** What to change first |

## Try it

You need [Git](https://git-scm.com/downloads) and [JDK 25](https://adoptium.net/temurin/releases/?version=25). Maven and
Node are downloaded for you on the first build. On Linux or macOS, write `./mvnw`, `./atlas-server.sh` and `./atlas.sh`
in place of the `.cmd` names, and do not build as root. In PowerShell, put `.\` in front of them.

```
git clone https://github.com/pixmania2/CryptoAtlas
cd CryptoAtlas
mvnw.cmd package
mvnw.cmd -f lab/pom.xml package
atlas-server.cmd
```

Open <http://localhost:8787>, add the full path of the `lab` folder and start a scan. `lab` is Fernway Payments, a
made-up company whose code has weak and quantum-breakable cryptography planted in it, with keys that protect nothing. Any
other folder with code works the same way. Press Ctrl+C in the window to stop the server.

You need no database. The server brings its own PostgreSQL and keeps everything in the `.crypto-atlas` folder of your
user account. Delete that folder to start again from nothing.

| Page | What it answers |
|---|---|
| Applications | What was scanned, and how bad is it? |
| Results | What did the scan find, in one moving 3D picture? Follow every finding by place, kind, Q-Day and plan |
| Map | What uses what, and what does a change affect? |
| Inventory | Where exactly is each algorithm used? Downloads the CBOM, SARIF and full report |
| Finding | Why does it say so? Shows all five kinds of evidence next to each other |
| Exposure | What becomes readable, and when? Move Q-Day and see every number behind a score |
| Planner | What do I change first? Try a smaller team, a delay or an earlier Q-Day, and compare plans |
| Fix lab | Can this be fixed now, and does the fix work? Shows the result of all six steps and the change itself |
| History | What came, what went, and which commit brought it? Compares any two releases, commits or scans |
| Coverage | What did the scan not see? |
| Activity | Who asked for what, and when? |
| Team | Who may sign in, and what may each of them do? |

## Without a browser

The same scan runs from the command line, and writes its results to files:

```
atlas.cmd scan lab
```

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

To see what to change first, in waves of work:

```
atlas.cmd plan lab --days-per-month 10
```

## Fix what it found

This needs [Git](https://git-scm.com/downloads) and [Docker Desktop](https://www.docker.com/products/docker-desktop/),
and a project that builds with Maven or a fix in a settings file. To see what can be fixed, and then test one fix:

```
atlas.cmd fix lab
atlas.cmd fix lab CA-2f83d79b2fef
```

Each fix is made on a temporary copy of your last commit and has to pass six steps: match, patch, build and test, check
the cryptography, scan again, deliver. A fix that fails shows the step that stopped it. With `--branch`, or the button
in the Fix lab, a fix that passed becomes a branch with one commit in your name. Nothing is checked out, merged or
pushed. Findings that no program should change by itself get a written plan instead.
[docs/fixes.md](docs/fixes.md) lists the 15 recipes, what each step proves and what it does not.

## Keep new problems out

`gate` compares a change with the branch it is meant for. It fails only when the change adds cryptography that your
policy does not allow. Old problems never fail it, also when their code moves. `history` replays past releases or
commits and names the commit that brought each use. Both need Git and change nothing in your folder.

```
atlas.cmd gate . --base main
atlas.cmd gate . --base main --working
atlas.cmd history .
```

On GitHub, a workflow with five lines checks every pull request. [docs/drift.md](docs/drift.md) has it, and explains the
policy, the exceptions and the limits.

## Share it, and ask it questions

Add an account under Team, and everybody has to sign in from then on. There are three roles: viewer, editor and
administrator. [docs/server.md](docs/server.md) says how other computers reach the server over an encrypted connection.

An AI assistant that speaks the Model Context Protocol can read the inventory:

```
claude mcp add --transport http crypto-atlas http://localhost:8787/mcp
```

You can also let a language model explain a finding or draft a change where no recipe fits, either Claude or a model on
your own computer. It is off until you choose one, and you see what is sent before it is sent. [docs/ai.md](docs/ai.md) explains both.

## What you get

A scan from the command line writes three files to `atlas-out`:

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
facts:                                # what no scan can know; scores and plans use it
  pay: {criticality: 0.9, secret-years: 15}
policy:                               # what new code may not use; see docs/drift.md
  block: [weak, quantum, withdrawn]
exceptions:                           # each needs an owner, a reason and a last day
  - {algorithm: RSA-2048, path: "partner/*", owner: Ada, reason: Partner moves in spring, until: 2027-06-30}
```

List only servers you are allowed to test. Crypto Atlas contacts no other address, and only with `--probe`.

## What it keeps to itself

Nothing leaves your computer unless you choose a language model on the internet or connect an assistant that runs there. Testing a fix downloads
libraries and container images, and sends nothing of yours. The server answers only this computer until you set it up for
a team, and refuses requests that other web sites try to send it. Before you add the first account, anyone who can use this
computer while it runs can open it. Private keys and passwords are never written to a report. For a key, only its kind, its
size and a fingerprint of the public part are kept.

## How accurate it is

It catches nearly every planted use in the test sets now. The fairer numbers are from the first look at unfamiliar
cases, and they are lower. [docs/accuracy.md](docs/accuracy.md) has both, and the known gaps.

[docs/comparison.md](docs/comparison.md) runs three other tools on the same code, and says where they are better.

## What it does not do yet

- It reads no Go, C#, C++, Rust, Kotlin, PHP or Ruby.
- Compiled code and recordings work for Java programs only.
- Of the 15 recipes, those that change code change Java. The others change settings and scripts. Python and JavaScript get
  written plans.
- There is no sign-in through a company directory.

## The code

| Folder | Contents |
|---|---|
| `core` | Algorithm names and status, the finding model, joining the evidence, scores, plans and the report formats |
| `collectors` | The five collectors and the value tracing |
| `recipes` | The fixes: recipes, written plans, the containers and the six steps |
| `cli` | The `atlas` command |
| `server` | The web server, its database and the API |
| `worker` | The separate program that runs scans and fixes for the server |
| `web` | The web app |
| `benchmark` | Accuracy scoring, the regression sets and the comparison with other tools |
| `lab` | Fernway Payments and its answer keys |

[docs/engine.md](docs/engine.md) explains how the scanner works and how to add a rule.
[docs/server.md](docs/server.md) does the same for the server and the web app.
[docs/risk.md](docs/risk.md) explains the scores and the planner, with their sources.
[docs/fixes.md](docs/fixes.md) explains the fix lab and how to add a recipe.
[docs/drift.md](docs/drift.md) explains the gate, the policy and the history.
[docs/ai.md](docs/ai.md) explains what AI may do, and what is sent to it.

## Taking part

Found cryptography that it missed or named wrongly? [Open an issue](https://github.com/pixmania2/CryptoAtlas/issues).
[CONTRIBUTING.md](CONTRIBUTING.md) says how to build and test a change. Please report security problems
[in private](SECURITY.md).

## Licence

[Apache License 2.0](LICENSE). Copyright 2026 Hardik Agrawal.
