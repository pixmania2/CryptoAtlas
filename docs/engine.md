# How the Java engine works

A scan has four steps.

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

## Stable ids

An id is built from the file, method, API, spelling and a repeat count. It does not use the line number, so moving
code does not create a new finding. Renaming the file or method does.

## Adding a rule

Rules live in `collectors/src/main/resources/io/cryptoatlas/collector/java/java-rules.yaml`. Add the rule, plant an
example in `lab` with a `// AKnnn` comment, and add that id to `lab/answer-key.yaml`. The build fails if accuracy on
the lab or either regression set falls below 95%.
