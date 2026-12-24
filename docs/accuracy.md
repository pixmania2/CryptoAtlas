# Accuracy of the Java engine

Measured on 24 December 2026 with version 0.1.0.

## How it is scored

An answer key lists every algorithm that can reach every marked line. Each pair counts once, so a call that three
algorithms can reach is three items, and naming only one of them is two misses. An algorithm reported where the key
does not list it is a mistake.

- **Caught** is the share of expected items the scanner reported.
- **Correct** is the share of reported items that were expected.

## Written test sets

| Set | Places | Items | First score: caught | First score: correct | Now: caught | Now: correct |
|---|---|---|---|---|---|---|
| Lab (Fernway Payments) | 63 | 78 | not held out | not held out | 100% | 100% |
| First held-out set | 32 | 41 | 85.4% | 92.1% | 97.6% | 97.6% |
| Second held-out set, harder on purpose | 18 | 27 | 55.6% | 71.4% | 96.3% | 96.3% |

The first scores are the fair ones for unfamiliar code. Each held-out set was written, scored once, and only then used
to improve the scanner, so the "now" columns guard against regressions and do not predict anything. In both sets nearly
every call was found on the first run. What was missing was mostly the algorithm name behind it.

The build fails if either number for any set drops below 95%. That check runs without library jars, the harder case.

## Real open source projects

These ten projects have no answer key. A separate text search listed every call to a standard Java `getInstance`
crypto method, and that list was compared with the scan. "Named" means the scanner worked out at least one algorithm.

| Project | Calls | Missed | Named |
|---|---|---|---|
| CryptoAPI-Bench | 175 | 0 | 175 |
| JJWT | 11 | 0 | 11 |
| java-jwt | 7 | 0 | 7 |
| Apache Shiro | 4 | 0 | 3 |
| Apache MINA SSHD | 24 | 0 | 20 |
| Apache PDFBox | 35 | 0 | 26 |
| NATS Java client | 11 | 0 | 10 |
| pac4j | 29 | 0 | 28 |
| Apache Santuario | 427 | 0 | 368 |
| WildFly Elytron | 198 | 0 | 181 |
| **Total** | **921** | **0** | **829 (90%)** |

These numbers are from after fixes. On their first runs the scanner crashed on three of the first five projects, and
in the last five it missed 1 call of 700, because a tab in a comment made the parser reject the file. Many of the
unnamed calls take the algorithm from a certificate, a key or a message at run time, where no source scan can know it.

This comparison shows that calls are found. It does not show that every name is right. Reading about 90 randomly
picked findings by hand turned up three kinds of wrong name: a sibling class's algorithm, another enum constant's
algorithm, and an unrelated class with the same method. All three are fixed and have tests. That sample was not
repeated afterwards, so there is no measured figure for wrong names in real projects.

The CBOMs from the lab and eight of these projects were checked against the official CycloneDX 1.7 schema, with no errors.

## Known gaps

- Names read from a resource file, a database or the environment stay unresolved.
- Calls made through reflection are not followed.
- A builder default that is later overwritten is still listed.
- A shared base class can list algorithms that one of its subclasses never uses. These are marked `PARTIAL`.
- Only Java source is read. Compiled code, Kotlin, certificates and running systems are not.
- The same author wrote the scanner and the written test sets, so they may share blind spots. The open source projects
  are the check on that.
