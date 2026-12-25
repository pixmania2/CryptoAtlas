# Accuracy

Measured on 24 December 2026. The test sets were first scored with version 0.2.0, and the last real software check
is from version 0.3.0. The lab grew with version 0.5.0, so its counts were taken again on 25 December. JavaScript,
TypeScript and Python came with version 0.7.0 on the same day. [comparison.md](comparison.md) scores other tools on the same code.

## How it is scored

An answer key lists every algorithm that can reach every marked place. Each pair counts once, so a call that three
algorithms can reach is three items, and naming only one of them is two misses. An algorithm reported where the key
does not list it is a mistake.

- **Caught** is the share of expected items the scanner reported.
- **Correct** is the share of reported items that were expected.

Each held-out set was written, scored once, and only then used to improve the scanner. The first scores are therefore
the fair ones for unfamiliar input. The "now" scores guard against regressions and do not predict anything. The build
fails if any of them drops below 95%.

## Java source

| Set | Items | First: caught | First: correct | Now: caught | Now: correct |
|---|---|---|---|---|---|
| Lab (Fernway Payments), now with Python and JavaScript | 126 | not held out | not held out | 100% | 100% |
| First held-out set | 41 | 85.4% | 92.1% | 97.6% | 97.6% |
| Second held-out set, harder on purpose | 27 | 55.6% | 71.4% | 96.3% | 96.3% |

Two entries of the keys were incomplete, and every scanner that was right would have been marked wrong: a password hash
with HMAC in the lab, and a mode of 3DES in the first set. They were completed with version 0.7.0, together with the
scanner. The first scores were not taken again, so they count 41 items, and the first set has 42 now.

## JavaScript, TypeScript and Python

| Set | Items | First: caught | First: correct | Now: caught | Now: correct |
|---|---|---|---|---|---|
| Held-out set | 87 | 95.4% | 97.6% | 98.9% | 100% |

Better evidence is the test files of other
tools, which somebody else wrote. The first try there found between 73% and 100% of the uses in each of these languages when the code had its
imports. [comparison.md](comparison.md) has the numbers for each set.

## Compiled code

The same two sets were compiled. The source rules had been tuned on them before, but nothing had been tuned on their
compiled form.

| Set | Items | First: caught | First: correct | Now: caught | Now: correct |
|---|---|---|---|---|---|
| Lab | 88 | not held out | not held out | 100% | 100% |
| First set, compiled | 41 | 87.8% | 92.3% | 97.6% | 97.6% |
| Second set, compiled | 27 | 70.4% | 76.0% | 96.3% | 96.3% |

## Settings, certificates, keys and key stores

| Set | Items | First: caught | First: correct | Now: caught | Now: correct |
|---|---|---|---|---|---|
| Lab | 50 | 98.0% | 98.0% | 100% | 100% |
| First held-out set | 92 | 63.0% | 95.1% | 100% | 100% |
| Second, which also covers database servers | 66 | 60.6% | 87.0% | 100% | 100% |
| Third | 57 | 87.7% | 96.2% | 100% | 100% |
| Fourth | 56 | 96.4% | 96.4% | 100% | 100% |

Five things about these numbers:

- In the lab, the one difference was a mistake in the answer key.
- In the first set, the scanner had also read the answer key file itself. Its "correct" score leaves that file out.
- In the second set, one missing item was added to the key after the first score: a random generator that the scanner
  had rightly reported.
- In the fourth set, one file was not valid YAML because of a typing error in the test. The score above is from after
  that was corrected and before any change to the scanner. With the broken file, 80.4% was caught and 95.7% was correct.
- Since version 0.4.0 the scanner also names the cipher that protects a locked key file. It was right about both such
  files, so AES-256-CBC was added to the keys of the second and the fourth set afterwards.

## Running program and network

The lab app is started, recorded for four seconds and probed in every build.

| What | Items | Caught | Correct |
|---|---|---|---|
| Recording of the lab app | 15 | 100% | 100% |
| TLS version and certificate of its server | 2 | 100% | 100% |

Four calls in the lab have algorithms that source cannot show and that the app runs. The recording names all four, and
it finds a fifth that is called through reflection and that source does not show at all. A sixth never runs, and is
reported as "not seen". Four calls is a small number, so read this as "it works", not as a rate.

These sets were not held out. The checks on real software below are the better evidence.

## Real software

**Ten open source projects, source.** A separate text search listed every call to a standard Java `getInstance` crypto
method, and that list was compared with the scan. "Named" means at least one algorithm was worked out.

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

These numbers are from after the fixes of milestone 1, and milestone 2 did not change them. Many of the unnamed calls
take the algorithm from a certificate, a key or a message at run time.

**Two projects it had never seen, source and settings.** Tomcat and Signal Server were scanned with version 0.3.0
before any change was made for them, and every finding in their product code and settings was read by hand.

| | Tomcat | Signal Server |
|---|---|---|
| Calls to a standard Java `getInstance` crypto method | 60 | 41 |
| Missed | 0 | 0 |
| Named | 57 | 36 |
| Findings in product code and settings | 58 | 45 |
| Of those, wrong | 8 | 0 |

So 92% of the 103 findings were right. Seven of the wrong ones were messages for people, such as "SSL is not supported
with AJP", read as settings. The eighth called SHA-512/256 by the name SHA-256. Two more mistakes do not show in the
table: 110 findings in Tomcat's own `test` folder were listed as product code, and a key inside a YAML file was counted
twice. All four are fixed and have tests. Signal Server also uses its own cryptography library, and a text search
cannot list those calls. The scanner misses at least one of them, a key derivation (`HKDF.deriveSecrets`).

**Jenkins, ZooKeeper and Keycloak's benchmark project (milestone 4).** These three were scanned for the first time with
this version, and every finding outside the certificate list below was read next to its code.

| | Jenkins | ZooKeeper |
|---|---|---|
| Calls to a standard Java `getInstance` crypto method | 49 | 11 |
| Missed | 0 | 0 |
| Named | 43 | 7 |
| Findings in product code and settings | 58 | 20 |
| Of those, wrong | 0 | 0 |

The ten calls without a name take it from a setting, a file or the other side of a connection. The Keycloak project
showed a mistake in the planner: its list of 108 trusted Amazon authorities became 108 steps of three days each. It is
one step now, with a test.

**Nineteen projects in JavaScript, TypeScript, Python and Java (version 0.7.0).** After the
first nine, the rules were improved, and then ten more were scanned: nodemailer, firebase-admin-node, Outline, MariaDB Connector/J,
PDFBox, Synapse, Django, Salt, Jenkins and Bitwarden's clients. PDFBox and Jenkins
had been scanned in earlier milestones. The other seventeen were new to it.

| | First nine | Next ten |
|---|---|---|
| Uses found | 823 | 653 |
| Findings picked at random and read by hand | 56 | 65 |
| Of those, wrong algorithm | 0 | 0 |
| Of those, test code listed as product code | 0 | 1 |

A text search for the usual names in the ten projects then showed what was missed: a JWT library in Synapse, a key in Salt that
is made only when none can be loaded, and 15 uses in one Bitwarden file whose browser crypto object is known only by its
TypeScript type. All are fixed and have tests, and the table was made afterwards. Still missed are Django's password
hashers, which load their library by name at run time, and calls that only check a login token without naming an
algorithm. The longest scan took 40 seconds, for 7,930 files.

**Nine published libraries, compiled against source.** The scanner read each library's jar and, separately, its source.
Compiled code gave 363 of the 386 results that source gave, which is 94%. The largest group of the rest, 10 of 23, are
names that the Java compiler copies into the code as plain text, so the compiled class no longer says what they were. This compares
the two collectors with each other, so a mistake they share would not show.

**Apache Kafka 4.1.** A broker with TLS and SCRAM login was recorded and probed while a client connected. The recording
showed the SCRAM algorithms and the TLS 1.3 connection. The probe reported that the broker accepts the post-quantum
exchange X25519MLKEM768, and OpenSSL 3.6 confirmed it. There was no answer key for the rest.

**Other servers.** The probe's answers matched the settings of three OpenSSL 3.0 servers, one post-quantum OpenSSL 3.6
server and one Apache MINA SSH server.

**By hand.** Of 20 randomly picked findings from the ten projects, one had a wrong name: the curve in an SSH
certificate. That is fixed and has a test. The comparison with compiled code turned up another, an RSA key size given
as the size of an elliptic curve key, which is fixed too.

The CBOMs of the lab, Kafka and four of the projects were checked against the official CycloneDX 1.7 schema, with no
errors.

## Fixes

All 15 recipes pass all six steps on the lab, in real containers. The lab also has one fix that must fail, because a
partner's format demands MD5, and it does fail. The same person wrote the recipes and the lab, so the next part counts
for more.

**Eight open source projects that no recipe had been tried on** (25 December 2026): WxJava, Apache FtpServer, JFinal, Apache JSPWiki,
Eclipse Paho, XXL-JOB, HikariCP and Jedis. Nacos was added afterwards. HikariCP and Jedis had nothing to fix. The others
had 26 places that fit a recipe by the algorithm alone.

| What the fix lab did | Places |
|---|---|
| Gave a written plan, because the hash belongs to a signature, a password, a key, a protocol or a public method named after it | 23 |
| Passed all six steps | 2 |
| Not proven | 1 |

The first version was not this careful. It would have changed hashes in WeChat's signatures and in password methods.
The rules that refuse those places were written after reading them, so these numbers do not predict how the next
project goes. By hand, 22 of the 23 plans were right to leave the change to a person. One, a cache key in XXL-JOB, could have been
changed safely.

Both fixes that passed are in JSPWiki, whose own 1,371 passing tests gave the same result before and after. The one that is
not proven is in XXL-JOB, which switches its tests off, so nothing shows that the change works. An earlier version
called that "passed".

## The gate and the history

**47 past commits of four open source projects** (25 December 2026): JSch, Jedis, Eclipse Paho and HikariCP. They were
picked at random, 27 of them among the commits that touch lines about cryptography. Each was checked as if it were a
pull request, and every answer was compared with the lines about cryptography that the commit changed.

| What the gate said | Commits | What the commits show |
|---|---|---|
| Stopped | 5 | All five add cryptography that the policy blocks, such as Ed25519 in JSch and MD5 in Jedis |
| Passed | 42 | None of them adds a use that the policy blocks and the gate missed |

The first version stopped a sixth commit, in Jedis, which only carried an MD5 call over to another class. Now Git's own
record of moved lines is asked too, and that commit passes. This was changed after seeing it, so the clean result is
not a forecast for other projects. One of the five replaces SSL with TLS 1.0, which is better than before and still not
allowed.

Replaying the releases of JSch, Jedis and Paho showed, for example, that MD5 came to Jedis on 14 September 2010 with the
commit "Added sharding using ketama". One of these replays also turned up a fault in reading Ed448 keys and SSH
certificates, which could make a whole scan fail. That is fixed and has a test.

## Known gaps

- Cryptography libraries other than the well-known ones have no rules, so calls to them are not seen.
- In JavaScript and Python, a library that is loaded by a computed name, or a cipher object kept in a field and passed through
  several classes, can be missed. Code without its imports is not guessed at.
- Keys and certificates pasted into source code are not reported, and neither are certificate checks that are switched off.
- Names read from a resource file, a database or the environment are known only from a recording.
- A recording shows what ran while it was made. "Not seen" never means "not used".
- Java reports a cipher in a recording without its mode in most cases, such as `AES` for `AES/CBC/PKCS5Padding`.
- Cryptography that bypasses the Java platform, such as direct BouncyCastle calls, does not appear in a recording.
- Programs on older Java versions may not record algorithm requests. The scan says so.
- Compiled code loses constants that the Java compiler copies in as text.
- Calls made through reflection are not followed in source or compiled code.
- A builder default that is later overwritten is still listed.
- A shared base class can list algorithms that one of its subclasses never uses.
- Reachability is known only for a class folder or a Spring Boot or web archive, and starts at `main` methods and the
  entry points of Spring, Jakarta, Quarkus and Micronaut. Without any, every method counts as reachable.
- Helm templates are not read, and neither are BouncyCastle key stores or cipher groups such as `HIGH`. The scan notes
  each of these.
- The probe does not check SMTP, database or other connections that start in plain text and switch to TLS later.
- The same author wrote the scanner and the written test sets, so they may share blind spots.
