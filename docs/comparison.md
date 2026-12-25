# Comparison with other tools

Three other open source tools also list the cryptography in source code. On 25 December 2026 all four read the same files
and were scored by the same program. **Each of the three beats Crypto Atlas on its own test files.** Crypto Atlas comes
second on five of those six sets and third on the sixth, and first on its own.

| Tool | Version | What it is made for |
|---|---|---|
| [sonar-cryptography](https://github.com/cbomkit/sonar-cryptography) | 2.1.0 | Rules for SonarQube that write a CBOM. The version tested here read Java and Python, and no JavaScript |
| [open-quantum-secure](https://github.com/jimbo111/open-quantum-secure) | v0.0.0-20261213045601 | One command that joins several fast pattern searches, for many languages |
| [qscan of quantakrypto](https://github.com/quantakrypto/pqc-tools) | 0.12.0 | Finds what a quantum computer breaks, so public-key algorithms first. Ciphers and hashes are mostly outside its aim |
| Crypto Atlas | 0.7.0, source collectors only | |

Only source code in Java, Python, JavaScript and TypeScript is compared. Compiled code, settings, recordings and server
probes are left out here, although the other tools cover some of them too.

## How it was scored

- A use counts as **found** when the tool names the right family of algorithm in the right file, within three lines.
  A finding elsewhere in the same file counts too, when no other use explains it.
- Families are coarse: `SHA256withRSA`, `RS256` and `RSA-2048` are all RSA. Modes, key sizes and curves are not compared.
  This helps all tools equally, and hides that some give more detail than others.
- Reporting the hash inside a signature is neither a hit nor a mistake.
- **Correct** was between 95% and 100% for every tool on every set. With such a lenient rule it says little, so it is not
  in the tables. The false alarms further down are from real projects.

The program is `Comparison` in the module `benchmark`, and `ComparisonTest` pins its rules.

## On test files

"First" is Crypto Atlas before anything was changed because of the set. After that, rules were added for what it
missed, so "now" is partly learned from these files. **Compare "first" with the other tools.** The other three were
run as they are.

**On the test files of the others**

| Set | Uses | Crypto Atlas, first | Now | sonar-cryptography | open-quantum-secure | qscan |
|---|---|---|---|---|---|---|
| sonar-cryptography, Java | 496 | 68.3% | 78.6% | **86.9%** | 23.6% | 19.0% |
| sonar-cryptography, Python | 190 | 85.3% | 91.6% | **95.3%** | 28.4% | 21.6% |
| open-quantum-secure, as it is | 188 | 43.1% | 43.1% | 0% | **100%** | 51.6% |
| The same with the missing imports added | 188 | 97.9% | 98.9% | 37.8% | **100%** | 51.6% |
| quantakrypto, recall files | 34 | 82.4% | 85.3% | 32.4% | 38.2% | **88.2%** |
| quantakrypto, detection files | 44 | 90.9% | 93.2% | 25.0% | 56.8% | **100%** |

The files of open-quantum-secure use names such as `AES.new` without importing them. Crypto Atlas does not guess what such a
name means, so it stays silent on more than half of them. Code that runs has its imports, which is why the set was scored a
second time with them. The two sets of quantakrypto name public-key algorithms only.

**On the test files of Crypto Atlas**

| Set | Uses | Crypto Atlas, now | sonar-cryptography | open-quantum-secure | qscan |
|---|---|---|---|---|---|
| Lab (Java, Python, JavaScript) | 109 | 100% | 34.9% | 22.0% | 19.3% |
| First Java set | 40 | 97.5% | 37.5% | 15.0% | 15.0% |
| Second Java set, harder on purpose | 23 | 95.7% | 26.1% | 4.3% | 8.7% |
| Scripts (Python, JavaScript) | 83 | 98.8% | 15.7% | 26.5% | 26.5% |

These sets were written for Crypto Atlas and are full of what it is good at: names that are put together elsewhere, come
from another file or have a default. It was tuned on all of them, so its own column proves nothing. What it scored on them the
first time is in [accuracy.md](accuracy.md). The lab has fewer uses here than there, because settings do not count.

**The same sets, public-key algorithms only.** This is the fairer view of qscan.

| Set | Uses | Crypto Atlas, now | sonar-cryptography | open-quantum-secure | qscan |
|---|---|---|---|---|---|
| sonar-cryptography, Java | 122 | 90.2% | **95.1%** | 42.6% | 76.2% |
| sonar-cryptography, Python | 72 | 84.7% | **87.5%** | 51.4% | 56.9% |
| open-quantum-secure, with imports | 98 | 100% | 40.8% | 100% | 99.0% |
| Lab | 37 | 100% | 37.8% | 37.8% | 56.8% |
| First Java set | 13 | 92.3% | 38.5% | 30.8% | 46.2% |
| Second Java set | 6 | 100% | 33.3% | 16.7% | 16.7% |
| Scripts | 27 | 100% | 18.5% | 48.1% | 77.8% |

## On real projects

Ten open source projects. Eight were new to Crypto Atlas; PDFBox and Jenkins had been scanned in earlier milestones. Nobody has a full answer key for them, so this table counts
places where a tool names an algorithm, tests included. A higher number is not better by itself.

| Project | Crypto Atlas | sonar-cryptography | open-quantum-secure | qscan |
|---|---|---|---|---|
| nodemailer | 21 | 0 | 15 | 44 |
| firebase-admin-node | 16 | 0 | 4 | 28 |
| Outline | 51 | 0 | 12 | 9 |
| MariaDB Connector/J | 18 | 24 | 11 | 13 |
| PDFBox | 38 | 32 | 25 | 3 |
| Synapse | 45 | 1 | 13 | 18 |
| Django | 52 | 0 | 9 | 0 |
| Salt | 203 | 15 | 91 | 320 |
| Jenkins | 53 | 70 | 25 | 16 |
| Bitwarden clients | 57 | 0 | 81 | 115 |

What one tool reports and the other does not was then read by hand. This is a reading by the author of Crypto Atlas, so
weigh it accordingly.

- **open-quantum-secure** named one use that Crypto Atlas had missed, an ECDSA signature in Salt with a hash chosen by the
  caller. That is fixed. 73 of its 81 findings in Bitwarden are calls to the project's own `createCipher("jane.doe@…")`,
  which makes an entry in a vault and encrypts nothing.
- **sonar-cryptography** reports the methods in Jenkins that call `Secret.getCipher("AES")`. Crypto Atlas reports the one
  place where that method asks Java for the cipher. Both are fair. It found nothing in Django, because it has no rules for
  Python's own `hashlib`.
- **qscan** reports much that is not an algorithm in use, such as keys pasted into test files, lists of SSH
  algorithm names and certificate checks that are switched off. Many of these are worth knowing. Some are false
  alarms, such as `verify=False` in calls of Synapse that have nothing to do with certificates.
- **Crypto Atlas** had four kinds of misses, found by a text search for the usual names and not by the other tools.
  They were fixed: a JWT library in Synapse, a key in Salt that is made when it cannot be loaded, a TypeScript
  field declared as `SubtleCrypto` in Bitwarden, and test code in firebase-admin-node counted as product code.

Of about 65 of its findings picked at random, none named a wrong algorithm.

**Time for one project**, on four processor cores of a cloud computer:

| | Fastest | Slowest |
|---|---|---|
| open-quantum-secure | 0.3 s | 5 s |
| qscan | 0.6 s | 20 s |
| Crypto Atlas | 4 s | 40 s |
| sonar-cryptography, where it read anything | 78 s | 323 s |

## When to choose another tool

**sonar-cryptography**, when your team already uses SonarQube, or when your code calls the less common parts of Bouncy Castle. It
knows Kalyna, GOST, Ascon, ISO 9796 and others that Crypto Atlas has no rules for. It also lists keys, passwords
and initialization vectors as parts of the CBOM, and follows a Python module that is kept in a field of a class.

**open-quantum-secure**, when you need an answer in seconds, or for C, C++, C#, Go or Rust. It reads snippets that do not
compile, and can start other scanners that you have installed.

**qscan**, when only the quantum threat matters, or for Go, C#, Rust, Ruby, C or Kotlin. It finds keys and
certificates pasted into source, libraries with a known weak design, and certificate checks that are switched off. Crypto
Atlas reports none of those three in source code.

**Crypto Atlas**, when the algorithm is not written next to the call, when you want to know if it really runs, or when you want
to plan and test the change and not only list the problem.

## Limits of this comparison

- The author of Crypto Atlas chose the projects, wrote the scoring and read the differences.
- The test files of each tool show what that tool was built to find. No set here is neutral.
- open-quantum-secure ran with its own engines and ast-grep. Its optional Semgrep engine was not used, and could find more.
- sonar-cryptography has no command that runs without a SonarQube server. The small program
  `benchmark/comparison/Sonar.java` calls its rules in the same way as its GitHub action. It was given Bouncy Castle and the
  local Maven repository, but the projects were not built first, which may cost it some findings.
- In Django and Salt, files that are not valid Python made sonar-cryptography stop, so they were left out for it.
- Its rules for C#, C++ and Go were not tried, and neither were the other languages of the other two.

## Do it again

```
mvnw.cmd package -DskipTests
oqs-scanner scan --path FOLDER --format json --output oqs.json
npx @quantakrypto/qscan@0.12.0 FOLDER --format json -o qscan.json
java -cp "benchmark/target/classes;cli/target/atlas.jar" io.cryptoatlas.benchmark.Comparison KEY FOLDER open-quantum-secure=oqs:oqs.json qscan=qscan:qscan.json sonar-cryptography=cyclonedx:sonar.json --list
```

On Linux and macOS, write `:` in place of `;`. `KEY` says how the folder marks its answers:

| KEY | Folder |
|---|---|
| `atlas` | `lab`, or a folder in `benchmark/regression` |
| `sonar` | `java/src/test/files` or `python/src/test/files` of sonar-cryptography |
| `oqs` | `pkg/engines/astgrep/testdata/corpus` of open-quantum-secure |
| `qscan:LABELS.json` | `corpus` or `recall` in `packages/core/test/benchmark` of quantakrypto, with `labels.json` or `recall-labels.json` |
| `none` | Any project. Prints what each tool reports and the others do not |

The projects, by commit: nodemailer e3d5bc3cb5, firebase-admin-node e8a497025b, Outline d2e70922e2, MariaDB Connector/J
8e08d7cf19, PDFBox 17a149fe40, Synapse 5c580eb4f4, Django bb4be85f88, Salt e25996f4fc, Jenkins 2677f34e0b, Bitwarden clients
6fdd01bf2b.
