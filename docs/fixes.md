# The fix lab

The fix lab turns a finding into a tested change. The engine is the module `recipes`. The web app, the API and
`atlas fix` all use it, so they give the same answer.

## The six steps

| Step | What happens | It stops the fix when |
|---|---|---|
| Match | The last commit is copied to a temporary folder and scanned | the finding is not in that commit, or the code around it shows that a person has to decide |
| Patch | A recipe changes the copy. The rest of each file stays exactly as it was | the change cannot be made cleanly |
| Build and test | The project's own build and tests run in a container, before and after the change | it no longer builds, or a test that passed now fails |
| Check the cryptography | Checks that belong to the recipe, listed below | one of them gives a wrong answer |
| Scan again | The copy is scanned a second time | the finding is still there, or something new needs attention |
| Deliver | The diff and an evidence report. A branch, when you ask for it | a step before it failed or could not be shown |

There are three results. **Passed** means that all six steps passed. **Failed** names the step that stopped it.
**Not proven** means that nothing went wrong, but a step could not be shown: the project does not build even without
the change, or it has no passing test that could notice a mistake. Only a fix that passed can become a branch.

A branch has one commit, made in the name that your Git is set up with. Nothing is checked out, merged or pushed, no
Git hook runs, and files that you have not committed stay as they are.

## The recipes

| Recipe | What it changes | What is checked |
|---|---|---|
| `java-digest` | MD5 and SHA-1 to SHA-256 in `MessageDigest` | The changed method gives the published SHA-256 values |
| `codec-digest` | The same in Apache Commons Codec | The same |
| `guava-digest` | The same in Guava | The same |
| `bouncycastle-digest` | The same in Bouncy Castle | The same |
| `rsa-key-size` | RSA keys under 2048 bits to 3072, in Java | The method makes a key of that size, which signs and verifies |
| `script-key-size` | The same in scripts that call `openssl`, `keytool` or `ssh-keygen` | The commands make a key of that size |
| `aes-ecb` | AES-ECB to AES-GCM, on both sides | Published AES-GCM values, a round trip, changed data is refused, and data that was encrypted before the change can still be read |
| `tls-context` | `SSLContext` that is limited to an old version | A connection uses TLS 1.3, and one with an older partner still works |
| `tls-protocols` | Lists of TLS versions in Java | The same |
| `tls-settings` | Lists of TLS versions in settings files | The same |
| `tls-hybrid-groups` | Adds X25519MLKEM768 in front of the key exchange groups | Java 27 agrees on it, and an older client still connects |
| `nginx-protocols` | `ssl_protocols` | A real nginx starts with the settings, and new and older clients connect |
| `nginx-ciphers` | `ssl_ciphers` | The same, and a client that offers only the old ciphers is refused |
| `nginx-hybrid` | Adds X25519MLKEM768 to `ssl_ecdh_curve` | A new client uses it, and an older one still connects |
| `sshd-algorithms` | The weak entries of all algorithm lines in `sshd_config` | A real OpenSSH server starts, and new and older clients connect |

Published values are the examples of NIST's FIPS 180-4 and the AES-GCM test cases.

## Written plans

Some changes need a person, because another program, stored data or a contract depends on the algorithm. These get a
written plan with steps, and it is labelled as one. Examples are signatures, certificates, password hashes, a hash
that a protocol fixes, 3DES data, and login tokens that a partner checks.

A recipe also gives way to a plan when the place looks like one of these. It does so when the method is named after
the old hash (`md5Hex`), when the code around it mentions a signature, a password or a key, or when the file mentions
a protocol that demands the old hash. This errs on the side of asking you.

## Changes drafted by AI

Where no recipe fits, a language model of your choice can draft a change. It is off until you set it up. The draft goes
through the same six steps, but it has no check of its own for step 4. It therefore ends as "not proven" at best and
cannot become a branch. [ai.md](ai.md) says what is sent and what to expect.

## The sandbox

The project's build is a program that somebody else may have written, so it runs in a Docker container:

- as an ordinary user without extra rights, with limits on memory, processors, processes and time
- with a read-only copy of the project, and none of your settings, passwords or tokens
- without any network while tests and checks run

**One step has a network.** Before the tests, Maven downloads the libraries and compiles the project once. The
project's tests do not run in this step, but its Maven plugins do, and they could send your source code somewhere. This is
the same risk as building the project yourself. Do not test fixes of a project whose build you do not trust.

Downloaded libraries stay in one Docker volume for each project, named `crypto-atlas-libraries-…`. You can
delete these volumes at any time, and the next fix downloads the libraries again. Containers and
temporary copies are deleted after each fix. The result of the tests before the change is kept for each commit, so a
second fix in the same project is faster.

| Setting | What it does | Default |
|---|---|---|
| `ATLAS_FIX_IMAGE` | Image to build in. It needs Maven, a JDK and a shell | chosen by the project's Java version |
| `ATLAS_FIX_MEMORY` | The most memory for a container, in MB | 3000 |
| `ATLAS_FIX_MINUTES` | The longest that a build may take | 30 |
| `ATLAS_FIX_DOCKER` | More `docker run` options for the step with a network, such as those for a proxy | none |

These are environment variables. Set them before you start the server or `atlas fix`.

## What a passed fix does not prove

- That the project's tests reach the changed line. The report says how many tests passed, not what they cover.
- That no other program depends on the old value. Read the notes of each fix before you merge it.
- That hashes, keys or data stored earlier are converted. Only `aes-ecb` keeps reading old data.
- That the whole project still builds, when it did not build in the container before. Then only the changed module and
  those it needs are built and tested, and the report says so.
- Anything about a Gradle project. Only Maven projects are built. A Java fix elsewhere ends as "not proven".
- Tests that need the internet or a database fail before the change too, so they are ignored.

## Try it without the app

```
atlas.cmd fix lab                                   # what can be fixed
atlas.cmd fix lab CA-2f83d79b2fef                   # test one fix
atlas.cmd fix lab CA-2f83d79b2fef --preview         # only show the change, without Docker
atlas.cmd fix lab CA-2f83d79b2fef --branch          # and add a branch if it passes
atlas.cmd fix lab --each-recipe                     # one fix for every recipe that fits
```

`atlas fix` ends with 0 when no fix failed or was left unproven.

## Add a recipe

1. Implement `Recipe`. `covers` looks only at the finding. `change` edits the files, and throws `NotAutomatic` with a
   reason when this place needs a person.
2. Return a `Change` with at least one `CryptoCheck`. A check is a small program in `resources/.../checks`.
3. Add it to `Recipes`, a place for it to the lab, and a line to `RecipesTest` and `FixLabTest`.

`FixLabTest` runs all six steps in real containers. It is left out of a normal build, because it takes about six minutes
and downloads images. Set `ATLAS_TEST_DOCKER=true` to run it.
