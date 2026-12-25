# The gate and the history

Both answer the same question: what changed between two states of a project? The gate asks it for a change that is not
merged yet. The history asks it for the past.

## Check a change

```
atlas.cmd gate . --base main
```

This compares the current commit with the commit where it left `main`, so what others merged in the meantime is not
blamed on the change. `--head` checks another commit, and `--working` checks your files before you commit them.

| Ends with | Meaning |
|---|---|
| 0 | The change may go in |
| 1 | It adds cryptography that the policy does not allow |
| 2 | It could not be checked, for example because a commit is missing or `atlas.yaml` has a mistake |

Only new uses can fail it. A use is not new when

- it has the same identity and algorithm as before, wherever its line is now,
- its file was renamed, by Git's own judgement,
- it moved to another method of the same file, or to a method and class of the same name elsewhere,
- it is gone from another file, and Git traces the line to a commit from before the change. This needs a commit, so
  `--working` does not have it.

Each old use covers one new one. A second copy of old code is therefore new. So is a smaller key in the same call.
Tests are never checked.

## On GitHub

```yaml
on: pull_request
permissions: {contents: read}
jobs:
  crypto:
    runs-on: ubuntu-latest
    steps:
      - uses: actions/checkout@v7
        with: {fetch-depth: 0}
      - uses: pixmania2/CryptoAtlas@main
```

`fetch-depth: 0` is needed, because the gate must see where the change began. What it stops is marked on the lines of
the pull request, and the run's summary page has the whole answer. To make it binding, mark the check as required in
the repository's branch rules.

- While this repository is private, only your own private repositories can use the action. Allow that under Settings,
  Actions, General, Access.
- The input `folder` checks one folder of a larger repository. `sarif` writes a file for GitHub code scanning.
- The action installs Java 25 for the rest of its job, so give it a job of its own.
- This repository checks itself with [.github/workflows/gate.yml](../.github/workflows/gate.yml). The same job runs
  [prove-gate.sh](../.github/prove-gate.sh), which plants an RSA key generator in the lab and fails unless the gate
  stops it.

On other systems, run `atlas gate` and use its exit code.

## The policy

Both parts go into `atlas.yaml`, and both can be left out. This is the policy that counts without one:

```yaml
policy:
  block: [weak, quantum, withdrawn]   # unknown can be added
  allow: []                           # such as RSA-3072 or "ECDH-*"
exceptions:
  - algorithm: RSA-2048               # id, algorithm or path; all that are given must fit
    path: "partner/*"                 # * stands for any text, folders included
    owner: Ada
    reason: The partner accepts nothing else before spring
    until: 2027-06-30
```

- An exception without an owner, a reason or a last day is an error, not a pass.
- After its last day an exception no longer covers new uses. Old uses still do not fail anybody, but each run names the
  exception as overdue.
- **A change cannot loosen its own check.** The policy and the `exclude` list are read from the commit where the change
  began. A new exception does count at once, and is shown to the reviewer in every output.
- People who can merge can still change the rules. A `CODEOWNERS` entry for `atlas.yaml` and `.github/` makes somebody
  look.
- An algorithm that the scan cannot name does not fail a change. It is listed for a person to look at.
- The server writes to its log when a scan finds that an exception was added or removed.

## Replay the past

```
atlas.cmd history . --steps releases --most 20
```

The History page does the same and draws it. It reads the tagged releases that lead to the current commit, or the
commits when there are fewer than two tags. At most as many as you allow are read, evenly spread, and always the first
and the newest. All are scanned with today's rules and today's `atlas.yaml`, so the numbers can be compared.

Each new use names the commit that last changed its line, found with `git blame`. White space and moves within the file
do not count. When that commit is older than the step, something else changed, such as a constant in another file, and
no commit is named.

Files are written to a temporary folder. Your folder, branches and index are not touched, and no code of the project
runs.

## Limits

- Past commits and changes are read from source code and settings only. Compiled code, libraries, recordings and servers
  are left out, so these numbers are lower than those of a full scan.
- `git blame` names whoever last touched the line. After a large reformat that is the commit that reformatted.
- Changing a call to another way of asking for the same algorithm counts as one that went and one that came.
- Rewriting a class under a new name counts as new when Git does not see a rename.
- Files that the Java compiler would refuse may be read in part.
