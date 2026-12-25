# How it works

## The collectors

| Collector | Reads | Evidence level |
|---|---|---|
| `java` | Java source files | `DECLARED` |
| `script` | JavaScript, TypeScript and Python files | `DECLARED` |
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

**JavaScript, TypeScript and Python** use steps 3 and 4 unchanged. Tree-sitter reads the files, and `JsLowering` and
`PythonLowering` reduce them. These languages have no types to rely on, so two things differ:

- `Modules` follows imports from file to file, through re-exports, `__init__.py`, `require` and short
  forms such as `@/lib/hash`. A call counts only when its name leads to a known library. `hash.update(x)` on something unknown is
  not reported.
- A name that gets several values in different places keeps all of them. One that is filled in at run time is
  reported as open.

Installed packages and build folders are left out. So are packed and very large scripts, and the report counts those.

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

Rules live in `collectors/src/main/resources/io/cryptoatlas/collector`: `java/java-rules.yaml`,
`script/python-rules.yaml` and `script/js-rules.yaml`. Add the rule, plant an example in `lab` with a `// AKnnn` or
`# AKnnn` comment, and add that id to `lab/answer-key.yaml`. The build fails if accuracy on
the lab or any regression set falls below 95%.

A rule for Java names a type, a method and the argument that holds the algorithm. One for a script names the call by its
full import path and says where the name is:

```yaml
- {id: py-hmac, call: "hmac.(new|HMAC)", name: 2|digestmod, default: MD5, scheme: mac, template: "Hmac{}"}
- {id: js-webcrypto-digest, call: webcrypto.subtle.digest, name: 0.name|0, scheme: openSslDigest}
```

| Word | Meaning |
|---|---|
| `scheme` | How to read the name, such as `openSslDigest` for `sha256`. `AlgorithmNames` has them all |
| `name` | The argument by position or keyword. `0.name` is a member of the first argument, and a line separates choices |
| `value` | A fixed name, when the call implies one. `$name` is the name of the function itself |
| `default` | What the library uses when the call gives no name |
| `size`, `curve` | Where the key size or the curve is |
| `template` | How to write the name, with `{}` for what was found |
| `part` | The call only describes another one. It is reported alone when nothing uses it |
| `quiet` | Say nothing when the name cannot be worked out |

For Java classes that work on another crypto object, `template` joins the two: `new GCMBlockCipher(new AESEngine())`
becomes AES-GCM. In constructor rules, `types` lists several classes with their templates, and `names` lists classes with fixed
names. The top of each file has a short key.

Settings are recognised in `SettingRules`. Their answer keys are the `evidence-key.yaml` files in `lab` and
`benchmark/regression`.
