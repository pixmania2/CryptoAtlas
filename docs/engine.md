# How it works

## The five collectors

| Collector | Reads | Evidence level |
|---|---|---|
| `java` | Source files | `DECLARED` |
| `bytecode` | Class folders and Spring Boot or web archives, with the libraries they use | `REACHABLE`, if a path leads there |
| `config` | Spring, Kafka, nginx, Apache, SSH, Docker, Kubernetes and database settings, scripts, PEM, JKS and PKCS12 | `CONFIGURED` |
| `runtime` | Java Flight Recorder files | `OBSERVED` |
| `network` | The answers of TLS and SSH servers | `NEGOTIATED` |

`ProjectScan` runs them and `EvidenceJoiner` joins the results. One call seen in source, in compiled code and at run
time becomes one finding with three pieces of evidence. When evidence disagrees, both sides are kept and the
disagreement is reported.

**Compiled code** is run on symbolic values and turned into the same small language as source, so both share the
tracing described below. A call graph from the application's entry points decides what is reachable. A library
function counts only if the application can reach it.

**Recordings** use events that the Java platform already has. `atlas record` switches them on in a program of yours
that is running, and the program needs no change or restart. An algorithm that only a recording shows is marked
`PARTIAL`, because another run may use another one.

**The probe** writes its own opening messages, so it can offer algorithms that this computer's Java does not have. It
offers fewer and fewer choices until the server refuses, which reveals everything the server accepts. It never sends
a request or logs in.

## Reading source

This has four steps.

1. **Read.** OpenRewrite parses each file with full type information. Library jars come from the local Maven
   repository when they are there. When they are not, imports are used instead and the finding says so. The engine
   never runs the build of the project it scans.
2. **Reduce.** `JavaLowering` turns each file into a small language of values, calls and fields (`Expr`). The later
   steps know nothing about Java syntax, which is what lets other languages reuse them.
3. **Trace.** `Evaluator` starts at the argument of a crypto call and works backwards to every value that can reach it.
   It stops at a fixed amount of work and marks the result as open when it does.
4. **Name.** `CryptoFinder` applies the rules, turns raw names into algorithms, and creates one finding for each
   algorithm that can reach the call.

## Certainty

| Value | Meaning |
|---|---|
| `RESOLVED` | Every value that can reach the call is known |
| `PARTIAL` | At least one value is known, and there may be others |
| `UNRESOLVED` | The call is certain, the algorithm is not |

The report also says whether the application can reach a call and whether a recording showed it. Both are left empty
when nothing could tell.

## Stable ids

An id is built from the file, method, API, spelling and a repeat count. It does not use the line number, so moving
code does not create a new finding. Renaming the file or method does.

## Adding a rule

Rules live in `collectors/src/main/resources/io/cryptoatlas/collector/java/java-rules.yaml`. Add the rule, plant an
example in `lab` with a `// AKnnn` comment, and add that id to `lab/answer-key.yaml`. The build fails if accuracy on
the lab or any regression set falls below 95%.

Settings are recognised in `SettingRules`. Their answer keys are the `evidence-key.yaml` files in `lab` and
`benchmark/regression`.
