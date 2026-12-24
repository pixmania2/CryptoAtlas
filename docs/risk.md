# Scores and plans

Everything here is calculated in `core`, so the web app, the API and `atlas plan` give the same answer. The web app
shows every number that a score was worked out from, and where that number comes from.

## The score

Each use of cryptography gets a score from 0 to 100 for each problem it has. Code that only tests use is left out.

```
score = 100 x V x P x (wE x E + (1 - wE) x C)
```

| Letter | Meaning | Starting value |
|---|---|---|
| V | How much the algorithm counts | 1 if a quantum computer or an ordinary one breaks it, 0.5 if it is withdrawn but not broken |
| P | Chance that a quantum computer comes while it still matters | From the curve below. 1 for what is weak today |
| E | Exposure: how easily someone can record or reach it | 1 for a part that serves an address, otherwise 0.5 |
| C | Criticality: how much it matters to the business | 0.5 |
| wE | Weight of exposure | 0.4 |

The three problems are never mixed, because they need different action:

| Problem | It matters until |
|---|---|
| **Recorded now, read later**: key exchange and encryption | today + years the migration takes (5) + years the data must stay secret (10) |
| **Forged later**: signatures | today + years the migration takes + years they stay trusted (1) |
| **Forged later**: certificates | the end of the migration or the certificate's last day, whichever is later |
| **Weak today**: MD5, SHA-1, 3DES, ECB, short keys | It needs no quantum computer |

The numbers in brackets are starting values. None of them is measured, so set your own. What you set for a part in the
app wins over `atlas.yaml`, and that wins over what the scan saw. A part that nobody has described takes the highest
value of the parts that are built from it, because it handles their data.

A key pair does not say what it is for. An RSA or elliptic curve key that no certificate uses counts as "read later",
the more urgent of the two.

Totals are sums, so they grow with the number of findings. Use them to compare one system with itself over time, not
one system with another. A bundle of a hundred trusted authorities adds a hundred scores.

## Q-Day

Nobody knows when a quantum computer will break RSA-2048, so the app uses a range of years. The slider sets the middle: the year
by which it is as likely as not. The shape comes from the
[2025 survey of 26 experts](https://globalriskinstitute.org/publication/quantum-threat-timeline-report-2025b/) by the
Global Risk Institute, published in March 2026. Their answers give a chance of 28 to 49% within 10 years and 51 to 70% within
15 years. A log-normal curve through the middle of both has its middle in 2038. "Early" (2036) and "Late" (2041) fit
the highest and lowest answers for 10 years.

The two dashed lines are the end of 2030 and of 2035. After these dates, NIST deprecates and then disallows RSA, ECDSA, DH and ECDH
([IR 8547](https://csrc.nist.gov/pubs/ir/8547/final), final since October 2026). They do not change any score.

## The plan

1. **Group.** What must change together is one step: a certificate, its private key and every server that shows it, or
   one kind of change in one part. A file with more than five certificates counts as a list of trusted authorities and
   is one step.
2. **Order.** A step waits for what it needs:
   - post-quantum support in Java or OpenSSL, before anything that uses it
   - a shared module, before the parts that are built from it
   - TLS 1.3, before a new certificate for the same part
3. **Choose.** The next goal is the step where waiting costs the most for each day of work, counting the days of
   everything it still needs. A year of waiting costs the whole score of what is weak today. For quantum risk it costs
   what the score grows by in that year, times the 12 years that the plan looks ahead, because what was recorded stays
   recorded.

The chart shows, for each moment, the risk that would stay if all open work were finished then. A finished step keeps
the risk of what was recorded before it.

The days for each step are guesses, from 1 to 5 days plus up to a day for each place. Type your own where you know
better. The plan does one step after another, so give it more days a month for a bigger team.

## In atlas.yaml

```yaml
facts:
  pay:                 # a service from this file, or a Maven or Gradle module
    exposure: 1        # 0 to 1
    criticality: 0.9   # 0 to 1
    secret-years: 15
    trust-years: 2
```

## What it cannot tell

- Findings whose algorithm is not known have no score and no step. Both pages say how many there are.
- It does not know whether stored data must be encrypted again. The step's details remind you to check.
- It cannot see who trusts a certificate. The old one counts until its last day, even after you replace it.
- The replacement it names is the usual one. A protocol or a partner may demand another.
