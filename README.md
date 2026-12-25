# Crypto Atlas

Crypto Atlas finds the cryptography inside your software and shows what a quantum computer would break.

This is milestone 6 of 7. It looks in five places and joins what it finds into one cryptography bill of materials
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

You can explore the result in your browser: which services use which algorithms, what a change to a key would affect,
the evidence behind every finding, and what the scan could not see. It then shows what becomes readable and when, and
plans what to change first. For many findings it can also write the fix, test it in a container and hand you a branch. It replays the past of a repository to show which commit brought what, and
it can stop a pull request that adds weak cryptography.

## Try it

You need [JDK 25](https://adoptium.net/temurin/releases/?version=25). Maven is downloaded for you on the first build.
On Linux or macOS, write `./mvnw`, `./atlas-server.sh` and `./atlas.sh` in place of the `.cmd` names.

```
mvnw.cmd package
mvnw.cmd -f lab/pom.xml package
atlas-server.cmd
```

Open <http://localhost:8787>, add the full path of the `lab` folder and start a scan. `lab` is Fernway Payments, a
made-up company whose code has weak and quantum-breakable cryptography planted in it. Any other folder with a Java
project works the same way. Press Ctrl+C in the window to stop the server.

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

Nothing leaves your computer. Testing a fix downloads libraries and container images, and sends nothing of yours. The server answers only this computer, and refuses requests that other web sites try to
send it. It has no login yet, so anyone who can use this computer while it runs can open it. Private keys and passwords are never written to a report. For a key, only its kind, its
size and a fingerprint of the public part are kept.

## How accurate it is

It catches nearly every planted use in the test sets now. The fairer numbers are from the first look at unfamiliar
cases, and they are lower. [docs/accuracy.md](docs/accuracy.md) has both, and the known gaps.

## What it does not do yet

It reads Java only. Other languages and team logins come in the last milestone.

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
| `benchmark` | Accuracy scoring and the regression sets |
| `lab` | Fernway Payments and its answer keys |

[docs/engine.md](docs/engine.md) explains how the scanner works and how to add a rule.
[docs/server.md](docs/server.md) does the same for the server and the web app.
[docs/risk.md](docs/risk.md) explains the scores and the planner, with their sources.
[docs/fixes.md](docs/fixes.md) explains the fix lab and how to add a recipe.
[docs/drift.md](docs/drift.md) explains the gate, the policy and the history.
